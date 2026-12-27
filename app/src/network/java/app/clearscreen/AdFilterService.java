package app.clearscreen;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.net.*;
import android.os.*;
import android.system.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

/** Local DNS filter, included only in the network-enabled build. */
public final class AdFilterService extends VpnService {
    static final String STOP="app.clearscreen.FILTER_STOP";
    static volatile AdFilterService active;
    private volatile boolean stopping;
    private volatile ParcelFileDescriptor tunnel;
    private volatile boolean ready, waitingForNetwork;
    private static final String FILTERING="正在过滤已知广告域名，其他流量由原网络传输";
    private static final String WAITING="网络暂时断开，30 秒内联网可自动恢复过滤";
    private static final String NO_NETWORK="等待联网超时，联网后请重新开启";
    private final AtomicLong packetsRead=new AtomicLong(),packetsAccepted=new AtomicLong(),packetsWritten=new AtomicLong();
    private volatile String lastPacket="none";
    private final Object writeLock=new Object(),historyLock=new Object();
    private final LinkedHashMap<String,FilterStore.Match> recent=new LinkedHashMap<>();
    private final AtomicLong queries=new AtomicLong(),blocks=new AtomicLong();
    private final DnsNetworkState networkState=new DnsNetworkState();
    private final ThreadPoolExecutor workers=new ThreadPoolExecutor(4,4,20,TimeUnit.SECONDS,new ArrayBlockingQueue<>(128));
    private final ConcurrentHashMap<Network,NetworkCapabilities> networks=new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Network,LinkProperties> links=new ConcurrentHashMap<>();
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile Network bestPhysicalNetwork;
    private ConnectivityManager connectivity;private FilterStore store;private Thread loop;private DomainRules rules;private DnsTcp tcp;
    private final AtomicReference<BypassChange> pendingBypass=new AtomicReference<>();
    private BypassChange applyingBypass; // guarded by writeLock while the replacement tunnel is opening
    private final ExecutorService listWorker=Executors.newSingleThreadExecutor();
    private volatile DomainList.Collection extra=DomainList.Collection.EMPTY;
    private volatile long loadedRevision=-1;
    private volatile long failedRevision=-1,retrySourcesAt;
    private int failedLoads;
    private volatile String sourcesState="";
    private final AtomicBoolean reloading=new AtomicBoolean();
    private DnsSources sourceStore;

    static String sourceStatus(){
        AdFilterService service=active;
        return service==null?"下次开启过滤时生效":service.sourcesState;
    }
    static String sourceFor(String host){
        AdFilterService service=active;
        return service==null?"":service.extra.source(host);
    }
    private void loadSources(){
        long revision=sourceStore.revision();
        try{
            List<String> unavailable=new ArrayList<>();
            Map<String,String> sources=sourceStore.enabledTexts(unavailable);
            int total=sources.size()+unavailable.size();
            DomainList.Collection current=DomainList.Collection.load(sources,unavailable);
            if(stopping)return;
            if(sourceStore.revision()!=revision){
                extra=DomainList.Collection.EMPTY;
                return;
            }
            extra=current;
            if(unavailable.isEmpty()){
                sourcesState=total==0?"未启用附加来源":total+" 个来源已生效";
                loadedRevision=revision;
                failedRevision=-1;
            }else{
                String count=unavailable.size()==1?"":"等 "+unavailable.size()+" 个来源";
                failedSources(revision,(total-unavailable.size())+" 个来源已生效，「"+unavailable.get(0)+"」"+count+"未载入，请检查来源");
            }
        }catch(IOException|RuntimeException invalid){
            extra=DomainList.Collection.EMPTY;
            failedSources(revision,"附加来源未载入，内置和自定义规则仍生效，请检查来源");
        }finally{
            reloading.set(false);
        }
    }
    private void failedSources(long revision,String message){
        // Do not repeatedly read a damaged multi-MiB list in the packet loop.
        failedLoads=failedRevision==revision?failedLoads+1:1;
        retrySourcesAt=failedLoads>2?Long.MAX_VALUE:SystemClock.elapsedRealtime()+(failedLoads==1?30_000:300_000);
        failedRevision=revision;
        loadedRevision=-1;
        sourcesState=message;
    }
    private void reloadIfChanged(){
        long revision=sourceStore.revision();
        if(stopping||revision==loadedRevision||(revision==failedRevision&&SystemClock.elapsedRealtime()<retrySourcesAt)
                ||!reloading.compareAndSet(false,true))return;
        sourcesState="正在应用列表…";
        try{listWorker.execute(this::loadSources);}
        catch(RejectedExecutionException stopped){reloading.set(false);}
    }
    private long savedAt, savedQueries;

    static final class BypassChange {
        final Set<String> packages;
        final Consumer<String> result;
        BypassChange(Set<String> packages,Consumer<String> result){
            this.packages=Collections.unmodifiableSet(new HashSet<>(packages));
            this.result=result;
        }
    }
    interface TunnelFactory { ParcelFileDescriptor open(Set<String> packages)throws Exception; }

    private Set<String> selectedBypassedAppsLocked(){
        BypassChange latest=pendingBypass.get();
        if(latest==null)latest=applyingBypass;
        return latest==null?store.bypassedApps():new HashSet<>(latest.packages);
    }

    static Set<String> selectedBypassedApps(Context context){
        AdFilterService service=active;
        if(service!=null)synchronized(service.writeLock){
            if(!service.stopping)return service.selectedBypassedAppsLocked();
        }
        return new FilterStore(context).bypassedApps();
    }

    static void setAppBypass(Context context,String pkg,boolean bypass,Consumer<String> result){
        changeBypass(context,selection->{if(bypass)selection.add(pkg);else selection.remove(pkg);},result);
    }

    static void saveBypassedApps(Context context,Set<String> packages,Consumer<String> result){
        changeBypass(context,selection->{selection.clear();selection.addAll(packages);},result);
    }

    static synchronized void changeBypass(Context context,Consumer<Set<String>> edit,Consumer<String> result){
        AdFilterService service=active;
        if(service!=null){
            synchronized(service.writeLock){
                if(!service.stopping){
                    Set<String> selected=service.selectedBypassedAppsLocked();
                    edit.accept(selected);
                    BypassChange earlier=service.pendingBypass.getAndSet(new BypassChange(selected,result));
                    if(earlier!=null)service.report(earlier,"名单已更新，正在处理最新选择");
                    return;
                }
            }
        }
        FilterStore settings=new FilterStore(context);
        Set<String> selected=settings.bypassedApps();
        edit.accept(selected);
        settings.setBypassedApps(selected);
        new Handler(Looper.getMainLooper()).post(()->result.accept("已保存，下次开启网络过滤时生效"));
    }

    private void report(BypassChange change,String message){main.post(()->change.result.accept(message));}

    private final ConnectivityManager.NetworkCallback networkCallback=new ConnectivityManager.NetworkCallback(){
        @Override public void onCapabilitiesChanged(Network n,NetworkCapabilities c){networks.put(n,c);selectNetwork();}
        @Override public void onLost(Network n){networks.remove(n);links.remove(n);selectNetwork();}
        @Override public void onLinkPropertiesChanged(Network n,LinkProperties p){links.put(n,p);selectNetwork();}
    };
    private final ConnectivityManager.NetworkCallback bestNetworkCallback = new ConnectivityManager.NetworkCallback() {
        @Override public void onAvailable(Network network) {
            bestPhysicalNetwork = network;
            selectNetwork();
        }

        @Override public void onLost(Network network) {
            if (network.equals(bestPhysicalNetwork)) bestPhysicalNetwork = null;
            selectNetwork();
        }
    };
    static boolean running(){AdFilterService s=active;return s!=null&&s.tunnel!=null&&s.ready&&!s.waitingForNetwork&&!s.stopping;}
    static String health(){AdFilterService s=active;return s==null?"no active service":"read="+s.packetsRead.get()+" accepted="+s.packetsAccepted.get()+" written="+s.packetsWritten.get()+" ready="+s.ready+" last="+s.lastPacket;}
    static long blocked(Context context){AdFilterService s=active;return s==null?new FilterStore(context).blocked():s.blocks.get();}
    static Map<String, FilterStore.Match> recentSnapshot() {
        AdFilterService service = active;
        if (service == null) return null;
        synchronized (service.historyLock) {
            return new LinkedHashMap<>(service.recent);
        }
    }
    static boolean clearRecent(){
        AdFilterService service=active;
        if(service==null)return false;
        synchronized(service.historyLock){
            service.recent.clear();
            service.store.forgetRecent();
        }
        return true;
    }
    static void setKeepDomainDetails(Context context,boolean enabled){
        AdFilterService service=active;
        if(service==null){new FilterStore(context).setKeepDomainDetails(enabled);return;}
        synchronized(service.historyLock){
            service.store.setKeepDomainDetails(enabled);
            if(!enabled)service.recent.clear();
        }
    }
    @Override public void onCreate(){super.onCreate();store=new FilterStore(this);connectivity=getSystemService(ConnectivityManager.class);queries.set(store.queried());blocks.set(store.blocked());recent.putAll(store.savedHistory());}
    private Notification statusNotification(String message) {
        PendingIntent open=PendingIntent.getActivity(this,31,new Intent(this,MainActivity.class).putExtra("tab",6),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop=PendingIntent.getService(this,32,new Intent(this,AdFilterService.class).setAction(STOP),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        return ForegroundServices.lowPriorityNotification(this,"network-filter","网络过滤运行状态")
                .setSmallIcon(app.clearscreen.R.drawable.ic_app).setContentTitle("净屏 · 网络过滤")
                .setContentText(message).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(null,"停止过滤",stop).build()).build();
    }

    private void updateStatusNotification() {
        main.post(() -> {
            if (stopping || active != this) return;
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
            NotificationManager manager = getSystemService(NotificationManager.class);
            try {
                if (manager != null && manager.areNotificationsEnabled())
                    manager.notify(30, statusNotification(waitingForNetwork ? WAITING
                            : ready ? "过滤已知广告域名 · 点此管理" : "正在准备本地规则与网络…"));
            } catch (SecurityException ignored) { /* Notification access changed in Settings. */ }
        });
    }

    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent==null||STOP.equals(intent.getAction())){stop("网络过滤已关闭");return START_NOT_STICKY;}
        if(stopping||loop!=null)return START_NOT_STICKY;
        try{
            if(VpnService.prepare(this)!=null)throw new IOException("请先确认系统 VPN 授权");
            Notification notification=statusNotification("正在准备本地规则与网络…");
            if(Build.VERSION.SDK_INT>=34)startForeground(30,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED);else startForeground(30,notification);
            active=this;store.enabled(true);store.message("正在准备本地规则与网络…");
            NetworkRequest request=new NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build();
            connectivity.registerNetworkCallback(request,networkCallback);
            if (Build.VERSION.SDK_INT >= 31) {
                try { connectivity.registerBestMatchingNetworkCallback(request, bestNetworkCallback, main); }
                catch (RuntimeException ignored) { /* The existing all-networks callback remains available. */ }
            }
            for (Network n : connectivity.getAllNetworks()) {
                NetworkCapabilities c=connectivity.getNetworkCapabilities(n);
                if (c!=null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                        && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    networks.put(n,c);
                    LinkProperties properties=connectivity.getLinkProperties(n);
                    if (properties!=null) links.put(n,properties);
                }
            }
            selectNetwork();
            if(!stopping){loop=new Thread(this::run,"clearscreen-dns");loop.start();}
        }catch(Exception e){stop("无法启动网络过滤："+readable(e));}
        return START_NOT_STICKY; // A killed process releases its VPN; never leaves a pretend-enabled filter.
    }
    private synchronized void selectNetwork() {
        if (stopping) return;
        try {
            Network preferred = bestPhysicalNetwork;
            if (preferred == null || !networks.containsKey(preferred)) preferred = connectivity.getActiveNetwork();
            Network previous = networkState.network();
            Network selected = DnsNetworkState.select(preferred, previous, networks);
            LinkProperties properties = selected == null ? null : links.get(selected);
            networkState.update(selected, properties, SystemClock.elapsedRealtime());
            notifyAll();
            if (Build.VERSION.SDK_INT == 28 && properties != null && properties.isPrivateDnsActive()) {
                stop("Android 9 已启用加密 DNS，已停止过滤并保留系统设置");
                return;
            }
            if (tunnel != null && !Objects.equals(previous, selected)) publishUnderlying(selected);
            if (waitingForNetwork != (selected == null)) {
                waitingForNetwork = selected == null;
                store.message(waitingForNetwork ? WAITING : ready ? FILTERING : "正在准备本地规则与网络…");
                updateStatusNotification();
            }
        } catch (RuntimeException failure) {
            stop("无法切换系统网络，已停止过滤。请检查网络后重试");
        }
    }

    private void publishUnderlying(Network selected) {
        // An empty array means disconnected. null would silently select the system default.
        if (!setUnderlyingNetworks(selected == null ? new Network[0] : new Network[]{selected}))
            throw new IllegalStateException("无法切换 VPN 底层网络");
    }

    private synchronized void awaitInitialNetwork() throws InterruptedException, IOException {
        while (!stopping && networkState.network() == null) {
            long remaining = networkState.remainingGrace(SystemClock.elapsedRealtime());
            if (remaining == 0) throw new IOException(NO_NETWORK);
            wait(remaining);
        }
    }

    private ParcelFileDescriptor openTunnel(Set<String> bypassed)throws Exception{
        Network network=networkState.network();
        if(network==null)throw new IOException("当前没有可用网络");
        checkLegacyPrivateDns(network);
        Builder builder=new Builder().setSession("净屏 · DNS 广告过滤").setMtu(1500)
                .addAddress("198.18.0.1",32).addRoute("198.18.0.2",32).addDnsServer("198.18.0.2")
                .allowFamily(OsConstants.AF_INET6).setBlocking(false).setUnderlyingNetworks(new Network[]{network});
        for(String pkg:bypassed){
            try{builder.addDisallowedApplication(pkg);}
            catch(android.content.pm.PackageManager.NameNotFoundException ignored){/* An uninstalled app has no traffic. */}
        }
        ParcelFileDescriptor created = builder.establish();
        if (created != null) {
            synchronized (this) {
                // A handoff can race establish(), both on first start and when bypasses change.
                Network current = networkState.network();
                if (!stopping && !network.equals(current)) {
                    try { publishUnderlying(current); }
                    catch (RuntimeException failure) {
                        stop("无法切换底层网络，已停止过滤");
                        created.close();
                        throw failure;
                    }
                }
            }
        }
        return created;
    }

    private boolean installTunnel(ParcelFileDescriptor created)throws IOException{
        if(created==null)throw new IOException("系统未建立 VPN，请重新授权");
        DnsTcp previous;
        ParcelFileDescriptor old;
        synchronized(writeLock){
            if(stopping){created.close();return false;}
            old=tunnel;
            previous=tcp;
            tunnel=created;
            tcp=new DnsTcp(bytes->write(created,bytes),this::resolve,SystemClock::elapsedRealtime);
        }
        if(previous!=null)previous.close();
        if(old!=null)try{old.close();}catch(IOException ignored){/* Android has switched routes. */}
        return true;
    }

    // Called only on the serial DNS packet loop. Failed establish leaves the original interface active.
    void applyPendingBypass(TunnelFactory factory){
        BypassChange change;
        synchronized(writeLock){
            change=pendingBypass.getAndSet(null);
            if(change==null)return;
            applyingBypass=change;
        }
        try{
            if(stopping){report(change,"过滤已停止，未应用这次变更");return;}
            if(change.packages.equals(store.bypassedApps())){
                if(store.message().startsWith("未能应用绕过名单"))store.message("正在过滤已知广告域名；应用绕过名单已生效");
                report(change,"应用绕过名单已生效");
                return;
            }
            ParcelFileDescriptor replacement=factory.open(change.packages);
            if(replacement==null){
                report(change,"VPN 授权已失效，未应用这次变更");
                stop("VPN 授权已失效，网络过滤已停止");
                return;
            }
            if(!installTunnel(replacement)){report(change,"过滤已停止，未应用这次变更");return;}
            synchronized(writeLock){
                if(stopping||tunnel!=replacement){report(change,"过滤已停止，未应用这次变更");return;}
                store.setBypassedApps(change.packages);
                store.message("正在过滤已知广告域名；应用绕过名单已生效");
            }
            report(change,"应用绕过名单已生效");
        }catch(Exception failure){
            String message="未能应用绕过名单，保留原名单："+readable(failure);
            if(!stopping)store.message(message);
            report(change,message);
        }finally{
            synchronized(writeLock){applyingBypass=null;}
        }
    }

    // LinkProperties can appear before Android routes this UID through the
    // tunnel. A connected UDP socket selects a source address without sending.
    private boolean routeReady() throws UnknownHostException {
        InetAddress dns=InetAddress.getByName("198.18.0.2");
        for(Network candidate:connectivity.getAllNetworks()){
            NetworkCapabilities caps=connectivity.getNetworkCapabilities(candidate);
            if(caps==null||!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))continue;
            LinkProperties link=connectivity.getLinkProperties(candidate);
            if(link==null||!link.getDnsServers().contains(dns))continue;
            if(store.bypassedApps().contains(getPackageName()))return true;
            try(DatagramSocket probe=new DatagramSocket()){
                probe.connect(new InetSocketAddress(dns,53));
                return "198.18.0.1".equals(probe.getLocalAddress().getHostAddress());
            }catch(SocketException notRouted){return false;}
        }
        return false;
    }

    private void run(){
        try{
            rules=new DomainRules(this);if(stopping)return;
            sourceStore=new DnsSources(this);
            loadSources();
            awaitInitialNetwork();
            if(stopping || !installTunnel(openTunnel(store.bypassedApps())))return;
            synchronized (this) {
                if (stopping) return;
                if (!waitingForNetwork) store.message("等待系统网络路由就绪…");
            }
            long establishedAt=SystemClock.elapsedRealtime();
            byte[] buffer=new byte[32767];
            StructPollfd poll=new StructPollfd();poll.events=(short)OsConstants.POLLIN;
            while(!stopping){
                reloadIfChanged();
                if(ready && !waitingForNetwork && pendingBypass.get()!=null)applyPendingBypass(this::openTunnel);
                ParcelFileDescriptor created=tunnel;
                DnsTcp endpoint=tcp;
                if(stopping||created==null)return;
                poll.fd=created.getFileDescriptor();
                if(!ready && routeReady()){
                    synchronized(writeLock){
                        if(stopping)return;
                        ready=true;
                        store.message(waitingForNetwork ? WAITING : FILTERING);
                        updateStatusNotification();
                    }
                }
                if(!ready&&SystemClock.elapsedRealtime()-establishedAt>8000)throw new IOException("系统未完成 VPN 路由配置");
                long now=SystemClock.elapsedRealtime();
                if(networkState.remainingGrace(now)==0)throw new IOException(NO_NETWORK);
                int events;
                try { events=Os.poll(new StructPollfd[]{poll},500); }
                catch (ErrnoException e) { if (e.errno==OsConstants.EINTR) continue; throw e; }
                if(events>0&&(poll.revents&(OsConstants.POLLERR|OsConstants.POLLHUP|OsConstants.POLLNVAL))!=0)throw new IOException("VPN 网络接口已断开");
                if(events>0&&(poll.revents&OsConstants.POLLIN)!=0){
                    int n;try{n=Os.read(created.getFileDescriptor(),buffer,0,buffer.length);}catch(ErrnoException e){if(e.errno==OsConstants.EAGAIN || e.errno==OsConstants.EINTR)continue;throw e;}
                    if(n==0)throw new IOException("VPN 网络接口已关闭");
                    packetsRead.incrementAndGet();lastPacket="bytes="+n;if(n>=28){int protocol=buffer[9]&255;lastPacket+=" versionHeader="+(buffer[0]&255)+" total="+DnsWire.u16(buffer,2)+" protocol="+protocol+" destinationMatch="+((int)DnsWire.u32(buffer,16)==DnsWire.SERVER)+" ipChecksum="+DnsWire.checksum(buffer,0,20,0)+" transportChecksum="+DnsWire.checksum(buffer,20,n-20,DnsWire.pseudo(buffer,protocol,n-20));}
                    DnsWire.Packet packet=DnsWire.packet(buffer,n);if(packet!=null){packetsAccepted.incrementAndGet();if(packet.protocol==17)resolve(packet.data,answer->{DnsWire.Question question=DnsWire.question(packet.data);if(question!=null&&answer.length>question.udpSize)answer=DnsWire.error(packet.data,0,true);write(created,DnsWire.reply(packet,answer,0,0,0));});else endpoint.accept(packet);}
                }
                endpoint.tick();if(now-savedAt>5000){persist();savedAt=now;}
            }
        }catch(Exception e){if(!stopping)stop("已停止过滤并交还系统网络："+readable(e));}
    }
    private void resolve(byte[] query,Consumer<byte[]> callback){
        if(stopping)return;DnsWire.Question question=DnsWire.question(query);
        if(question==null){callback.accept(DnsWire.error(query,1,false));return;}
        if(waitingForNetwork){callback.accept(DnsWire.error(query,2,false));return;}
        FilterStore.Match match=store.match(question.name,rules,extra);
        boolean blocked=match!=FilterStore.Match.NONE;
        synchronized(historyLock){
            if(stopping)return;
            queries.incrementAndGet();
            if(blocked){
                blocks.incrementAndGet();
                if(store.keepsDomainDetails()){
                    recent.remove(question.name);
                    recent.put(question.name,match);
                    while(recent.size()>FilterStore.MAX_RECENT)recent.remove(recent.keySet().iterator().next());
                }
            }
        }
        if(blocked){callback.accept(DnsWire.error(query,3,false));return;}
        try{workers.execute(()->{
            if(stopping)return;
            byte[] response = networkState.resolve(query, this::upstream,
                    link -> main.postDelayed(() -> stopAfterDnsFailures(link), 1_500));
            if(!stopping)callback.accept(response);
        });}catch(RejectedExecutionException e){if(!stopping)callback.accept(DnsWire.error(query,2,false));}
    }
    private synchronized void stopAfterDnsFailures(DnsNetworkState.Link link) {
        if (!stopping && networkState.shouldStop(link)) stop("DNS 连续请求失败，已退出过滤以恢复系统网络");
    }
    private void checkLegacyPrivateDns(Network network)throws IOException{
        if(Build.VERSION.SDK_INT==28){LinkProperties p=connectivity.getLinkProperties(network);if(p!=null&&p.isPrivateDnsActive())throw new IOException("Android 9 的加密 DNS 暂不支持叠加本过滤，已保留原网络设置");}
    }
    private byte[] upstream(Network network,byte[] query)throws Exception{
        if(Build.VERSION.SDK_INT>=29){
            CompletableFuture<byte[]> result=new CompletableFuture<>();CancellationSignal cancellation=new CancellationSignal();
            DnsResolver.getInstance().rawQuery(network,query,DnsResolver.FLAG_NO_RETRY,Runnable::run,cancellation,new DnsResolver.Callback<byte[]>(){
                public void onAnswer(byte[] answer,int rcode){result.complete(answer);}
                public void onError(DnsResolver.DnsException error){result.completeExceptionally(error);}
            });
            try{return result.get(5,TimeUnit.SECONDS);}finally{cancellation.cancel();}
        }
        checkLegacyPrivateDns(network);LinkProperties link=connectivity.getLinkProperties(network);if(link==null||link.getDnsServers().isEmpty())throw new IOException("系统没有提供 DNS 服务器");
        IOException last=null;int tried=0;
        for(InetAddress address:link.getDnsServers()){
            if(++tried>2)break;
            try(DatagramSocket socket=new DatagramSocket()){
                if(!protect(socket))throw new IOException("无法保护 DNS 连接");network.bindSocket(socket);socket.connect(address,53);socket.setSoTimeout(2000);socket.send(new DatagramPacket(query,query.length));
                byte[] bytes=new byte[65535];DatagramPacket packet=new DatagramPacket(bytes,bytes.length);socket.receive(packet);byte[] answer=Arrays.copyOf(bytes,packet.getLength());
                if(!DnsWire.answerMatches(query,answer))throw new IOException("DNS 响应校验失败");
                if((answer[2]&2)==0)return answer;
                try(Socket tcpSocket=new Socket()){
                    if(!protect(tcpSocket))throw new IOException("无法保护 DNS 连接");network.bindSocket(tcpSocket);tcpSocket.connect(new InetSocketAddress(address,53),2000);tcpSocket.setSoTimeout(2500);
                    DataOutputStream output=new DataOutputStream(tcpSocket.getOutputStream());output.writeShort(query.length);output.write(query);output.flush();DataInputStream input=new DataInputStream(tcpSocket.getInputStream());int size=input.readUnsignedShort();if(size<12)throw new IOException("DNS 响应过短");byte[] full=new byte[size];input.readFully(full);return full;
                }
            }catch(IOException e){last=e;}
        }
        throw last==null?new IOException("DNS 不可用"):last;
    }
    private void write(ParcelFileDescriptor owner,byte[] bytes){
        boolean failed=false;
        synchronized(writeLock){ParcelFileDescriptor fd=tunnel;if(stopping||fd==null||fd!=owner)return;
            try{
                failed=Os.write(fd.getFileDescriptor(),bytes,0,bytes.length)!=bytes.length;
                if(!failed)packetsWritten.incrementAndGet();
            }catch(ErrnoException e){
                // The TUN is non-blocking. A full queue can be retried by the DNS client or TCP endpoint.
                failed=e.errno!=OsConstants.EAGAIN;
            }catch(IOException e){failed=true;}}
        if(failed)main.post(()->{if(tunnel==owner&&!stopping)stop("网络接口写入失败，已退出过滤");});
    }
    private void persist() {
        if (store == null) return;
        synchronized (historyLock) {
            if (savedQueries == queries.get()) return;
            savedQueries = queries.get();
            store.counters(savedQueries, blocks.get(), recent);
        }
    }
    private static String readable(Exception e){String message=e.getMessage();return message==null?e.getClass().getSimpleName():message;}
    private void stop(String message){
        if(Looper.myLooper()!=main.getLooper()){
            main.post(()->stop(message));
            return;
        }
        if(stopping)return;
        release();
        if(store!=null){store.enabled(false);store.message(message);}
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        if(active==this)active=null;
    }
    private synchronized void release(){
        synchronized(writeLock){
            if(stopping)return;
            stopping=true;
            ready=false;
            ParcelFileDescriptor fd=tunnel;
            tunnel=null;
            if(fd!=null)try{fd.close();}catch(IOException ignored){}
        }
        if (loop != null && loop != Thread.currentThread()) loop.interrupt();
        BypassChange pending=pendingBypass.getAndSet(null);
        if(pending!=null)report(pending,"过滤已停止，未应用这次变更");
        if(tcp!=null)tcp.close();
        workers.shutdownNow();
        listWorker.shutdownNow();
        persist();
    }
    @Override public void onRevoke(){stop("系统已撤销 VPN 授权或已切换到其他 VPN");}
    @Override public void onDestroy(){
        boolean interrupted = active == this && !stopping;
        release();
        if (interrupted) {
            store.enabled(false);
            store.message("过滤服务已中断，系统已接管网络，请重新开启");
        }
        unregisterNetworkCallback(networkCallback);
        if(Build.VERSION.SDK_INT>=31)unregisterNetworkCallback(bestNetworkCallback);
        if(active==this)active=null;
        super.onDestroy();
    }

    private void unregisterNetworkCallback(ConnectivityManager.NetworkCallback callback){
        if(connectivity==null)return;
        try{connectivity.unregisterNetworkCallback(callback);}
        catch(RuntimeException ignored){/* Registration may not have completed. */}
    }
}

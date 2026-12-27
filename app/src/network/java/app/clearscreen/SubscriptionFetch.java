package app.clearscreen;

import java.io.*;
import java.net.URL;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.net.ssl.HttpsURLConnection;

final class SubscriptionFetch {
    interface Opener { HttpsURLConnection open(URL location) throws IOException; }

    private static final ScheduledThreadPoolExecutor WATCHDOG=new ScheduledThreadPoolExecutor(1,task->{
        Thread t=new Thread(task,"subscription-timeout");
        t.setDaemon(true);
        return t;
    });
    static {
        WATCHDOG.setRemoveOnCancelPolicy(true);
        WATCHDOG.setKeepAliveTime(30,TimeUnit.SECONDS);
        WATCHDOG.allowCoreThreadTimeOut(true);
    }

    static String get(String url) throws IOException {return get(url,()->true);}
    static String get(String url,BooleanSupplier allowed) throws IOException {
        return get(url,allowed,location->(HttpsURLConnection)location.openConnection(),25_000);
    }

    static String get(String url,BooleanSupplier allowed,Opener opener,long budgetMs) throws IOException {
        URL location=new URL(url);
        long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(budgetMs);
        Thread owner=Thread.currentThread();
        AtomicReference<HttpsURLConnection> active=new AtomicReference<>();
        AtomicReference<InputStream> reading=new AtomicReference<>();
        AtomicBoolean cancelled=new AtomicBoolean();
        BooleanSupplier live=()->!cancelled.get()&&allowed.getAsBoolean();
        // Reading a slow trickle can outlive every per-read timeout. Interrupt blocking I/O too.
        Runnable abort=()->{
            if(!cancelled.compareAndSet(false,true))return;
            HttpsURLConnection current=active.getAndSet(null);
            try{if(current!=null)current.disconnect();}
            finally{
                InputStream input=reading.getAndSet(null);
                if(input!=null)try{input.close();}catch(IOException ignored){}
            }
        };
        ScheduledFuture<?> timeout=WATCHDOG.schedule(abort,budgetMs,TimeUnit.MILLISECONDS);
        ScheduledFuture<?> cancel=WATCHDOG.scheduleWithFixedDelay(()->{
            if(owner.isInterrupted()||!allowed.getAsBoolean())abort.run();
        },100,100,TimeUnit.MILLISECONDS);
        try{
            for(int i=0;i<5;i++){
                if(!"https".equals(location.getProtocol())||location.getUserInfo()!=null||location.getRef()!=null)
                    throw new IOException("需要 HTTPS 公开订阅地址");
                remaining(live,deadline,10000);
                HttpsURLConnection c=opener.open(location);
                active.set(c);
                try{
                    c.setInstanceFollowRedirects(false);
                    c.setConnectTimeout(remaining(live,deadline,10000));
                    c.setReadTimeout(remaining(live,deadline,15000));
                    int code=c.getResponseCode();
                    remaining(live,deadline,15000);
                    if(code>=300&&code<400&&c.getHeaderField("Location")!=null){
                        location=new URL(location,c.getHeaderField("Location"));
                        continue;
                    }
                    if(code!=200)throw new IOException("订阅返回 HTTP "+code);
                    try(InputStream in=c.getInputStream();ByteArrayOutputStream b=new ByteArrayOutputStream()){
                        reading.set(in);
                        byte[] buf=new byte[8192];
                        while(true){
                            remaining(live,deadline,15000);
                            int n=in.read(buf);
                            if(n==-1)break;
                            if(n==0)throw new IOException("订阅读取中断");
                            if(b.size()+n>4*1024*1024)throw new IOException("文件超过 4 MB");
                            b.write(buf,0,n);
                        }
                        remaining(live,deadline,15000);
                        return b.toString("UTF-8");
                    }finally{reading.set(null);}
                }finally{if(active.compareAndSet(c,null))c.disconnect();}
            }
            throw new IOException("订阅重定向次数过多");
        }finally{cancel.cancel(false);timeout.cancel(false);}
    }

    private static int remaining(BooleanSupplier allowed,long deadline,int cap) throws IOException {
        long nanos=deadline-System.nanoTime();
        if(nanos<=0||Thread.currentThread().isInterrupted()||!allowed.getAsBoolean())
            throw new IOException("订阅读取已取消或超时");
        return (int)Math.min(cap,Math.max(1,TimeUnit.NANOSECONDS.toMillis(nanos)));
    }
}

package app.clearscreen;

import android.content.*;
import android.os.Build;
import org.json.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public final class Store {
    static final String NOT_APPLIED="not_applied";
    private static final Object JOURNAL_LOCK=new Object();
    private static final Object RULE_LOCK=new Object();
    private static final Object CHANNEL_LOCK=new Object();
    private static volatile Object channelGeneration=new Object();
    private static final Object SKIP_HISTORY_LOCK=new Object();
    private final Context context;
    private String cachedRulesJson;
    private List<CustomSkipRule> cachedRules = Collections.emptyList();
    public Store(Context c){context=c.getApplicationContext();}
    public String asset(String name){try(var in=context.getAssets().open(name);var out=new java.io.ByteArrayOutputStream()){byte[] buffer=new byte[8192];int n;while((n=in.read(buffer))!=-1)out.write(buffer,0,n);return new String(out.toByteArray(),StandardCharsets.UTF_8);}catch(Exception e){throw new IllegalStateException("规则文件无法读取",e);}}
    public Policy policy(){try{return new Policy(new JSONObject(asset("policy.json")));}catch(JSONException e){throw new IllegalStateException(e);}}
    private SharedPreferences prefs(){return context.getSharedPreferences("local-ledger",Context.MODE_PRIVATE);}
    boolean allowBiliFeedback(){return prefs().getBoolean("bilibili-ad-feedback",false);}
    void setAllowBiliFeedback(boolean on){prefs().edit().putBoolean("bilibili-ad-feedback",on).apply();}
    boolean allowAdDislike(){return prefs().getBoolean("allow-ad-dislike",false);}
    boolean allowCoolapkFeedback(){return prefs().getBoolean("coolapk-ad-feedback",false);}
    void setAllowCoolapkFeedback(boolean enabled){prefs().edit().putBoolean("coolapk-ad-feedback",enabled).apply();}
    void setAllowAdDislike(boolean enabled){prefs().edit().putBoolean("allow-ad-dislike",enabled).apply();}
    boolean hideRecents(){return prefs().getBoolean("hide-task-card",false);}
    void setHideRecents(boolean hidden){prefs().edit().putBoolean("hide-task-card",hidden).apply();}
    public boolean splashEnabled(){return prefs().getBoolean("splash-enabled",false);}
    public void setSplashEnabled(boolean enabled){
        prefs().edit().remove("widget-paused").putBoolean("splash-enabled",enabled).apply();
        if(!enabled)MissedAdCapture.LOCAL.settingsChanged(this);
        ScreenWidget.refresh(context);
    }
    public boolean popupEnabled(){return prefs().getBoolean("popup-enabled",false);}
    boolean swipeAdsEnabled(){return prefs().getBoolean("swipe-ads",true);}
    void setSwipeAdsEnabled(boolean enabled){prefs().edit().putBoolean("swipe-ads",enabled).apply();}
    public void setPopupEnabled(boolean enabled){
        prefs().edit().remove("widget-paused").putBoolean("popup-enabled",enabled).apply();
        if(!enabled)MissedAdCapture.LOCAL.settingsChanged(this);
        ScreenWidget.refresh(context);
    }
    boolean pausedFromWidget(){return prefs().getInt("widget-paused",0)!=0;}
    boolean toggleFromWidget(){
        int selected=(splashEnabled()?1:0)|(popupEnabled()?2:0);
        int resume=prefs().getInt("widget-paused",0);
        if(selected==0&&resume==0)return false;
        prefs().edit().putInt("widget-paused",selected)
                .putBoolean("splash-enabled",selected==0&&(resume&1)!=0)
                .putBoolean("popup-enabled",selected==0&&(resume&2)!=0).apply();
        if(selected!=0)MissedAdCapture.LOCAL.finish();
        ScreenWidget.refresh(context);
        return true;
    }
    void enableAdFeatures(boolean splash, boolean popup){
        SharedPreferences.Editor edit=prefs().edit().remove("widget-paused");
        if(splash)edit.putBoolean("splash-enabled",true);
        if(popup)edit.putBoolean("popup-enabled",true);
        edit.apply();
        ScreenWidget.refresh(context);
    }
    public boolean skipToastEnabled(){return prefs().getBoolean("skip-toast",true);}
    public void setSkipToastEnabled(boolean enabled){prefs().edit().putBoolean("skip-toast",enabled).apply();}
    boolean updateChecksEnabled(){return context.getResources().getBoolean(R.bool.network_filter_available)
            &&prefs().getBoolean("update-checks",true);}
    void setUpdateChecksEnabled(boolean enabled){prefs().edit().putBoolean("update-checks",enabled).apply();}
    long lastUpdateCheck(){return prefs().getLong("last-update-success",0);}
    void noteUpdateCheck(long now){prefs().edit().putLong("last-update-success",now).apply();}
    long lastUpdateAttempt(){return prefs().getLong("last-update-attempt",0);}
    void noteUpdateAttempt(long now){prefs().edit().putLong("last-update-attempt",now).apply();}
    ReleaseUpdates.Info cachedRelease(){
        SharedPreferences data=prefs();
        String saved=data.getString("public-release-info","");
        if(saved.isEmpty())return null;
        ReleaseUpdates.Source source=ReleaseUpdates.Source.restore(data.getString("public-release-source",""),
                data.getBoolean("public-release-download-via-api",false));
        try{return ReleaseUpdates.parse(saved,source);}
        catch(java.io.IOException ignored){return null;}
    }
    void cacheRelease(ReleaseUpdates.Info release){
        JSONObject info=new JSONObject();
        CleanerService.put(info,"schema",1);
        CleanerService.put(info,"versionCode",release.versionCode);
        CleanerService.put(info,"versionName",release.versionName);
        CleanerService.put(info,"notes",release.notes);
        prefs().edit().putString("public-release-info",info.toString())
                .putString("public-release-source",release.source.name())
                .putBoolean("public-release-download-via-api",release.source==ReleaseUpdates.Source.API).apply();
    }
    boolean keepsSkipDetails(){
        SharedPreferences data=prefs();
        return data.getBoolean("keep-skip-details",data.contains("splash-history")||data.contains("popup-history"));
    }
    void setKeepSkipDetails(boolean enabled){
        synchronized(SKIP_HISTORY_LOCK){
            SharedPreferences.Editor update=prefs().edit().putBoolean("keep-skip-details",enabled);
            if(!enabled){
                CleanerService service=CleanerService.get();
                if(service!=null)service.health.clear();
                new LocalTrends(context).removeAppDetails();
                update.remove("splash-history").remove("popup-history");
                for(String key:prefs().getAll().keySet())if(key.startsWith("ad-stat:"))update.remove(key);
            }
            update.apply();
        }
    }
    public boolean skipKeepAliveEnabled(){return prefs().getBoolean("skip-keep-alive",false);}
    public void setSkipKeepAliveEnabled(boolean enabled){prefs().edit().putBoolean("skip-keep-alive",enabled).apply();}
    public Set<String> mediaAssistEnabled(){return new HashSet<>(prefs().getStringSet("media-assist-enabled",Collections.emptySet()));}
    public void setMediaAssistEnabled(Set<String> enabled){prefs().edit().putStringSet("media-assist-enabled",new HashSet<>(enabled)).apply();}
    public Set<String> skipExcluded(String mode){return new HashSet<>(prefs().getStringSet(mode+"-only-excluded",Collections.emptySet()));}
    boolean isSkipExcluded(String mode,String pkg){
        return prefs().getStringSet(mode+"-only-excluded",Collections.emptySet()).contains(pkg);
    }
    public void setSkipExcluded(String mode,Set<String> packages){
        prefs().edit().putStringSet(mode+"-only-excluded",new HashSet<>(packages)).apply();
        MissedAdCapture.LOCAL.settingsChanged(this);
    }
    synchronized List<CustomSkipRule> customSkipRules(){
        List<CustomSkipRule> local=readLocalRules();
        if(local==null)throw new IllegalArgumentException("本机规则无法读取，请在自定义规则页还原备份");
        return local;
    }
    // Keep the original document, including invalid bytes. Never treat a failed
    // read as an editable empty list or reparse it on each accessibility event.
    private List<CustomSkipRule> readLocalRules(){
        String json=ruleBackupSnapshot();
        if(!json.equals(cachedRulesJson)){
            try{
                cachedRules=json.isEmpty()?Collections.emptyList():Collections.unmodifiableList(CustomSkipRule.parse(json));
            }catch(IllegalArgumentException invalid){cachedRules=null;}
            cachedRulesJson=json;
        }
        return cachedRules;
    }
    private String lastSources;
    private Map<String,android.util.Pair<String,Set<String>>> lastConditions;
    private List<CustomSkipRule> lastLocal, effective;
    private List<CustomSkipRule> indexedRules;
    private final java.util.Map<String,List<CustomSkipRule>> rulesByApp=new java.util.HashMap<>();
    synchronized List<CustomSkipRule> activeRules(String pkg){
        List<CustomSkipRule> all=activeRules();
        if(indexedRules!=all){
            rulesByApp.clear();
            for(CustomSkipRule rule:all)rulesByApp.computeIfAbsent(rule.pkg,k->new java.util.ArrayList<>()).add(rule);
            indexedRules=all;
        }
        return rulesByApp.getOrDefault(pkg,Collections.emptyList());
    }
    synchronized List<CustomSkipRule> activeRules(){
        List<CustomSkipRule> local=readLocalRules();
        // Local pauses override subscriptions. Do not resurrect a paused
        // subscription duplicate when its local override cannot be loaded.
        if(local==null)return Collections.emptyList();
        String sources=CommunityRules.saved(context);
        if(lastLocal!=local||!sources.equals(lastSources)){
            try{
                JSONObject rows=new JSONObject(sources);
                Map<String,android.util.Pair<String,Set<String>>> conditions=CommunityRules.conditions(rows);
                if(lastLocal==local&&conditions.equals(lastConditions)){
                    lastSources=sources;
                    return effective;
                }
                lastConditions=conditions;
                effective=conditions.isEmpty()?local:CommunityRules.active(rows,local);
            }
            catch(JSONException|IllegalArgumentException e){lastConditions=null;effective=local;}
            if(effective.stream().anyMatch(rule->rule.paused)){
                List<CustomSkipRule> enabled=new ArrayList<>();
                for(CustomSkipRule rule:effective)if(!rule.paused)enabled.add(rule);
                effective=Collections.unmodifiableList(enabled);
            }
            lastLocal=local;lastSources=sources;
        }
        return effective;
    }
    synchronized void saveCustomSkipRules(List<CustomSkipRule> rules){
        String json=CustomSkipRule.export(rules);
        CustomSkipRule.parse(json);
        synchronized(RULE_LOCK){PreferenceWrites.commit(prefs(),"规则保存失败","custom-skip-rules",json);}
    }
    public synchronized void saveCustomSkipRules(List<CustomSkipRule> expected,List<CustomSkipRule> next){
        synchronized(RULE_LOCK){
            if(expected==null||!CustomSkipRule.export(expected).equals(CustomSkipRule.export(customSkipRules())))
                throw new IllegalStateException("规则已更新，请返回后重试");
            saveCustomSkipRules(next);
        }
    }
    // A backup can replace a corrupt local document that can no longer be parsed.
    String ruleBackupSnapshot(){
        synchronized(RULE_LOCK){return prefs().getString("custom-skip-rules","");}
    }
    synchronized void restoreCustomSkipRules(String expected,List<CustomSkipRule> next){
        synchronized(RULE_LOCK){
            if(!ruleBackupSnapshot().equals(expected))throw new IllegalStateException("规则已更新，请重新预览备份");
            saveCustomSkipRules(next);
        }
    }
    synchronized void setLocalRulePaused(CustomSkipRule selected,boolean paused){
        synchronized(RULE_LOCK){
            List<CustomSkipRule> next=new ArrayList<>(customSkipRules());
            if(!next.contains(selected))throw new IllegalStateException("规则已变更，请重新打开列表");
            for(int i=0;i<next.size();i++){
                CustomSkipRule row=next.get(i);
                if(row==selected||selected.sequenceIndex>=0&&row.sequenceIndex>=0&&row.pkg.equals(selected.pkg))
                    next.set(i,row.withPaused(paused));
            }
            saveCustomSkipRules(next);
        }
    }
    public Set<String> splashExcluded(){return new HashSet<>(prefs().getStringSet("splash-excluded",Collections.emptySet()));}
    boolean isSplashExcluded(String pkg){
        return prefs().getStringSet("splash-excluded",Collections.emptySet()).contains(pkg);
    }
    public void setSplashExcluded(Set<String> packages){
        prefs().edit().putStringSet("splash-excluded",new HashSet<>(packages)).apply();
        MissedAdCapture.LOCAL.settingsChanged(this);
    }
    public synchronized void recordSplash(String pkg,boolean confirmed){
        recordSkip("splash",pkg,confirmed,false);
    }
    void recordPopup(String pkg,boolean confirmed){recordPopup(pkg,confirmed,false);}
    void recordPopup(String pkg,boolean confirmed,boolean swipe){recordSkip("popup",pkg,confirmed,swipe);}
    private void recordSkip(String kind,String pkg,boolean confirmed,boolean swipe){
        synchronized(SKIP_HISTORY_LOCK){
            String history=kind+"-history",count=kind+"-confirmed";
            SharedPreferences data=prefs();
            SharedPreferences.Editor update=data.edit();
            if(keepsSkipDetails()){
                String stat="ad-stat:"+kind+":"+pkg;
                if(confirmed)update.putLong(stat,data.getLong(stat,0)+1);
                update.putLong(stat+":last",System.currentTimeMillis());
                JSONArray old=read(history),next=new JSONArray();JSONObject item=new JSONObject();
                CleanerService.put(item,"package",pkg);CleanerService.put(item,"confirmed",confirmed);
                if(swipe)CleanerService.put(item,"swipe",true);
                CleanerService.put(item,"time",System.currentTimeMillis());next.put(item);
                for(int i=0;i<Math.min(19,old.length());i++)next.put(old.opt(i));
                update.putString(history,next.toString());
            }
            if(confirmed){
                update.putLong(count,data.getLong(count,0)+1);
                new LocalTrends(context).record(System.currentTimeMillis(),kind,1,keepsSkipDetails()?pkg:null,swipe);
            }
            update.apply();
            if(confirmed)ScreenWidget.refresh(context);
        }
    }
    long confirmedFor(String pkg,String mode){return prefs().getLong("ad-stat:"+mode+":"+pkg,0);}
    long lastAttemptFor(String pkg){return Math.max(prefs().getLong("ad-stat:splash:"+pkg+":last",0),prefs().getLong("ad-stat:popup:"+pkg+":last",0));}
    void clearAdDetails(String mode){
        synchronized(SKIP_HISTORY_LOCK){
            new LocalTrends(context).removeAppDetails(mode);
            SharedPreferences.Editor edit=prefs().edit().remove(mode+"-history");
            for(String k:prefs().getAll().keySet())if(k.startsWith("ad-stat:"+mode+":"))edit.remove(k);
            edit.apply();
        }
    }
    public long splashCount(){return prefs().getLong("splash-confirmed",0);}
    AdSessions.Sink adSessionSink() {
        return new AdSessions.Sink() {
            public void record(AdSessions.Metric metric){
                incrementSessionValue(metric.name(),1);
                if(metric==AdSessions.Metric.NO_SAFE_EXIT||metric==AdSessions.Metric.UNCERTAIN
                        ||metric==AdSessions.Metric.MISCLICK_REPORTED)
                    new LocalTrends(context).record(System.currentTimeMillis(),metric.name(),1,null);
            }
            public void saved(long millis){new LocalTrends(context).record(System.currentTimeMillis(),"savedMs",millis,null);}
            public void latency(long millis){incrementSessionValue("LATENCY_TOTAL_MS",millis);}
        };
    }
    private void incrementSessionValue(String name,long increment){
        synchronized(SKIP_HISTORY_LOCK){
            SharedPreferences p=prefs();String key="observed-session:"+name;
            p.edit().putLong(key,p.getLong(key,0)+increment).apply();
        }
    }
    long sessionValue(String name){return prefs().getLong("observed-session:"+name,0);}
    public long popupCount(){return prefs().getLong("popup-confirmed",0);}
    public String lastRun(){return prefs().getString("last-run","");}
    public void setLastRun(String value){if(!prefs().edit().putString("last-run",value).commit())throw new IllegalStateException("记录保存失败");}
    private Object recordLock(String key){
        if("journal".equals(key)||"scan".equals(key))return JOURNAL_LOCK;
        if("channels".equals(key))return CHANNEL_LOCK;
        return this;
    }
    public JSONArray read(String key){
        String raw;
        synchronized(recordLock(key)){raw=prefs().getString(key,"[]");}
        try{return new JSONArray(raw);}catch(JSONException e){throw new IllegalStateException("本地记录损坏，已停止操作",e);}
    }
    public void save(String key,JSONArray value){
        synchronized(recordLock(key)){
            if("channels".equals(key))channelGeneration=new Object();
            PreferenceWrites.commit(prefs(),"记录保存失败，已停止操作",key,value.toString());
        }
    }
    static Object channelGeneration(){return channelGeneration;}
    void saveObservedChannels(Object generation,java.util.function.BooleanSupplier connected,JSONArray value){
        synchronized(CHANNEL_LOCK){
            if(generation!=channelGeneration||!connected.getAsBoolean())return;
            PreferenceWrites.commit(prefs(),"渠道保存失败","channels",value.toString());
        }
    }
    public List<Rule> allRules(){try{JSONArray a=new JSONArray(asset("rules.json"));List<Rule> r=new ArrayList<>();for(int i=0;i<a.length();i++)r.add(new Rule(a.getJSONObject(i)));return r;}catch(JSONException e){throw new IllegalStateException(e);}}
    public List<Rule> available(){List<Rule> result=new ArrayList<>();for(Rule r:allRules())if(r.matches(Build.MANUFACTURER,Build.BRAND)){for(Route route:r.routes)if(packageVersion(route.pkg)>=0){result.add(r);break;}}return result;}
    public List<Rule> plan(){
        List<Rule> result=new ArrayList<>();
        boolean channelsSupported=Build.VERSION.SDK_INT>=Build.VERSION_CODES.O;
        for(Rule rule:available())if(!rule.manual&&(channelsSupported||!rule.notification()))result.add(rule);
        if(!channelsSupported)return result;
        Policy policy=policy();
        JSONArray channels=read("channels");
        for(int i=0;i<channels.length();i++){
            JSONObject entry=channels.optJSONObject(i);
            if(entry==null||entry.optBoolean("uncertain"))continue;
            Rule rule=new Rule(entry);
            if(rule.notification()&&packageVersion(rule.pkg)>=0
                    &&policy.classify(rule.channelName,rule.channelId,rule.pkg,rule.channelApp).recommended()
                    &&!policy.criticalNotification(rule.channelName))result.add(rule);
        }
        return result;
    }
    public List<Rule> retryRules(){return CleanerService.retryTargets(plan(),read("scan"),false);}
    public List<Rule> resumeRules(){return CleanerService.resumableTargets(plan(),read("scan"));}
    public List<Rule> retrySelection(JSONObject item){return CleanerService.retrySelection(plan(),read("scan"),item);}
    public List<JSONObject> restorable(){
        List<JSONObject> result=new ArrayList<>();
        JSONArray journal=read("journal");
        Set<List<String>> seen=new HashSet<>();
        for(int i=journal.length()-1;i>=0;i--){
            JSONObject entry=journal.optJSONObject(i),rule=entry==null?null:entry.optJSONObject("rule");
            if(rule==null||entry.optString("id").isEmpty())continue;
            if(NOT_APPLIED.equals(entry.optString("status")))continue;
            if(Build.VERSION.SDK_INT<Build.VERSION_CODES.O&&!rule.optString("channelId").isEmpty())continue;
            List<String> key=Arrays.asList(rule.optString("package"),rule.optString("id"),entry.optString("label"));
            if(seen.add(key)&&!entry.optString("status").equals("restored"))result.add(entry);
        }
        return result;
    }
    public String appVersion(){try{return context.getPackageManager().getPackageInfo(context.getPackageName(),0).versionName;}catch(Exception e){return "未知版本";}}
    private JSONObject profile(){try{JSONArray a=new JSONArray(asset("device-profiles.json"));for(int i=0;i<a.length();i++){JSONObject p=a.getJSONObject(i);if(!Rule.strings(p.optJSONArray("brands")).stream().anyMatch(b->b.equalsIgnoreCase(Build.BRAND)||b.equalsIgnoreCase(Build.MANUFACTURER)))continue;for(String model:Rule.strings(p.optJSONArray("models")))if(model.equalsIgnoreCase(Build.MODEL)||model.equalsIgnoreCase(Build.DEVICE))return p;}}catch(JSONException e){throw new IllegalStateException(e);}return new JSONObject();}
    public String deviceName(){return profile().optString("name",Build.MANUFACTURER+" "+Build.MODEL);}
    public String deviceDescription(){
        String family;
        switch(PermissionAccess.family()){
            case "coloros": family="ColorOS / 系列系统"; break;
            case "honor": family="MagicOS"; break;
            case "xiaomi": family="MIUI / HyperOS"; break;
            case "vivo": family="OriginOS / Funtouch OS"; break;
            case "meizu": family="Flyme"; break;
            case "samsung": family="三星系统"; break;
            case "huawei": family="华为 Android 兼容系统"; break;
            default: family=""; break;
        }
        return (family.isEmpty()?"":family+" · ")+"Android "+Build.VERSION.RELEASE;
    }
    public JSONObject deviceInfo(){JSONObject out=new JSONObject();try{out.put("name",deviceName());out.put("manufacturer",Build.MANUFACTURER);out.put("brand",Build.BRAND);out.put("model",Build.MODEL);out.put("device",Build.DEVICE);out.put("android",Build.VERSION.RELEASE);out.put("sdk",Build.VERSION.SDK_INT);out.put("display",Build.DISPLAY);out.put("fingerprint",Build.FINGERPRINT);out.put("securityPatch",Build.VERSION.SECURITY_PATCH);out.put("oemVerified",false);JSONObject packages=new JSONObject();for(Rule r:available())for(Route route:r.routes){if(packageVersion(route.pkg)>=0)packages.put(route.pkg,packageVersion(route.pkg));if(packageVersion(route.finalPackage())>=0)packages.put(route.finalPackage(),packageVersion(route.finalPackage()));}out.put("targetPackageVersions",packages);}catch(JSONException e){throw new IllegalStateException(e);}return out;}
    public long packageVersion(String pkg){try{android.content.pm.PackageInfo info=context.getPackageManager().getPackageInfo(pkg,0);return Build.VERSION.SDK_INT>=28?info.getLongVersionCode():info.versionCode;}catch(Exception e){return -1;}}
    // Collect version and install time from the same package snapshot. A reinstall
    // can reuse the old version code and all notification channel identifiers.
    JSONObject routeStamp(Rule rule){
        Set<String> packages=new LinkedHashSet<>();
        packages.add(rule.pkg);
        for(Route route:rule.routes){
            packages.add(route.pkg);
            packages.add(route.foreground);
            packages.addAll(route.destinations);
        }
        JSONObject versions=new JSONObject(),installed=new JSONObject(),stamp=new JSONObject();
        for(String pkg:packages){
            try{
                android.content.pm.PackageInfo info=context.getPackageManager().getPackageInfo(pkg,0);
                long version=Build.VERSION.SDK_INT>=28?info.getLongVersionCode():info.versionCode;
                CleanerService.put(versions,pkg,version);
                if(info.firstInstallTime>0)CleanerService.put(installed,pkg,info.firstInstallTime);
            }catch(android.content.pm.PackageManager.NameNotFoundException|SecurityException unavailable){
                // Some OEM route components may be hidden from package queries.
            }
        }
        CleanerService.put(stamp,"build",Build.FINGERPRINT);
        CleanerService.put(stamp,"packageVersion",versions.optLong(rule.pkg,-1));
        CleanerService.put(stamp,"routeVersions",versions);
        CleanerService.put(stamp,"routeInstalls",installed);
        CleanerService.put(stamp,"time",System.currentTimeMillis());
        return stamp;
    }
    public String prepare(Rule rule,String label,boolean before,boolean after){
        return prepare(rule,label,before,after,null,null);
    }
    String prepare(Rule rule,String label,boolean before,boolean after,JSONArray scan,
                   java.util.function.Consumer<String> checkpoint){
        synchronized(JOURNAL_LOCK){
            String id=UUID.randomUUID().toString();JSONArray a=read("journal");JSONObject j=routeStamp(rule);
            try{
                j.put("id",id).put("rule",rule.json()).put("label",label).put("before",before)
                        .put("after",after).put("status","pending")
                        .put("message","操作前已保存原值");
                a.put(j);
                if(scan==null)save("journal",a);
                else{
                    checkpoint.accept(id);
                    PreferenceWrites.commit(prefs(),"记录保存失败，已停止操作","journal",a.toString(),"scan",scan.toString());
                }
                return id;
            }catch(JSONException e){throw new IllegalStateException(e);}
        }
    }
    public void finish(String id,String status,String message){
        synchronized(JOURNAL_LOCK){
            JSONArray journal=read("journal");
            for(int i=0;i<journal.length();i++){
                JSONObject entry=journal.optJSONObject(i);
                if(entry==null||!id.equals(entry.optString("id")))continue;
                try{entry.put("status",status);entry.put("message",message);entry.put("updated",System.currentTimeMillis());}
                catch(JSONException e){throw new IllegalStateException(e);}
                save("journal",journal);
                return;
            }
            throw new IllegalStateException("未找到原始改动记录，已停止操作");
        }
    }
    public String export(){
        JSONObject root=new JSONObject();
        try{
            root.put("app","净屏 "+appVersion());
            root.put("device",deviceInfo());
            root.put("permissions",PermissionAccess.diagnostics(context));
            if(context.getResources().getBoolean(R.bool.network_filter_available)){
                JSONObject network=new JSONObject();
                network.put("running",AdFilterService.running());
                network.put("status",new FilterStore(context).message());
                network.put("blockedDnsRequests",AdFilterService.blocked(context));
                root.put("networkFilter",network);
            }
            root.put("splashEnabled",splashEnabled());
            root.put("splashConfirmed",splashCount());
            root.put("lastRun",lastRun());
            root.put("journal",read("journal"));
            root.put("scan",read("scan"));
        }catch(JSONException e){throw new IllegalStateException(e);}
        return root.toString();
    }
    public String exportText(){try{return new JSONObject(export()).toString(2);}catch(JSONException e){throw new IllegalStateException(e);}}
    String compactDiagnosticReport() {
        try {
            JSONObject report = new JSONObject();
            report.put("app", "净屏 " + appVersion());
            report.put("manufacturer", Build.MANUFACTURER);
            report.put("model", Build.MODEL);
            report.put("android", Build.VERSION.RELEASE);
            report.put("sdk", Build.VERSION.SDK_INT);
            report.put("systemBuild", Build.DISPLAY);
            report.put("permissions", PermissionAccess.diagnostics(context));
            report.put("lastRun", lastRun());
            JSONArray scan = read("scan");
            JSONArray results = new JSONArray();
            for (int i = 0; i < scan.length(); i++) {
                JSONObject row = scan.optJSONObject(i);
                JSONObject rule = row == null ? null : row.optJSONObject("rule");
                if (rule == null) continue;
                JSONObject result = new JSONObject();
                result.put("id", rule.optString("id"));
                result.put("group", rule.optString("title"));
                result.put("package", rule.optString("package"));
                for (String key : Arrays.asList("label", "status", "message", "reason", "route", "routePackage",
                        "attemptCount", "attempts")) if (row.has(key)) result.put(key, row.get(key));
                results.put(result);
            }
            report.put("results", results);
            return report.toString(2);
        } catch (JSONException e) { throw new IllegalStateException("诊断报告暂时无法生成", e); }
    }
}

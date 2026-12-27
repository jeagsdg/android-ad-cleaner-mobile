package app.clearscreen;

import android.content.Context;

/** State adapter for shared screens. The offline APK has no VPN service. */
final class AdFilterService {
    static final String STOP = "app.clearscreen.FILTER_STOP";
    static final AdFilterService active = null;

    private AdFilterService() { }

    static java.util.Set<String> selectedBypassedApps(Context context){
        return new FilterStore(context).bypassedApps();
    }
    static synchronized void setAppBypass(Context context,String pkg,boolean bypass,java.util.function.Consumer<String> result){
        changeBypass(context,next->{if(bypass)next.add(pkg);else next.remove(pkg);},result);
    }
    static synchronized void changeBypass(Context context,java.util.function.Consumer<java.util.Set<String>> edit,
                                          java.util.function.Consumer<String> result){
        java.util.Set<String> next=selectedBypassedApps(context);
        edit.accept(next);
        saveBypassedApps(context,next,result);
    }
    static synchronized void saveBypassedApps(Context context,java.util.Set<String> packages,java.util.function.Consumer<String> result){
        new FilterStore(context).setBypassedApps(packages);
        new android.os.Handler(android.os.Looper.getMainLooper()).post(()->result.accept("已保存"));
    }
    static boolean running() { return false; }
    static String sourceStatus(){return "纯离线版不运行网络过滤";}
    static String sourceFor(String host){return "";}
    static String health() { return "offline build"; }
    static long blocked(Context context) { return 0; }
    static java.util.Map<String,FilterStore.Match> recentSnapshot() { return null; }
    static boolean clearRecent() { return false; }
    static void setKeepDomainDetails(Context context, boolean enabled) {
        new FilterStore(context).setKeepDomainDetails(enabled);
    }
}

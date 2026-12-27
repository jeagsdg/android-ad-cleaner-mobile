package app.clearscreen;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

/** Keep the app named in a confirmation dialog bound to the same installation and entry point. */
final class LaunchTarget {
    final String pkg;
    final Intent launch;
    private final Context app;
    private final String version;

    LaunchTarget(Context context,String pkg){
        this.pkg=pkg;
        app=context.getApplicationContext();
        version=version(context,pkg);
        launch=resolve(context,pkg);
    }
    static String version(Context context,String pkg){
        try{
            PackageInfo info=context.getPackageManager().getPackageInfo(pkg,0);
            if(info.firstInstallTime<=0||info.lastUpdateTime<=0)return "";
            return info.firstInstallTime+"."+info.lastUpdateTime+"|";
        }catch(PackageManager.NameNotFoundException|SecurityException unavailable){return "";}
    }
    private static Intent resolve(Context context,String pkg){
        try{return context.getPackageManager().getLaunchIntentForPackage(pkg);}
        catch(SecurityException blocked){return null;}
    }
    boolean installed(){
        return !version.isEmpty()&&version.equals(version(app,pkg));
    }
    boolean current(MainActivity screen){
        Intent now=resolve(screen,pkg);
        if(installed()
                &&(launch==null?now==null:now!=null&&launch.filterEquals(now)))return true;
        screen.toast("应用已变化，请重新选择");
        return false;
    }
}

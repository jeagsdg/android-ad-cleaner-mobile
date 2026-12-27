package app.clearscreen;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.PowerManager;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Caps the cost of probing an unchanged window. An actual content change
 * always gets an earlier look. No time estimate bypasses button verification. */
final class ScanPacing {
    enum Speed { SMART, FAST, SAVER }
    private final SharedPreferences prefs;
    private final PowerManager power;
    private final Map<String,Long> arrival=new HashMap<>();
    private Speed speed=Speed.SMART;
    private long expected=-1;
    private int quiet;
    private boolean saving;

    ScanPacing(Context context){
        prefs=context.getSharedPreferences("probe-speed",Context.MODE_PRIVATE);
        power=context.getSystemService(PowerManager.class);
    }
    Speed setting(String pkg){
        String value=prefs.getString("speed:"+pkg,null);
        if(value==null)return null;
        try{return Speed.valueOf(value);}catch(IllegalArgumentException ignored){return null;}
    }
    void configure(String pkg,Speed mode){
        if(mode==null)prefs.edit().remove("speed:"+pkg).apply();
        else prefs.edit().putString("speed:"+pkg,mode.name()).apply();
    }
    Speed effective(String pkg){
        Speed mode=setting(pkg);
        if(mode==null)mode=setting("");
        return mode==null?Speed.SMART:mode;
    }
    void begin(String pkg,boolean useHistory){
        speed=effective(pkg);
        quiet=0;
        saving=power!=null&&power.isPowerSaveMode();
        if(!useHistory)arrival.clear();
        expected=arrival.getOrDefault(pkg,-1L);
    }
    void confirmed(String pkg,long age){
        if(age<0||age>12000)return;
        Long old=arrival.get(pkg);
        arrival.put(pkg,old==null?age:(old*3+age)/4);
    }
    void changed(){quiet=0;}
    /** No meaningful change and no advertising signals. Events still shorten
     * this fallback immediately, even when a late ad replaces an ordinary page. */
    int quietGap(long age){
        if(quiet<3||age<380||speed==Speed.FAST&&!saving)return 0;
        if(expected>=0&&expected>=age-220&&expected<=age+1450)return (int)Math.max(0,expected-age-180);
        if(saving||speed==Speed.SAVER)return age<1250?480:age<3400?1000:1900;
        return age<1000?250:age<2700?520:age<5000?880:1450;
    }
    boolean hasAdHints(List<AccessibilityNodeInfo> nodes){
        if(quiet<3||speed==Speed.FAST&&!saving)return true;
        for(AccessibilityNodeInfo n:nodes){
            if(!n.isVisibleToUser())continue;
            String id=n.getViewIdResourceName();
            if(id!=null&&(id.contains("splash")||id.contains("_ad_")||id.contains(":id/ad_")
                    ||id.contains("skip")||id.contains("countdown")||id.contains("interstitial")))return true;
            if(hint(n.getText())||hint(n.getContentDescription()))return true;
        }
        return false;
    }
    private static boolean hint(CharSequence label){
        if(label==null||label.length()==0||label.length()>96)return false;
        String text=label.toString();
        return text.contains("广告")||text.contains("廣告")||text.contains("跳过")||text.contains("跳過")
                ||text.contains("推广")||text.contains("秒后")||text.contains("倒计时")||text.equalsIgnoreCase("ad")
                ||text.contains("Skip")||text.contains("skip");
    }
    int eventGap(long age){
        if(speed==Speed.SAVER||saving)return age<1200?64:140;
        if(speed==Speed.FAST)return age<1200?18:55;
        return age<900?24:age<3000?54:105;
    }
    int next(long age){
        int n=quiet++;
        if(speed==Speed.SAVER||saving)return age<1100?135:age<3200?300:600;
        if(speed==Speed.FAST)return age<1100?66:age<3000?140:260;
        if(expected>=0&&Math.abs(expected-age)<=220)return 64;
        if(age<750)return n<2?72:110;
        if(age<3000)return n>=6?270:165;
        return n>=9?530:330;
    }
}

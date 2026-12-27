package app.clearscreen;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** A scoped teaching session. Only a user-approved, version-bound control
 * fingerprint is persisted. It is never a coordinate, label, or page dump. */
final class LearnedExit {
    private static final Pattern ID=Pattern.compile("[a-z][a-z0-9_]{1,88}");
    private static final Pattern UNSAFE=Pattern.compile(
            "download|install|jump|detail|cta|market|buy|shop|play|reward|coin|next|agree|accept|more|open|privacy|delete|follow|share|order|submit|pay|login|confirm|like|sign_?in");
    private final Context context;
    private final SharedPreferences saved;
    private String teaching="",teachingVersion="";
    private long until;
    private Candidate seen;
    private String pending="";
    private String pendingKey="";
    private long reviewUntil;
    private final android.os.Handler main=new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable expire=this::cancel;

    LearnedExit(Context c){
        context=c.getApplicationContext();
        saved=context.getSharedPreferences("taught-exits",Context.MODE_PRIVATE);
    }
    void start(String pkg){
        cancel();
        if(pkg.isEmpty()||CustomSkipRule.protectedPackage(pkg))return;
        teachingVersion=LaunchTarget.version(context,pkg);
        if(teachingVersion.isEmpty())return;
        teaching=pkg;
        until=SystemClock.elapsedRealtime()+120_000;
        main.postDelayed(expire,120_000);
    }
    void cancel(){
        main.removeCallbacks(expire);
        teaching="";teachingVersion="";pending="";pendingKey="";seen=null;
    }
    String armed(){
        if(SystemClock.elapsedRealtime()>=until){teaching="";seen=null;}
        return teaching;
    }
    String suggestion(){
        if(SystemClock.elapsedRealtime()>=reviewUntil){pending="";pendingKey="";}
        return pending;
    }
    boolean approve(String pkg){
        if(pkg.isEmpty()||!pkg.equals(suggestion())||!validVersion(pkg,pendingKey))return false;
        saved.edit().putString(pkg,pendingKey).apply();
        cancel();
        return true;
    }
    void forget(String pkg){
        if(pkg.equals(teaching)||pkg.equals(pending))cancel();
        saved.edit().remove(pkg).apply();
    }
    Set<String> packages(){return new HashSet<>(saved.getAll().keySet());}
    boolean has(String pkg){return saved.contains(pkg);}
    // Only query PackageManager on the management screen and for an actual match.
    private String currentKey(String pkg){
        String key;
        try{key=saved.getString(pkg,"");}
        catch(ClassCastException malformed){key="";}
        if(!key.isEmpty()&&validVersion(pkg,key))return key;
        saved.edit().remove(pkg).apply();
        return "";
    }
    boolean hasCurrent(String pkg){return has(pkg)&&!currentKey(pkg).isEmpty();}
    private boolean validVersion(String pkg,String key){
        String stamp=LaunchTarget.version(context,pkg);
        return !stamp.isEmpty()&&key.startsWith(stamp);
    }
    static final class Candidate {
        final AccessibilityNodeInfo target;
        final String key;
        final long at;
        Candidate(AccessibilityNodeInfo target,String key){
            this.target=target;
            this.key=key;
            this.at=SystemClock.elapsedRealtime();
        }
    }
    static Candidate identify(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect screen,String activity){
        if(activity==null||activity.isEmpty()||PopupAdRules.protectedActivity(activity)||nodes.isEmpty()
                ||nodes.size()>150||screen.isEmpty())return null;
        TimedAd.Evidence evidence=TimedAd.inspect(root,nodes,screen);
        if(evidence==null||evidence.seconds>=0||AdPanel.inCollection(root,evidence.badge))return null;
        AccessibilityNodeInfo panel=AdPanel.owner(root,evidence.badge,screen);
        if(panel==null)return null;
        Rect area=PlayerAd.bounds(panel),badge=PlayerAd.bounds(evidence.badge);
        if(!area.contains(badge)||!screen.contains(badge)||badge.isEmpty())return null;
        Candidate found=null;
        for(AccessibilityNodeInfo n:nodes){
            if(!n.isVisibleToUser())continue;
            if(n.isCheckable()||n.isPassword()||n.isEditable()||n.isScrollable()
                    ||!TextUtils.equals(root.getPackageName(),n.getPackageName())
                    ||root.getWindowId()!=n.getWindowId()||TimedAd.locked(n))return null;
            if(!n.isClickable())continue;
            Rect b=PlayerAd.bounds(n);
            if(!AdPanel.corner(b,screen)||!area.contains(b)||!panel.equals(AdPanel.owner(root,n,screen)))continue;
            // If the panel has a second control in any corner, a role cannot be inferred.
            if(found!=null||n.getChildCount()!=0||!n.isEnabled()||n.isLongClickable()||Rect.intersects(b,badge)
                    ||!TextUtils.isEmpty(n.getText())||!TextUtils.isEmpty(n.getContentDescription())
                    ||AdPanel.inCollection(root,n)||!SplashSkipper.safeClickTarget(n))return null;
            String id=AdExitEvidence.resource(n);
            if(!ID.matcher(id).matches()||UNSAFE.matcher(id).find())return null;
            String corner=(b.centerX()<screen.centerX()?"L":"R")+(b.centerY()<screen.centerY()?"T":"B");
            String key=activity+"|"+AdExitEvidence.resource(panel)+"|"+id+"|"+n.getClassName()
                    +"|"+corner+"|"+(screen.width()>screen.height()?"wide":"tall");
            found=new Candidate(n,key);
        }
        if(found!=null)for(AccessibilityNodeInfo n:nodes)
            if(!n.equals(found.target)&&TextUtils.equals(n.getViewIdResourceName(),found.target.getViewIdResourceName()))return null;
        return found;
    }
    void clearFrame(){seen=null;}
    void watch(String pkg,Candidate candidate){
        seen=pkg.equals(armed())?candidate:null;
    }
    String manualClick(String pkg,AccessibilityNodeInfo source){
        Candidate frame=seen;
        seen=null;
        if(frame==null||source==null||!pkg.equals(armed())||SystemClock.elapsedRealtime()-frame.at>1400
                ||!frame.target.equals(source)||!TextUtils.equals(source.getPackageName(),pkg)
                ||!TextUtils.equals(frame.target.getViewIdResourceName(),source.getViewIdResourceName()))return "";
        if(!teachingVersion.equals(LaunchTarget.version(context,pkg))){cancel();return "";}
        return teachingVersion+frame.key;
    }
    /** A manual click is evidence only if the original ad and its target have
     * disappeared and the same app has delivered actual content. */
    boolean review(String pkg,String key,AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes){
        if(!pkg.equals(armed())||key.isEmpty()||!validVersion(pkg,key)||nodes.isEmpty())return false;
        String[] parts=key.split("\\|",-1);
        if(parts.length!=7)return false;
        boolean content=false;
        for(AccessibilityNodeInfo n:nodes){
            if(!n.isVisibleToUser())continue;
            if(n.getWindowId()!=root.getWindowId()||!TextUtils.equals(n.getPackageName(),pkg)
                    ||n.isEditable()||n.isPassword()||n.isCheckable()||TimedAd.tagged(n)||AdPanel.isLayer(n)
                    ||AdExitEvidence.layer(n)||parts[3].equals(AdExitEvidence.resource(n))
                    ||SplashSkipper.unsafeWindowNode(n,true))return false;
            if(n.getChildCount()==0&&!TextUtils.isEmpty(n.getText()))content=true;
        }
        if(!content)return false;
        cancel();
        pending=pkg;pendingKey=key;reviewUntil=SystemClock.elapsedRealtime()+300_000;
        main.postDelayed(expire,300_000);
        return true;
    }
    boolean matches(String pkg,Candidate candidate){
        if(candidate==null||!has(pkg))return false;
        return currentKey(pkg).endsWith("|"+candidate.key);
    }
}

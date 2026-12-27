package app.clearscreen;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.graphics.Rect;
import android.os.Handler;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.List;

/**
 * Android omits non-interactive containers from the usual accessibility tree.
 * Ask for the original parents only after a marked ad with a plausible corner
 * control failed normal matching. The extra hierarchy grants no click authority.
 */
final class AdHierarchy {
    private static final int EXPAND=AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
    private final AccessibilityService service;
    private final Handler main;
    private final Runnable timeout=this::restore;
    private boolean expanded;
    private long retryAfter;
    AdHierarchy(AccessibilityService service,Handler main){this.service=service;this.main=main;}

    static boolean missingParent(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect screen,
                                 TimedAd.Evidence ad){
        if(ad==null||ad.seconds>=0||nodes.size()>150||screen.isEmpty())return false;
        if(ad.source==TimedAd.Source.SDK_TIMER)return SdkExit.readyForParents(ad.badge);
        if(AdPanel.owner(root,ad.badge,screen)!=null||AdPanel.inCollection(root,ad.badge))return false;
        for(AccessibilityNodeInfo node:nodes){
            if(!node.isClickable()||!node.isVisibleToUser()||!node.isEnabled()||node.isLongClickable()
                    ||node.isCheckable()||node.isEditable()||node.isScrollable()||node.isPassword()
                    ||node.getChildCount()>5||!AdPanel.corner(PlayerAd.bounds(node),screen))continue;
            if(TimedAd.onPage(root,node,screen)&&!TimedAd.lockedControl(node)
                    &&(AdExitEvidence.weakExit(node)||AdExitEvidence.namedExit(node)
                    ||SplashSkipper.skipLabel(TimedAd.joinedCaption(node))))return true;
        }
        return false;
    }
    boolean request(long now,AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect screen,
                    TimedAd.Evidence ad,boolean teaching){
        if(expanded||now<retryAfter||!missingParent(root,nodes,screen,ad))return false;
        retryAfter=now+9000;
        if(!change(true))return false;
        expanded=true;
        // Keep the same parent available while the user reads and taps the
        // lesson. A click, window switch or screen off restores it earlier.
        main.postDelayed(timeout,teaching?SplashSkipper.WINDOW_MS:1700);
        return true;
    }
    private boolean change(boolean include){
        try{
            AccessibilityServiceInfo info=service.getServiceInfo();
            if(info==null||((info.flags&EXPAND)!=0)==include)return false;
            info.flags=include?info.flags|EXPAND:info.flags&~EXPAND;
            service.setServiceInfo(info);
            return true;
        }catch(RuntimeException unavailable){return false;}
    }
    void restore(){
        if(!expanded)return;
        main.removeCallbacks(timeout);
        expanded=false;
        change(false);
    }
    void newWindow(){restore();retryAfter=0;}
}

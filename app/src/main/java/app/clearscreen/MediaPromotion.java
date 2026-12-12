package app.clearscreen;

import android.graphics.Rect;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** In-player ads, stream banners, shake promotions and feed cards. No generic
 * video close, back gesture, swipe, rating, report or negative feedback action. */
final class MediaPromotion {
    private static final Pattern EXIT=Pattern.compile("跳过(?:本条|本次|本段|此)?广告|关闭(?:本条|本次|此)?广告|收起(?:此)?广告|隐藏(?:本条|此)?广告"
            +"|关闭(?:此)?推广|跳過廣告|關閉廣告|(?i:skip (?:this )?ads?|dismiss ad|close ad)");
    private static final Pattern EVIDENCE=Pattern.compile("广告|廣告|赞助|赞助内容|商业推广|摇一摇了解更多|扭动手机了解更多"
            +"|(?:视频|暂停|直播间)?广告\\s*(?:[0-9]{1,2}\\s*(?:秒|s))?|(?:[0-9]{1,2}秒后)?继续播放|(?i:advertisement|sponsored|ad [0-9]{1,2} of [0-9]{1,2})");
    private static final Pattern AD_REGION=Pattern.compile("(?:[a-z0-9]*_)*(?:ad|ads|advert|adview|promote|promo|sponsor|commercial|splash|pausead|adcard)(?:_[a-z0-9]+)*");
    private MediaPromotion(){}
    static AccessibilityNodeInfo find(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect screen){
        AccessibilityNodeInfo found=null;
        for(AccessibilityNodeInfo n:nodes){
            if(!TimedAd.onPage(root,n,screen))continue;
            String t=SplashSkipper.label(n.getText()),d=SplashSkipper.label(n.getContentDescription());
            if(n.isPassword()||n.isEditable()&&n.isFocused()||SplashSkipper.unsafeWindowNode(n,false))return null;
            if(!n.isEnabled()||n.isCheckable()||n.isLongClickable()||TimedAd.lockedControl(n))continue;
            if(!EXIT.matcher(t).matches()&&!EXIT.matcher(d).matches())continue;
            AccessibilityNodeInfo target=SplashSkipper.clickable(n);
            if(target==null||!TimedAd.onPage(root,target,screen)||!SplashSkipper.safeClickTarget(target)
                    ||target.isLongClickable()||TimedAd.lockedControl(target))continue;
            Rect box=PlayerAd.bounds(target);
            if(!screen.contains(box)||box.width()>screen.width()*.38||box.height()>screen.height()*.15
                    ||box.width()<12||box.height()<12||!box.contains(PlayerAd.bounds(n)))continue;
            if(!proof(root,target,screen,box))continue;
            if(found!=null&&!found.equals(target))return null;
            found=target;
        }
        return found;
    }
    private static boolean proof(AccessibilityNodeInfo root,AccessibilityNodeInfo target,Rect screen,Rect box){
        AccessibilityNodeInfo panel=target.getParent();
        for(int i=0;i<5&&panel!=null&&!panel.equals(root);i++,panel=panel.getParent()){
            if(!TimedAd.onPage(root,panel,screen)||panel.isScrollable()||panel.getCollectionInfo()!=null)return false;
            String resource=panel.getViewIdResourceName();
            if(resource==null||!resource.startsWith(root.getPackageName()+":id/"))continue;
            String id=resource.substring(resource.indexOf('/')+1).toLowerCase(Locale.ROOT);
            if(!AD_REGION.matcher(id).matches()||id.length()>96)continue;
            Rect bounds=PlayerAd.bounds(panel);
            if(!bounds.contains(box)||bounds.width()<box.width()*1.5||bounds.height()<box.height()*1.4)return false;
            boolean marker=false;
            for(AccessibilityNodeInfo n:UiDriver.walkComplete(panel)){
                if(!n.isVisibleToUser())continue;
                if(!TextUtils.equals(n.getPackageName(),target.getPackageName())||target.getWindowId()!=n.getWindowId()
                        ||n.isPassword()||n.isEditable()||n.isCheckable()||TimedAd.locked(n))return false;
                String t=SplashSkipper.label(n.getText()),d=SplashSkipper.label(n.getContentDescription());
                if(CustomSkipRule.sensitiveText(t)||CustomSkipRule.sensitiveText(d))return false;
                if(n.isClickable()||n.equals(panel))continue;
                Rect b=PlayerAd.bounds(n);
                if((EVIDENCE.matcher(t).matches()||EVIDENCE.matcher(d).matches())
                        &&screen.contains(b)&&bounds.contains(b)&&!Rect.intersects(b,box))marker=true;
            }
            return marker;
        }
        return false;
    }
}

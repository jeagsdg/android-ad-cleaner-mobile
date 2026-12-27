package app.clearscreen;

import android.graphics.Rect;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.List;
import java.util.regex.Pattern;

/** Resolves an independent close control within the same ad surface as its disclosure.
 * SDKs routinely wrap these controls in extra views, so sibling indices are not evidence. */
final class AdPanel {
    private AdPanel(){}
    private static final Pattern CONTAINER=Pattern.compile(
            "(?:[a-z0-9]+_)*(?:splash|launch_ad|opening_ad|interstitial|fullscreen_ad|ad_popup)"
            +"(?:_[a-z0-9]+)*_(?:container|root|layout|panel|view|frame|layer|dialog)");
    private static final Pattern NEUTRAL=Pattern.compile(
            "(?:(?:iv|tv|btn|img|icon|button|layout)_)?(?:skip|close|dismiss|cancel)(?:_ad|_btn|_button|_icon|_view)?");
    private static final Pattern CLOSE=Pattern.compile("×|✕|✖|╳|[xX]|关闭|關閉|关闭推广|[Cc]lose|[Dd]ismiss");
    private static final Pattern DECOR=Pattern.compile("[·|:()（）<>›»〉→秒sS0-9\\s]+|广告|廣告|[Aa][Dd]");

    static boolean inCollection(AccessibilityNodeInfo root,AccessibilityNodeInfo n){
        for(int depth=0;n!=null&&depth<48;n=n.getParent(),depth++){
            String cls=String.valueOf(n.getClassName());
            if(n.getCollectionItemInfo()!=null||n.getCollectionInfo()!=null
                    ||cls.endsWith("RecyclerView")||cls.endsWith("ListView")||cls.endsWith("GridView"))return true;
            if(n.equals(root))return false;
        }
        return true;
    }

    // The actionable parent may announce "跳过" while the actual button says "跳过并下载".
    // Inspect both channels in the same subtree already read for the click, including nested captions.
    private static final int SKIP=1, OTHER=2, PROMOTION=4;
    private static final Pattern PROMOTED_ACTION=Pattern.compile(
            "下载|下載|安装|安裝|进入游戏|進入遊戲|打开应用|打開應用|去购买|去購買|\\b(?:download|install|buy now)\\b",
            Pattern.CASE_INSENSITIVE);
    private static int captionKind(CharSequence value){
        if(TextUtils.isEmpty(value))return 0;
        String s=SplashSkipper.label(value);
        if(s.isEmpty())return 0;
        if(s.length()>100)return OTHER;
        if(PROMOTED_ACTION.matcher(s).find())return PROMOTION;
        if(SplashSkipper.skipLabel(s))return SKIP;
        return CLOSE.matcher(s).matches()||DECOR.matcher(s).matches()||TimedAd.seconds(s)>=0?0:OTHER;
    }
    static boolean conflictingCaption(List<AccessibilityNodeInfo> parts){
        int kinds=0;
        for(AccessibilityNodeInfo part:parts){
            if(!part.isVisibleToUser())continue;
            kinds|=captionKind(part.getText())|captionKind(part.getContentDescription());
            if((kinds&PROMOTION)!=0||kinds==(SKIP|OTHER))return true;
        }
        return false;
    }

    static boolean isLayer(AccessibilityNodeInfo n){
        String id=AdExitEvidence.resource(n);
        return !id.isEmpty()&&id.length()<=100&&CONTAINER.matcher(id).matches();
    }

    private static boolean identifiesExit(AccessibilityNodeInfo n){
        String text=SplashSkipper.label(n.getText());
        String desc=SplashSkipper.label(n.getContentDescription());
        if(!caption(text)||!caption(desc))return false;
        boolean named=AdExitEvidence.namedExit(n);
        if(!named&&n.getViewIdResourceName()!=null&&!NEUTRAL.matcher(AdExitEvidence.resource(n)).matches())return false;
        if(n.getChildCount()==0)return named||!text.isEmpty()||!desc.isEmpty();
        String joined=TimedAd.joinedCaption(n);
        if(!joined.isEmpty())return SplashSkipper.skipLabel(joined);
        if(n.getChildCount()!=1)return false;
        AccessibilityNodeInfo child=n.getChild(0);
        if(child==null||child.isClickable()||!child.isVisibleToUser()||child.getChildCount()!=0)return false;
        String part=SplashSkipper.label(child.getText()),alt=SplashSkipper.label(child.getContentDescription());
        return caption(part)&&caption(alt)&&(!part.isEmpty()||!alt.isEmpty()||named);
    }
    private static boolean caption(String s){
        return s.isEmpty()||s.length()<=48&&(CLOSE.matcher(s).matches()||SplashSkipper.skipLabel(s));
    }

    static AccessibilityNodeInfo owner(AccessibilityNodeInfo root,AccessibilityNodeInfo node,Rect screen){
        AccessibilityNodeInfo layer=null;
        for(int depth=0;node!=null&&depth<36;node=node.getParent(),depth++){
            if(!node.isVisibleToUser()||node.getWindowId()!=root.getWindowId()
                    ||!TextUtils.equals(root.getPackageName(),node.getPackageName())
                    ||node.isScrollable()||node.isEditable()||node.isCheckable()||node.isPassword())return null;
            if(layer==null&&isLayer(node)){
                Rect r=PlayerAd.bounds(node);
                if(r.intersect(screen)&&r.width()>=screen.width()*.70&&r.height()>=screen.height()*.54)layer=node;
            }
            if(node.equals(root))return layer;
        }
        return null;
    }
    static boolean corner(Rect b,Rect screen){
        return b.width()>=12&&b.height()>=12&&b.width()<=screen.width()*.41
                &&b.height()<=screen.height()*.16&&screen.contains(b)
                &&(b.left>=screen.centerX()||b.right<=screen.left+screen.width()*.45)
                &&(b.bottom<=screen.top+screen.height()*.28||b.top>=screen.top+screen.height()*.74);
    }
    static AccessibilityNodeInfo find(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect screen){
        AccessibilityNodeInfo layer=null,marker=null,found=null;
        for(AccessibilityNodeInfo n:nodes){
            if(!n.isVisibleToUser())continue;
            if(n.isPassword()||n.isEditable()||SplashSkipper.unsafeWindowNode(n,true)
                    ||(CustomSkipRule.sensitiveText(SplashSkipper.label(n.getText()))
                    ||CustomSkipRule.sensitiveText(SplashSkipper.label(n.getContentDescription())))
                    &&!AdExitEvidence.passiveDisclosure(n))return null;
            if(n.isClickable()||!TimedAd.tagged(n)||!screen.contains(PlayerAd.bounds(n)))continue;
            AccessibilityNodeInfo holder=n.getParent();
            if(holder!=null&&holder.isClickable()&&corner(PlayerAd.bounds(holder),screen))continue;
            AccessibilityNodeInfo parent=owner(root,n,screen);
            if(parent==null||inCollection(root,n))continue;
            if(layer!=null&&!layer.equals(parent))return null;
            layer=parent;marker=n;
        }
        if(layer==null)return null;
        Rect badge=PlayerAd.bounds(marker),area=PlayerAd.bounds(layer);
        if(badge.isEmpty()||!area.contains(badge))return null;
        for(AccessibilityNodeInfo n:nodes){
            if(!n.isVisibleToUser()||!n.isClickable()||!n.isEnabled()||n.isCheckable()||n.isLongClickable())continue;
            Rect box=PlayerAd.bounds(n);
            if(!corner(box,screen)||!area.contains(box)||Rect.intersects(box,badge)
                    ||!identifiesExit(n)||TimedAd.lockedControl(n)||!layer.equals(owner(root,n,screen))
                    ||inCollection(root,n)||!SplashSkipper.safeClickTarget(n))continue;
            if(found!=null&&!found.equals(n))return null;
            found=n;
        }
        return found;
    }
}

package app.clearscreen;

import android.graphics.Rect;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.List;
import java.util.Locale;

/** Local evidence that an exit belongs to the advertisement rather than adjacent app content. */
final class AdSurface {
    private AdSurface() {}

    // Only accept identifiers from the app/SDK, never user-facing content containing these words.
    private static String id(AccessibilityNodeInfo n) {
        String value=n.getViewIdResourceName();
        int i=value==null?-1:value.indexOf(":id/");
        return i<0?"":value.substring(i+4).toLowerCase(Locale.ROOT);
    }
    private static boolean sameSurface(AccessibilityNodeInfo a,AccessibilityNodeInfo b) {
        return b!=null&&b.isVisibleToUser()&&a.getWindowId()==b.getWindowId()
                &&TextUtils.equals(a.getPackageName(),b.getPackageName());
    }
    private static boolean list(AccessibilityNodeInfo n){
        String cls=String.valueOf(n.getClassName());
        return n.isScrollable()||n.getCollectionInfo()!=null||n.getCollectionItemInfo()!=null
                ||cls.endsWith("RecyclerView")||cls.endsWith("ListView");
    }
    static boolean coverWithCountdown(AccessibilityNodeInfo root,AccessibilityNodeInfo label,Rect display){
        if(!label.isClickable()||label.getChildCount()!=0||!sameSurface(root,label))return false;
        String value=SplashSkipper.label(label.getText())+SplashSkipper.label(label.getContentDescription());
        if(!SplashSkipper.skipLabel(value)||!hasDigit(value))return false;
        Rect button=PlayerAd.bounds(label);
        if(button.left<display.left+display.width()*.60||button.bottom>display.top+display.height()*.22
                ||button.height()>display.height()*.10||!display.contains(button))return false;
        for(AccessibilityNodeInfo p=label.getParent();p!=null;p=p.getParent()){
            if(!sameSurface(root,p)||list(p)||p.isEditable()||p.isCheckable())return false;
            if(p.equals(root))break;
        }
        AccessibilityNodeInfo overlay=label.getParent();
        if(overlay==null||overlay.getChildCount()>5||overlay.isClickable())return false;
        // The image-only fallback is for a single cover and a timer. A second
        // action or a hidden ad badge needs its own visible evidence.
        for(int i=0;i<overlay.getChildCount();i++){
            AccessibilityNodeInfo peer=overlay.getChild(i);
            if(peer==null)return false;
            if(peer.equals(label))continue;
            if(!peer.isVisibleToUser()&&TimedAd.tagged(peer))return false;
            if(peer.isVisibleToUser()&&peer.isClickable()&&!isImage(peer))return false;
        }
        for(int i=0;i<overlay.getChildCount();i++){
            AccessibilityNodeInfo creative=overlay.getChild(i);
            if(!sameSurface(root,creative)||creative.equals(label)||list(creative))continue;
            Rect region=PlayerAd.bounds(creative);
            if(!region.contains(button)||region.width()<display.width()*.85||region.height()<display.height()*.70)continue;
            if(isImage(creative))return true;
            for(int j=0;j<Math.min(6,creative.getChildCount());j++){
                AccessibilityNodeInfo image=creative.getChild(j);
                if(sameSurface(root,image)&&isImage(image)){
                    Rect bounds=PlayerAd.bounds(image);
                    if(bounds.contains(button)&&bounds.width()>=display.width()*.8&&bounds.height()>=display.height()*.62)return true;
                }
            }
        }
        return false;
    }
    private static boolean hasDigit(String value){
        for(int i=0;i<value.length();i++)if(Character.isDigit(value.charAt(i)))return true;
        return false;
    }
    /** A split caption is often a TextView inside the real button. Establish
     * the artwork and the timer in that button's own small launch overlay. */
    static boolean posterSkip(AccessibilityNodeInfo root,AccessibilityNodeInfo label,Rect screen){
        if(!sameSurface(root,label)||label.getChildCount()!=0||label.isLongClickable())return false;
        AccessibilityNodeInfo button=label.isClickable()?label:label.getParent();
        if(!sameSurface(root,button)||!button.isClickable()||button.isLongClickable()||button.getChildCount()>2
                ||!button.isEnabled()||list(button)||TimedAd.lockedControl(button))return false;
        Rect b=PlayerAd.bounds(button);
        if(!screen.contains(b)||b.left<screen.left+.6*screen.width()||b.bottom>screen.top+.21*screen.height()
                ||!b.contains(PlayerAd.bounds(label))||b.width()>.32*screen.width()||b.height()>.09*screen.height())return false;
        AccessibilityNodeInfo panel=button.getParent();
        if(!sameSurface(root,panel)||panel.getChildCount()>4||panel.getChildCount()<2)return false;
        AccessibilityNodeInfo parent=panel;
        for(int i=0;i<48&&parent!=null;i++,parent=parent.getParent()){
            if(!sameSurface(root,parent)||list(parent)||parent.isEditable()||parent.isCheckable())return false;
            if(parent.equals(root))break;
        }
        if(!root.equals(parent))return false;
        String caption=SplashSkipper.label(label.getText());
        if(caption.isEmpty())caption=SplashSkipper.label(label.getContentDescription());
        if(!SplashSkipper.skipLabel(caption))return false;
        boolean timed=hasDigit(caption);
        if(button.getChildCount()==2){
            if(!label.equals(button.getChild(0)))return false;
            AccessibilityNodeInfo number=button.getChild(1);
            if(!sameSurface(root,number)||number.isClickable()||number.getChildCount()!=0
                    ||!b.contains(PlayerAd.bounds(number))||!SplashSkipper.label(number.getText()).matches("[0-9]{1,2}(?:秒|s)?"))return false;
            timed=true;
        }
        boolean artwork=false;
        for(int i=0;i<panel.getChildCount();i++){
            AccessibilityNodeInfo n=panel.getChild(i);
            if(n==null)return false;
            if(!n.isVisibleToUser()||button.equals(n))continue;
            if(!sameSurface(root,n)||list(n)||n.isCheckable()||n.isEditable())return false;
            Rect r=PlayerAd.bounds(n);
            boolean image=isImage(n)&&r.contains(b)&&r.width()>=screen.width()*.87&&r.height()>=screen.height()*.62;
            if(image){
                boolean named=id(n).matches("iv_?splash_?ad|ivloginadimg|splash_ad_image")
                        &&String.valueOf(n.getViewIdResourceName()).startsWith(root.getPackageName()+":id/");
                // Split timers require independent evidence in the artwork ID.
                // Otherwise an app-specific countdown row could bypass its exact
                // activity and timing restrictions via this generic path.
                boolean inlineTimer=button.getChildCount()==1&&!button.equals(label)&&hasDigit(caption);
                if(artwork||!named&&!inlineTimer)return false;
                if(!timed&&!id(button).matches("tvloginadskip|splash_skip|skip_ad_button"))return false;
                artwork=true;
            }else{
                if(r.top<screen.top+screen.height()*.58||!screen.contains(r))return false;
                if(!isImage(n)&&(n.getChildCount()!=1||!sameSurface(root,n.getChild(0))||!isImage(n.getChild(0))))return false;
            }
        }
        return artwork;
    }
    private static boolean isImage(AccessibilityNodeInfo n){
        return String.valueOf(n.getClassName()).endsWith(".ImageView")&&!n.isEditable()&&!n.isCheckable();
    }
    // Snapshot 12774846 uses a clickable cover instead of an ImageView.
    // Require a timed caption inside this app's otherwise empty startup tree.
    static boolean singleTimedCover(AccessibilityNodeInfo root,String page,AccessibilityNodeInfo button,Rect display){
        if(!TextUtils.equals("com.tdx.AndroidNew",root.getPackageName())||!"com.tdx.Android.TdxAndroidActivity".equals(page)
                ||!sameSurface(root,button)||!button.isClickable()||button.getChildCount()!=0
                ||button.isLongClickable()||!TextUtils.equals("android.widget.TextView",button.getClassName())
                ||!TextUtils.isEmpty(button.getContentDescription())
                ||!SplashSkipper.label(button.getText()).matches("跳过\\s*\\([0-9]{1,2}s\\)"))return false;
        Rect b=PlayerAd.bounds(button);
        AccessibilityNodeInfo parent=button.getParent();
        if(!sameSurface(root,parent)||!parent.isClickable()||parent.getChildCount()!=1
                ||!TextUtils.equals(parent.getClassName(),"android.widget.RelativeLayout")
                ||!parent.isEnabled()||b.left<display.left+display.width()*.72||b.bottom>display.top+display.height()*.18)return false;
        Rect cover=PlayerAd.bounds(parent);
        if(!display.contains(cover)||!cover.contains(b)||cover.width()!=display.width()||cover.height()<display.height()*.85)return false;
        boolean content=false;
        for(int i=0;i<10&&sameSurface(root,parent);i++,parent=parent.getParent()){
            if(list(parent)||parent.isCheckable()||parent.isEditable()||parent.getChildCount()!=1
                    ||!TextUtils.isEmpty(parent.getText())||!TextUtils.isEmpty(parent.getContentDescription()))return false;
            content|="android:id/content".equals(parent.getViewIdResourceName());
            if(root.equals(parent))return content;
        }
        return false;
    }
    static boolean musicSplash(AccessibilityNodeInfo root,String page,AccessibilityNodeInfo node,Rect display){
        if(!"com.kugou.android".contentEquals(String.valueOf(root.getPackageName()))
                ||!"com.kugou.android.app.splash.SplashActivity".equals(page)||!node.isClickable()
                ||node.getChildCount()!=0||!"跳过".contentEquals(String.valueOf(node.getContentDescription())))return false;
        AccessibilityNodeInfo card=node.getParent();
        if(!sameSurface(root,card)||!"SplashCard".contentEquals(String.valueOf(card.getContentDescription())))return false;
        Rect b=PlayerAd.bounds(node);
        if(b.left<display.centerX()||b.bottom>display.top+display.height()*.23||!display.contains(b))return false;
        boolean drawer=false,logo=false;
        for(int i=0;i<card.getChildCount();i++){
            AccessibilityNodeInfo c=card.getChild(i);
            if(!sameSurface(root,c))continue;
            String d=SplashSkipper.label(c.getContentDescription());
            drawer|=d.equals("SplashDrawer")&&c.isClickable();
            logo|=d.equals("miniLogoView")&&!c.isClickable();
        }
        return drawer&&logo;
    }
    private static boolean adLayer(AccessibilityNodeInfo n,Rect screen){
        String id=id(n);
        boolean appLaunchLayer="com.xunlei.downloadprovider:id/hermes2_ad_container".equals(n.getViewIdResourceName())
                ||"com.okcam.ookcam:id/adsFl".equals(n.getViewIdResourceName())
                ||"com.kmxs.reader:id/ad_layout".equals(n.getViewIdResourceName())
                ||"com.autonavi.minimap:id/fl_splash_container".equals(n.getViewIdResourceName());
        if(!(id.equals("ad_container")||id.equals("splash_ad_container")||id.equals("main_splash_ad")
                ||id.equals("splash_ad_layout")||id.equals("splash_ad_root")||id.equals("ksad_splash_root_container")||appLaunchLayer))return false;
        Rect b=new Rect();n.getBoundsInScreen(b);
        return b.intersect(screen)&&b.width()>=screen.width()*.70&&b.height()>=screen.height()*.55;
    }
    static boolean cloudSkip(AccessibilityNodeInfo root,AccessibilityNodeInfo candidate,String activity,Rect display){
        if(!"com.chinamobile.mcloud.client.ui.logo.LogoActivity".equals(activity)
                ||!"com.chinamobile.mcloud:id/btn_skip".equals(candidate.getViewIdResourceName())
                ||!candidate.isClickable()||candidate.getChildCount()!=0
                ||!SplashSkipper.skipLabel(SplashSkipper.label(candidate.getText())))return false;
        AccessibilityNodeInfo parent=candidate.getParent();
        if(!sameSurface(root,parent)||parent.getChildCount()>12||list(parent))return false;
        Rect skip=PlayerAd.bounds(candidate);
        for(int i=0;i<parent.getChildCount();i++){
            AccessibilityNodeInfo n=parent.getChild(i);
            if(!sameSurface(root,n)||!"com.chinamobile.mcloud:id/btn_turn_to_advert".equals(n.getViewIdResourceName()))continue;
            Rect other=PlayerAd.bounds(n);
            return n.isClickable()&&display.contains(other)&&other.top>skip.bottom&&!Rect.intersects(other,skip);
        }
        return false;
    }
    /** A countdown label inside an ad layer, or the SDK's exit immediately beside that layer. */
    static boolean launchControl(AccessibilityNodeInfo root,AccessibilityNodeInfo label,Rect screen){
        AccessibilityNodeInfo button=SplashSkipper.clickable(label);
        if(!sameSurface(root,button)||!sameSurface(root,label)||TimedAd.lockedControl(button))return false;
        boolean insideAd=false;
        AccessibilityNodeInfo n=label;
        for(int depth=0;depth<64&&n!=null;depth++,n=n.getParent()){
            if(!sameSurface(root,n)||list(n))return false;
            if(adLayer(n,screen))insideAd=true;
            if(n.equals(root))break;
        }
        if(!root.equals(n))return false;
        if(insideAd)return true;
        String bid=id(button);
        if(!bid.equals("skip_button")&&!bid.equals("splash_skip")&&!bid.endsWith("_splash_skip_area"))return false;
        AccessibilityNodeInfo p=button.getParent();
        if(!sameSurface(root,p))return false;
        for(int i=0;i<p.getChildCount();i++){
            AccessibilityNodeInfo sibling=p.getChild(i);
            if(sameSurface(root,sibling)&&adLayer(sibling,screen))return true;
        }
        return false;
    }

    /** Resolve only the confirmed split timer inside the camera app's dedicated startup window. */
    static boolean cameraCaption(AccessibilityNodeInfo root,String page,AccessibilityNodeInfo label,Rect screen){
        if(!"com.okcam.ookcam.SplashActivity".equals(page)||!TextUtils.equals("com.okcam.ookcam",root.getPackageName())
                ||label.isClickable()||!TextUtils.equals("跳过",label.getText())||!sameSurface(root,label))return false;
        AccessibilityNodeInfo row=label.getParent();
        if(!sameSurface(root,row)||row.isClickable()||row.getChildCount()!=2||!label.equals(row.getChild(0)))return false;
        AccessibilityNodeInfo timer=row.getChild(1);
        if(!sameSurface(root,timer)||timer.isClickable()||!SplashSkipper.label(timer.getText()).matches("[0-9]{1,2}"))return false;
        Rect b=PlayerAd.bounds(row),t=PlayerAd.bounds(timer),l=PlayerAd.bounds(label);
        if(!b.contains(t)||!b.contains(l)||!screen.contains(b)||b.left<screen.width()*.6||b.bottom>screen.height()*.25
                ||b.width()>screen.width()*.28||l.right>t.left+2)return false;
        for(int i=0;i<14&&sameSurface(root,row)&&!list(row);i++,row=row.getParent())
            if("com.okcam.ookcam:id/adsFl".equals(row.getViewIdResourceName())&&adLayer(row,screen))return true;
        return false;
    }

    static boolean coveredFeedTitle(AccessibilityNodeInfo root,AccessibilityNodeInfo field,Rect display,
                                    List<AccessibilityNodeInfo> nodes){
        if(!TextUtils.equals("com.coolapk.market",root.getPackageName())||!sameSurface(root,field)
                ||!"com.coolapk.market:id/title_view".equals(field.getViewIdResourceName())
                ||!TextUtils.equals("android.widget.TextView",field.getClassName())||field.isFocusable()
                ||field.isFocused()||field.isPassword()||field.isClickable()||field.isAccessibilityFocused())return false;
        for(AccessibilityNodeInfo layer:nodes){
            if("main_splash_ad".equals(id(layer))&&sameSurface(root,layer)&&PlayerAd.bounds(layer).contains(display)
                    &&adLayer(layer,display))return true;
        }
        return false;
    }
    static boolean labelBelongsToButton(AccessibilityNodeInfo label,AccessibilityNodeInfo button){
        if(label.equals(button))return true;
        if(!button.equals(label.getParent())||!sameSurface(button,label)||list(button))return false;
        Rect inner=new Rect(),outer=new Rect();label.getBoundsInScreen(inner);button.getBoundsInScreen(outer);
        return outer.contains(inner)&&inner.width()>=outer.width()*.32&&inner.height()>=outer.height()*.20;
    }
    /** Coolapk 16.5.1 / 16.6.2: a dedicated round native view in the launch-ad branch. */
    static boolean coolapkExit(AccessibilityNodeInfo root,String activity,AccessibilityNodeInfo node,Rect screen){
        if(!"com.coolapk.market.view.main.MainActivity".equals(activity)
                ||!TextUtils.equals(root.getPackageName(),"com.coolapk.market")||!sameSurface(root,node)
                ||!node.isClickable()||!node.isEnabled()||node.getChildCount()!=0||node.isLongClickable()
                ||!TextUtils.equals("android.view.View",node.getClassName())||!id(node).isEmpty()
                ||!TextUtils.isEmpty(node.getText())||!TextUtils.isEmpty(node.getContentDescription()))return false;
        Rect box=PlayerAd.bounds(node);
        if(!screen.contains(box)||box.width()!=box.height()||box.width()<screen.width()*.065
                ||box.width()>screen.width()*.15||box.left<screen.width()*.75||box.bottom>screen.height()*.25)return false;
        AccessibilityNodeInfo group=node.getParent();
        if(!sameSurface(root,group)||group.getChildCount()!=4||!TextUtils.equals(group.getClassName(),"android.widget.FrameLayout"))return false;
        boolean companion=false;
        for(int i=0;i<4;i++){
            AccessibilityNodeInfo sibling=group.getChild(i);
            if(!sameSurface(root,sibling)||!sibling.isClickable()||node.equals(sibling))continue;
            Rect area=PlayerAd.bounds(sibling);
            if(!TextUtils.equals("android.widget.TextView",sibling.getClassName())||!TextUtils.isEmpty(sibling.getText())
                    ||!TextUtils.isEmpty(sibling.getContentDescription())||area.left>screen.width()/4
                    ||area.top<screen.height()*.65||area.width()>screen.width()*.2)return false;
            companion=true;
        }
        if(!companion)return false;
        boolean creative=false;
        for(int i=0;i<10&&sameSurface(root,group)&&!list(group);i++,group=group.getParent()){
            if(!adLayer(group,screen))continue;
            if("ad_container".equals(id(group)))creative=true;
            if(creative&&"main_splash_ad".equals(id(group)))return true;
        }
        return false;
    }

    /** A Kuaishou splash can draw its "跳过" caption on top of a separate native image button. */
    static AccessibilityNodeInfo overlaidExit(AccessibilityNodeInfo root,AccessibilityNodeInfo caption,Rect screen){
        if(caption.isClickable()||caption.getChildCount()!=0||!caption.isEnabled()
                ||!sameSurface(root,caption)||!TextUtils.equals("android.widget.TextView",caption.getClassName())
                ||!SplashSkipper.skipLabel(SplashSkipper.label(caption.getText())))return null;
        AccessibilityNodeInfo overlay=caption.getParent();
        if(!sameSurface(root,overlay)||overlay.isClickable()||overlay.getChildCount()!=1)return null;
        AccessibilityNodeInfo group=overlay.getParent();
        if(!sameSurface(root,group)||group.isClickable()||group.getChildCount()!=2)return null;
        AccessibilityNodeInfo button=group.getChild(0);
        if(!overlay.equals(group.getChild(1))||!sameSurface(root,button)||!button.isEnabled()
                ||!button.isClickable()||button.isLongClickable()||button.getChildCount()!=0
                ||!TextUtils.equals(button.getClassName(),"android.widget.ImageView")
                ||!TextUtils.isEmpty(button.getText())||!TextUtils.isEmpty(button.getContentDescription())
                ||!SplashSkipper.safeClickTarget(button))return null;
        Rect box=new Rect(),cover=new Rect(),text=new Rect();
        button.getBoundsInScreen(box);overlay.getBoundsInScreen(cover);caption.getBoundsInScreen(text);
        if(!box.equals(cover)||text.isEmpty()||!box.contains(text)||!screen.contains(box)
                ||box.left<screen.left+screen.width()*.55||box.bottom>screen.top+screen.height()*.26
                ||box.width()>screen.width()*.30||box.height()>screen.height()*.13)return null;
        for(int i=0;i<48&&sameSurface(root,group)&&!list(group);i++,group=group.getParent()){
            if("ksad_splash_root_container".equals(id(group))){
                Rect area=new Rect();group.getBoundsInScreen(area);
                return area.contains(box)&&area.width()>=screen.width()*.70&&area.height()>=screen.height()*.55?button:null;
            }
        }
        return null;
    }

    static final class Exit {
        final AccessibilityNodeInfo button;
        final String action,context;
        Exit(AccessibilityNodeInfo button,String action,String context){this.button=button;this.action=action;this.context=context;}
    }
    static Exit menuExit(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect screen){
        Exit hit=null;
        for(AccessibilityNodeInfo n:nodes){
            if(!TimedAd.onPage(root,n,screen))continue;
            if(n.isPassword()||n.isEditable()||CustomSkipRule.sensitiveText(SplashSkipper.label(n.getText()))
                    ||CustomSkipRule.sensitiveText(SplashSkipper.label(n.getContentDescription())))return null;
            if(!n.isClickable()||!n.isEnabled()||TimedAd.lockedControl(n)||!SplashSkipper.safeActionLabel(n))continue;
            String action=SplashSkipper.label(n.getText());
            if(!SplashSkipper.explicitAd(action))action=SplashSkipper.label(n.getContentDescription());
            if(!SplashSkipper.explicitAd(action)||action.length()>48||!SplashSkipper.safeClickTarget(n))continue;
            Rect b=new Rect();n.getBoundsInScreen(b);
            if(!screen.contains(b)||b.height()<12||b.width()<12||b.height()>screen.height()*.15)continue;
            String context=reportBeside(root,n,b,screen);
            if(context==null)continue;
            if(hit!=null&&!hit.button.equals(n))return null;
            hit=new Exit(n,action,context);
        }
        return hit;
    }
    static boolean reportText(String text){
        return text.equals("举报广告")||text.equals("舉報廣告")||text.equalsIgnoreCase("Report ad")
                ||text.equals("举报")||text.equals("舉報");
    }
    private static String reportBeside(AccessibilityNodeInfo root,AccessibilityNodeInfo close,Rect button,Rect screen){
        AccessibilityNodeInfo p=close.getParent();
        // Android can omit non-interactive layout containers: a sheet's action rows then
        // appear as direct siblings in the full-screen content view. Recover only the
        // geometry of a bottom action sheet, not arbitrary labels anywhere in that window.
        if(sameSurface(root,p)&&flattenedMenu(root,p,close,button,screen))return "举报广告";
        for(int depth=0;depth<32&&sameSurface(root,p);depth++,p=p.getParent()){
            Rect bounds=new Rect();p.getBoundsInScreen(bounds);
            if(bounds.height()>screen.height()*.47)break;
            if(!bounds.contains(button)||!screen.contains(bounds))continue;
            boolean contextualId=id(close).equals("close_ad");
            for(AccessibilityNodeInfo n:UiDriver.walkComplete(p)){
                if(!sameSurface(root,n)||n.equals(close))continue;
                String text=SplashSkipper.label(n.getText());
                if(text.isEmpty())text=SplashSkipper.label(n.getContentDescription());
                boolean report=text.equals("举报广告")||text.equals("舉報廣告")||text.equalsIgnoreCase("Report ad")
                        ||(contextualId&&(text.equals("举报")||text.equals("舉報"))&&id(n).contains("ad"));
                if(!report)continue;
                Rect b=new Rect();n.getBoundsInScreen(b);
                if(!b.isEmpty()&&bounds.contains(b)&&!Rect.intersects(button,b))return text;
            }
            if(p.equals(root))break;
        }
        return null;
    }
    private static boolean flattenedMenu(AccessibilityNodeInfo root,AccessibilityNodeInfo parent,
                                         AccessibilityNodeInfo close,Rect button,Rect screen){
        if(list(parent)||button.width()<screen.width()*.75||button.top<screen.top+screen.height()*.55
                ||button.height()>screen.height()*.12)return false;
        boolean report=false,cancel=false;
        int tolerance=Math.max(4,button.height()/8);
        for(int i=0;i<parent.getChildCount();i++){
            AccessibilityNodeInfo row=parent.getChild(i);
            if(row==null||row.equals(close)||!sameSurface(root,row)||!row.isEnabled()||!row.isClickable())continue;
            Rect b=new Rect();row.getBoundsInScreen(b);
            if(!screen.contains(b)||Rect.intersects(b,button)||Math.abs(b.left-button.left)>tolerance
                    ||Math.abs(b.right-button.right)>tolerance||Math.abs(b.height()-button.height())>tolerance)continue;
            String label=SplashSkipper.label(row.getText());
            if(label.isEmpty())label=SplashSkipper.label(row.getContentDescription());
            int steps=Math.round((float)(b.top-button.top)/button.height());
            if(Math.abs(steps)>2||Math.abs((b.top-button.top)-steps*button.height())>tolerance)continue;
            if(label.equals("举报广告")||label.equals("舉報廣告")||label.equalsIgnoreCase("report ad"))report=true;
            if(label.equals("取消")||label.equalsIgnoreCase("cancel"))cancel=true;
        }
        return report&&cancel;
    }

}

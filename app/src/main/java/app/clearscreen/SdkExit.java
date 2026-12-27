package app.clearscreen;

import android.graphics.Rect;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Families of native ads whose disclosure is an image. An SDK resource alone
 * cannot grant a click. Verify the other parts of the creative in this window. */
final class SdkExit {
    private SdkExit() {}
    private static final Pattern SHORT=Pattern.compile(
            "(?:[0-9]{1,2}(?:秒|s)?[|·]?)?(?:关闭|關閉|跳过|跳過|关闭广告|跳过广告|略过|×|✕|[Cc]lose|[Ss]kip)?(?:[|·]?[0-9]{1,2}(?:秒|s)?)?");
    private static String id(AccessibilityNodeInfo n){
        String id=n.getViewIdResourceName();
        if(id==null)return "";
        if(id.indexOf(':')<0)return id; // WebView virtual node, e.g. Sigmob's close_btn.
        int slash=id.indexOf(":id/");
        if(slash<=0||!id.regionMatches(0,String.valueOf(n.getPackageName()),0,slash)
                ||n.getPackageName()==null||slash!=n.getPackageName().length())return "";
        return id.substring(slash+4);
    }
    private static boolean known(String name,boolean launch){
        switch(name){
            case "skip_ad_layout":case "render_ad_skip":case "skip_ad_text_view":
            case "act_welcome_skip":case "start_skip":case "skip_view":
            case "anythink_myoffer_splash_skip_area":case "sdm_myoffer_splash_skip_area":
            case "tev_countdown":return launch;
            case "close_btn":case "tobid_interstitial_skip_ll":case "sdm_myoffer_btn_close_id":
            case "anythink_myoffer_btn_close_id":case "iv_right_top_close":case "iv_close":return !launch;
            default:return false;
        }
    }
    private static boolean matches(String name,String activity,Set<String> seen){
        switch(name){
            case "skip_ad_layout":return seen.contains("jump_second")&&seen.contains("welcome_ads")&&seen.contains("ads_container");
            case "render_ad_skip":return seen.contains("splash_container")&&seen.contains("ad_icon")&&seen.contains("ad_title");
            case "skip_ad_text_view":return seen.contains("main_adv_background")&&seen.contains("adver_image_view");
            case "act_welcome_skip":return seen.contains("act_welcome_advert_label")&&seen.contains("act_welcome_adver");
            case "start_skip":return seen.contains("video_start")&&seen.contains("start_skip_txt")&&seen.contains("click_view");
            case "skip_view":return seen.contains("splash_main")&&seen.contains("template_container")&&seen.contains("a-img")&&seen.contains("btnBox");
            case "tev_countdown":return seen.contains("ad_close_area")&&seen.contains("ad_container")
                    &&seen.contains("ad_image_click")&&seen.contains("ad_log");
            case "close_btn":return ("com.sigmob.sdk.base.common.TransparentAdActivity".equals(activity)
                    ||"com.sigmob.sdk.base.common.PortraitTransparentAdActivity".equals(activity))
                    &&seen.contains("ad_area")&&seen.contains("app");
            case "tobid_interstitial_skip_ll":return activity!=null&&activity.startsWith("com.windmill.sdk.widget.InterstitialView")
                    &&seen.contains("tobid_interstitial_post_image")&&seen.contains("tobid_interstitial_click_group")
                    &&seen.contains("tobid_interstitial_skip_text");
            case "iv_right_top_close":return seen.contains("tvAdText")&&seen.contains("iv_bg");
            case "iv_close":return seen.contains("idv_birthday_adv");
            default:
                String brand=name.startsWith("sdm_")?"sdm_myoffer_":"anythink_myoffer_";
                if(name.endsWith("_splash_skip_area"))return seen.contains(brand+"splash_bg")
                        &&seen.contains(brand+"splash_skip")&&seen.contains(brand+"ad_logo");
                return seen.contains(brand+"rl_root")&&seen.contains(brand+"button_group")
                        &&seen.contains(brand+"ad_logo_container")&&seen.contains(brand+"panel_cta_layout");
        }
    }
    // Compressed Android trees can omit the layout around an image and a clock.
    // These pairs justify waiting or requesting the original parents, never a click.
    private static boolean partialLaunch(String name,Set<String> seen){
        switch(name){
            case "skip_ad_text_view":return seen.contains("adver_image_view");
            case "skip_ad_layout":return seen.contains("welcome_ads")&&seen.contains("jump_second");
            case "render_ad_skip":return seen.contains("ad_icon")&&seen.contains("ad_title");
            case "start_skip":return seen.contains("video_start")&&seen.contains("start_skip_txt");
            case "skip_view":return seen.contains("splash_main")&&seen.contains("a-img");
            case "tev_countdown":return seen.contains("ad_image_click")&&seen.contains("ad_log");
            case "anythink_myoffer_splash_skip_area":return seen.contains("anythink_myoffer_ad_logo");
            case "sdm_myoffer_splash_skip_area":return seen.contains("sdm_myoffer_ad_logo");
            default:return false;
        }
    }
    static boolean launchHint(AccessibilityNodeInfo node){
        String key=node.getViewIdResourceName();
        return key!=null&&(key.contains("skip")||key.endsWith("tev_countdown"))&&known(id(node),true);
    }
    static boolean readyForParents(AccessibilityNodeInfo node){
        return node.isClickable()&&validControl(node);
    }
    private static boolean caption(CharSequence value){
        return TextUtils.isEmpty(value)||value.length()<=36&&(SplashSkipper.skipLabel(value.toString())
                ||SHORT.matcher(value.toString().replace(" ","").replace("\u00a0","")).matches());
    }
    private static boolean validControl(AccessibilityNodeInfo n){
        if(!n.isEnabled()||n.isCheckable()||n.isLongClickable()||n.isScrollable()||n.getChildCount()>6
                ||TimedAd.lockedControl(n)||!SplashSkipper.safeClickTarget(n))return false;
        for(AccessibilityNodeInfo child:UiDriver.walkComplete(n)){
            if(!child.isVisibleToUser())continue;
            if(!caption(child.getText())||!caption(child.getContentDescription()))return false;
        }
        return true;
    }
    private static boolean disclosure(String text,Rect line,Rect button,Rect screen,boolean dedicated){
        // The SDK's legal links are outside its close button. A consent question never qualifies.
        return dedicated&&(text.equals("隐私")||text.equals("权限")||text.equals("隐私协议"))
                &&line.top>button.bottom&&line.height()<screen.height()*.06&&line.width()<screen.width()*.25;
    }
    // The Sigmob creative can include a row of five rating stars. They are
    // radio buttons in a separate part of the ad, never an action to perform.
    private static boolean ratingStar(AccessibilityNodeInfo node,AccessibilityNodeInfo close,Rect button){
        if(!"android.widget.RadioButton".contentEquals(String.valueOf(node.getClassName()))
                ||!TextUtils.isEmpty(node.getText())||!TextUtils.isEmpty(node.getContentDescription())
                ||node.isFocused()||node.isAccessibilityFocused())return false;
        AccessibilityNodeInfo group=node.getParent(),area=close.getParent();
        if(group==null||area==null||!"ad_area".equals(id(area))
                ||!TextUtils.equals(group.getClassName(),"android.widget.RadioGroup")
                ||group.getChildCount()!=5||group.isClickable())return false;
        Rect row=PlayerAd.bounds(group),box=PlayerAd.bounds(area);
        if(row.top<=button.bottom||row.width()<row.height()*3||!box.contains(row)
                ||row.width()>box.width()*.65||row.height()>box.height()*.1)return false;
        AccessibilityNodeInfo parent=group.getParent();
        for(int depth=0;parent!=null&&depth<4;depth++,parent=parent.getParent()){
            if(area.equals(parent))return true;
        }
        return false;
    }
    static AccessibilityNodeInfo find(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,
                                      Rect screen,String activity,boolean launch){
        AccessibilityNodeInfo hit=locate(root,nodes,screen,activity,launch,false);
        return hit!=null&&validControl(hit)?hit:null;
    }
    // Even an unclickable clock can identify the ongoing launch ad. Never return
    // it as a click candidate. The live button needs a separate find() at dispatch.
    static TimedAd.Evidence launchClock(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect screen){
        AccessibilityNodeInfo hit=locate(root,nodes,screen,"",true,true);
        if(hit==null)return null;
        int seconds=Math.max(TimedAd.seconds(hit.getText()),TimedAd.seconds(hit.getContentDescription()));
        if(seconds<0)seconds=TimedAd.splitSeconds(hit,true);
        return new TimedAd.Evidence(root,hit,seconds,TimedAd.Source.SDK_TIMER);
    }
    private static AccessibilityNodeInfo locate(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,
                                               Rect screen,String activity,boolean launch,boolean clock){
        AccessibilityNodeInfo hit=null;
        String name="";
        for(AccessibilityNodeInfo n:nodes){
            if(!clock&&!n.isClickable()||!n.isVisibleToUser()||n.getViewIdResourceName()==null)continue;
            String key=id(n);
            if(!known(key,launch)||!TimedAd.onPage(root,n,screen))continue;
            if(hit!=null&&!hit.equals(n))return null;
            hit=n;name=key;
        }
        if(hit==null||AdPanel.inCollection(root,hit))return null;
        Rect button=PlayerAd.bounds(hit);
        if(!screen.contains(button)||button.width()<12||button.height()<12||button.width()>screen.width()*.40
                ||button.height()>screen.height()*.15)return null;
        if(launch&&(button.centerY()>screen.top+screen.height()*.31&&button.top<screen.top+screen.height()*.73
                ||(button.left<screen.centerX()&&button.right>screen.left+screen.width()*.40)))return null;
        boolean sdk=name.equals("close_btn")||name.startsWith("tobid_")||name.endsWith("_btn_close_id");
        Set<String> seen=new HashSet<>();
        Rect area=null;
        for(AccessibilityNodeInfo n:nodes){
            if(!n.isVisibleToUser())continue;
            if(!TextUtils.equals(n.getPackageName(),root.getPackageName())||n.getWindowId()!=root.getWindowId()
                    ||n.isEditable()||n.isPassword()||SplashSkipper.unsafeWindowNode(n,true))return null;
            if(n.isCheckable()&&(!name.equals("close_btn")||!ratingStar(n,hit,button)))return null;
            String label=SplashSkipper.label(n.getText()),desc=SplashSkipper.label(n.getContentDescription());
            if((CustomSkipRule.sensitiveText(label)||CustomSkipRule.sensitiveText(desc))
                    &&!AdExitEvidence.passiveDisclosure(n)
                    &&(!desc.isEmpty()||!disclosure(label,PlayerAd.bounds(n),button,screen,sdk)))return null;
            String key=id(n);
            if(key.isEmpty()||!Rect.intersects(screen,PlayerAd.bounds(n)))continue;
            // A separate clickable shade can cover the skip container until
            // the interstitial unlocks. The container remains clickable below it.
            if(name.equals("tobid_interstitial_skip_ll")&&key.equals("tobid_interstitial_skip_shade")
                    &&n.isClickable()&&PlayerAd.bounds(n).contains(button.centerX(),button.centerY()))return null;
            seen.add(key);
            if(key.equals("ad_area")||key.equals("iv_bg")||key.equals("idv_birthday_adv"))area=PlayerAd.bounds(n);
        }
        if(!matches(name,activity,seen)&&!(clock&&partialLaunch(name,seen)))return null;
        if(name.equals("close_btn")||name.equals("iv_right_top_close")||name.equals("iv_close")){
            if(area==null||area.width()<screen.width()*.45||area.height()<screen.height()*.36)return null;
            if(name.equals("iv_close")){
                if(Math.abs(button.centerX()-area.centerX())>area.width()*.15
                        ||button.top<area.bottom||button.top-area.bottom>screen.height()*.12)return null;
            }else if(!area.contains(button.centerX(),button.centerY())||button.centerX()<area.left+area.width()*.74
                    ||button.centerY()>area.top+area.height()*.20)return null;
        }
        return hit;
    }
}

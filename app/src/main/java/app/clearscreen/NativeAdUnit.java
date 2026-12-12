package app.clearscreen;

import android.graphics.Rect;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Native SDK exits. Each fingerprint requires a specific exit, its own host
 * and independent creative evidence in that same branch. Never returns a point. */
final class NativeAdUnit {
    private NativeAdUnit() {}
    private static final Map<String,List<Unit>> BY_EXIT=new HashMap<>();
    private static final class Unit {
        final String host;
        final String[] anchors;
        Unit(String host,String[] anchors){this.host=host;this.anchors=anchors;}
    }
    private static void add(String exit,String host,String... anchors){
        BY_EXIT.computeIfAbsent(exit,key->new java.util.ArrayList<>()).add(new Unit(host,anchors));
    }
    static {
        add("anythink_myoffer_banner_close","anythink_myoffer_banner_root",
                "anythink_myoffer_banner_ad_from","anythink_myoffer_mediaview_container");
        add("anythink_myoffer_btn_close_id","anythink_myoffer_rl_root",
                "anythink_myoffer_button_group","anythink_myoffer_ad_logo");
        add("iv_close","interact_ad_root","inter_env_layout","clean_adv_title");
        add("iv_close","interact_ad_root","clean_adv_image","inter_app_miit_info");
        add("iv_close","yd_saas_interstitial_close_layout","yd_saas_interstitial_ad_container");
        add("v_close","yd_saas_interstitial_close_layout","yd_saas_interstitial_ad_container");
        add("wf_interstitial_close_iv","wf_interstitial_root_ll","wf_interstitial_ad_root_ll","wf_interstitial_ad_logo_tv");
        add("interstitial_close","interstitial_content_view","interstitial_image_view","interstitial_oversea_ad_icon");
        add("native_express_close_iv","native_express_ad_container","native_express_ad_logo_view","native_express_app_info_tv");
        add("ivClose","picWithBtn9p16InterstitialNativeView","adLogoView","llAdLogo");
        add("mix_img_close","mix_native_root","logo_view");
        add("btn_close","ad_root","iv_ads_logo","tv_ad_description");
        add("ad_iv_close","ad_view","money_bg","gdt_layer");
        add("iv_ad_close","dialog_marketing","rl_ad","iv_ad");
        add("popUpbtnClose","fullContentWrap","home_popup_ad_container","adContainer");
        add("ad_close","native_ad_container","ad_close_icon","ad_close_text");
        add("skip_ad_button","*","ad_progress_text","skip_ad_text","skip_ad_icon");
        add("card_close_img","promcard_layout","card_image");
        add("suite_completed_close_ad_button_touchable_area","suite_completed_layout_top",
                "suite_completed_close_ad_button","suite_completed_ads_container");
        add("close","*","reaper_ad_source_layout","reaper_ad_source_img","#badge");
        add("iv_close","*","reaper_ad_source_layout","reaper_ad_source_img","#badge");
        add("#caption","ksad_tk_view","#skip");
    }
    private static final Pattern LEGAL_ID=Pattern.compile(
            "anythink_myoffer_(?:privacy_agreement|permission_manage)|ad_(?:app_)?(?:privacy|permissions?)"
            +"|(?:cloud_privacy|six_elements|tv_ads)_(?:privacy(?:_policy)?|permission)"
            +"|wf_interstitial_(?:privacy|rights)_tv");
    private static final Pattern LEGAL_TEXT=Pattern.compile("(?:查看)?(?:应用)?(?:隐私|权限)(?:详情|列表|协议|政策|说明)?[ >›]*");
    private static final Pattern DETAILS=Pattern.compile(".*(?:功能\\s*\\|\\s*权限\\s*\\|\\s*隐私|权限详情.*隐私政策|开发者.*版本号.*隐私政策.*权限列表).*",Pattern.DOTALL);
    static boolean disclosure(AccessibilityNodeInfo n,String text){
        if(n.isEditable()||n.isPassword()||n.isCheckable()||n.isFocused()||n.isAccessibilityFocused()
                ||n.getChildCount()!=0||text.length()>240)return false;
        String resource=id(n);
        if(LEGAL_ID.matcher(resource).matches()&&LEGAL_TEXT.matcher(text).matches())return true;
        if(AdExitEvidence.passiveDisclosure(n))return true;
        if(!(resource.equals("inter_app_miit_info")||resource.equals("tvComplianceInfo")
                ||resource.isEmpty()&&text.contains("版本")&&inKwaiCreative(n)))return false;
        return DETAILS.matcher(text).matches()&&!CustomSkipRule.sensitiveText(text.replace("隐私","").replace("权限",""));
    }
    static boolean informational(AccessibilityNodeInfo node,AccessibilityNodeInfo target,String text,String desc){
        if(node.isEditable()||node.isPassword()||node.isCheckable()||node.isFocused()||node.isAccessibilityFocused()
                ||node.getWindowId()!=target.getWindowId()||!TextUtils.equals(target.getPackageName(),node.getPackageName())
                ||node.equals(target)||node.isLongClickable())return false;
        String label=text.isEmpty()?desc:text;
        if(!text.isEmpty()&&CustomSkipRule.sensitiveText(desc))return false;
        if(disclosure(node,label))return !Rect.intersects(PlayerAd.bounds(node),PlayerAd.bounds(target));
        // A navigation label outside a self-contained banner must never be
        // confused with a permission dialog, password field or checkout.
        if(Rect.intersects(PlayerAd.bounds(node),PlayerAd.bounds(target)))return false;
        String name=id(node);
        if(name.equals("btnNormalConnect")&&label.equals("密码连接")&&id(target).equals("ivAdClose"))return true;
        if(node.isClickable())return false;
        if(name.equals("mine_center_function_name_view")&&label.equals("隐私中心"))return true;
        if(name.equals("tv_title")&&label.endsWith("正版授权"))
            return !CustomSkipRule.sensitiveText(label.substring(0,label.length()-4));
        if(name.equals("tv_order_btn")&&label.equals("待付款"))return true;
        return name.isEmpty()&&label.startsWith("支付宝发福利")&&"close_btn".equals(target.getViewIdResourceName())
                &&!CustomSkipRule.sensitiveText(label.substring(3));
    }
    private static boolean inKwaiCreative(AccessibilityNodeInfo n){
        for(int i=0;i<12&&n!=null;i++,n=n.getParent())if(id(n).equals("ksad_tk_view"))return true;
        return false;
    }
    private static String id(AccessibilityNodeInfo n){
        String resource=n.getViewIdResourceName();
        if(resource==null)return "";
        int sep=resource.indexOf(":id/");
        if(sep<1||resource.length()>190)return "";
        String owner=resource.substring(0,sep);
        if(!TextUtils.equals(owner,n.getPackageName())&&!owner.equals("com.biz2345.adware")
                &&!owner.equals("com.kwad.dy.sdk")&&!owner.equals("com.byted.pangle"))return "";
        return resource.substring(sep+4);
    }
    private static boolean singleSkip(AccessibilityNodeInfo n){
        return !n.isClickable()&&n.getChildCount()==0&&SplashSkipper.skipLabel(SplashSkipper.label(n.getText()));
    }
    static AccessibilityNodeInfo find(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect screen){
        if(root==null||screen.isEmpty()||nodes.isEmpty())return null;
        AccessibilityNodeInfo hit=null;
        for(AccessibilityNodeInfo n:nodes){
            if(!n.isVisibleToUser()||!n.isEnabled()||n.isLongClickable()||n.isCheckable()||n.isEditable()||n.isPassword())continue;
            AccessibilityNodeInfo exit=n;
            String key=id(n);
            boolean caption=!n.isClickable()&&singleSkip(n);
            if(caption){
                if(!inKwaiCreative(n))continue;
                exit=n.getParent();key="#caption";
            }else if(!n.isClickable())continue;
            List<Unit> candidates=BY_EXIT.get(key);
            if(candidates==null||exit==null||!exit.isClickable()||!exit.isEnabled()||exit.isLongClickable()
                    ||!TimedAd.onPage(root,exit,screen)||TimedAd.lockedControl(exit))continue;
            if(!caption&&!(AdExitEvidence.weakExit(exit)||"关闭，按钮，单指双击即可执行。".equals(SplashSkipper.label(exit.getContentDescription()))))continue;
            Rect b=PlayerAd.bounds(exit);
            if(!screen.contains(b)||b.width()<12||b.height()<12||b.width()>screen.width()*.36||b.height()>screen.height()*.15
                    ||!SplashSkipper.safeClickTarget(exit))continue;
            for(Unit unit:candidates){
                if(!confirmed(root,exit,b,unit,screen))continue;
                if(hit!=null&&!hit.equals(exit)){
                    // Layouts with two genuinely distinct controls are ambiguous.
                    Rect old=PlayerAd.bounds(hit);
                    if(!old.equals(b)&&!(unit.host.equals("yd_saas_interstitial_close_layout")
                            &&hit.getParent()!=null&&hit.getParent().equals(exit.getParent())
                            &&Math.abs(old.centerX()-b.centerX())<=3&&Math.abs(old.centerY()-b.centerY())<=3
                            &&(old.contains(b)||b.contains(old))))return null;
                    if(!id(hit).equals("v_close"))continue;
                }
                hit=exit;
                break;
            }
        }
        if(hit==null)return null;
        for(AccessibilityNodeInfo n:nodes){
            if(!n.isVisibleToUser())continue;
            if(n.isPassword()||n.isEditable()&&n.isFocused()||SplashSkipper.unsafeWindowNode(n,false))return null;
            String text=SplashSkipper.label(n.getText()),desc=SplashSkipper.label(n.getContentDescription());
            boolean adCta=id(n).equals("tv_yd_saas_custom_vertical_btn")&&text.equals("立即购买")
                    &&(id(hit).equals("iv_close")||id(hit).equals("v_close"))
                    &&!Rect.intersects(PlayerAd.bounds(hit),PlayerAd.bounds(n));
            if(CustomSkipRule.sensitiveText(text)&&!adCta&&!disclosure(n,text))return null;
            if(CustomSkipRule.sensitiveText(desc)&&!disclosure(n,desc))return null;
        }
        return hit;
    }

    private static boolean confirmed(AccessibilityNodeInfo root,AccessibilityNodeInfo exit,Rect box,Unit unit,Rect screen){
        AccessibilityNodeInfo branch=exit.getParent();
        boolean relative=unit.host.equals("*");
        for(int depth=0;branch!=null&&depth<(relative?2:14);depth++,branch=branch.getParent()){
            if(!branch.isVisibleToUser()||branch.getWindowId()!=root.getWindowId()
                    ||!TextUtils.equals(root.getPackageName(),branch.getPackageName())
                    ||branch.isScrollable()||branch.getCollectionInfo()!=null||branch.isEditable()||branch.isCheckable())return false;
            if(!relative&&!unit.host.equals(id(branch)))continue;
            Rect panel=PlayerAd.bounds(branch);
            if(!panel.contains(box)||panel.width()<box.width()*1.8||panel.height()<box.height()*1.4)return false;
            if(relative&&!id(exit).equals("skip_ad_button")&&(branch.equals(root)||panel.height()>screen.height()*.48||box.centerX()<panel.centerX()
                    ||box.centerY()>panel.top+panel.height()*.34))continue;
            int evidence=0;
            for(AccessibilityNodeInfo n:UiDriver.walkComplete(branch)){
                if(!n.isVisibleToUser())continue;
                if(n.getWindowId()!=root.getWindowId()||!TextUtils.equals(root.getPackageName(),n.getPackageName())
                        ||n.isEditable()||n.isCheckable()||n.isPassword())return false;
                if(!n.isEnabled()||n.equals(exit))continue;
                Rect rect=PlayerAd.bounds(n);
                if(rect.isEmpty()||!Rect.intersects(rect,screen)||!Rect.intersects(rect,panel))continue;
                String resource=id(n);
                for(int i=0;i<unit.anchors.length;i++){
                    String key=unit.anchors[i];
                    if(key.equals(resource)||key.equals("#badge")&&TimedAd.tagged(n)&&!Rect.intersects(rect,box)
                            ||key.equals("#skip")&&singleSkip(n)&&exit.equals(n.getParent())&&box.contains(rect))evidence|=1<<i;
                }
            }
            if(evidence==(1<<unit.anchors.length)-1)return true;
            if(!relative)return false;
        }
        return false;
    }
}

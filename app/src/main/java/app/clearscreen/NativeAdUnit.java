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
        add("xml_interstitial_tv_close_cd","xml_interstitial_fl_show_container",
                "xml_interstitial_video_content","xml_interstitial_iv_logo");
        add("xml_interstitial_tv_close_cd","express_show_view",
                "xml_interstitial_tv_app_name","xml_interstitial_tv_app_intro");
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
        add("#endCard","ksad_container","ksad_tk_view","ksad_video_container","#badge");
        add("pause_ad_close_img","pause_ad_content","pause_ad_img");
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
    // Some players render the pause creative above a second, scrollable list
    // ad. Its legal links are separate actions. Never treat a consent dialog
    // or text overlapping the creative as a harmless footer.
    private static boolean separateListing(AccessibilityNodeInfo n,AccessibilityNodeInfo target,String text){
        if(!"pause_ad_close_img".equals(id(target))||n.isFocused()||n.isAccessibilityFocused()
                ||n.isLongClickable()||n.isCheckable()||n.isEditable()||n.getChildCount()!=0
                ||!TextUtils.isEmpty(n.getContentDescription())||n.getWindowId()!=target.getWindowId()
                ||!TextUtils.equals(n.getPackageName(),target.getPackageName()))return false;
        if(!("隐私".equals(text)&&"tv_privacy".equals(id(n))||"权限".equals(text)&&"tv_permissions".equals(id(n))))return false;
        AccessibilityNodeInfo parent=n.getParent(),panel=target.getParent();
        if(parent==null||panel==null||!id(parent).equals("ll_app_detail")||parent.getChildCount()>8
                ||PlayerAd.bounds(parent).top<=PlayerAd.bounds(panel).bottom
                ||!PlayerAd.bounds(parent).contains(PlayerAd.bounds(n)))return false;
        boolean privacy=false,permissions=false,company=false;
        for(int i=0;i<parent.getChildCount();i++){
            AccessibilityNodeInfo child=parent.getChild(i);
            if(child==null||!child.isVisibleToUser()||child.isCheckable()||child.isEditable()||child.isPassword())return false;
            String key=id(child);
            privacy|=key.equals("tv_privacy")&&"隐私".equals(SplashSkipper.label(child.getText()));
            permissions|=key.equals("tv_permissions")&&"权限".equals(SplashSkipper.label(child.getText()));
            company|=key.equals("tv_company_name");
        }
        return privacy&&permissions&&company;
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
        return find(root,nodes,screen,"");
    }
    static AccessibilityNodeInfo find(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect screen,String activity){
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
            boolean endCard=TextUtils.equals("top_close_button",n.getContentDescription())
                    &&TextUtils.isEmpty(n.getText())&&inKwaiCreative(n);
            if(endCard)key="#endCard";
            List<Unit> candidates=BY_EXIT.get(key);
            boolean poster=key.equals("iv_home_ad_close")||POSTER_EXIT.matcher(key).matches();
            if((candidates==null&&!poster)||exit==null||!exit.isClickable()||!exit.isEnabled()||exit.isLongClickable()
                    ||!TimedAd.onPage(root,exit,screen)||TimedAd.lockedControl(exit))continue;
            if(!caption&&!endCard&&!(AdExitEvidence.weakExit(exit)||"关闭，按钮，单指双击即可执行。".equals(SplashSkipper.label(exit.getContentDescription()))))continue;
            Rect b=PlayerAd.bounds(exit);
            if(!screen.contains(b)||b.width()<12||b.height()<12||b.width()>screen.width()*.36||b.height()>screen.height()*.15
                    ||!SplashSkipper.safeClickTarget(exit))continue;
            if(endCard&&(b.centerX()<screen.left+screen.width()*.64||b.centerY()>screen.top+screen.height()*.43
                    ||b.width()>screen.width()*.16||b.height()>screen.height()*.13||n.getChildCount()>1))continue;
            if(poster){
                if(key.equals("iv_home_ad_close")?isolatedPoster(root,exit,b,screen,nodes):
                        posterExit(root,exit,b,screen,activity)){
                    if(hit!=null&&!hit.equals(exit))return null;
                    hit=exit;
                }
                if(candidates==null)continue;
            }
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
            if(id(hit).equals("xml_interstitial_tv_close_cd")
                    &&(SplashSkipper.rewardAd(text)||SplashSkipper.rewardAd(desc)
                    ||PlayerAd.blockedText(text)||PlayerAd.blockedText(desc)))return null;
            boolean adCta=id(n).equals("tv_yd_saas_custom_vertical_btn")&&text.equals("立即购买")
                    &&(id(hit).equals("iv_close")||id(hit).equals("v_close"))
                    &&!Rect.intersects(PlayerAd.bounds(hit),PlayerAd.bounds(n));
            if(CustomSkipRule.sensitiveText(text)&&!adCta&&!disclosure(n,text)&&!separateListing(n,hit,text))return null;
            if(CustomSkipRule.sensitiveText(desc)&&!disclosure(n,desc))return null;
        }
        return hit;
    }

    // A poster dialog can be hosted by several different activities. Scope the
    // control to the two-image window itself, never to controls beneath it.
    private static boolean isolatedPoster(AccessibilityNodeInfo root,AccessibilityNodeInfo exit,Rect box,
                                          Rect screen,List<AccessibilityNodeInfo> nodes){
        AccessibilityNodeInfo panel=exit.getParent();
        if(panel==null||panel.getChildCount()!=2||panel.isClickable()||!panel.isVisibleToUser()
                ||!exit.equals(panel.getChild(0))||exit.getChildCount()!=0
                ||!TextUtils.equals(exit.getClassName(),"android.widget.ImageView"))return false;
        AccessibilityNodeInfo artwork=panel.getChild(1);
        if(artwork==null||!artwork.isClickable()||!artwork.isEnabled()||!TimedAd.onPage(root,artwork,screen)
                ||!TextUtils.equals(artwork.getClassName(),"android.widget.ImageView")||artwork.getChildCount()!=0)return false;
        String prefix=root.getPackageName()+":id/iv_home_ad_";
        if(!(prefix+"close").equals(exit.getViewIdResourceName())||!(prefix+"bg").equals(artwork.getViewIdResourceName()))return false;
        Rect frame=PlayerAd.bounds(root),image=PlayerAd.bounds(artwork);
        if(!screen.contains(frame)||!frame.equals(PlayerAd.bounds(panel))||!frame.contains(image)
                ||!frame.contains(box)||frame.height()>=screen.height()*.9||box.bottom>image.top
                ||box.centerX()<frame.left+.8*frame.width()||box.centerY()>frame.top+.18*frame.height()
                ||image.width()<frame.width()*.83||image.height()<frame.height()*.63)return false;
        for(AccessibilityNodeInfo n:nodes){
            if(!n.isVisibleToUser())continue;
            if(!TimedAd.onPage(root,n,frame)||n.isCheckable()||n.isEditable()||n.isLongClickable()
                    ||n.isScrollable()||!TextUtils.isEmpty(n.getText())||!TextUtils.isEmpty(n.getContentDescription()))return false;
            if(!n.equals(exit)&&!n.equals(artwork)&&!n.equals(panel)
                    &&(n.isClickable()||n.getChildCount()!=1||!frame.equals(PlayerAd.bounds(n))))return false;
        }
        return true;
    }
    private static final Pattern POSTER_EXIT=Pattern.compile("iv_close|ivClose|img_close|close_btn|close|close_dialog_lv");
    private static final Pattern POSTER_IMAGE=Pattern.compile("ad_image|iv_adv|ivAdv|ad_img_view|iv_ad|img_advert");
    private static boolean posterExit(AccessibilityNodeInfo root,AccessibilityNodeInfo exit,Rect box,Rect screen,String activity){
        AccessibilityNodeInfo panel=exit.getParent();
        if(panel==null||!panel.isVisibleToUser()||panel.isClickable()||panel.isScrollable()||panel.getChildCount()!=2
                ||!exit.equals(panel.getChild(1))||!String.valueOf(exit.getViewIdResourceName()).startsWith(root.getPackageName()+":id/")
                ||box.width()>screen.width()*.16||box.height()>screen.height()*.09
                ||box.width()>2*box.height()||box.height()>2*box.width())return false;
        if(exit.getChildCount()>0){
            AccessibilityNodeInfo icon=exit.getChild(0);
            if(exit.getChildCount()!=1||icon==null||!id(icon).equals("close_dialog_im")||icon.isClickable())return false;
        }
        Rect frame=PlayerAd.bounds(panel);
        if(!screen.contains(frame)||!frame.contains(box)||frame.width()<screen.width()*.5||frame.height()>=screen.height()*.83)return false;
        AccessibilityNodeInfo content=panel.getChild(0);
        if(content==null||!content.isVisibleToUser()||content.isScrollable())return false;
        boolean named=false,adBadge=false;
        Rect image=null;
        for(AccessibilityNodeInfo n:UiDriver.walkComplete(content)){
            if(!n.isVisibleToUser())continue;
            if(!TimedAd.onPage(root,n,frame)||n.isEditable()||n.isPassword()||n.isCheckable()
                    ||n.isScrollable()||n.isLongClickable()||TimedAd.locked(n))return false;
            String key=id(n);
            if(key.equals("iv_adv_tip"))adBadge=true;
            if(!n.isClickable())continue;
            if(image!=null||!n.isEnabled()||!TextUtils.equals("android.widget.ImageView",n.getClassName()))return false;
            image=PlayerAd.bounds(n);
            named=POSTER_IMAGE.matcher(key).matches()||key.equals("shouye_dialog")&&id(exit).equals("close_dialog_lv")
                    &&"com.guodongbaohe.app.activity.AdvertisementTwoActivity".equals(activity)
                    &&TextUtils.equals("com.guodongbaohe.app",root.getPackageName());
        }
        if(image==null||!frame.contains(image)||!named&&!adBadge||image.width()<frame.width()*.65
                ||image.height()<frame.height()*.58||!image.contains(frame.centerX(),frame.centerY()))return false;
        boolean below=box.top>=image.bottom&&box.top-image.bottom<frame.height()*.19
                &&Math.abs(box.centerX()-image.centerX())<=image.width()*.12;
        boolean corner=image.contains(box)&&box.left>image.left+image.width()*.8&&box.bottom<image.top+.2*image.height()
                &&id(content).equals("layout_video_container")&&id(exit).equals("iv_close");
        return below||corner;
    }

    static boolean separateDoorShortcut(AccessibilityNodeInfo shortcut,AccessibilityNodeInfo exit,String text,String desc){
        if(!"com.qinlin.edoor:id/close".equals(exit.getViewIdResourceName())||!exit.isClickable()
                ||!TextUtils.equals(shortcut.getPackageName(),exit.getPackageName())
                ||shortcut.getWindowId()!=exit.getWindowId()||shortcut.isCheckable()
                ||shortcut.isEditable()||shortcut.isPassword()||shortcut.isLongClickable())return false;
        AccessibilityNodeInfo ad=exit.getParent();
        if(ad==null||(ad=ad.getParent())==null)return false;
        Rect panel=PlayerAd.bounds(ad),box=PlayerAd.bounds(exit),link=PlayerAd.bounds(shortcut);
        if(!panel.contains(box)||link.isEmpty()||box.centerX()<panel.centerX()
                ||box.centerY()>panel.centerY())return false;
        boolean shortcutLink=shortcut.isClickable()&&shortcut.getChildCount()==0&&link.top>panel.bottom
                &&((text.isEmpty()&&desc.equals("申请开门权限"))||(desc.isEmpty()&&text.equals("申请开门权限")));
        boolean status=!shortcut.isClickable()&&text.isEmpty()&&link.contains(panel)
                &&desc.matches("(?:早上|上午|中午|下午|晚上)好，尊敬的业主\\n无开门权限\\n业主权益");
        if(!shortcutLink&&!status)return false;
        if(status){
            boolean owns=false;
            for(AccessibilityNodeInfo p=ad.getParent();p!=null;p=p.getParent())if(p.equals(shortcut)){owns=true;break;}
            if(!owns)return false;
        }
        boolean source=false,badge=false;
        for(AccessibilityNodeInfo n:UiDriver.walkComplete(ad)){
            if(!n.isVisibleToUser())continue;
            if(n.getWindowId()!=exit.getWindowId()||!TextUtils.equals(n.getPackageName(),exit.getPackageName())
                    ||n.isEditable()||n.isCheckable()||n.isPassword())return false;
            Rect b=PlayerAd.bounds(n);
            if(!panel.contains(b)||Rect.intersects(b,box))continue;
            if(id(n).equals("reaper_ad_source_layout"))source=true;
            if(TimedAd.tagged(n))badge=true;
        }
        return source&&badge;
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
            if(id(exit).equals("xml_interstitial_tv_close_cd")
                    &&(!TextUtils.equals(exit.getClassName(),"android.widget.TextView")
                    ||!"关闭".equals(SplashSkipper.label(exit.getText()))||exit.getChildCount()!=0
                    ||box.centerX()<panel.left+panel.width()*.75||box.centerY()>panel.top+panel.height()*.20
                    ||panel.width()<screen.width()*.45||panel.height()<screen.height()*.24))return false;
            if(unit.host.equals("pause_ad_content")&&(box.centerX()<panel.left+panel.width()*.72
                    ||box.centerY()>panel.top+panel.height()*.30||!TextUtils.equals(exit.getClassName(),"android.widget.ImageView")))return false;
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

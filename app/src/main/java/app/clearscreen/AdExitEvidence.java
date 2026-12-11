package app.clearscreen;

import android.graphics.Rect;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Identity and hierarchy evidence for advertising close affordances with weak labels. */
final class AdExitEvidence {
    private static final Pattern EXIT_ID=Pattern.compile(
            "(?:[a-z0-9]+_)*(?:ad|ads|splash|ksad|gdt|tt|adview)_(?:[a-z0-9]+_)*(?:close|skip|dismiss)(?:_button|_btn|_iv|_view|_image|_layout|_area)?"
            +"|(?:iv|btn|img|icon|button|layout)_(?:skip|close)_ad|(?:skip|close)_ad(?:_btn|_button|_iv)?");
    private static final Pattern PANEL_ID=Pattern.compile(
            "(?:[a-z0-9]+_)*(?:ad|ads|splash|ksad|gdt|tt)_(?:[a-z0-9]+_)*(?:container|layer|layout|root|panel|dialog|card|banner|popup)");
    private static final Pattern WEAK=Pattern.compile("关闭|關閉|关闭推广|关闭此推广|跳过推广|继续使用|取消广告|×|✕|[xX]|[Cc]lose");
    private AdExitEvidence(){}

    static int rank(boolean authored,boolean dedicated,boolean explicit,boolean inAdLayer,boolean paired) {
        // A stronger target cannot inherit permission from a weaker one: this is used only after the safety gates.
        if(authored)return 50;
        if(dedicated)return 40;
        if(explicit)return 30;
        if(inAdLayer)return 20;
        return paired?15:10;
    }
    static boolean weakExit(AccessibilityNodeInfo node){
        String text=SplashSkipper.label(node.getText()),desc=SplashSkipper.label(node.getContentDescription());
        return (text.isEmpty()||text.length()<=10&&WEAK.matcher(text).matches())
                &&(desc.isEmpty()||desc.length()<=10&&WEAK.matcher(desc).matches());
    }
    static boolean namedExit(AccessibilityNodeInfo node) {
        String id=resource(node);
        return !id.isEmpty()&&id.length()<100&&EXIT_ID.matcher(id).matches();
    }
    private static String resource(AccessibilityNodeInfo node){
        String id=node.getViewIdResourceName();
        if(id==null||node.getPackageName()==null||!id.startsWith(node.getPackageName()+":id/"))return "";
        return id.substring(id.indexOf('/')+1).toLowerCase(Locale.ROOT);
    }
    static boolean layer(AccessibilityNodeInfo node){
        String id=resource(node);
        return !id.isEmpty()&&id.length()<100&&PANEL_ID.matcher(id).matches();
    }
    static boolean leftSkip(AccessibilityNodeInfo button){
        return "ksad_splash_circle_skip_left_view".equals(resource(button));
    }
    private static boolean edgeClose(String id){
        return id.equals("reading__app_ad_view__close")||id.equals("iv_close");
    }
    static boolean passiveDisclosure(AccessibilityNodeInfo node){
        // An ad's legal footer may mention '权限' and '隐私'. Interactive disclosure rows stay protected.
        if(node.isClickable()||node.isLongClickable()||node.isCheckable()||node.isEditable()||node.isPassword()
                ||node.isFocused()||node.isAccessibilityFocused()||node.getChildCount()!=0)return false;
        String text=SplashSkipper.label(node.getText());
        if(text.length()>240||!text.contains("开发者")||!text.contains("隐私")||!text.contains("权限"))return false;
        String rest=text.replace("隐私政策","").replace("隐私协议","").replace("权限详情","").replace("应用权限","");
        String id=resource(node);
        if(id.equals("inter_app_miit_info")&&text.contains("版本号"))rest=rest.replaceAll("\\s+","").replace("功能|权限|隐私","");
        return !CustomSkipRule.sensitiveText(rest)&&!CustomSkipRule.sensitiveText(SplashSkipper.label(node.getContentDescription()))
                &&(id.equals("stop_ad_app_infos")||id.equals("ad_app_info")
                ||text.contains("版本号")&&(id.equals("inter_app_miit_info")||id.equals("ll_app_info_layout")));
    }
    /** Only an independently marked small native exit on the same advertising panel. */
    static AccessibilityNodeInfo panelExit(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect display){
        if(root==null||nodes.isEmpty()||display.isEmpty())return null;
        AccessibilityNodeInfo hit=null;
        for(AccessibilityNodeInfo node:nodes){
            if(!node.isVisibleToUser())continue;
            if(node.isPassword()||node.isEditable()&&node.isFocused()||SplashSkipper.unsafeWindowNode(node,false))return null;
            if(!node.isClickable()||!node.isEnabled()||node.isLongClickable()||node.isCheckable()
                    ||!(namedExit(node)||edgeClose(resource(node)))||!weakExit(node)
                    ||TimedAd.lockedControl(node)||!TimedAd.onPage(root,node,display))continue;
            if(!SplashSkipper.safeClickTarget(node)||!ownsBadge(node,display))continue;
            if(hit!=null&&!hit.equals(node))return null;
            hit=node;
        }
        return hit;
    }
    private static boolean ownsBadge(AccessibilityNodeInfo button,Rect display){
        Rect box=new Rect();button.getBoundsInScreen(box);
        if(box.width()<12||box.height()<12||!display.contains(box)||box.width()>display.width()/3
                ||box.height()>display.height()/7)return false;
        String id=resource(button);
        AccessibilityNodeInfo parent=button.getParent();
        for(int i=0;i<6&&parent!=null;i++,parent=parent.getParent()){
            if(!parent.isVisibleToUser()||button.getWindowId()!=parent.getWindowId()||
                    !TextUtils.equals(button.getPackageName(),parent.getPackageName())||parent.isScrollable()
                    ||parent.getCollectionInfo()!=null||parent.isEditable()||parent.isCheckable())return false;
            if(edgeClose(id)){
                String group=resource(parent);
                if(id.equals("iv_close")){
                    if(i>=2)return false;
                    if(!group.equals("interact_ad_root"))continue;
                }else if(i!=0||!group.equals("reading_reading_bottom_ad_view"))return false;
            }else if(!layer(parent))continue;
            Rect panel=new Rect();parent.getBoundsInScreen(panel);
            boolean edge=edgeClose(id)&&box.width()<=panel.width()/6&&box.right>=panel.right-panel.width()/8;
            if(edgeClose(id)&&(!edge||box.top>panel.top+panel.height()/6))return false;
            if(!panel.contains(box)||panel.width()<box.width()*2||!edge&&panel.height()<box.height()*2)return false;
            boolean badge=false;
            for(AccessibilityNodeInfo child:UiDriver.walkComplete(parent)){
                if(!child.isVisibleToUser())continue;
                if(child.getWindowId()!=button.getWindowId()||!TextUtils.equals(child.getPackageName(),button.getPackageName())
                        ||child.isEditable()||child.isPassword()||child.isCheckable())return false;
                String label=SplashSkipper.label(child.getText()),desc=SplashSkipper.label(child.getContentDescription());
                if((CustomSkipRule.sensitiveText(label)||CustomSkipRule.sensitiveText(desc))&&!passiveDisclosure(child))return false;
                if(!child.isClickable()&&TimedAd.tagged(child)){
                    Rect mark=new Rect();child.getBoundsInScreen(mark);
                    if(!mark.isEmpty()&&panel.contains(mark)&&!Rect.intersects(mark,box)&&display.contains(mark))badge=true;
                }
            }
            return badge;
        }
        return false;
    }
}

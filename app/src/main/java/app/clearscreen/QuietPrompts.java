package app.clearscreen;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.List;

/** Optional reminders. Only a negative action in the same compact dialog is eligible. */
final class QuietPrompts {
    enum Type {
        VERSION("推迟应用更新提醒",new String[]{"发现新版本","检测到新版本","版本更新","检测到更新","新版本可用","有新版本可用"},
                new String[]{"以后再说","下次再说","暂不更新","稍后提醒","暂不升级"}),
        NOTICE("收起青少年模式介绍",new String[]{"青少年模式介绍","青少年模式提醒","青少年模式使用提示"},
                new String[]{"我知道了","稍后再说"}),
        EXTERNAL("拒绝推广跳转",new String[]{"广告跳转提示","即将打开第三方应用","推广内容将跳转至外部应用","摇一摇跳转提示","即将跳转至广告页面","扭一扭跳转提示","广告即将打开其他应用"},
                new String[]{"留在当前应用","取消跳转","暂不打开","取消打开","留在本页"}),
        REVIEW("推迟评分邀请",new String[]{"给我们评分","为应用评分","给个好评吧","喜欢我们的应用吗","邀请您评分","去应用商店评分"},
                new String[]{"下次再说","以后再说","暂不评价","稍后再说","下次再评","暂不评分"}),
        OFFER("收起限时营销与会员优惠券弹窗",new String[]{"限时促销","新人专享福利","限时特惠","限时优惠活动","新客专享礼包","限时推广"},
                new String[]{"暂不参与","不参与","关闭推广","暂不领取","暂不需要"});
        final String title;
        final String[] prompts,actions;
        Type(String title,String[] prompts,String[] actions){this.title=title;this.prompts=prompts;this.actions=actions;}
    }
    private final SharedPreferences prefs;
    QuietPrompts(Context context){prefs=context.getSharedPreferences("optional-reminders",Context.MODE_PRIVATE);}
    boolean enabled(Type type){return prefs.getBoolean(type.name(),false);}
    boolean enabled(Type type,String pkg){return enabled(type)&&!prefs.getBoolean(type.name()+":"+pkg,false);}
    void exclude(Type type,String pkg,boolean exclude){
        SharedPreferences.Editor edit=prefs.edit();
        if(exclude)edit.putBoolean(type.name()+":"+pkg,true);else edit.remove(type.name()+":"+pkg);
        edit.apply();
    }
    void set(Type type,boolean enabled){prefs.edit().putBoolean(type.name(),enabled).apply();}
    boolean any(){for(Type t:Type.values())if(enabled(t))return true;return false;}
    void controls(MainActivity screen){
        android.widget.LinearLayout panel=screen.card(screen.body);
        panel.addView(screen.bold("减少其他打扰",17,MainActivity.INK));
        screen.space(panel,6);
        screen.paragraph(panel,"只处理有明确退出按钮的提醒。不会关闭已经开启的保护模式，也不会使用优惠券。");
        for(Type t:Type.values())screen.historyToggle(panel,t.title,enabled(t),on->set(t,on));
    }
    void appControls(MainActivity screen,String pkg){
        android.widget.LinearLayout form=screen.skipDialogContent();
        screen.paragraph(form,"这里可暂停已经全局开启的提醒处理。选项仅影响当前应用。");
        if(!any())screen.paragraph(form,"你尚未启用提醒处理。可在「应用内广告」中选择。");
        for(Type t:Type.values())if(enabled(t))screen.historyToggle(form,t.title,enabled(t,pkg),on->exclude(t,pkg,!on));
        new android.app.AlertDialog.Builder(screen).setTitle("此应用的提醒")
                .setView(screen.scrollDialogContent(form)).setPositiveButton("完成",null).show();
    }
    private static boolean contains(String[] choices,CharSequence value){
        for(String text:choices)if(TextUtils.equals(text,value))return true;
        return false;
    }
    PopupMatch find(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect screen){
        if(root==null||!any()||nodes.isEmpty())return null;
        String pkg=String.valueOf(root.getPackageName());
        if(CustomSkipRule.protectedPackage(pkg))return null;
        for(AccessibilityNodeInfo node:nodes){
            if(!TimedAd.onPage(root,node,screen))continue;
            String text=SplashSkipper.label(node.getText())+" "+SplashSkipper.label(node.getContentDescription());
            if(node.isPassword()||node.isEditable()||node.isCheckable()||CustomSkipRule.sensitiveText(text)
                    ||text.matches("(?s).*(家长|监护|年龄|实名|时长限制|人脸|退出青少年|关闭青少年|强制更新|停止服务|安装权限|确认下载|删除|支付|付款|登录验证).*"))return null;
        }
        PopupMatch result=null;
        if(enabled(Type.OFFER,pkg)&&pkg.equals("com.fcbox.hiveconsumer")){
            boolean membership=false;
            for(AccessibilityNodeInfo n:nodes){
                if(TimedAd.onPage(root,n,screen)&&"tv_coupon_type".equals(AdExitEvidence.resource(n))
                        &&TextUtils.equals(n.getText(),"会员")&&!n.isClickable())membership=true;
            }
            if(membership){
                CustomSkipRule offer=CustomSkipRule.popupPreset(pkg,"",pkg+":id/img_close",pkg+":id/cl_coupon");
                result=PopupMatch.find(root,screen,java.util.Collections.singletonList(offer),nodes,null);
                if(result!=null){
                    Rect box=PlayerAd.bounds(result.target),sheet=PlayerAd.bounds(root);
                    if(!screen.contains(box)||sheet.top<screen.top+screen.height()*.45||box.centerX()<sheet.centerX()
                            ||box.centerY()>sheet.top+sheet.height()*.25||box.width()>screen.width()*.18
                            ||!TextUtils.equals(result.target.getClassName(),"android.widget.ImageView"))result=null;
                }
            }
        }
        for(Type type:Type.values()){
            if(!enabled(type,pkg))continue;
            String prompt=null,action=null;
            for(AccessibilityNodeInfo node:nodes){
                if(!TimedAd.onPage(root,node,screen))continue;
                if(!node.isClickable()&&contains(type.prompts,node.getText()))prompt=node.getText().toString();
                if(node.isClickable()&&contains(type.actions,node.getText()))action=node.getText().toString();
            }
            if(prompt==null||action==null)continue;
            CustomSkipRule rule=new CustomSkipRule(pkg,"",CustomSkipRule.POPUP,"",action,prompt);
            PopupMatch current=PopupMatch.find(root,screen,java.util.Collections.singletonList(rule),nodes,null);
            if(current==null||!current.target.isClickable())continue;
            if(result!=null)return null;
            result=current;
        }
        return result;
    }
}

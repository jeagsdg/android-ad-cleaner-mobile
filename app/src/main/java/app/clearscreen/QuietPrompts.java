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
        VERSION("推迟应用更新提醒",new String[]{"发现新版本","检测到新版本","版本更新","检测到更新"},
                new String[]{"以后再说","下次再说","暂不更新","稍后提醒"}),
        NOTICE("收起青少年模式介绍",new String[]{"青少年模式介绍","青少年模式提醒","青少年模式使用提示"},
                new String[]{"我知道了","稍后再说"}),
        EXTERNAL("拒绝推广跳转",new String[]{"广告跳转提示","即将打开第三方应用","推广内容将跳转至外部应用"},
                new String[]{"留在当前应用","取消跳转","暂不打开"});
        final String title;
        final String[] prompts,actions;
        Type(String title,String[] prompts,String[] actions){this.title=title;this.prompts=prompts;this.actions=actions;}
    }
    private final SharedPreferences prefs;
    QuietPrompts(Context context){prefs=context.getSharedPreferences("optional-reminders",Context.MODE_PRIVATE);}
    boolean enabled(Type type){return prefs.getBoolean(type.name(),false);}
    void set(Type type,boolean enabled){prefs.edit().putBoolean(type.name(),enabled).apply();}
    boolean any(){for(Type t:Type.values())if(enabled(t))return true;return false;}
    void controls(MainActivity screen){
        android.widget.LinearLayout panel=screen.card(screen.body);
        panel.addView(screen.bold("减少其他打扰",17,MainActivity.INK));
        screen.space(panel,6);
        screen.paragraph(panel,"只处理明确提供稍后、取消或已读选项的提醒。不会关闭已开启的保护模式。");
        for(Type t:Type.values())screen.historyToggle(panel,t.title,enabled(t),on->set(t,on));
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
        for(Type type:Type.values()){
            if(!enabled(type))continue;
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

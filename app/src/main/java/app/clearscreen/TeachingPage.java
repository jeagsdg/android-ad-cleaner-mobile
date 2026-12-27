package app.clearscreen;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.widget.LinearLayout;

/** No passive recording. A lesson starts for one named app, then waits for
 * the user to confirm the observed result before a fingerprint can be saved. */
final class TeachingPage {
    private TeachingPage(){}
    private static LearnedExit available(MainActivity a,String pkg){
        CleanerService service=CleanerService.get();
        if(service==null||PermissionAccess.state(a)!=PermissionAccess.State.READY){
            a.toast("先连接无障碍，再教净屏跳过");a.accessibility();return null;
        }
        if(!service.readyToSkip()||service.busy){a.toast("服务正在忙，请稍后再试");return null;}
        if(a.store.pausedFromWidget()){a.toast("请先恢复广告处理");return null;}
        if(!a.store.splashEnabled()||a.store.isSplashExcluded(pkg)||a.store.isSkipExcluded(CustomSkipRule.SPLASH,pkg)){
            a.toast("请先为这个应用开启开屏跳过");return null;
        }
        if(CustomSkipRule.protectedPackage(pkg)||new RecognitionSettings(a).mode(pkg)==RecognitionSettings.Mode.CAREFUL){
            a.toast("此应用未开放学习，请检查识别方式");return null;
        }
        return service.learning();
    }
    static void open(MainActivity a,String pkg){
        if(pkg.isEmpty()){a.chooseInstalledApp(selected->open(a,selected),"没有可供选择的应用");return;}
        LearnedExit learning=available(a,pkg);
        if(learning==null)return;
        LaunchTarget target=new LaunchTarget(a,pkg);
        if(target.launch==null){a.toast("暂时无法打开这个应用");return;}
        String name=a.launcherApps().getOrDefault(pkg,pkg);
        new AlertDialog.Builder(a).setTitle("教净屏跳过「"+name+"」")
                .setMessage("接下来 2 分钟，只观察这个应用的开屏广告。\n\n出现「净屏教学」时，先看标注的角落是不是跳过按钮。确认后点「试点」，看到正文再回净屏首页保存。也可以直接点原按钮，部分应用无法识别这次点击。\n\n只学习广告层里能单独识别的无字按钮。保存应用版本、页面和控件标识、所在角落，不保存截图或正文。")
                .setPositiveButton("打开应用",(d,w)->{
                    LearnedExit current=available(a,pkg);
                    if(current==null)return;
                    if(current!=learning){a.toast("服务已重新连接，请重新开始教学");return;}
                    if(!target.current(a))return;
                    learning.start(pkg);
                    a.showPage(0);
                    try{a.startActivity(target.launch);}
                    catch(ActivityNotFoundException|SecurityException unavailable){
                        learning.cancel();a.render();a.toast("未能打开应用，学习已结束");
                    }
                }).setNeutralButton("手动框选按钮",(d,w)->{
                    if(available(a,pkg)!=null&&target.current(a))RulePicker.begin(a,pkg);
                })
                .setNegativeButton("取消",null).show();
    }
    static void notice(MainActivity a,LinearLayout parent,LearnedExit learning){
        String suggestion=learning.suggestion();
        boolean ready=!suggestion.isEmpty();
        String pkg=ready?suggestion:learning.armed();
        if(pkg.isEmpty())return;
        String title=a.launcherApps().getOrDefault(pkg,pkg);
        LinearLayout card=a.card(parent);
        card.addView(a.bold(ready?"记住「"+title+"」的跳过按钮？":"正在学习「"+title+"」",17,MainActivity.INK));
        a.space(card,6);
        if(ready){
            a.paragraph(card,"确认刚才点的是跳过，且广告已关闭。下次遇到相同广告层时再尝试。");
            a.action(card,"记住并启用",true,()->{
                boolean ok=learning.approve(pkg);
                a.toast(ok?"已记住，可在应用详情里清除":"这次学习已失效，请重试");a.render();
            });
        }else{
            a.paragraph(card,"还没确认到按钮。广告出现时，核对「净屏教学」提示的角落再试点，也可以手动框选。");
            a.action(card,"手动框选按钮",false,()->{learning.cancel();a.render();RulePicker.begin(a,pkg);});
        }
        a.linkAction(card,ready?"不保存":"结束学习",()->{learning.cancel();a.render();});
    }
    static void controls(MainActivity a,LinearLayout parent,String pkg){
        LearnedExit saved=new LearnedExit(a);
        if(saved.hasCurrent(pkg))a.linkAction(parent,"忘记教过的跳过按钮",()->{saved.forget(pkg);a.render();a.toast("已忘记此应用的按钮");});
        else a.linkAction(parent,"教净屏跳一次",()->open(a,pkg));
    }
}

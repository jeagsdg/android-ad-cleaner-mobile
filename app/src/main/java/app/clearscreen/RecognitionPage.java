package app.clearscreen;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.widget.LinearLayout;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

final class RecognitionPage {
    static final int FILE_REQUEST=78;
    private static final AtomicBoolean loading=new AtomicBoolean();
    private final MainActivity screen;
    private final RecognitionSettings settings;
    private final ExitMemory memory;
    RecognitionPage(MainActivity screen){
        this.screen=screen;
        settings=new RecognitionSettings(screen);
        memory=new ExitMemory(screen);
    }
    static String modeName(RecognitionSettings.Mode mode){
        if(mode==RecognitionSettings.Mode.CAREFUL)return "稳妥";
        if(mode==RecognitionSettings.Mode.ENHANCED)return "增强";
        return "均衡";
    }
    void open(){
        LinearLayout form=screen.skipDialogContent();
        AlertDialog dialog=new AlertDialog.Builder(screen).setTitle("识别方式")
                .setView(screen.scrollDialogContent(form)).setNegativeButton("完成",null).create();
        for(RecognitionSettings.Mode mode:RecognitionSettings.Mode.values()){
            if(mode==RecognitionSettings.Mode.ENHANCED&&Build.VERSION.SDK_INT<30)continue;
            String note=mode==RecognitionSettings.Mode.CAREFUL?"只用明确的原生出口和已核对的应用规则。"
                    :mode==RecognitionSettings.Mode.BALANCED?"同时识别广告容器、倒计时和分开的跳过按钮。"
                    :"在均衡模式基础上，为你选中的应用增加本地画面识别。";
            screen.action(form,modeName(mode)+(mode==settings.mode()?"　✓":""),settings.mode()==mode,()->{
                settings.mode(mode);dialog.dismiss();screen.render();open();
            });
            screen.paragraph(form,note);
        }
        if(Build.VERSION.SDK_INT>=30&&settings.mode()==RecognitionSettings.Mode.ENHANCED){
            screen.space(form,14);
            form.addView(screen.bold("视觉辅助",17,MainActivity.INK));
            screen.paragraph(form,"仅在疑似开屏广告且常规识别没有找到出口时，临时读取一次画面并在本机检查局部按钮。图像不保存、不上传。没有可信控件时只提供诊断。");
            if(!settings.installed()){
                if(screen.networkFilterAvailable())screen.linkAction(form,loading.get()?"正在获取识别包…":"下载识别包 · 3.4 KB",()->{
                    dialog.dismiss();install(null);
                });
                screen.linkAction(form,"从文件导入识别包",()->{
                    try{
                        screen.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),FILE_REQUEST);
                        dialog.dismiss();
                    }catch(ActivityNotFoundException e){screen.toast("未找到文件选择器");}
                });
            }else{
                screen.linkAction(form,"选择使用视觉辅助的应用",()->screen.chooseInstalledApp(pkg->{
                    dialog.dismiss();ask(pkg);
                },"暂无可选应用"));
                Map<String,String> labels=screen.launcherApps();
                for(String pkg:settings.approved())screen.linkAction(form,"移除　"+labels.getOrDefault(pkg,pkg),()->{
                    settings.approve(pkg,false);dialog.dismiss();open();
                });
                screen.linkAction(form,"移除识别包并恢复均衡模式",()->{
                    settings.uninstall();dialog.dismiss();screen.render();open();
                });
            }
        }
        screen.space(form,12);
        screen.historyToggle(form,"记住有效的开屏控件",memory.enabled(),memory::enable);
        screen.paragraph(form,"在本机记住应用版本和成功关闭过的控件 ID。下次优先检查，应用更新或连续失效后重新识别。关闭后清除记忆。");
        dialog.show();
    }
    void appOptions(LinearLayout panel,String pkg){
        if(Build.VERSION.SDK_INT>=30&&settings.mode()==RecognitionSettings.Mode.ENHANCED){
            boolean approved=settings.approved().contains(pkg);
            screen.linkAction(panel,approved?"关闭此应用的视觉辅助":"为此应用开启视觉辅助",()->{
                if(approved){settings.approve(pkg,false);screen.render();}
                else if(!settings.installed())open();
                else ask(pkg);
            });
        }
        if(memory.remembers(pkg))screen.linkAction(panel,"清除此应用的识别记忆",()->{
            memory.forget(pkg);screen.render();screen.toast("识别记忆已清除");
        });
    }
    private void ask(String pkg){
        String name=screen.launcherApps().getOrDefault(pkg,pkg);
        new AlertDialog.Builder(screen).setTitle("为「"+name+"」启用视觉辅助？")
                .setMessage("遇到符合条件的开屏广告时，净屏会临时读取当前画面，在手机上识别跳过文字或关闭图标。图像不会保存或上传。你可以在应用广告管理中随时关闭。")
                .setNegativeButton("取消",null).setPositiveButton("仅允许此应用",(d,w)->{
                    settings.approve(pkg,true);screen.render();
                    screen.toast(settings.allowed(pkg)?"已开启「"+name+"」的视觉辅助":"未能确认安装信息，请重新选择应用");
                }).show();
    }
    void install(Uri uri){
        if(!loading.compareAndSet(false,true)){screen.toast("正在获取识别包");return;}
        screen.toast("正在校验识别包…");
        new Thread(()->{
            String message;
            try{
                if(uri==null)settings.install(VisualData.fetch());
                else settings.install(screen.getContentResolver().openInputStream(uri));
                message="识别包已就绪，请选择允许的应用";
            }catch(IOException|RuntimeException e){message="识别包未安装。可以重试，或从项目主页下载后导入。";}
            finally{loading.set(false);}
            String notice=message;
            screen.runOnUiThread(()->{
                if(!screen.isDestroyed()&&!screen.isFinishing()){screen.toast(notice);open();}
            });
        },"local-recognition-data").start();
    }
}

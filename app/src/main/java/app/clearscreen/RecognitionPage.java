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
            screen.paragraph(form,"只在你授权的应用中识别开屏按钮。视频提示读不到文字时，点下方已授权的应用，另行允许识别自绘上滑提示。画面仅在本机处理，不保存、不上传。");
            if(!settings.neural()){
                if(settings.installed())screen.paragraph(form,"仍在使用旧版字形模板。升级后可识别更多字体、深浅背景和英文按钮。");
                if(screen.networkFilterAvailable())screen.linkAction(form,loading.get()?"正在获取识别包…":"获取本地识别模型 · 360 KB",()->{
                    dialog.dismiss();install(null);
                });
                screen.linkAction(form,"从文件导入识别包",()->{
                    try{
                        screen.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),FILE_REQUEST);
                        dialog.dismiss();
                    }catch(ActivityNotFoundException e){screen.toast("未找到文件选择器");}
                });
            }
            if(settings.installed()){
                if(settings.neural())screen.paragraph(form,"本地识别模型已就绪。只处理你选中的应用。");
                screen.linkAction(form,"选择使用视觉辅助的应用",()->screen.chooseInstalledApp(pkg->{
                    dialog.dismiss();ask(pkg);
                },"暂无可选应用"));
                Map<String,String> labels=screen.launcherApps();
                for(String pkg:settings.approved()){
                    String app=labels.getOrDefault(pkg,pkg);
                    String controls=settings.drawnAllowed(pkg)?" · 可点自绘按钮":settings.swipeAllowed(pkg)?"":" · 仅原生按钮";
                    screen.linkAction(form,app+controls+(settings.swipeAllowed(pkg)?" · 自绘上滑":""),()->{
                        dialog.dismiss();manageApproval(pkg,app);
                    });
                }
                screen.linkAction(form,"移除识别包并恢复均衡模式",()->{
                    settings.uninstall();dialog.dismiss();screen.render();open();
                });
            }
        }
        screen.space(form,12);
        speedPicker(form,"");
        screen.historyToggle(form,"记住有效的开屏控件",memory.enabled(),memory::enable);
        screen.paragraph(form,"在本机记住应用版本和成功关闭过的控件 ID。下次优先检查，应用更新或连续失效后重新识别。关闭后清除记忆。");
        dialog.show();
    }
    void appOptions(LinearLayout panel,String pkg){
        speedPicker(panel,pkg);
        screen.linkAction(panel,"识别方式　"+(settings.hasOverride(pkg)?modeName(settings.mode(pkg)):"跟随全局"),()->{
            new AlertDialog.Builder(screen).setTitle("此应用的识别方式")
                    .setItems(new String[]{"跟随全局","稳妥 · 明确控件优先","均衡 · 同时核对广告区域"},(d,i)->{
                        settings.override(pkg,i==0?null:i==1?RecognitionSettings.Mode.CAREFUL:RecognitionSettings.Mode.BALANCED);
                        screen.render();
                    }).setNegativeButton("取消",null).show();
        });
        if(Build.VERSION.SDK_INT>=30&&settings.mode()==RecognitionSettings.Mode.ENHANCED){
            boolean approved=settings.approved().contains(pkg);
            screen.linkAction(panel,approved?"管理此应用的视觉辅助":"为此应用开启视觉辅助",()->{
                if(approved)manageApproval(pkg,screen.launcherApps().getOrDefault(pkg,pkg));
                else if(!settings.installed())open();
                else ask(pkg);
            });
        }
        if(memory.remembers(pkg))screen.linkAction(panel,"清除此应用的识别记忆",()->{
            memory.forget(pkg);screen.render();screen.toast("识别记忆已清除");
        });
    }
    private void speedPicker(LinearLayout panel,String pkg){
        ScanPacing strategy=new ScanPacing(screen);
        boolean global=pkg.isEmpty();
        String[] choices=global?new String[]{"智能 · 随页面变化","快速 · 更频繁复查","省电 · 减少静止页扫描"}
                :new String[]{"跟随全局","智能 · 随页面变化","快速 · 更频繁复查","省电 · 减少静止页扫描"};
        int selected=selectedIndex(strategy,pkg);
        String label=screen.getString(R.string.probe_frequency,choices[selected].split(" · ")[0]);
        android.widget.Button control=screen.button(label,false,()->{});
        control.setOnClickListener(v->new AlertDialog.Builder(screen).setTitle("检查频率")
                .setSingleChoiceItems(choices,selectedIndex(strategy,pkg),(d,i)->{
                    int at=global?i:i-1;
                    strategy.configure(pkg,at<0?null:ScanPacing.Speed.values()[at]);
                    control.setText(screen.getString(R.string.probe_frequency,choices[i].split(" · ")[0]));d.dismiss();
                }).setNegativeButton("取消",null).show());
        panel.addView(control,new LinearLayout.LayoutParams(-1,-2));screen.space(panel,6);
    }
    private int selectedIndex(ScanPacing pacing,String pkg){
        if(pkg.isEmpty())return pacing.effective("").ordinal();
        ScanPacing.Speed speed=pacing.setting(pkg);
        return speed==null?0:speed.ordinal()+1;
    }
    private void manageApproval(String pkg,String app){
        boolean active=settings.drawnAllowed(pkg);
        boolean swipe=settings.swipeAllowed(pkg);
        String[] actions=settings.neural()?new String[]{active?"停用自绘按钮点击":"允许点击自绘跳过按钮",
                swipe?"停用自绘上滑识别":"允许识别自绘上滑提示","移除视觉授权"}
                :new String[]{"移除视觉授权"};
        new AlertDialog.Builder(screen).setTitle(app).setItems(actions,(d,i)->{
            if(i==actions.length-1){settings.approve(pkg,false);screen.toast("已移除视觉授权");screen.render();}
            else if(i==1){
                if(swipe){settings.allowSwipe(pkg,false);screen.toast("已停用自绘上滑识别");screen.render();return;}
                new AlertDialog.Builder(screen).setTitle("识别「"+app+"」画面中的上滑提示？")
                        .setMessage("开启使用中广告和上滑跳过后，净屏会在本机短暂读取带广告标记的画面。连续两帧确认允许上滑后，尝试翻到下一页。画面变化时可能误滑或错过奖励。画面不保存、不上传。")
                        .setNegativeButton("取消",null).setPositiveButton("仅允许此应用",(a,w)->{
                            settings.override(pkg,null);settings.allowSwipe(pkg,true);
                            screen.toast(settings.swipeAllowed(pkg)?"已允许识别自绘上滑提示":"请先开启增强和视觉授权");screen.render();
                        }).show();
            }
            else if(active){settings.allowDrawn(pkg,false);screen.toast("已停用自绘按钮点击");screen.render();}
            else new AlertDialog.Builder(screen).setTitle("允许净屏点按自绘的跳过按钮？")
                    .setMessage("仅在「"+app+"」的开屏广告中使用。没有可点击控件时，净屏会在本机比对两帧画面，核对广告标记、跳过文字和位置，再模拟一次点按。画面变化时仍有误触风险。可随时在此关闭。")
                    .setNegativeButton("取消",null).setPositiveButton("仅允许此应用",(a,w)->{
                        settings.override(pkg,null);
                        settings.allowDrawn(pkg,true);
                        screen.toast(settings.drawnAllowed(pkg)?"已允许点击自绘按钮":"请先开启增强和视觉授权");
                        screen.render();
                    }).show();
        }).setNegativeButton("取消",null).show();
    }
    private void ask(String pkg){
        String name=screen.launcherApps().getOrDefault(pkg,pkg);
        new AlertDialog.Builder(screen).setTitle("为「"+name+"」启用视觉辅助？")
                .setMessage("遇到符合条件的开屏广告时，净屏会临时读取当前画面，在手机上识别跳过文字或关闭图标。图像不会保存或上传。你可以在应用广告管理中随时关闭。")
                .setNegativeButton("取消",null).setPositiveButton("仅允许此应用",(d,w)->{
                    settings.override(pkg,null);settings.approve(pkg,true);screen.render();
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

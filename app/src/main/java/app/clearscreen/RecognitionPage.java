package app.clearscreen;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.widget.Button;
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
    void batch(){new VisualAppPicker(screen,settings).open();}
    void open(){
        LinearLayout form=screen.skipDialogContent();
        AlertDialog dialog=new AlertDialog.Builder(screen).setTitle("识别方式")
                .setView(screen.scrollDialogContent(form)).setNegativeButton("完成",null).create();
        RecognitionSettings.Mode current=settings.mode();
        LinearLayout options=new LinearLayout(screen);
        options.setBaselineAligned(false);
        options.setPadding(screen.dp(4),screen.dp(4),screen.dp(4),screen.dp(4));
        options.setBackground(screen.shape(screen.tint(MainActivity.BG),18));
        for(RecognitionSettings.Mode mode:RecognitionSettings.Mode.values()){
            if(mode==RecognitionSettings.Mode.ENHANCED&&Build.VERSION.SDK_INT<30)continue;
            boolean selected=mode==current;
            Button control=screen.button(modeName(mode),selected,()->{
                if(mode==RecognitionSettings.Mode.ENHANCED&&settings.approved().isEmpty()){
                    dialog.dismiss();batch();return;
                }
                if(mode==current)return;
                settings.mode(mode);dialog.dismiss();screen.render();open();
            });
            control.setSelected(selected);
            control.setPadding(screen.dp(2),screen.dp(6),screen.dp(2),screen.dp(6));
            if(!selected)control.setBackground(screen.touchBackground(android.graphics.Color.TRANSPARENT,14,0x1516624c));
            options.addView(control,new LinearLayout.LayoutParams(0,-2,1));
        }
        form.addView(options,new LinearLayout.LayoutParams(-1,-2));screen.space(form,10);
        screen.paragraph(form,current==RecognitionSettings.Mode.CAREFUL?"只处理明确的跳过按钮和已核对的应用规则。"
                :current==RecognitionSettings.Mode.BALANCED?"可识别广告弹窗、倒计时和分开的跳过按钮。无需读取画面。"
                :"同时识别画面里的广告提示。只在已授权的应用中运行。");
        if(Build.VERSION.SDK_INT>=30){
            screen.space(form,18);
            form.addView(screen.bold("画面识别",16,MainActivity.INK));screen.space(form,5);
            screen.paragraph(form,"有些跳过按钮直接画在视频里。选择常用应用，在手机上识别，无需下载。");
            screen.action(form,"选择应用开启增强",true,()->{dialog.dismiss();batch();});
        }
        if(Build.VERSION.SDK_INT>=30){
            java.util.Set<String> apps=settings.approved();
            if(!apps.isEmpty()){
                screen.space(form,14);
                form.addView(screen.bold("已授权的应用 · "+apps.size(),17,MainActivity.INK));
                if(settings.mode()!=RecognitionSettings.Mode.ENHANCED)
                    screen.paragraph(form,"画面识别已暂停，重新选择增强后才会生效。");
                Map<String,String> labels=screen.launcherApps();
                java.util.List<String> ordered=new java.util.ArrayList<>(apps);
                ordered.sort(java.util.Comparator.comparing(pkg->labels.getOrDefault(pkg,pkg)));
                for(String pkg:ordered){
                    String app=labels.getOrDefault(pkg,pkg);
                    boolean draw=settings.drawnAllowed(pkg),swipe=settings.swipeAllowed(pkg);
                    String controls=settings.mode(pkg)!=RecognitionSettings.Mode.ENHANCED?" · 暂停中"
                            :draw&&swipe?" · 点击和上滑":draw?" · 点击跳过":swipe?" · 识别上滑":" · 仅辅助识别";
                    screen.linkAction(form,app+controls,()->{dialog.dismiss();manageApproval(pkg,app);});
                }
                screen.linkAction(form,"撤销全部画面识别授权",()->new AlertDialog.Builder(screen)
                        .setTitle("撤销所有应用的授权？").setMessage("将切回均衡模式。之前允许的自绘点击和上滑识别也会关闭。")
                        .setNegativeButton("取消",null).setPositiveButton("全部撤销",(d,w)->{
                            settings.uninstall();dialog.dismiss();screen.render();
                        }).show());
            }
            if(settings.installed()&&!settings.neural())screen.linkAction(form,"恢复内置识别包",()->{
                settings.useBundle();dialog.dismiss();screen.render();open();
            });
        }
        screen.space(form,18);
        form.addView(screen.bold("速度与记忆",16,MainActivity.INK));screen.space(form,8);
        speedPicker(form,"");
        screen.historyToggle(form,"记住有效的开屏控件",memory.enabled(),memory::enable);
        screen.paragraph(form,"下次优先检查成功跳过的按钮。应用更新后重新识别，关闭此项会清除记忆。");
        if(Build.VERSION.SDK_INT>=30)screen.linkAction(form,"从文件校验并导入识别包",()->{
            try{
                screen.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),FILE_REQUEST);
                dialog.dismiss();
            }catch(ActivityNotFoundException e){screen.toast("未找到文件选择器");}
        });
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
        if(Build.VERSION.SDK_INT>=30){
            boolean approved=settings.approved().contains(pkg);
            screen.linkAction(panel,approved?"管理此应用的视觉辅助":"为此应用开启视觉辅助",()->{
                if(approved)manageApproval(pkg,screen.launcherApps().getOrDefault(pkg,pkg));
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
                        .setMessage("开启应用内广告和上滑跳过后，净屏会在本机短暂读取带广告标记的画面。连续两帧确认允许上滑后，尝试翻到下一页。画面变化时可能误滑或错过奖励。画面不保存、不上传。")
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
    void ask(String pkg){
        new VisualAppPicker(screen,settings).single(pkg);
    }
    void install(Uri uri){
        if(!loading.compareAndSet(false,true)){screen.toast("正在校验识别包");return;}
        screen.toast("正在校验识别包…");
        new Thread(()->{
            String message;
            try{
                settings.install(screen.getContentResolver().openInputStream(uri));
                message="识别包已就绪，请选择允许的应用";
            }catch(IOException|RuntimeException e){message="导入失败。请选择净屏官方识别包，内置模型仍可使用。";}
            finally{loading.set(false);}
            String notice=message;
            screen.runOnUiThread(()->{
                if(!screen.isDestroyed()&&!screen.isFinishing())screen.toast(notice);
            });
        },"local-recognition-data").start();
    }
}

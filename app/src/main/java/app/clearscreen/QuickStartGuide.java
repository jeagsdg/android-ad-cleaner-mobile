package app.clearscreen;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Instructions for this upgrade. Seeing the guide never changes the user's settings. */
final class QuickStartGuide {
    private static final String SEEN="quick-start-500";
    private QuickStartGuide(){}

    static void afterUpdate(MainActivity a){
        if(a.tab!=0||a.isFinishing()||a.isDestroyed()||RulePreview.LOCAL.hasSession())return;
        CleanerService service=CleanerService.get();
        if(service!=null&&service.busy)return;
        SharedPreferences prefs=a.getSharedPreferences("setup-guide",Context.MODE_PRIVATE);
        if(prefs.getBoolean(SEEN,false))return;
        try{
            PackageInfo info=a.getPackageManager().getPackageInfo(a.getPackageName(),0);
            if(!"5.0.0".equals(info.versionName)||info.firstInstallTime<=0||info.lastUpdateTime<info.firstInstallTime)return;
            if(info.lastUpdateTime>info.firstInstallTime)show(a,true);
            // Mark fresh installs too, so a same-version reinstall is quiet.
            prefs.edit().putBoolean(SEEN,true).apply();
        }catch(PackageManager.NameNotFoundException ignored){/* The guide remains available in My. */}
    }

    static void show(MainActivity a,boolean upgrade){
        boolean paused=a.store.pausedFromWidget();
        boolean splash=a.store.splashEnabled(),popup=a.store.popupEnabled();
        boolean both=splash&&popup;
        boolean swipe=a.store.swipeAdsEnabled();
        boolean connected=PermissionAccess.state(a)==PermissionAccess.State.READY;
        LinearLayout page=a.column();
        page.setPadding(a.dp(22),a.dp(22),a.dp(22),a.dp(18));
        page.setBackground(a.shape(a.dark()?0xff19251f:Color.WHITE,24));
        page.addView(a.bold(upgrade?"净屏 "+a.store.appVersion()+" 已更新":"净屏 · 开启指南",14,MainActivity.GREEN));
        a.space(page,7);
        page.addView(a.heading(upgrade?"跳过更多广告，少动几次手":"如何开启广告跳过",21,MainActivity.INK));
        AlertDialog dialog=new AlertDialog.Builder(a).setView(a.scrollDialogContent(page)).create();

        String first=paused?"恢复后沿用暂停前的选择。":both?"已开启开屏跳过和弹窗关闭。":"点「一键开启」，自动跳开屏、关弹窗。";
        first+=swipe?"视频广告允许时自动上滑。":"你关闭的上滑会保持关闭，可在首页单独打开。";
        step(a,page,"1","开启基础跳过",first);
        step(a,page,"2",connected?"无障碍已连接":"在系统中开启净屏",connected?"回首页点「试跳一次」可以检查连接。":"在无障碍设置里打开「净屏」，再回首页确认「正在运行」。");

        String action=paused?"恢复广告处理":!both?"一键开启":!connected?"连接无障碍":!swipe?"开启视频上滑":"知道了";
        if(Build.VERSION.SDK_INT>=30){
            step(a,page,"3","按钮画在视频里？","识别包已内置。选中需要的应用，按需允许识别画面里的按钮和上滑提示。");
            a.linkAction(page,"设置增强识别",()->{dialog.dismiss();new RecognitionPage(a).batch();});
        }else a.space(page,12);
        a.paragraph(page,"还有没跳过的广告？回首页点「刚才没跳过」，可以直接选最近的应用。");
        a.action(page,action,true,()->{
            dialog.dismiss();
            // A widget can change the selection while this dialog is in the background.
            if(paused!=a.store.pausedFromWidget()||splash!=a.store.splashEnabled()
                    ||popup!=a.store.popupEnabled()||swipe!=a.store.swipeAdsEnabled()){
                a.render();return;
            }
            if(paused)a.resumeSelected();
            else if(!both)a.enableRecommended();
            else if(!connected){
                if(PermissionAccess.state(a)!=PermissionAccess.State.READY)a.beginAccessibility();
                else a.render();
            }
            else if(!swipe){a.store.setSwipeAdsEnabled(true);a.render();a.toast("已开启视频上滑");}
        });
        if(!both||paused||!connected||!swipe){
            Button later=a.button("暂不更改",false,dialog::dismiss);
            later.setBackground(a.touchBackground(Color.TRANSPARENT,12,0x1516624c));
            page.addView(later,new LinearLayout.LayoutParams(-1,-2));
        }
        dialog.show();
        if(dialog.getWindow()!=null)dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        if(upgrade&&dialog.getWindow()!=null){
            // Both windows share the render thread. Give the guide its first
            // focus event before drawing the full home page underneath it.
            View home=a.findViewById(android.R.id.content);
            View guide=dialog.getWindow().getDecorView();
            if(!home.isLaidOut()&&home.getVisibility()==View.VISIBLE&&!guide.hasWindowFocus()){
                home.setVisibility(View.GONE);
                Runnable reveal=()->home.setVisibility(View.VISIBLE);
                guide.getViewTreeObserver().addOnWindowFocusChangeListener(focused->{
                    if(focused&&home.getVisibility()==View.GONE)guide.postOnAnimation(reveal);
                });
                // Back or a configuration change can dismiss the guide before focus.
                dialog.setOnDismissListener(ignored->reveal.run());
            }
        }
    }
    private static void step(MainActivity a,LinearLayout page,String number,String title,String detail){
        a.space(page,17);
        LinearLayout row=new LinearLayout(a);
        row.setGravity(Gravity.TOP);
        TextView digit=a.bold(number,14,MainActivity.GREEN);
        digit.setGravity(Gravity.CENTER);
        digit.setBackground(a.shape(a.tint(MainActivity.MINT),14));
        row.addView(digit,new LinearLayout.LayoutParams(a.dp(26),a.dp(26)));
        LinearLayout copy=a.column();
        copy.setPaddingRelative(a.dp(10),0,0,0);
        copy.addView(a.bold(title,16,MainActivity.INK));
        a.space(copy,4);a.paragraph(copy,detail);
        row.addView(copy,new LinearLayout.LayoutParams(0,-2,1));
        page.addView(row);
    }
}

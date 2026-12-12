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
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Instructions for this upgrade. Seeing the guide never changes the user's settings. */
final class QuickStartGuide {
    private static final String SEEN="quick-start-401";
    private QuickStartGuide(){}

    static void afterUpdate(MainActivity a){
        if(a.tab!=0||a.isFinishing()||a.isDestroyed()||RulePreview.LOCAL.hasSession())return;
        CleanerService service=CleanerService.get();
        if(service!=null&&service.busy)return;
        SharedPreferences prefs=a.getSharedPreferences("setup-guide",Context.MODE_PRIVATE);
        if(prefs.getBoolean(SEEN,false))return;
        try{
            PackageInfo info=a.getPackageManager().getPackageInfo(a.getPackageName(),0);
            if(!"4.0.1".equals(info.versionName)||info.firstInstallTime<=0||info.lastUpdateTime<info.firstInstallTime)return;
            if(info.lastUpdateTime>info.firstInstallTime)show(a,true);
            // Mark fresh installs too, so a same-version reinstall is quiet.
            prefs.edit().putBoolean(SEEN,true).apply();
        }catch(PackageManager.NameNotFoundException ignored){/* The guide remains available in My. */}
    }

    static void show(MainActivity a,boolean upgrade){
        boolean paused=a.store.pausedFromWidget();
        boolean both=a.store.splashEnabled()&&a.store.popupEnabled();
        boolean swipe=a.store.swipeAdsEnabled();
        boolean connected=CleanerService.get()!=null;
        LinearLayout page=a.column();
        page.setPadding(a.dp(22),a.dp(22),a.dp(22),a.dp(18));
        page.setBackground(a.shape(a.dark()?0xff19251f:Color.WHITE,24));
        page.addView(a.bold(upgrade?"净屏 "+a.store.appVersion()+" 已更新":"净屏 · 开启指南",14,MainActivity.GREEN));
        a.space(page,7);
        page.addView(a.heading("怎么开启全部跳过功能？",21,MainActivity.INK));
        AlertDialog dialog=new AlertDialog.Builder(a).setView(a.scrollDialogContent(page)).create();

        String first=paused?"已暂停，恢复后沿用原来的选择。":both?"开屏跳过和弹窗关闭已开启。":"点「一键开启」，自动跳开屏、关弹窗。";
        first+=swipe?"视频广告允许时会自动上滑。":"视频上滑已关闭，可在「净化 → 视频与弹窗设置」打开。";
        step(a,page,"1","开启基础跳过",first);
        step(a,page,"2","确认无障碍",connected?"已连接，无需重复授权。":"如系统提示授权，请在无障碍设置里开启「净屏」。回到首页看到「正在运行」即可。");

        String action=paused?"恢复广告处理":!both?"一键开启":!connected?"连接无障碍":!swipe?"开启视频上滑":"知道了";
        if(Build.VERSION.SDK_INT>=30){
            step(a,page,"3","增强识别 · 可选","选「增强」，导入或获取识别包。选择应用后再点它的名称，分别允许自绘按钮点击和自绘上滑识别。");
            a.linkAction(page,"设置增强识别",()->{dialog.dismiss();new RecognitionPage(a).open();});
        }else a.space(page,12);
        if(swipe)a.paragraph(page,"想看完广告领金币？可在「净化 → 视频与弹窗设置」关闭上滑。");
        if(a.networkFilterAvailable())a.paragraph(page,"网络广告过滤需在「净化」中单独开启。");
        a.action(page,action,true,()->{
            dialog.dismiss();
            if(paused||!both||!connected)a.enableRecommended();
            else if(!swipe){a.store.setSwipeAdsEnabled(true);a.render();a.toast("已开启视频上滑");}
        });
        if(!both||paused||!connected||!swipe){
            Button later=a.button("暂不更改",false,dialog::dismiss);
            later.setBackground(a.touchBackground(Color.TRANSPARENT,12,0x1516624c));
            page.addView(later,new LinearLayout.LayoutParams(-1,-2));
        }
        dialog.show();
        if(dialog.getWindow()!=null)dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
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

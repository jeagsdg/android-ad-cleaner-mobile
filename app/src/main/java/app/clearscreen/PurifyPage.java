package app.clearscreen;

import android.widget.LinearLayout;

/** A single place to choose what is allowed. Each switch reuses the original
 * consent flow and leaves unrelated features unchanged. */
final class PurifyPage {
    private PurifyPage(){}
    static void show(MainActivity a){
        boolean splash=a.store.splashEnabled(),popup=a.store.popupEnabled();
        boolean connected=CleanerService.get()!=null;
        a.header("","更多工具",splash||popup?connected?"已连接，可按场景调整。":"广告处理待连接，先检查无障碍。"
                :"先选想减少的打扰，随时可以暂停。");
        LinearLayout main=a.card(a.body);
        main.addView(a.bold("广告处理",18,MainActivity.INK));a.space(main,4);
        if(!splash||!popup){
            boolean paused=a.store.pausedFromWidget();
            a.paragraph(main,paused?"恢复暂停前选择的功能。":a.recommendedSummary());
            a.action(main,paused?"恢复广告处理":"一键开启",true,paused?a::resumeSelected:a::enableRecommended);
        }
        a.historyToggle(main,"开屏广告",splash,on->{a.render();a.toggleSplash();});
        a.historyToggle(main,"应用内广告",popup,on->{a.render();a.togglePopup();});
        if(splash&&popup)a.paragraph(main,"应用内广告包括视频、直播和弹窗。可在下方单独设置上滑跳过。");
        if(!connected&&(splash||popup))a.action(main,"连接无障碍服务",true,a::accessibility);
        a.linkAction(main,"识别方式 · "+RecognitionPage.modeName(new RecognitionSettings(a).mode()),()->new RecognitionPage(a).open());
        a.linkAction(main,"开屏与后台设置",()->a.showPage(MainActivity.SKIP_MANAGEMENT));
        a.linkAction(main,"视频与弹窗设置",()->a.showPage(MainActivity.POPUP_MANAGEMENT));
        a.sectionTitle("按需开启");
        new QuietPrompts(a).controls(a);
        if(!popup){
            a.paragraph(a.body,"以上提醒跟随「应用内广告」运行。");
            a.space(a.body,12);
        }
        LinearLayout system=a.card(a.body);
        system.addView(a.bold("系统推广与通知",18,MainActivity.INK));a.space(system,6);
        a.paragraph(system,"先预览本机的推荐开关和营销通知渠道，再选择要改动的项目。");
        a.action(system,"检查系统广告设置",true,a::chooseClean);
        a.linkAction(system,"改动记录与恢复",()->a.showPage(2));
        if(a.networkFilterAvailable()){
            LinearLayout dns=a.card(a.body);
            dns.addView(a.bold("网络广告过滤",18,MainActivity.INK));a.space(dns,7);
            a.paragraph(dns,"通过本机 VPN 检查 DNS，可放行域名或单独绕过应用。");
            a.linkAction(dns,AdFilterService.running()?"过滤中 · 调整名单":"设置网络过滤",()->a.showPage(6));
        }
        LinearLayout tools=a.card(a.body);
        a.linkAction(tools,"运行诊断与耗电",()->ServiceHealth.open(a));
        if(AccessibilityRecovery.supported())a.linkAction(tools,"无障碍连接守护",a::openRecoveryPage);
        a.linkAction(tools,"桌面小组件",()->ScreenWidget.pin(a));
    }
}

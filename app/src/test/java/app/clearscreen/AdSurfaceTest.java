package app.clearscreen;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=28)
public class AdSurfaceTest {
    private static final Rect SCREEN=TimedAdTest.VIEW;
    private static AccessibilityNodeInfo node(AccessibilityNodeInfo parent,String id,String text,boolean click,Rect bounds){
        AccessibilityNodeInfo n=TimedAdTest.add(parent,text,click,bounds);
        if(id!=null)n.setViewIdResourceName("example.video:id/"+id);
        return n;
    }
    private static AccessibilityNodeInfo branch(AccessibilityNodeInfo parent,String pkg,String id,Rect box){
        AccessibilityNodeInfo n=node(parent,null,"",false,box);
        n.setPackageName(pkg);
        if(id!=null)n.setViewIdResourceName(pkg+":id/"+id);
        n.setClassName("android.widget.FrameLayout");
        return n;
    }

    @Test public void footerCanSaySkipWithoutAdvertisingTheSplashInItsText(){
        String pkg="com.hupu.games";
        AccessibilityNodeInfo root=branch(null,pkg,null,SCREEN);
        AccessibilityNodeInfo cover=branch(root,pkg,"fl_splash_root",SCREEN);
        AccessibilityNodeInfo panel=branch(cover,pkg,null,SCREEN);
        AccessibilityNodeInfo creative=branch(panel,pkg,"fl_api_container",SCREEN);
        Rect box=new Rect(840,2150,1030,2250);
        AccessibilityNodeInfo timer=branch(panel,pkg,"fl_timer",box);
        AccessibilityNodeInfo skip=branch(branch(timer,pkg,null,box),pkg,"tv_time",box);
        skip.setClickable(true);
        for(String value:new String[]{"跳过","跳过 3s","3s 跳过"}){
            skip.setText(value);
            assertEquals(value,skip,SplashSkipper.match(root));
        }
        for(String value:new String[]{"3 秒后可跳过","3","跳过并下载","跳过本任务"}){
            skip.setText(value);
            assertNull(value,SplashSkipper.match(root));
        }
        skip.setText("跳过");creative.setVisibleToUser(false);
        assertNull(SplashSkipper.match(root));
        creative.setVisibleToUser(true);cover.setViewIdResourceName(pkg+":id/content");
        assertNull(SplashSkipper.match(root));
    }

    @Test public void splitSecondsRequireAnIntactCoolapkLaunchSurfaceWhenActivityIsMissing(){
        String pkg="com.coolapk.market";
        AccessibilityNodeInfo root=branch(null,pkg,"root_view",SCREEN);
        AccessibilityNodeInfo ad=branch(root,pkg,"ad_container",new Rect(0,0,1080,1920));
        Rect bottom=new Rect(0,1920,1080,2400);
        AccessibilityNodeInfo footer=branch(root,pkg,"bottom_container",bottom);
        AccessibilityNodeInfo logo=branch(branch(footer,pkg,"logo_container",bottom),pkg,"logo_view",new Rect(330,2080,740,2220));
        AccessibilityNodeInfo row=branch(ad,pkg,null,new Rect(844,320,1040,412));
        AccessibilityNodeInfo text=branch(row,pkg,null,new Rect(875,332,966,401));
        text.setClassName("android.widget.TextView");text.setText("跳过");
        AccessibilityNodeInfo seconds=branch(row,pkg,null,new Rect(978,332,1024,401));
        seconds.setClassName("android.widget.TextView");seconds.setText("3");
        assertEquals(text,SplashSkipper.match(root));
        assertNull(SplashSkipper.match(root,SplashRules.EMPTY,pkg+".view.search.SuperSearchActivity"));
        text.setText("立即进入");assertNull(SplashSkipper.match(root));
        text.setText("跳过");seconds.setText("并下载");assertNull(SplashSkipper.match(root));
        seconds.setText("3");logo.setVisibleToUser(false);assertNull(SplashSkipper.match(root));
    }

    @Test public void posterTextIsTheTouchTargetOnlyWhenTheAdIsBehindIt(){
        AccessibilityNodeInfo root=node(null,null,"",false,SCREEN);
        AccessibilityNodeInfo layer=node(root,null,"",false,SCREEN);
        AccessibilityNodeInfo picture=node(layer,null,"",true,SCREEN);
        picture.setContentDescription("启动图广告");
        AccessibilityNodeInfo button=node(root,"rotating_id","",false,new Rect(844,0,1080,256));
        button.setContentDescription("跳过");
        Rect caption=new Rect(844,184,1034,256);
        AccessibilityNodeInfo label=node(button,null,"跳过",false,caption);
        label.setClassName("android.widget.TextView");
        assertEquals(label,SplashSkipper.match(root));
        button.setClickable(true);
        assertEquals(button,SplashSkipper.match(root));
        assertEquals(caption,AdSurface.retryArea(root,button,"",SCREEN,UiDriver.walkComplete(root)));
        button.setClickable(false);
        AccessibilityNodeInfo overlay=node(root,"other","详情",true,caption);
        assertNull(SplashSkipper.match(root));
        overlay.setVisibleToUser(false);picture.setContentDescription("");
        assertNull(SplashSkipper.match(root));
    }

    @Test public void pageBelowPosterMayCoverOnlyPartOfTheExitInk(){
        AccessibilityNodeInfo root=node(null,null,"",false,SCREEN);
        AccessibilityNodeInfo layer=node(root,null,"",false,SCREEN);
        AccessibilityNodeInfo picture=node(layer,null,"",true,SCREEN);
        picture.setContentDescription("启动图广告");
        AccessibilityNodeInfo button=node(layer,null,"",true,new Rect(844,0,1080,256));
        button.setContentDescription("跳过");
        Rect ink=new Rect(844,184,1034,256);
        AccessibilityNodeInfo label=node(button,null,"跳过",false,ink);
        label.setClassName("android.widget.TextView");
        AccessibilityNodeInfo row=node(root,null,"",true,new Rect(40,207,1040,299));
        AccessibilityNodeInfo coupon=node(row,null,"领60元补贴",true,new Rect(40,208,1040,297));
        Rect top=new Rect(844,184,1034,207);
        assertEquals(top,AdSurface.retryArea(root,button,"",SCREEN,UiDriver.walkComplete(root)));
        button.setClickable(false);
        assertEquals(top,AdSurface.posterTapArea(root,label,SCREEN,UiDriver.walkComplete(root)));
        AccessibilityNodeInfo message=node(root,null,"消息",true,new Rect(967,80,1071,207));
        assertEquals(new Rect(844,184,967,207),AdSurface.posterTapArea(root,label,SCREEN,UiDriver.walkComplete(root)));
        message.setVisibleToUser(false);
        coupon.setVisibleToUser(false);
        row.setBoundsInScreen(new Rect(0,20,1080,221));
        assertEquals(new Rect(844,221,1034,256),AdSurface.posterTapArea(root,label,SCREEN,UiDriver.walkComplete(root)));
        for(Rect block:java.util.List.of(ink,new Rect(0,195,1080,300),new Rect(0,209,1080,240))){
            row.setBoundsInScreen(block);
            assertNull(AdSurface.posterTapArea(root,label,SCREEN,UiDriver.walkComplete(root)));
        }
        row.setContentDescription("启动图广告");
        row.setBoundsInScreen(SCREEN);
        assertNull(AdSurface.posterTapArea(root,label,SCREEN,UiDriver.walkComplete(root)));
    }

    @Test public void onlyTheSeparateJdHeaderMayContributePadding(){
        String pkg="com.jingdong.app.mall";
        AccessibilityNodeInfo root=branch(null,pkg,null,SCREEN);
        AccessibilityNodeInfo splash=branch(root,pkg,"tk",SCREEN);
        AccessibilityNodeInfo layer=branch(splash,pkg,"zx",SCREEN);
        AccessibilityNodeInfo picture=branch(layer,pkg,null,SCREEN);
        picture.setContentDescription("启动图广告");
        picture.setClickable(true);
        AccessibilityNodeInfo button=branch(layer,pkg,"b82",new Rect(896,0,1080,256));
        button.setClickable(true);
        button.setContentDescription("跳过");
        AccessibilityNodeInfo label=branch(button,pkg,"b83",new Rect(896,184,1034,256));
        label.setClassName("android.widget.TextView");
        label.setText("跳过");
        AccessibilityNodeInfo home=branch(root,pkg,"tf",SCREEN);
        AccessibilityNodeInfo body=branch(home,pkg,null,SCREEN);
        Rect bar=new Rect(0,0,1080,334);
        AccessibilityNodeInfo wrapper=branch(body,pkg,"az_",bar);
        wrapper.setClickable(true);
        AccessibilityNodeInfo row=branch(wrapper,pkg,null,bar);
        branch(row,pkg,null,new Rect(967,97,1071,224)).setClickable(true);
        branch(row,pkg,null,new Rect(40,224,1039,316)).setClickable(true);
        assertEquals(new Rect(896,184,967,224),AdSurface.retryArea(root,button,"",SCREEN,UiDriver.walkComplete(root)));
        home.setDrawingOrder(2);
        assertNull(AdSurface.retryArea(root,button,"",SCREEN,UiDriver.walkComplete(root)));
        home.setDrawingOrder(0);
        wrapper.setContentDescription("下载");
        assertNull(AdSurface.retryArea(root,button,"",SCREEN,UiDriver.walkComplete(root)));
        wrapper.setContentDescription("");
        wrapper.setViewIdResourceName(null);
        assertNull(AdSurface.retryArea(root,button,"",SCREEN,UiDriver.walkComplete(root)));
    }

    private static final class CoolapkLaunch {
        final String pkg="com.coolapk.market";
        final AccessibilityNodeInfo root=branch(null,pkg,"root_view",SCREEN);
        final Rect upper=new Rect(0,0,1080,1920),bottom=new Rect(0,1920,1080,2400);
        final AccessibilityNodeInfo ad=branch(root,pkg,"ad_container",upper);
        final AccessibilityNodeInfo footer=branch(root,pkg,"bottom_container",bottom);
        final AccessibilityNodeInfo logo=branch(branch(footer,pkg,"logo_container",bottom),pkg,"logo_view",
                new Rect(330,2080,740,2220));
        Rect retry(AccessibilityNodeInfo control){return AdSurface.retryArea(root,control,"",SCREEN,UiDriver.walkComplete(root));}
    }

    @Test public void topAdNeedsTheMatchingSdkBadgeAndIntactFooterAfterRejection(){
        CoolapkLaunch page=new CoolapkLaunch();
        AccessibilityNodeInfo sdk=branch(page.ad,page.pkg,"tt_splash_main_scene",page.upper);
        Rect exit=new Rect(926,124,1036,234);
        AccessibilityNodeInfo skip=branch(sdk,page.pkg,"tt_splash_skip_btn",exit);
        skip.setClickable(true);skip.setClassName("android.view.View");
        Rect marker=new Rect(55,1771,143,1810);
        AccessibilityNodeInfo badge=branch(sdk,page.pkg,"tt_ad_logo",marker);
        assertEquals(exit,page.retry(skip));
        skip.setContentDescription("下载");assertNull(page.retry(skip));skip.setContentDescription("");
        sdk.setViewIdResourceName(page.pkg+":id/tt_splash_view");assertNull(page.retry(skip));
        badge.setViewIdResourceName(page.pkg+":id/tt_splash_ad_logo");assertEquals(exit,page.retry(skip));
        badge.setBoundsInScreen(exit);assertNull(page.retry(skip));
        badge.setBoundsInScreen(marker);
        page.logo.setVisibleToUser(false);assertNull(page.retry(skip));
    }

    @Test public void captionInsideAdOrAboveItMustRemainAStandaloneExit(){
        CoolapkLaunch page=new CoolapkLaunch();
        Rect printed=new Rect(875,160,1040,228);
        AccessibilityNodeInfo control=branch(page.root,page.pkg,"skip_button",new Rect(850,120,1060,255));
        control.setClickable(true);
        AccessibilityNodeInfo label=branch(control,page.pkg,null,printed);
        label.setClassName("android.widget.TextView");label.setText("跳过 1");
        assertEquals(printed,page.retry(control));
        assertNull(AdSurface.retryArea(page.root,control,page.pkg+".view.search.SuperSearchActivity",SCREEN,UiDriver.walkComplete(page.root)));
        label.setText("跳过并下载");assertNull(page.retry(control));
        label.setText("5秒后可跳过");assertNull(page.retry(control));
        label.setText("4s | Skip");label.setContentDescription("下载");assertNull(page.retry(control));
        label.setContentDescription("");assertEquals(printed,page.retry(control));
        label.setBoundsInScreen(new Rect(851,120,853,122));assertNull(page.retry(control));

        AccessibilityNodeInfo text=branch(page.ad,page.pkg,null,printed);
        text.setClassName("android.widget.TextView");text.setClickable(true);text.setText("跳过 3");
        assertEquals(printed,page.retry(text));
        text.setText("跳过当前任务");assertNull(page.retry(text));
        text.setText("跳过 3");page.logo.setClickable(true);assertNull(page.retry(text));
    }

    @Test public void visibleAndSpokenButtonLabelsMustAgreeAcrossWrappers(){
        AccessibilityNodeInfo button=node(null,"tt_splash_skip_btn","",true,TimedAdTest.EXIT);
        button.setContentDescription("跳过");
        AccessibilityNodeInfo label=node(node(button,null,"",false,TimedAdTest.EXIT),null,"跳过",false,TimedAdTest.EXIT);
        assertTrue(SplashSkipper.safeClickTarget(button));
        label.setText("跳过并下载");assertFalse(SplashSkipper.safeClickTarget(button));
        label.setText("跳过");label.setContentDescription("打开应用");assertFalse(SplashSkipper.safeClickTarget(button));
        label.setContentDescription("");label.setText("3");assertTrue(SplashSkipper.safeClickTarget(button));
        label.setText("Skip and download");assertFalse(SplashSkipper.safeClickTarget(button));
        label.setVisibleToUser(false);assertTrue(SplashSkipper.safeClickTarget(button));
    }
    @Test public void posterWithItsOwnLaunchAdLabelMayHaveASeparateLink() {
        AccessibilityNodeInfo root=node(null,null,"",false,SCREEN);
        AccessibilityNodeInfo poster=node(root,"welcome_iv_ad","",false,new Rect(0,0,1080,2060));
        poster.setClassName("android.widget.ImageView");
        AccessibilityNodeInfo marker=node(root,"tv_ad_label","",false,new Rect(20,90,104,145));
        AccessibilityNodeInfo timer=node(root,"welcome_tv_timer","跳过 3",true,TimedAdTest.EXIT);
        timer.setClassName("android.widget.TextView");
        node(root,"root_goto_ad_detail","",true,new Rect(50,1780,1030,1960));
        assertEquals(timer,SplashSkipper.match(root));
        timer.setText("3 秒后可跳过");assertNull(SplashSkipper.match(root));
        timer.setText("跳过 3");marker.setVisibleToUser(false);assertNull(SplashSkipper.match(root));
        marker.setVisibleToUser(true);poster.setViewIdResourceName("example.video:id/welcome");
        assertNull(SplashSkipper.match(root));
    }

    @Test public void bottomTimerNeedsMatchedArtworkAndFooterOnAFullCover(){
        AccessibilityNodeInfo root=node(null,null,"",false,SCREEN);
        AccessibilityNodeInfo cover=node(root,null,"",true,SCREEN);
        AccessibilityNodeInfo image=node(cover,null,"",false,SCREEN);
        image.setClassName("android.widget.ImageView");
        AccessibilityNodeInfo timer=node(node(cover,null,"",false,new Rect(835,2150,1080,2400)),
                null,"跳过 5",true,new Rect(856,2187,1006,2268));
        timer.setClassName("android.widget.TextView");
        assertNull(SplashSkipper.match(root));
        AccessibilityNodeInfo mark=node(cover,null,"",false,new Rect(72,2227,132,2268));
        mark.setClassName("android.widget.TextView");
        assertEquals(timer,SplashSkipper.match(root));
        assertNull(SplashSkipper.match(root,SplashRules.EMPTY,"example.UserGuideActivity"));
        mark.setText("教程");assertNull(SplashSkipper.match(root));
        mark.setText("");image.setVisibleToUser(false);assertNull(SplashSkipper.match(root));
        image.setVisibleToUser(true);timer.setText("跳过");assertNull(SplashSkipper.match(root));
    }
    @Test public void leftSkipNeedsItsSdkLayerBadgeAndReadableButton(){
        AccessibilityNodeInfo root=node(null,null,"",false,SCREEN);
        AccessibilityNodeInfo layer=node(root,"ksad_splash_root_container","",false,SCREEN);
        Rect corner=new Rect(55,120,155,220);
        AccessibilityNodeInfo button=node(layer,"ksad_splash_circle_skip_left_view","",true,corner);
        AccessibilityNodeInfo label=node(button,null,"跳过",false,corner);
        assertNull(SplashSkipper.match(root));
        node(layer,"ksad_logo_text","广告",false,new Rect(60,1800,175,1860));
        assertEquals(button,SplashSkipper.match(root));
        label.setText("跳过验证");assertNull(SplashSkipper.match(root));
        label.setText("跳过");button.setViewIdResourceName("example.video:id/back");
        assertNull(SplashSkipper.match(root));
    }
    @Test public void cornerIconIsLocalToItsBannerAndNeverActsOnConsent(){
        AccessibilityNodeInfo root=node(null,null,"",false,SCREEN);
        AccessibilityNodeInfo panel=node(root,"interact_ad_root","",true,new Rect(60,400,1020,1700));
        AccessibilityNodeInfo close=node(panel,"iv_close","",true,new Rect(921,430,981,490));
        node(root,null,"广告",false,new Rect(120,480,210,515));
        assertNull(PopupMatch.findGenericAd(root,SCREEN));
        node(panel,null,"广告",false,new Rect(130,490,230,525));
        AccessibilityNodeInfo info=node(panel,"inter_app_miit_info","开发者：示例 版本号 2 功能 | 权限 | 隐私",false,new Rect(110,1470,900,1550));
        assertEquals(close,PopupMatch.findGenericAd(root,SCREEN).target);
        info.setClickable(true);assertNull(PopupMatch.findGenericAd(root,SCREEN));
        info.setClickable(false);info.setText("开发者：示例 版本号 2 功能 | 权限 | 隐私 付款");
        assertNull(PopupMatch.findGenericAd(root,SCREEN));
        info.setText("");panel.setViewIdResourceName("example.video:id/content");
        assertNull(PopupMatch.findGenericAd(root,SCREEN));
    }
    @Test public void textInsideAnAdLayerNeedsNoSecondTextBadge(){
        AccessibilityNodeInfo root=node(null,null,"",false,SCREEN);
        AccessibilityNodeInfo layer=node(root,"ad_container","",false,SCREEN);
        AccessibilityNodeInfo button=node(layer,"sdk_skip_area","",true,TimedAdTest.EXIT);
        node(button,null,"4s | Skip",false,TimedAdTest.EXIT);
        assertEquals(button,SplashSkipper.match(root));
        layer.setViewIdResourceName("example.video:id/list_container");assertNull(SplashSkipper.match(root));
        layer.setViewIdResourceName("example.video:id/ad_container");layer.setScrollable(true);assertNull(SplashSkipper.match(root));
    }
    @Test public void adjacentSdkSkipIsNotAnOrdinaryAppControl(){
        AccessibilityNodeInfo root=node(null,null,"",false,SCREEN);
        AccessibilityNodeInfo layer=node(root,"ad_container","",false,SCREEN);
        AccessibilityNodeInfo button=node(root,"skip_button","",true,TimedAdTest.EXIT);
        AccessibilityNodeInfo label=node(button,null,"跳过 1",false,TimedAdTest.EXIT);
        assertEquals(button,SplashSkipper.match(root));label.setText("15秒后可跳过");assertNull(SplashSkipper.match(root));
        label.setText("跳过");layer.setVisibleToUser(false);assertNull(SplashSkipper.match(root));
    }
    @Test public void fullPageCanPointToTheParentOfTheVisibleTextNotTheWholeOverlay(){
        AccessibilityNodeInfo root=node(null,null,"",false,SCREEN);node(root,null,"广告",false,new Rect(50,80,160,140));
        node(root,null,"15秒后可跳过",false,new Rect(70,145,270,205));
        AccessibilityNodeInfo button=node(root,null,"",true,TimedAdTest.EXIT);
        node(button,null,"关闭广告",false,new Rect(850,110,997,171));
        assertEquals(button,PopupMatch.findGenericAd(root,SCREEN).target);
        button.setBoundsInScreen(SCREEN);assertNull(PopupMatch.findGenericAd(root,SCREEN));
    }
    @Test public void reportMenuIsOnlyContextNeverTheTarget(){
        AccessibilityNodeInfo root=node(null,null,"",false,SCREEN);
        AccessibilityNodeInfo sheet=node(root,null,"",false,new Rect(0,1800,1080,2400));
        AccessibilityNodeInfo exit=node(sheet,null,"关闭此广告",true,new Rect(0,2080,1080,2220));
        AccessibilityNodeInfo report=node(sheet,null,"举报广告",true,new Rect(100,1870,330,1990));
        assertEquals(exit,PopupMatch.findGenericAd(root,SCREEN).target);
        report.setText("举报");assertNull(PopupMatch.findGenericAd(root,SCREEN));
        exit.setViewIdResourceName("example.video:id/close_ad");report.setViewIdResourceName("example.video:id/report_ad");
        assertEquals(exit,PopupMatch.findGenericAd(root,SCREEN).target);
        report.setBoundsInScreen(new Rect(100,150,250,260));assertNull(PopupMatch.findGenericAd(root,SCREEN));
        report.setBoundsInScreen(new Rect(100,1870,330,1990));report.setText("举报广告");
        node(sheet,null,"关闭此广告",true,new Rect(0,2240,1080,2370));
        assertNull(PopupMatch.findGenericAd(root,SCREEN));
    }
    @Test public void skipCaptionCanOnlyAddressItsCoincidentSdkImageButton(){
        Rect bounds=new Rect(920,90,1040,210);
        AccessibilityNodeInfo root=node(null,null,"",false,SCREEN);
        AccessibilityNodeInfo layer=node(root,null,"",false,SCREEN);
        layer.setViewIdResourceName("example.video:id/ksad_splash_root_container");
        AccessibilityNodeInfo row=node(layer,null,"",false,new Rect(740,75,1060,290));
        AccessibilityNodeInfo button=node(row,null,"",true,bounds);
        button.setClassName("android.widget.ImageView");
        AccessibilityNodeInfo overlay=node(row,null,"",false,bounds);
        AccessibilityNodeInfo caption=node(overlay,null,"跳过",false,new Rect(934,105,1020,175));
        caption.setClassName("android.widget.TextView");
        assertEquals(button,AdSurface.overlaidExit(root,caption,SCREEN));
        button.setText("取消下载");assertNull(AdSurface.overlaidExit(root,caption,SCREEN));button.setText("");
        overlay.setBoundsInScreen(new Rect(710,10,820,70));assertNull(AdSurface.overlaidExit(root,caption,SCREEN));
        overlay.setBoundsInScreen(bounds);layer.setViewIdResourceName("example.video:id/files");
        assertNull(AdSurface.overlaidExit(root,caption,SCREEN));
    }

    @Test public void passiveLegalCopyInAnotherAdCannotExemptAFileOrPaymentDialog() {
        String pkg="com.xunlei.downloadprovider",prefix=pkg+":id/";
        Rect upper=new Rect(10,20,800,600),lower=new Rect(10,1200,800,1810);
        AccessibilityNodeInfo root=node(null,null,"",false,SCREEN);
        AccessibilityNodeInfo ad=node(root,null,"",false,upper);ad.setViewIdResourceName(prefix+"ad_container");
        AccessibilityNodeInfo poster=node(ad,null,"",false,upper);
        String legal="应用名称：- | 应用版本：- | 开发者：- | 权限详情 > | 隐私协议 > | 功能介绍 >";
        AccessibilityNodeInfo copy=node(poster,null,legal,false,new Rect(20,105,760,150));
        copy.setViewIdResourceName(prefix+"stop_ad_app_infos");copy.setClassName("android.widget.TextView");
        AccessibilityNodeInfo banner=node(root,null,"",false,lower);banner.setViewIdResourceName(prefix+"play_detail_ad_container");
        AccessibilityNodeInfo row=node(banner,null,"",false,lower);
        AccessibilityNodeInfo close=node(row,null,"",true,new Rect(690,1210,785,1290));close.setViewIdResourceName(prefix+"close_iv");
        for(AccessibilityNodeInfo n:java.util.Arrays.asList(root,ad,poster,copy,banner,row,close))n.setPackageName(pkg);
        assertEquals(pkg,copy.getPackageName());
        assertEquals(pkg,close.getPackageName());
        assertEquals(prefix+"ad_container",copy.getParent().getParent().getViewIdResourceName());
        assertEquals(prefix+"play_detail_ad_container",close.getParent().getParent().getViewIdResourceName());
        assertTrue(PopupAdRules.separateAdDisclosure(copy,legal,close));
        assertFalse(PopupAdRules.separateAdDisclosure(copy,legal.replace("应用名称：-","应用名称：确认支付"),close));
        copy.setClickable(true);assertFalse(PopupAdRules.separateAdDisclosure(copy,legal,close));copy.setClickable(false);
        close.setViewIdResourceName(prefix+"cancel_download");assertFalse(PopupAdRules.separateAdDisclosure(copy,legal,close));
    }

    @Test public void flattenedSheetRequiresAdjacentReportAndCancelRows(){
        AccessibilityNodeInfo root=node(null,null,"",false,SCREEN);
        AccessibilityNodeInfo exit=node(root,null,"关闭此广告",true,new Rect(0,2000,1080,2120));
        node(root,null,"举报广告",true,new Rect(0,2120,1080,2240));
        AccessibilityNodeInfo cancel=node(root,null,"取消",true,new Rect(0,2240,1080,2360));
        assertEquals(exit,PopupMatch.findGenericAd(root,SCREEN).target);
        cancel.setBoundsInScreen(new Rect(10,200,240,290));assertNull(PopupMatch.findGenericAd(root,SCREEN));
    }

}

package app.clearscreen;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static app.clearscreen.TimedAdTest.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=28)
public class AdStageTest {
    private static AccessibilityNodeInfo node(AccessibilityNodeInfo parent,String id,boolean click,Rect rect){
        AccessibilityNodeInfo n=add(parent,"",click,rect);
        if(!id.isEmpty())n.setViewIdResourceName("example.video:id/"+id);
        return n;
    }
    private static AccessibilityNodeInfo find(AccessibilityNodeInfo root){
        return NativeAdUnit.find(root,UiDriver.walkComplete(root),VIEW);
    }
    @Test public void videoEndCardNeedsTheCorrectSurfaceAndAnIndependentBadge(){
        AccessibilityNodeInfo root=node(null,"",false,VIEW);
        AccessibilityNodeInfo card=node(root,"ksad_container",false,VIEW);
        AccessibilityNodeInfo video=node(card,"ksad_video_container",true,VIEW);
        AccessibilityNodeInfo ink=node(card,"ksad_tk_view",false,VIEW);
        AccessibilityNodeInfo area=node(ink,"",false,new Rect(90,400,990,2200));
        AccessibilityNodeInfo frame=node(area,"",true,new Rect(749,695,902,844));
        AccessibilityNodeInfo close=node(frame,"",true,new Rect(801,723,870,793));
        close.setContentDescription("top_close_button");
        node(close,"",false,new Rect(811,733,850,782)).setClassName("android.widget.ImageView");
        assertNull(find(root));
        AccessibilityNodeInfo tag=add(area,"广告",false,new Rect(160,2000,231,2075));
        assertEquals(close,find(root));
        tag.setVisibleToUser(false);assertNull(find(root));tag.setVisibleToUser(true);
        video.setViewIdResourceName("other:id/ksad_video_container");assertNull(find(root));
        video.setViewIdResourceName("example.video:id/ksad_video_container");
        close.setText("查看详情");assertNull(find(root));close.setText("");
        close.setContentDescription("top_cta_button");assertNull(find(root));
        close.setContentDescription("top_close_button");assertEquals(close,find(root));
        close.setBoundsInScreen(new Rect(893,2190,965,2250));assertNull(find(root));
        close.setBoundsInScreen(new Rect(801,723,870,793));
        add(area,"同意并支付",true,new Rect(500,1300,910,1390));
        assertNull(find(root));
    }
    @Test public void imageOnlyLaunchAdCanOutlastTheNormalWindowWithoutMakingItsClockClickable(){
        AccessibilityNodeInfo root=node(null,"",false,VIEW);
        AccessibilityNodeInfo ad=node(root,"main_adv_background",false,VIEW);
        AccessibilityNodeInfo art=node(ad,"adver_image_view",true,VIEW);
        AccessibilityNodeInfo exit=node(ad,"skip_ad_text_view",true,new Rect(720,105,1006,182));
        exit.setText("15s后关闭");
        TimedAd.Watch watch=new TimedAd.Watch();
        java.util.List<AccessibilityNodeInfo> nodes=UiDriver.walkComplete(root);
        assertNull(TimedAd.inspect(root,nodes,VIEW));
        assertNull(SdkExit.find(root,nodes,VIEW,"example.video.Init",true));
        TimedAd.Evidence clock=TimedAd.inspect(root,nodes,VIEW,true);
        assertNotNull(clock);assertEquals(TimedAd.Source.SDK_TIMER,clock.source);
        assertEquals(15,clock.seconds);assertEquals(18000,watch.observe(clock,0));
        assertEquals(18000,watch.observe(clock,13000));
        assertEquals(0,watch.observe(clock,18001));
        exit.setText("关闭");nodes=UiDriver.walkComplete(root);
        TimedAd.Evidence ready=TimedAd.inspect(root,nodes,VIEW,true);
        assertTrue(watch.matches(ready,15050));
        assertFalse(TimedAd.fullPageExit(root,exit,VIEW,ready));
        assertEquals(exit,SdkExit.find(root,nodes,VIEW,"example.video.Init",true));
        exit.setText("领取奖励");nodes=UiDriver.walkComplete(root);
        assertNull(SdkExit.find(root,nodes,VIEW,"example.video.Init",true));
        exit.setText("15s后关闭");art.setVisibleToUser(false);
        assertNull(TimedAd.inspect(root,UiDriver.walkComplete(root),VIEW,true));
        art.setVisibleToUser(true);exit.setClickable(false);
        assertNotNull(TimedAd.inspect(root,UiDriver.walkComplete(root),VIEW,true));
        add(ad,"同意支付",true,new Rect(80,1300,880,1500));
        assertNull(TimedAd.inspect(root,UiDriver.walkComplete(root),VIEW,true));
    }
    @Test public void compressedImageAndClockMayFetchParentsOnlyAfterARealExitAppears(){
        AccessibilityNodeInfo root=node(null,"",false,VIEW);
        node(root,"adver_image_view",true,VIEW);
        AccessibilityNodeInfo exit=node(root,"skip_ad_text_view",true,new Rect(733,301,1047,428));
        exit.setText("35s后关闭");
        java.util.List<AccessibilityNodeInfo> nodes=UiDriver.walkComplete(root);
        TimedAd.Evidence clock=TimedAd.inspect(root,nodes,VIEW,true);
        assertNotNull(clock);assertEquals(35,clock.seconds);
        assertFalse(AdHierarchy.missingParent(root,nodes,VIEW,clock));
        TimedAd.Watch watch=new TimedAd.Watch();
        assertEquals(38000,watch.observe(clock,0));
        exit.setText("关闭");nodes=UiDriver.walkComplete(root);
        TimedAd.Evidence ready=TimedAd.inspect(root,nodes,VIEW,true);
        assertTrue(watch.matches(ready,35000));
        assertTrue(AdHierarchy.missingParent(root,nodes,VIEW,ready));
        assertNull(SdkExit.find(root,nodes,VIEW,"example.video.Init",true));
        assertNull(TimedAd.inspect(root,nodes,VIEW));
        exit.setText("去下载");nodes=UiDriver.walkComplete(root);
        assertFalse(AdHierarchy.missingParent(root,nodes,VIEW,TimedAd.inspect(root,nodes,VIEW,true)));
        assertNull(SdkExit.find(root,nodes,VIEW,"example.video.Init",true));
    }
    @Test public void pauseCreativeClosesOnlyItsOwnImageNotTheButtonBeneath(){
        AccessibilityNodeInfo root=node(null,"",false,VIEW);
        Rect frame=new Rect(240,225,820,561);
        AccessibilityNodeInfo lay=node(root,"pause_ad_lay",true,new Rect(240,225,820,656));
        AccessibilityNodeInfo layer=node(lay,"pause_ad_content",false,frame);
        AccessibilityNodeInfo close=node(layer,"pause_ad_close_img",true,new Rect(703,239,793,293));
        close.setClassName("android.widget.ImageView");
        node(lay,"pause_ad_bottom_btn",true,new Rect(670,590,805,645));
        node(lay,"pause_ad_img",false,frame);
        assertNull(find(root));
        node(layer,"pause_ad_img",false,frame);
        assertEquals(close,find(root));
        AccessibilityNodeInfo footer=node(root,"ll_app_detail",false,new Rect(120,1600,980,1660));
        AccessibilityNodeInfo privacy=node(footer,"tv_privacy",true,new Rect(125,1600,200,1660));privacy.setText("隐私");
        node(footer,"tv_permissions",true,new Rect(230,1600,310,1660)).setText("权限");
        assertNull(find(root));
        node(footer,"tv_company_name",false,new Rect(410,1600,900,1660));
        assertEquals(close,find(root));
        privacy.setText("确认隐私协议");assertNull(find(root));
        privacy.setText("隐私");footer.setBoundsInScreen(frame);assertNull(find(root));
        footer.setBoundsInScreen(new Rect(120,1600,980,1660));assertEquals(close,find(root));
        close.setClassName("android.widget.ProgressBar");assertNull(find(root));
        close.setClassName("android.widget.ImageView");
        close.setBoundsInScreen(new Rect(262,498,360,541));assertNull(find(root));
    }
    @Test public void ratingControlsInsideSdkCreativeAreNeverAnExitOrPermissionToActOnAnotherPage(){
        AccessibilityNodeInfo root=node(null,"",false,VIEW);
        AccessibilityNodeInfo app=node(root,"",false,VIEW);
        app.setViewIdResourceName("app");
        AccessibilityNodeInfo area=node(app,"",false,new Rect(80,310,1000,2190));
        area.setViewIdResourceName("ad_area");
        AccessibilityNodeInfo exit=node(area,"",true,new Rect(879,345,949,418));
        exit.setViewIdResourceName("close_btn");
        AccessibilityNodeInfo art=node(area,"",true,new Rect(80,490,1000,1980));
        AccessibilityNodeInfo group=node(art,"",false,new Rect(330,1400,680,1460));
        group.setClassName("android.widget.RadioGroup");
        AccessibilityNodeInfo rating=null;
        for(int i=0;i<5;i++){
            rating=node(group,"",true,new Rect(330+i*70,1400,400+i*70,1460));
            rating.setCheckable(true);rating.setClassName("android.widget.RadioButton");
        }
        assertEquals(exit,sdk(root));
        assertNull(SdkExit.find(root,UiDriver.walkComplete(root),VIEW,"other.Player",false));
        rating.setText("同意");assertNull(sdk(root));rating.setText("");
        group.setClassName("android.widget.LinearLayout");assertNull(sdk(root));
        group.setClassName("android.widget.RadioGroup");assertEquals(exit,sdk(root));
        AccessibilityNodeInfo privacy=node(art,"",true,new Rect(350,1750,500,1810));
        privacy.setCheckable(true);assertNull(sdk(root));
    }
    @Test public void interstitialWaitsForTheCoveringClickTargetToDisappear(){
        String host="com.windmill.sdk.widget.InterstitialView_4012003";
        AccessibilityNodeInfo root=node(null,"",false,VIEW);
        AccessibilityNodeInfo group=node(root,"tobid_interstitial_click_group",true,new Rect(140,443,940,1851));
        Rect region=new Rect(275,498,419,561);
        AccessibilityNodeInfo shade=node(group,"tobid_interstitial_skip_shade",true,region);
        AccessibilityNodeInfo exit=node(group,"tobid_interstitial_skip_ll",true,region);
        node(exit,"tobid_interstitial_skip_text",false,new Rect(305,513,389,546));
        node(group,"tobid_interstitial_post_image",true,new Rect(164,808,916,1231));
        assertNull(SdkExit.find(root,UiDriver.walkComplete(root),VIEW,host,false));
        shade.setVisibleToUser(false);
        assertEquals(exit,SdkExit.find(root,UiDriver.walkComplete(root),VIEW,host,false));
        shade.setVisibleToUser(true);
        shade.setBoundsInScreen(new Rect(440,498,530,561));
        assertEquals(exit,SdkExit.find(root,UiDriver.walkComplete(root),VIEW,host,false));
    }
    private static AccessibilityNodeInfo sdk(AccessibilityNodeInfo root){
        return SdkExit.find(root,UiDriver.walkComplete(root),VIEW,"com.sigmob.sdk.base.common.TransparentAdActivity",false);
    }
    @Test public void displacedDecorDuringWindowAnimationIsNotAVisibleLaunch(){
        AccessibilityNodeInfo root=node(null,"",false,new Rect(0,2300,1080,4700));
        node(root,"",false,new Rect(0,2300,1080,2410)).setViewIdResourceName("android:id/statusBarBackground");
        add(root,"跳过广告",true,new Rect(800,2415,1020,2503));
        assertNull(SplashSkipper.match(root));
    }
}

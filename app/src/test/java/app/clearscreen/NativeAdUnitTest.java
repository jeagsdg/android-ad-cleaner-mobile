package app.clearscreen;

import android.content.Context;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import java.util.HashSet;
import java.util.Set;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=28)
public class NativeAdUnitTest {
    private static final Rect SCREEN=TimedAdTest.VIEW;
    private static final Rect PANEL=new Rect(40,280,1010,760);
    private static final Rect EXIT=new Rect(905,288,987,362);
    private static AccessibilityNodeInfo button(AccessibilityNodeInfo parent,String name,String text,boolean click,Rect bounds){
        AccessibilityNodeInfo n=TimedAdTest.add(parent,text,click,bounds);
        n.setViewIdResourceName("example.video:id/"+name);
        return n;
    }
    private static AccessibilityNodeInfo find(AccessibilityNodeInfo root){
        return NativeAdUnit.find(root,UiDriver.walkComplete(root),SCREEN);
    }
    @Test public void interstitialClockNeedsItsRealCloseLabelAndOwnCreative(){
        Rect box=new Rect(166,690,894,1418);
        AccessibilityNodeInfo root=button(null,"","",false,SCREEN);
        AccessibilityNodeInfo panel=button(root,"xml_interstitial_fl_show_container","",false,box);
        AccessibilityNodeInfo exit=button(panel,"xml_interstitial_tv_close_cd","关闭",true,new Rect(750,727,861,797));
        exit.setClassName("android.widget.TextView");
        button(panel,"xml_interstitial_video_content","",false,box);
        assertNull(find(root));
        button(panel,"xml_interstitial_iv_logo","",false,new Rect(743,1323,860,1383));
        assertEquals(exit,find(root));
        exit.setText("3s后关闭");assertNull(find(root));
        exit.setText("查看详情");assertNull(find(root));
        exit.setText("");assertNull(find(root));
        exit.setText("关闭");
        button(panel,"prompt","看广告得奖励",false,new Rect(178,844,690,952));
        assertNull(find(root));
    }
    @Test public void posterNeedsOneNamedImageAndADetachedCloseBelowIt(){
        AccessibilityNodeInfo root=button(null,"","",false,SCREEN);
        Rect dialog=new Rect(84,520,997,1880);
        AccessibilityNodeInfo panel=button(root,"dialog","",false,dialog);
        AccessibilityNodeInfo art=button(panel,"iv_adv","",true,new Rect(84,520,997,1720));
        art.setClassName("android.widget.ImageView");
        AccessibilityNodeInfo exit=button(panel,"iv_close","",true,new Rect(493,1770,587,1864));
        assertEquals(exit,find(root));
        art.setViewIdResourceName("example.video:id/album");
        assertNull(find(root));
        art.setViewIdResourceName("example.video:id/iv_adv");
        exit.setBoundsInScreen(new Rect(493,1630,587,1724));assertNull(find(root));
        exit.setBoundsInScreen(new Rect(493,1770,587,1864));assertEquals(exit,find(root));
        button(panel,"terms","同意并继续",true,new Rect(120,1530,670,1588));assertNull(find(root));
    }
    @Test public void imageAndSplitTimerBelongToOneLaunchPanel(){
        AccessibilityNodeInfo root=button(null,"","",false,SCREEN);
        AccessibilityNodeInfo art=button(root,"iv_splash_ad","",true,SCREEN);
        art.setClassName("android.widget.ImageView");
        AccessibilityNodeInfo exit=button(root,"ll_down_time_layout","",true,TimedAdTest.EXIT);
        button(exit,"","跳过",false,new Rect(826,100,956,160));
        AccessibilityNodeInfo count=button(exit,"tv_time_count","3",false,new Rect(960,100,998,160));
        assertEquals(exit,SplashSkipper.match(root));
        art.setViewIdResourceName("example.video:id/photo");assertNull(SplashSkipper.match(root));
        art.setViewIdResourceName("example.video:id/iv_splash_ad");
        count.setText("领取");assertNull(SplashSkipper.match(root));
        count.setText("3");art.setVisibleToUser(false);assertNull(SplashSkipper.match(root));
    }
    @Test public void sdkProofIsLocalToTheCreativeAndRequiresOneAvailableExit(){
        AccessibilityNodeInfo root=button(null,"main","",false,SCREEN);
        AccessibilityNodeInfo host=button(root,"anythink_myoffer_banner_root","",false,PANEL);
        AccessibilityNodeInfo exit=button(host,"anythink_myoffer_banner_close","",true,EXIT);
        button(host,"anythink_myoffer_mediaview_container","",false,new Rect(45,280,540,750));
        button(root,"anythink_myoffer_banner_ad_from","广告",false,new Rect(48,320,132,390));
        assertNull(find(root));
        button(host,"anythink_myoffer_banner_ad_from","广告",false,new Rect(48,320,132,390));
        assertEquals(exit,find(root));
        exit.setEnabled(false);assertNull(find(root));exit.setEnabled(true);
        exit.setText("10秒后可跳过");assertNull(find(root));exit.setText("");
        AccessibilityNodeInfo link=button(host,"anythink_myoffer_privacy_agreement","隐私",true,new Rect(48,640,140,700));
        assertEquals(exit,find(root));
        link.setText("隐私授权");assertNull(find(root));
        link.setText("付款");assertNull(find(root));
        link.setText("隐私");link.setPassword(true);assertNull(find(root));link.setPassword(false);
        button(host,"anythink_myoffer_banner_close","",true,new Rect(720,290,795,365));
        assertNull(find(root));
    }
    @Test public void unlabelledImageNeedsAnActualCountdownAndFullCover(){
        AccessibilityNodeInfo root=button(null,"main","",false,SCREEN);
        AccessibilityNodeInfo frame=button(root,"content","",false,SCREEN);
        AccessibilityNodeInfo exit=button(frame,"","Skip 3s",true,TimedAdTest.EXIT);
        assertNull(SplashSkipper.match(root));
        AccessibilityNodeInfo creative=button(frame,"","",false,PANEL);
        creative.setClassName("android.widget.ImageView");
        assertNull(SplashSkipper.match(root));
        creative.setBoundsInScreen(SCREEN);assertEquals(exit,SplashSkipper.match(root));
        exit.setText("Skip");assertNull(SplashSkipper.match(root));
        exit.setText("Skip in 3s");assertNull(SplashSkipper.match(root));
        exit.setText("跳过 3");frame.setScrollable(true);assertNull(SplashSkipper.match(root));
        frame.setScrollable(false);
        button(frame,"learn_more","立即查看",true,PANEL);
        assertNull(SplashSkipper.match(root));
    }
    @Test public void adaptiveProbesRespectUserChoiceAndPrivateHistory(){
        Context context=RuntimeEnvironment.getApplication();
        ScanPacing pacing=new ScanPacing(context);
        String pkg="example.com";
        pacing.configure("",ScanPacing.Speed.SAVER);
        pacing.configure(pkg,ScanPacing.Speed.FAST);
        pacing.begin(pkg,false);assertTrue(pacing.next(200)<100);
        pacing.configure(pkg,null);pacing.begin(pkg,false);assertTrue(pacing.next(200)>100);
        pacing.configure("",null);
        pacing.confirmed(pkg,2000);pacing.begin(pkg,true);assertEquals(64,pacing.next(2000));
        assertTrue(pacing.next(2600)>100);
        pacing.begin(pkg,false);assertTrue(pacing.next(2000)>100);
    }
    @Test public void sdkProfilesRequireExactPackagePageAndNativeControl()throws Exception{
        Context context=RuntimeEnvironment.getApplication();
        RulePack pack=RulePack.bundled(new Store(context));
        PopupAdRules engine=new PopupAdRules(context);
        String page="com.google.android.gms.ads.AdActivity";
        Set<String> hosts=new HashSet<>();
        for(RulePack.Entry e:pack.entries){
            if(!"admob".equals(e.rule.optString("sdk")))continue;
            String pkg=e.rule.getString("package");
            assertTrue(hosts.add(pkg));assertTrue(e.rule.getBoolean("exactActivity"));
            assertEquals("https://zenodo.org/records/20315589",e.sourceUrl);
            AccessibilityNodeInfo root=TimedAdTest.add(null,"",false,SCREEN);
            AccessibilityNodeInfo exit=TimedAdTest.add(root,"",true,TimedAdTest.EXIT);
            root.setPackageName(pkg);exit.setPackageName(pkg);
            exit.setClassName("android.widget.ImageButton");
            exit.setContentDescription("Interstitial close button");
            assertEquals(pkg,exit,engine.find(root,page,SCREEN).target);
            assertNull(engine.find(root,page+"Dialog",SCREEN));
            exit.setContentDescription("关闭广告");assertNull(engine.find(root,page,SCREEN));
            exit.setContentDescription("Interstitial close button");exit.setEnabled(false);
            assertNull(engine.find(root,page,SCREEN));
        }
        assertTrue(hosts.size()>=160);
    }
}

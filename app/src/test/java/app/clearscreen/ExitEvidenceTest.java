package app.clearscreen;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=28)
public class ExitEvidenceTest {
    private static final Rect SCREEN=TimedAdTest.VIEW;

    @Test public void splitSecondsRecheckButNeverUnlockTheCaptionButton(){
        for(int seconds:new int[]{5,10,15,30}){
            AccessibilityNodeInfo root=TimedAdTest.add(null,"",false,SCREEN);
            AccessibilityNodeInfo row=TimedAdTest.add(root,"",true,new Rect(680,100,1040,200));
            TimedAdTest.add(root,"广告",false,new Rect(12,12,80,95));
            TimedAdTest.add(row,String.valueOf(seconds),false,new Rect(690,120,765,180));
            TimedAdTest.add(row,"秒后可",false,new Rect(766,120,899,180));
            TimedAdTest.add(row,"跳过",false,new Rect(900,120,1034,180));
            assertEquals(seconds,TimedAd.inspect(root,UiDriver.walkComplete(root),SCREEN).seconds);
            assertTrue(TimedAd.lockedControl(row));
            assertNull(SplashSkipper.match(root));
            assertNull(PopupMatch.findGenericAd(root,SCREEN));
        }
    }
    @Test public void adPanelAndSeparateBadgeAreRequiredForAWeakClose(){
        AccessibilityNodeInfo root=TimedAdTest.add(null,"",false,SCREEN);
        AccessibilityNodeInfo panel=TimedAdTest.add(root,"",false,SCREEN);
        panel.setViewIdResourceName("example.video:id/splash_ad_container");
        AccessibilityNodeInfo close=TimedAdTest.add(panel,"×",true,TimedAdTest.EXIT);
        close.setViewIdResourceName("example.video:id/splash_ad_close");
        assertNull(SplashSkipper.match(root));
        AccessibilityNodeInfo ad=TimedAdTest.add(panel,"广告",false,new Rect(30,40,110,90));
        assertEquals(close,SplashSkipper.match(root));
        assertEquals(close,PopupMatch.findGenericAd(root,SCREEN).target);
        ad.setVisibleToUser(false);assertNull(SplashSkipper.match(root));ad.setVisibleToUser(true);
        close.setText("确认支付");assertNull(SplashSkipper.match(root));close.setText("×");
        close.setViewIdResourceName("example.video:id/delete_file");assertNull(SplashSkipper.match(root));
        close.setViewIdResourceName("example.video:id/splash_ad_close");
        TimedAdTest.add(panel,"开通会员并支付",true,new Rect(20,900,800,1000));
        assertNull(SplashSkipper.match(root));assertNull(PopupMatch.findGenericAd(root,SCREEN));
    }
    @Test public void lockedCaptionsCoverDelayedAndLocalizedForms(){
        for(String s:List.of("15秒后即可跳过广告","10 秒后才可以关闭","Skip ad after 30s","剩余５秒后可继续上滑观看短剧")){
            assertTrue(s,TimedAd.locked(s));assertTrue(TimedAd.seconds(s)>0);
        }
        assertFalse(TimedAd.locked("看完15秒领取奖励"));
        assertEquals(-1,TimedAd.seconds("00:15"));
    }
}

package app.clearscreen;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class) @Config(sdk={24,34})
public class SwipeAdTest {
    private static final Rect WIDE=new Rect(0,0,2400,1080);
    private static final Rect CAPTION=new Rect(1595,64,2021,161);
    private final AccessibilityWindowInfo window=AccessibilityWindowInfo.obtain();
    private AccessibilityNodeInfo root,hint,badge,cta;
    private AccessibilityNodeInfo add(AccessibilityNodeInfo p,String s,boolean click,Rect b){
        AccessibilityNodeInfo n=TimedAdTest.add(p,s,click,b);
        shadowOf(n).setAccessibilityWindowInfo(window);
        return n;
    }
    private void build(){
        shadowOf(window).setId(17);
        root=add(null,null,false,WIDE);
        hint=add(root,"1s 后可继续上滑观看",false,CAPTION);
        badge=add(root,null,false,new Rect(2057,69,2254,155));
        badge.setContentDescription("广告");
        add(root,"观看40s后可多领300金币",true,new Rect(1792,394,2232,484));
        cta=add(root,"进入小游戏",true,new Rect(277,911,2124,1013));
    }
    private SwipeAd.Frame read(){return SwipeAd.inspect(root,UiDriver.walkComplete(root),WIDE);}
    private SwipeAd.Frame tracked(){return SwipeAd.inspect(root,UiDriver.walkComplete(root),WIDE,true);}

    @Test @Config(sdk=34) public void afterRotationUseOnlyAnExactFullscreenMatchToCorrectStaleMetrics(){
        build();
        shadowOf(window).setType(AccessibilityWindowInfo.TYPE_APPLICATION);
        shadowOf(window).setActive(true);shadowOf(window).setFocused(true);
        shadowOf(window).setBoundsInScreen(WIDE);
        Rect portrait=new Rect(0,0,1080,2400);
        Rect current=new Rect(portrait);
        List<AccessibilityNodeInfo> nodes=UiDriver.walkComplete(root);
        assertNull(SwipeAd.inspect(root,nodes,current));
        SplashSkipper.alignRotation(current,root,window);
        assertEquals(WIDE,current);
        assertNotNull(SwipeAd.inspect(root,nodes,current));
        current.set(portrait);
        shadowOf(window).setFocused(false);
        SplashSkipper.alignRotation(current,root,window);assertEquals(portrait,current);
        shadowOf(window).setFocused(true);
        shadowOf(window).setBoundsInScreen(new Rect(0,0,1200,1080));
        SplashSkipper.alignRotation(current,root,window);assertEquals(portrait,current);
        shadowOf(window).setBoundsInScreen(WIDE);
        root.setBoundsInScreen(new Rect(0,0,2350,1080));
        SplashSkipper.alignRotation(current,root,window);assertEquals(portrait,current);
    }

    @Test public void acceptsExplicitEpisodeInstructionsButNeverFollowsAnOffer(){
        build();
        for(String s:List.of("上滑继续观看下一集","上滑即可继续观看","上滑继续观看正片","上滑播放下一集",
                "上滑看下一条","现已可上滑跳过广告","向上滑动屏幕以继续观看","Swipe up to watch the next video")){
            hint.setText(s);assertNotNull(s,read());assertEquals(s,SwipeAd.OPEN,read().seconds);
        }
        for(String s:List.of("再等15秒即可上滑继续观看","广告15秒后方可上滑继续观看","还需15s后可继续上滑观看")){
            hint.setText(s);assertNotNull(s,read());assertEquals(s,15,read().seconds);
        }
        for(String s:List.of("上滑继续观看广告","上滑继续观看并领取","上滑即可进入小游戏","上滑抢购","上滑继续购买","上滑打开广告")){
            hint.setText(s);assertNull(s,read());
        }
    }

    @Test public void distinguishesUnlockFromRewardsNavigationAndUnknownDescriptions(){
        build();
        assertEquals(1,read().seconds);
        for(String s:List.of("上滑继续观看","上滑继续觀看短劇","可继续上滑观看","上划继续看视频",
                "向上滑动跳过广告","Swipe up to skip ad","上滑跳过")){
            hint.setText(s);
            assertEquals(s,SwipeAd.OPEN,read().seconds);
        }
        for(String s:List.of("1s后可继续上滑观看","２ 秒后才可上滑继续观看","0s后可继续上滑观看")){
            hint.setText(s);assertTrue(s,read().seconds>=0);
        }
        for(String s:List.of("观看40s后可多领300金币","点击或上滑卡片查看详情","上滑下载游戏","上滑或点击广告",
                "上滑继续领取","暂不可上滑继续观看","Swipe up to open the shop","上一个视频","禁止上滑跳过广告")){
            hint.setText(null);hint.setContentDescription(s);assertNull(s,read());
            hint.setText(s);hint.setContentDescription(null);assertNull(s,read());
        }
    }
    @Test public void disappearingTimerNeedsTheSameAdAndProgressDownToOne(){
        build();
        SwipeAd.Watch watch=new SwipeAd.Watch();
        assertFalse(watch.update(read(),0));
        assertFalse(watch.update(read(),3900));
        hint.setVisibleToUser(false);assertFalse(watch.update(tracked(),3980));
        watch.clear();hint.setVisibleToUser(true);
        for(int i=3;i>0;i--){
            hint.setText(i+"s 后可继续上滑观看");
            assertFalse(watch.update(read(),(3-i)*1000L));
        }
        hint.setVisibleToUser(false);
        assertFalse(watch.update(tracked(),2150));
        assertTrue(watch.update(tracked(),3100));
        cta.setText("打开应用");
        assertFalse(watch.update(tracked(),3150));
        assertFalse(watch.active());
    }
    @Test public void splitCountdownInANestedViewCannotBecomeAReadySuffix(){
        build();hint.setVisibleToUser(false);
        AccessibilityNodeInfo row=add(root,null,false,CAPTION);
        Rect left=new Rect(1597,74,1705,143);
        AccessibilityNodeInfo wrapper=add(row,null,false,left);
        AccessibilityNodeInfo number=add(wrapper,"3s 后",false,left);
        add(row,"可继续上滑观看",false,new Rect(1710,74,2019,143));
        assertEquals(3,read().seconds);
        number.setText("禁止");
        assertNull(read());
    }
    @Test public void activationRequiresIndependentAdEvidenceAndARealExit(){
        build();hint.setText("上滑继续观看");
        badge.setVisibleToUser(false);assertNull(read());
        badge.setVisibleToUser(true);cta.setVisibleToUser(false);assertNull(read());
        root.setScrollable(true);root.addAction(new AccessibilityNodeInfo.AccessibilityAction(ShortDramaAd.PAGE_DOWN,null));
        assertEquals(ShortDramaAd.PAGE_DOWN,read().action);
        add(root,"上滑转到下载详情",false,new Rect(200,950,800,1010));assertNull(read());
    }
    @Test public void gestureUsesAnUncoveredLaneAndNeverTheRewardOrBuyControl(){
        build();hint.setText("上滑跳过");
        AccessibilityNodeInfo obstacle=add(root,"300金币",true,new Rect(1040,350,2050,598));
        List<AccessibilityNodeInfo> nodes=UiDriver.walkComplete(root);
        SwipeAd.Frame frame=read();
        Rect path=SwipeAd.lane(frame,nodes,Collections.emptyList());
        assertNotNull(path);assertFalse(Rect.intersects(path,PlayerAd.bounds(obstacle)));
        assertFalse(Rect.intersects(path,frame.button));assertFalse(Rect.intersects(path,frame.marker));
        assertTrue(path.height()>WIDE.height()*.2);
        assertNull(SwipeAd.lane(frame,nodes,List.of(new Rect(0,335,2400,449))));
    }
    @Test public void isolatedVisualRegionDoesNotIncludeAdDropdownOrCoinClaim(){
        build();hint.setText(null);assertNull(read());
        assertEquals(CAPTION,SwipeAd.captionBox(tracked(),UiDriver.walkComplete(root)));
        hint.setClickable(true);assertNull(SwipeAd.captionBox(tracked(),UiDriver.walkComplete(root)));
        hint.setClickable(false);hint.setBoundsInScreen(new Rect(1550,250,1950,347));
        assertNull(SwipeAd.captionBox(tracked(),UiDriver.walkComplete(root)));
    }
    @Test public void confirmationMustBeARealReturnToPlayback(){
        build();badge.setVisibleToUser(false);
        add(root,"选集",true,new Rect(150,940,280,1005));
        AccessibilityNodeInfo play=add(root,"全屏观看",true,new Rect(700,940,910,1005));
        assertFalse(SwipeAd.playback(root,UiDriver.walkComplete(root)));
        cta.setVisibleToUser(false);hint.setVisibleToUser(false);
        assertTrue(SwipeAd.playback(root,UiDriver.walkComplete(root)));
        play.setPackageName("org.other");assertFalse(SwipeAd.playback(root,UiDriver.walkComplete(root)));
        play.setPackageName("example.video");add(root,"同意并授权",true,new Rect(123,200,700,300));
        assertFalse(SwipeAd.playback(root,UiDriver.walkComplete(root)));
    }
}

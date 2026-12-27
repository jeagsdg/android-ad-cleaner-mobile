package app.clearscreen;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Looper;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static app.clearscreen.TimedAdTest.*;
import static app.clearscreen.AdaptiveExitTest.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=34)
public class EverydayUseTest {
    private final Context context=RuntimeEnvironment.getApplication();
    private static final String APP="example.video",HOST=APP+".Home";
    private void install(long version){
        PackageInfo pkg=new PackageInfo();
        pkg.packageName=APP;pkg.firstInstallTime=9000;pkg.lastUpdateTime=version;
        shadowOf(context.getPackageManager()).installPackage(pkg);
    }
    private static AccessibilityNodeInfo makeAd(String id,Rect bounds){
        AccessibilityNodeInfo root=add(null,"",false,VIEW);
        AccessibilityNodeInfo panel=layer(root,"fl_third_splash_container");
        add(panel,"查看详情",true,CTA);
        AccessibilityNodeInfo button=add(panel,"",true,bounds);
        button.setViewIdResourceName(APP+":id/"+id);
        return root;
    }
    @Test public void batchRecognitionUsesTheInstallShownToTheUserAndDoesNotBroadenOldGrants(){
        install(10000);
        RecognitionSettings settings=new RecognitionSettings(context);
        java.util.Map<String,Long> choices=new java.util.HashMap<>();
        choices.put(APP,8800L);
        choices.put("missing.example",12000L);
        choices.put("com.android.settings",settings.installation("com.android.settings"));
        choices.put(context.getPackageName(),settings.installation(context.getPackageName()));
        assertEquals(0,settings.grant(choices,true,true));
        assertEquals(RecognitionSettings.Mode.BALANCED,settings.mode());
        assertTrue(settings.approved().isEmpty());
        choices.put(APP,9000L);
        assertEquals(1,settings.grant(choices,false,false));
        assertTrue(settings.allowed(APP));assertFalse(settings.drawnAllowed(APP));assertFalse(settings.swipeAllowed(APP));
        assertEquals(1,settings.grant(choices,false,true));
        assertFalse(settings.drawnAllowed(APP));assertTrue(settings.swipeAllowed(APP));
        assertEquals(1,settings.grant(choices,false,false));
        assertTrue(settings.swipeAllowed(APP));
        settings.approve(APP,false);
        assertEquals(1,settings.grant(choices,false,false));assertFalse(settings.swipeAllowed(APP));
        settings.uninstall();
        assertTrue(settings.approved().isEmpty());assertFalse(settings.allowed(APP));
    }
    private static LearnedExit.Candidate identify(AccessibilityNodeInfo root){
        return LearnedExit.identify(root,UiDriver.walkComplete(root),VIEW,HOST);
    }
    @Test public void replacingAnAppDuringALessonCannotTeachTheNewVersion(){
        install(10000);
        LearnedExit learning=new LearnedExit(context);
        LearnedExit.Candidate target=identify(makeAd("unknown_control",EXIT));
        assertNotNull(target);
        learning.start(APP);
        learning.watch(APP,target);
        install(20000);
        assertEquals("",learning.manualClick(APP,target.target));
        assertEquals("",learning.armed());
        assertFalse(learning.has(APP));
    }
    @Test public void manualLessonNeedsTheActualSourceVerifiedContentAndExplicitApproval(){
        install(10000);
        LearnedExit learning=new LearnedExit(context);
        AccessibilityNodeInfo ad=makeAd("unknown_control",EXIT);
        LearnedExit.Candidate candidate=identify(ad);
        assertNotNull(candidate);assertFalse(learning.has(APP));
        learning.watch(APP,candidate);
        assertEquals("",learning.manualClick(APP,candidate.target));
        learning.start(APP);learning.watch(APP,candidate);
        assertEquals("",learning.manualClick(APP,null));
        learning.watch(APP,candidate);
        assertEquals("",learning.manualClick(APP,ad.getChild(0).getChild(1)));
        learning.watch(APP,candidate);
        String key=learning.manualClick(APP,candidate.target);
        assertFalse(key.isEmpty());
        assertFalse(learning.review(APP,key,ad,UiDriver.walkComplete(ad)));
        AccessibilityNodeInfo content=add(null,"",false,VIEW);
        add(content,"已进入正文",false,CTA);
        assertTrue(learning.review(APP,key,content,UiDriver.walkComplete(content)));
        assertEquals(APP,learning.suggestion());
        assertFalse(learning.matches(APP,candidate));
        assertFalse(learning.approve("other"));
        assertTrue(learning.approve(APP));
        LearnedExit next=new LearnedExit(context);
        assertTrue(next.hasCurrent(APP));
        assertTrue(next.matches(APP,identify(makeAd("unknown_control",new Rect(845,100,1030,205)))));
        assertFalse(next.matches(APP,identify(makeAd("unknown_control",new Rect(60,100,245,205)))));
        assertFalse(next.matches(APP,identify(makeAd("new_control",EXIT))));
        install(12000);
        assertFalse(next.hasCurrent(APP));
        assertFalse(next.matches(APP,candidate));
        assertFalse(next.has(APP));
    }
    @Test public void teachingNeverTurnsCallsToActionOrAmbiguousPagesIntoRules(){
        for(String id:new String[]{"btn_download","delete_file","btn_pay","detail","agree_box","launch_game_cta","follow","play_again"})
            assertNull(id,identify(makeAd(id,EXIT)));
        for(String signal:new String[]{"还需3秒后可关闭","同意并支付","观看广告领取","隐私政策"}){
            AccessibilityNodeInfo ad=makeAd("unknown_control",EXIT);
            add(ad,signal,false,new Rect(30,1300,1030,1400));
            assertNull(signal,identify(ad));
        }
        AccessibilityNodeInfo ad=add(null,"",false,VIEW);
        AccessibilityNodeInfo panel=layer(ad,"fl_third_splash_container");
        add(panel,"",true,EXIT).setViewIdResourceName(APP+":id/unknown_control");
        add(panel,"×",true,new Rect(30,260,155,375));
        assertEquals(5,UiDriver.walkComplete(ad).size());
        assertNull(identify(ad));
        assertNull(identify(makeAd("unknown_control",CTA)));
    }
    @Test public void recentAppsExpireAndNoRawContentOrOtherAppVerdictIsReturned(){
        RecentOutcome info=new RecentOutcome();
        long now=SystemClock.elapsedRealtime();
        for(int i=1;i<6;i++)info.visit("example.app"+i,i,now);
        info.observe("example.app3",3,true,"尚未确认");
        assertEquals(List.of("example.app5","example.app4","example.app3","example.app2"),info.recent());
        assertEquals("",info.read("example.app5",true));assertEquals("尚未确认",info.read("example.app3",true));
        info.visit("example.app3",6,now);assertEquals("example.app3",info.recent().get(0));
        SystemClock.sleep(301000);
        assertTrue(info.recent().isEmpty());
    }
    @Test public void recentActionsStayWithinOneForegroundVisit(){
        RecentOutcome info=new RecentOutcome();
        long now=SystemClock.elapsedRealtime();
        info.visit(APP,41,now);
        info.observe(APP,41,false,"弹窗已关闭");
        info.observe(APP,41,true,"正在等开屏结束");
        // Two events can share a clock tick. The last one delivered is the summary.
        assertEquals("正在等开屏结束",info.latest(APP));
        assertEquals("弹窗已关闭",info.read(APP,false));
        info.visit(APP,41,now);
        assertEquals("正在等开屏结束",info.latest(APP));
        info.visit(APP,42,now);
        assertEquals("",info.latest(APP));
        assertEquals("",info.read(APP,false));
        info.observe(APP,42,true,"没有确认广告消失");
        info.observe(APP,41,false,"旧广告迟到的反馈");
        assertEquals("没有确认广告消失",info.latest(APP));
        assertEquals("",info.read(APP,false));
        info.observe(APP,42,false,"新弹窗");
        assertEquals("新弹窗",info.latest(APP));
        SystemClock.sleep(RecentOutcome.LIFETIME+1);
        assertEquals("",info.latest(APP));
    }
    @Test public void swipeIsAPopupSubsetAndUnconfirmedExitsNeverCount(){
        Store store=new Store(context);
        store.recordPopup(APP,true);store.recordSplash(APP,true);
        store.recordPopup(APP,true,true);store.recordPopup(APP,false,true);
        LocalTrends.Span today=new LocalTrends(context).readSpan(System.currentTimeMillis(),1);
        assertEquals(3,today.count());assertEquals(2,today.popup);
        assertEquals(1,today.swipe);assertEquals(1,today.panels());assertTrue(today.apps.isEmpty());
        store.setSplashExcluded(Set.of(APP));
        store.setSkipExcluded("popup",Set.of(APP));
        assertTrue(store.isSplashExcluded(APP));assertTrue(store.isSkipExcluded("popup",APP));
        assertFalse(store.isSkipExcluded("splash",APP));
    }
    @Test public void ordinaryPagesBackOffButEventsAndAdvertisingKeepNormalFrequency(){
        ScanPacing pacing=new ScanPacing(context);pacing.begin(APP,false);
        assertEquals(0,pacing.quietGap(100));
        for(int i=0;i<6;i++)pacing.next(i*200);
        assertTrue(pacing.quietGap(5300)>1000);
        assertTrue(pacing.hasAdHints(UiDriver.walkComplete(makeAd("unknown_control",EXIT))));
        pacing.changed();assertEquals(0,pacing.quietGap(5300));assertTrue(pacing.eventGap(5300)<130);
        pacing.configure(APP,ScanPacing.Speed.FAST);pacing.begin(APP,false);
        for(int i=0;i<6;i++)pacing.next(i*200);
        assertEquals(0,pacing.quietGap(5300));
    }
    static final class Sink extends ByteArrayOutputStream {
        final CountDownLatch done=new CountDownLatch(1);
        boolean onUi;
        @Override public void close(){
            onUi=Looper.myLooper()==Looper.getMainLooper();
            done.countDown();
        }
    }
    @Test public void differentWindowsCannotSwapDocumentsEvenWhenSubmittedOutOfOrder()throws Exception{
        MainActivity a=Robolectric.buildActivity(MainActivity.class).create().get();
        MainActivity b=Robolectric.buildActivity(MainActivity.class).create().get();
        Uri uriA=Uri.parse("content://example.documents/a"),uriB=Uri.parse("content://example.documents/b");
        Sink first=new Sink(),second=new Sink();
        shadowOf(context.getContentResolver()).registerOutputStream(uriA,first);
        shadowOf(context.getContentResolver()).registerOutputStream(uriB,second);
        a.saveDiagnosticFile("public-A");b.saveSample("private-B");
        a.onActivityResult(20,Activity.RESULT_OK,new Intent().setData(uriA));
        b.onActivityResult(20,Activity.RESULT_OK,new Intent().setData(uriB));
        assertTrue(first.done.await(5,TimeUnit.SECONDS));assertTrue(second.done.await(5,TimeUnit.SECONDS));
        assertEquals("public-A",first.toString("UTF-8"));assertEquals("private-B",second.toString("UTF-8"));
        assertFalse(first.onUi);assertFalse(second.onUi);
    }
    @Test public void failingCloseNeverReportsSuccess(){
        Uri dst=Uri.parse("content://example.documents/failing");
        shadowOf(context.getContentResolver()).registerOutputStream(dst,new ByteArrayOutputStream(){
            @Override public void close() throws IOException{throw new IOException("insufficient space");}
        });
        assertEquals("导出未完成，请重试",DocumentExports.save(context,dst,20,"example"));
    }
}

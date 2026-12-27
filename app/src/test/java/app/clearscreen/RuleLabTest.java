package app.clearscreen;

import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityEvent;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=28)
public class RuleLabTest {
    private static AccessibilityEvent windowEvent(String pkg,int type,int id,long time) {
        AccessibilityEvent event=AccessibilityEvent.obtain(type);
        event.setPackageName(pkg);
        org.robolectric.Shadows.shadowOf(event).setWindowId(id);
        event.setEventTime(time);
        return event;
    }
    @Test public void coldStartKeepsManualSelectionWhenLauncherEventArrivesOutOfOrder(){
        CleanerService service=org.robolectric.Robolectric.buildService(CleanerService.class).create().get();
        RulePicker picker=new RulePicker(service);
        try {
            android.content.pm.PackageInfo installed=new android.content.pm.PackageInfo();
            installed.packageName="example.video";
            installed.firstInstallTime=installed.lastUpdateTime=100;
            org.robolectric.Shadows.shadowOf(service.getPackageManager()).installPackage(installed);
            picker.arm(new LaunchTarget(service,"example.video"),CustomSkipRule.SPLASH);
            long t=android.os.SystemClock.uptimeMillis();
            picker.event(windowEvent("example.video",AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,2269,t+469));
            picker.event(windowEvent("example.home",AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,2261,t+94));
            assertTrue(picker.observes("example.video"));
            picker.event(windowEvent("example.keyboard",AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,2270,t+512));
            // A keyboard or a transient dialog may report a state change after
            // target content. The window has not been confirmed as switched.
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            assertTrue(picker.observes("example.video"));
            AccessibilityEvent login=windowEvent("example.video",AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,2271,t+980);
            login.setClassName("example.video.LoginActivity");
            picker.event(login);
            assertFalse(picker.active());
        } finally {picker.close();service.onDestroy();}
    }
    private static RuleSample sample(String id,String label){
        AccessibilityNodeInfo view=TimedAdTest.add(null,"",false,TimedAdTest.VIEW);
        AccessibilityNodeInfo exit=TimedAdTest.add(view,label,true,TimedAdTest.EXIT);
        exit.setViewIdResourceName("example.video:id/"+id);
        return RuleSample.capture("example.video","example.video.Splash",view.getWindowId(),UiDriver.walkComplete(view));
    }
    @Test public void updatedButtonCanBeLocatedButAnUnrelatedTapCannotSelectIt(){
        RuleSample latest=sample("splash_skip","跳过广告");
        CustomSkipRule old=new CustomSkipRule(latest.pkg,latest.page,"splash",latest.pkg+":id/old","跳过广告","");
        assertTrue(RuleLab.explain(old,latest).contains("ID 已改变"));
        RuleSample.Item found=RuleLab.suggest(old,latest);
        assertNotNull(found);
        List<RuleSample.Item> choices=RuleCanvas.exits(latest);
        assertSame(found,RulePicker.hit(choices,found.bounds.centerX(),found.bounds.centerY(),5));
        assertNull(RulePicker.hit(choices,70,880,5));
        assertNull(RuleLab.suggest(old,sample("file","我的文件")));
        latest.complete=false;assertNull(RuleLab.suggest(old,latest));
    }
    @Test public void familyUsesStableControlAndAppNotTheTimer(){
        RuleSample a=sample("skip","跳过 4"),b=sample("skip","跳过 3"),c=sample("other_skip","跳过");
        assertEquals(2,RuleLab.group(Arrays.asList(a,b,c)).size());
        assertEquals(2,RuleLab.group(Arrays.asList(a,b)).values().iterator().next().examples);
        assertTrue(RuleLab.group(Collections.singletonList(sample("foo","我的资料"))).isEmpty());
    }
    @Test public void officialCatalogStartsUninstalledAndCanBePreviewedWithoutNetwork(){
        android.content.Context app=RuntimeEnvironment.getApplication();
        CommunityCatalog catalog=CommunityCatalog.current(app);
        assertTrue(catalog.entries.size()>=18);
        for(CommunityCatalog.Preview p:catalog.previews(app)){
            assertFalse(p.installed);
            assertFalse(p.subscribed);
            assertTrue(p.canApply);
            CustomSkipRule r=CustomSkipRule.parse(p.json).get(0);
            assertFalse(r.activity.isEmpty());assertFalse(r.gesture||r.backsOut());
            assertTrue(r.viewId.startsWith(r.pkg+":id/")||!r.label.isEmpty());
        }
    }
}

package app.clearscreen;

import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.view.View;
import android.os.Build;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import static org.robolectric.Shadows.shadowOf;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={28,34},qualifiers="zh-rCN-w360dp-h800dp-xxhdpi")
public class QuickStartGuideTest {
    private Store install(boolean upgrade)throws Exception{
        Context app=RuntimeEnvironment.getApplication();
        PackageInfo info=app.getPackageManager().getPackageInfo(app.getPackageName(),0);
        info.versionName="4.0.1";info.firstInstallTime=12_000;info.lastUpdateTime=upgrade?32_000:12_000;
        shadowOf(app.getPackageManager()).installPackage(info);
        Store s=new Store(app);s.noteUpdateCheck(System.currentTimeMillis());return s;
    }
    private static View button(AlertDialog dialog,String text){
        View b=ScreenTest.find(dialog.getWindow().getDecorView(),text);
        assertNotNull(text,b);return b;
    }
    @Test public void newInstallUsesHomeButtonWithoutUpgradeDialog()throws Exception{
        Store s=install(false);
        try(ActivityController<MainActivity> ctrl=Robolectric.buildActivity(MainActivity.class).setup()){
            assertNull(ShadowAlertDialog.getLatestAlertDialog());
            assertNotNull(ScreenTest.find(ctrl.get().body,"一键开启"));
            assertFalse(s.popupEnabled());assertFalse(s.splashEnabled());
        }
    }
    @Test public void existingChoiceAndExclusionsDoNotChangeWhenDismissingOrReopening()throws Exception{
        Store s=install(true);s.setSplashEnabled(true);s.setSwipeAdsEnabled(false);
        s.setSplashExcluded(java.util.Collections.singleton("example.player"));
        try(ActivityController<MainActivity> ctrl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctrl.get();
            AlertDialog d=ShadowAlertDialog.getLatestAlertDialog();
            assertNotNull(d);assertTrue(d.isShowing());button(d,"净屏 4.0.1 已更新");
            button(d,"一键开启");
            assertEquals(Build.VERSION.SDK_INT>=30,ScreenTest.find(d.getWindow().getDecorView(),"设置增强识别")!=null);
            button(d,"暂不更改").performClick();assertFalse(d.isShowing());
            a.onPostResume();assertFalse(ShadowAlertDialog.getLatestAlertDialog().isShowing());
            assertTrue(s.splashEnabled());assertFalse(s.popupEnabled());assertFalse(s.swipeAdsEnabled());
            assertTrue(s.splashExcluded().contains("example.player"));
            QuickStartGuide.show(a,false);
            AlertDialog reopened=ShadowAlertDialog.getLatestAlertDialog();
            button(reopened,"净屏 · 开启指南");reopened.dismiss();
        }
    }
    @Test public void upgradeCanEnableBothWithoutAnExtraModeDialog()throws Exception{
        Store s=install(true);
        CleanerService service=Robolectric.buildService(CleanerService.class).create().get();
        service.onServiceConnected();
        try(ActivityController<MainActivity> ctrl=Robolectric.buildActivity(MainActivity.class).setup()){
            AlertDialog d=ShadowAlertDialog.getLatestAlertDialog();
            button(d,"一键开启").performClick();
            assertTrue(s.splashEnabled());assertTrue(s.popupEnabled());assertTrue(s.swipeAdsEnabled());
            assertNotNull(ScreenTest.find(ctrl.get().body,"一键暂停"));
            assertFalse(d.isShowing());assertFalse(s.allowBiliFeedback());assertFalse(s.allowAdDislike());
            assertEquals(RecognitionSettings.Mode.BALANCED,new RecognitionSettings(ctrl.get()).mode());
            ctrl.recreate();assertFalse(ShadowAlertDialog.getLatestAlertDialog().isShowing());
        } finally {service.onDestroy();}
    }
    @Test public void missingPermissionLeadsStraightToSystemAndPreservesExplicitSwipeOptOut()throws Exception{
        Store s=install(true);s.setSwipeAdsEnabled(false);
        try(ActivityController<MainActivity> ctrl=Robolectric.buildActivity(MainActivity.class).setup()){
            AlertDialog d=ShadowAlertDialog.getLatestAlertDialog();assertNotNull(d);
            button(d,"一键开启").performClick();
            assertFalse(d.isShowing());assertNotNull(shadowOf(ctrl.get()).getNextStartedActivity());
            assertTrue(s.splashEnabled());assertTrue(s.popupEnabled());assertFalse(s.swipeAdsEnabled());
        }
    }
}

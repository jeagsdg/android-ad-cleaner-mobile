package app.clearscreen;

import android.graphics.Bitmap;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import java.io.FileNotFoundException;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=34)
public class VersionFourTest {
    @Test public void widgetRestoresOnlyTheSelectedModesAndManualChoicesTakePrecedence(){
        Store store=new Store(RuntimeEnvironment.getApplication());
        assertFalse(store.toggleFromWidget());
        store.setPopupEnabled(true);assertTrue(store.toggleFromWidget());
        assertFalse(store.popupEnabled());assertFalse(store.splashEnabled());assertTrue(store.pausedFromWidget());
        assertTrue(store.toggleFromWidget());assertTrue(store.popupEnabled());assertFalse(store.splashEnabled());
        store.enableAdFeatures(true,true);assertTrue(store.toggleFromWidget());
        store.setSplashEnabled(true);assertFalse(store.pausedFromWidget());assertFalse(store.popupEnabled());
        store.toggleFromWidget();store.toggleFromWidget();
        assertTrue(store.splashEnabled());assertFalse(store.popupEnabled());
    }
    @Test public void shareProviderCannotExposeAnArbitraryFileOrAcceptWrites(){
        ReportShare provider=Robolectric.setupContentProvider(ReportShare.class);
        Uri file=Uri.parse("content://app.clearscreen.reports/%2e%2e%2Ffiles%2Fsecret");
        assertThrows(FileNotFoundException.class,()->provider.openFile(file,"r"));
        assertThrows(FileNotFoundException.class,()->provider.openFile(file,"w"));
        assertNull(provider.query(file,null,null,null,null));
        assertThrows(UnsupportedOperationException.class,()->provider.delete(file,null,null));
        LocalTrends.Span span=new LocalTrends.Span(7);
        span.splash=3;span.popup=2;span.histogram[6]=5;
        Bitmap png=ReportShare.poster(span);
        assertEquals(1080,png.getWidth());assertEquals(1440,png.getHeight());png.recycle();
    }
    @Test public void milestonesAreDismissibleAndDoNotInventUsage(){
        assertEquals(0,Milestones.milestone(0));assertEquals(0,Milestones.milestone(49));
        assertEquals(50,Milestones.milestone(60));assertEquals(500,Milestones.milestone(999));
    }
    @Test @Config(qualifiers="zh-rCN-w360dp-h770dp-night-xhdpi")
    public void fiveDestinationsAndSceneBackNavigation(){
        try(ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=c.get();
            for(String name:new String[]{"首页","应用","净化","规则","我的"})assertNotNull(find(a.getWindow().getDecorView(),name));
            find(a.getWindow().getDecorView(),"净化").performClick();assertEquals(MainActivity.PURIFY,a.tab);
            ScreenTest.clickFeature(a,"视频与弹窗设置");
            assertEquals(MainActivity.POPUP_MANAGEMENT,a.tab);
            a.backToParentPage();assertEquals(MainActivity.PURIFY,a.tab);
            a.backToParentPage();assertEquals(0,a.tab);
            find(a.getWindow().getDecorView(),"规则").performClick();
            assertNotNull(ScreenTest.find(a.body,"社区规则"));assertNotNull(ScreenTest.find(a.body,"选取按钮"));
        }
    }
    private static View find(View root,String label){
        if(label.contentEquals(String.valueOf(root.getContentDescription())))return root;
        if(root instanceof ViewGroup)for(int i=0;i<((ViewGroup)root).getChildCount();i++){
            View child=find(((ViewGroup)root).getChildAt(i),label);if(child!=null)return child;
        }
        return null;
    }
}

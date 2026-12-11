package app.clearscreen;

import android.content.Context;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34)
public class LocalRecognitionTest {
    private static final String APP="example.video";
    private static byte[] source()throws Exception{
        File root=new File(System.getProperty("clearscreen.artifacts")).getParentFile();
        return Files.readAllBytes(new File(root,ExitReader.PATH).toPath());
    }
    @Test public void modelRequiresTheReviewedBytesAndExplicitPerAppConsent()throws Exception{
        Context context=RuntimeEnvironment.getApplication();
        android.content.pm.PackageInfo app=new android.content.pm.PackageInfo();
        app.packageName=APP;app.firstInstallTime=10_000;
        shadowOf(context.getPackageManager()).installPackage(app);
        RecognitionSettings config=new RecognitionSettings(context);
        byte[] bytes=source();
        config.install(bytes);
        assertFalse(config.allowed(APP));
        config.mode(RecognitionSettings.Mode.ENHANCED);
        assertFalse(config.allowed(APP));
        config.approve(APP,true);
        assertTrue(config.allowed(APP));
        app.firstInstallTime=60_000;
        shadowOf(context.getPackageManager()).installPackage(app);
        assertFalse(config.allowed(APP));
        config.approve(APP,true);
        assertTrue(config.allowed(APP));
        assertFalse(config.allowed("example.other"));
        config.approve("com.android.settings",true);assertFalse(config.allowed("com.android.settings"));
        bytes[0]=0;
        assertThrows(java.io.IOException.class,()->config.install(bytes));
        assertNotNull(config.reader());
        config.uninstall();assertFalse(config.allowed(APP));assertFalse(config.installed());
    }
    @Test public void localRecognitionCanDistinguishGlyphsFromSolidPanels()throws Exception{
        byte[] data=source();
        ExitReader model=new ExitReader(data);
        String hex=new JSONObject(new String(data,java.nio.charset.StandardCharsets.UTF_8))
                .getJSONArray("templates").getJSONObject(0).getString("gray");
        int[] pixels=new int[200];
        for(int i=0;i<pixels.length;i++)pixels[i]=Integer.parseInt(hex.substring(2*i,2*i+2),16)*0x10101;
        assertTrue(model.read(pixels,20,10,10,10).readable());
        Arrays.fill(pixels,0x999999);
        assertFalse(model.read(pixels,20,10,10,10).readable());
        int[] icon=new int[1600];assertFalse(ExitReader.cross(icon,40,40));
        for(int k=-14;k<=14;k++){icon[(20+k)*40+20+k]=0xffffff;icon[(20+k)*40+20-k]=0xffffff;}
        assertTrue(ExitReader.cross(icon,40,40));
    }
    @Test public void oneBlankAdButtonIsDistinctFromAWebViewOrInput(){
        Rect display=TimedAdTest.VIEW;
        AccessibilityNodeInfo root=TimedAdTest.add(null,"",false,display);
        AccessibilityWindowInfo window=AccessibilityWindowInfo.obtain();
        shadowOf(window).setId(42);shadowOf(root).setAccessibilityWindowInfo(window);
        root.setViewIdResourceName(APP+":id/splash_ad_container");
        assertNull(VisualAssist.candidate(root,UiDriver.walkComplete(root),display).control);
        AccessibilityNodeInfo button=TimedAdTest.add(root,"",true,TimedAdTest.EXIT);
        shadowOf(button).setAccessibilityWindowInfo(window);
        assertEquals(button,VisualAssist.candidate(root,UiDriver.walkComplete(root),display).control);
        button.setText("会员开通");assertNull(VisualAssist.candidate(root,UiDriver.walkComplete(root),display).control);
        button.setEditable(true);assertNull(VisualAssist.candidate(root,UiDriver.walkComplete(root),display));
    }
    @Test public void aPaymentSubstringOrAnEnglishLookalikeIsNotAnIndependentExit(){
        int[] pixels=new int[160*80];
        assertFalse(new ExitReader.Result("关闭",.95f,50,39,30).independent(pixels,160,80));
        assertFalse(new ExitReader.Result("Skip",.78f,80,40,32).independent(pixels,160,80));
        ExitReader.Result word=new ExitReader.Result("跳过",.87f,80,40,34);
        assertTrue(word.independent(pixels,160,80));
        for(int y=24;y<56;y++)for(int i=120;i<129;i+=3)pixels[y*160+i]=0xffffff;
        assertFalse(word.independent(pixels,160,80));
    }
    @Test public void memoryIsOptInVersionScopedAndDropsRepeatedFailures(){
        ExitMemory m=new ExitMemory(RuntimeEnvironment.getApplication());
        String id=APP+":id/skip";
        m.observe(APP,1,id,true);assertEquals("",m.hint(APP,1));
        m.enable(true);m.observe(APP,1,id,true);assertEquals(id,m.hint(APP,1));
        m.observe(APP,1,id,false);assertEquals(id,m.hint(APP,1));
        m.observe(APP,1,id,false);assertEquals("",m.hint(APP,1));
        m.observe(APP,1,id,true);assertEquals("",m.hint(APP,2));
        m.observe(APP,2,id,true);m.enable(false);assertFalse(m.remembers(APP));
    }
    @Test @Config(sdk=24) public void olderSystemsStayOnNodeRecognition(){
        RecognitionSettings settings=new RecognitionSettings(RuntimeEnvironment.getApplication());
        settings.mode(RecognitionSettings.Mode.ENHANCED);settings.approve(APP,true);assertFalse(settings.allowed(APP));
    }
}

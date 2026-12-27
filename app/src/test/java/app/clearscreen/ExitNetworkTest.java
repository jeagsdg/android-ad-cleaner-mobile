package app.clearscreen;

import android.content.Context;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.zip.InflaterInputStream;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class) @Config(sdk=34)
public class ExitNetworkTest {
    private static byte[] model(String path)throws IOException{
        File project=new File(System.getProperty("clearscreen.artifacts")).getParentFile();
        return Files.readAllBytes(new File(project,path).toPath());
    }
    private int[] pixels(String name)throws Exception{
        try(InputStream stream=getClass().getResourceAsStream("/exit-lettering.json")){
            JSONObject source=new JSONObject(new String(stream.readAllBytes(),StandardCharsets.UTF_8));
            byte[] data=java.util.Base64.getDecoder().decode(source.getString(name));
            try(InflaterInputStream in=new InflaterInputStream(new ByteArrayInputStream(data))){
                byte[] samples=in.readAllBytes();
                int[] output=new int[samples.length];
                for(int j=0;j<samples.length;j++)output[j]=(samples[j]&255)*0x10101;
                return output;
            }
        }
    }
    @Test public void realWeightsRecognizeFullCaptionsAndRejectAdjacentText()throws Exception{
        ExitNetwork net=new ExitReader(model(ExitNetwork.PATH)).network;
        assertNotNull(net);
        for(String name:new String[]{"yes","english"}){
            ExitNetwork.Detection d=net.detect(pixels(name),72,32);
            assertEquals(name.equals("yes")?"跳过":"skip",d.text);
            assertTrue(d.agrees);
            assertTrue(d.accepted(false));
        }
        ExitNetwork.Detection negative=net.detect(pixels("negative"),72,32);
        assertFalse(negative.accepted(false));
        assertNull(net.detect(new int[72*32],72,32));
        assertNull(net.detect(new int[5],99,128));
        assertNull(ExitLocator.find(net,pixels("delayed"),150,105,12,30));
        assertNotNull(ExitLocator.find(net,pixels("corner"),150,105,12,30));
    }
    @Test public void drawnButtonsKeepTheWholeCaptionIncludingNarrowCountdownDigits()throws Exception{
        // Grayscale crops from a local Android Canvas fixture, after the launch animation settles.
        ExitNetwork net=new ExitReader(model(ExitNetwork.PATH)).network;
        assertNotNull(net);
        for(String[] entry:new String[][]{{"settledSkip","skip"},{"boldSkip","skip"},{"settledHan","跳过"},{"smallHan","跳过"},
                {"splitSkipAd","跳过广告"},{"splitCloseAd","关闭广告"}}){
            ExitLocator.Read found=ExitLocator.find(net,pixels(entry[0]),274,218,14,37);
            assertNotNull(entry[0],found);
            assertEquals(entry[0],entry[1],found.word);
            assertTrue(entry[0],found.x>=125&&found.x<=194&&found.y>=62&&found.y<=107);
        }
        for(String name:new String[]{"digitSkip","digitCaps","narrowDigit","attachedDigit","wideGap",
                "suffixDigit","suffixAfterGap","attachedOneAd","attachedTwoAd","waitForSkip","openingCredits"}){
            int[] frame=pixels(name);
            assertEquals(name,274*218,frame.length);
            assertNull(name,ExitLocator.find(net,frame,274,218,14,37));
        }
    }
    @Test public void migrationDoesNotOptInToTouchAndDoesNotLoseThePriorReaderOnBadDownload()throws Exception{
        Context c=RuntimeEnvironment.getApplication();
        String pkg="example.video";
        android.content.pm.PackageInfo app=new android.content.pm.PackageInfo();
        app.packageName=pkg;app.firstInstallTime=120;
        shadowOf(c.getPackageManager()).installPackage(app);
        RecognitionSettings s=new RecognitionSettings(c);
        s.mode(RecognitionSettings.Mode.ENHANCED);
        s.install(model(ExitReader.PATH));s.approve(pkg,true);
        s.allowDrawn(pkg,true);assertFalse(s.drawnAllowed(pkg));
        byte[] bytes=model(ExitNetwork.PATH);
        s.install(bytes);assertTrue(s.allowed(pkg));assertFalse(s.drawnAllowed(pkg));
        s.allowDrawn(pkg,true);assertTrue(s.drawnAllowed(pkg));assertFalse(s.swipeAllowed(pkg));
        s.allowSwipe(pkg,true);assertTrue(s.swipeAllowed(pkg));
        s.approve(pkg,false);s.approve(pkg,true);
        assertFalse(s.swipeAllowed(pkg));assertFalse(s.drawnAllowed(pkg));
        s.allowDrawn(pkg,true);
        s.override(pkg,RecognitionSettings.Mode.CAREFUL);assertFalse(s.allowed(pkg));assertFalse(s.drawnAllowed(pkg));
        s.override(pkg,null);assertTrue(s.drawnAllowed(pkg));
        bytes[bytes.length-32]^=42;
        assertThrows(IOException.class,()->s.install(bytes));
        assertNotNull(s.reader().network);
        s.approve(pkg,false);s.approve(pkg,true);assertFalse(s.drawnAllowed(pkg));
        s.allowDrawn(pkg,true);assertTrue(s.drawnAllowed(pkg));
        app.firstInstallTime=130;shadowOf(c.getPackageManager()).installPackage(app);
        assertFalse(s.drawnAllowed(pkg));s.approve(pkg,true);assertFalse(s.drawnAllowed(pkg));
        s.uninstall();assertFalse(s.allowed(pkg));assertFalse(s.drawnAllowed(pkg));
    }
    @Test public void aDrawnControlNeedsBadgeTwoConsistentFramesAndUnobstructedArea(){
        Rect display=TimedAdTest.VIEW;
        AccessibilityWindowInfo win=AccessibilityWindowInfo.obtain();shadowOf(win).setId(7);
        AccessibilityNodeInfo root=TimedAdTest.add(null,"",false,display);shadowOf(root).setAccessibilityWindowInfo(win);
        root.setViewIdResourceName("example.video:id/splash_ad_container");
        root.setBoundsInScreen(new Rect(0,136,1080,2300));
        List<AccessibilityNodeInfo> nodes=UiDriver.walkComplete(root);
        assertNull(VisualAssist.candidate(root,nodes,display).adLayer);
        AccessibilityNodeInfo badge=TimedAdTest.add(root,"广告",false,new Rect(45,780,133,890));
        shadowOf(badge).setAccessibilityWindowInfo(win);
        nodes=UiDriver.walkComplete(root);
        VisualAssist.Candidate c=VisualAssist.candidate(root,nodes,display);
        assertEquals(136,c.area.top);
        assertNotNull(c.adLayer);
        c.caption=new ExitLocator.Read("跳过",968,190,35,.9999f);
        assertNull(SplashSkipper.drawnButton(c,nodes,display));
        assertFalse(c.caption.agrees(new ExitLocator.Read("跳过",908,190,35,.9999f)));
        assertFalse(c.caption.agrees(new ExitLocator.Read("关闭",968,190,35,.9999f)));
        c.verifiedDrawn=c.caption.agrees(new ExitLocator.Read("跳过",970,192,34,.9999f));
        assertNotNull(SplashSkipper.drawnButton(c,nodes,display));
        AccessibilityNodeInfo overlay=TimedAdTest.add(root,"立即下载",true,new Rect(800,150,1050,245));
        shadowOf(overlay).setAccessibilityWindowInfo(win);
        assertNull(SplashSkipper.drawnButton(c,UiDriver.walkComplete(root),display));
    }
}

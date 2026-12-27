package app.clearscreen;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34)
public class CommunityResumeTest {
    private static void drain(ExecutorService io) throws Exception {
        io.submit(()->{}).get(10, TimeUnit.SECONDS);
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void pickerResultSurvivesResumeBeforeFileReadCompletes() throws Exception {
        try(ActivityController<MainActivity> activity=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=activity.get();
            a.showPage(MainActivity.COMMUNITY_HUB);
            ExecutorService io=ReflectionHelpers.getStaticField(CommunityHub.class,"IO");
            drain(io);
            File file=new File(a.getCacheDir(),"sample-catalog.json");
            try(FileOutputStream out=new FileOutputStream(file)){
                out.write(CommunityCatalogTest.sample(1,"跳过").toString().getBytes(StandardCharsets.UTF_8));
            }
            ScreenTest.find(a.body,"打开文件").performClick();
            activity.pause();
            CountDownLatch gate=new CountDownLatch(1);
            io.submit(()->gate.await(10,TimeUnit.SECONDS));
            try {
                a.onActivityResult(CommunityHub.FILE_REQUEST, Activity.RESULT_OK, new Intent().setData(Uri.fromFile(file)));
                activity.resume();
            }finally{gate.countDown();}
            drain(io);
            drain(io);
            assertNotNull(ScreenTest.find(a.body,"示例阅读器"));
            assertNotNull(ScreenTest.find(a.body,"返回内置目录"));
            assertTrue(a.store.activeRules("example.reader").isEmpty());
        }
    }
}

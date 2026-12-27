package app.clearscreen;

import android.content.Context;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,shadows=AdFilterServiceTest.TestTunnel.class)
public class BypassQueueTest {
    private final Context app=RuntimeEnvironment.getApplication();
    private final FilterStore store=new FilterStore(app);

    @Test public void rapidChangesBeforeAndDuringEstablishMergeWithoutPublishingUnconfirmedSelections() throws Exception {
        store.setBypassedApps(Set.of("example.old"));
        var controller=Robolectric.buildService(AdFilterService.class).create();
        AdFilterService filter=controller.get();
        ParcelFileDescriptor old=Shadow.newInstanceOf(ParcelFileDescriptor.class);
        ParcelFileDescriptor first=Shadow.newInstanceOf(ParcelFileDescriptor.class);
        ParcelFileDescriptor second=Shadow.newInstanceOf(ParcelFileDescriptor.class);
        List<String> reports=new ArrayList<>();
        CountDownLatch started=new CountDownLatch(1),resume=new CountDownLatch(1);
        ExecutorService worker=Executors.newSingleThreadExecutor();
        try{
            AdFilterService.active=filter;
            ReflectionHelpers.setField(filter,"tunnel",old);
            ReflectionHelpers.setField(filter,"ready",true);
            AdFilterService.setAppBypass(app,"example.a",true,reports::add);
            AdFilterService.setAppBypass(app,"example.old",false,reports::add);
            assertEquals(Set.of("example.a"),AdFilterService.selectedBypassedApps(app));
            Future<?> establishing=worker.submit(()->filter.applyPendingBypass(apps->{
                assertEquals(Set.of("example.a"),apps);
                started.countDown();
                assertTrue(resume.await(5,TimeUnit.SECONDS));
                return first;
            }));
            assertTrue(started.await(5,TimeUnit.SECONDS));
            AdFilterService.setAppBypass(app,"example.b",true,reports::add);
            Set<String> expected=Set.of("example.a","example.b");
            assertEquals(expected,AdFilterService.selectedBypassedApps(app));
            AdFilterService.selectedBypassedApps(app).clear();
            assertEquals(expected,AdFilterService.selectedBypassedApps(app));
            assertEquals(Set.of("example.old"),store.bypassedApps());
            resume.countDown();
            establishing.get(5,TimeUnit.SECONDS);
            assertEquals(Set.of("example.a"),store.bypassedApps());
            assertEquals(expected,AdFilterService.selectedBypassedApps(app));
            filter.applyPendingBypass(apps->{assertEquals(expected,apps);return second;});
            assertEquals(expected,store.bypassedApps());
            assertSame(second,ReflectionHelpers.getField(filter,"tunnel"));
            assertTrue(((AdFilterServiceTest.TestTunnel)Shadow.extract(old)).closed);
            assertTrue(((AdFilterServiceTest.TestTunnel)Shadow.extract(first)).closed);
            AdFilterService.setAppBypass(app,"example.a",false,reports::add);
            filter.applyPendingBypass(apps->{throw new IOException("establish failed");});
            assertEquals(expected,AdFilterService.selectedBypassedApps(app));
            assertEquals(expected,store.bypassedApps());
            assertSame(second,ReflectionHelpers.getField(filter,"tunnel"));
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(4,reports.size());
            assertTrue(reports.get(3).contains("保留原名单"));
        }finally{
            resume.countDown();
            worker.shutdownNow();
            controller.destroy();
        }
        AdFilterService.setAppBypass(app,"example.a",false,reports::add);
        assertEquals(Set.of("example.b"),store.bypassedApps());
    }
}

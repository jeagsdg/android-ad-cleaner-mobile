package app.clearscreen;

import android.app.DownloadManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.os.Environment;
import android.os.Looper;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowDownloadManager;
import org.robolectric.shadows.ShadowEnvironment;
import org.robolectric.shadows.ShadowAlertDialog;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28, shadows=ReleaseDownloadLifecycleTest.ObservedManager.class)
public class ReleaseDownloadLifecycleTest {
    private final Context app=RuntimeEnvironment.getApplication();
    private ObservedManager manager;
    private ReleaseUpdates.Info release;
    private SharedPreferences prefs;

    @Before public void setup() throws Exception {
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED);
        manager=Shadow.extract(app.getSystemService(DownloadManager.class));
        prefs=app.getSharedPreferences("release-apk-download",Context.MODE_PRIVATE);
        release=ReleaseUpdates.parse("{\"schema\":1,\"versionCode\":101,\"versionName\":\"9.9.9\",\"notes\":\"\"}");
        Store store=new Store(app);
        store.cacheRelease(release);
        store.noteUpdateCheck(System.currentTimeMillis());
    }

    private long id() { return prefs.getLong("id",-1); }

    private static void await(BooleanSupplier ready) throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        do {
            shadowOf(Looper.getMainLooper()).idle();
            if (ready.getAsBoolean()) return;
            Thread.sleep(10);
        } while (System.nanoTime()<end);
        fail("Timed out waiting for download state");
    }

    private static boolean shows(MainActivity screen,String text) {
        return ScreenTest.find(screen.body,text)!=null;
    }

    private static void finishIo() throws Exception {
        CountDownLatch finished=new CountDownLatch(1);
        ReleaseUpdatePage.runIo(finished::countDown);
        assertTrue(finished.await(5,TimeUnit.SECONDS));
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void blockedQueryCanLeaveAndReopenWithoutStaleResultsOrOverlappingPolls() throws Exception {
        new ReleaseApkDownload(app).start(release);
        ShadowDownloadManager.ShadowRequest row=shadowOf(manager.getRequest(id()));
        row.setStatus(DownloadManager.STATUS_RUNNING);
        row.setTotalSize(100);
        row.setBytesSoFar(25);
        manager.observe=true;
        manager.block=new CountDownLatch(1);
        ActivityController<MainActivity> host=Robolectric.buildActivity(MainActivity.class).setup();
        try {
            MainActivity screen=host.get();
            screen.showPage(MainActivity.UPDATE_PAGE);
            assertTrue(manager.entered.await(4,TimeUnit.SECONDS));
            assertEquals("DownloadManager ran on the main thread",0,manager.mainCalls.get());
            shadowOf(Looper.getMainLooper()).idleFor(3500,TimeUnit.MILLISECONDS);
            assertEquals(1,manager.queries.get());
            screen.showPage(0);
            assertEquals(0,screen.tab);
            screen.showPage(MainActivity.UPDATE_PAGE);
            row.setStatus(DownloadManager.STATUS_SUCCESSFUL);
            manager.block.countDown();
            await(()->shows(screen,"安装更新"));
            assertEquals(2,manager.queries.get());
            assertFalse(shows(screen,"已下载 25%"));
            shadowOf(Looper.getMainLooper()).idleFor(4100,TimeUnit.MILLISECONDS);
            finishIo();
            assertEquals("terminal states must stop querying",2,manager.queries.get());
            host.pause().resume();
            await(()->manager.queries.get()==3 && shows(screen,"安装更新"));
            assertEquals(0,manager.mainCalls.get());
        } finally {
            manager.block.countDown();
            host.pause().stop().destroy();
        }
    }

    @Test public void startAndCancelRunOffMainAndLatePollDoesNotRestoreTheTask() throws Exception {
        manager.observe=true;
        ActivityController<MainActivity> host=Robolectric.buildActivity(MainActivity.class).setup();
        try {
            MainActivity screen=host.get();
            screen.showPage(MainActivity.UPDATE_PAGE);
            await(()->shows(screen,"更新会保留设置和记录。"));
            ScreenTest.clickFeature(screen,"下载更新");
            await(()->id()>=0 && shows(screen,"下载中"));
            assertEquals(0,manager.mainCalls.get());
            manager.block=new CountDownLatch(1);
            manager.entered=new CountDownLatch(1);
            shadowOf(Looper.getMainLooper()).idleFor(1100,TimeUnit.MILLISECONDS);
            assertTrue(manager.entered.await(4,TimeUnit.SECONDS));
            ScreenTest.clickFeature(screen,"取消下载");
            manager.block.countDown();
            await(()->id()<0 && shows(screen,"更新会保留设置和记录。"));
            assertEquals(0,manager.getRequestCount());
            int count=manager.queries.get();
            shadowOf(Looper.getMainLooper()).idleFor(5100,TimeUnit.MILLISECONDS);
            finishIo();
            assertEquals(count,manager.queries.get());
            assertEquals(0,manager.mainCalls.get());
        } finally {
            if (manager.block!=null) manager.block.countDown();
            host.pause().stop().destroy();
        }
    }

    @Test public void failedProviderReadBacksOffAndRecoversWithoutReplacingTheTask() throws Exception {
        new ReleaseApkDownload(app).start(release);
        long original=id();
        ShadowDownloadManager.ShadowRequest row=shadowOf(manager.getRequest(original));
        row.setStatus(DownloadManager.STATUS_RUNNING);
        row.setTotalSize(100);
        row.setBytesSoFar(80);
        manager.observe=true;
        manager.unavailable=true;
        ActivityController<MainActivity> host=Robolectric.buildActivity(MainActivity.class).setup();
        try {
            MainActivity screen=host.get();
            screen.showPage(MainActivity.UPDATE_PAGE);
            finishIo();
            assertTrue(shows(screen,"下载已暂停"));
            assertEquals(1,manager.queries.get());
            manager.unavailable=false;
            shadowOf(Looper.getMainLooper()).idleFor(3100,TimeUnit.MILLISECONDS);
            finishIo();
            assertEquals(1,manager.queries.get());
            shadowOf(Looper.getMainLooper()).idleFor(3100,TimeUnit.MILLISECONDS);
            finishIo();
            assertTrue(shows(screen,"已下载 80%"));
            assertEquals(original,id());
            assertEquals(1,manager.getRequestCount());
            row.setStatus(DownloadManager.STATUS_FAILED);
            shadowOf(Looper.getMainLooper()).idleFor(1100,TimeUnit.MILLISECONDS);
            finishIo();
            assertTrue(shows(screen,"重新下载"));
            int queries=manager.queries.get();
            shadowOf(Looper.getMainLooper()).idleFor(4100,TimeUnit.MILLISECONDS);
            finishIo();
            assertEquals(queries,manager.queries.get());
            ScreenTest.clickFeature(screen,"重新下载");
            finishIo();
            assertNotEquals(original,id());
            assertEquals(release.apiDownloadUri(),shadowOf(manager.getRequest(id())).getUri());
            assertEquals(0,manager.mainCalls.get());
        } finally { host.pause().stop().destroy(); }
    }

    @Test public void badDownloadCannotPromptForInstallPermission() throws Exception {
        ReleaseApkDownload download=new ReleaseApkDownload(app);
        download.start(release);
        long bad=id();
        shadowOf(manager.getRequest(bad)).setStatus(DownloadManager.STATUS_SUCCESSFUL);
        shadowOf(app.getPackageManager()).setCanRequestPackageInstalls(false);
        File apk=UpdateApkProvider.apkFile(app,bad);
        assertTrue(apk.getParentFile().isDirectory()||apk.getParentFile().mkdirs());
        try(java.io.FileOutputStream output=new java.io.FileOutputStream(apk)){
            output.write("<html>Unavailable</html>".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        try(ActivityController<MainActivity> host=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity screen=host.get();
            screen.showPage(MainActivity.UPDATE_PAGE);
            finishIo();
            assertTrue(shows(screen,"安装更新"));
            ScreenTest.clickFeature(screen,"安装更新");
            finishIo();
            assertTrue(shows(screen,"重新下载"));
            assertFalse(apk.exists());
            assertNull(ShadowAlertDialog.getLatestAlertDialog());
            assertNull(shadowOf(screen).getNextStartedActivity());
            ScreenTest.clickFeature(screen,"重新下载");
            finishIo();
            assertNotEquals(bad,id());
        }
    }

    @Test public void leavingDuringInstallCheckCannotOpenAuthorizationOnAnotherVisit() throws Exception {
        new ReleaseApkDownload(app).start(release);
        shadowOf(manager.getRequest(id())).setStatus(DownloadManager.STATUS_SUCCESSFUL);
        ReleaseApkDownloadTest.stageValidDownload(app,id(),release);
        shadowOf(app.getPackageManager()).setCanRequestPackageInstalls(false);
        ActivityController<MainActivity> host=Robolectric.buildActivity(MainActivity.class).setup();
        try {
            MainActivity screen=host.get();
            screen.showPage(MainActivity.UPDATE_PAGE);
            finishIo();
            assertTrue(shows(screen,"安装更新"));
            manager.observe=true;
            manager.block=new CountDownLatch(1);
            ScreenTest.clickFeature(screen,"安装更新");
            assertTrue(manager.entered.await(4,TimeUnit.SECONDS));
            screen.showPage(0);
            screen.showPage(MainActivity.UPDATE_PAGE);
            manager.block.countDown();
            finishIo();
            assertTrue(shows(screen,"安装更新"));
            assertNull(ShadowAlertDialog.getLatestAlertDialog());
            assertNull(shadowOf(screen).getNextStartedActivity());
            assertEquals(0,manager.mainCalls.get());
        } finally {
            if (manager.block!=null) manager.block.countDown();
            host.pause().stop().destroy();
        }
    }

    @Test public void replacementWithTheSameReleaseCannotBeInstalledThroughAnOlderStatus() throws Exception {
        ReleaseApkDownload download=new ReleaseApkDownload(app);
        download.start(release);
        shadowOf(manager.getRequest(id())).setStatus(DownloadManager.STATUS_SUCCESSFUL);
        ReleaseApkDownload.Status previous=download.status();
        download.cancel(previous);
        download.start(release);
        long replacement=id();
        shadowOf(manager.getRequest(replacement)).setStatus(DownloadManager.STATUS_SUCCESSFUL);
        IOException error=assertThrows(IOException.class,()->download.installIntent(previous));
        assertEquals("下载已取消或替换",error.getMessage());
        assertEquals(replacement,id());
        assertEquals(ReleaseApkDownload.State.READY,download.status().state);
    }

    @Test public void interruptedArchiveKeepsRetryRouteAndCleansOnlyItsOwnTemporaryCopies() throws Exception {
        long interrupted=(1L<<62)+12;
        prefs.edit().putLong("id",interrupted).putString("source","ARCHIVE")
                .putInt("version-code",release.versionCode).putString("version-name",release.versionName).commit();
        File unverified=UpdateApkProvider.apkFile(app,interrupted);
        File dir=unverified.getParentFile();
        assertTrue(dir.isDirectory() || dir.mkdirs());
        File part=new File(dir,interrupted+".part.apk");
        File unrelated=new File(dir,"unrelated.txt");
        assertTrue(unverified.createNewFile());
        assertTrue(part.createNewFile());
        assertTrue(unrelated.createNewFile());
        ReleaseApkDownload download=new ReleaseApkDownload(app);
        assertEquals(ReleaseApkDownload.State.FAILED,download.status().state);
        assertFalse(unverified.exists());
        assertFalse(part.exists());
        assertTrue(unrelated.exists());
        download.retry(release);
        assertNotEquals(interrupted,id());
        assertEquals(release.rawDownloadUri(),shadowOf(manager.getRequest(id())).getUri());
    }

    @Test public void corruptSavedTypesDoNotPoisonFurtherDownloads() throws Exception {
        new ReleaseApkDownload(app).start(release);
        long oldId=id();
        prefs.edit().putString("version-code","old").putString("attempted","bad").commit();
        ReleaseApkDownload reopened=new ReleaseApkDownload(app);
        assertEquals(ReleaseApkDownload.State.IDLE,reopened.status().state);
        assertNull(manager.getRequest(oldId));
        assertTrue(prefs.getAll().isEmpty());
        reopened.start(release);
        assertNotEquals(oldId,id());
        assertEquals(1,manager.getRequestCount());
    }

    @Test public void cancelledArchiveCannotCommitOverANewerDownload() throws Exception {
        CountDownLatch opened=new CountDownLatch(1), cancelled=new CountDownLatch(1), finish=new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<Thread> worker=new java.util.concurrent.atomic.AtomicReference<>();
        ReleaseApkDownload download=new ReleaseApkDownload(app,(path,out)->{
            worker.set(Thread.currentThread());
            opened.countDown();
            try {
                if (!finish.await(5,TimeUnit.SECONDS)) throw new IOException("blocked archive");
            } catch (InterruptedException expected) {
                cancelled.countDown();
                try { finish.await(5,TimeUnit.SECONDS); }
                catch (InterruptedException ignored) { throw new IOException("cancelled"); }
            }
            out.write(7);
        });
        download.start(ReleaseUpdates.parse("{\"schema\":1,\"versionCode\":101,\"versionName\":\"9.9.9\",\"notes\":\"\"}",
                ReleaseUpdates.Source.ARCHIVE));
        try {
            assertTrue(opened.await(5,TimeUnit.SECONDS));
            long old=id();
            File file=UpdateApkProvider.apkFile(app,old);
            File part=new File(file.getParentFile(),old+".part.apk");
            assertTrue(part.isFile());
            ReleaseApkDownload reopened=new ReleaseApkDownload(app);
            assertEquals(ReleaseApkDownload.State.DOWNLOADING,reopened.status().state);
            assertTrue(part.isFile());
            reopened.cancel(reopened.status());
            assertTrue(cancelled.await(5,TimeUnit.SECONDS));
            reopened.start(release);
            long replacement=id();
            finish.countDown();
            worker.get().join(5000);
            assertFalse(worker.get().isAlive());
            assertFalse(file.exists());
            assertFalse(part.exists());
            assertNotEquals(old,replacement);
            assertEquals(replacement,id());
            assertEquals(ReleaseApkDownload.State.DOWNLOADING,reopened.status().state);
        } finally { finish.countDown(); }
    }

    @Test public void obsoleteTaskAndInterruptedInternalCopyCleanUpEvenWithoutOpeningPage() throws Exception {
        new ReleaseApkDownload(app).start(release);
        long oldId=id();
        prefs.edit().putInt("version-code",1).commit();
        File apk=UpdateApkProvider.apkFile(app,oldId);
        assertTrue(apk.getParentFile().isDirectory() || apk.getParentFile().mkdirs());
        File pending=new File(apk.getParentFile(),"pending.apk");
        assertTrue(apk.createNewFile());
        assertTrue(pending.createNewFile());
        manager.observe=true;
        ActivityController<MainActivity> host=Robolectric.buildActivity(MainActivity.class).setup();
        try {
            // Initialization clears the saved id before it removes interrupted
            // copies. Drain that same worker before inspecting both results.
            finishIo();
            assertTrue(id()<0);
            assertEquals(0,manager.mainCalls.get());
            assertNull(manager.getRequest(oldId));
            assertFalse(apk.exists());
            assertFalse(pending.exists());
        } finally {
            host.pause().stop().destroy();
        }
    }

    @Implements(DownloadManager.class)
    public static class ObservedManager extends ShadowDownloadManager {
        final AtomicInteger queries=new AtomicInteger(), mainCalls=new AtomicInteger();
        volatile boolean observe, unavailable;
        volatile CountDownLatch entered=new CountDownLatch(1),block;
        private boolean onMain() {
            boolean main=Thread.currentThread()==Looper.getMainLooper().getThread();
            if (observe && main) mainCalls.incrementAndGet();
            return main;
        }

        @Override @Implementation protected Cursor query(DownloadManager.Query query) {
            boolean main=onMain();
            if (observe) {
                queries.incrementAndGet();
                entered.countDown();
                if (unavailable) throw new IllegalStateException("temporary provider failure");
                if (!main && block!=null) try {
                    if (!block.await(10,TimeUnit.SECONDS)) throw new AssertionError("blocked query timed out");
                } catch (InterruptedException error) { throw new AssertionError(error); }
            }
            return super.query(query);
        }
        @Override @Implementation protected long enqueue(DownloadManager.Request request) {
            onMain();
            return super.enqueue(request);
        }
        @Override @Implementation protected int remove(long... ids) {
            onMain();
            return super.remove(ids);
        }
    }
}

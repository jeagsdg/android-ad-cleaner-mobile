package app.clearscreen;

import org.robolectric.util.ReflectionHelpers;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertTrue;

/** Finish service work before Robolectric clears the per-test package registry. */
final class CleanerServiceFixture {
    private CleanerServiceFixture() {}

    static void destroy(CleanerService service) {
        ExecutorService worker = ReflectionHelpers.getField(service, "worker");
        service.onDestroy();
        // shutdownNow() requests cancellation but a catalog read may already be in progress.
        try {
            assertTrue("cleaner service worker still running after teardown",
                    worker.awaitTermination(20, TimeUnit.SECONDS));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrupted waiting for service teardown", interrupted);
        }
    }
}

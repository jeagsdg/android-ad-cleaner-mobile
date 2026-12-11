package app.clearscreen;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 34})
public class ChannelObserverTest {
    private final Store store = new Store(RuntimeEnvironment.getApplication());
    private final Policy policy = store.policy();

    private void observe(String pkg, String title) {
        ChannelObserver.recordChannel(store, policy, pkg, "测试应用",
                new NotificationChannel("admob", title, NotificationManager.IMPORTANCE_DEFAULT));
    }

    @Test public void renamedCriticalChannelRetiresOnlyThatPackagesSuggestion() throws Exception {
        observe("example.one", "活动优惠");
        observe("example.one", "促销活动");
        observe("example.two", "促销活动");
        assertEquals(2, store.read("channels").length());
        observe("example.one", "支付与优惠");
        assertEquals(1, store.read("channels").length());
        assertEquals("example.two", store.read("channels").getJSONObject(0).getString("package"));
        observe("example.two", "Security alerts");
        assertEquals(0, store.read("channels").length());
    }

    @Test public void blockedAndEmptyChannelsAreNotRetained() {
        observe("example.one", "活动优惠");
        ChannelObserver.recordChannel(store, policy, "example.one", "应用",
                new NotificationChannel("admob", "活动优惠", NotificationManager.IMPORTANCE_NONE));
        assertEquals(0, store.read("channels").length());
        observe("example.one", "  ");
        assertEquals(0, store.read("channels").length());
    }

    @Test @Config(sdk = 34) public void conversationChannelIsNeverSuggestedEvenWithMarketingText() {
        NotificationChannel channel = new NotificationChannel("admob", "促销活动", NotificationManager.IMPORTANCE_HIGH);
        channel.setConversationId("parent", "conversation");
        ChannelObserver.recordChannel(store,policy,"example.one","应用",channel);
        assertEquals(0,store.read("channels").length());
    }
}

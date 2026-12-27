package app.clearscreen;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.service.notification.NotificationListenerService;
import android.service.notification.NotificationListenerService.Ranking;
import android.service.notification.NotificationListenerService.RankingMap;
import android.service.notification.StatusBarNotification;
import java.util.concurrent.*;
import org.json.JSONArray;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowNotificationListenerService;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;
import static org.robolectric.util.ReflectionHelpers.ClassParameter.from;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,shadows=ChannelQueueTest.Snapshot.class)
public class ChannelQueueTest {
    @Implements(NotificationListenerService.class)
    public static class Snapshot extends ShadowNotificationListenerService {
        volatile Thread reader;
        volatile RankingMap map;
        volatile StatusBarNotification[] existing;
        @Implementation protected StatusBarNotification[] getActiveNotifications(){
            reader=Thread.currentThread();
            return existing;
        }
        @Override @Implementation protected RankingMap getCurrentRanking(){return map;}
    }

    private final Context app=RuntimeEnvironment.getApplication();
    private final SharedPreferences ledger=app.getSharedPreferences("local-ledger",0);
    private final Store store=new Store(app);
    private ServiceController<ChannelObserver> controller;
    private ChannelObserver listener;
    private StatusBarNotification post;
    private Snapshot snapshot;

    @Before public void setup(){
        controller=Robolectric.buildService(ChannelObserver.class).create();
        listener=controller.get();
        snapshot=Shadow.extract(listener);
        Notification n=new Notification.Builder(app,"admob").setContentText("do-not-retain").build();
        post=new StatusBarNotification("example.demo","example.demo",1,null,123,0,0,n,
                android.os.Process.myUserHandle(),1234L);
        store.read("channels");
    }

    @After public void close(){controller.destroy();}

    private RankingMap map(String name){
        Ranking ranking=new Ranking();
        ReflectionHelpers.setField(ranking,"mKey",post.getKey());
        ReflectionHelpers.setField(ranking,"mChannel",new NotificationChannel("admob",name,NotificationManager.IMPORTANCE_DEFAULT));
        return ReflectionHelpers.callConstructor(RankingMap.class,from(Ranking[].class,new Ranking[]{ranking}));
    }

    private ScheduledThreadPoolExecutor worker(){
        return ReflectionHelpers.getField(ReflectionHelpers.getStaticField(ChannelObserver.class,"current"),"worker");
    }

    private long writes(){return ReflectionHelpers.getField(ledger,"mDiskStateGeneration");}

    private void settle() throws Exception {
        ScheduledThreadPoolExecutor queue=worker();
        queue.submit(()->{}).get(4,TimeUnit.SECONDS);
        queue.schedule(()->{},250,TimeUnit.MILLISECONDS).get(4,TimeUnit.SECONDS);
    }

    @Test public void reconnectAndBurstUseOneBackgroundWriteAndTheLastNameWins() throws Exception {
        snapshot.map=map("活动优惠");
        snapshot.existing=new StatusBarNotification[100];
        java.util.Arrays.fill(snapshot.existing,post);
        long start=writes();
        listener.onListenerConnected();
        settle();
        assertNotSame(Thread.currentThread(),snapshot.reader);
        assertNotNull(snapshot.reader);
        assertEquals(start+1,writes());
        assertEquals(1,store.read("channels").length());
        assertFalse(store.read("channels").toString().contains("do-not-retain"));
        CountDownLatch gate=new CountDownLatch(1);
        worker().execute(()->{
            try{gate.await(5,TimeUnit.SECONDS);}catch(InterruptedException ignored){Thread.currentThread().interrupt();}
        });
        try{
            RankingMap marketing=map("促销活动");
            for(int i=0;i<200;i++)listener.onNotificationPosted(post,marketing);
            listener.onNotificationPosted(post,map("支付与优惠"));
            assertEquals(start+1,writes());
            assertEquals(1,store.read("channels").length());
        }finally{gate.countDown();}
        settle();
        assertEquals(start+2,writes());
        assertEquals(0,store.read("channels").length());
    }

    @Test public void queuedNotificationsDoNotResurrectAfterClearOrDisconnection() throws Exception {
        listener.onListenerConnected();
        RankingMap marketing=map("活动优惠");
        listener.onNotificationPosted(post,marketing);
        new Store(app).save("channels",new JSONArray());
        settle();
        assertEquals(0,store.read("channels").length());
        ScheduledThreadPoolExecutor old=worker();
        listener.onNotificationPosted(post,marketing);
        listener.onListenerDisconnected();
        assertTrue(old.awaitTermination(4,TimeUnit.SECONDS));
        assertFalse(ChannelObserver.connected);
        assertEquals(0,store.read("channels").length());
        listener.onListenerConnected();
        listener.onNotificationPosted(post,marketing);
        settle();
        assertEquals(1,store.read("channels").length());
    }
}

package app.clearscreen;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.pm.PackageManager;
import android.os.Build;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import android.util.Pair;
import java.util.*;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Stores channel metadata only. Never reads message bodies or dismisses notifications. */
public final class ChannelObserver extends NotificationListenerService {
    public static volatile boolean connected;
    private static volatile Session current;

    @Override public void onListenerConnected() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        Session session = new Session();
        synchronized (ChannelObserver.class) {
            if (current != null) current.worker.shutdownNow();
            current = session;
            connected = true;
            session.worker.execute(session::snapshot);
        }
    }

    private void disconnect(Session session) {
        synchronized (ChannelObserver.class) {
            if (session == null || session != current || session.owner != this) return;
            current = null;
            connected = false;
            session.worker.shutdownNow();
        }
    }

    @Override public void onListenerDisconnected() { disconnect(current); }
    @Override public void onDestroy() {
        disconnect(current);
        super.onDestroy();
    }

    @Override public void onNotificationPosted(StatusBarNotification n, RankingMap map) {
        Session session = current;
        if (session == null || session.owner != this) return;
        Object generation = Store.channelGeneration();
        Channel channel = metadata(n, map);
        if (channel != null) session.post(generation, channel);
    }

    private Channel metadata(StatusBarNotification n, RankingMap map) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || n == null || map == null) return null;
        String pkg = n.getPackageName();
        if (pkg == null || pkg.equals(getPackageName()) || !android.os.Process.myUserHandle().equals(n.getUser())) return null;
        Ranking rank = new Ranking();
        if (!map.getRanking(n.getKey(), rank) || rank.getChannel() == null) return null;
        return new Channel(pkg, rank.getChannel());
    }

    private String appLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException | SecurityException ignored) { return pkg; }
    }

    @android.annotation.TargetApi(Build.VERSION_CODES.O)
    private static final class Channel {
        final String pkg, id, name;
        final boolean enabled, conversation;
        Channel(String pkg, NotificationChannel c) {
            this.pkg = pkg;
            id = c.getId();
            name = c.getName() == null ? "" : c.getName().toString().trim();
            enabled = c.getImportance() != NotificationManager.IMPORTANCE_NONE;
            conversation = Build.VERSION.SDK_INT >= 30 && c.getConversationId() != null;
        }

        void remember(Map<Pair<String,String>,Channel> pending) {
            if (id == null || id.isEmpty()) return;
            Pair<String,String> key = Pair.create(pkg,id);
            pending.remove(key);
            pending.put(key,this);
        }
    }

    /** Only compact channel metadata crosses the callback boundary. */
    private final class Session {
        final ChannelObserver owner = ChannelObserver.this;
        final Store store = new Store(owner);
        final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1,
                task -> new Thread(task, "channel-metadata"));
        private Map<Pair<String,String>,Channel> pending = new LinkedHashMap<>();
        private final Object initial = Store.channelGeneration();
        private Object generation = initial;
        private boolean scheduled;
        private Policy policy;

        void snapshot() {
            try {
                if (current != this || initial != Store.channelGeneration()) return;
                StatusBarNotification[] active = getActiveNotifications();
                if (active == null || active.length == 0) return;
                RankingMap ranking = getCurrentRanking();
                Map<Pair<String,String>,Channel> first = new LinkedHashMap<>();
                for (StatusBarNotification notification : active) {
                    Channel item = metadata(notification, ranking);
                    if (item != null) item.remember(first);
                }
                synchronized (this) {
                    if (initial != Store.channelGeneration() || current != this) return;
                    // Posts received while collecting the snapshot are newer, even after a rename.
                    for (Channel item : pending.values()) item.remember(first);
                    pending = first;
                    schedule();
                }
            } catch (SecurityException | IllegalStateException failure) {
                disconnect(this);
            }
        }

        synchronized void post(Object at, Channel item) {
            if (current != this || at != Store.channelGeneration()) return;
            if (generation != at) {
                pending.clear();
                generation = at;
            }
            item.remember(pending);
            schedule();
        }

        private void schedule() {
            synchronized (ChannelObserver.class) {
                if (current != this || scheduled || pending.isEmpty()) return;
                scheduled = true;
                worker.schedule(this::flush, 150, TimeUnit.MILLISECONDS);
            }
        }

        private void flush() {
            Map<Pair<String,String>,Channel> batch;
            Object at;
            synchronized (this) {
                batch = pending;
                pending = new LinkedHashMap<>();
                at = generation;
                scheduled = false;
            }
            if (current != this || at != Store.channelGeneration()) return;
            try {
                if (policy == null) policy = store.policy();
                Map<String,String> labels = new HashMap<>();
                record(store, policy, batch, at, () -> current == this,
                        pkg -> labels.computeIfAbsent(pkg, owner::appLabel));
            } catch (IllegalStateException failure) {
                Log.w("ChannelObserver", "Channel metadata could not be saved");
            }
        }
    }

    static synchronized void recordChannel(Store store, Policy policy, String pkg, String app, NotificationChannel c) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        Map<Pair<String,String>,Channel> batch = new LinkedHashMap<>();
        new Channel(pkg,c).remember(batch);
        record(store,policy,batch,Store.channelGeneration(),() -> true,ignored -> app);
    }

    private static void record(Store store, Policy policy, Map<Pair<String,String>,Channel> batch,
                               Object generation, BooleanSupplier live, Function<String,String> label) {
        if (batch.isEmpty()) return;
        JSONArray previous = store.read("channels");
        JSONArray next = new JSONArray();
        for (int i = 0; i < previous.length(); i++) {
            JSONObject item = previous.optJSONObject(i);
            if (item != null && !batch.containsKey(Pair.create(item.optString("package"),item.optString("channelId"))))
                next.put(item);
        }
        boolean changed = next.length() != previous.length();
        for (Channel channel : batch.values()) {
            if (!live.getAsBoolean() || generation != Store.channelGeneration()) return;
            String pkg = channel.pkg, id = channel.id, name = channel.name;
            if (name.isEmpty() || !channel.enabled || channel.conversation) continue;
            String app = label.apply(pkg);
            Policy.Decision decision = policy.classify(name, id, pkg, app);
            if (!decision.candidate || decision.excluded || decision.protectedValue || policy.criticalNotification(name)) continue;
            try {
                next.put(new JSONObject().put("id", "channel:" + pkg + ":" + id)
                        .put("title", app + " · " + name).put("group", "营销通知")
                        .put("package", pkg).put("targets", new JSONArray().put("允许通知"))
                        .put("channelId", id).put("channelName", name).put("channelApp", app)
                        .put("uncertain", decision.uncertain).put("seen", System.currentTimeMillis()));
                changed = true;
            } catch (JSONException invalid) { return; }
            while (next.length() > 150) next.remove(0);
        }
        if (changed) store.saveObservedChannels(generation, live, next);
    }
}

package app.clearscreen;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.os.Build;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Stores channel metadata only. Never reads message bodies or dismisses notifications. */
public final class ChannelObserver extends NotificationListenerService {
    public static volatile boolean connected;
    private static ChannelObserver current;
    private Store store;
    private Policy policy;

    @Override public void onListenerConnected() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        current = this;
        connected = true;
        store = new Store(this);
        try {
            policy = store.policy();
            StatusBarNotification[] active = getActiveNotifications();
            RankingMap ranking = getCurrentRanking();
            if (active != null) for (StatusBarNotification notification : active) remember(notification, ranking);
        } catch (SecurityException | IllegalStateException failure) {
            // Notification access may be revoked during the initial snapshot.
            disconnect();
        }
    }

    private void disconnect() {
        if (current == this) {
            current = null;
            connected = false;
        }
    }

    @Override public void onListenerDisconnected() { disconnect(); }
    @Override public void onDestroy() {
        disconnect();
        super.onDestroy();
    }
    @Override public void onNotificationPosted(StatusBarNotification n, RankingMap map) { remember(n, map); }

    private void remember(StatusBarNotification n, RankingMap map) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || current != this || n == null || map == null) return;
        String pkg = n.getPackageName();
        if (pkg == null || pkg.equals(getPackageName()) || !android.os.Process.myUserHandle().equals(n.getUser())) return;
        Ranking rank = new Ranking();
        if (!map.getRanking(n.getKey(), rank) || rank.getChannel() == null) return;
        String app = pkg;
        try {
            app = getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0)).toString();
        } catch (android.content.pm.PackageManager.NameNotFoundException | SecurityException ignored) {
            // Keep the package name when a label is unavailable.
        }
        try {
            recordChannel(store, policy, pkg, app, rank.getChannel());
        } catch (IllegalStateException failure) {
            Log.w("ChannelObserver", "Channel metadata could not be saved");
        }
    }

    static synchronized void recordChannel(Store store, Policy policy, String pkg, String app, NotificationChannel c) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        String id = c.getId();
        if (id == null || id.isEmpty()) return;
        String name = c.getName() == null ? "" : c.getName().toString().trim();
        Policy.Decision decision = policy.classify(name, id, pkg, app);
        boolean eligible = !name.isEmpty() && c.getImportance() != NotificationManager.IMPORTANCE_NONE
                && (Build.VERSION.SDK_INT < 30 || c.getConversationId() == null)
                && decision.candidate && !decision.excluded && !decision.protectedValue
                && !policy.criticalNotification(name);
        // A channel ID is reusable. A later non-marketing name must retire the old suggestion.
        JSONArray previous = store.read("channels");
        JSONArray next = new JSONArray();
        for (int i = 0; i < previous.length(); i++) {
            JSONObject item = previous.optJSONObject(i);
            if (item != null && !(pkg.equals(item.optString("package")) && id.equals(item.optString("channelId"))))
                next.put(item);
        }
        if (eligible) {
            try {
                next.put(new JSONObject().put("id", "channel:" + pkg + ":" + id)
                        .put("title", app + " · " + name).put("group", "营销通知")
                        .put("package", pkg).put("targets", new JSONArray().put("允许通知"))
                        .put("channelId", id).put("channelName", name).put("channelApp", app)
                        .put("uncertain", decision.uncertain).put("seen", System.currentTimeMillis()));
            } catch (JSONException invalid) {
                return;
            }
            while (next.length() > 150) next.remove(0);
        }
        if (eligible || next.length() != previous.length()) store.save("channels", next);
    }
}

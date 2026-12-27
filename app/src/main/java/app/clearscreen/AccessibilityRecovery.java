package app.clearscreen;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;

/** Tracks an explicitly enabled watch session without modifying accessibility settings. */
final class AccessibilityRecovery {
    private static final String ENABLED_SERVICES = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES;
    enum Resume { ALLOWED, UNVERIFIED, DISARM }
    enum StopReason { NONE, STOPPED, REBOOT, UPDATE, RESTRICTED, NOTIFICATIONS, SWITCH_OFF }

    private AccessibilityRecovery() {}

    static boolean supported() {
        switch (PermissionAccess.family()) {
            case "xiaomi":
            case "coloros":
            case "vivo":
            case "honor":
            case "huawei":
            case "samsung":
                return true;
            default:
                return false;
        }
    }

    static boolean watching(Context context) {
        String value = sessionPrefs(context).getString("state", "");
        return "WATCHING".equals(value) || "RESTORE_ATTEMPTED".equals(value);
    }

    static void takeOwnership(Context context) {
        SharedPreferences prefs = sessionPrefs(context);
        SharedPreferences.Editor editor = prefs.edit()
                .putString("state", "WATCHING")
                .remove("last-attempt")
                .remove("stop-reason")
                .putLong("installed-at", lastUpdate(context))
                .putInt("boot-count", bootCount(context))
                .putInt("owner-pid", Process.myPid())
                .putLong("owner-start", Process.getStartElapsedRealtime())
                .putLong("owner-since", System.currentTimeMillis());
        if (!watching(context)) {
            editor.putBoolean("enabled-ordinary-keepalive", !new Store(context).skipKeepAliveEnabled());
        }
        // A failed commit still changes SharedPreferences in memory. Never let
        // onForeground resume a session whose start just reported failure.
        if (!editor.commit()) {
            clearSession(context, StopReason.STOPPED);
            throw new IllegalStateException("连接守护保存失败");
        }
    }

    static Resume resumeDisposition(Context context) {
        SharedPreferences prefs = sessionPrefs(context);
        int previousBoot = prefs.getInt("boot-count", -1);
        int currentBoot = bootCount(context);
        if (environmentChange(context, prefs, previousBoot, currentBoot) != StopReason.NONE) return Resume.DISARM;
        int ownerPid = prefs.getInt("owner-pid", -1);
        if (ownedByCurrentProcess(context)) return Resume.ALLOWED;
        if (previousBoot < 0 || currentBoot < 0 || ownerPid <= 0) {
            return Resume.UNVERIFIED;
        }
        return resumeAfterProcessExit(context, ownerPid, prefs.getLong("owner-since", Long.MAX_VALUE));
    }

    static boolean ownedByCurrentProcess(Context context) {
        SharedPreferences prefs = sessionPrefs(context);
        return prefs.getInt("owner-pid", -1) == Process.myPid()
                && prefs.getLong("owner-start", -1) == Process.getStartElapsedRealtime();
    }

    private static Resume resumeAfterProcessExit(Context context, int ownerPid, long ownedSince) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return Resume.UNVERIFIED;
        ActivityManager manager = context.getSystemService(ActivityManager.class);
        if (manager == null) return Resume.UNVERIFIED;
        try {
            // Check the latest main process exit, including a newer invocation stopped by the user.
            String app = context.getPackageName();
            long now = System.currentTimeMillis();
            for (ApplicationExitInfo exit : manager.getHistoricalProcessExitReasons(app, 0, 10)) {
                if (!app.equals(exit.getProcessName())) continue;
                if (exit.getTimestamp() < ownedSince || exit.getTimestamp() > now) return Resume.UNVERIFIED;
                switch (exit.getReason()) {
                    case ApplicationExitInfo.REASON_USER_REQUESTED:
                    case ApplicationExitInfo.REASON_USER_STOPPED:
                    case ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE:
                    case ApplicationExitInfo.REASON_PACKAGE_UPDATED:
                    case ApplicationExitInfo.REASON_PERMISSION_CHANGE:
                        return Resume.DISARM;
                    case ApplicationExitInfo.REASON_LOW_MEMORY:
                    case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE:
                    case ApplicationExitInfo.REASON_FREEZER:
                        return exit.getPid() == ownerPid ? Resume.ALLOWED : Resume.UNVERIFIED;
                    default:
                        return Resume.UNVERIFIED;
                }
            }
        } catch (SecurityException failure) {
            return Resume.UNVERIFIED;
        }
        return Resume.UNVERIFIED;
    }

    private static int bootCount(Context context) {
        try {
            return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        } catch (SecurityException e) {
            return -1;
        }
    }

    private static long lastUpdate(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).lastUpdateTime;
        } catch (PackageManager.NameNotFoundException | SecurityException e) {
            return -1;
        }
    }

    static StopReason disarmReason(Context context) {
        SharedPreferences prefs = sessionPrefs(context);
        StopReason reason = environmentChange(context, prefs, prefs.getInt("boot-count", -1), bootCount(context));
        return reason != StopReason.NONE ? reason : StopReason.STOPPED;
    }

    private static StopReason environmentChange(Context context, SharedPreferences prefs, int previousBoot,
                                                 int currentBoot) {
        if (previousBoot >= 0 && currentBoot >= 0 && previousBoot != currentBoot) return StopReason.REBOOT;
        long installedAt = prefs.getLong("installed-at", -1);
        long updatedAt = lastUpdate(context);
        // Older watch records predate installed-at. An update since opt-in is still observable.
        if (updatedAt > 0 && (installedAt >= 0 ? updatedAt != installedAt
                : updatedAt > prefs.getLong("owner-since", Long.MAX_VALUE))) return StopReason.UPDATE;
        return StopReason.NONE;
    }

    static StopReason stopReason(Context context) {
        try {
            return StopReason.valueOf(sessionPrefs(context).getString("stop-reason", "NONE"));
        } catch (IllegalArgumentException invalid) {
            return StopReason.NONE;
        }
    }

    static String statusHint(Context context) {
        if (Boolean.TRUE.equals(PermissionAccess.backgroundRestricted(context)))
            return "系统正在限制净屏后台运行。请先检查应用详情中的后台权限。";
        if (SkipKeepAliveService.recoveryRunning()) return "";
        if (watching(context))
            return "上次守护已中断，当前没有运行。请确认系统开关后重新开启。";
        switch (stopReason(context)) {
            case REBOOT: return "手机重启后，连接守护已停止。需要时请重新开启。";
            case UPDATE: return "净屏更新后，连接守护已停止。需要时请重新开启。";
            case RESTRICTED: return "后台运行曾受限，连接守护已停止。需要时请重新开启。";
            case NOTIFICATIONS: return "守护通知曾被关闭。请确认通知权限后重新开启守护。";
            case SWITCH_OFF: return "系统开关曾被关闭，守护已停止。需要时请重新开启。";
            default: return "";
        }
    }

    static void clearSession(Context context, StopReason reason) {
        SharedPreferences prefs = sessionPrefs(context);
        if (prefs.getBoolean("enabled-ordinary-keepalive", false)) {
            new Store(context).setSkipKeepAliveEnabled(false);
        }
        if (!prefs.edit().clear().putString("stop-reason", reason.name()).commit()) {
            Log.w("AccessibilityRecovery", "Could not clear accessibility recovery session");
        }
    }

    private static SharedPreferences sessionPrefs(Context context) {
        return context.getSharedPreferences("accessibility-recovery-session", Context.MODE_PRIVATE);
    }

    static Uri settingUri() {
        return Settings.Secure.getUriFor(ENABLED_SERVICES);
    }

    static boolean configured(Context context) {
        return PermissionAccess.containsService(Settings.Secure.getString(context.getContentResolver(),
                ENABLED_SERVICES), PermissionAccess.component(context));
    }
}

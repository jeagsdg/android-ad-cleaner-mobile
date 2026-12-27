package app.clearscreen;

import android.app.ActivityManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.Locale;

/** Read-only permission checks and user-driven navigation. Never grants permissions. */
final class PermissionAccess {
    enum State { OFF, DISCONNECTED, READY, UNKNOWN }
    enum Destination { DETAILS, ACCESSIBILITY, SETTINGS, UNAVAILABLE }
    interface Launcher { void start(Intent intent); }

    private PermissionAccess() {}

    static ComponentName component(Context context) {
        return new ComponentName(context, CleanerService.class);
    }

    static boolean containsService(String enabled, ComponentName expected) {
        if (enabled == null) return false;
        for (String item : enabled.split(":")) {
            if (expected.equals(ComponentName.unflattenFromString(item))) return true;
        }
        return false;
    }

    static State state(Context context) {
        return state(context, CleanerService.get() != null);
    }

    // The service is still bound while a removal of its switch propagates to onUnbind.
    static boolean stillSelected(CleanerService service) {
        return state(service, true) == State.READY;
    }

    private static State state(Context context, boolean bound) {
        // The selection may be removed before Android delivers onUnbind().
        try {
            String selected = Settings.Secure.getString(context.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (selected == null && bound && !AccessibilityRecovery.watching(context)
                    && AccessibilityRecovery.stopReason(context) != AccessibilityRecovery.StopReason.SWITCH_OFF)
                return State.READY;
            if (!containsService(selected, component(context))) return State.OFF;
            return bound ? State.READY : State.DISCONNECTED;
        } catch (SecurityException e) {
            return bound ? State.READY : State.UNKNOWN;
        }
    }

    static String title(State state) {
        switch (state) {
            case READY: return "自动操作已就绪";
            case DISCONNECTED: return "开关已开启，服务未连接";
            case UNKNOWN: return "暂时无法读取授权状态";
            default: return "需要自动操作权限";
        }
    }

    static String hint(State state) {
        switch (state) {
            case READY: return "已连接。返回刚才的页面继续。";
            case DISCONNECTED: return "请稍等系统连接。如果一直没有恢复，可在系统无障碍设置里把「净屏」关掉再打开，然后返回这里。";
            case UNKNOWN: return "请到系统无障碍设置中查看净屏服务，返回后会重新检查。";
            default: return "在无障碍设置中找到「净屏」，打开开关后返回。入口可能在「已下载的应用」或「已安装的服务」里。";
        }
    }

    static Destination openAccessibility(Context context, Launcher launcher) {
        if (!family().equals("generic")) {
            // OEM Settings can ignore the AOSP detail action and row extras.
            if (tryStart(launcher, new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))) return Destination.ACCESSIBILITY;
            if (tryStart(launcher, new Intent(Settings.ACTION_SETTINGS))) return Destination.SETTINGS;
            return Destination.UNAVAILABLE;
        }
        // AOSP restricts this details action to system/installer callers. Some OEMs expose it.
        // Permission denial is expected: fall back to the public list, without private fragments.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent details = new Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                    .setPackage("com.android.settings")
                    .putExtra(Intent.EXTRA_COMPONENT_NAME, component(context));
            if (tryStart(launcher, details)) return Destination.DETAILS;
        }
        Intent list = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        // A best-effort row highlight understood by AOSP Settings; OEMs may ignore it.
        String key = component(context).flattenToString();
        Bundle arguments = new Bundle();
        arguments.putString(":settings:fragment_args_key", key);
        list.putExtra(":settings:fragment_args_key", key);
        list.putExtra(":settings:show_fragment_args", arguments);
        if (tryStart(launcher, list)) return Destination.ACCESSIBILITY;
        if (tryStart(launcher, new Intent(Settings.ACTION_SETTINGS))) return Destination.SETTINGS;
        return Destination.UNAVAILABLE;
    }

    static boolean openAppInfo(Context context, Launcher launcher) {
        return tryStart(launcher, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.getPackageName(), null)));
    }

    static boolean openNotificationAccess(Launcher launcher) {
        return tryStart(launcher, new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
    }

    static boolean openBatterySettings(Context context, Launcher launcher) {
        return tryStart(launcher, new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                || openAppInfo(context, launcher);
    }
    static boolean openPrivacySettings(Launcher launcher) {
        return tryStart(launcher, new Intent(Settings.ACTION_PRIVACY_SETTINGS))
                || tryStart(launcher, new Intent(Settings.ACTION_SETTINGS));
    }

    static boolean openVpnSettings(Launcher launcher) {
        return tryStart(launcher, new Intent(Settings.ACTION_VPN_SETTINGS))
                || tryStart(launcher, new Intent(Settings.ACTION_SETTINGS));
    }

    static Boolean backgroundRestricted(Context context) {
        if (Build.VERSION.SDK_INT < 28) return null;
        try {
            ActivityManager manager = context.getSystemService(ActivityManager.class);
            return manager == null ? null : manager.isBackgroundRestricted();
        } catch (SecurityException e) { return null; }
    }

    static Boolean batteryExempt(Context context) {
        try {
            PowerManager manager = context.getSystemService(PowerManager.class);
            return manager == null ? null : manager.isIgnoringBatteryOptimizations(context.getPackageName());
        } catch (SecurityException e) { return null; }
    }

    private static boolean tryStart(Launcher launcher, Intent intent) {
        try { launcher.start(intent); return true; }
        catch (ActivityNotFoundException | SecurityException e) { return false; }
    }

    static String family() {
        String brand = (Build.MANUFACTURER + " " + Build.BRAND).toLowerCase(Locale.ROOT);
        if (brand.matches(".*(oppo|oplus|oneplus|realme).*")) return "coloros";
        if (brand.matches(".*(xiaomi|redmi|poco).*")) return "xiaomi";
        if (brand.contains("honor")) return "honor";
        if (brand.matches(".*(vivo|iqoo).*")) return "vivo";
        if (brand.contains("meizu")) return "meizu";
        if (brand.contains("samsung")) return "samsung";
        if (brand.contains("huawei")) return "huawei";
        return "generic";
    }

    static String backgroundHint() {
        switch (family()) {
            case "xiaomi":
                return "在净屏的应用详情里查看「省电策略」。若经常断连，可选「无限制」，再在系统设置里搜索「后台自启动」或「自启动管理」。";
            case "coloros":
                return "在设置里搜索「应用耗电管理」，找到净屏，检查「允许后台活动」或「允许完全后台行为」以及应用自启动选项。";
            case "vivo":
                return "在设置里搜索「后台耗电管理」或「后台高耗电」，检查净屏是否允许后台运行。若仍断连，再查看应用权限里的自启动选项。";
            case "honor":
            case "huawei":
                return "在设置里搜索「应用启动管理」，找到净屏。若自动管理时经常断连，可切换为手动管理，检查「允许后台活动」和「允许自启动」。";
            case "samsung":
                return "在电池设置里查看「后台使用限制」。若净屏在休眠或深度休眠列表里，可将它移出，或加入「从不自动休眠的应用程序」。";
            default:
                return "在净屏应用详情里查看电池和后台运行设置，按需调整。入口名称因系统版本而异。";
        }
    }

    static boolean showColorOsNotificationHelp() {
        return Build.VERSION.SDK_INT >= 33 && family().equals("coloros");
    }

    static boolean needsNotificationPermission(Context context) {
        return Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED;
    }

    static String restrictedHelp() {
        String prompt = "如果系统明确提示「受限制的设置」或「系统已拒绝向此应用授予访问权限」，";
        if (family().equals("coloros")) return prompt
                + "请先确认安装包来源和你是否信任净屏。\n\nOPPO Find X8 Pro 的 ColorOS 16 系统帮助给出的路径为「应用详情 → 权限管理 → 右上角 ⋮ → 解除所有授权限制」。系统提示此操作不可撤销。解除后，返回无障碍设置手动开启净屏。\n\n其他版本请按本机系统帮助查看是否提供「允许受限制的设置」。若「权限管理」灰显或没有解除入口，请查看下方说明。";
        String base = prompt + "可打开下方应用详情，查看是否提供「允许受限制的设置」。只有你确认信任净屏后才允许。\n\n";
        if (family().equals("xiaomi")) return base
                + "在 MIUI / HyperOS 的应用信息中查看右上角菜单或「高级设置」。系统允许后，返回无障碍设置，在已安装或已下载的服务列表中选择净屏。";
        return base + "不同系统的入口和名称可能不同；有的位于右上角菜单，有的在「高级设置」，也可能完全不提供。未找到时请查看下面的「没有解除入口」。";
    }

    static JSONObject diagnostics(Context context) {
        JSONObject out = new JSONObject();
        try {
            out.put("accessibilityState", state(context).name());
            out.put("settingsFamily", family());
            out.put("serviceComponent", component(context).flattenToString());
            // An OFF service does not prove restricted settings or a dangerous-app verdict.
            out.put("restrictionStatus", "not_determined");
            out.put("notificationRuntimePermission", Build.VERSION.SDK_INT >= 33
                    ? !needsNotificationPermission(context) : JSONObject.NULL);
            Boolean restricted = backgroundRestricted(context), exempt = batteryExempt(context);
            out.put("backgroundRestricted", restricted == null ? JSONObject.NULL : restricted);
            out.put("batteryOptimizationExempt", exempt == null ? JSONObject.NULL : exempt);
            PowerManager power = context.getSystemService(PowerManager.class);
            out.put("powerSaveMode", power == null ? JSONObject.NULL : power.isPowerSaveMode());
            out.put("deviceIdleMode", power == null ? JSONObject.NULL : power.isDeviceIdleMode());
            out.put("lastAccessibilityEvent", reliabilityEvent(AccessibilityReliability.recentEvent(context)));
            long disconnectedAt = AccessibilityReliability.lastDisconnectionMillis(context);
            out.put("lastAccessibilityDisconnectionTimeMillis", disconnectedAt > 0 ? disconnectedAt : JSONObject.NULL);
            out.put("observedAccessibilityDisconnections", AccessibilityReliability.observedDisconnects(context));
            try { out.put("accessibilitySwitchEnabled", AccessibilityRecovery.configured(context)); }
            catch (SecurityException ignored) { out.put("accessibilitySwitchEnabled", JSONObject.NULL); }
            out.put("accessibilityServiceConnected", CleanerService.get() != null);
            if (AccessibilityRecovery.supported()) {
                out.put("recoveryStopReason", AccessibilityRecovery.stopReason(context).name());
                out.put("recoveryWaitingForWake", SkipKeepAliveService.waitingForWake());
                long wait = AccessibilityReliability.lastRecoveryWaitMillis(context);
                out.put("lastObservedRecoveryWaitMillis", wait >= 0 ? wait : JSONObject.NULL);
                String trigger = AccessibilityReliability.lastWatchResumeTrigger(context);
                out.put("lastWatchResumeTrigger", trigger.isEmpty() ? JSONObject.NULL : trigger);
                out.put("savedWatchResumeDisposition", AccessibilityRecovery.watching(context)
                        && !SkipKeepAliveService.recoveryRunning()
                        ? AccessibilityRecovery.resumeDisposition(context).name() : JSONObject.NULL);
                out.put("recoveryTimedChecksThisSession", SkipKeepAliveService.timedRecoveryChecks());
                out.put("recoveryNotificationAllowed", SkipKeepAliveService.notificationsAllowed(context));
                out.put("keepAliveRunning", SkipKeepAliveService.running());
                out.put("lastAccessibilityRecoveryEvent",
                        reliabilityEvent(AccessibilityReliability.recentRecovery(context)));
                out.put("accessibilityRecovery", SkipKeepAliveService.recoveryRunning()
                        ? SkipKeepAliveService.recoveryConnection().name()
                        : SkipKeepAliveService.recoveryFailed() ? "FAILED" : "STOPPED");
            }
            String installer;
            try {
                installer = Build.VERSION.SDK_INT >= 30
                        ? context.getPackageManager().getInstallSourceInfo(context.getPackageName()).getInstallingPackageName()
                        : context.getPackageManager().getInstallerPackageName(context.getPackageName());
            } catch (Exception e) { installer = null; }
            out.put("installingPackage", installer == null ? JSONObject.NULL : installer);
        } catch (JSONException e) { throw new IllegalStateException(e); }
        return out;
    }

    private static JSONObject reliabilityEvent(AccessibilityReliability.Event event) throws JSONException {
        return new JSONObject().put("kind", event.kind.name())
                .put("timeMillis", event.timeMillis > 0 ? event.timeMillis : JSONObject.NULL);
    }
}

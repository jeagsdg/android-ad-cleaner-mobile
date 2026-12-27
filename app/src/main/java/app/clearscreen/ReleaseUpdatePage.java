package app.clearscreen;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

final class ReleaseUpdatePage {
    // Old and newly created activities share one ordered queue, including initialization.
    // The idle thread expires. Only the archive transfer itself runs independently.
    private static final ThreadPoolExecutor IO = new ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(), job -> new Thread(job, "clearscreen-update-io"));
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private enum Action { READ, START, RETRY, SWITCH, CANCEL, INSTALL, SETTINGS }

    private final MainActivity screen;
    private final Worker worker;
    private ReleaseUpdates.Info release;
    private ReleaseApkDownload.Status displayedDownload;
    private TextView statusText;
    private Button primary, cancel;
    private boolean reading, acting, preparing;
    private long nextCheck;
    private volatile long requestId;

    static void runIo(Runnable operation) {
        IO.execute(operation);
    }

    ReleaseUpdatePage(MainActivity screen) {
        this.screen = screen;
        worker = new Worker(screen.getApplicationContext());
        if (screen.networkFilterAvailable()) runIo(worker::initialize);
    }

    boolean keepNotice(ReleaseUpdates.Info available) {
        if (release == null) return available == null;
        if (!release.sameNotice(available)) return false;
        // Use the most recently reachable mirror without rebuilding the page
        // or invalidating the user's open installation dialog.
        release = available;
        return true;
    }

    void render(ReleaseUpdates.Info available) {
        requestId++;
        reading = acting = preparing = false;
        displayedDownload = null;
        nextCheck = 0;
        release = available;
        screen.header("", "应用更新", "");
        LinearLayout controls = screen.card(screen.body);
        if (release == null) {
            screen.paragraph(controls, "暂无可下载的更新。");
            return;
        }

        controls.addView(screen.heading("净屏 " + release.versionName + " 可更新", 20, MainActivity.INK));
        screen.space(controls, 8);
        statusText = screen.text("", 16, MainActivity.MUTED);
        controls.addView(statusText);
        screen.space(controls, 12);
        View visit = screen.body;
        primary = screen.button("下载更新", true, () -> {
            if (visit == screen.body) onPrimary();
        });
        controls.addView(primary, new LinearLayout.LayoutParams(-1, -2));
        cancel = screen.button("取消下载", false, () -> {});
        cancel.setVisibility(View.GONE);
        LinearLayout.LayoutParams cancelLayout = new LinearLayout.LayoutParams(-1, -2);
        cancelLayout.topMargin = screen.dp(8);
        controls.addView(cancel, cancelLayout);
        refresh();

        if (!release.notes.isEmpty()) {
            LinearLayout details = screen.card(screen.body);
            details.addView(screen.heading("这次更新", 18, MainActivity.INK));
            screen.space(details, 8);
            details.addView(screen.text(release.notes, 16, MainActivity.INK));
        }
        LinearLayout fallback = screen.card(screen.body);
        screen.linkAction(fallback, "在浏览器下载备用 ZIP",
                () -> screen.openUpdateLink(ReleaseUpdates.archiveUri()));
        screen.paragraph(fallback, "下载后解压 dist/" + release.apkName() + "，再打开 APK 安装。");
        screen.linkAction(screen.card(screen.body), "在 GitHub 给净屏点 Star",
                () -> screen.openUpdateLink(ReleaseUpdates.repositoryUri()));
    }

    private static ReleaseApkDownload.State state(ReleaseUpdates.Info release, ReleaseApkDownload.Status status) {
        return status != null && status.versionCode == release.versionCode && status.versionName.equals(release.versionName)
                ? status.state : ReleaseApkDownload.State.IDLE;
    }

    void refresh() {
        if (release == null || reading || acting || !screen.isUpdatePageActive()
                || SystemClock.uptimeMillis() < nextCheck) return;
        submit(Action.READ, displayedDownload);
    }

    private void display(ReleaseApkDownload.Status status, boolean installRestricted) {
        displayedDownload = status;
        ReleaseApkDownload.State state = state(release, status);
        boolean newerDownload = status.versionCode > release.versionCode;
        String label, detail;
        switch (state) {
            case DOWNLOADING:
                label = "下载中";
                detail = status.progress < 0 ? "正在下载安装包…" : "已下载 " + status.progress + "%";
                break;
            case PAUSED:
                label = "下载已暂停";
                detail = "可以检查网络，也可以取消后重试。";
                break;
            case PAUSED_WAITING_TO_RETRY:
                label = "换个地址重试";
                detail = "下载暂时中断，可以等待系统重试，或换个地址。";
                break;
            case READY:
                label = preparing ? "正在校验…" : "安装更新";
                detail = installRestricted ? "设备设置禁止安装这次更新。安装包已保留。"
                        : "下载完成。请按手机提示安装。";
                break;
            case FAILED:
                label = "重新下载";
                detail = "下载安装包失败，重试时会换用其他地址。";
                break;
            default:
                label = "下载更新";
                detail = newerDownload ? "已有较新版本的下载。取消后可下载当前提供的版本。" : "更新会保留设置和记录。";
        }
        screen.updateText(primary, label);
        screen.updateText(statusText, detail);
        boolean inProgress = state == ReleaseApkDownload.State.DOWNLOADING || state == ReleaseApkDownload.State.PAUSED;
        primary.setEnabled(!preparing && !inProgress && !newerDownload && !installRestricted);
        boolean canCancel = newerDownload || inProgress || state == ReleaseApkDownload.State.PAUSED_WAITING_TO_RETRY;
        screen.updateText(cancel, newerDownload ? "取消较新下载" : "取消下载");
        cancel.setOnClickListener(canCancel ? view -> {
            if (displayedDownload == status) submit(Action.CANCEL, status);
        } : null);
        cancel.setVisibility(canCancel ? View.VISIBLE : View.GONE);
    }

    private void onPrimary() {
        if (release == null || acting || !primary.isEnabled()
                || displayedDownload != null && displayedDownload.versionCode > release.versionCode) return;
        switch (state(release, displayedDownload)) {
            case IDLE: submit(Action.START, displayedDownload); break;
            case FAILED: submit(Action.RETRY, displayedDownload); break;
            case PAUSED_WAITING_TO_RETRY: submit(Action.SWITCH, displayedDownload); break;
            case READY: submit(Action.INSTALL, displayedDownload); break;
            default: break;
        }
    }

    private void submit(Action action, ReleaseApkDownload.Status displayed) {
        if (acting || !screen.isUpdatePageActive()) return;
        long id = ++requestId;
        reading = action == Action.READ;
        acting = !reading;
        if (acting) {
            preparing = action == Action.INSTALL;
            if (preparing) display(displayed, false);
            primary.setEnabled(false);
            cancel.setEnabled(false);
        }
        // A committed download/cancel request survives navigation. A stale query, dialog or
        // installer must not be applied to a different page visit, even for the same version.
        worker.submit(new WeakReference<>(this), id, action, release, displayed);
    }

    private void complete(long id, Action action, Result result) {
        if (requestId != id) return;
        reading = acting = preparing = false;
        nextCheck = 0;
        if (!screen.isUpdatePageActive()) return;
        cancel.setEnabled(true);
        if (result.status == null) {
            nextCheck = SystemClock.uptimeMillis() + 5000;
            if (displayedDownload != null) display(displayedDownload, false);
            else primary.setEnabled(true);
        } else {
            display(result.status, result.restricted);
            switch (state(release, result.status)) {
                case DOWNLOADING: break;
                case PAUSED:
                case PAUSED_WAITING_TO_RETRY:
                    nextCheck = SystemClock.uptimeMillis() + 5000;
                    break;
                default: nextCheck = Long.MAX_VALUE;
            }
        }
        if (result.error != null) screen.toast(result.error);
        if (result.restricted || state(release, result.status) != ReleaseApkDownload.State.READY) return;
        if (result.authorize) {
            new AlertDialog.Builder(screen).setTitle("允许净屏安装更新")
                    .setMessage("打开「允许来自此来源的应用」，返回净屏后再点「安装更新」。")
                    .setPositiveButton("打开手机设置", (dialog, which) -> {
                        if (id == requestId) submit(Action.SETTINGS, result.status);
                    })
                    .setNegativeButton("稍后", null).show();
        } else if (result.intent != null) {
            try { screen.startActivity(result.intent); }
            catch (ActivityNotFoundException | SecurityException failure) {
                screen.toast(action == Action.SETTINGS ? "暂时无法打开安装设置" : "暂时无法打开系统安装页面");
            }
        }
    }

    private static final class Result {
        ReleaseApkDownload.Status status;
        boolean restricted, authorize;
        Intent intent;
        String error;
    }

    /** All fields and all download service calls are confined to IO. No activity is retained. */
    private static final class Worker {
        final Context app;
        private ReleaseApkDownload download;

        Worker(Context app) { this.app = app; }

        private ReleaseApkDownload client() {
            if (download == null) download = new ReleaseApkDownload(app);
            return download;
        }

        void initialize() {
            // Also clear the old task after an upgrade if the user never opens the update page.
            try { client(); }
            catch (RuntimeException ignored) { /* Retry on the next explicit visit. */ }
        }

        void submit(WeakReference<ReleaseUpdatePage> page, long id, Action action,
                    ReleaseUpdates.Info release, ReleaseApkDownload.Status displayed) {
            runIo(() -> {
                if (action == Action.READ && !current(page, id)) return;
                Result result = execute(action, release, displayed, page, id);
                MAIN.post(() -> {
                    ReleaseUpdatePage active = page.get();
                    if (active != null) active.complete(id, action, result);
                });
            });
        }

        private static boolean current(WeakReference<ReleaseUpdatePage> page, long id) {
            ReleaseUpdatePage owner = page.get();
            return owner != null && owner.requestId == id;
        }

        private Result execute(Action action, ReleaseUpdates.Info release, ReleaseApkDownload.Status displayed,
                               WeakReference<ReleaseUpdatePage> page, long request) {
            Result result = new Result();
            try {
                ReleaseApkDownload task = client();
                if (action == Action.CANCEL) task.cancel(displayed);
                else if (action == Action.SWITCH) task.retryPaused(release, displayed);
                else if (action != Action.READ) {
                    ReleaseApkDownload.Status latest = task.status();
                    boolean matches = displayed == null || latest.sameTask(displayed);
                    if (matches && latest.versionCode <= release.versionCode) {
                        ReleaseApkDownload.State state = state(release, latest);
                        if (action == Action.START && state == ReleaseApkDownload.State.IDLE) task.start(release);
                        else if (action == Action.RETRY && state == ReleaseApkDownload.State.FAILED) task.retry(release);
                        else if ((action == Action.INSTALL || action == Action.SETTINGS) && current(page, request)
                                && state == ReleaseApkDownload.State.READY && !task.isInstallRestricted()) {
                            if (action == Action.SETTINGS) result.intent = task.installationSettings();
                            else {
                                // A successful HTTP transfer can still be an error page. Check the
                                // exact task and APK before asking the user to authorize this source.
                                Intent verified = task.installIntent(displayed);
                                if (task.canInstall()) result.intent = verified;
                                else result.authorize = true;
                            }
                        }
                    }
                }
            } catch (IOException | RuntimeException failure) {
                switch (action) {
                    case READ: break;
                    case CANCEL: result.error = "暂时无法取消，请稍后重试"; break;
                    case INSTALL: result.error = "安装包校验未通过，请重新下载"; break;
                    case SETTINGS: result.error = "暂时无法打开安装设置"; break;
                    default: result.error = "暂时无法开始下载，请稍后重试";
                }
            }
            try {
                ReleaseApkDownload.Status status = client().status();
                result.restricted = state(release, status) == ReleaseApkDownload.State.READY && download.isInstallRestricted();
                if (!status.sameTask(displayed)) {
                    result.authorize = false;
                    result.intent = null;
                }
                result.status = status;
            } catch (RuntimeException ignored) { /* Reconcile unavailable system services on a later foreground tick. */ }
            return result;
        }
    }
}

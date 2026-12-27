package app.clearscreen;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import org.json.JSONArray;
import org.json.JSONObject;

/** Package-scoped help, capture consent, and a review step before any export. */
final class MissedAdReportPage {
    private final MainActivity screen;
    private final String pkg, label;
    private final MissedAdCapture capture = MissedAdCapture.LOCAL;

    MissedAdReportPage(MainActivity screen, String pkg, String label) {
        this.screen = screen;
        this.pkg = pkg;
        this.label = label;
    }

    void render() {
        capture.stop(pkg, true);
        screen.header("", "刚才没跳过", "");
        LinearLayout app=new LinearLayout(screen);
        app.setGravity(android.view.Gravity.CENTER_VERTICAL);
        app.addView(screen.bold(label,18,MainActivity.INK),new LinearLayout.LayoutParams(0,-2,1));
        android.widget.Button change=screen.button("换一个应用",false,()->screen.switchMissedApp(pkg));
        change.setTextSize(14);
        change.setBackground(screen.touchBackground(0,12,0x1516624c));
        app.addView(change);screen.body.addView(app);screen.space(screen.body,10);
        MissedAdCapture.Session session = capture.session(pkg);
        if (session != null) {
            showSession(session);
            if (!session.complete) return;
        }
        CleanerService service = CleanerService.get();
        String disconnect = recentDisconnect();
        PermissionAccess.State permission=PermissionAccess.state(screen);
        if (service == null||permission!=PermissionAccess.State.READY) {
            LinearLayout access = screen.card(screen.body);
            boolean switchOn = PermissionAccess.state(screen) == PermissionAccess.State.DISCONNECTED;
            access.addView(screen.bold(switchOn ? "开关已开启，服务未连接" : "无障碍服务未连接", 18, MainActivity.INK));
            screen.paragraph(access, disconnect.isEmpty() ? "先连接服务，再打开应用重现广告。" : disconnect);
            if (switchOn && AccessibilityRecovery.supported())
                screen.linkAction(access, "检查并重新连接", screen::openRecoveryPage);
            else screen.linkAction(access, "连接无障碍服务", screen::accessibility);
        } else if (service.busy) {
            screen.paragraph(screen.card(screen.body), "系统设置清理正在执行。结束后再重现广告。");
        } else if(screen.store.pausedFromWidget()||!screen.store.splashEnabled()&&!screen.store.popupEnabled()){
            LinearLayout settings=screen.card(screen.body);
            boolean paused=screen.store.pausedFromWidget();
            settings.addView(screen.bold(paused?"广告处理已暂停":"还没开启广告处理",18,MainActivity.INK));
            screen.space(settings,6);
            screen.paragraph(settings,paused?"恢复时会保留原来的选择。":screen.recommendedSummary());
            screen.action(settings,paused?"恢复广告处理":"一键开启",true,paused?screen::resumeSelected:screen::enableRecommended);
        } else if(screen.store.isSplashExcluded(pkg)){
            LinearLayout settings=screen.card(screen.body);
            settings.addView(screen.bold("这个应用已暂停",18,MainActivity.INK));
            screen.paragraph(settings,"在应用详情中关闭暂停开关，可以恢复之前的设置。");
            screen.action(settings,"查看此应用的设置",true,()->screen.showPage(MainActivity.APP_AD_DETAIL));
        } else {
            LinearLayout card=screen.card(screen.body);
            card.setBackground(screen.shape(screen.dark()?0xff1e4036:0xffe1f5ec,20));
            card.addView(screen.bold("这次可以怎么处理",17,MainActivity.INK));screen.space(card,7);
            String result=service.lastAdOutcome(pkg);
            if(!result.isEmpty())screen.paragraph(card,result);
            if(!disconnect.isEmpty())screen.paragraph(card,disconnect+" 目前已恢复连接。");
            RecognitionSettings model=new RecognitionSettings(screen);
            if(Build.VERSION.SDK_INT>=30&&!model.allowed(pkg)){
                screen.paragraph(card,"按钮画在图片或视频里？可以只为这个应用开启画面识别。");
                screen.action(card,"增强这个应用的识别",true,()->new RecognitionPage(screen).ask(pkg));
            }else if(allowed(MissedAdCapture.Mode.SPLASH)){
                screen.paragraph(card,"按钮没有文字？可以教净屏记住这一次的开屏出口。");
            }
            if(allowed(MissedAdCapture.Mode.SPLASH))TeachingPage.controls(screen,card,pkg);
            screen.linkAction(card,"进入应用选按钮",()->RulePicker.begin(screen,pkg));
        }
        LinearLayout help=screen.card(screen.body);
        help.addView(screen.bold("把漏跳情况反馈给作者",17,MainActivity.INK));
        screen.space(help,6);
        screen.paragraph(help,"不用再等广告出现。选择场景后先预览，自行决定是否复制或保存。");
        LaunchTarget reportTarget = new LaunchTarget(screen, pkg);
        screen.linkAction(help, "生成基本反馈", () -> new AlertDialog.Builder(screen).setTitle("遇到的是哪种广告？")
                .setItems(new String[]{MissedAdCapture.Mode.SPLASH.label, MissedAdCapture.Mode.POPUP.label}, (dialog, index) -> {
                    if (!reportTarget.current(screen)) return;
                    MissedAdCapture.Mode mode=MissedAdCapture.Mode.values()[index];
                    String context=recentDisconnect();
                    MissedAdCapture.basicLocal(reportTarget,screen.store.packageVersion(pkg),versionName(),mode,
                            status(mode)+(context.isEmpty()?"":"\n"+context));
                    screen.render();
                    MissedAdCapture.Session report=capture.session(pkg);
                    if(report!=null)preview(report);
                }).setNegativeButton("取消", null).show());
        screen.sectionTitle("重现广告或添加规则");
        showMode(MissedAdCapture.Mode.SPLASH, "打开应用时显示", service);
        showMode(MissedAdCapture.Mode.POPUP, "进入应用后出现，例如首页弹窗或内容里的广告", service);

        if(screen.networkFilterAvailable()) {
            LinearLayout draft=screen.card(screen.body);
            draft.addView(screen.bold("记得按钮写了什么？",18,MainActivity.INK));
            screen.paragraph(draft,"为"+label+"起草一条规则。生成前可以核对发送的文字。");
            screen.action(draft,"用 AI 起草规则",false,() -> screen.draftRuleForApp(pkg,""));
        }
    }

    private String recentDisconnect() {
        long time = AccessibilityReliability.lastDisconnectionMillis(screen);
        long age = System.currentTimeMillis() - time;
        if (time <= 0 || age < 0 || age >= MissedAdCapture.RETAIN_MS) return "";
        return android.text.format.DateFormat.getTimeFormat(screen).format(new java.util.Date(time))
                + " 净屏记录到无障碍服务断开。";
    }

    private void showMode(MissedAdCapture.Mode mode, String subtitle, CleanerService service) {
        LinearLayout card = screen.card(screen.body);
        card.addView(screen.bold(mode.label, 18, MainActivity.INK));
        screen.space(card, 6);
        screen.paragraph(card, subtitle + "\n" + status(mode));
        screen.linkAction(card,"为此场景新增规则",()->screen.addRuleForApp(pkg,mode.key,null));
        if (service != null && !service.busy && PermissionAccess.state(screen)==PermissionAccess.State.READY && allowed(mode))
            screen.linkAction(card, mode == MissedAdCapture.Mode.SPLASH ? "重现开屏广告" : "重现应用内广告", () -> consent(mode));
        else if (mode==MissedAdCapture.Mode.POPUP&&!screen.store.popupEnabled()
                &&!screen.store.splashExcluded().contains(pkg)&&!screen.store.skipExcluded(mode.key).contains(pkg))
            screen.linkAction(card,"开启应用内广告",screen::togglePopup);
        else if (!allowed(mode)) screen.linkAction(card, "检查此应用的处理设置",
                () -> screen.showPage(MainActivity.APP_AD_DETAIL));
    }

    private boolean allowed(MissedAdCapture.Mode mode) {
        return settingIssue(mode).isEmpty();
    }

    private String settingIssue(MissedAdCapture.Mode mode) {
        if (screen.store.splashExcluded().contains(pkg)) return "此应用已暂停广告处理。";
        if (screen.store.skipExcluded(mode.key).contains(pkg)) return "已停用此应用的" + mode.label + "处理。";
        boolean enabled = mode == MissedAdCapture.Mode.SPLASH ? screen.store.splashEnabled() : screen.store.popupEnabled();
        return enabled ? "" : "全局" + mode.label + "处理尚未开启。";
    }

    private String status(MissedAdCapture.Mode mode) {
        String issue = settingIssue(mode);
        if (!issue.isEmpty()) return issue;
        if (mode == MissedAdCapture.Mode.SPLASH) {
            String recent = SkipDiagnostics.LOCAL.recentResult(pkg, screen.store.packageVersion(pkg));
            if (!recent.isEmpty()) return "本次开屏诊断：" + recent + "。";
        }
        CleanerService live=CleanerService.get();
        String observed=live==null?"":live.lastAdOutcome(pkg,mode==MissedAdCapture.Mode.SPLASH);
        if(!observed.isEmpty())return observed;
        if (screen.store.keepsSkipDetails()) {
            try {
                JSONArray history = screen.store.read(mode.key + "-history");
                long now = System.currentTimeMillis();
                for (int i = 0; i < history.length(); i++) {
                    JSONObject entry = history.optJSONObject(i);
                    if (entry == null || !pkg.equals(entry.optString("package"))) continue;
                    long time = entry.optLong("time");
                    if (time <= 0 || now < time || now - time >= MissedAdCapture.RETAIN_MS) continue;
                    return entry.optBoolean("confirmed")
                            ? "最近 5 分钟有一次已确认关闭的记录，可能与你看到的广告不同。"
                            : "最近 5 分钟有一次处理记录，未确认广告已关闭。";
                }
            } catch (IllegalStateException ignored) { /* Do not give a result from unreadable history. */ }
        }
        return "这次没观察到广告。可以打开应用重现一次。";
    }

    private void consent(MissedAdCapture.Mode mode) {
        LaunchTarget target = new LaunchTarget(screen,pkg);
        LinearLayout content = screen.column();
        content.setPadding(screen.dp(24), screen.dp(8), screen.dp(24), screen.dp(8));
        screen.paragraph(content, (mode == MissedAdCapture.Mode.SPLASH
                ? "先退出目标应用。开始后打开它，等出现开屏广告，再直接切回净屏。"
                : "打开应用并走到出现广告的页面。广告出现后直接切回净屏，尽量不要先关闭它。")
                + "\n\n只观察这一个应用的一次使用，最多 90 秒。基本报告含应用版本和处理结果。"
                + "不会截屏或自动发送。勾选下方选项会临时保留控件树、资源 ID 和可识别的广告按钮文字；其他正文会隐去。报告在本机内存中保留 5 分钟。");
        CheckBox controls = new CheckBox(screen);
        controls.setText("记录脱敏页面样本，供检查控件和回放规则");
        controls.setMinHeight(screen.dp(48));
        content.addView(controls, new LinearLayout.LayoutParams(-1, -2));
        ScrollView scroll = new ScrollView(screen);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        new AlertDialog.Builder(screen).setTitle(mode.label + " · 采集一次").setView(scroll)
                .setPositiveButton(target.launch == null ? "开始采集" : "开始并打开", (d, w) -> {
                    CleanerService service = CleanerService.get();
                    if (service == null || service.busy || !allowed(mode)
                            || PermissionAccess.state(screen) != PermissionAccess.State.READY) { screen.render(); return; }
                    if (!target.current(screen)) return;
                    MissedAdCapture.startLocal(target, screen.store.packageVersion(pkg), versionName(), mode, controls.isChecked());
                    MissedAdCapture.Session active=capture.session(pkg);
                    if(active!=null)active.captureSettings("服务已连接 · "+mode.label+"已开启 · 目标应用未排除 · "
                            +"规则版本 "+catalogVersion());
                    if (target.launch != null) {
                        try { screen.startActivity(target.launch); return; }
                        catch (ActivityNotFoundException | SecurityException ignored) { }
                    }
                    screen.render();
                }).setNegativeButton("取消", null).show();
    }

    private String versionName() {
        try {
            String name = screen.getPackageManager().getPackageInfo(pkg, 0).versionName;
            if (name != null && name.matches("[0-9A-Za-z._+ -]{1,48}")) return name.trim();
        } catch (PackageManager.NameNotFoundException | SecurityException ignored) { }
        return "";
    }

    private void showSession(MissedAdCapture.Session session) {
        LinearLayout card = screen.card(screen.body);
        card.addView(screen.bold(session.complete ? "本机反馈报告" : "等待打开应用", 18, MainActivity.INK));
        screen.space(card, 8);
        if (!session.complete) {
            screen.paragraph(card, "从桌面或最近任务打开「" + label + "」。复现" + session.mode.label + "后切回这里。采集最多持续 90 秒。");
            screen.linkAction(card, "打开应用", () -> {
                CleanerService service = CleanerService.get();
                if (!valid(session)) return;
                if (service == null || !capture.authorize(pkg, screen.store, service)
                        || !session.target.current(screen)) {
                    capture.stop(pkg, false);
                    screen.render();
                    return;
                }
                screen.openInstalledApp(session.target.launch);
            });
            screen.linkAction(card, "停止采集", () -> { capture.stop(pkg, false); screen.render(); });
            return;
        }
        screen.paragraph(card, session.mode.label + " · " + session.outcome());
        card.addView(screen.text(session.reference, 14, MainActivity.MUTED));
        screen.space(card, 6);
        screen.action(card, "预览、复制或保存报告", true, () -> preview(session));
        screen.linkAction(card, "补充我看到的结果", () -> new AlertDialog.Builder(screen)
                .setTitle("这次实际发生了什么？")
                .setItems(new String[]{"广告自己结束了","我手动关闭了广告","净屏误点了普通页面"}, (d,i) -> {
                    AdSessions.Metric value=new AdSessions.Metric[]{AdSessions.Metric.NATURAL_REPORTED,
                            AdSessions.Metric.MANUAL_REPORTED,AdSessions.Metric.MISCLICK_REPORTED}[i];
                    if(valid(session)&&session.userOutcome(value)) {
                        screen.store.adSessionSink().record(value);
                        if(value==AdSessions.Metric.MISCLICK_REPORTED){
                            new ExitMemory(screen).forget(pkg);
                            new LearnedExit(screen).forget(pkg);
                            CleanerService live=CleanerService.get();
                            if(live!=null&&live.learning()!=null)live.learning().forget(pkg);
                        }
                        screen.toast("已添加到本机报告");
                    } else screen.toast("本次报告已记录结果或已失效");
                }).setNegativeButton("取消",null).show());
        if(session.sample!=null) screen.action(card,"打开样本实验室",false,() -> {
            if(valid(session)) SampleInspector.open(screen,session);
        });
        if(session.sample!=null) screen.linkAction(card,"从本次采集新增规则",()->{
            if(valid(session))RuleCanvas.show(screen,session.sample,session.mode.key,session);
        });
        screen.linkAction(card, "打开官方反馈与进度", () -> officialFeedback(session));
        screen.linkAction(card, "清除本机报告", () -> { capture.clear(pkg); screen.render(); });
    }

    private String catalogVersion(){
        RulePacks packs=RulePacks.cached(screen);
        if(packs==null)return "暂未载入";
        long version=packs.state().version;
        return version==0?"随包规则":"v"+version;
    }
    private void preview(MissedAdCapture.Session session) {
        if (!valid(session)) return;
        String report = session.report(screen.store.appVersion(), Build.VERSION.SDK_INT)
                + "\n设备："+Build.MANUFACTURER+" "+Build.MODEL
                + "\n查看报告时的服务："+PermissionAccess.title(PermissionAccess.state(screen))
                + "\n查看报告时的规则："+catalogVersion()
                + "\n查看报告时的处理设置："+(allowed(session.mode)?"已开启":settingIssue(session.mode));
        android.widget.EditText edited=new android.widget.EditText(screen);
        edited.setId(R.id.feedback_report_text);
        edited.setText(report);
        edited.setTextSize(15);
        edited.setGravity(android.view.Gravity.TOP);
        edited.setMaxLines(12);
        edited.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                |android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edited.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(16000)});
        AlertDialog dialog = new AlertDialog.Builder(screen).setTitle("反馈报告预览")
                .setView(edited)
                .setPositiveButton("复制", (d, w) -> {
                    if (valid(session)) screen.copyDiagnosticText("净屏广告反馈", edited.getText().toString());
                }).setNeutralButton("保存文件", (d, w) -> {
                    if (valid(session)) screen.saveDiagnosticFile(edited.getText().toString());
                }).setNegativeButton("关闭", null).create();
        Handler expiry = new Handler(Looper.getMainLooper());
        Runnable dismiss = () -> { dialog.dismiss(); valid(session); };
        dialog.setOnDismissListener(ignored -> expiry.removeCallbacks(dismiss));
        if(dialog.getWindow()!=null)dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dialog.show();
        expiry.postDelayed(dismiss, Math.max(0, session.started + MissedAdCapture.RETAIN_MS - SystemClock.elapsedRealtime()));
    }

    private void officialFeedback(MissedAdCapture.Session session) {
        if (!valid(session)) return;
        new AlertDialog.Builder(screen).setTitle("官方反馈与进度")
                .setMessage("这会用浏览器打开项目的公开问题区，不会附带报告。发帖时可自行贴上预览过的内容和编号 "
                        + session.reference + "，再按此编号查找回复和修复进度。请只发布你愿意公开的信息。")
                .setPositiveButton("打开问题区", (d, w) -> screen.openUpdateLink(
                        ReleaseUpdates.repositoryUri().buildUpon().appendPath("issues").build()))
                .setNegativeButton("取消", null).show();
    }

    private boolean valid(MissedAdCapture.Session session) {
        if (capture.session(pkg) == session) return true;
        screen.toast("报告已过期，可以重新生成");
        screen.render();
        return false;
    }
}

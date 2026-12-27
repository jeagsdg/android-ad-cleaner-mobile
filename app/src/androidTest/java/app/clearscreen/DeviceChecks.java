package app.clearscreen;

import android.app.Instrumentation;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.UiAutomation;
import android.content.*;
import android.os.*;
import android.service.notification.StatusBarNotification;
import android.view.accessibility.AccessibilityNodeInfo;
import org.json.*;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Real Android execution against a separate disposable fixture, never OEM evidence. */
public class DeviceChecks extends Instrumentation {
    private static final String FIXTURE_PACKAGE = "app.clearscreen.testfixture";
    private static final String HUYA_FIXTURE = "com.duowan.kiwi";
    private static final String DOUYU_FIXTURE = "air.tv.douyu.android";
    private static final String LIVE_RESULT = "直播广告关闭结果=";
    private static final String DOUYU_RESULT = "斗鱼关闭结果=";
    private static final String POPUP_PROMPT = "有新版本可用";
    private static final String POPUP_DISMISSED = "已关闭测试弹窗";
    int assertions=0;
    String suite="clean";
    void require(boolean ok,String message){assertions++;if(!ok)throw new AssertionError(message);}
    // A late control may only be found on the automatic second pass. The journal
    // records write order, while the scan keeps the original rule targets.
    private void verifyRoutedChange(JSONArray journal,JSONObject item,String target,
                                    String actual,boolean initial)throws Exception{
        require(target.equals(item.getString("label"))&&actual.equals(item.getString("matchedLabel"))
                &&"changed".equals(item.getString("status")),"route target and matched text: "+target);
        String id=item.getString("journalId");
        JSONObject entry=journal.getJSONObject(journal.length()-2);
        if(!id.equals(entry.getString("id")))entry=journal.getJSONObject(journal.length()-1);
        require(id.equals(entry.getString("id"))&&actual.equals(entry.getString("label"))
                &&"changed".equals(entry.getString("status")),"actual label saved for "+target);
        require(entry.getBoolean("before")==initial&&entry.getBoolean("after")!=initial,
                "original and desired value for "+target);
        Rule saved=new Rule(entry.getJSONObject("rule"));
        require("route-fixture".equals(saved.id)&&saved.routes.size()==1
                &&".RouteActivity".equals(saved.routes.get(0).activity),"restoration pins menu for "+target);
        JSONArray attempts=item.getJSONArray("attempts");
        int pass=item.getInt("attemptCount");
        require(pass==1?attempts.length()==3:pass==2&&attempts.length()>0&&attempts.length()<=3,
                "bounded route attempts for "+target);
        JSONObject last=attempts.getJSONObject(attempts.length()-1);
        require("matched".equals(last.getString("result"))&&saved.routes.get(0).key().equals(last.getString("routeKey")),
                "restore route matches the successful attempt for "+target);
    }
    @Override public void onCreate(Bundle args){super.onCreate(args);if(args!=null)suite=args.getString("suite","clean");start();}
    void await(CleanerService service)throws Exception{
        long deadline=SystemClock.uptimeMillis()+90_000;
        while(service.busy&&SystemClock.uptimeMillis()<deadline)Thread.sleep(100);
        require(!service.busy,"task timed out");
        // Starting the results activity and drawing its window are asynchronous on Android 15.
        deadline=SystemClock.uptimeMillis()+12_000;
        while(SystemClock.uptimeMillis()<deadline){
            AccessibilityNodeInfo root=service.getRootInActiveWindow();
            if(root!=null&&getTargetContext().getPackageName().equals(String.valueOf(root.getPackageName())))return;
            Thread.sleep(100);
        }
        AccessibilityNodeInfo current = service.getRootInActiveWindow();
        require(false,"results activity did not return to the foreground; progress=" + service.progress
                + "; root=" + (current == null ? "null" : current.getPackageName() + "/" + current.getWindowId())
                + "; scan=" + new Store(getTargetContext()).read("scan"));
    }
    private void useCleaner(CleanerService service, Runnable operation) throws Exception {
        Context context = getTargetContext();
        context.startActivity(new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        require(waitUntil(() -> {
            AccessibilityNodeInfo root = service.getRootInActiveWindow();
            return root != null && context.getPackageName().equals(String.valueOf(root.getPackageName()));
        }), "cleaning starts from the NetScreen window");
        operation.run();
    }
    @Override public void onStart(){Bundle result=new Bundle();try{
        if(suite.equals("dns-live-policy")){NetworkChecks.livePolicy(this);result.putString("stream","PASS: "+assertions+" live DNS policy assertions on Android "+Build.VERSION.RELEASE+"\n");finish(RESULT_OK,result);return;}
        if(suite.equals("network")){NetworkChecks.run(this);result.putString("stream","PASS: "+assertions+" network assertions on Android "+Build.VERSION.RELEASE+"\n");finish(RESULT_OK,result);return;}
        android.app.UiAutomation automation=getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        // Instrumentation restarts the target process: reconnect its service only in this disposable emulator.
        shell(automation,"settings put secure enabled_accessibility_services null");
        shell(automation,"settings put secure enabled_accessibility_services app.clearscreen/.CleanerService");
        shell(automation,"settings put secure accessibility_enabled 1");
        if (suite.equals("connection-check")) {
            LocalConnectionDeviceChecks.run(this, connectService());
            result.putString("stream", "PASS: " + assertions + " local connection assertions on Android "
                    + Build.VERSION.RELEASE + "; own test dialog only\n");
            finish(RESULT_OK, result);
            return;
        }
        if (suite.equals("local-rule-flow")) {
            localRuleFlow(connectService(), automation);
            result.putString("stream", "PASS: " + assertions + " local rule UI and fixture assertions on Android "
                    + Build.VERSION.RELEASE + "\n");
            finish(RESULT_OK, result);
            return;
        }
        if (suite.equals("ad-latency")) {
            String benchmark=adLatency(new Store(getTargetContext()),connectService());
            result.putString("stream",benchmark+"PASS: "+assertions+" ad-latency assertions on Android "
                    +Build.VERSION.RELEASE+"; synthetic ads only\n");
            finish(RESULT_OK,result);
            return;
        }
        if (suite.equals("countdown-ad")) {
            String report = countdownAdChecks(new Store(getTargetContext()), connectService());
            result.putString("stream", report + "PASS: " + assertions + " countdown-ad assertions on Android "
                    + Build.VERSION.RELEASE + "; isolated full-screen fixture only\n");
            finish(RESULT_OK, result);
            return;
        }
        if (suite.equals("huya-live")) {
            String report = huyaLiveChecks(new Store(getTargetContext()), connectService());
            result.putString("stream", report + "PASS: " + assertions + " huya-live assertions on Android "
                    + Build.VERSION.RELEASE + "; isolated package fixture only\n");
            finish(RESULT_OK, result);
            return;
        }
        if (suite.equals("douyu-layered")) {
            String report = douyuLayeredChecks(new Store(getTargetContext()), connectService());
            result.putString("stream", report + "PASS: " + assertions + " douyu-layered assertions on Android "
                    + Build.VERSION.RELEASE + "; isolated package fixture only\n");
            finish(RESULT_OK,result);
            return;
        }
        if (suite.equals("keepalive")) {
            keepAliveChecks(automation, connectService());
            result.putString("stream", "PASS: " + assertions + " keepalive assertions on Android "
                    + Build.VERSION.RELEASE + "; isolated emulator only\n");
            finish(RESULT_OK, result);
            return;
        }
        if (suite.equals("popup-generic")) {
            genericPopupChecks(new Store(getTargetContext()), connectService());
            result.putString("stream", "Fixture menu callback: 关闭此广告; plain controls stayed visible.\n"
                    + "PASS: " + assertions + " popup-generic assertions on Android "
                    + Build.VERSION.RELEASE + "; isolated fixture only\n");
            finish(RESULT_OK, result);
            return;
        }
        if (suite.equals("splash")) {
            splashChecks(new Store(getTargetContext()), connectService(), automation);
            result.putString("stream", "PASS: " + assertions + " splash assertions on Android "
                    + Build.VERSION.RELEASE + "; isolated fixture only\n");
            finish(RESULT_OK, result);
            return;
        }
        if (suite.equals("feedback-privacy")) {
            feedbackPrivacyChecks(automation, new Store(getTargetContext()), connectService());
            result.putString("stream", "PASS: " + assertions + " feedback/privacy assertions on Android "
                    + Build.VERSION.RELEASE + "; isolated fixture only\n");
            finish(RESULT_OK, result);
            return;
        }
        if (suite.equals("rule-preview")) {
            rulePreviewChecks(new Store(getTargetContext()), connectService());
            result.putString("stream", "PASS: " + assertions + " rule-preview assertions on Android "
                    + Build.VERSION.RELEASE + "; isolated fixture only\n");
            finish(RESULT_OK, result);
            return;
        }
        if (suite.equals("release20-features")) {
            release20Features(automation, connectService());
            result.putString("stream", "PASS: " + assertions + " 2.0 feature assertions on Android "
                    + Build.VERSION.RELEASE + "; isolated fixture only\n");
            finish(RESULT_OK, result);
            return;
        }
        if (suite.equals("release-ui")) {
            releaseUiChecks(connectService());
            result.putString("stream", "PASS: " + assertions + " release UI assertions on Android "
                    + Build.VERSION.RELEASE + "; synthetic release feed\n");
            finish(RESULT_OK, result);
            return;
        }
        if (suite.equals("popup") || suite.equals("popup-legacy")) {
            popupChecks(new Store(getTargetContext()), connectService(), suite.equals("popup-legacy"));
            result.putString("stream", "PASS: " + assertions + " " + suite + " assertions on Android "
                    + Build.VERSION.RELEASE + "; isolated fixture only\n");
            finish(RESULT_OK, result);
            return;
        }
        shell(automation,"cmd notification disallow_listener app.clearscreen/.ChannelObserver");
        shell(automation,"cmd notification allow_listener app.clearscreen/.ChannelObserver");
        shell(automation,"pm grant app.clearscreen.testfixture android.permission.POST_NOTIFICATIONS");
        CleanerService service=connectService();
        Store store=new Store(getTargetContext());store.save("scan",new JSONArray());store.save("journal",new JSONArray());store.save("channels",new JSONArray());
        Rule rule=new Rule(new JSONObject("{\"id\":\"test-only\",\"title\":\"隔离测试页面\",\"package\":\"app.clearscreen.testfixture\",\"activity\":\".FixtureActivity\",\"targets\":[\"个性化推荐\",\"限制广告跟踪\",\"应用更新通知\"]}"));
        UiDriver ui=new UiDriver(service,()->false);ui.open(rule);
        require(ui.find("个性化推荐").checked,"initial recommendation on");require(!ui.find("限制广告跟踪").checked,"initial protection off");
        useCleaner(service,()->service.clean(Collections.singletonList(rule)));await(service);
        JSONArray entries=store.read("journal");require(entries.length()==2,"only two ad-related changes recorded");
        require(entries.getJSONObject(0).getString("status").equals("changed"),"verified journal entry");
        ui.open(rule);require(!ui.find("个性化推荐").checked,"recommendation disabled after fresh launch");require(ui.find("限制广告跟踪").checked,"inverse protection enabled");require(ui.find("应用更新通知").checked,"service notification untouched");
        useCleaner(service,()->service.clean(Collections.singletonList(rule)));await(service);require(store.read("journal").length()==2,"idempotent second run");
        JSONObject firstChange=entries.getJSONObject(0), secondChange=entries.getJSONObject(1);
        useCleaner(service,()->service.restore(firstChange));await(service);ui.open(rule);require(ui.find("个性化推荐").checked,"restore original on");
        useCleaner(service,()->service.restore(secondChange));await(service);ui.open(rule);require(!ui.find("限制广告跟踪").checked,"restore original off");require(ui.find("应用更新通知").checked,"service survives restore");
        JSONObject confirmationJson=rule.json();confirmationJson.remove("routes");confirmationJson.put("activity",".ConfirmActivity");confirmationJson.put("targets",new JSONArray().put("个性化推荐"));Rule confirmation=new Rule(confirmationJson);
        useCleaner(service,()->service.clean(Collections.singletonList(confirmation)));await(service);JSONArray confirmed=store.read("journal");require(confirmed.length()==3,"confirmation change recorded");require(confirmed.getJSONObject(2).getString("status").equals("changed"),"known disable dialog confirmed and read back");
        ui.open(confirmation);require(!ui.find("个性化推荐").checked,"confirmed setting persisted");
        JSONObject confirmationChange=confirmed.getJSONObject(2);
        useCleaner(service,()->service.restore(confirmationChange));await(service);ui.open(confirmation);
        JSONObject restoredConfirmation=store.read("journal").optJSONObject(2);
        UiDriver.Found restoredControl=ui.find("个性化推荐");
        require(restoredControl!=null&&restoredControl.checked,"confirmed setting restored. Journal "
                +(restoredConfirmation==null?"missing":restoredConfirmation.optString("status")+" / "
                +restoredConfirmation.optString("message"))+". Service "+service.progress);
        ui.open(rule);require(ui.tap(Collections.singletonList("发送测试通知")),"post fixture notifications through visible button");
        long channelDeadline=System.currentTimeMillis()+10000;while(store.read("channels").length()==0&&System.currentTimeMillis()<channelDeadline)Thread.sleep(200);
        JSONArray channels=store.read("channels");require(channels.length()==1,"marketing detected, weather warning excluded");Rule channel=new Rule(channels.getJSONObject(0));require(channel.channelName.equals("活动优惠"),"correct marketing channel");
        useCleaner(service,()->service.clean(Collections.singletonList(channel)));await(service);JSONArray withChannel=store.read("journal");require(withChannel.length()==4,"channel change recorded");require(withChannel.getJSONObject(3).getString("status").equals("changed"),"channel change verified");
        JSONObject channelChange=withChannel.getJSONObject(3);
        ui.open(channel);require(!ui.find("允许通知").checked,"AOSP channel disabled");useCleaner(service,()->service.restore(channelChange));await(service);ui.open(channel);require(ui.find("允许通知").checked,"AOSP channel restored");
        require(!store.export().contains("测试通知正文不得进入净屏记录"),"notification body not persisted in export");
        Rule alternate=new Rule(new JSONObject("{\"id\":\"route-fixture\",\"title\":\"备用入口与同义名称\",\"package\":\"app.clearscreen.testfixture\",\"targets\":[\"个性化广告推荐\",\"限制广告跟踪\"],\"aliases\":{\"个性化广告推荐\":[\"个性化推荐\"]},\"routes\":[{\"activity\":\".PrivateSettingsActivity\"},{\"activity\":\".FixtureActivity\",\"anchors\":[\"不存在的页面标题\"]},{\"activity\":\".RouteActivity\",\"path\":[[\"广告设置\"]]}]}"));
        ui.open(alternate);require(ui.attempts().length()==3,"private direct entry and wrong page fallback to menu");require(ui.find("个性化广告推荐").checked,"route selection never toggles setting");
        useCleaner(service,()->service.clean(Collections.singletonList(alternate)));await(service);JSONArray routed=store.read("journal");require(routed.length()==6,"alias and inverse changes recorded through fallback");
        JSONArray scanned=store.read("scan");
        require(scanned.length()==2,"one scan result per routed target");
        verifyRoutedChange(routed,scanned.getJSONObject(0),"个性化广告推荐","个性化推荐",true);
        verifyRoutedChange(routed,scanned.getJSONObject(1),"限制广告跟踪","限制广告跟踪",false);
        List<JSONObject> toRestore=Arrays.asList(routed.getJSONObject(5),routed.getJSONObject(4));
        useCleaner(service,()->service.restoreAll(toRestore));await(service);ui.open(alternate);require(ui.find("个性化广告推荐").checked,"batch restore original recommendation");require(!ui.find("限制广告跟踪").checked,"batch restore inverse original");require(ui.find("应用更新通知").checked,"batch restore preserves service notification");
        useCleaner(service,()->{service.clean(Arrays.asList(alternate,rule));service.stop();});await(service);require(store.read("journal").length()==6,"immediate stop performs no writes");
        JSONArray stopped=store.read("scan");require(stopped.length()==5,"stopped run retains all untouched targets");boolean queued=false;for(int i=0;i<stopped.length();i++){JSONObject item=stopped.getJSONObject(i);if(item.getJSONObject("rule").optString("id").equals("test-only")&&item.optString("status").equals("queued"))queued=true;}require(queued,"unvisited rule remains queued for retry");
        boolean halted=false;try{new UiDriver(service,()->true).current(rule);}catch(UiDriver.Halt expected){halted=true;}require(halted,"cancellation prevents access");
        getTargetContext().startActivity(new Intent(getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));Thread.sleep(1000);
        halted=false;try{ui.current(rule);}catch(UiDriver.Halt expected){halted=true;}require(halted,"foreign foreground stops");
        Rule delayed=new Rule(new JSONObject("{\"id\":\"delayed-fixture\",\"title\":\"延迟加载\",\"package\":\"app.clearscreen.testfixture\",\"activity\":\".DelayedActivity\",\"targets\":[\"个性化推荐\"]}"));
        Rule consent=new Rule(new JSONObject("{\"id\":\"consent-fixture\",\"title\":\"需先确认协议\",\"package\":\"app.clearscreen.testfixture\",\"activity\":\".ConsentActivity\",\"targets\":[\"个性化推荐\"]}"));
        long began=SystemClock.elapsedRealtime();
        useCleaner(service,()->service.clean(Arrays.asList(consent,delayed)));
        await(service);
        long elapsed = SystemClock.elapsedRealtime() - began;
        JSONArray batch=store.read("scan");
        require(batch.length()==2,"both groups retain visible results");
        require(batch.getJSONObject(0).optString("status").equals("skipped")
                &&batch.getJSONObject(0).optString("message").contains("确认协议"),"consent was not accepted");
        require(batch.getJSONObject(1).optString("status").equals("changed"),
                "later group cleaned after consent blocker: "+batch.getJSONObject(1).optString("message"));
        require(elapsed >= 2300, "waited for delayed controls: " + elapsed + " ms");
        splashChecks(store,service,automation);
        result.putString("stream","PASS: "+assertions+" real-device assertions; Android "+Build.VERSION.RELEASE+"; isolated fixture only\n");finish(RESULT_OK,result);
    }catch(Throwable e){result.putString("stream","FAIL after "+assertions+" assertions: "+android.util.Log.getStackTraceString(e));finish(0,result);}}
    static final int RESULT_OK=-1;

    private CleanerService connectService() throws InterruptedException {
        long deadline = SystemClock.uptimeMillis() + 15_000;
        CleanerService service = CleanerService.get();
        while (service == null && SystemClock.uptimeMillis() < deadline) {
            Thread.sleep(200);
            service = CleanerService.get();
        }
        require(service != null, "accessibility service connected");
        return service;
    }

    private void keepAliveChecks(android.app.UiAutomation automation, CleanerService service) throws Exception {
        Context context = getTargetContext();
        Store store = new Store(context);
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        boolean wasKeepAliveEnabled = store.skipKeepAliveEnabled();
        boolean wasSplashEnabled = store.splashEnabled();
        try {
            runOnMainSync(() -> {
                store.setSkipKeepAliveEnabled(false);
                SkipKeepAliveService.sync(context);
            });
            require(waitUntil(() -> !SkipKeepAliveService.running() && keepAliveNotification(manager) == null),
                    "keepalive starts from stopped state");
            if (Build.VERSION.SDK_INT >= 33) {
                shell(automation, "pm grant app.clearscreen android.permission.POST_NOTIFICATIONS");
            }
            require(SkipKeepAliveService.notificationsAllowed(context), "notifications authorized in isolated emulator");
            MainActivity activity = (MainActivity) startActivitySync(new Intent(context, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitForIdleSync();
            require(waitUntil(() -> {
                AccessibilityNodeInfo root = service.getRootInActiveWindow();
                return root != null && context.getPackageName().equals(String.valueOf(root.getPackageName()));
            }), "MainActivity is the foreground window");

            runOnMainSync(() -> {
                store.setSplashEnabled(true);
                store.setSkipKeepAliveEnabled(true);
                SkipKeepAliveService.sync(activity);
            });
            waitUntil(() -> SkipKeepAliveService.running() && keepAliveNotification(manager) != null);
            require(SkipKeepAliveService.running(), "foreground keepalive service started");
            Notification notification = keepAliveNotification(manager);
            require(notification != null && (notification.flags & Notification.FLAG_ONGOING_EVENT) != 0,
                    "Android lists the ongoing keepalive notification");

            runOnMainSync(() -> {
                store.setSkipKeepAliveEnabled(false);
                SkipKeepAliveService.sync(activity);
            });
            waitUntil(() -> !SkipKeepAliveService.running() && keepAliveNotification(manager) == null);
            require(!SkipKeepAliveService.running(), "disabling stops foreground keepalive");
            require(keepAliveNotification(manager) == null, "disabling removes the active notification");
        } finally {
            runOnMainSync(() -> {
                store.setSplashEnabled(wasSplashEnabled);
                store.setSkipKeepAliveEnabled(wasKeepAliveEnabled);
                SkipKeepAliveService.sync(context);
            });
        }
    }

    private static Notification keepAliveNotification(NotificationManager manager) {
        for (StatusBarNotification active : manager.getActiveNotifications()) {
            Notification notification = active.getNotification();
            if ("skip-keep-alive".equals(notification.getChannelId())) return notification;
        }
        return null;
    }

    private static boolean waitUntil(BooleanSupplier condition) throws InterruptedException {
        long deadline = SystemClock.uptimeMillis() + 6_000;
        do {
            if (condition.getAsBoolean()) return true;
            Thread.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        return false;
    }

    private void popupChecks(Store store, CleanerService service, boolean legacy) throws Exception {
        boolean wasSplashEnabled = store.splashEnabled();
        boolean wasPopupEnabled = store.popupEnabled();
        boolean keptDetails = store.keepsSkipDetails();
        Set<String> originalExclusions = store.splashExcluded();
        List<CustomSkipRule> originalRules = store.customSkipRules();
        long popupCount = store.popupCount();
        long splashCount = store.splashCount();
        try {
            store.setKeepSkipDetails(true);
            store.setSplashEnabled(false);
            store.setPopupEnabled(false);
            store.setSplashExcluded(Collections.emptySet());
            if (legacy) {
                popupLegacyChecks(store, service, popupCount);
                return;
            }
            store.saveCustomSkipRules(Collections.singletonList(new CustomSkipRule(FIXTURE_PACKAGE, FIXTURE_PACKAGE + ".SplashActivity",
                    CustomSkipRule.POPUP, "", "以后再说", POPUP_PROMPT)));
            verifyPopupUnchanged(store, service, "popup", POPUP_PROMPT, popupCount, "popup disabled");

            store.setPopupEnabled(true);
            store.setSplashExcluded(Collections.singleton(FIXTURE_PACKAGE));
            verifyPopupUnchanged(store, service, "popup", POPUP_PROMPT, popupCount, "application excluded");

            Context context = getTargetContext();
            context.startActivity(new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            require(waitUntil(() -> {
                AccessibilityNodeInfo root = service.getRootInActiveWindow();
                return root != null && context.getPackageName().equals(String.valueOf(root.getPackageName()));
            }), "excluded popup left before clearing the exclusion");
            Thread.sleep(500);
            store.setSplashExcluded(Collections.emptySet());
            verifyPopupUnchanged(store, service, "popup-mismatch", "有新内容可用", popupCount, "prompt mismatch");
            verifyPopupUnchanged(store, service, "popup-sensitive", POPUP_PROMPT, popupCount, "sensitive dialog");

            launchPopup("popup-late");
            require(waitForFixtureText(service, POPUP_DISMISSED, 20_000), "late popup visibly dismissed");
            long deadline = SystemClock.uptimeMillis() + 4_000;
            while (store.popupCount() == popupCount && SystemClock.uptimeMillis() < deadline) Thread.sleep(100);
            require(store.popupCount() == popupCount + 1, "only one popup dismissal confirmed");
            JSONObject latest = store.read("popup-history").optJSONObject(0);
            require(latest != null && latest.optBoolean("confirmed")
                    && FIXTURE_PACKAGE.equals(latest.optString("package")), "popup confirmation recorded for fixture");
            require(store.splashCount() == splashCount, "popup dismissal does not affect splash statistics");
        } finally {
            store.setKeepSkipDetails(keptDetails);
            store.setPopupEnabled(false);
            store.saveCustomSkipRules(originalRules);
            store.setSplashExcluded(originalExclusions);
            store.setSplashEnabled(wasSplashEnabled);
            store.setPopupEnabled(wasPopupEnabled);
        }
    }

    private void popupLegacyChecks(Store store, CleanerService service, long popupCount) throws Exception {
        String source = "{\"unite_popup_rules\":true,\"delay_popup\":1000,\"click_way_popup\":1,"
                + "\"popup_rules\":[{\"id\":\"+正在&-版本\",\"action\":\"=正在检查版本\",\"times\":0},"
                + "{\"id\":\"+发现新版本\",\"action\":\"=以后再说\"}]}";
        LegacySkipImport.Result imported = LegacySkipImport.parse(source, FIXTURE_PACKAGE, Collections.singleton(FIXTURE_PACKAGE));
        require(imported.rules.size() == 2 && imported.skipped == 0, "legacy sequence imports both steps");
        store.saveCustomSkipRules(imported.rules);
        store.setPopupEnabled(true);

        String finalPrompt = "发现新版本 2.3";
        verifyPopupUnchanged(store, service, "popup-legacy-unprimed", finalPrompt, popupCount, "legacy first condition missing");

        launchPopup("popup-legacy");
        require(waitForFixtureText(service, "正在检查版本", 5_000), "legacy observation state visible");
        Thread.sleep(500);
        require(fixtureShows(service, "正在检查版本") && store.popupCount() == popupCount, "legacy zero-count step never clicks");
        require(waitForFixtureText(service, finalPrompt, 5_000), "legacy final condition visible");
        Thread.sleep(450);
        require(fixtureShows(service, finalPrompt), "legacy configured delay leaves the dialog briefly visible");
        require(waitForFixtureText(service, "已用手势关闭测试弹窗", 5_000), "legacy sequence dismissed by gesture");
        long deadline = SystemClock.uptimeMillis() + 4_000;
        while (store.popupCount() == popupCount && SystemClock.uptimeMillis() < deadline) Thread.sleep(100);
        require(store.popupCount() == popupCount + 1, "legacy sequence confirmed only the final action");
    }

    private void genericPopupChecks(Store store, CleanerService service) throws Exception {
        List<CustomSkipRule> rules = store.customSkipRules();
        Set<String> exclusions = store.splashExcluded();
        Set<String> popupExclusions = store.skipExcluded(CustomSkipRule.POPUP);
        boolean splash = store.splashEnabled(), popup = store.popupEnabled();
        long count = store.popupCount();
        try {
            store.setSplashEnabled(false);
            store.setPopupEnabled(true);
            store.setSplashExcluded(Collections.emptySet());
            store.setSkipExcluded(CustomSkipRule.POPUP, Collections.emptySet());
            store.saveCustomSkipRules(Collections.emptyList());
            verifyPopupUnchanged(store, service, "popup-generic-ordinary", "关闭", count, "ordinary close");
            verifyPopupUnchanged(store, service, "popup-generic-reward", "观看广告领取奖励", count, "reward");
            verifyPopupUnchanged(store, service, "popup-generic-sensitive", "请阅读隐私协议", count, "sensitive");
            launchPopup("popup-generic");
            require(waitForFixtureText(service, POPUP_DISMISSED, 5_000), "explicit close dismisses generic ad");
            long until = SystemClock.uptimeMillis() + 4_000;
            while (store.popupCount() == count && SystemClock.uptimeMillis() < until) Thread.sleep(100);
            require(store.popupCount() == count + 1, "generic ad confirmed once");

            long splashCount = store.splashCount();
            verifyPopupUnchanged(store, service, "popup-menu-plain", "跳过", count + 1, "plain menu");
            require(fixtureShows(service, "关闭") && fixtureShows(service, "取消"),
                    "plain menu close, skip and cancel remain untouched");
            launchPopup("popup-menu-ad");
            String action = waitForFixturePrefix(service, "菜单处理结果=", 6_000);
            require("关闭此广告".equals(action), "the ad menu runs its close callback only: " + action);
            require(waitUntil(() -> store.popupCount() >= count + 2)
                            && store.popupCount() == count + 2 && store.splashCount() == splashCount,
                    "the ad menu dismissal is confirmed once as a popup");

            launchPopup("popup-menu-two-step");
            String twoStep = waitForFixturePrefix(service, "两步菜单处理结果=", 8_000);
            require("关闭此广告".equals(twoStep) && !fixtureShows(service, "广告"),
                    "the badge opens the menu and only close removes the ad: " + twoStep);
            require(waitUntil(() -> store.popupCount() >= count + 3)
                            && store.popupCount() == count + 3 && store.splashCount() == splashCount,
                    "opening the ad menu adds no count; the confirmed close adds one popup");

            launchPopup("popup-menu-two-step-wrong-menu");
            require(waitForFixtureText(service, "已打开两步菜单", 8_000),
                    "the exact ad badge can open its initial menu");
            Thread.sleep(1_300);
            require(fixtureShows(service, "已打开两步菜单") && fixtureShows(service, "关闭")
                            && fixtureShows(service, "举报") && fixtureShows(service, "取消")
                            && store.popupCount() == count + 3,
                    "ambiguous close, report and cancel actions remain untouched");

            launchPopup("popup-menu-two-step-ordinary");
            require(waitForFixtureText(service, "选项", 5_000), "ordinary badge visible");
            Thread.sleep(1_300);
            require(fixtureShows(service, "隔离测试内容") && fixtureShows(service, "选项")
                            && !fixtureShows(service, "已打开两步菜单") && store.popupCount() == count + 3,
                    "the same icon without the ad label never opens a menu");
        } finally {
            store.setPopupEnabled(false);
            store.saveCustomSkipRules(rules);
            store.setSkipExcluded(CustomSkipRule.POPUP, popupExclusions);
            store.setSplashExcluded(exclusions);
            store.setSplashEnabled(splash);
            store.setPopupEnabled(popup);
        }
    }

    private String countdownAdChecks(Store store, CleanerService service) throws Exception {
        List<CustomSkipRule> rules = store.customSkipRules();
        Set<String> shared = store.splashExcluded();
        Set<String> splashExclusions = store.skipExcluded(CustomSkipRule.SPLASH);
        Set<String> popupExclusions = store.skipExcluded(CustomSkipRule.POPUP);
        boolean splash = store.splashEnabled(), popup = store.popupEnabled(), toast = store.skipToastEnabled();
        StringBuilder report = new StringBuilder();
        boolean passed = true;
        try {
            store.setSplashEnabled(true);
            store.setPopupEnabled(true);
            store.setSkipToastEnabled(false);
            store.setSplashExcluded(Collections.emptySet());
            store.setSkipExcluded(CustomSkipRule.SPLASH, Collections.emptySet());
            store.setSkipExcluded(CustomSkipRule.POPUP, Collections.emptySet());
            store.saveCustomSkipRules(Collections.emptyList());
            for (String scenario : Arrays.asList("startup-close", "late-close", "late-locked")) {
                report.append(scenario).append(' ');
                try {
                    verifyCountdownAd(store, service, !scenario.equals("startup-close"),
                            scenario.equals("late-locked"), report);
                } catch (AssertionError failure) {
                    passed = false;
                    report.append("FAIL: ").append(failure.getMessage()).append('\n');
                }
            }
        } finally {
            store.setSplashEnabled(false);
            store.setPopupEnabled(false);
            store.saveCustomSkipRules(rules);
            store.setSplashExcluded(shared);
            store.setSkipExcluded(CustomSkipRule.SPLASH, splashExclusions);
            store.setSkipExcluded(CustomSkipRule.POPUP, popupExclusions);
            store.setSkipToastEnabled(toast);
            store.setSplashEnabled(splash);
            store.setPopupEnabled(popup);
        }
        require(passed, report.toString());
        return report.toString();
    }

    private String huyaLiveChecks(Store store, CleanerService service) throws Exception {
        boolean splash = store.splashEnabled(), popup = store.popupEnabled();
        long previousPopup = store.popupCount(), previousSplash = store.splashCount();
        try {
            store.setSplashEnabled(true);
            store.setPopupEnabled(false);
            launchLiveFixture(service, "ad");
            require(waitUntil(() -> liveResult(service) != null), "Huya landscape live ad is visible");
            AccessibilityNodeInfo close = liveNode(service, "关闭", false);
            require(close != null && close.getText() == null && close.getContentDescription() != null
                            && !close.isClickable() && close.getParent() != null && !close.getParent().isClickable()
                            && close.getParent().getChildCount() == 3,
                    "close is a description-only leaf under the three-child nonclickable row");
            require(liveNode(service, "广告", false) != null && liveNode(service, "开通VIP免广告", false) != null,
                    "ad marker and separate VIP control are present");
            Thread.sleep(1_600);
            require("0,0,0,0,0,-1".equals(liveResult(service)) && store.popupCount() == previousPopup,
                    "splash-only mode does not touch the live ad or unrelated targets");

            // Leave the previous eligible ad before enabling popup handling.
            showNetScreen(service);
            require(store.popupCount() == previousPopup, "splash-only scene left without a popup action");
            store.setSplashEnabled(false);
            store.setPopupEnabled(true);
            openLiveFixture("outside-mark");
            require(waitUntil(() -> {
                AccessibilityNodeInfo badge=liveNode(service,"广告",false);
                AccessibilityNodeInfo title=liveNode(service,"主播优选",false);
                if(badge==null||title==null||liveResult(service)==null)return false;
                android.graphics.Rect ad=new android.graphics.Rect(),heading=new android.graphics.Rect();
                badge.getBoundsInScreen(ad);
                title.getBoundsInScreen(heading);
                // The heading is inset from the card edge by 75 design units.
                return !ad.isEmpty()&&!heading.isEmpty()&&ad.right<heading.left-heading.width()/5;
            }), "live panel with a marker outside it is visible");
            Thread.sleep(1_600);
            String outside = liveResult(service);
            require("0,0,0,0,0,-1".equals(outside),
                    "an unrelated ad marker cannot authorize a live-panel gesture: " + outside);
            require(store.popupCount() == previousPopup, "outside marker cannot count as a dismissal");

            launchLiveFixture(service, "ordinary");
            require(waitUntil(() -> liveResult(service)!=null && liveNode(service,"直播",false)!=null
                    && liveNode(service,"广告",false)==null), "unmarked live panel visible");
            Thread.sleep(1_600);
            require("0,0,0,0,0,-1".equals(liveResult(service)) && store.popupCount() == previousPopup,
                    "unmarked live panel and separate controls remain untouched");

            launchLiveFixture(service, "ad");
            require(waitUntil(() -> liveResult(service) != null), "final landscape ad result field is visible");
            require(waitUntil(() -> {
                String current = liveResult(service);
                return current != null && current.startsWith("1,");
            }), "explicit close receives the only coordinate tap: " + liveResult(service));
            String result = liveResult(service);
            require(result != null && result.startsWith("1,0,0,0,0,"),
                    "no accessibility click, card click, VIP click or player-close click: " + result);
            long elapsed = Long.parseLong(result.substring(result.lastIndexOf(',') + 1));
            require(elapsed >= 0 && elapsed < 13_000 && liveNode(service, "广告", false) == null
                            && liveNode(service, "隔离直播内容", false) != null,
                    "the available close works while the ad countdown remains, then normal live content remains visible");
            require(waitUntil(() -> store.popupCount() >= previousPopup + 1)
                            && store.popupCount() == previousPopup + 1 && store.splashCount() == previousSplash,
                    "only the confirmed in-use advertisement increments its count");
            Thread.sleep(500);
            require(result.equals(liveResult(service)) && store.popupCount() == previousPopup + 1,
                    "no follow-up click reaches the VIP entry or player exit");
            return "Live fixture close after " + elapsed + " ms. "
                    + "Coordinate close/accessibility close/card/VIP/player exit counts: " + result + "\n";
        } finally {
            store.setSplashEnabled(splash);
            store.setPopupEnabled(popup);
        }
    }

    private void launchLiveFixture(CleanerService service, String mode) throws InterruptedException {
        showNetScreen(service);
        openLiveFixture(mode);
    }

    private void openLiveFixture(String mode) {
        getTargetContext().startActivity(new Intent().setClassName(HUYA_FIXTURE, HUYA_FIXTURE + ".liveroom.ChannelPage")
                .putExtra("mode", mode).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    }

    private String douyuLayeredChecks(Store store, CleanerService service) throws InterruptedException {
        boolean splash = store.splashEnabled(), popup = store.popupEnabled();
        long previousPopup = store.popupCount(), previousSplash = store.splashCount();
        try {
            store.setSplashEnabled(false);
            store.setPopupEnabled(true);
            showNetScreen(service);
            getTargetContext().startActivity(new Intent().setClassName(DOUYU_FIXTURE,
                            "com.douyu.module.player.p.rambobase.RamboPlayerActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            require(waitUntil(() -> liveNode(service, DOUYU_FIXTURE, DOUYU_RESULT, true) != null),
                    "both independently dismissible ads are presented together");
            require(waitUntil(() -> {
                AccessibilityNodeInfo result = liveNode(service, DOUYU_FIXTURE, DOUYU_RESULT, true);
                return result != null && UiDriver.text(result).endsWith(",12");
            }), "banner closes first and the independent download card closes second");
            AccessibilityNodeInfo result = liveNode(service, DOUYU_FIXTURE, DOUYU_RESULT, true);
            require(result != null && UiDriver.text(result).equals(DOUYU_RESULT + "1,1,0,0,0,12"),
                    "one close per ad with no CTA, large-card or external control actions");
            require(liveNode(service, DOUYU_FIXTURE, "正常直播内容", false) != null
                            && liveNode(service, DOUYU_FIXTURE, "更多直播", false) != null
                            && liveNode(service, DOUYU_FIXTURE, "横幅广告", false) == null
                            && liveNode(service, DOUYU_FIXTURE, "下载广告", false) == null,
                    "both ad panels are gone and the ordinary live controls are still present");
            require(waitUntil(() -> store.popupCount() >= previousPopup + 2)
                            && store.popupCount() == previousPopup + 2 && store.splashCount() == previousSplash,
                    "two confirmed in-use ad closes and no splash dismissal are recorded");
            return "Douyu callback order: banner, download card. CTA / card / external clicks: 0 / 0 / 0.\n";
        } finally {
            store.setSplashEnabled(splash);
            store.setPopupEnabled(popup);
        }
    }

    private String liveResult(CleanerService service) {
        AccessibilityNodeInfo payload = liveNode(service, LIVE_RESULT, true);
        return payload == null ? null : UiDriver.text(payload).substring(LIVE_RESULT.length());
    }

    private AccessibilityNodeInfo liveNode(CleanerService service, String label, boolean prefix) {
        return liveNode(service, HUYA_FIXTURE, label, prefix);
    }

    private AccessibilityNodeInfo liveNode(CleanerService service, String pkg, String label, boolean prefix) {
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null || !pkg.equals(String.valueOf(root.getPackageName()))) return null;
        for (AccessibilityNodeInfo node : UiDriver.walk(root)) {
            String value = UiDriver.text(node);
            if (node.isVisibleToUser() && (prefix ? value.startsWith(label) : label.equals(value))) {
                if (!label.equals("关闭") || !node.isClickable()) return node;
            }
        }
        return null;
    }

    private void verifyCountdownAd(Store store, CleanerService service, boolean late, boolean locked,
                                   StringBuilder report) throws Exception {
        showNetScreen(service);
        Thread.sleep(300);
        long splashBefore = store.splashCount(), popupBefore = store.popupCount();
        getTargetContext().startActivity(new Intent().setClassName(FIXTURE_PACKAGE,
                        FIXTURE_PACKAGE + ".CountdownAdActivity")
                .putExtra("late", late).putExtra("locked", locked)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        if (late) require(waitForFixtureText(service, "隔离测试内容", 5_000), "host content visible first");
        if (locked) {
            require(waitForFixtureText(service, "15秒后可跳过", 17_000), "15-second countdown visible");
            AccessibilityNodeInfo countdown = fixtureNode(service, "15秒后可跳过");
            require(countdown != null && !countdown.isClickable(), "countdown has no click action");
            require(waitForFixtureText(service, "2秒后可跳过", 14_000), "ad remains near the end of countdown");
            require(fixtureNode(service, "跳过广告") == null && fixtureNode(service, "关闭广告") == null
                    && store.splashCount() == splashBefore && store.popupCount() == popupBefore,
                    "no enabled close or confirmed dismissal before unlock");
        }

        String payload = waitForFixturePrefix(service, "全屏广告关闭结果=", late && !locked ? 30_000 : 16_000);
        require(payload != null, "ad callback never ran");
        String[] fields = payload.split(",");
        require(fields.length == 4, "fixture reports foreground age, unlock, callback, and attempts");
        long age = Long.parseLong(fields[0]), ready = Long.parseLong(fields[1]);
        long dismissed = Long.parseLong(fields[2]), attempts = Long.parseLong(fields[3]);
        report.append("foreground=").append(age).append("ms, enabled=").append(ready)
                .append("ms, callback=").append(dismissed).append("ms, locked actions=").append(attempts).append('\n');
        require(late ? age >= 14_000 : age < 1_000, "ad appeared at the intended foreground age");
        require(locked ? ready >= 15_000 && dismissed >= ready && dismissed - ready < 5_000
                        : ready < 1_000 && dismissed >= ready && dismissed < 15_000,
                "callback follows the first enabled close and respects the countdown");
        require(attempts == 0, "no clicks or taps reached the countdown control");
        require(fixtureNode(service, "广告") == null, "ad removed from the fixture window");
        require(waitUntil(() -> store.popupCount() + store.splashCount() >= popupBefore + splashBefore + 1),
                "production service confirms the dismissal");
        require(late ? store.popupCount() == popupBefore + 1 && store.splashCount() == splashBefore
                        : store.popupCount() + store.splashCount() == popupBefore + splashBefore + 1,
                "exactly one dismissal counted in the expected scope");
    }

    private String adLatency(Store store,CleanerService service)throws Exception{
        final int repetitions=8;
        List<CustomSkipRule> rules=store.customSkipRules();
        Set<String> shared=store.splashExcluded();
        Set<String> splashExclusions=store.skipExcluded(CustomSkipRule.SPLASH);
        Set<String> popupExclusions=store.skipExcluded(CustomSkipRule.POPUP);
        boolean splash=store.splashEnabled(),popup=store.popupEnabled(),toast=store.skipToastEnabled();
        StringBuilder report=new StringBuilder("Synthetic device fixtures only; milliseconds from control creation to dismissal callback.\n");
        int failures=0;
        try{
            store.setSplashEnabled(true);
            store.setPopupEnabled(true);
            store.setSkipToastEnabled(false);
            store.setSplashExcluded(Collections.emptySet());
            store.setSkipExcluded(CustomSkipRule.SPLASH,Collections.emptySet());
            store.setSkipExcluded(CustomSkipRule.POPUP,Collections.emptySet());
            store.saveCustomSkipRules(Collections.emptyList());
            for(String mode:Arrays.asList("bench-splash","bench-splash-delayed","bench-popup")){
                List<Long> times=new ArrayList<>();
                for(int i=0;i<repetitions;i++){
                    getTargetContext().startActivity(new Intent(getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    long ready=SystemClock.uptimeMillis()+5000;
                    boolean foreground=false;
                    while(SystemClock.uptimeMillis()<ready){
                        AccessibilityNodeInfo root=service.getRootInActiveWindow();
                        if(root!=null&&getTargetContext().getPackageName().equals(String.valueOf(root.getPackageName()))){
                            foreground=true;
                            break;
                        }
                        Thread.sleep(50);
                    }
                    require(foreground,"main window visible before "+mode);
                    Thread.sleep(450);
                    long count=mode.equals("bench-popup")?store.popupCount():store.splashCount();
                    launchPopup(mode);
                    long millis=waitForAdResult(service,6000);
                    if(millis<0){failures++;continue;}
                    times.add(millis);
                    long verify=SystemClock.uptimeMillis()+2000;
                    while((mode.equals("bench-popup")?store.popupCount():store.splashCount())==count
                            &&SystemClock.uptimeMillis()<verify)Thread.sleep(50);
                }
                Collections.sort(times);
                report.append(mode).append(' ').append(times.size()).append('/').append(repetitions).append(" closed");
                if(!times.isEmpty())report.append(" p50=").append(percentile(times,50)).append(" p95=")
                        .append(percentile(times,95)).append(" samples=").append(times);
                report.append('\n');
            }
        }finally{
            store.setSplashEnabled(false);
            store.setPopupEnabled(false);
            store.saveCustomSkipRules(rules);
            store.setSplashExcluded(shared);
            store.setSkipExcluded(CustomSkipRule.SPLASH,splashExclusions);
            store.setSkipExcluded(CustomSkipRule.POPUP,popupExclusions);
            store.setSkipToastEnabled(toast);
            store.setSplashEnabled(splash);
            store.setPopupEnabled(popup);
        }
        require(failures==0,report.toString());
        return report.toString();
    }

    private long waitForAdResult(CleanerService service,long timeout)throws InterruptedException{
        String elapsed = waitForFixturePrefix(service, "关闭耗时毫秒=", timeout);
        return elapsed == null ? -1 : Long.parseLong(elapsed);
    }

    private static long percentile(List<Long> sorted,int percentage){
        return sorted.get((int)Math.ceil(sorted.size()*percentage/100.0)-1);
    }

    private void verifyPopupUnchanged(Store store, CleanerService service, String mode, String prompt,
                                      long popupCount, String scenario) throws InterruptedException {
        String history = store.read("popup-history").toString();
        launchPopup(mode);
        require(waitForFixtureText(service, prompt, 5_000), scenario + ": expected dialog visible");
        Thread.sleep(1_500);
        require(store.popupCount() == popupCount && store.read("popup-history").toString().equals(history),
                scenario + ": no dismissal attempted");
        require(waitForFixtureText(service, prompt, 2_000), scenario + ": dialog remains visible");
    }

    private void launchPopup(String mode) {
        getTargetContext().startActivity(new Intent().setClassName(FIXTURE_PACKAGE, FIXTURE_PACKAGE + ".SplashActivity")
                .putExtra("mode", mode).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    }

    private boolean waitForFixtureText(CleanerService service, String text, long timeout) throws InterruptedException {
        long deadline = SystemClock.uptimeMillis() + timeout;
        do {
            if (fixtureShows(service, text)) return true;
            Thread.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        return false;
    }

    private boolean fixtureShows(CleanerService service, String text) {
        return fixtureNode(service, text) != null;
    }

    private AccessibilityNodeInfo fixtureNode(CleanerService service, String text) {
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null || !FIXTURE_PACKAGE.equals(String.valueOf(root.getPackageName()))) return null;
        for (AccessibilityNodeInfo node : UiDriver.walk(root)) {
            if (node.isVisibleToUser() && text.equals(UiDriver.text(node))) return node;
        }
        return null;
    }

    private String waitForFixturePrefix(CleanerService service, String prefix, long timeout) throws InterruptedException {
        long deadline = SystemClock.uptimeMillis() + timeout;
        do {
            AccessibilityNodeInfo root = service.getRootInActiveWindow();
            if (root != null && FIXTURE_PACKAGE.equals(String.valueOf(root.getPackageName()))) {
                for (AccessibilityNodeInfo node : UiDriver.walk(root)) {
                    String label = UiDriver.text(node);
                    if (node.isVisibleToUser() && label.startsWith(prefix)) return label.substring(prefix.length());
                }
            }
            Thread.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        return null;
    }

    private void feedbackPrivacyChecks(UiAutomation automation, Store store, CleanerService service) throws Exception {
        Context context = getTargetContext();
        store.setSplashEnabled(true);
        store.setSplashExcluded(Collections.emptySet());
        store.setSkipExcluded(CustomSkipRule.SPLASH, Collections.emptySet());
        store.setKeepSkipDetails(false);
        store.setSkipToastEnabled(true);
        long before = store.splashCount();
        SkipDiagnostics.LOCAL.start(FIXTURE_PACKAGE, store.packageVersion(FIXTURE_PACKAGE));
        launchSplashFixture(service, "plain");
        require(waitForFixtureText(service, "跳过 5", 6_000), "ordinary skip control remains visible");
        require(waitUntil(() -> SkipDiagnostics.LOCAL.summary(true, true)
                .contains(SkipDiagnostics.Phase.AD_EVIDENCE_MISSING.label)),
                "missing ad evidence observed: " + SkipDiagnostics.LOCAL.summary(true, true));
        require(!feedbackVisible(automation) && store.splashCount() == before, "no badge or count on miss");

        launchSplashFixture(service, "ad");
        require(waitForFixtureText(service, "已进入测试内容", 7_000), "ad visibly closes");
        long until = SystemClock.uptimeMillis() + 3_000;
        boolean seen = false;
        while (!seen && SystemClock.uptimeMillis() < until) {
            seen = feedbackVisible(automation);
            if (!seen) Thread.sleep(50);
        }
        require(seen, "confirmation badge is visible");
        android.graphics.Bitmap screen = feedbackScreenshot(automation);
        if (screen != null) {
            java.io.File file = new java.io.File(context.getExternalFilesDir(null), "v09-feedback.png");
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
                screen.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
            }
            screen.recycle();
        }
        require(waitUntil(() -> store.splashCount() == before + 1), "cumulative count retained");
        require(store.read("splash-history").length() == 0, "no detailed history without opt-in");
        String report = SkipDiagnostics.LOCAL.summary(true, true);
        require(report.contains("确认跳过控件消失") && !report.contains("已进入测试内容"), "sanitized confirmed outcome");
        Thread.sleep(1_200);
        require(!feedbackVisible(automation), "badge removes itself");

        store.setSkipToastEnabled(false);
        launchSplashFixture(service, "ad");
        require(waitForFixtureText(service, "已进入测试内容", 7_000), "disabling feedback preserves skipping");
        require(waitUntil(() -> store.splashCount() == before + 2), "second skip confirmed");
        require(!feedbackVisible(automation), "user can disable the confirmation badge");
        SkipDiagnostics.LOCAL.clear();
        require(SkipDiagnostics.LOCAL.summary(true, true).isEmpty(), "diagnostic can be cleared");
        store.setSplashEnabled(false);
        store.setSkipToastEnabled(true);
    }

    private void rulePreviewChecks(Store store, CleanerService service) throws Exception {
        boolean splash = store.splashEnabled();
        Set<String> excluded = store.splashExcluded();
        Set<String> splashExcluded = store.skipExcluded(CustomSkipRule.SPLASH);
        long before = store.splashCount();
        try {
            store.setSplashEnabled(true);
            store.setSplashExcluded(Collections.emptySet());
            store.setSkipExcluded(CustomSkipRule.SPLASH, Collections.emptySet());
            CustomSkipRule draft = new CustomSkipRule(FIXTURE_PACKAGE, FIXTURE_PACKAGE + ".SplashActivity",
                    CustomSkipRule.SPLASH, "", "跳过 5", "");
            Context context = getTargetContext();
            context.startActivity(new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            require(waitUntil(() -> appNode(service, "开屏跳过") != null), "preview starts from NetScreen");
            java.util.concurrent.atomic.AtomicBoolean started = new java.util.concurrent.atomic.AtomicBoolean();
            require(waitUntil(() -> {
                runOnMainSync(() -> started.set(service.startRulePreview(Collections.singletonList(draft),
                        new LaunchTarget(service, draft.pkg))));
                return started.get();
            }), "preview starts on the service main thread after pending actions finish");
            launchSplashFixture(service, "ad");
            java.util.concurrent.atomic.AtomicReference<String> report = new java.util.concurrent.atomic.AtomicReference<>("");
            boolean matched = waitUntil(() -> {
                runOnMainSync(() -> report.set(RulePreview.LOCAL.summary(true)));
                return report.get().contains("规则匹配通过");
            });
            require(matched, "preview observes the actual target: " + report.get()
                    + "\nfixture button visible: " + fixtureShows(service, "跳过 5"));
            Thread.sleep(700);
            require(fixtureShows(service, "跳过 5") && store.splashCount() == before,
                    "preview leaves matched ad visible and counters unchanged");
            runOnMainSync(RulePreview.LOCAL::clear);
            launchSplashFixture(service, "ad");
            require(waitForFixtureText(service, "已进入测试内容", 7000),
                    "normal skipping resumes after leaving preview");
            require(waitUntil(() -> store.splashCount() == before + 1), "only actual close is counted");
        } finally {
            runOnMainSync(RulePreview.LOCAL::clear);
            store.setSplashEnabled(splash);
            store.setSplashExcluded(excluded);
            store.setSkipExcluded(CustomSkipRule.SPLASH, splashExcluded);
        }
    }

    private void launchSplashFixture(CleanerService service, String mode) throws Exception {
        showNetScreen(service);
        Thread.sleep(300);
        openSplashFixture(mode);
    }

    private void showNetScreen(CleanerService service) throws InterruptedException {
        Context context = getTargetContext();
        context.startActivity(new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        require(waitUntil(() -> {
            AccessibilityNodeInfo root = service.getRootInActiveWindow();
            return root != null && context.getPackageName().equals(String.valueOf(root.getPackageName()));
        }), "net screen active before launching fixture");
    }

    private void openSplashFixture(String mode) {
        getTargetContext().startActivity(new Intent().setClassName(FIXTURE_PACKAGE, FIXTURE_PACKAGE + ".SplashActivity")
                .putExtra("mode", mode).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    }

    private boolean feedbackVisible(UiAutomation automation) throws Exception {
        try (ParcelFileDescriptor.AutoCloseInputStream input =
                     new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(
                             "dumpsys window windows"))) {
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            for (int read; (read = input.read(chunk)) != -1;) bytes.write(chunk, 0, read);
            return new String(bytes.toByteArray(), java.nio.charset.StandardCharsets.UTF_8).contains("ClearScreenSkipFeedback");
        }
    }

    private android.graphics.Bitmap feedbackScreenshot(UiAutomation automation) {
        long deadline = SystemClock.uptimeMillis() + 700;
        while (SystemClock.uptimeMillis() < deadline) {
            android.graphics.Bitmap screen = automation.takeScreenshot();
            if (screen == null) break;
            // The fixture is pale green here. The pill's dark fill must be composited near the bottom.
            for (int y = screen.getHeight() * 84 / 100; y < screen.getHeight() * 97 / 100; y += 3) {
                for (int x = screen.getWidth() * 40 / 100; x < screen.getWidth() * 60 / 100; x += 3) {
                    int color = screen.getPixel(x, y);
                    if (android.graphics.Color.red(color) < 56 && android.graphics.Color.green(color) > 35
                            && android.graphics.Color.green(color) < 93 && android.graphics.Color.blue(color) < 75) {
                        return screen;
                    }
                }
            }
            screen.recycle();
        }
        return null;
    }

    private void releaseUiChecks(CleanerService service) throws Exception {
        Context context = getTargetContext();
        Store store = new Store(context);
        boolean full = context.getResources().getBoolean(R.bool.network_filter_available);
        require((context.checkSelfPermission(android.Manifest.permission.INTERNET)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) == full, "installed variant network permission");
        String packageName = context.getPackageName();
        SharedPreferences preferences = context.getSharedPreferences("local-ledger", Context.MODE_PRIVATE);
        String previous = preferences.getString("public-release-info", null);
        boolean hadDownloadSource = preferences.contains("public-release-download-via-api");
        boolean previousDownloadSource = preferences.getBoolean("public-release-download-via-api", false);
        String previousSource = preferences.getString("public-release-source", null);
        boolean hadUpdateChoice = preferences.contains("update-checks");
        boolean updateChoice = preferences.getBoolean("update-checks", false);
        boolean hadUpdateCheck = preferences.contains("last-update-success");
        long previousCheck = store.lastUpdateCheck();
        String testNotes = "只用于验证本地更新提示。";
        ReleaseUpdates.Info release = ReleaseUpdates.parse(new JSONObject().put("schema", 1)
                .put("versionCode", store.packageVersion(packageName) + 1)
                .put("versionName", "9.9.9").put("notes", testNotes).toString());
        try {
            preferences.edit().remove("update-checks").apply();
            require(store.updateChecksEnabled() == full, "automatic update default follows installed variant");
            store.noteUpdateCheck(System.currentTimeMillis()); // Keep the synthetic feed isolated from GitHub.
            store.cacheRelease(release);
            context.startActivity(new Intent(context, MainActivity.class).putExtra("tab", 0)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            require(waitUntil(() -> appNode(service, "开屏跳过") != null), "release home visible");
            require((appNode(service, "净屏 9.9.9 可更新") != null) == full, "newer feed notice only on full variant");
            if (full) {
                AccessibilityNodeInfo link = appNode(service, "查看更新");
                AccessibilityNodeInfo details = link == null ? null : SplashSkipper.clickable(link);
                require(details != null && details.performAction(AccessibilityNodeInfo.ACTION_CLICK), "tap update notice");
                require(waitUntil(() -> appNode(service, testNotes) != null), "version notes visible before download");
                require(waitUntil(() -> appNode(service, "下载更新") != null),
                        "download needs a separate action");
                require(findAfterScroll(service, "在浏览器下载备用 ZIP") != null,
                        "backup ZIP download is reachable on the update page");
                require(findAfterScroll(service, "在 GitHub 给净屏点 Star") != null,
                        "optional project support is reachable on the update page");
                AccessibilityNodeInfo later = appNode(service, "返回首页");
                require(later != null && later.performAction(AccessibilityNodeInfo.ACTION_CLICK), "dismiss version notes");
                require(waitUntil(() -> appNode(service, "开屏跳过") != null), "returned to home");
            }
            AccessibilityNodeInfo networkRow = findAfterScroll(service, "网络广告过滤");
            require((networkRow != null) == full, "network page only on full variant");
            if (full) {
                require(networkRow.performAction(AccessibilityNodeInfo.ACTION_CLICK), "open network feature");
                require(waitUntil(() -> appNode(service, "开启网络过滤") != null), "network controls visible");
            }
        } finally {
            SharedPreferences.Editor editor = preferences.edit();
            if (hadUpdateCheck) editor.putLong("last-update-success", previousCheck);
            else editor.remove("last-update-success");
            if (previous == null) editor.remove("public-release-info");
            else editor.putString("public-release-info", previous);
            if (hadDownloadSource) editor.putBoolean("public-release-download-via-api", previousDownloadSource);
            else editor.remove("public-release-download-via-api");
            if (previousSource == null) editor.remove("public-release-source");
            else editor.putString("public-release-source", previousSource);
            if (hadUpdateChoice) editor.putBoolean("update-checks", updateChoice);
            else editor.remove("update-checks");
            editor.apply();
        }
    }

    private void release20Features(UiAutomation automation, CleanerService service) throws Exception {
        Context app = getTargetContext();
        Store store = new Store(app);
        store.setUpdateChecksEnabled(false);
        Rule rule = new Rule(new JSONObject("{\"id\":\"preview-fixture\",\"title\":\"隔离测试设置\","
                + "\"package\":\"app.clearscreen.testfixture\",\"activity\":\".FixtureActivity\","
                + "\"targets\":[\"个性化推荐\",\"限制广告跟踪\",\"应用更新通知\"]}"));
        useCleaner(service, () -> service.previewClean(Collections.singletonList(rule)));
        await(service);
        SystemCleanPreview preview = service.systemPreview();
        require(preview != null && preview.entries.size() == 3, "read-only preview lists all three settings");
        require(preview.entries.get(0).before && !preview.entries.get(0).desired, "recommendation preview direction");
        require(!preview.entries.get(1).before && preview.entries.get(1).desired, "tracking restriction preview direction");
        require(!preview.entries.get(2).verified(), "protected application update setting excluded");
        require(store.read("journal").length() == 0, "no preview writes in journal");
        UiDriver ui = new UiDriver(service, () -> false);
        ui.open(rule);
        require(ui.find("个性化推荐").checked && !ui.find("限制广告跟踪").checked
                && ui.find("应用更新通知").checked, "preview did not change any switch");

        showTab(MainActivity.SYSTEM_CLEAN_PREVIEW);
        require(waitUntil(() -> appNode(service, "系统广告改动预览") != null), "preview screen opens");
        AccessibilityNodeInfo restriction = findAfterScroll(service, "关 → 开");
        require(restriction != null && restriction.isCheckable() && restriction.isChecked()
                && restriction.performAction(AccessibilityNodeInfo.ACTION_CLICK), "deselect tracking restriction");
        require(waitUntil(() -> {
            AccessibilityNodeInfo row = appNode(service, "关 → 开");
            return row != null && !row.isChecked();
        }), "tracking restriction checkbox changed to unselected");
        AccessibilityNodeInfo apply = findAfterScroll(service, "应用所选改动（1 项）");
        require(apply != null && apply.isEnabled(), "apply button displays selected count; UI: " + visibleLabels(service));
        saveScreenshot(automation, "release20-preview.png");
        tapAppNode(apply, "apply the remaining change");
        await(service);
        JSONArray journal = store.read("journal");
        require(journal.length() == 1 && journal.getJSONObject(0).optString("status").equals("changed"),
                "only the selected setting was changed and recorded");
        ui.open(rule);
        require(!ui.find("个性化推荐").checked && !ui.find("限制广告跟踪").checked
                && ui.find("应用更新通知").checked, "unselected and protected switches unchanged");
        useCleaner(service, () -> service.restore(journal.optJSONObject(0)));
        await(service);
        ui.open(rule);
        require(ui.find("个性化推荐").checked, "restore original recommendation switch");

        showTab(MainActivity.RULE_DIRECTORY);
        require(waitUntil(() -> appNode(service, "精选规则") != null), "directory opens");
        AccessibilityNodeInfo search = null;
        for (AccessibilityNodeInfo node : UiDriver.walk(service.getRootInActiveWindow())) {
            if (node.isVisibleToUser() && node.isEditable()) { search = node; break; }
        }
        require(search != null, "directory search reachable");
        Bundle query = new Bundle();
        query.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "com.okcam.ookcam");
        require(search.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, query), "type rule search");
        openReviewedEntry(service, automation, "已启用");
        require(waitUntil(() -> appNode(service, "com.okcam.ookcam") != null
                && appNode(service, "停用此规则") != null), "detail shows target package");
        require(appNode(service, "适配证据版本 3.0.41") != null, "tested app version is visible at the top");
        require(appNode(service, "打开规则来源") != null, "rule source is visible at the top");
        saveScreenshot(automation, "release20-catalog-detail.png");
        tapAppNode(appNode(service, "停用此规则"), "disable selected rule");
        require(waitUntil(() -> RulePacks.get(app).state().rules.stream().anyMatch(entry ->
                entry.packageName.equals("com.okcam.ookcam") && !entry.enabled)), "saved exact rule selection");
        openReviewedEntry(service, automation, "已停用");
        require(waitUntil(() -> appNode(service, "启用此规则") != null), "disabled rule detail opens");
        tapAppNode(appNode(service, "启用此规则"), "enable selected rule");
        require(waitUntil(() -> RulePacks.get(app).state().rules.stream().noneMatch(entry ->
                entry.packageName.equals("com.okcam.ookcam") && !entry.enabled)), "saved re-enable selection");
    }

    private void openReviewedEntry(CleanerService service, UiAutomation automation, String status) throws Exception {
        // Search replaces the result views. Saving a rule also posts a new render
        // after its stored state changes. Read the new row before clicking once.
        waitForIdleSync();
        automation.waitForIdle(220, 5_000);
        String name = "小鹰看看";
        long deadline = SystemClock.uptimeMillis() + 6_000;
        AccessibilityNodeInfo row = findAfterScroll(service, name);
        while (row == null || !row.isEnabled() || !row.isClickable()
                || !UiDriver.text(row).endsWith("3.0.41 · " + status)) {
            if (SystemClock.uptimeMillis() >= deadline) {
                throw new AssertionError("expected reviewed row " + status + ": " + visibleLabels(service));
            }
            Thread.sleep(100);
            row = appNode(service, name);
        }
        tapAppNode(row, "open reviewed entry " + status);
    }

    private void localRuleFlow(CleanerService service, UiAutomation automation) throws Exception {
        Store store = new Store(getTargetContext());
        List<CustomSkipRule> original = store.customSkipRules();
        boolean popup = store.popupEnabled();
        try {
            require(original.isEmpty(), "test guest starts with an empty local-rule list");
            store.setPopupEnabled(true);
            // Establish the activity before timing the two visible accessibility controls.
            startActivitySync(new Intent(getTargetContext(), MainActivity.class).putExtra("tab",0)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            waitForIdleSync();
            boolean homeVisible = waitUntil(() -> appNode(service, "刚才没跳过") != null
                    && appNode(service, "新增规则") != null);
            require(homeVisible, homeVisible ? "home content visible" : "home content missing, same service="
                    + (CleanerService.get()==service) + ", labels=" + visibleLabels(service));
            waitForIdleSync();
            Thread.sleep(140);
            saveScreenshot(automation, "local-rule-home.png");
            clickRuleControl(service, "新增规则");
            saveScreenshot(automation, "local-rule-form.png");
            clickRuleControl(service, "选择应用");
            putRuleField(service, "搜索应用名称或包名", FIXTURE_PACKAGE);
            clickRuleControl(service, "净屏测试夹具\n" + FIXTURE_PACKAGE);
            require(waitUntil(()->appNode(service,"应用　净屏测试夹具　·　更换")!=null),
                    "the selected row is the requested application");
            clickRuleControl(service, "使用中弹窗");
            putRuleField(service, "照着广告填写，如 跳过", "以后再说");
            putRuleField(service, "如 广告 或 限时推广", POPUP_PROMPT);
            clickRuleControl(service, "预览规则");
            require(store.customSkipRules().isEmpty(), "only previewed; no rule saved");
            saveScreenshot(automation, "local-rule-preview.png");
            clickRuleControl(service, "保存");
            require(waitUntil(() -> store.customSkipRules().size() == 1), "rule saved via confirmation");
            CustomSkipRule saved = store.customSkipRules().get(0);
            require(FIXTURE_PACKAGE.equals(saved.pkg) && CustomSkipRule.POPUP.equals(saved.mode)
                    && "以后再说".equals(saved.label) && POPUP_PROMPT.equals(saved.context) && !saved.paused,
                    "persisted rule has the selected app, scenario, label, context and enabled state");

            clickRuleControl(service, "启用此规则");
            require(waitUntil(() -> store.customSkipRules().get(0).paused), "rule paused from management");
            long before = store.popupCount();
            verifyPopupUnchanged(store, service, "popup", POPUP_PROMPT, before, "paused authored rule");
            returnToRuleList(service, automation);
            clickRuleControl(service, "启用此规则");
            require(waitUntil(() -> !store.customSkipRules().get(0).paused), "saved rule re-enabled");
            verifyPopupUnchanged(store, service, "popup-sensitive", POPUP_PROMPT, before,
                    "sensitive fixture remains when rule is enabled");
            returnToRuleList(service, automation);
            launchPopup("popup");
            require(waitForFixtureText(service, POPUP_DISMISSED, 12_000), "authored rule dismissed fixture popup");
            require(waitUntil(() -> store.popupCount() == before + 1), "one dismissal confirmed");
            returnToRuleList(service, automation);
            clickRuleControl(service, "编辑规则");
            clickRuleControl(service, "删除");
            require(store.customSkipRules().size() == 1, "deletion requires final confirmation");
            clickRuleControl(service, "删除");
            require(waitUntil(() -> store.customSkipRules().isEmpty()), "rule removed after confirmation");
        } finally {
            store.saveCustomSkipRules(original);
            store.setPopupEnabled(popup);
        }
    }

    private void returnToRuleList(CleanerService service, UiAutomation automation) throws Exception {
        showTab(MainActivity.CUSTOM_RULES);
        // A restored accessibility window can lead the app's input focus.
        // Observe both sides of the handoff before resolving touch coordinates.
        int[] settled = {0};
        require(waitUntil(() -> {
            AccessibilityNodeInfo title = appNode(service, "自定义规则");
            android.view.accessibility.AccessibilityWindowInfo window = title == null ? null : title.getWindow();
            if (window == null || !window.isActive() || !window.isFocused() || !hasFocusedAppWindow()) {
                settled[0] = 0;
                return false;
            }
            return ++settled[0] >= 2;
        }), "back in focused rule management");
        automation.waitForIdle(220, 5_000);
    }

    private boolean hasFocusedAppWindow() {
        if (Build.VERSION.SDK_INT < 29) return true;
        boolean[] focused = {false};
        runOnMainSync(() -> {
            for (android.view.View root : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                if (root.hasWindowFocus() && root.isShown() && root.isLaidOut() && !root.isLayoutRequested()) {
                    focused[0] = true;
                    break;
                }
            }
        });
        return focused[0];
    }

    private void clickRuleControl(CleanerService service, String label) throws Exception {
        require(waitUntil(() -> {
            AccessibilityNodeInfo root = service.getRootInActiveWindow();
            return root != null && getTargetContext().getPackageName().equals(String.valueOf(root.getPackageName()));
        }), "rule screen visible before " + label);
        android.graphics.Rect bounds = new android.graphics.Rect();
        if(label.contains("\n")){
            // Filtering replaces the list rows. Wait for two reads of the same
            // on-screen result at the same position, then exercise the touch path.
            bounds.setEmpty();
            require(waitUntil(()->{
                AccessibilityNodeInfo current=appNode(service,label);
                if(current==null||!current.isEnabled()||!current.isClickable()
                        ||!getTargetContext().getPackageName().equals(String.valueOf(current.getPackageName()))){
                    bounds.setEmpty();
                    return false;
                }
                android.graphics.Rect next=new android.graphics.Rect();
                current.getBoundsInScreen(next);
                boolean stable=!next.isEmpty()&&next.equals(bounds);
                bounds.set(next);
                return stable;
            }),"filtered application row settled");
        }else{
            AccessibilityNodeInfo node=findAfterScroll(service,label);
            require(node!=null && node.isVisibleToUser()
                    && getTargetContext().getPackageName().equals(String.valueOf(node.getPackageName())),
                    "visible own-app control "+label+" (visible: "+visibleLabels(service)+")");
            node.getBoundsInScreen(bounds);
        }
        require(!bounds.isEmpty(), "control has touchable bounds: "+label);
        // Exercise the user's normal touch route, including ListView.onItemClick.
        long down = SystemClock.uptimeMillis();
        for (int action : new int[]{android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP}) {
            android.view.MotionEvent touch = android.view.MotionEvent.obtain(down, SystemClock.uptimeMillis(),
                    action, bounds.exactCenterX(), bounds.exactCenterY(), 0);
            touch.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            try { sendPointerSync(touch); } finally { touch.recycle(); }
        }
        waitForIdleSync();
        Thread.sleep(220);
    }

    private void putRuleField(CleanerService service, String hint, String value) throws Exception {
        boolean changed = waitUntil(() -> {
            AccessibilityNodeInfo root = service.getRootInActiveWindow();
            if (root == null || !getTargetContext().getPackageName().equals(String.valueOf(root.getPackageName()))) return false;
            for (AccessibilityNodeInfo node : UiDriver.walk(root)) {
                if (!node.isEditable() || !node.isVisibleToUser()) continue;
                boolean matches = hint.contentEquals(String.valueOf(node.getText()))
                        || (Build.VERSION.SDK_INT >= 26 && hint.contentEquals(String.valueOf(node.getHintText())));
                if (!matches) continue;
                Bundle args = new Bundle();
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
                return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            }
            return false;
        });
        require(changed, "entered " + hint);
        waitForIdleSync();
    }

    private void showTab(int tab) {
        Context app = getTargetContext();
        app.startActivity(new Intent(app, MainActivity.class).putExtra("tab", tab)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    private void tapAppNode(AccessibilityNodeInfo node, String message) {
        AccessibilityNodeInfo button = node == null ? null : SplashSkipper.clickable(node);
        require(button != null && button.performAction(AccessibilityNodeInfo.ACTION_CLICK), message);
    }

    private String visibleLabels(CleanerService service) {
        List<String> labels = new ArrayList<>();
        for (AccessibilityNodeInfo node : UiDriver.walk(service.getRootInActiveWindow())) {
            String label = UiDriver.text(node);
            if (node.isVisibleToUser() && !label.isEmpty()) labels.add(label);
        }
        return labels.toString();
    }

    private void saveScreenshot(UiAutomation automation, String name) throws java.io.IOException {
        android.graphics.Bitmap screen = automation.takeScreenshot();
        require(screen != null, "captured " + name);
        try (java.io.FileOutputStream output = new java.io.FileOutputStream(
                new java.io.File(getTargetContext().getExternalFilesDir(null), name))) {
            require(screen.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output), "saved " + name);
        } finally {
            screen.recycle();
        }
    }

    private AccessibilityNodeInfo appNode(CleanerService service, String text) {
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null || !getTargetContext().getPackageName().contentEquals(
                root.getPackageName() == null ? "" : root.getPackageName())) return null;
        for (AccessibilityNodeInfo node : UiDriver.walk(root)) {
            if (!node.isVisibleToUser()) continue;
            String label = UiDriver.text(node);
            if (text.equalsIgnoreCase(label) || label.startsWith(text + "，")) return node;
        }
        return null;
    }

    private AccessibilityNodeInfo findAfterScroll(CleanerService service, String text) throws InterruptedException {
        for (int page = 0; page < 6; page++) {
            AccessibilityNodeInfo found = appNode(service, text);
            if (found != null) return found;
            AccessibilityNodeInfo root = service.getRootInActiveWindow();
            if (root == null || !getTargetContext().getPackageName().equals(String.valueOf(root.getPackageName())))
                return null;
            boolean moved = false;
            for (AccessibilityNodeInfo node : UiDriver.walk(root)) {
                if (node.isVisibleToUser() && node.isScrollable()
                        && node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                    moved = true;
                    break;
                }
            }
            if (!moved) break;
            Thread.sleep(180);
        }
        return null;
    }

    void splashChecks(Store store,CleanerService service,UiAutomation automation)throws Exception{
        store.setSplashEnabled(true);store.setSplashExcluded(Collections.emptySet());long count=store.splashCount();
        long expected=count;
        String appPackage = getTargetContext().getPackageName();
        for(String mode:new String[]{"plain","consent","editable","ad","sdk","multilingual"}){
            boolean returningFromFixture = !mode.equals("plain");
            boolean shouldDismiss = mode.equals("ad") || mode.equals("sdk") || mode.equals("multilingual");
            try {
                if (returningFromFixture) runOnMainSync(() -> SkipDiagnostics.LOCAL.start(appPackage, -1));
                showNetScreen(service);
                if (!returningFromFixture) {
                    // After cleaning, the results root can already be readable while
                    // the fixture still owns focus. Let that handoff finish first.
                    require(waitUntil(() -> {
                        AccessibilityNodeInfo root = service.getRootInActiveWindow();
                        if (root == null || !appPackage.contentEquals(String.valueOf(root.getPackageName()))) return false;
                        android.view.accessibility.AccessibilityWindowInfo window = root.getWindow();
                        return window != null && window.isActive() && window.isFocused();
                    }), "focused NetScreen before the first fixture");
                    automation.waitForIdle(220, 5_000);
                } else {
                    // A visible root can precede the service's acceptance of a new visit.
                    require(waitUntil(() -> SkipDiagnostics.LOCAL.summary(true, true)
                                    .startsWith("净屏开屏诊断\n" + SkipDiagnostics.Phase.EXCLUDED.label)),
                            "service accepted NetScreen before " + mode + ": "
                                    + SkipDiagnostics.LOCAL.summary(true, true));
                }
                runOnMainSync(() -> SkipDiagnostics.LOCAL.start(FIXTURE_PACKAGE, store.packageVersion(FIXTURE_PACKAGE)));
                openSplashFixture(mode);
                if (!shouldDismiss) {
                    require(waitForFixtureText(service, "跳过 5", 6000), "fixture displayed for " + mode);
                    require(waitUntil(() -> SkipDiagnostics.LOCAL.summary(true, true).contains("\n观察开始 ")),
                            "service observed the " + mode + " fixture before asserting it stays visible: "
                                    + SkipDiagnostics.LOCAL.summary(true, true));
                }
                boolean dismissed=waitForFixtureText(service,"已进入测试内容",shouldDismiss?7000:2400);
                require(shouldDismiss==dismissed,"splash mode "+mode+" guarded correctly"
                        + (shouldDismiss==dismissed ? "" : "\n" + SkipDiagnostics.LOCAL.summary(true, true)));
                if(shouldDismiss){
                    expected++;
                    long confirmation=SystemClock.uptimeMillis()+4000;
                    while(store.splashCount()<expected&&SystemClock.uptimeMillis()<confirmation)Thread.sleep(100);
                    require(store.splashCount()==expected,"splash confirmed before leaving "+mode
                            + (store.splashCount()==expected ? "" : "\n" + SkipDiagnostics.LOCAL.summary(true, true)));
                }
            } finally {
                runOnMainSync(SkipDiagnostics.LOCAL::clear);
            }
        }
        require(store.splashCount()==count+3,"only confirmed ad skips counted");
        store.setSplashExcluded(Collections.singleton(FIXTURE_PACKAGE));
        launchSplashFixture(service, "ad");
        require(waitForFixtureText(service, "跳过 5", 6000), "excluded fixture displayed");
        Thread.sleep(1800);
        require(fixtureShows(service, "跳过 5") && store.splashCount() == count + 3,
                "excluded application not clicked");
        store.setSplashEnabled(false);
        store.setSplashExcluded(Collections.emptySet());
    }
    void shell(android.app.UiAutomation a,String command)throws Exception{try(ParcelFileDescriptor fd=a.executeShellCommand(command);java.io.FileInputStream in=new java.io.FileInputStream(fd.getFileDescriptor())){byte[] b=new byte[1024];while(in.read(b)!=-1){}}}
}

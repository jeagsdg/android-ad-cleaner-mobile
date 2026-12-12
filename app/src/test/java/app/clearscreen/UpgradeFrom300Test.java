package app.clearscreen;

import android.Manifest;
import android.app.Application;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.provider.Settings;
import android.util.Base64;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowBuild;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** Synthetic preferences written with the frozen 3.0.0 (27) Store, CommunityRules, FilterStore,
 * AccessibilityRecovery and RulePacks, including a real v6 CRP1 snapshot. Never regenerate
 * the disabled keys with the current serializer. Permission answers are not OS grants. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=34)
public class UpgradeFrom300Test {
    private static final String SOURCE = "https://example.invalid/public.json";
    private Application app;
    private Store store;
    private JSONObject snapshot;

    private SharedPreferences prefs(String file) {
        return app.getSharedPreferences(file, 0);
    }

    @Before public void seedOldData() throws Exception {
        app = RuntimeEnvironment.getApplication();
        ShadowBuild.setManufacturer("Xiaomi");
        ShadowBuild.setBrand("Redmi");
        snapshot = load(app,"/preferences-300.json","3.0.0");
        store = new Store(app);
    }

    static JSONObject load(Application app,String path,String release) throws Exception {
        JSONObject snapshot;
        try (InputStream input = UpgradeFrom300Test.class.getResourceAsStream(path)) {
            snapshot = new JSONObject(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
        assertEquals(release, snapshot.getString("source"));
        for (Iterator<String> files = snapshot.keys(); files.hasNext();) {
            String name = files.next();
            JSONObject entries = snapshot.optJSONObject(name);
            if (entries == null) continue;
            SharedPreferences.Editor editor = app.getSharedPreferences(name,0).edit().clear();
            for (Iterator<String> fields = entries.keys(); fields.hasNext();) {
                String key = fields.next();
                JSONArray row = entries.getJSONArray(key);
                switch (row.getString(0)) {
                    case "String": editor.putString(key,row.getString(1)); break;
                    case "StringSet": editor.putStringSet(key,new java.util.HashSet<>(Rule.strings(row.getJSONArray(1)))); break;
                    case "Integer": editor.putInt(key,row.getInt(1)); break;
                    case "Long": editor.putLong(key,row.getLong(1)); break;
                    case "Boolean": editor.putBoolean(key,row.getBoolean(1)); break;
                    default: fail("Unexpected preference type in " + release + " for " + key);
                }
            }
            assertTrue(editor.commit());
        }
        return snapshot;
    }

    @Test public void localPauseAndWholeSequencePauseSurviveReopenAndAnEnabledDuplicateFeed() {
        List<CustomSkipRule> rules = store.customSkipRules();
        assertEquals(4,rules.size());
        assertEquals("跳过广告",store.activeRules("example.reader").get(0).label);
        assertTrue(rules.get(1).paused);
        assertTrue(store.activeRules("example.stopped").isEmpty());
        assertTrue(store.activeRules("example.chain").isEmpty());
        store.setLocalRulePaused(rules.get(2),false);
        List<CustomSkipRule> chain = new Store(app).activeRules("example.chain");
        assertEquals(2,chain.size());
        assertEquals(0,chain.get(0).times);
        assertEquals(1,chain.get(1).sequenceIndex);
        assertEquals(120,chain.get(1).delayMs);
        assertEquals(2,chain.get(1).searches);
        store.setLocalRulePaused(store.customSkipRules().get(3),true);
        assertTrue(new Store(app).activeRules("example.chain").isEmpty());
        assertTrue(new Store(app).activeRules("example.stopped").isEmpty());
    }

    @Test public void gkdDisabledKeyScopeAndSourceRollbackRemainIndependentOfLocalRules() throws Exception {
        JSONObject all = CommunityRules.all(app);
        JSONObject current = all.getJSONObject(SOURCE);
        assertEquals(701,current.getInt("id"));
        assertEquals(2,current.getInt("version"));
        assertEquals(3,current.getInt("available"));
        assertFalse(current.getBoolean("checkUpdates"));
        assertFalse(all.getJSONObject("本地 · 样例 #701").getBoolean("enabled"));
        List<CustomSkipRule> active = store.activeRules("example.feed");
        assertEquals(1,active.size());
        CustomSkipRule only = active.get(0);
        assertTrue(only.fromSubscription);
        assertEquals("gkd:[vid='skip']",only.label);
        assertTrue(only.scope.eventScoped);
        assertTrue(only.scope.resetByApp);
        assertEquals(640,only.scope.cooldown);
        assertEquals(2,only.scope.maximum);
        JSONObject scope = only.scope.json();
        assertEquals("example.feed.Launch",scope.getJSONArray("pages").getString(0));
        assertEquals("example.feed.Launch.Settings",scope.getJSONArray("excludePages").getString(0));
        assertEquals(180,scope.getInt("delay"));
        assertEquals(8500,scope.getInt("duration"));
        current.put("enabled",false);
        JSONObject restored = CommunityRules.restore(current);
        all.put(SOURCE,restored);
        CommunityRules.save(app,all);
        assertEquals(1,restored.getInt("version"));
        assertFalse(restored.has("available"));
        assertFalse(restored.getBoolean("checkUpdates"));
        assertTrue(store.activeRules("example.feed").isEmpty());
        restored.put("enabled",true);
        CommunityRules.save(app,all);
        List<CustomSkipRule> reopened = new Store(app).activeRules("example.feed");
        assertEquals(1,reopened.size());
        assertEquals(only.label,reopened.get(0).label);
        assertEquals(4,new Store(app).customSkipRules().size());
    }

    @Test public void oldTotalsAreNotRebuiltFromShortHistoryOrMixedWithSessionCounters() throws Exception {
        assertEquals(2,store.splashCount());
        assertEquals(1,store.popupCount());
        assertEquals(3,store.read("splash-history").length());
        assertFalse(store.read("splash-history").getJSONObject(1).getBoolean("confirmed"));
        assertEquals(1,store.confirmedFor("example.reader","splash"));
        assertEquals(1,store.confirmedFor("example.reader","popup"));
        assertTrue(store.lastAttemptFor("example.reader") > 0);
        assertEquals(2,store.sessionValue("DETECTED"));
        assertEquals(1,store.sessionValue("CLOSED"));
        assertEquals(837,store.sessionValue("LATENCY_TOTAL_MS"));
        assertEquals(1,store.sessionValue("MISCLICK_REPORTED"));
        store.recordSplash("example.reader",true);
        store.recordPopup("example.reader",false);
        Store after = new Store(app);
        assertEquals(3,after.splashCount());
        assertEquals(1,after.popupCount());
        assertEquals(2,after.confirmedFor("example.reader","splash"));
        assertEquals(2,after.sessionValue("DETECTED"));
        assertEquals(1,after.sessionValue("CLOSED"));
        JSONObject original = after.restorable().get(0);
        assertEquals("mi-system",original.getJSONObject("rule").getString("id"));
        assertTrue(original.getBoolean("before"));
        assertFalse(original.getBoolean("after"));
        after.setKeepSkipDetails(false);
        after.recordSplash("example.private",true);
        after.recordPopup("example.private",true);
        Store privateMode = new Store(app);
        assertFalse(privateMode.keepsSkipDetails());
        assertEquals(0,privateMode.read("popup-history").length());
        assertEquals(0,privateMode.read("splash-history").length());
        assertEquals(0,privateMode.lastAttemptFor("example.reader"));
        assertEquals(0,privateMode.confirmedFor("example.private","splash"));
        assertFalse(prefs("local-ledger").getAll().keySet().stream().anyMatch(k -> k.startsWith("ad-stat:")));
        assertEquals(4,privateMode.splashCount());
        assertEquals(2,privateMode.popupCount());
        assertEquals(1,privateMode.restorable().size());
    }

    @Test public void oldNetworkRecordDoesNotInventOriginOrClaimALiveTunnel() {
        FilterStore filter = new FilterStore(app);
        assertFalse(filter.enabled());
        assertFalse(AdFilterService.running());
        assertEquals(80,filter.queried());
        assertEquals(6,filter.blocked());
        assertEquals(Set.of("example.privateapp"),filter.bypassedApps());
        String host = "ad.example.com";
        assertEquals(List.of(host),filter.recent());
        assertEquals("旧记录，来源未知",filter.recentReason(host));
        assertTrue(filter.allowsHost(host));
        assertTrue(filter.customHost(host));
        assertEquals(FilterStore.Match.NONE,filter.match(host,new DomainRules(host)));
        filter.allow(host,false);
        assertEquals(FilterStore.Match.BOTH,filter.match(host,new DomainRules(host)));
        AdFilterService.setKeepDomainDetails(app,false);
        FilterStore reopened = new FilterStore(app);
        assertFalse(reopened.keepsDomainDetails());
        assertTrue(reopened.recent().isEmpty());
        assertEquals(6,reopened.blocked());
        assertTrue(reopened.customHost(host));
        assertEquals("",reopened.recentReason(host));
        assertFalse(store.export().contains(SOURCE));
        assertFalse(store.export().contains(host));
    }

    @Test public void savedAnswersNeverGrantNotificationsAccessibilityOrEnhancedRecognition() throws Exception {
        assertTrue(store.splashEnabled());
        assertTrue(store.popupEnabled());
        assertTrue(store.hideRecents());
        assertFalse(store.allowBiliFeedback());
        assertFalse(store.allowAdDislike());
        assertFalse(store.skipToastEnabled());
        assertEquals(Set.of("wechat-view"),store.mediaAssistEnabled());
        assertEquals(Set.of("example.excluded"),store.splashExcluded());
        assertEquals(Set.of("example.no_splash"),store.skipExcluded("splash"));
        assertEquals(Set.of("example.no_popup"),store.skipExcluded("popup"));
        assertFalse(store.updateChecksEnabled());
        assertFalse(prefs("rule-update-preferences").getBoolean("automatic",true));
        assertTrue(prefs("MainActivity").getBoolean("recovery-notifications-requested",false));
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS);
        Settings.Global.putInt(app.getContentResolver(), Settings.Global.BOOT_COUNT,12);
        String other = "other.application/.Reader";
        Settings.Secure.putString(app.getContentResolver(),Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, other);
        PackageInfo info = app.getPackageManager().getPackageInfo(app.getPackageName(),0);
        info.lastUpdateTime = prefs("accessibility-recovery-session").getLong("owner-since",0) + 1000;
        shadowOf(app.getPackageManager()).installPackage(info);
        SkipKeepAliveService.onForeground(app);
        assertEquals(PermissionAccess.State.OFF,PermissionAccess.state(app));
        assertEquals(other,Settings.Secure.getString(app.getContentResolver(),Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES));
        assertEquals(AccessibilityRecovery.StopReason.UPDATE,AccessibilityRecovery.stopReason(app));
        assertFalse(AccessibilityRecovery.watching(app));
        assertFalse(store.skipKeepAliveEnabled());
        assertFalse(SkipKeepAliveService.notificationsAllowed(app));
        assertFalse(SkipKeepAliveService.startRecovery(app));
        assertNull(shadowOf(app).getNextStartedService());
        assertEquals(1,AccessibilityReliability.observedDisconnects(app));
        RecognitionSettings recognition = new RecognitionSettings(app);
        assertEquals(RecognitionSettings.Mode.BALANCED,recognition.mode());
        assertTrue(recognition.approved().isEmpty());
        assertFalse(recognition.allowed("example.reader"));
        assertFalse(new ExitMemory(app).enabled());
    }

    @Test public void aRevokedSystemSwitchEndsTheOldWatchEvenWhenNotificationsAreAllowed() throws Exception {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        Settings.Global.putInt(app.getContentResolver(),Settings.Global.BOOT_COUNT,12);
        PackageInfo info = app.getPackageManager().getPackageInfo(app.getPackageName(),0);
        info.lastUpdateTime = prefs("accessibility-recovery-session").getLong("owner-since",0) - 1000;
        shadowOf(app.getPackageManager()).installPackage(info);
        Settings.Secure.putString(app.getContentResolver(),Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                "other.application/.Reader");
        assertTrue(SkipKeepAliveService.notificationsAllowed(app));
        SkipKeepAliveService.onForeground(app);
        assertEquals(AccessibilityRecovery.StopReason.SWITCH_OFF,AccessibilityRecovery.stopReason(app));
        assertFalse(AccessibilityRecovery.watching(app));
        assertFalse(store.skipKeepAliveEnabled());
        Settings.Secure.putString(app.getContentResolver(),Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                PermissionAccess.component(app).flattenToShortString());
        SkipKeepAliveService.onForeground(app);
        assertEquals(PermissionAccess.State.DISCONNECTED,PermissionAccess.state(app));
        assertFalse(SkipKeepAliveService.recoveryRunning());
        assertNull(shadowOf(app).getNextStartedService());
    }

    // Same AtomicFile API as RulePacksTest. Newer Robolectric uses host File.renameTo(),
    // which cannot replace an existing file on Windows.
    @Test @Config(sdk=28) public void oldSignedPackCanBeRetiredWithoutReenablingTheDisabledRule() throws Exception {
        verifyStoredPack(app,snapshot,27,6);
    }

    static void verifyStoredPack(Application app,JSONObject snapshot,int previousClient,int previousFeed) throws Exception {
        Store store = new Store(app);
        int code = app.getPackageManager().getPackageInfo(app.getPackageName(),0).versionCode;
        assertTrue(code >= previousClient);
        File file = new File(app.getNoBackupFilesDir(),"reviewed-rules.bin");
        Files.write(file.toPath(), Base64.decode(snapshot.getString("reviewedRulesBin"),Base64.NO_WRAP));
        String disabled = snapshot.getString("reviewedDisabledId");
        RulePack bundled = RulePack.bundled(store);
        RulePacks packs = new RulePacks(file,bundled,d -> {throw new AssertionError("unexpected fetch");},
                bytes -> RulePacks.verify(bytes,bundled,code,RulePack.CERTIFICATE_SHA256));
        assertEquals(code == previousClient ? previousFeed : 0,packs.state().version);
        assertEquals(previousFeed,packs.state().newestVersion);
        assertFalse(packs.state().rules.stream().filter(r -> disabled.equals(r.id)).findFirst().get().enabled);
        assertTrue(packs.setRuleEnabled(disabled,true));
        assertTrue(packs.setRuleEnabled(disabled,false));
        RulePacks offline = new RulePacks(file,bundled,null,bytes -> {throw new AssertionError("offline decoder");});
        assertFalse(offline.state().rules.stream().filter(r -> disabled.equals(r.id)).findFirst().get().enabled);
        assertEquals(RulePacks.Refresh.UNAVAILABLE,offline.refresh());
        if (code > previousClient && (code == 32 || code == 37)) {
            File project = new File(System.getProperty("clearscreen.artifacts")).getParentFile();
            byte[] feed = Files.readAllBytes(new File(project,RulePack.DELTA_PATH).toPath());
            RulePacks next = new RulePacks(file,bundled,d -> d.verify(feed),
                    bytes -> RulePacks.verify(bytes,bundled,code,RulePack.CERTIFICATE_SHA256));
            assertEquals(RulePacks.Refresh.AVAILABLE,next.refresh());
            assertEquals(RulePacks.Refresh.UPDATED,next.apply(next.preview()));
            assertEquals(code == 32 ? 7 : 8,next.state().version);
            assertFalse(next.state().rules.stream().filter(r -> disabled.equals(r.id)).findFirst().get().enabled);
            assertTrue(next.rollback());
            assertEquals(0,next.state().version);
            assertFalse(next.state().rules.stream().filter(r -> disabled.equals(r.id)).findFirst().get().enabled);
            assertEquals(RulePacks.Refresh.ROLLED_BACK,next.refresh());
        }
    }
}

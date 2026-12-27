package app.clearscreen;

import static org.junit.Assert.*;

import android.content.Context;
import android.util.Base64;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class RulePacksTest {
    private static final String APP = "com.byfen.market";
    private static final String ACTIVITY = "com.byfen.market.ui.activity.MainActivity";
    @Rule public TemporaryFolder directory = new TemporaryFolder();
    private RulePack bundled;
    private byte[] official;
    private byte[] legacy;
    private static final int HISTORICAL_CLIENT = 27;
    private byte[] delta300;

    @Before public void loadPublishedSnapshot() throws Exception {
        // v6 signs the exact bytes of BOTH 3.0.0 catalogs. Do not substitute today's assets.
        try (java.io.InputStream input = getClass().getResourceAsStream("/rule-pack-300.json")) {
            JSONObject snapshot = new JSONObject(new String(input.readAllBytes(), StandardCharsets.UTF_8));
            assertEquals(HISTORICAL_CLIENT, snapshot.getInt("clientVersionCode"));
            bundled = RulePack.bundled(inflate(snapshot.getString("splashGzip")), inflate(snapshot.getString("popupGzip")));
        }
        File project = new File(System.getProperty("clearscreen.artifacts")).getParentFile();
        delta300 = Files.readAllBytes(new File(project, "0-update/rules-delta-v2.json").toPath());
        official = Files.readAllBytes(new File(project, RulePack.OFFICIAL_PATH).toPath());
        legacy = Files.readAllBytes(new File(project, "0-update/rules.json").toPath());
    }

    private static String inflate(String encoded) throws IOException {
        try (java.util.zip.GZIPInputStream input = new java.util.zip.GZIPInputStream(
                new java.io.ByteArrayInputStream(Base64.decode(encoded, Base64.NO_WRAP)))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @SuppressWarnings("deprecation")
    @Test public void currentClientEnforcesReleaseSignatureRangeAndCurrentBase() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        int code = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionCode;
        RulePack current = RulePack.bundled(new Store(app));
        // Development clients between releases must reject the previous production feed.
        if (code > HISTORICAL_CLIENT) {
            assertThrows(IOException.class, () -> RulePacks.verify(official, current, code, RulePack.CERTIFICATE_SHA256));
            assertThrows(IOException.class, () -> RulePacks.verify(delta300, bundled, code, RulePack.CERTIFICATE_SHA256));
        }
        if (code > HISTORICAL_CLIENT && code < 32) {
            assertThrows(IOException.class, () -> RulePacks.verify(delta300, current, code, RulePack.CERTIFICATE_SHA256));
            return;
        }
        File project = new File(System.getProperty("clearscreen.artifacts")).getParentFile();
        if (code > 32) {
            byte[] delta350=Files.readAllBytes(new File(project,"0-update/rules-delta-v32.json").toPath());
            assertThrows(IOException.class, () -> RulePacks.verify(delta350,current,code,RulePack.CERTIFICATE_SHA256));
            if (code < 37) return; // No public delta targets intermediate builds 33 through 36.
        }
        if (code == 32) assertEquals("0-update/rules-delta-v32.json", RulePack.DELTA_PATH);
        if (code == 37) assertEquals("0-update/rules-delta-v37.json", RulePack.DELTA_PATH);
        if (code == 39) {
            assertEquals("0-update/rules-delta-v39.json", RulePack.DELTA_PATH);
            byte[] old = Files.readAllBytes(new File(project,"0-update/rules-delta-v38.json").toPath());
            assertThrows(IOException.class, () -> RulePacks.verify(old,current,code,RulePack.CERTIFICATE_SHA256));
        }
        byte[] envelope = Files.readAllBytes(new File(project, RulePack.DELTA_PATH).toPath());
        RulePack verified = RulePacks.verify(envelope, current, code, RulePack.CERTIFICATE_SHA256);
        if (code == HISTORICAL_CLIENT) assertEquals(6,verified.version);
        else if (code == 32) assertEquals(7,verified.version);
        else if (code == 37) assertEquals(8,verified.version);
        else if (code == 39) assertEquals(10,verified.version);
        else assertTrue(verified.version >= 8);
        assertEquals(current.baseHash, verified.baseHash);
        assertFalse(verified.entries.isEmpty());
        assertThrows(IOException.class, () -> RulePacks.verify(envelope, current, code - 1, RulePack.CERTIFICATE_SHA256));
        assertThrows(IOException.class, () -> RulePacks.verify(envelope, current, code + 1, RulePack.CERTIFICATE_SHA256));
    }

    @Test public void original350BaseAndV7AreBoundToCode32Only() throws Exception {
        RulePack base;
        try (java.io.InputStream input=getClass().getResourceAsStream("/rule-pack-350.json")) {
            JSONObject fixture=new JSONObject(new String(input.readAllBytes(),StandardCharsets.UTF_8));
            assertEquals(32,fixture.getInt("clientVersionCode"));
            base=RulePack.bundled(inflate(fixture.getString("splashGzip")),inflate(fixture.getString("popupGzip")));
        }
        File project=new File(System.getProperty("clearscreen.artifacts")).getParentFile();
        byte[] v7=Files.readAllBytes(new File(project,"0-update/rules-delta-v32.json").toPath());
        RulePack pack=RulePacks.verify(v7,base,32,RulePack.CERTIFICATE_SHA256);
        assertEquals(7,pack.version);
        assertEquals(473,pack.entries.size());
        assertEquals(base.entries,pack.entries);
        assertEquals(179,pack.entries.stream().filter(row -> row.splash).count());
        assertThrows(IOException.class,()->RulePacks.verify(v7,bundled,32,RulePack.CERTIFICATE_SHA256));
        for (int code : new int[]{27,31,33,34,35,36,37}) {
            assertThrows(IOException.class,()->RulePacks.verify(v7,base,code,RulePack.CERTIFICATE_SHA256));
        }
        JSONObject envelope=new JSONObject(new String(v7,StandardCharsets.UTF_8));
        byte[] payload=Base64.decode(envelope.getString("payload"),Base64.NO_WRAP);
        payload[payload.length/2]^=1;
        byte[] changed=envelope.put("payload",Base64.encodeToString(payload,Base64.NO_WRAP))
                .toString().getBytes(StandardCharsets.UTF_8);
        assertThrows(IOException.class,()->RulePacks.verify(changed,base,32,RulePack.CERTIFICATE_SHA256));
    }

    @Test public void historicalFeedMatchesTheReleaseCertificateAndClient() throws Exception {
        RulePack release = verify(official);
        assertEquals(5, release.version);
        assertThrows(IOException.class, () -> RulePacks.verify(official, bundled, 0, RulePack.CERTIFICATE_SHA256));
        assertThrows(IOException.class, () -> RulePacks.verify(official, bundled, HISTORICAL_CLIENT, "wrong certificate"));
        assertThrows(IOException.class, () -> verify(new byte[RulePack.MAX_ENVELOPE_BYTES + 1]));

        JSONObject wrapper = new JSONObject(new String(official, StandardCharsets.UTF_8));
        JSONObject payload = new JSONObject(new String(Base64.decode(wrapper.getString("payload"), Base64.NO_WRAP),
                StandardCharsets.UTF_8));
        payload.put("version", release.version == 1 ? 2 : 1);
        wrapper.put("payload", Base64.encodeToString(payload.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
        assertThrows(IOException.class, () -> verify(wrapper.toString().getBytes(StandardCharsets.UTF_8)));
    }

    @Test public void acceptedFeedSurvivesRestartFailureAndRollbackBlocksReplay() throws Exception {
        File storage = new File(directory.getRoot(), "rules.bin");
        RulePacks store = new RulePacks(storage, bundled, decoder -> decoder.verify(official), this::verify);
        applyOffered(store);
        assertEquals(RulePacks.Refresh.CURRENT, store.refresh());
        long accepted = store.state().version;
        assertTrue(accepted > 0);
        assertTrue(store.state().canRollback);

        RulePacks restarted = new RulePacks(storage, bundled, decoder -> decoder.verify(new byte[32]), this::verify);
        assertEquals(accepted, restarted.state().version);
        assertEquals(RulePacks.Refresh.FAILED, restarted.refresh());
        assertEquals(accepted, restarted.state().version);
        assertTrue(restarted.rollback());
        assertEquals(0, restarted.state().version);
        assertEquals(accepted, restarted.state().newestVersion);
        RulePacks replay = new RulePacks(storage, bundled, decoder -> decoder.verify(official), this::verify);
        assertEquals(RulePacks.Refresh.ROLLED_BACK, replay.refresh());
        assertEquals(0, replay.state().version);
    }

    @Test public void upgradingFromTheOlderFeedKeepsBundledAdditionsAndRuleToggles() throws Exception {
        RulePack release = verify(official);
        RulePack prior = RulePacks.verify(legacy, bundled, 21, RulePack.CERTIFICATE_SHA256);
        assertEquals(3, prior.version);
        assertTrue(release.version > prior.version);
        assertTrue(release.entries.size() > prior.entries.size());
        List<String> bundledIds = bundled.entries.stream().map(row -> row.id).collect(Collectors.toList());
        assertEquals(bundledIds, release.entries.stream().map(row -> row.id).collect(Collectors.toList()));
        Set<String> previousIds = prior.entries.stream().map(row -> row.id).collect(Collectors.toSet());
        RulePack version26=RulePacks.verify(official,bundled,26,RulePack.CERTIFICATE_SHA256);
        assertEquals(Set.of("https://i.gkd.li/i/26328668", "https://i.gkd.li/i/23097140",
                        "https://i.gkd.li/i/19526000", "https://i.gkd.li/i/14322017"),
                version26.entries.stream().filter(row -> !previousIds.contains(row.id))
                        .map(row -> row.sourceUrl).collect(Collectors.toSet()));
        assertThrows(IOException.class, () -> verify(legacy));
        assertThrows(IOException.class, () -> RulePacks.verify(official, bundled, 21, RulePack.CERTIFICATE_SHA256));

        File storage = new File(directory.getRoot(), "history.bin");
        RulePacks older = new RulePacks(storage, bundled, decoder -> decoder.verify(legacy),
                bytes -> RulePacks.verify(bytes, bundled, 21, RulePack.CERTIFICATE_SHA256));
        applyOffered(older);
        String disabled = popupEntry(older).id;
        assertTrue(older.setRuleEnabled(disabled, false));

        RulePacks upgraded = new RulePacks(storage, bundled, decoder -> decoder.verify(official), this::verify);
        assertEquals(0, upgraded.state().version);
        assertEquals(bundledIds.size(), upgraded.state().rules.size());
        assertFalse(popupEntry(upgraded).enabled);
        applyOffered(upgraded);
        assertEquals(release.version, upgraded.state().version);
        assertEquals(bundledIds.size(), upgraded.state().rules.size());
        assertFalse(popupEntry(upgraded).enabled);
    }

    @Test public void individualSelectionChangesMatcherAndSurvivesOfflineSwitch() {
        File storage = new File(directory.getRoot(), "rules.bin");
        RulePacks online = new RulePacks(storage, bundled, decoder -> decoder.verify(official), this::verify);
        RulePacks.CatalogRule rule = popupEntry(online);
        assertTrue(online.state().popupRules.hasRules(APP, ACTIVITY));
        assertTrue(online.setRuleEnabled(rule.id, false));
        assertFalse(popupEntry(online).enabled);
        assertFalse(online.state().popupRules.hasRules(APP, ACTIVITY));
        applyOffered(online);
        long accepted = online.state().version;

        RulePacks offline = new RulePacks(storage, bundled, null, this::verify);
        assertEquals(RulePacks.Refresh.UNAVAILABLE, offline.refresh());
        assertEquals(0, offline.state().version);
        assertFalse(popupEntry(offline).enabled);
        assertTrue(offline.setRuleEnabled(rule.id, true));

        RulePacks again = new RulePacks(storage, bundled, decoder -> decoder.verify(official), this::verify);
        assertEquals(accepted, again.state().version);
        assertTrue(again.rollback());
        assertTrue(popupEntry(again).enabled);
        assertTrue(again.state().popupRules.hasRules(APP, ACTIVITY));
    }

    @Test public void upgradingFromVersions22Through26KeepsThePublishedFeedAndDisabledRules() throws IOException {
        assertThrows(IOException.class, () -> RulePacks.verify(official, bundled, 28, RulePack.CERTIFICATE_SHA256));
        for (int previousVersion : new int[]{22, 23, 24, 25, 26}) {
            File storage = new File(directory.getRoot(), "version-" + previousVersion + ".bin");
            RulePacks.Feed feed = decoder -> decoder.verify(official);
            RulePacks installed = new RulePacks(storage, bundled, feed,
                    bytes -> RulePacks.verify(bytes, bundled, previousVersion, RulePack.CERTIFICATE_SHA256));
            applyOffered(installed);
            assertEquals(5, installed.state().version);
            assertTrue(installed.setRuleEnabled(popupEntry(installed).id, false));

            RulePacks upgraded = new RulePacks(storage, bundled, feed, this::verify);
            assertEquals(5, upgraded.state().version);
            assertFalse(popupEntry(upgraded).enabled);
            assertEquals(RulePacks.Refresh.CURRENT, upgraded.refresh());
            assertTrue(upgraded.rollback());

            RulePacks restarted = new RulePacks(storage, bundled, feed, this::verify);
            assertEquals(RulePacks.Refresh.ROLLED_BACK, restarted.refresh());
            assertFalse(popupEntry(restarted).enabled);
        }
    }

    @Test public void signedDeltaRetainsOrderChecksBaseAndRejectsUnsafeReferences() throws Exception {
        JSONObject fixtures;
        try(java.io.InputStream in=getClass().getResourceAsStream("/delta-test-envelopes.json")){
            fixtures=new JSONObject(new String(in.readAllBytes(),StandardCharsets.UTF_8));
        }
        String testPin=fixtures.getString("testPin");
        byte[] bytes=fixtures.getJSONObject("ok").toString().getBytes(StandardCharsets.UTF_8);
        assertThrows(IOException.class,()->verify(bytes)); // The release pin never accepts the fixture.
        RulePack fixtureBase=RulePack.bundled(fixtures.getString("splashCatalog"),fixtures.getString("popupCatalog"));
        RulePack delta=RulePacks.verify(bytes,fixtureBase,26,testPin);
        assertEquals(fixtureBase.entries,delta.entries);
        for(String name:List.of("wrongBase","wrongKind","duplicate")){
            byte[] invalid=fixtures.getJSONObject(name).toString().getBytes(StandardCharsets.UTF_8);
            assertThrows(IOException.class,()->RulePacks.verify(invalid,fixtureBase,26,testPin));
        }
    }

    @Test public void previewExposesTheOldAndNewConditionValues() throws Exception {
        String splash="{sdkRules:[],rules:[{package:'example.app',group:'fixture',matchTime:1000}]}";
        RulePack before=RulePack.bundled(splash,"{rules:[]}");
        RulePack after=RulePack.bundled(splash.replace("1000","2000"),"{rules:[]}");
        RulePacks.Preview preview=new RulePacks.Preview(before,after);
        assertTrue(preview.description.contains("修改 1"));
        assertTrue(preview.description.contains("matchTime · 1000 → 2000"));
    }

    @Test public void releaseDeltaCanUpgradeAndRollbackWithPerRuleChoiceIntact() throws Exception {
        byte[] next=delta300;
        RulePack delta=verify(next);
        assertEquals(6, delta.version);
        assertEquals(409, delta.entries.size());
        for (int code : new int[]{26, 28, 32})
            assertThrows(IOException.class, () -> RulePacks.verify(next, bundled, code, RulePack.CERTIFICATE_SHA256));
        assertEquals(bundled.entries,delta.entries);
        File storage=new File(directory.getRoot(),"delta-restore.bin");
        RulePacks started=new RulePacks(storage,bundled,d->d.verify(official),this::verify);
        applyOffered(started);
        String id=popupEntry(started).id;
        assertTrue(started.setRuleEnabled(id,false));
        RulePacks upgraded=new RulePacks(storage,bundled,d->d.verify(next),this::verify);
        applyOffered(upgraded);
        assertEquals(delta.version,upgraded.state().version);
        assertFalse(popupEntry(upgraded).enabled);
        assertTrue(upgraded.rollback());
        assertEquals(5,upgraded.state().version);
        assertFalse(popupEntry(upgraded).enabled);
    }

    @Test public void communityRollbackRequiresTheStateTheUserReviewed() throws Exception {
        File file = new File(directory.getRoot(), "reviewed-rollback.bin");
        RulePacks packs = new RulePacks(file, bundled, d -> d.verify(delta300), this::verify);
        RulePacks.State original = packs.state();
        assertFalse(CommunityExchange.rollback(packs,original));
        assertEquals(RulePacks.Refresh.AVAILABLE,packs.refresh());
        assertTrue(CommunityExchange.updateStatus(packs,original.rules.get(0)).contains("6 待确认"));
        assertEquals(RulePacks.Refresh.UPDATED,packs.apply(packs.preview()));
        RulePacks.State checked = packs.state();
        String id = checked.rules.get(0).id;
        assertTrue(packs.setRuleEnabled(id,false));
        assertFalse(CommunityExchange.rollback(packs,checked));
        assertEquals(6,packs.state().version);
        assertTrue(CommunityExchange.updateStatus(packs,checked.rules.get(0)).contains("已变更"));
        assertTrue(CommunityExchange.rollback(packs,packs.state()));
        assertEquals(0,packs.state().version);
        assertFalse(packs.state().rules.get(0).enabled);
        assertEquals(RulePacks.Refresh.ROLLED_BACK,packs.refresh());
    }

    private static void applyOffered(RulePacks packs){
        long previous=packs.state().version;
        assertEquals(RulePacks.Refresh.AVAILABLE,packs.refresh());
        RulePacks.Preview offered=packs.preview();
        assertNotNull(offered);
        assertEquals(previous,packs.state().version);
        assertEquals(RulePacks.Refresh.UPDATED,packs.apply(offered));
        assertEquals(RulePacks.Refresh.UNAVAILABLE,packs.apply(offered));
    }

    private RulePack verify(byte[] bytes) throws IOException {
        return RulePacks.verify(bytes, bundled, HISTORICAL_CLIENT, RulePack.CERTIFICATE_SHA256);
    }

    private static RulePacks.CatalogRule popupEntry(RulePacks store) {
        return store.state().rules.stream().filter(row -> APP.equals(row.packageName) && !row.splash).findFirst().get();
    }
}

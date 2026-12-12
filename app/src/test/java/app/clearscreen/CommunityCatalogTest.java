package app.clearscreen;

import android.content.Context;
import android.net.Uri;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={24,34})
public class CommunityCatalogTest {
    private final Context app = RuntimeEnvironment.getApplication();
    private final Store store = new Store(app);
    private static final String PKG = "example.reader";

    static JSONObject sample(int version, String label) throws Exception {
        JSONObject rule = new JSONObject().put("package",PKG).put("mode","splash").put("label",label);
        JSONObject row = new JSONObject().put("id","qa-splash").put("name","示例阅读器").put("author","作者")
                .put("version",version).put("issue",42)
                .put("rule",new JSONObject().put("schemaVersion",1).put("rules",new JSONArray().put(rule)));
        return new JSONObject().put("schema",1).put("version",500+version).put("entries",new JSONArray().put(row));
    }
    private CommunityCatalog accept(int version, String label) throws Exception {
        return CommunityCatalog.accept(app,sample(version,label).toString());
    }
    private CommunityCatalog.Preview view(CommunityCatalog directory) {
        return directory.previews(app).get(0);
    }
    private String label() { return new Store(app).activeRules(PKG).get(0).label; }

    @Test public void publishedDirectoryWhenPresentIsIdenticalToTheShippedAsset() throws Exception {
        java.io.File project=new java.io.File(System.getProperty("clearscreen.artifacts")).getParentFile();
        java.io.File file=new java.io.File(project,CommunityCatalog.PATH);
        int code=app.getPackageManager().getPackageInfo(app.getPackageName(),0).versionCode;
        if (code < 37 && !file.exists()) return;
        byte[] bytes=java.nio.file.Files.readAllBytes(file.toPath());
        try (InputStream asset=app.getAssets().open(CommunityCatalog.ASSET)) {
            assertArrayEquals(bytes,asset.readAllBytes());
        }
        CommunityCatalog shipped=CommunityCatalog.current(app);
        assertFalse(shipped.entries.isEmpty());
        assertEquals(shipped.version,CommunityCatalog.accept(app,new String(bytes,StandardCharsets.UTF_8)).version);
        assertTrue(store.activeRules().isEmpty());
    }

    @Test public void suppliedFixtureWorksAsALocalFileWithoutStorageMutation() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/community-catalog-fixture.json")) {
            CommunityCatalog directory = CommunityCatalog.readFile(in,"content://example/1");
            assertEquals(2,directory.entries.size());
            assertEquals("popup",directory.entries.get(1).mode);
            assertEquals(PKG,directory.entries.get(0).pkg);
            assertTrue(view(directory).description.contains("未签名"));
            assertTrue(view(directory).canApply);
            assertFalse(view(directory).item.canSubscribe);
            assertFalse(CommunityCatalog.confirm(app,view(directory),true));
            assertTrue(CommunityRules.all(app).length()==0);
        }
        assertThrows(IOException.class, () -> CommunityCatalog.readFile(
                new ByteArrayInputStream(new byte[CommunityCatalog.LIMIT+1]),null));
        assertThrows(IOException.class, () -> CommunityCatalog.readFile(
                new ByteArrayInputStream(new byte[]{(byte)0xff}),null));
    }

    @Test public void filesUseHashedIdentitiesAndCannotShareOwnershipWithThePublicCatalog() throws Exception {
        String raw = sample(1,"跳过广告").toString();
        CommunityCatalog a = CommunityCatalog.parse(raw,"content://private/alpha");
        CommunityCatalog b = CommunityCatalog.parse(raw,"content://private/beta");
        CommunityCatalog web = accept(1,"跳过广告");
        assertTrue(CommunityCatalog.confirm(app,view(a),false));
        assertFalse(view(b).installed);
        assertFalse(view(web).installed);
        assertTrue(CommunityCatalog.confirm(app,view(web),false));
        assertEquals(2,CommunityRules.all(app).length());
        assertFalse(CommunityRules.all(app).toString().contains("private"));
        assertEquals(1,store.activeRules(PKG).size());
        assertTrue(CommunityCatalog.remove(app,view(a)));
        assertEquals(1,new Store(app).activeRules(PKG).size());
        assertTrue(CommunityCatalog.setEnabled(app,view(web),false));
        assertTrue(store.activeRules(PKG).isEmpty());
        assertTrue(CommunityCatalog.setEnabled(app,view(web),true));
        assertEquals("跳过广告",label());
    }

    @Test public void downloadRequiresConfirmationAndStalePreviewsCannotOverwriteOrReactivate() throws Exception {
        CommunityCatalog one = accept(1,"跳过");
        CommunityCatalog.Preview stale = view(one);
        CommunityCatalog two = accept(2,"跳过广告");
        assertTrue(store.activeRules(PKG).isEmpty());
        assertFalse(CommunityCatalog.confirm(app,stale,false));
        CommunityCatalog.Preview pending = view(two);
        assertTrue(CommunityCatalog.confirm(app,pending,false));
        assertFalse(CommunityCatalog.confirm(app,pending,false));
        assertEquals("跳过广告",label());
        JSONObject delayed = CommunityRules.all(app);
        CommunityCatalog.Preview enabled = view(two);
        assertTrue(CommunityCatalog.setEnabled(app,enabled,false));
        assertFalse(CommunityCatalog.remove(app,enabled));
        assertThrows(IllegalStateException.class, () -> CommunityRules.save(app,delayed));
        assertTrue(store.activeRules(PKG).isEmpty());
        CommunityCatalog three = accept(3,"关闭广告");
        assertTrue(CommunityCatalog.confirm(app,view(three),false));
        assertFalse(view(three).enabled);
        assertTrue(store.activeRules(PKG).isEmpty());
        assertTrue(CommunityCatalog.rollback(app,view(three)));
        assertEquals(2,view(three).installedVersion);
        assertFalse(view(three).enabled);
        assertFalse(view(three).canApply);
        assertFalse(view(three).canRollback);
        assertTrue(CommunityCatalog.setEnabled(app,view(three),true));
        assertEquals("跳过广告",label());
    }

    @Test public void invalidReplayedAndConflictingCatalogsKeepTheWorkingCacheAndInstalledCopy() throws Exception {
        CommunityCatalog good = accept(2,"关闭广告");
        assertTrue(CommunityCatalog.confirm(app,view(good),false));
        assertThrows(IOException.class, () -> accept(1,"跳过"));
        assertThrows(IOException.class, () -> accept(2,"跳过"));
        assertThrows(IOException.class, () -> CommunityCatalog.accept(app,"{}"));
        assertThrows(IOException.class, () -> CommunityCatalog.accept(app,
                sample(3,"跳过").toString().replace(PKG,"example.other")));
        assertThrows(IOException.class, () -> CommunityCatalog.accept(app,
                sample(1,"跳过").put("version",510).toString()));
        assertEquals(502,CommunityCatalog.current(app).version);
        assertEquals("关闭广告",label());
        app.getSharedPreferences("community-catalog-v1",0).edit().putString("raw","broken").apply();
        assertNotEquals(502,CommunityCatalog.current(app).version);
        assertEquals("关闭广告",label());
    }

    @Test public void subscriptionsOnlyDiscoverChangesAndCanBeDisabledWithoutUninstalling() throws Exception {
        CommunityCatalog one = accept(1,"跳过");
        assertTrue(CommunityCatalog.confirm(app,view(one),false));
        if (!app.getResources().getBoolean(R.bool.network_filter_available)) {
            assertFalse(CommunityCatalog.setSubscribed(app,view(one),true));
            assertFalse(CommunityCatalog.checkSubscriptions(app));
            assertThrows(IOException.class, () -> CommunityCatalog.refresh(app));
            assertEquals("跳过",label());
            return;
        }
        assertFalse(CommunityCatalog.checkDue(app,one.fetchedAt+CommunityCatalog.DAY));
        assertTrue(CommunityCatalog.setSubscribed(app,view(one),true));
        assertFalse(CommunityCatalog.checkDue(app,one.fetchedAt+1));
        assertTrue(CommunityCatalog.checkDue(app,one.fetchedAt+CommunityCatalog.DAY));
        CommunityCatalog next = accept(2,"跳过广告");
        assertEquals(1,next.pending(app).size());
        assertEquals(1,view(next).installedVersion);
        assertEquals("跳过",label());
        assertTrue(CommunityCatalog.setEnabled(app,view(next),false));
        assertTrue(next.pending(app).isEmpty());
        assertFalse(CommunityCatalog.checkDue(app,next.fetchedAt+CommunityCatalog.DAY));
        assertTrue(CommunityCatalog.setSubscribed(app,view(next),false));
        assertTrue(CommunityCatalog.setEnabled(app,view(next),true));
        assertTrue(next.pending(app).isEmpty());
        assertEquals("跳过",label());
    }

    @Test public void legacyGkdManualDisablesAndCustomRulesSurviveAnUpdateAndRemoval() throws Exception {
        CustomSkipRule mine = new CustomSkipRule(PKG,"","splash","","跳过","");
        store.saveCustomSkipRules(List.of(mine.withPaused(true)));
        CommunityRules.Preview old = CommunityRules.parse(
                "{id:91,name:'订阅',version:2,apps:[{id:'example.legacy',groups:[{name:'开屏广告',rules:[{matches:\"[vid='skip']\"}]}]}]}");
        JSONObject previous = CommunityRules.stage(old,true);
        CommunityRules.save(app,new JSONObject().put("https://example.invalid/rules",previous));
        CommunityCatalog one = accept(1,"跳过");
        assertTrue(CommunityCatalog.confirm(app,view(one),false));
        assertTrue(store.activeRules(PKG).isEmpty());
        JSONObject sources = CommunityRules.all(app);
        sources.getJSONObject(view(one).key).put("disabled",new JSONArray().put(CommunityRules.key(mine)));
        CommunityRules.save(app,sources);
        CommunityCatalog next = accept(2,"跳过广告");
        assertTrue(CommunityCatalog.confirm(app,view(next),false));
        assertFalse(view(next).enabled);
        assertTrue(store.activeRules(PKG).isEmpty());
        assertTrue(CommunityCatalog.remove(app,view(next)));
        assertTrue(new Store(app).customSkipRules().get(0).paused);
        assertEquals(1,new Store(app).activeRules("example.legacy").size());
        assertEquals(previous.toString(),CommunityRules.all(app).getJSONObject("https://example.invalid/rules").toString());
    }

    @Test public void rejectedFieldsDuplicateIdsAndUnsafeActionsNeverTurnIntoInstructions() throws Exception {
        JSONObject duplicate=sample(1,"跳过");
        duplicate.getJSONArray("entries").put(duplicate.getJSONArray("entries").get(0));
        String raw=sample(1,"跳过").toString();
        for (String invalid:List.of(duplicate.toString(), raw+";run()",raw.replace("\"id\":","\"id\":\"other\",\"id\":"),
                raw.replace("\"name\":","\"verified\":true,\"name\":"),raw.replace("\"name\":","\"url\":\"http://invalid\",\"name\":"),
                raw.replace("\"mode\":","\"script\":\"run\",\"mode\":"),raw.replace("\"mode\":","\"paused\":true,\"mode\":"),
                sample(1,"支付").toString(),raw.replace(PKG,"com.android.settings"),"[".repeat(1000))) {
            assertThrows(invalid,IllegalArgumentException.class,()->CommunityCatalog.parse(invalid));
        }
        assertTrue(CommunityRules.all(app).length()==0);
    }

    @Test public void publicRuleChecksInspectEveryOneOfLiteralIncludingNegativeScope() throws Exception {
        CustomSkipRule safe = new CustomSkipRule(PKG,"splash","gkd:[text~='(跳过|跳过广告)']","",false,0,false,1);
        assertFalse(CommunityExchange.validate(CustomSkipRule.export(List.of(safe))).isEmpty());
        safe.scope = new RuleScope(new JSONObject().put("exclude",new JSONArray().put("[desc~='(广告|私人昵称)']")));
        assertThrows(IllegalArgumentException.class,()->CommunityExchange.validate(CustomSkipRule.export(List.of(safe))));
    }

    @Test public void issueDraftContainsNoFreeformDataOrBodyAndCannotOverrideTheRepository() throws Exception {
        Uri uri=CommunityCatalog.issueDraft("投稿 alice@example.com?body=secret");
        assertEquals("github.com",uri.getHost());
        assertTrue(uri.getPath().endsWith("/issues/new"));
        assertEquals("社区规则投稿",uri.getQueryParameter("title"));
        assertNull(uri.getQueryParameter("body"));
        assertFalse(uri.toString().contains("alice"));
        assertTrue(accept(1,"跳过").entries.get(0).issueUri().getPath().endsWith("/issues/42"));
    }
}

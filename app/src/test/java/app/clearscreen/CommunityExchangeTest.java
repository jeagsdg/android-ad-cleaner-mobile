package app.clearscreen;

import java.io.File;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class CommunityExchangeTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private static final String PKG = "com.example.demo";
    private final Store store = new Store(RuntimeEnvironment.getApplication());

    private static CustomSkipRule splash(String text) {
        return new CustomSkipRule(PKG,"","splash","",text,"");
    }

    private static CustomSkipRule step(int index) {
        return new CustomSkipRule(PKG,"popup", index == 0 ? "=广告" : "=关闭","=广告",
                false, 100, false, 2, index, index).withPaused(true);
    }

    @Test public void onlyChosenRuleIsSharedAndTheSourceRemainsPaused() throws Exception {
        store.saveCustomSkipRules(List.of(splash("跳过广告").withPaused(true),splash("私人文字")));
        CustomSkipRule selected = store.customSkipRules().get(0);
        String json = CommunityExchange.contribution(store,selected);
        assertFalse(json.contains("私人文字"));
        assertFalse(json.contains("paused"));
        assertTrue(selected.paused);
        assertEquals(1,CustomSkipRule.parse(json).size());
        assertEquals(1,CommunityRules.parse(json).rules.size());
        assertEquals(json,CommunityExchange.validate(json));
        assertEquals(2,store.customSkipRules().size());
        store.setLocalRulePaused(selected,false);
        assertThrows(IllegalArgumentException.class, () -> CommunityExchange.contribution(store,selected));
        assertThrows(IllegalArgumentException.class, () -> CommunityExchange.contribution(store,splash("跳过广告")));
    }

    @Test public void selectingEitherStepPreservesTheWholeOrderedChainAndScopeOnly() throws Exception {
        CustomSkipRule first = step(0), last = step(1);
        last.scope = new RuleScope(new JSONObject().put("root",false).put("delay",150)
                .put("pages",new JSONArray().put(PKG+".MainActivity"))
                .put("require",new JSONArray().put("[text=\"广告\"]")));
        store.saveCustomSkipRules(List.of(last,splash("跳过"),first,
                new CustomSkipRule("com.example.other","","splash","","跳过广告","")));
        List<CustomSkipRule> local = store.customSkipRules();
        String json = CommunityExchange.contribution(store,local.get(0));
        assertEquals(json,CommunityExchange.contribution(store,local.get(2)));
        assertFalse(json.contains("com.example.other"));
        List<CustomSkipRule> rows = CommunityRules.parse(json).rules;
        assertEquals(2,rows.size());
        assertEquals(0,rows.get(0).times);
        assertEquals(1,rows.get(1).times);
        assertEquals(2,rows.get(1).searches);
        assertEquals(100,rows.get(1).delayMs);
        assertTrue(RulePack.sameJson(last.scope.json(),rows.get(1).scope.json()));
        assertTrue(local.get(0).paused);
        assertFalse(rows.get(1).paused);
    }

    @Test public void onlyTheClientSchemaAndOneCompleteRuleAreAccepted() {
        for (List<CustomSkipRule> rows : List.of(Collections.<CustomSkipRule>emptyList(),List.of(step(0)),
                List.of(splash("跳过"),splash("跳过广告")),List.of(step(0),step(1),splash("跳过")))) {
            assertThrows(IllegalArgumentException.class, () -> CommunityExchange.validate(CustomSkipRule.export(rows)));
        }
        String single = CustomSkipRule.export(List.of(splash("跳过")));
        assertThrows(IllegalArgumentException.class, () -> CommunityExchange.validate(single+";run()"));
        assertThrows(IllegalArgumentException.class, () -> CommunityExchange.validate(
                single.replace("\"mode\":","\"script\":\"execute\", \"mode\":")));
        assertThrows(IllegalArgumentException.class, () -> CommunityExchange.validate("[".repeat(70)));
        assertThrows(IllegalArgumentException.class, () -> CommunityExchange.validate(" ".repeat(100001)));
    }

    @Test public void privateTextInPromptsPredicatesAndScopeCannotEscapeOrBeSilentlyDropped() throws Exception {
        CustomSkipRule hidden = splash("跳过");
        hidden.scope = new RuleScope(new JSONObject().put("exclude",new JSONArray().put("[text=\"alice@example.com\"]")));
        for (CustomSkipRule rule : List.of(hidden, splash("13800138000"),
                new CustomSkipRule(PKG,"","popup","","关闭","李某的帐单"),
                new CustomSkipRule(PKG,"splash","gkd:[text=\"跳过\"] + [desc=\"李某\"]","",false,0,false,1),
                new CustomSkipRule(PKG,"splash","gkd:[text=\"跳过\"||clickable=true]","",false,0,false,1),
                new CustomSkipRule(PKG,"splash","gkd:Button","",false,0,false,1),
                new CustomSkipRule(PKG,"splash","=跳过","",false,0,true,1),
                new CustomSkipRule(PKG,"popup",CustomSkipRule.BACK,"=广告",false,0,false,1))) {
            assertThrows(IllegalArgumentException.class, () -> CommunityExchange.validate(CustomSkipRule.export(List.of(rule))));
        }
    }

    @Test public void exactStructuredExitAndSingleAppIdsRoundTripThroughBothImporters() throws Exception {
        for (CustomSkipRule rule : List.of(new CustomSkipRule(PKG,"","splash",PKG+":id/skip_ad","",""),
                new CustomSkipRule(PKG,"popup","gkd:[vid=\"ad_close\"][clickable=true]","gkd:[text=\"广告\"]",false,0,false,1),
                new CustomSkipRule(PKG,"splash","gkd:[text=\"跳过\"||desc=\"跳过广告\"]","",false,0,false,1))) {
            String output = CommunityExchange.validate(CustomSkipRule.export(List.of(rule)));
            assertEquals(CommunityRules.key(rule),CommunityRules.key(CommunityRules.parse(output).rules.get(0)));
        }
    }

    @Test public void onlyReviewedRowsAppearAndFeedbackNeverIncludesSelectorsOrLocalData() throws Exception {
        store.saveCustomSkipRules(List.of(splash("私人文字")));
        RulePacks packs = new RulePacks(new File(folder.getRoot(),"offline.bin"),RulePack.bundled(store),
                null, bytes -> { throw new AssertionError("must not fetch or open unsigned local packs"); });
        List<RulePacks.CatalogRule> rows = CommunityExchange.reviewed(packs,"","");
        assertEquals(packs.state().rules.size(),rows.size());
        RulePacks.CatalogRule example = rows.stream().filter(row -> !row.testedAppVersion.isEmpty()
                && !row.matchCondition.isEmpty() && !row.sourceUrl.isEmpty()).findFirst().get();
        List<RulePacks.CatalogRule> filtered = CommunityExchange.reviewed(packs,example.packageName,example.testedAppVersion);
        assertTrue(filtered.contains(example));
        assertTrue(filtered.stream().allMatch(row -> row.packageName.equals(example.packageName)
                && row.testedAppVersion.equals(example.testedAppVersion)));
        assertTrue(CommunityExchange.reviewed(packs,example.packageName+".other","").isEmpty());
        assertTrue(CommunityExchange.reviewed(packs,example.packageName,example.testedAppVersion+"0").isEmpty());
        assertTrue(CommunityExchange.updateStatus(packs,example).contains("内置"));
        String feedback=CommunityExchange.feedback(example,false);
        assertTrue(feedback.contains("失效"));
        assertTrue(feedback.contains(example.id));
        assertTrue(feedback.contains(example.sourceUrl));
        assertFalse(feedback.contains(example.matchCondition));
        assertFalse(feedback.contains("私人文字"));
        assertTrue(CommunityExchange.feedback(example,true).contains("误触"));
        assertEquals(RulePacks.Refresh.UNAVAILABLE,packs.refresh());
        assertTrue(CommunityExchange.reviewed(packs,PKG,"").isEmpty());
    }
}

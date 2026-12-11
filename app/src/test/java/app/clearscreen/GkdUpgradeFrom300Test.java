package app.clearscreen;

import android.app.Application;
import java.util.ArrayList;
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
import static org.junit.Assert.*;

/** An opt-in 3.4 source update must not reactivate a paused local chain imported by 3.0. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=34)
public class GkdUpgradeFrom300Test {
    private static final String SOURCE = "https://example.invalid/public.json";
    private Application app;
    private Store store;

    @Before public void seed() throws Exception {
        new UpgradeFrom300Test().seedOldData();
        app = RuntimeEnvironment.getApplication();
        store = new Store(app);
    }

    private static CommunityRules.Preview incoming(String closeId) throws Exception {
        String raw = "{id:701,name:'兼容样例',version:4,apps:["
                + "{id:'example.feed',groups:[{name:'开屏广告',activityIds:['.Launch'],"
                + "excludeActivityIds:['.Launch.Settings'],matchDelay:180,matchTime:8500,"
                + "actionMaximum:2,actionCd:640,resetMatch:'app',rules:[{matches:\"[vid='skip']\"},"
                + "{matches:\"[vid='skip2']\"}]}]},"
                + "{id:'example.chain',groups:[{name:'弹窗广告',matchRoot:true,actionMaximum:1,rules:["
                + "{key:10,action:'clickNode',matches:[\"[text='广告']\",\"[vid='first_"+closeId+"']\"]},"
                + "{key:11,preKeys:[10],matches:[\"[text='推广']\",\"[vid='"+closeId+"']\"]}]}]}]}";
        CommunityRules.Preview candidate = CommunityRules.parse(raw);
        assertEquals(candidate.omitted.toString(),4,candidate.rules.size());
        assertEquals(0,candidate.rules.get(2).sequenceIndex);
        assertEquals(1,candidate.rules.get(3).sequenceIndex);
        return candidate;
    }

    @Test public void newChainCannotOverrideAPausedLocalGroupAndRollbackKeepsOldDisabledKey() throws Exception {
        JSONObject records = CommunityRules.all(app);
        JSONObject original = records.getJSONObject(SOURCE);
        Set<String> oldOff = CommunityRules.disabled(original);
        assertEquals(1,oldOff.size());
        CommunityRules.Preview preview = incoming("close_a");
        JSONObject updated = CommunityRules.update(original,CommunityRules.stage(preview,true));
        records.put(SOURCE,updated);
        CommunityRules.save(app,records);
        assertTrue(store.activeRules("example.chain").isEmpty());
        assertEquals(1,store.activeRules("example.feed").size());
        assertEquals("gkd:[vid='skip']",store.activeRules("example.feed").get(0).label);
        assertTrue(CommunityRules.disabled(updated).containsAll(oldOff));
        assertFalse(updated.getBoolean("checkUpdates"));
        store.setLocalRulePaused(store.customSkipRules().get(2),false);
        assertEquals(2,store.activeRules("example.chain").size());
        assertTrue(store.activeRules("example.chain").stream().noneMatch(r -> r.fromSubscription));
        records.put(SOURCE,CommunityRules.restore(updated));
        CommunityRules.save(app,records);
        assertEquals(2,records.getJSONObject(SOURCE).getInt("version"));
        assertTrue(CommunityRules.disabled(records.getJSONObject(SOURCE)).containsAll(oldOff));
        assertEquals(1,new Store(app).activeRules("example.feed").size());
        assertEquals(4,new Store(app).customSkipRules().size());
    }

    @Test public void incompleteChainsFromTwoDifferentFeedsCannotBeSplicedTogether() throws Exception {
        List<CustomSkipRule> local = new ArrayList<>(store.customSkipRules());
        local.removeIf(rule -> rule.sequenceIndex >= 0);
        store.saveCustomSkipRules(local);
        CommunityRules.Preview first = incoming("close_a"), second = incoming("close_b");
        JSONObject a = CommunityRules.stage(first,true), b = CommunityRules.stage(second,true);
        a.put("disabled",new JSONArray().put(CommunityRules.key(first.rules.get(3))));
        b.put("disabled",new JSONArray().put(CommunityRules.key(second.rules.get(2))));
        JSONObject all = new JSONObject().put("A",a).put("B",b);
        CommunityRules.save(app,all);
        assertTrue(store.activeRules("example.chain").isEmpty());
        b.remove("disabled");
        CommunityRules.save(app,all);
        List<CustomSkipRule> onlyB = store.activeRules("example.chain");
        assertEquals(2,onlyB.size());
        assertEquals("gkd:[vid='first_close_b']",onlyB.get(0).label);
        assertEquals("gkd:[vid='close_b']",onlyB.get(1).label);
        assertTrue(onlyB.stream().allMatch(rule -> rule.fromSubscription));
    }
}

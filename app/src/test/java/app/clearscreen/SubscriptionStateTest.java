package app.clearscreen;

import android.content.Context;
import android.os.Looper;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.ClassParameter.from;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34)
public class SubscriptionStateTest {
    private final Context app=RuntimeEnvironment.getApplication();

    @Test public void checkingMetadataPreservesTheIndexAndRealAttemptAndCooldownBudgets() throws Exception {
        String input="{apps:[{id:'example.demo',groups:[{name:'开屏广告',actionMaximum:1,resetMatch:'app',"
                +"actionCd:450,rules:[{matches:\"[vid='skip']\"},{matches:\"[vid='other']\",actionMaximum:2}]}]}]}";
        JSONObject state=CommunityRules.all(app),row=CommunityRules.stage(CommunityRules.parse(input),true);
        state.put("local",row);
        CommunityRules.save(app,state);
        var cleaner=Robolectric.buildService(CleanerService.class).create();
        SplashSkipper skipper=new SplashSkipper(cleaner.get(),null);
        try{
            Store store=ReflectionHelpers.getField(skipper,"store");
            List<CustomSkipRule> first=store.activeRules("example.demo");
            assertEquals(2,first.size());
            for(CustomSkipRule rule:first){
                assertTrue(allowed(skipper,rule));
                ReflectionHelpers.callInstanceMethod(skipper,"used",from(CustomSkipRule.class,rule));
            }
            row.put("checked",1000).put("checkUpdates",true).put("available",9);
            CommunityRules.save(app,state);
            List<CustomSkipRule> second=store.activeRules("example.demo");
            assertSame(first,second);
            assertFalse(allowed(skipper,second.get(0)));
            assertFalse(allowed(skipper,second.get(1)));
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500));
            assertFalse(allowed(skipper,second.get(0)));
            assertTrue(allowed(skipper,second.get(1)));

            row.put("disabled",new JSONArray().put(CommunityRules.key(first.get(0))));
            CommunityRules.save(app,state);
            assertEquals(1,store.activeRules("example.demo").size());
            row.put("enabled",false);
            CommunityRules.save(app,state);
            assertTrue(store.activeRules("example.demo").isEmpty());
        }finally{skipper.close();cleaner.destroy();}
    }

    private static boolean allowed(SplashSkipper skipper,CustomSkipRule rule){
        return ReflectionHelpers.callInstanceMethod(skipper,"withinBudget",from(CustomSkipRule.class,rule));
    }

    @Test public void sourcePausedCopyCannotSuppressAnotherSourceButLocalPauseStillWins() throws Exception {
        CustomSkipRule row=new CustomSkipRule("example.read","","splash","","跳过广告","");
        JSONObject paused=CommunityRules.stage(CommunityRules.parse(CustomSkipRule.export(List.of(row.withPaused(true)))),true);
        JSONObject enabled=CommunityRules.stage(CommunityRules.parse(CustomSkipRule.export(List.of(row))),true);
        JSONObject sources=CommunityRules.all(app).put("A",paused).put("B",enabled);
        CommunityRules.save(app,sources);
        Store store=new Store(app);
        assertEquals(1,store.activeRules(row.pkg).size());
        assertFalse(store.activeRules(row.pkg).get(0).paused);
        assertTrue(store.activeRules(row.pkg).get(0).fromSubscription);
        store.saveCustomSkipRules(List.of(row.withPaused(true)));
        assertTrue(store.activeRules(row.pkg).isEmpty());
        store.saveCustomSkipRules(List.of());
        enabled.put("disabled",new JSONArray().put(CommunityRules.key(row)));
        CommunityRules.save(app,sources);
        assertTrue(store.activeRules(row.pkg).isEmpty());
    }

    @Test public void repeatedConditionsRetainOneBoundedMessageAndTheFullCount() throws Exception {
        String input="{apps:[{id:'example.demo',groups:[{name:'开屏广告"+"A".repeat(256)
                +"',rules:["+"{},".repeat(100)+"{}]}]}]}";
        CommunityRules.Preview preview=CommunityRules.parse(input);
        assertEquals(101,preview.omittedCount);
        assertEquals(1,preview.omitted.size());
        assertTrue(preview.omitted.get(0).contains("点击目标"));
        assertTrue(preview.omitted.get(0).length()<=256);
    }

    @Test public void localAndSharedGroupsHaveIdenticalDiagnosticLimits() throws Exception {
        for(boolean global:new boolean[]{false,true}){
            JSONArray groups=new JSONArray();
            for(int i=0;i<140;i++){
                String key="unsupported"+"B".repeat(300);
                groups.put(new JSONObject().put("name","开屏广告"+i+"A".repeat(400))
                        .put("rules",new JSONArray().put(new JSONObject().put(key,true))));
            }
            JSONObject doc=new JSONObject();
            if(global)doc.put("globalGroups",groups);
            else doc.put("apps",new JSONArray().put(new JSONObject().put("id","example.demo").put("groups",groups)));
            CommunityRules.Preview p=CommunityRules.parse(doc.toString());
            assertEquals(140,p.omittedCount);
            assertTrue(p.omitted.size()>1&&p.omitted.size()<=32);
            assertEquals(p.omitted.size(),new HashSet<>(p.omitted).size());
            assertTrue(p.omitted.stream().allMatch(s->s.length()<=256));
            assertTrue(p.omitted.stream().mapToInt(String::length).sum()<=4096);
        }
    }
}

package app.clearscreen;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.*;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.ClassParameter.from;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34)
public class LedgerCommitTest {
    private final Context app=RuntimeEnvironment.getApplication();
    private final Store store=new Store(app);
    private final SharedPreferences ledger=app.getSharedPreferences("local-ledger",0);

    /** Break the real SharedPreferencesImpl disk write, not the editor or return value. */
    private void failWrite(SharedPreferences data,Runnable save) throws Exception {
        File blocker=File.createTempFile("blocked-",".file",app.getCacheDir());
        File original=ReflectionHelpers.getField(data,"mFile");
        File backup=ReflectionHelpers.getField(data,"mBackupFile");
        try{
            ReflectionHelpers.setField(data,"mFile",new File(blocker,"ledger.xml"));
            ReflectionHelpers.setField(data,"mBackupFile",new File(blocker,"ledger.xml.bak"));
            IllegalStateException failure=assertThrows(IllegalStateException.class,save::run);
            assertTrue(failure.toString(),failure.getMessage().contains("保存失败"));
        }finally{
            ReflectionHelpers.setField(data,"mFile",original);
            ReflectionHelpers.setField(data,"mBackupFile",backup);
        }
    }

    private SharedPreferences reopen(SharedPreferences data) {
        assertTrue(data.edit().putLong("unrelated",data.getLong("unrelated",0)+1).commit());
        File saved=ReflectionHelpers.getField(data,"mFile");
        return ReflectionHelpers.callConstructor(data.getClass(),from(File.class,saved),from(int.class,0));
    }

    @Test public void failedWatchDoesNotResumeOrChangeIndependentKeepAlive() throws Exception {
        SharedPreferences session=app.getSharedPreferences("accessibility-recovery-session",0);
        for(boolean ordinary:new boolean[]{false,true}){
            store.setSkipKeepAliveEnabled(ordinary);
            failWrite(session,()->AccessibilityRecovery.takeOwnership(app));
            assertFalse(AccessibilityRecovery.watching(app));
            assertFalse(AccessibilityRecovery.ownedByCurrentProcess(app));
            assertEquals(ordinary,store.skipKeepAliveEnabled());
            assertFalse(reopen(session).contains("state"));
        }
        AccessibilityRecovery.takeOwnership(app);
        assertTrue(AccessibilityRecovery.watching(app));
        AccessibilityRecovery.clearSession(app,AccessibilityRecovery.StopReason.STOPPED);
        assertTrue(store.skipKeepAliveEnabled());
    }

    @Test public void brokenLocalRulesDoNotCrashOrRevivePausedSubscriptionBeforeRestore() throws Exception {
        String key="custom-skip-rules",broken="{\"schemaVersion\":1,\"rules\":[";
        CustomSkipRule row=new CustomSkipRule("example.read","","splash","","跳过广告","");
        List<CustomSkipRule> backup=Collections.singletonList(row);
        store.saveCustomSkipRules(backup);
        CommunityRules.save(app,new JSONObject().put("https://example.invalid/rules",
                new JSONObject().put("enabled",true).put("rules",CustomSkipRule.export(backup))));
        assertEquals(1,store.activeRules(row.pkg).size());
        assertTrue(ledger.edit().putString(key,broken).commit());
        assertTrue(store.activeRules(row.pkg).isEmpty());
        assertTrue(store.activeRules().isEmpty());
        assertThrows(IllegalArgumentException.class,store::customSkipRules);
        assertThrows(IllegalArgumentException.class,()->store.saveCustomSkipRules(Collections.emptyList(),backup));
        assertEquals(broken,store.ruleBackupSnapshot());
        new Store(app).restoreCustomSkipRules(broken,backup);
        assertEquals(1,store.activeRules(row.pkg).size());
        assertEquals(1,store.customSkipRules().size());
    }

    @Test public void failedAddPauseAndDeleteDoNotLeakThroughOtherStoresOrLaterWrites() throws Exception {
        CustomSkipRule row=new CustomSkipRule("example.read","","splash","","跳过广告","");
        assertTrue(store.activeRules().isEmpty());
        String key="custom-skip-rules";
        failWrite(ledger,()->store.saveCustomSkipRules(Collections.singletonList(row)));
        assertFalse(ledger.contains(key));
        assertTrue(store.activeRules().isEmpty());
        assertTrue(new Store(app).activeRules().isEmpty());
        assertFalse(reopen(ledger).contains(key));

        store.saveCustomSkipRules(Collections.singletonList(row));
        CustomSkipRule saved=store.customSkipRules().get(0);
        String previous=ledger.getString(key,null);
        for(boolean pause:new boolean[]{true,false}){
            failWrite(ledger,()->{
                if(pause)store.setLocalRulePaused(saved,true);
                else store.saveCustomSkipRules(Collections.emptyList());
            });
            assertSame(saved,store.activeRules(row.pkg).get(0));
            assertFalse(new Store(app).activeRules(row.pkg).get(0).paused);
            assertEquals(previous,reopen(ledger).getString(key,null));
        }
        store.setLocalRulePaused(saved,true);
        assertTrue(new Store(app).activeRules().isEmpty());
    }

    @Test public void failedSourceSaveRestoresAbsentKeyAndLastConfirmedSnapshot() throws Exception {
        SharedPreferences sources=app.getSharedPreferences("community-rules",0);
        JSONObject next=CommunityRules.all(app).put("local",new JSONObject().put("enabled",true));
        failWrite(sources,()->CommunityRules.save(app,next));
        assertFalse(reopen(sources).contains("sources"));
        CommunityRules.save(app,next);
        String previous=CommunityRules.saved(app);
        next.remove("local");
        failWrite(sources,()->CommunityRules.save(app,next));
        assertEquals(previous,CommunityRules.saved(app));
        assertEquals(previous,reopen(sources).getString("sources",null));
    }

    @Test public void staleEditAndStalePauseCannotOverwriteANewerSelection() throws Exception {
        CustomSkipRule first=new CustomSkipRule("example.read","","splash","","跳过广告","");
        CustomSkipRule other=new CustomSkipRule("example.feed","","splash","","跳过广告","");
        store.saveCustomSkipRules(List.of(first));
        List<CustomSkipRule> opened=store.customSkipRules();
        Store concurrent=new Store(app);
        concurrent.setLocalRulePaused(concurrent.customSkipRules().get(0),true);
        IllegalStateException stale=assertThrows(IllegalStateException.class,
                ()->store.saveCustomSkipRules(opened,List.of(first,other)));
        assertEquals("规则已更新，请返回后重试",stale.getMessage());
        assertTrue(store.customSkipRules().get(0).paused);
        List<CustomSkipRule> paused=store.customSkipRules();
        concurrent.saveCustomSkipRules(paused,List.of(other));
        assertThrows(IllegalStateException.class,()->store.setLocalRulePaused(paused.get(0),false));
        assertEquals("example.feed",new Store(app).activeRules().get(0).pkg);
    }

    @Test public void racingPauseAndEditCommitExactlyOneSnapshot() throws Exception {
        CustomSkipRule first=new CustomSkipRule("example.read","","splash","","跳过广告","");
        CustomSkipRule other=new CustomSkipRule("example.feed","","splash","","跳过广告","");
        store.saveCustomSkipRules(List.of(first));
        Store second=new Store(app);
        List<CustomSkipRule> opened=store.customSkipRules();
        CustomSkipRule selected=second.customSkipRules().get(0);
        CyclicBarrier ready=new CyclicBarrier(2);
        ExecutorService workers=Executors.newFixedThreadPool(2);
        try{
            Future<Boolean> pause=workers.submit(()->{
                ready.await(5,TimeUnit.SECONDS);
                try{second.setLocalRulePaused(selected,true);return true;}
                catch(IllegalStateException stale){return false;}
            });
            Future<Boolean> edit=workers.submit(()->{
                ready.await(5,TimeUnit.SECONDS);
                try{store.saveCustomSkipRules(opened,List.of(first,other));return true;}
                catch(IllegalStateException stale){return false;}
            });
            boolean paused=pause.get(5,TimeUnit.SECONDS);
            assertNotEquals(paused,edit.get(5,TimeUnit.SECONDS));
            List<CustomSkipRule> saved=CustomSkipRule.parse(reopen(ledger).getString("custom-skip-rules",""));
            assertEquals(paused?1:2,saved.size());
            assertEquals(paused,saved.get(0).paused);
        }finally{workers.shutdownNow();}
    }

    @Test public void failedPrepareDoesNotCreateAPhantomAndFailedFinishKeepsTheOriginal() throws Exception {
        Rule rule=store.allRules().get(0);
        String label=rule.targets.get(0);
        failWrite(ledger,()->store.prepare(rule,label,true,false));
        assertTrue(store.restorable().isEmpty());
        assertTrue(new Store(app).restorable().isEmpty());
        assertFalse(reopen(ledger).contains("journal"));
        String id=store.prepare(rule,label,true,false);
        failWrite(ledger,()->store.finish(id,"restored","模拟回读写入失败"));
        JSONObject pending=new Store(app).restorable().get(0);
        assertEquals(id,pending.getString("id"));
        assertTrue(pending.getBoolean("before"));
        assertEquals("pending",pending.getString("status"));
        assertEquals(pending.toString(),new JSONArray(reopen(ledger).getString("journal","[]")).getJSONObject(0).toString());
    }

    @Test public void realCleanerCheckpointFailureLeavesNeitherAClickNorAnOrphanedScan() throws Exception {
        UiDriverTest fixture=new UiDriverTest();
        fixture.setup();
        var cleaner=Robolectric.buildService(CleanerService.class).create();
        try{
            String label="个性化推荐";
            AccessibilityNodeInfo target=fixture.row(label,100,true);
            UiDriver.Found found=fixture.driver.find(label);
            JSONObject item=new JSONObject().put("status","checking");
            JSONArray scan=new JSONArray().put(item);
            store.save("scan",scan);
            String old=scan.toString();
            failWrite(ledger,()->ReflectionHelpers.callInstanceMethod(cleaner.get(),"inspectTarget",
                    from(Store.class,store),from(Policy.class,store.policy()),from(UiDriver.class,fixture.driver),
                    from(UiDriver.Found.class,found),from(int.class,1),from(JSONObject.class,item),from(JSONArray.class,scan)));
            assertTrue(shadowOf(target).getPerformedActions().isEmpty());
            assertTrue(target.isChecked());
            assertFalse(item.has("journalId"));
            assertFalse(item.has("before"));
            assertEquals("checking",item.getString("status"));
            assertEquals(old,new Store(app).read("scan").toString());
            assertTrue(new Store(app).restorable().isEmpty());
            SharedPreferences next=reopen(ledger);
            assertEquals(old,next.getString("scan",null));
            assertFalse(next.contains("journal"));

            shadowOf(target).setOnPerformActionListener((action,args)->{
                SharedPreferences disk=reopen(ledger);
                assertTrue(disk.getString("journal","").contains(item.optString("journalId")));
                assertTrue(disk.getString("scan","").contains("write_prepared"));
                return false;
            });
            assertThrows(UiDriver.Halt.class,()->fixture.driver.set(found,false,()->
                    store.prepare(fixture.rule,label,true,false,scan,id->{
                        CleanerService.put(item,"journalId",id);
                        CleanerService.put(item,"reason","write_prepared");
                    })));
            assertEquals(1,shadowOf(target).getPerformedActions().size());
            assertTrue(new Store(app).restorable().get(0).getBoolean("before"));
        }finally{
            cleaner.destroy();
            fixture.service.onDestroy();
        }
    }
}

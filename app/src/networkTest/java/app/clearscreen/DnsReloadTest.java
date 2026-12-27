package app.clearscreen;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34)
public class DnsReloadTest {
    private final Context app=RuntimeEnvironment.getApplication();
    private final DnsSources db=new DnsSources(app);
    private ServiceController<AdFilterService> controller;
    private AdFilterService filter;
    private List<DnsSources.Source> rows;

    @Before public void start() throws Exception {
        for(String key:List.of("A","B","C"))
            assertTrue(db.confirm(db.previewText(key,key.toLowerCase(java.util.Locale.ROOT)+".example.com"),true));
        rows=db.list();
        controller=Robolectric.buildService(AdFilterService.class).create();
        filter=controller.get();
        AdFilterService.active=filter;
        ReflectionHelpers.setField(filter,"sourceStore",db);
        ReflectionHelpers.callInstanceMethod(filter,"loadSources");
        assertEquals("A",AdFilterService.sourceFor("a.example.com"));
        assertEquals("B",AdFilterService.sourceFor("b.example.com"));
    }

    @After public void close(){if(controller!=null)controller.destroy();}

    private void reload() throws Exception {
        ReflectionHelpers.callInstanceMethod(filter,"reloadIfChanged");
        ExecutorService worker=ReflectionHelpers.getField(filter,"listWorker");
        worker.submit(()->{}).get(5,TimeUnit.SECONDS);
    }

    private void damage(String sql,Object... args) {
        File file=new File(app.getNoBackupFilesDir(),"user-dns-sources-v1.db");
        try(SQLiteDatabase bad=SQLiteDatabase.openDatabase(file.getPath(),null,SQLiteDatabase.OPEN_READWRITE)){
            bad.execSQL(sql,args);
        }
    }

    @Test public void pauseDropsOldPolicyEvenWhenAnotherSourceFailsIntegrityAndRetryIsBounded() throws Exception {
        damage("UPDATE parts SET body=? WHERE source=?","x.example.com".getBytes(StandardCharsets.UTF_8),rows.get(1).id);
        assertThrows(IOException.class,db::enabledTexts);
        assertTrue(db.setEnabled(rows.get(0),false));
        reload();
        assertEquals("",AdFilterService.sourceFor("a.example.com"));
        assertEquals("",AdFilterService.sourceFor("b.example.com"));
        assertEquals("C",AdFilterService.sourceFor("c.example.com"));
        assertTrue(AdFilterService.sourceStatus().contains("B"));
        assertTrue(AdFilterService.sourceStatus().contains("未载入"));
        assertNotEquals(db.revision(),(long)ReflectionHelpers.getField(filter,"loadedRevision"));
        for(int i=0;i<100;i++)ReflectionHelpers.callInstanceMethod(filter,"reloadIfChanged");
        assertEquals(1,(int)ReflectionHelpers.getField(filter,"failedLoads"));
        for(int pass=0;pass<2;pass++){
            ReflectionHelpers.setField(filter,"retrySourcesAt",0L);
            reload();
        }
        assertEquals(Long.MAX_VALUE,(long)ReflectionHelpers.getField(filter,"retrySourcesAt"));
        assertTrue(db.remove(rows.get(1)));
        reload();
        assertEquals(db.revision(),(long)ReflectionHelpers.getField(filter,"loadedRevision"));
        assertEquals("C",AdFilterService.sourceFor("c.example.com"));
        assertFalse(AdFilterService.sourceStatus().contains("未载入"));
    }

    @Test public void removeDropsOldPolicyAndAParseFailureDoesNotDiscardUnrelatedSources() throws Exception {
        assertTrue(db.confirm(db.previewText("B","! no usable domains"),true));
        assertTrue(db.remove(rows.get(0)));
        reload();
        assertEquals("",AdFilterService.sourceFor("a.example.com"));
        assertEquals("",AdFilterService.sourceFor("b.example.com"));
        assertEquals("C",AdFilterService.sourceFor("c.example.com"));
        assertTrue(AdFilterService.sourceStatus().contains("B"));
    }

    @Test public void failedDatabaseSnapshotDropsAllStaleExtrasAndKeepsBuiltinAndUserFilters() throws Exception {
        assertTrue(db.remove(rows.get(0)));
        damage("DELETE FROM versions WHERE source=?",rows.get(1).id);
        reload();
        assertEquals("",AdFilterService.sourceFor("a.example.com"));
        assertEquals("",AdFilterService.sourceFor("c.example.com"));
        DomainList.Collection extras=ReflectionHelpers.getField(filter,"extra");
        FilterStore settings=new FilterStore(app);
        assertTrue(settings.blockHost("custom.example.com",false));
        DomainRules builtin=new DomainRules("builtin.example.com");
        assertEquals(FilterStore.Match.BUILTIN,settings.match("builtin.example.com",builtin,extras));
        assertEquals(FilterStore.Match.CUSTOM,settings.match("custom.example.com",builtin,extras));
        assertEquals(FilterStore.Match.NONE,settings.match("a.example.com",builtin,extras));
    }
}

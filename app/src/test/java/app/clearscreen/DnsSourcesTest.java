package app.clearscreen;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={24,34})
public class DnsSourcesTest {
    private final Context app=RuntimeEnvironment.getApplication();
    private final DnsSources db=new DnsSources(app);

    private static class Stream extends ByteArrayInputStream {
        boolean closed;
        Stream(byte[] bytes){super(bytes);}
        Stream(String raw){this(raw.getBytes(StandardCharsets.UTF_8));}
        @Override public void close(){closed=true;}
    }
    private File file(){return new File(app.getNoBackupFilesDir(),"user-dns-sources-v1.db");}
    private DnsSources.Source first() throws Exception {return new DnsSources(app).list().get(0);}

    @Test public void revisionIsMemoryOnlyAndCancelledPreviewLeavesOldPreferencesAlone() throws Exception {
        FilterStore old=new FilterStore(app);
        old.blockHost("ad.example.com",false);
        old.allow("ad.example.com",true);
        old.setBypassedApps(Set.of("example.chat"));
        old.setKeepDomainDetails(true);
        old.counters(9,3,List.of("old.example.com"));
        long before=db.revision();
        assertFalse(file().exists());
        assertEquals(before,new DnsSources(app).revision());
        assertFalse(file().exists());
        String raw="\ufeff# 示例\r\nalpha.example\r\nbeta.example\n";
        Stream input=new Stream(raw);
        DnsSources.Preview p=db.previewFile("  来源一  ",input);
        assertTrue(input.closed);
        assertNull(p.previous);
        assertEquals(raw,p.raw);
        assertEquals(raw.getBytes(StandardCharsets.UTF_8).length,p.bytes);
        assertTrue(db.list().isEmpty());
        assertEquals(before,db.revision());
        assertTrue(db.confirm(p,true));
        assertEquals(before+1,new DnsSources(app).revision());
        assertEquals(raw,new DnsSources(app).raw(first()));
        assertEquals(Map.of("来源一",raw),db.enabledTexts());
        assertTrue(db.remove(first()));
        assertTrue(db.list().isEmpty());
        assertTrue(old.customHost("ad.example.com"));
        assertTrue(old.allowsHost("ad.example.com"));
        assertEquals(Set.of("example.chat"),old.bypassedApps());
        assertEquals(List.of("old.example.com"),old.recent());
        assertEquals(3,old.blocked());
        assertEquals(9,old.queried());
    }

    @Test public void distinctSourcesKeepIndependentRollbackHistoryAndDisabledState() throws Exception {
        assertTrue(db.confirm(db.previewText("A","a1"),true));
        assertTrue(db.confirm(db.previewText("B","b1"),true));
        DnsSources.Source a=first();
        assertEquals(1,a.version);
        assertFalse(a.canRollback);
        assertTrue(db.confirm(db.previewFile(a,new Stream("a2")),false));
        assertEquals(Map.of("B","b1"),db.enabledTexts());
        DnsSources.Source current=first();
        assertEquals(a.id,current.id);
        assertTrue(current.canRollback);
        assertEquals("a1",db.previousRaw(current));
        assertEquals("a2",db.raw(current));
        assertThrows(IOException.class,()->db.raw(a));
        DnsSources.Preview same=db.previewText("A","a2");
        long revision=db.revision();
        assertFalse(same.changed);
        assertTrue(db.confirm(same,false));
        assertEquals(revision,db.revision());
        assertEquals("a1",db.previousRaw(first()));
        assertTrue(db.rollback(current));
        assertFalse(db.rollback(current));
        assertFalse(first().enabled);
        assertFalse(first().canRollback);
        assertEquals("a1",db.raw(first()));
        assertTrue(db.confirm(db.previewText("A","a3"),true));
        assertEquals(3,first().version);
        assertEquals(1,first().previousVersion);
        assertEquals(Map.of("A","a3","B","b1"),db.enabledTexts());
        assertTrue(db.remove(first()));
        assertEquals(Map.of("B","b1"),db.enabledTexts());
        try(SQLiteDatabase database=SQLiteDatabase.openDatabase(file().getPath(),null,SQLiteDatabase.OPEN_READONLY)){
            for(String table:List.of("sources","versions","parts"))
                try(Cursor c=database.rawQuery("SELECT count(1) FROM "+table,null)){
                    assertTrue(c.moveToFirst());
                    assertEquals(1,c.getInt(0));
                }
        }
    }

    @Test public void stalePreviewsCannotRestoreRemovedRowsOrUndoANewerToggle() throws Exception {
        DnsSources.Preview initial=db.previewText("A","v1");
        assertTrue(db.confirm(initial,true));
        assertFalse(db.confirm(initial,true));
        DnsSources.Preview stale=db.previewText("A","v2");
        DnsSources.Source first=first();
        assertTrue(new DnsSources(app).setEnabled(first,false));
        assertFalse(db.confirm(stale,true));
        assertFalse(db.remove(first));
        assertFalse(db.setEnabled(first,true));
        assertTrue(db.remove(first()));
        assertTrue(db.confirm(db.previewText("A","v3"),true));
        assertFalse(db.confirm(stale,true));
        assertNotEquals(first.id,first().id);
        assertEquals("v3",db.raw(first()));
    }

    @Test public void onlyOneWriterCanConfirmTheSameReviewedState() throws Exception {
        assertTrue(db.confirm(db.previewText("A","v1"),true));
        DnsSources other=new DnsSources(app);
        DnsSources.Preview left=db.previewText("A","v2");
        DnsSources.Preview right=other.previewText("A","v3");
        CountDownLatch start=new CountDownLatch(1);
        ExecutorService workers=Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> a=workers.submit(()->{start.await();return db.confirm(left,true);});
            Future<Boolean> b=workers.submit(()->{start.await();return other.confirm(right,false);});
            long before=db.revision();
            start.countDown();
            assertNotEquals(a.get(8,TimeUnit.SECONDS),b.get(8,TimeUnit.SECONDS));
            assertEquals(before+1,other.revision());
            assertEquals("v1",db.previousRaw(first()));
            assertEquals(first().enabled?"v2":"v3",db.raw(first()));
        } finally {workers.shutdownNow();}
    }

    @Test public void invalidBinaryTruncatedOversizedAndUnsafeAddressesAreRejected() throws Exception {
        for(byte[] bad:List.of(new byte[0],new byte[]{65,0,66},new byte[]{(byte)0xff},
                new byte[DnsSources.MAX_BYTES+1])){
            Stream input=new Stream(bad);
            assertThrows(IOException.class,()->db.previewFile("A",input));
            assertTrue(input.closed);
        }
        assertThrows(IOException.class,()->DnsSources.read(new Stream("abc"),5,Long.MAX_VALUE));
        assertThrows(IOException.class,()->db.previewText("A","中".repeat(DnsSources.MAX_BYTES/3+1)));
        assertThrows(IOException.class,()->db.previewText("A","bad\ud800"));
        for(String bad:List.of("http://example.invalid", "file:///secret","https://a:b@example.invalid",
                "https://example.invalid#private", "https://example.invalid:99999/data","https:///none"))
            assertThrows(IOException.class,()->DnsSources.https(bad));
        assertTrue(db.list().isEmpty());
        if(!app.getResources().getBoolean(R.bool.network_filter_available))
            assertThrows(IOException.class,()->db.previewHttps("A","https://example.invalid/private"));
    }

    @Test @Config(sdk=34) public void aggregateByteLimitIsTransactionalWithoutACountCap() throws Exception {
        String large="A".repeat(DnsSources.MAX_BYTES);
        for(int i=0;i<3;i++)assertTrue(db.confirm(db.previewText("large"+i,large),true));
        assertEquals(large,db.raw(first()));
        long revision=db.revision();
        assertThrows(IOException.class,()->db.confirm(db.previewText("extra","one"),true));
        assertEquals(revision,db.revision());
        assertEquals(3,db.list().size());
        assertTrue(db.confirm(db.previewText("large0","small"),true));
        for(int i=0;i<14;i++)assertTrue(db.confirm(db.previewText("tiny"+i,"a"),false));
        assertEquals(17,db.list().size());
        assertThrows(IOException.class,()->db.rollback(first()));
        assertEquals("small",db.raw(first()));
        assertEquals(large,db.previousRaw(first()));
    }

    @Test @Config(sdk=34) public void damagedBackupCannotReplaceAWorkingText() throws Exception {
        assertTrue(db.confirm(db.previewText("A","old"),true));
        assertTrue(db.confirm(db.previewText("A","new"),true));
        DnsSources.Source saved=first();
        try(SQLiteDatabase database=SQLiteDatabase.openDatabase(file().getPath(),null,SQLiteDatabase.OPEN_READWRITE)){
            database.execSQL("UPDATE parts SET body=? WHERE version=1",new Object[]{"bad".getBytes(StandardCharsets.UTF_8)});
        }
        assertThrows(IOException.class,()->db.rollback(saved));
        assertEquals("new",db.raw(saved));
        assertEquals(2,first().version);
    }
}

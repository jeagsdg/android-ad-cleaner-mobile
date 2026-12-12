package app.clearscreen;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,shadows=CommunityCatalogTransportTest.Mirrors.class)
public class CommunityCatalogTransportTest {
    @Implements(value=GithubReleaseFiles.class,isInAndroidSdk=false)
    public static class Mirrors {
        static final List<String> calls = new ArrayList<>();
        static byte[] data;
        @Implementation protected static byte[] readDirect(String path,boolean api,int limit) throws IOException {
            assertEquals("0-update/community-v1.json",path);
            assertEquals(CommunityCatalog.LIMIT,limit);
            calls.add(api?"api":"raw");
            if (api) throw new IOException("offline test");
            return "{}".getBytes(StandardCharsets.UTF_8);
        }
        @Implementation protected static byte[] readArchiveEntry(String path,int limit) throws IOException {
            assertEquals(CommunityCatalog.PATH,path);
            calls.add("archive");
            if(data==null)throw new IOException("network unavailable");
            return data;
        }
    }
    @Test public void apiFailureAndInvalidRawCopyUseTheSameBoundedArchiveAndNeverInstall() throws Exception {
        android.content.Context app=RuntimeEnvironment.getApplication();
        Mirrors.calls.clear();
        Mirrors.data = CommunityCatalogTest.sample(1,"跳过").toString().getBytes(StandardCharsets.UTF_8);
        CommunityCatalog catalog = CommunityCatalog.refresh(app);
        assertEquals(List.of("api","raw","archive"),Mirrors.calls);
        assertEquals(501,catalog.version);
        assertTrue(CommunityRules.all(app).length()==0);
        assertTrue(CommunityCatalog.confirm(app,catalog.previews(app).get(0),true));
        Mirrors.data=null;
        assertThrows(IOException.class,()->CommunityCatalog.refresh(app));
        assertEquals(501,CommunityCatalog.current(app).version);
        assertEquals(1,new Store(app).activeRules("example.reader").size());
    }
}

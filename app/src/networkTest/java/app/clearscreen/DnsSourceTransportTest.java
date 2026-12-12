package app.clearscreen;

import android.content.Context;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.List;
import javax.net.ssl.HttpsURLConnection;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28)
public class DnsSourceTransportTest {
    private static final String ADDRESS="https://example.invalid/list?token=do-not-log";

    private static class Connection extends HttpsURLConnection {
        boolean disconnected,read;
        int status=200;
        String redirect;
        byte[] content="原文\r\n#test\n".getBytes(StandardCharsets.UTF_8);
        long length=content.length;
        Connection(URL url){super(url);}
        public void connect(){}
        public void disconnect(){disconnected=true;}
        public boolean usingProxy(){return false;}
        public String getCipherSuite(){return "fixture";}
        public Certificate[] getLocalCertificates(){return null;}
        public Certificate[] getServerCertificates(){return null;}
        public int getResponseCode(){return status;}
        public long getContentLengthLong(){return length;}
        public String getHeaderField(String key){return "Location".equals(key)?redirect:null;}
        public InputStream getInputStream(){read=true;return new ByteArrayInputStream(content);}
    }

    @Test public void redirectRemainsHttpsAndRawTextIsUnmodified() throws Exception {
        List<Connection> calls=new ArrayList<>();
        String result=DnsSourceTransport.fetch(ADDRESS,url->{
            Connection c=new Connection(url);
            if(calls.isEmpty()){c.status=302;c.redirect="/v2";}
            calls.add(c);
            return c;
        });
        assertEquals(2,calls.size());
        assertEquals("https://example.invalid/v2",calls.get(1).getURL().toExternalForm());
        assertEquals("原文\r\n#test\n",result);
        for(Connection c:calls){
            assertTrue(c.disconnected);
            assertFalse(c.getInstanceFollowRedirects());
            assertFalse(c.getUseCaches());
            assertTrue(c.getConnectTimeout()>0);
            assertTrue(c.getReadTimeout()>0);
        }
    }

    @Test public void invalidRedirectIncompleteOrLargeDataFailsClosedAndDoesNotRevealAddress() {
        for(String mode:List.of("downgrade","credentials","oversize","truncated","partial","loop","unavailable")){
            List<Connection> calls=new ArrayList<>();
            IOException failure=assertThrows(IOException.class,()->DnsSourceTransport.fetch(ADDRESS,url->{
                if("unavailable".equals(mode))throw new IOException("failed "+url);
                Connection c=new Connection(url);
                calls.add(c);
                switch(mode){
                    case "downgrade":c.status=302;c.redirect="http://example.invalid";break;
                    case "credentials":c.status=301;c.redirect="https://token@other.invalid";break;
                    case "oversize":c.length=DnsSources.MAX_BYTES+1;break;
                    case "truncated":c.length+=5;break;
                    case "partial":c.status=206;break;
                    case "loop":c.status=307;c.redirect="/loop";break;
                }
                return c;
            }));
            assertFalse(failure.getMessage().contains("do-not-log"));
            assertTrue(calls.stream().allMatch(c->c.disconnected));
            if(!"truncated".equals(mode))assertTrue(calls.stream().noneMatch(c->c.read));
            assertTrue(calls.size()<=5);
        }
    }

    @Implements(value=DnsSourceTransport.class,isInAndroidSdk=false)
    public static class Fixture {
        static int calls;
        static String text;
        @Implementation protected static String fetch(String address)throws IOException{
            calls++;
            assertEquals(ADDRESS,address);
            if(text==null)throw new IOException("模拟断网");
            return text;
        }
    }

    @Test @Config(shadows=Fixture.class)
    public void refreshCanOnlyChangeStorageAfterConfirmationAndNeverRunsImplicitly() throws Exception {
        Context app=RuntimeEnvironment.getApplication();
        DnsSources db=new DnsSources(app);
        Fixture.calls=0;
        Fixture.text="v1";
        assertTrue(db.list().isEmpty());
        assertEquals(0,Fixture.calls);
        DnsSources.Preview first=db.previewHttps("用户来源",ADDRESS);
        assertTrue(db.list().isEmpty());
        assertTrue(db.confirm(first,false));
        DnsSources.Source s=db.list().get(0);
        assertTrue(s.remote);
        assertEquals(ADDRESS,s.url);
        assertTrue(new DnsSources(app).enabledTexts().isEmpty());
        assertEquals(1,Fixture.calls);
        Fixture.text=null;
        assertThrows(IOException.class,()->db.refresh(s));
        assertEquals("v1",db.raw(s));
        Fixture.text="v2";
        DnsSources.Preview pending=db.refresh(s);
        assertEquals("v1",db.raw(s));
        assertEquals("v2",pending.raw);
        assertTrue(db.confirm(pending,s.enabled));
        assertFalse(db.list().get(0).enabled);
        assertEquals("v1",db.previousRaw(db.list().get(0)));
        assertThrows(IOException.class,()->db.refresh(s));
        assertEquals(3,Fixture.calls);
        assertFalse(new Store(app).export().contains("do-not-log"));
    }
}

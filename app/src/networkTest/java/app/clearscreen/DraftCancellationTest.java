package app.clearscreen;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.security.cert.Certificate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.HttpsURLConnection;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=34)
public class DraftCancellationTest {
    private static final class Fake extends HttpsURLConnection {
        final CountDownLatch starting=new CountDownLatch(1),disconnected=new CountDownLatch(1);
        final ByteArrayOutputStream payload=new ByteArrayOutputStream();
        int opened;
        Fake()throws Exception{super(new URL("https://service.invalid/v1/chat/completions"));}
        URL address()throws Exception{
            return new URL(null,getURL().toString(),new URLStreamHandler(){
                @Override protected URLConnection openConnection(URL url){opened++;return Fake.this;}
            });
        }
        @Override public void connect(){}
        @Override public void disconnect(){disconnected.countDown();}
        @Override public boolean usingProxy(){return false;}
        @Override public String getCipherSuite(){return "";}
        @Override public Certificate[] getLocalCertificates(){return null;}
        @Override public Certificate[] getServerCertificates(){return null;}
        @Override public OutputStream getOutputStream()throws IOException {
            starting.countDown();
            try{if(!disconnected.await(5,TimeUnit.SECONDS))throw new IOException("test timeout");}
            catch(InterruptedException e){throw new InterruptedIOException();}
            return payload;
        }
    }
    private static void submit(AiRuleDraft.Call call,Fake transport)throws Exception{
        call.execute(transport.address(),"dummy","example","example.video","跳过广告");
    }
    @Test public void cancelBeforeWorkerStartsNeverOpensTransport()throws Exception{
        Fake transport=new Fake();
        AiRuleDraft.Call call=new AiRuleDraft.Call();
        call.cancel();
        assertThrows(InterruptedIOException.class,()->submit(call,transport));
        assertEquals(0,transport.opened);
    }
    @Test public void cancelBeforeUploadStopsRealRequestBody()throws Exception{
        Fake transport=new Fake();
        AiRuleDraft.Call call=new AiRuleDraft.Call();
        AtomicReference<Throwable> failed=new AtomicReference<>();
        Thread worker=new Thread(()->{try{submit(call,transport);}catch(Exception e){failed.set(e);}});
        worker.start();assertTrue(transport.starting.await(5,TimeUnit.SECONDS));call.cancel();worker.join(3000);
        assertFalse(worker.isAlive());assertTrue(failed.get() instanceof InterruptedIOException);
        assertEquals(0,transport.payload.size());assertFalse(transport.getInstanceFollowRedirects());
    }
    @Test public void overallTimeoutDisconnectsEvenWhileOutputIsBlocked()throws Exception{
        Fake transport=new Fake();
        assertThrows(InterruptedIOException.class,()->submit(new AiRuleDraft.Call(150),transport));
        assertTrue(transport.disconnected.await(2,TimeUnit.SECONDS));
        assertEquals(0,transport.payload.size());
    }
}

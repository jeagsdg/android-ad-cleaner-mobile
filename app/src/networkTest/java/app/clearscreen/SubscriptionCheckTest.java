package app.clearscreen;

import android.content.Context;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34)
public class SubscriptionCheckTest {
    private final Context app=RuntimeEnvironment.getApplication();

    private static class Fake extends HttpsURLConnection {
        final CountDownLatch closed=new CountDownLatch(1);
        Fake(URL url){super(url);}
        @Override public void connect(){}
        @Override public void disconnect(){closed.countDown();}
        @Override public boolean usingProxy(){return false;}
        @Override public String getCipherSuite(){return "";}
        @Override public Certificate[] getLocalCertificates(){return null;}
        @Override public Certificate[] getServerCertificates(){return null;}
        @Override public int getResponseCode()throws IOException{return 200;}
        @Override public InputStream getInputStream(){
            return new ByteArrayInputStream("{id:7,version:9}".getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void waitFor(CountDownLatch signal) throws IOException {
        try { if(!signal.await(5,TimeUnit.SECONDS))throw new IOException("test gate timed out"); }
        catch(InterruptedException ex){Thread.currentThread().interrupt();throw new IOException(ex);}
    }

    private static String url(String name){return "https://"+name+".invalid/rules";}
    private static JSONObject row()throws Exception {
        return new JSONObject().put("enabled",true).put("checkUpdates",true).put("id",7).put("version",1);
    }

    @Test public void rechecksAuthorizationIdentityAndAgeBeforeContactingEachQueuedSource() throws Exception {
        JSONObject all=CommunityRules.all(app);
        for(String key:List.of("first","removed","paused","unfollow","newid","updated","checked","readded","last"))
            all.put(url(key),row());
        CommunityRules.save(app,all);
        CountDownLatch started=new CountDownLatch(1),resume=new CountDownLatch(1);
        List<String> opened=new CopyOnWriteArrayList<>();
        ExecutorService worker=Executors.newSingleThreadExecutor();
        try{
            Future<?> done=worker.submit(()->SourceChecks.check(app,(url,allowed)->
                    SubscriptionFetch.get(url,allowed,location->{
                        opened.add(location.toString());
                        return new Fake(location){
                            @Override public int getResponseCode()throws IOException{
                                if(location.getHost().equals("first.invalid")){
                                    started.countDown();
                                    waitFor(resume);
                                    return 404;
                                }
                                return 200;
                            }
                        };
                    },10_000),()->{}));
            assertTrue(started.await(5,TimeUnit.SECONDS));
            JSONObject latest=CommunityRules.all(app);
            latest.remove(url("removed"));
            latest.remove(url("readded"));
            latest.getJSONObject(url("paused")).put("enabled",false);
            latest.getJSONObject(url("unfollow")).put("checkUpdates",false);
            latest.getJSONObject(url("newid")).put("id",8);
            latest.getJSONObject(url("updated")).put("version",4);
            latest.getJSONObject(url("checked")).put("checked",System.currentTimeMillis());
            CommunityRules.save(app,latest);
            latest.put(url("readded"),row());
            CommunityRules.save(app,latest);
            resume.countDown();
            done.get(5,TimeUnit.SECONDS);
            assertEquals(List.of(url("first"),url("last")),opened);
            JSONObject saved=CommunityRules.all(app);
            assertFalse(saved.has(url("removed")));
            assertFalse(saved.getJSONObject(url("newid")).has("checked"));
            assertFalse(saved.getJSONObject(url("readded")).has("checked"));
            assertFalse(saved.getJSONObject(url("first")).has("available"));
            assertTrue(saved.getJSONObject(url("first")).getLong("checked")>0);
            assertEquals(9,saved.getJSONObject(url("last")).getInt("available"));
            assertEquals(1,saved.getJSONObject(url("last")).getInt("version"));
        }finally{resume.countDown();worker.shutdownNow();}
    }

    @Test public void revokingAnActiveSourceDisconnectsItsBlockedResponseAndPreventsWriteback() throws Exception {
        CommunityRules.save(app,CommunityRules.all(app).put(url("first"),row()));
        CountDownLatch started=new CountDownLatch(1);
        Fake blocked=new Fake(new URL(url("first"))){
            @Override public int getResponseCode()throws IOException{
                started.countDown();
                waitFor(closed);
                return 200;
            }
        };
        ExecutorService worker=Executors.newSingleThreadExecutor();
        try{
            Future<?> done=worker.submit(()->SourceChecks.check(app,(address,allowed)->
                    SubscriptionFetch.get(address,allowed,location->blocked,10_000),()->fail("stale update")));
            assertTrue(started.await(5,TimeUnit.SECONDS));
            JSONObject latest=CommunityRules.all(app);
            latest.getJSONObject(url("first")).put("checkUpdates",false);
            CommunityRules.save(app,latest);
            assertTrue(blocked.closed.await(3,TimeUnit.SECONDS));
            done.get(3,TimeUnit.SECONDS);
            assertFalse(CommunityRules.all(app).getJSONObject(url("first")).has("checked"));
        }finally{blocked.disconnect();worker.shutdownNow();}
    }

    @Test public void cancellationBeforeOpeningAndBeforeRedirectDoesNotContactTheTarget() throws Exception {
        AtomicBoolean consent=new AtomicBoolean(false);
        AtomicInteger calls=new AtomicInteger();
        SubscriptionFetch.Opener redirects=location->{
            calls.incrementAndGet();
            return new Fake(location){
                @Override public int getResponseCode(){return 302;}
                @Override public String getHeaderField(String name){consent.set(false);return url("redirect");}
            };
        };
        assertThrows(IOException.class,()->SubscriptionFetch.get(url("first"),consent::get,redirects,5000));
        assertEquals(0,calls.get());
        consent.set(true);
        assertThrows(IOException.class,()->SubscriptionFetch.get(url("first"),consent::get,redirects,5000));
        assertEquals(1,calls.get());
    }

    @Test public void cancellationAlsoClosesAStreamWhoseReadIgnoresDisconnect() throws Exception {
        AtomicBoolean consent=new AtomicBoolean(true);
        CountDownLatch reading=new CountDownLatch(1),bodyClosed=new CountDownLatch(1);
        Fake blocked=new Fake(new URL(url("body"))){
            @Override public InputStream getInputStream(){
                return new InputStream(){
                    @Override public int read() throws IOException{
                        reading.countDown();
                        waitFor(bodyClosed);
                        return -1;
                    }
                    @Override public void close(){bodyClosed.countDown();}
                };
            }
        };
        ExecutorService worker=Executors.newSingleThreadExecutor();
        try{
            Future<?> done=worker.submit(()->assertThrows(IOException.class,
                    ()->SubscriptionFetch.get(url("body"),consent::get,u->blocked,10_000)));
            assertTrue(reading.await(5,TimeUnit.SECONDS));
            consent.set(false);
            assertTrue(bodyClosed.await(3,TimeUnit.SECONDS));
            assertEquals(0,blocked.closed.getCount());
            done.get(3,TimeUnit.SECONDS);
        }finally{bodyClosed.countDown();worker.shutdownNow();}
    }

    @Test public void totalDeadlineDisconnectsBlockingConnectionAndClosesTricklingBody() throws Exception {
        Fake blocked=new Fake(new URL(url("slow"))){
            @Override public int getResponseCode()throws IOException{waitFor(closed);return 200;}
        };
        long start=System.nanoTime();
        assertThrows(IOException.class,()->SubscriptionFetch.get(url("slow"),()->true,u->blocked,180));
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start)<3000);
        assertEquals(0,blocked.closed.getCount());
        AtomicBoolean bodyClosed=new AtomicBoolean();
        Fake trickle=new Fake(new URL(url("drip"))){
            @Override public InputStream getInputStream(){
                return new InputStream(){
                    int reads;
                    @Override public int read(){return 1;}
                    @Override public int read(byte[] data,int offset,int count){
                        if(++reads>150)return -1;
                        java.util.concurrent.locks.LockSupport.parkNanos(10_000_000L);
                        return 1;
                    }
                    @Override public void close(){bodyClosed.set(true);}
                };
            }
        };
        assertThrows(IOException.class,()->SubscriptionFetch.get(url("drip"),()->true,u->trickle,180));
        assertTrue(bodyClosed.get());
        assertEquals(0,trickle.closed.getCount());
    }
}

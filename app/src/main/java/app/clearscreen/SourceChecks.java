package app.clearscreen;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import org.json.*;

/** Opt-in update discovery; fetching a subscription never enables or installs new rules. */
final class SourceChecks {
    private SourceChecks(){}
    private static final AtomicBoolean running=new AtomicBoolean();
    private static final long DAY=24L*60*60*1000;
    private static final List<Ticket> pending=new ArrayList<>(); // guarded by CommunityRules.class

    interface Fetch { String get(String url,BooleanSupplier allowed) throws IOException; }

    private static final class Ticket {
        final String url;
        final JSONObject expected;
        volatile boolean revoked;
        Ticket(String url,JSONObject expected){this.url=url;this.expected=expected;}
        boolean current(JSONObject row){
            return !revoked&&due(row)&&Objects.equals(row.opt("id"),expected.opt("id"))
                    &&row.optInt("version")==expected.optInt("version")
                    &&row.optLong("checked")==expected.optLong("checked")
                    &&row.optString("rules").equals(expected.optString("rules"));
        }
    }

    private static boolean due(JSONObject row){
        if(row==null||!row.optBoolean("enabled")||!row.optBoolean("checkUpdates"))return false;
        long age=System.currentTimeMillis()-row.optLong("checked",0);
        return age<0||age>=DAY;
    }

    /** Called under the save lock. Removing then re-adding the same URL cannot revive an old check. */
    static void sourcesChanged(JSONObject sources){
        for(Ticket ticket:pending)if(!ticket.current(sources.optJSONObject(ticket.url)))ticket.revoked=true;
    }

    static void onForeground(MainActivity a){
        if(!a.networkFilterAvailable()||!running.compareAndSet(false,true))return;
        Context c=a.getApplicationContext();
        WeakReference<MainActivity> screen=new WeakReference<>(a);
        new Thread(()->{
            try{
                if(!c.getSharedPreferences("community-rules",0).contains("sources"))return;
                CommunityCatalog.checkSubscriptions(c);
                check(c,SubscriptionFetch::get,()->new Handler(Looper.getMainLooper()).post(()->{
                    MainActivity page=screen.get();
                    if(page!=null&&!page.isDestroyed()&&page.tab==MainActivity.COMMUNITY_RULES)page.render();
                }));
            }catch(RuntimeException ignored){}finally{running.set(false);}
        },"subscription-versions").start();
    }

    static void check(Context c,Fetch fetch,Runnable refresh){
        List<Ticket> batch=new ArrayList<>();
        synchronized(CommunityRules.class){
            JSONObject sources=CommunityRules.all(c);
            for(Iterator<String> it=sources.keys();it.hasNext();){
                String url=it.next();
                JSONObject row=sources.optJSONObject(url);
                if(url.startsWith("https://")&&due(row))batch.add(new Ticket(url,row));
            }
            pending.addAll(batch);
        }
        try{
            for(Ticket ticket:batch){
                if(Thread.currentThread().isInterrupted())break;
                if(ticket.revoked||!ticket.current(CommunityRules.all(c).optJSONObject(ticket.url)))continue;
                int version=-1;
                try{
                    JSONObject offered=SubscriptionJson.read(fetch.get(ticket.url,()->!ticket.revoked));
                    if(!ticket.expected.has("id")||ticket.expected.optLong("id")==offered.optLong("id",Long.MIN_VALUE))
                        version=offered.optInt("version",-1);
                }catch(IOException|JSONException|RuntimeException ignored){ /* Keep the installed copy. */ }
                if(Thread.currentThread().isInterrupted())break;
                try{
                    synchronized(CommunityRules.class){
                        JSONObject latest=CommunityRules.all(c),row=latest.optJSONObject(ticket.url);
                        if(!ticket.current(row))continue;
                        row.put("checked",System.currentTimeMillis());
                        if(version>=0)row.put("available",version);
                        CommunityRules.save(c,latest);
                    }
                    refresh.run();
                }catch(JSONException|IllegalStateException ignored){ /* A failed save must not stop the next source. */ }
            }
        }finally{
            synchronized(CommunityRules.class){pending.removeAll(batch);}
        }
    }
}

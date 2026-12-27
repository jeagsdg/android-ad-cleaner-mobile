package app.clearscreen;

import android.os.SystemClock;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** Four foreground packages and derived outcomes, in memory only. No page text. */
final class RecentOutcome {
    static final long LIFETIME=300_000;
    private static final class Row {
        final long visit;
        long lastSeen,splashAt,popupAt;
        boolean latestWasSplash;
        String splash="",popup="";
        Row(long visit){this.visit=visit;}
    }
    private final LinkedHashMap<String,Row> rows=new LinkedHashMap<>();
    private final android.os.Handler main=new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable cleanup=()->{
        long now=SystemClock.elapsedRealtime();
        expire(now);
        if(!rows.isEmpty())scheduleOldest(now);
    };
    private void scheduleOldest(long now){
        long oldest=now;
        for(Row row:rows.values())oldest=Math.min(oldest,row.lastSeen);
        main.postDelayed(cleanup,Math.max(1,LIFETIME+1-(now-oldest)));
    }
    void clear(){rows.clear();main.removeCallbacks(cleanup);}
    private void expire(long now){
        rows.values().removeIf(r->now-r.lastSeen>LIFETIME||now<r.lastSeen);
    }
    void visit(String pkg,long visit,long now){
        expire(now);
        if(pkg==null||pkg.isEmpty()||CustomSkipRule.protectedPackage(pkg))return;
        if(rows.isEmpty()){main.removeCallbacks(cleanup);main.postDelayed(cleanup,LIFETIME+1);}
        Row row=rows.remove(pkg);
        // A different window in the same app can be the destination of a
        // successful close. Only a new foreground visit starts a clean record.
        if(row==null||row.visit!=visit)row=new Row(visit);
        row.lastSeen=now;
        rows.put(pkg,row);
        if(rows.size()>4)rows.remove(rows.keySet().iterator().next());
    }
    List<String> recent(){
        expire(SystemClock.elapsedRealtime());
        List<String> result=new ArrayList<>(rows.keySet());
        java.util.Collections.reverse(result);
        return result;
    }
    void observe(String pkg,long visit,boolean startup,String outcome){
        Row row=rows.get(pkg);
        if(row==null||row.visit!=visit)return;
        long now=SystemClock.elapsedRealtime();
        row.lastSeen=now;
        row.latestWasSplash=startup;
        if(startup){row.splash=outcome;row.splashAt=now;}else{row.popup=outcome;row.popupAt=now;}
    }
    String latest(String pkg){
        Row row=rows.get(pkg);
        return row==null?"":read(pkg,row.latestWasSplash);
    }
    String read(String pkg,boolean startup){
        long now=SystemClock.elapsedRealtime();
        expire(now);
        Row row=rows.get(pkg);
        if(row==null||now-(startup?row.splashAt:row.popupAt)>LIFETIME)return "";
        return startup?row.splash:row.popup;
    }
}

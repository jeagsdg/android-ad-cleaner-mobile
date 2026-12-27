package app.clearscreen;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import org.json.JSONException;
import org.json.JSONObject;

/** Anonymous totals over the last thirty local calendar days. Per-app counts follow the history switch. */
final class LocalTrends {
    private static final String NAME="recent-activity-v1";
    private static final Object LOCK=new Object();
    private final SharedPreferences prefs;
    LocalTrends(Context c){prefs=c.getSharedPreferences(NAME,Context.MODE_PRIVATE);}
    static final class Span {
        long splash,popup,swipe,savedMs,missed,unconfirmed,wrong;
        long panels(){return popup-swipe;}
        long count(){return splash+popup;}
        final Map<String,Long> apps=new HashMap<>();
        final long[] histogram;
        Span(int days){histogram=new long[days];}
    }
    private static String key(Calendar c){
        return Integer.toString(c.get(Calendar.YEAR)*1000+c.get(Calendar.DAY_OF_YEAR));
    }
    private static Calendar calendar(long time){
        Calendar c=Calendar.getInstance();
        c.setTimeInMillis(time);
        return c;
    }
    private JSONObject read(String k){
        try{return new JSONObject(prefs.getString(k,"{}"));}
        catch(JSONException invalid){return new JSONObject();}
    }
    private static void increment(JSONObject data,String key,long n)throws JSONException{
        data.put(key,data.optLong(key)+n);
    }
    void record(long time,String metric,long amount,String pkg){
        record(time,metric,amount,pkg,false);
    }
    void record(long time,String metric,long amount,String pkg,boolean swipe){
        if(amount<=0)return;
        synchronized(LOCK){
            Calendar c=calendar(time);
            String date=key(c);
            JSONObject row=read(date);
            try{
                increment(row,metric,amount);
                // Older versions and the widget include swipes in the in-app subtotal.
                if(swipe&&"popup".equals(metric))increment(row,"swipe",amount);
                if(pkg!=null){
                    String field="apps:"+metric;
                    JSONObject apps=row.optJSONObject(field);
                    if(apps==null){apps=new JSONObject();row.put(field,apps);}
                    increment(apps,pkg,amount);
                }
                SharedPreferences.Editor update=prefs.edit().putString(date,row.toString());
                if(!prefs.contains(date))prune(c,update);
                update.apply();
            }catch(JSONException ignored){/* Counting never schedules another UI action. */}
        }
    }
    private boolean prune(Calendar day,SharedPreferences.Editor edit){
        Calendar boundary=(Calendar)day.clone();
        boundary.add(Calendar.DAY_OF_YEAR,-29);
        String oldest=key(boundary);
        boolean dirty=false;
        for(String k:prefs.getAll().keySet())if(k.compareTo(oldest)<0){
            edit.remove(k);
            dirty=true;
        }
        return dirty;
    }
    void removeAppDetails(){removeAppDetails(null);}
    void removeAppDetails(String mode){
        synchronized(LOCK){
            SharedPreferences.Editor edit=prefs.edit();
            for(String day:prefs.getAll().keySet()){
                JSONObject row=read(day);
                if(mode==null){
                    row.remove("apps:splash");
                    row.remove("apps:popup");
                }else row.remove("apps:"+mode);
                edit.putString(day,row.toString());
            }
            edit.apply();
        }
    }
    Span readSpan(long time,int days){
        if(days<1||days>30)throw new IllegalArgumentException("只统计最近 30 天");
        Span span=new Span(days);
        Calendar date=calendar(time);
        synchronized(LOCK){
            SharedPreferences.Editor edit=prefs.edit();
            if(prune(date,edit))edit.apply();
            for(int i=days-1;i>=0;i--){
                JSONObject row=read(key(date));
                span.splash+=row.optLong("splash");span.popup+=row.optLong("popup");
                span.swipe+=Math.min(row.optLong("popup"),Math.max(0,row.optLong("swipe")));
                span.savedMs+=row.optLong("savedMs");span.missed+=row.optLong("NO_SAFE_EXIT");
                span.unconfirmed+=row.optLong("UNCERTAIN");span.wrong+=row.optLong("MISCLICK_REPORTED");
                span.histogram[i]=row.optLong("splash")+row.optLong("popup");
                for(String field:new String[]{"apps:splash","apps:popup"}){
                    JSONObject apps=row.optJSONObject(field);
                    if(apps!=null)for(Iterator<String> it=apps.keys();it.hasNext();){
                        String name=it.next();span.apps.merge(name,apps.optLong(name),Long::sum);
                    }
                }
                date.add(Calendar.DAY_OF_YEAR,-1);
            }
        }
        return span;
    }
    static String duration(long ms){
        if(ms<1000)return ms==0?"暂无可核实记录":"不足 1 秒";
        long seconds=ms/1000;
        if(seconds<60)return seconds+" 秒";
        return seconds/60+" 分 "+seconds%60+" 秒";
    }
}

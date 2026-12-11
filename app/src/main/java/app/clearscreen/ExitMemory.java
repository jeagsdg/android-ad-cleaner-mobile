package app.clearscreen;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayList;
import java.util.List;

/** A successful resource is a search hint only. The full tree still arbitrates all targets. */
final class ExitMemory {
    private final SharedPreferences prefs;
    private static final String KEY="remember";
    private static final int LIMIT=64;
    ExitMemory(Context context){prefs=context.getSharedPreferences("exit-hints",Context.MODE_PRIVATE);}
    boolean enabled(){return prefs.getBoolean(KEY,false);}
    void enable(boolean on){
        if(!on)prefs.edit().clear().apply();
        else prefs.edit().putBoolean(KEY,true).apply();
    }
    void forget(String pkg){prefs.edit().remove(pkg).remove(pkg+"#fail").apply();}
    boolean remembers(String pkg){return enabled()&&prefs.contains(pkg);}
    String hint(String pkg,long version){
        if(!enabled()||version<0)return "";
        String value=prefs.getString(pkg,"");
        if(value.isEmpty())return "";
        String prefix=version+"|";
        if(value.startsWith(prefix))return value.substring(prefix.length());
        forget(pkg);
        return "";
    }
    void observe(String pkg,long version,String id,boolean success){
        if(!enabled()||version<0)return;
        if(success){
            if(id==null||!id.startsWith(pkg+":id/")||id.length()>180||!id.matches("[A-Za-z0-9_.]+:id/[A-Za-z0-9_]+"))return;
            if(!prefs.contains(pkg)&&prefs.getAll().size()>=LIMIT+1){
                for(String key:prefs.getAll().keySet()){
                    if(!KEY.equals(key)&&!key.endsWith("#fail")){forget(key);break;}
                }
            }
            prefs.edit().putString(pkg,version+"|"+id).remove(pkg+"#fail").apply();
        }else if(remembers(pkg)&&hint(pkg,version).equals(id)){
            if(prefs.getInt(pkg+"#fail",0)>0)forget(pkg);
            else prefs.edit().putInt(pkg+"#fail",1).apply();
        }
    }
    static List<AccessibilityNodeInfo> prioritize(List<AccessibilityNodeInfo> input,String id){
        if(id.isEmpty())return input;
        for(int i=1;i<input.size();i++){
            if(id.equals(input.get(i).getViewIdResourceName())){
                List<AccessibilityNodeInfo> ordered=new ArrayList<>(input);
                ordered.add(0,ordered.remove(i));
                return ordered;
            }
        }
        return input;
    }
}

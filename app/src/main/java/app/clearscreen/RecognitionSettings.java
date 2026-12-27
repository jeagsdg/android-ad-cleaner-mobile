package app.clearscreen;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.AtomicFile;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Explicit app-level consent. Configuration and template data remain on this device. */
final class RecognitionSettings {
    enum Mode { CAREFUL, BALANCED, ENHANCED }
    private static final String PREF="ad-recognition";
    private static final String APPROVED="visual-apps";
    private static final String DRAWN="visual-drawn:";
    private static final String SWIPE="visual-swipe:";
    private static volatile ExitReader loaded;
    private static volatile String loadedPath;
    private final Context context;
    private final SharedPreferences prefs;
    RecognitionSettings(Context context){
        this.context=context.getApplicationContext();
        prefs=this.context.getSharedPreferences(PREF,Context.MODE_PRIVATE);
    }
    Mode mode(){
        String name=prefs.getString("mode",Mode.BALANCED.name());
        try{return Mode.valueOf(name);}catch(IllegalArgumentException unknown){return Mode.BALANCED;}
    }
    void mode(Mode value){
        SharedPreferences.Editor edit=prefs.edit().putString("mode",value.name());
        if(value==Mode.ENHANCED)edit.remove("disabled-bundle");
        edit.apply();
    }
    Mode mode(String pkg){
        Mode global=mode();
        if(global==Mode.CAREFUL)return global;
        String preference=prefs.getString("mode:"+pkg,null);
        if(preference==null)return global;
        if(Mode.CAREFUL.name().equals(preference))return Mode.CAREFUL;
        if(Mode.BALANCED.name().equals(preference))return Mode.BALANCED;
        return global;
    }
    void override(String pkg,Mode value){
        prefs.edit().putString("mode:"+pkg,value==null?null:value.name()).apply();
    }
    boolean hasOverride(String pkg){return prefs.contains("mode:"+pkg);}
    boolean allowed(String pkg){
        return Build.VERSION.SDK_INT>=30 && mode(pkg)==Mode.ENHANCED
                && prefs.getStringSet(APPROVED,Collections.emptySet()).contains(pkg)
                && !CustomSkipRule.protectedPackage(pkg)
                && installation(pkg)==prefs.getLong("install:"+pkg,-2L);
    }
    boolean drawnAllowed(String pkg){
        return allowed(pkg)&&prefs.getBoolean(DRAWN+pkg,false)&&neural();
    }
    void allowDrawn(String pkg,boolean requested){
        prefs.edit().putBoolean(DRAWN+pkg,requested&&allowed(pkg)&&neural()).apply();
    }
    boolean swipeAllowed(String pkg){
        return prefs.getBoolean(SWIPE+pkg,false)&&allowed(pkg)&&neural();
    }
    void allowSwipe(String pkg,boolean enabled){
        prefs.edit().putBoolean(SWIPE+pkg,enabled&&allowed(pkg)&&neural()).apply();
    }
    long installation(String pkg){
        try{return context.getPackageManager().getPackageInfo(pkg,0).firstInstallTime;}
        catch(android.content.pm.PackageManager.NameNotFoundException|SecurityException e){return -1L;}
    }
    Set<String> approved(){
        Set<String> apps=new HashSet<>(prefs.getStringSet(APPROVED,Collections.emptySet()));
        apps.removeIf(pkg->installation(pkg)!=prefs.getLong("install:"+pkg,-2L));
        return apps;
    }
    /** All selections come from one visible confirmation. An uninstall while
     * the picker is open must not transfer permission to a replacement app. */
    int grant(java.util.Map<String,Long> selected,boolean draw,boolean swipe){
        if(Build.VERSION.SDK_INT<30||selected.isEmpty())return 0;
        Set<String> approved=new HashSet<>(prefs.getStringSet(APPROVED,Collections.emptySet()));
        SharedPreferences.Editor edit=prefs.edit();
        int count=0;
        for(java.util.Map.Entry<String,Long> item:selected.entrySet()){
            String pkg=item.getKey();
            long stamp=item.getValue();
            if(stamp<=0||CustomSkipRule.protectedPackage(pkg)||pkg.equals(context.getPackageName())
                    ||stamp!=installation(pkg))continue;
            boolean same=approved.contains(pkg)&&prefs.getLong("install:"+pkg,-2L)==stamp;
            approved.add(pkg);count++;
            edit.putLong("install:"+pkg,stamp).remove("mode:"+pkg)
                    .putBoolean(DRAWN+pkg,draw||same&&prefs.getBoolean(DRAWN+pkg,false))
                    .putBoolean(SWIPE+pkg,swipe||same&&prefs.getBoolean(SWIPE+pkg,false));
        }
        if(count!=0)edit.putStringSet(APPROVED,approved).putString("mode",Mode.ENHANCED.name())
                .remove("disabled-bundle").remove("legacy-template").apply();
        return count;
    }
    void approve(String pkg,boolean allow){
        Set<String> apps=approved();
        long stamp=installation(pkg);
        SharedPreferences.Editor update=prefs.edit();
        if(allow&&stamp>0&&!CustomSkipRule.protectedPackage(pkg)){
            if(!apps.contains(pkg))update.remove(DRAWN+pkg).remove(SWIPE+pkg);
            apps.add(pkg);update.putLong("install:"+pkg,stamp);
        }else{
            apps.remove(pkg);update.remove("install:"+pkg).remove(DRAWN+pkg).remove(SWIPE+pkg);
        }
        update.putStringSet(APPROVED,apps).apply();
    }
    private AtomicFile file(boolean neural){
        return new AtomicFile(new File(context.getNoBackupFilesDir(),neural?"exit-vision-v2.json":"exit-vision-v1.json"));
    }
    boolean installed(){return !prefs.getBoolean("disabled-bundle",false);}
    boolean neural(){return installed()&&!prefs.getBoolean("legacy-template",false);}
    void useBundle(){
        prefs.edit().remove("disabled-bundle").remove("legacy-template").apply();
    }
    private static byte[] read(InputStream stream)throws IOException{
        if(stream==null)throw new IOException("无法读取识别包");
        try(InputStream input=stream;ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[1024];
            int count;
            while((count=input.read(buf))!=-1){
                if(out.size()+count>ExitReader.LIMIT)throw new IOException("识别包超出大小限制");
                out.write(buf,0,count);
            }
            return out.toByteArray();
        }
    }
    void install(InputStream input)throws IOException{install(read(input));}
    void install(byte[] bytes)throws IOException{
        ExitReader model=new ExitReader(bytes);
        synchronized(RecognitionSettings.class){
            boolean upgraded=model.network!=null;
            AtomicFile update=file(upgraded);
            // A pack is immutable. Keep the previous generation usable until
            // its successor has been durably written and read back unchanged.
            boolean same=false;
            if(update.getBaseFile().isFile()){
                try{same=java.util.Arrays.equals(bytes,read(update.openRead()));}
                catch(IOException corrupt){same=false;}
            }
            if(!same){
                if(update.getBaseFile().exists())update.delete();
                FileOutputStream out=update.startWrite();
                try{out.write(bytes);update.finishWrite(out);}
                catch(IOException failed){update.failWrite(out);throw failed;}
                if(!java.util.Arrays.equals(bytes,read(update.openRead()))){
                    update.delete();throw new IOException("识别包写入不完整");
                }
            }
            if(!upgraded){
                SharedPreferences.Editor edit=prefs.edit();
                for(String key:prefs.getAll().keySet())if(key.startsWith(DRAWN)||key.startsWith(SWIPE))edit.remove(key);
                edit.apply();
            }
            prefs.edit().remove("disabled-bundle").putBoolean("legacy-template",!upgraded).apply();
            file(!upgraded).delete();
            loadedPath=update.getBaseFile().getAbsolutePath();
            loaded=model;
        }
    }
    ExitReader reader()throws IOException{
        synchronized(RecognitionSettings.class){
            if(!installed())throw new IOException("视觉辅助已关闭");
            boolean bundled=neural();
            AtomicFile stored=file(false);
            String path=bundled?"asset:"+ExitNetwork.PATH:stored.getBaseFile().getAbsolutePath();
            if(loaded==null||!path.equals(loadedPath)){
                // The same pinned v2 model ships in both APKs. Decode only on the
                // recognition worker after a permitted ad surface is observed.
                loaded=new ExitReader(read(bundled?context.getAssets().open("exit-vision-v2.json"):stored.openRead()));
                loadedPath=path;
            }
            return loaded;
        }
    }
    void uninstall(){
        synchronized(RecognitionSettings.class){
            file(true).delete();file(false).delete();loaded=null;loadedPath=null;
            SharedPreferences.Editor edit=prefs.edit().putString("mode",Mode.BALANCED.name()).remove(APPROVED)
                    .putBoolean("disabled-bundle",true).remove("legacy-template");
            for(String key:prefs.getAll().keySet())if(key.startsWith("install:")||key.startsWith(DRAWN)||key.startsWith(SWIPE))edit.remove(key);
            edit.apply();
        }
    }
}

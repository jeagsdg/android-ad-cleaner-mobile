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
    void mode(Mode value){prefs.edit().putString("mode",value.name()).apply();}
    boolean allowed(String pkg){
        return Build.VERSION.SDK_INT>=30 && mode()==Mode.ENHANCED
                && prefs.getStringSet(APPROVED,Collections.emptySet()).contains(pkg)
                && !CustomSkipRule.protectedPackage(pkg)
                && installation(pkg)==prefs.getLong("install:"+pkg,-2L);
    }
    private long installation(String pkg){
        try{return context.getPackageManager().getPackageInfo(pkg,0).firstInstallTime;}
        catch(android.content.pm.PackageManager.NameNotFoundException|SecurityException e){return -1L;}
    }
    Set<String> approved(){
        Set<String> apps=new HashSet<>(prefs.getStringSet(APPROVED,Collections.emptySet()));
        apps.removeIf(pkg->installation(pkg)!=prefs.getLong("install:"+pkg,-2L));
        return apps;
    }
    void approve(String pkg,boolean allow){
        Set<String> apps=approved();
        long stamp=installation(pkg);
        SharedPreferences.Editor update=prefs.edit();
        if(allow&&stamp>0&&!CustomSkipRule.protectedPackage(pkg)){
            apps.add(pkg);update.putLong("install:"+pkg,stamp);
        }else{
            apps.remove(pkg);update.remove("install:"+pkg);
        }
        update.putStringSet(APPROVED,apps).apply();
    }
    private AtomicFile file(){return new AtomicFile(new File(context.getNoBackupFilesDir(),"exit-vision-v1.json"));}
    boolean installed(){return file().getBaseFile().isFile();}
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
            AtomicFile update=file();
            FileOutputStream out=update.startWrite();
            try{out.write(bytes);update.finishWrite(out);}
            catch(IOException failed){update.failWrite(out);throw failed;}
            loadedPath=update.getBaseFile().getAbsolutePath();
            loaded=model;
        }
    }
    ExitReader reader()throws IOException{
        synchronized(RecognitionSettings.class){
            AtomicFile stored=file();
            String path=stored.getBaseFile().getAbsolutePath();
            if(loaded==null||!path.equals(loadedPath)){
                loaded=new ExitReader(read(stored.openRead()));
                loadedPath=path;
            }
            return loaded;
        }
    }
    void uninstall(){
        synchronized(RecognitionSettings.class){
            file().delete();loaded=null;loadedPath=null;
            prefs.edit().clear().putString("mode",Mode.BALANCED.name()).apply();
        }
    }
}

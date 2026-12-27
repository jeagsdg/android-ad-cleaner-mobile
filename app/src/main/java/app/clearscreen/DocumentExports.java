package app.clearscreen;

import android.annotation.TargetApi;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.widget.Toast;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** File pickers may return a slow or remote document provider. Use the
 * application context so a rotation does not cancel an accepted export. */
final class DocumentExports {
    private DocumentExports(){}
    private static final Executor IO=Executors.newSingleThreadExecutor(r->new Thread(r,"document-export"));
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    static final int LOG=19,REPORT=20,APK=21,SUPPORT=22;
    static void write(Context context,Uri uri,int kind,String report){
        Context app=context.getApplicationContext();
        IO.execute(()->notifyResult(app,save(app,uri,kind,report)));
    }
    static String save(Context app,Uri uri,int kind,String report){
        if(kind==REPORT&&report==null)return "报告预览已失效，请重新生成";
        try(OutputStream output=app.getContentResolver().openOutputStream(uri)){
            if(output==null)throw new IOException("文件未打开");
            switch(kind){
                case SUPPORT:copySupportCode(app,output);break;
                case APK:copy(new FileInputStream(app.getApplicationInfo().sourceDir),output);break;
                case REPORT:output.write(report.getBytes(StandardCharsets.UTF_8));break;
                case LOG:output.write(new Store(app).export().getBytes(StandardCharsets.UTF_8));break;
                default:throw new IOException("未知导出类型");
            }
            output.flush();
        }catch(IOException|RuntimeException failed){
            return kind==APK?"安装包保存未完成，请重试":kind==SUPPORT?"图片保存未完成，请重试":"导出未完成，请重试";
        }
        // A provider may signal failure only while closing the stream.
        return kind==APK?"安装包已保存。请用手机自带文件管理找到它并覆盖安装，无需卸载"
                :kind==SUPPORT?"赞赏码已保存":"报告已导出";
    }
    static void copySupportCode(Context app,OutputStream output)throws IOException{
        if(output==null)throw new IOException("没有可用的保存位置");
        copy(app.getAssets().open("support-code.jpg"),output);
    }
    private static void copy(InputStream source,OutputStream output)throws IOException{
        try(InputStream input=source){
            byte[] buffer=new byte[16384];
            int n;
            while((n=input.read(buffer))!=-1)output.write(buffer,0,n);
        }
    }
    private static void notifyResult(Context app,String message){
        MAIN.post(()->Toast.makeText(app,message,Toast.LENGTH_SHORT).show());
    }
    @TargetApi(29)
    static void saveToPhotos(Context context){
        Context app=context.getApplicationContext();
        IO.execute(()->{
            Uri uri=null;
            try{
                ContentValues row=new ContentValues();
                row.put(MediaStore.Images.Media.DISPLAY_NAME,"净屏-赞赏码.jpg");
                row.put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg");
                row.put(MediaStore.Images.Media.RELATIVE_PATH,Environment.DIRECTORY_PICTURES+"/净屏");
                row.put(MediaStore.Images.Media.IS_PENDING,1);
                uri=app.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,row);
                if(uri==null)throw new IOException("相册未创建图片");
                try(OutputStream out=app.getContentResolver().openOutputStream(uri)){copySupportCode(app,out);}
                ContentValues ready=new ContentValues();
                ready.put(MediaStore.Images.Media.IS_PENDING,0);
                if(app.getContentResolver().update(uri,ready,null,null)!=1)throw new IOException("相册未确认保存");
                notifyResult(app,"已保存到相册，可在微信扫一扫中选择图片");
            }catch(IOException|RuntimeException e){
                if(uri!=null)try{app.getContentResolver().delete(uri,null,null);}catch(RuntimeException ignored){}
                notifyResult(app,"图片保存未完成，请检查可用存储空间后重试");
            }
        });
    }
}

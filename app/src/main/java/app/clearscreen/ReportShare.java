package app.clearscreen;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.widget.ImageView;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.UUID;

/** One read-only PNG grant. No package names, diagnostics or paths from the caller. */
public final class ReportShare extends ContentProvider {
    private static final long TTL=86400000;
    static String title(int days){return days==1?"今天":days==7?"近 7 天":"近 30 天";}
    static Bitmap poster(LocalTrends.Span totals,String version){
        int days=totals.histogram.length;
        Bitmap out=Bitmap.createBitmap(1080,1440,Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(out);
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0,1440,1080,0,0xff073d32,0xff0f8157,Shader.TileMode.CLAMP));
        c.drawRect(0,0,1080,1440,p);p.setShader(null);
        p.setColor(0x16b2ff8b);c.drawCircle(1000,198,325,p);
        p.setColor(0x20b2ff8b);c.drawCircle(1000,198,260,p);
        p.setColor(0xffc7f48d);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(38);p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);
        Path tick=new Path();tick.moveTo(815,161);tick.lineTo(865,212);tick.lineTo(965,96);
        c.drawPath(tick,p);c.drawLine(928,232,974,178,p);p.setStyle(Paint.Style.FILL);
        write(c,p,"净屏",78,128,62,0xffffffff,true);
        write(c,p,days==1?"今日记录":days==7?"一周回顾":"月度回顾",80,273,45,0xffdbfbe9,false);
        write(c,p,title(days)+"，已确认关闭广告",80,416,55,0xffffffff,true);
        String number=Long.toString(totals.count());
        p.setTypeface(Typeface.DEFAULT_BOLD);p.setTextSize(202);
        int size=(int)Math.min(202,800f/Math.max(.01,p.measureText(number))*202);
        write(c,p,number,72,631,size,0xffc8f68c,true);
        float next=72+p.measureText(number)+16;
        write(c,p,"次",next,624,58,0xffc8f68c,true);
        p.setColor(0xffffffff);c.drawRoundRect(72,720,1008,1226,48,48,p);
        write(c,p,"开屏 "+totals.splash+"　·　使用中 "+totals.popup,120,818,42,0xff123e30,true);
        long peak=1;for(long n:totals.histogram)peak=Math.max(peak,n);
        float step=830f/days;
        for(int i=0;i<days;i++){
            float h=totals.histogram[i]*154f/peak;
            p.setColor(h==0?0xffdbe6df:i==days-1?0xff08734d:0xff79c7a2);
            float w=Math.min(64,step*.68f);
            float x=120+step*(i+.5f);
            c.drawRoundRect(x-w*.5f,1040-Math.max(5,h),x+w*.5f,1040,w*.24f,w*.24f,p);
        }
        write(c,p,totals.savedMs>0?"估计节省 "+LocalTrends.duration(totals.savedMs):"仅按实际确认关闭的次数统计",120,1153,36,0xff366753,false);
        write(c,p,"免费开源  ·  Android",78,1355,36,0xffdcf9e6,false);
        write(c,p,"净屏  /  "+version,770,1355,36,0xffffffff,true);
        return out;
    }
    private static void write(Canvas c,Paint p,String value,float x,float y,int px,int color,boolean bold){
        p.setColor(color);p.setTypeface(bold?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);
        p.setTextSize(px);
        float max=x>700?1080-x-50:913;
        if(p.measureText(value)>max)p.setTextSize(px*max/p.measureText(value));
        c.drawText(value,x,y,p);
    }
    static void preview(MainActivity a,LocalTrends.Span totals){
        Bitmap picture=poster(totals,a.store.appVersion());
        ImageView image=new ImageView(a);
        image.setAdjustViewBounds(true);image.setImageBitmap(picture);
        image.setContentDescription(title(totals.histogram.length)+"已确认关闭广告 "+totals.count()+" 次，不含应用名称");
        new AlertDialog.Builder(a).setView(image).setNegativeButton("取消",null)
                .setPositiveButton("分享图片",(d,w)->share(a,picture)).show();
    }
    private static File folder(Context c){return new File(c.getCacheDir(),"count-reports");}
    private static void share(MainActivity a,Bitmap image){
        new Thread(()->{
            try{
                File dir=folder(a);
                if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException();
                File[] old=dir.listFiles();
                if(old!=null)for(File f:old)if(f.getName().matches("[a-f0-9-]{36}\\.png")
                        &&System.currentTimeMillis()-f.lastModified()>TTL)f.delete();
                String name=UUID.randomUUID()+".png";
                try(FileOutputStream out=new FileOutputStream(new File(dir,name))){
                    if(!image.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException();
                }
                Uri uri=new Uri.Builder().scheme("content").authority(a.getPackageName()+".reports").appendPath(name).build();
                a.runOnUiThread(()->{
                    if(a.isFinishing()||a.isDestroyed())return;
                    Intent send=new Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM,uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    send.setClipData(ClipData.newUri(a.getContentResolver(),"净屏统计",uri));
                    try{a.startActivity(Intent.createChooser(send,"分享净屏记录"));}
                    catch(ActivityNotFoundException|SecurityException unavailable){a.toast("未找到能接收图片的应用");}
                });
            }catch(IOException failure){a.runOnUiThread(()->a.toast("图片未能生成，请检查可用空间"));}
        },"private-count-report").start();
    }
    @Override public boolean onCreate(){return true;}
    @Override public String getType(Uri uri){return "image/png";}
    private File checked(Uri uri)throws FileNotFoundException{
        String name=uri.getLastPathSegment();
        if(name==null||uri.getPathSegments().size()!=1||!name.matches("[a-f0-9-]{36}\\.png"))throw new FileNotFoundException();
        File f=new File(folder(getContext()),name);
        if(!f.isFile()||System.currentTimeMillis()-f.lastModified()>TTL)throw new FileNotFoundException();
        return f;
    }
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
        if(!mode.equals("r"))throw new FileNotFoundException();
        return ParcelFileDescriptor.open(checked(uri),ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Cursor query(Uri uri,String[] projection,String selection,String[] args,String order){
        try{
            File f=checked(uri);
            String[] columns=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;
            MatrixCursor result=new MatrixCursor(columns);
            MatrixCursor.RowBuilder row=result.newRow();
            for(String key:columns){
                if(OpenableColumns.DISPLAY_NAME.equals(key))row.add("ClearScreen.png");
                else if(OpenableColumns.SIZE.equals(key))row.add(f.length());
                else row.add(null);
            }
            return result;
        }catch(FileNotFoundException e){return null;}
    }
    @Override public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    @Override public int update(Uri u,ContentValues v,String s,String[] args){throw new UnsupportedOperationException();}
    @Override public int delete(Uri u,String s,String[] args){throw new UnsupportedOperationException();}
}

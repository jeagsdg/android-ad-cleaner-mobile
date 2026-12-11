package app.clearscreen;

import android.accessibilityservice.AccessibilityService;
import android.annotation.TargetApi;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Display;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** One request on a likely ad surface, with explicit per-app consent and no stored screen pixels. */
final class VisualAssist {
    private static final long INTERVAL=4000,MAX_AGE=1800,SETTLE_MS=145;
    private final RecognitionSettings settings;
    private final Handler main;
    private final CleanerService service;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private long nextAt,visit=-1;
    private volatile int generation;
    private boolean pending;
    private Candidate settling;
    private long seenAt;
    VisualAssist(CleanerService service,Handler main,RecognitionSettings settings){
        this.service=service;this.settings=settings;this.main=main;
    }
    void cancel(){generation++;pending=false;settling=null;}
    void close(){cancel();worker.shutdown();}
    static final class Candidate {
        final AccessibilityNodeInfo control;
        final Rect area;
        final int window;
        final String pkg;
        final boolean icon;
        Candidate(AccessibilityNodeInfo root,AccessibilityNodeInfo control,Rect crop,boolean icon){
            this.control=control;area=crop;this.icon=icon;
            window=root.getWindowId();pkg=String.valueOf(root.getPackageName());
        }
        boolean same(Candidate other){
            return other!=null && other.window==window && pkg.equals(other.pkg) && area.equals(other.area)
                    && java.util.Objects.equals(control,other.control) && icon==other.icon;
        }
    }
    static Candidate candidate(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect screen) {
        if(root==null||nodes.isEmpty()||screen.isEmpty()||root.getWindowId()<0)return null;
        boolean layer=false;
        Candidate only=null;
        for(AccessibilityNodeInfo item:nodes){
            if(!TimedAd.onPage(root,item,screen))continue;
            if(item.isPassword()||item.isEditable()||item.isCheckable()||SplashSkipper.unsafeWindowNode(item,true)
                    ||CustomSkipRule.sensitiveText(SplashSkipper.label(item.getText()))
                    ||CustomSkipRule.sensitiveText(SplashSkipper.label(item.getContentDescription())))return null;
            if(AdExitEvidence.layer(item)){
                Rect box=PlayerAd.bounds(item);
                if(box.width()>=screen.width()*.7&&box.height()>=screen.height()*.55)layer=true;
            }
            if(!item.isClickable()||!item.isEnabled()||item.isLongClickable()||item.getChildCount()!=0
                    ||!TextUtils.isEmpty(item.getText())||!TextUtils.isEmpty(item.getContentDescription()))continue;
            Rect b=PlayerAd.bounds(item);
            if(!screen.contains(b)||b.height()<24||b.width()<24||b.height()>screen.height()/8
                    ||b.width()>screen.width()*.35||b.bottom>screen.height()*.3
                    ||(b.right>screen.width()*.35&&b.left<screen.width()*.65))continue;
            if(!AdSurface.launchControl(root,item,screen)||!SplashSkipper.safeClickTarget(item))continue;
            if(only!=null&&!only.control.equals(item))return null;
            only=new Candidate(root,item,b,AdExitEvidence.namedExit(item));
        }
        if(!layer)return null;
        if(only!=null)return only;
        // An opaque WebView/Canvas may have no native exit. A visual finding can
        // explain the miss to the user; it is not a screen coordinate action.
        Rect roi=new Rect(screen.left+(int)(screen.width()*.61),screen.top+(int)(screen.height()*.025),
                screen.right,Math.min(screen.bottom,screen.top+(int)(screen.height()*.025+screen.width()*.312)));
        return new Candidate(root,null,roi,false);
    }
    void request(long currentVisit,AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect screen,
                 Consumer<Candidate> onMatch) {
        if(Build.VERSION.SDK_INT<30||pending||visit==currentVisit||SystemClock.elapsedRealtime()<nextAt
                ||!settings.allowed(String.valueOf(root.getPackageName()))||!settings.installed())return;
        Candidate c=candidate(root,nodes,screen);
        if(c==null){settling=null;return;}
        long began=SystemClock.elapsedRealtime();
        // During launch the accessibility tree can precede the first composited
        // frame. Use the existing probes to confirm position before our one shot.
        if(!c.same(settling)){
            settling=c;
            seenAt=began;
            return;
        }
        if(began-seenAt<SETTLE_MS||!activeSurface(root,c,screen))return;
        settling=null;
        int ticket=++generation;
        visit=currentVisit;pending=true;nextAt=began+INTERVAL;
        main.postDelayed(()->{if(ticket==generation)cancel();},MAX_AGE);
        try{capture(c,screen,ticket,began,onMatch);}
        catch(IllegalStateException|SecurityException unavailable){cancel();}
    }
    boolean stillActive(AccessibilityNodeInfo root,Candidate candidate,Rect display){
        return Build.VERSION.SDK_INT>=30&&activeSurface(root,candidate,display);
    }
    @TargetApi(30)
    private boolean activeSurface(AccessibilityNodeInfo root,Candidate candidate,Rect display){
        if(root==null||root.getWindowId()!=candidate.window||!TextUtils.equals(candidate.pkg,root.getPackageName())
                ||!settings.allowed(candidate.pkg)||service.busy)return false;
        AccessibilityWindowInfo window=root.getWindow();
        if(window==null||!window.isActive()||!window.isFocused()||window.getId()!=candidate.window
                ||window.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION||window.getDisplayId()!=Display.DEFAULT_DISPLAY)return false;
        Rect visible=new Rect();window.getBoundsInScreen(visible);
        if(!visible.equals(display))return false;
        List<AccessibilityWindowInfo> windows=service.getWindows();
        if(windows==null||windows.isEmpty())return false;
        boolean listed=false;
        for(AccessibilityWindowInfo other:windows){
            if(other.getId()==window.getId()){listed=true;continue;}
            if(other.getLayer()<window.getLayer())continue;
            Rect b=new Rect();other.getBoundsInScreen(b);
            if(Rect.intersects(b,candidate.area))return false;
        }
        return listed;
    }
    @TargetApi(30)
    private void capture(Candidate c,Rect screen,int ticket,long began,Consumer<Candidate> onMatch){
        AccessibilityService.TakeScreenshotCallback callback=new AccessibilityService.TakeScreenshotCallback(){
            @Override public void onSuccess(AccessibilityService.ScreenshotResult shot){
                boolean match=false;
                try(HardwareBuffer buffer=shot.getHardwareBuffer()){
                    if(ticket!=generation||!settings.allowed(c.pkg)||buffer.getWidth()!=screen.width()||buffer.getHeight()!=screen.height())return;
                    Bitmap image=Bitmap.wrapHardwareBuffer(buffer,shot.getColorSpace());
                    if(image==null)return;
                    try{match=recognize(image,c,screen.width(),settings.reader());}
                    finally{image.recycle();}
                }catch(IOException|RuntimeException invalid){match=false;}
                boolean success=match;
                main.post(()->{
                    if(ticket!=generation)return;
                    pending=false;
                    if(success && SystemClock.elapsedRealtime()-began<MAX_AGE && settings.allowed(c.pkg))onMatch.accept(c);
                });
            }
            @Override public void onFailure(int code){main.post(()->{if(ticket==generation)cancel();});}
        };
        // Keep OS callbacks on the main executor; refuse work after service destruction.
        AccessibilityService.TakeScreenshotCallback dispatch=new AccessibilityService.TakeScreenshotCallback(){
            @Override public void onSuccess(AccessibilityService.ScreenshotResult shot){
                if(ticket!=generation||worker.isShutdown()||!activeSurface(service.getRootInActiveWindow(),c,screen)){
                    shot.getHardwareBuffer().close();return;
                }
                worker.execute(()->callback.onSuccess(shot));
            }
            @Override public void onFailure(int code){callback.onFailure(code);}
        };
        if(Build.VERSION.SDK_INT>=34)service.takeScreenshotOfWindow(c.window,service.getMainExecutor(),dispatch);
        else service.takeScreenshot(Display.DEFAULT_DISPLAY,service.getMainExecutor(),dispatch);
    }
    @TargetApi(30)
    static boolean recognize(Bitmap image,Candidate c,int displayWidth,ExitReader model){
        Rect r=c.area;
        if(r.isEmpty()||r.left<0||r.top<0||r.right>image.getWidth()||r.bottom>image.getHeight())return false;
        float scale=Math.min(1f,Math.min(180f/r.width(),144f/r.height()));
        android.graphics.Matrix transform=new android.graphics.Matrix();transform.setScale(scale,scale);
        Bitmap cut=Bitmap.createBitmap(image,r.left,r.top,r.width(),r.height(),transform,true);
        Bitmap crop=cut.getConfig()==Bitmap.Config.HARDWARE?cut.copy(Bitmap.Config.ARGB_8888,false):cut;
        try{
            if(crop==null)return false;
            int w=crop.getWidth(),h=crop.getHeight();
            int[] pixels=new int[w*h];
            crop.getPixels(pixels,0,w,0,0,w,h);
            int min=(int)(displayWidth*scale*.021f),max=(int)(displayWidth*scale*.053f);
            ExitReader.Result hit=model.read(pixels,w,h,min,max);
            if(hit.readable()){
                if(c.control==null)return true;
                return hit.independent(pixels,w,h);
            }
            return c.icon&&ExitReader.cross(pixels,w,h);
        }finally{
            if(crop!=null&&crop!=cut)crop.recycle();
            if(cut!=image)cut.recycle();
        }
    }
}

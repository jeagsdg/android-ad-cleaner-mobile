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

/** One local check of an approved ad surface. A drawn exit needs separate
 * permission and two matching frames. Only a label and its box survive a frame. */
final class VisualAssist {
    private static final long INTERVAL=4000,MAX_AGE=1800,SETTLE_MS=145;
    private final RecognitionSettings settings;
    private final Handler main;
    private final CleanerService service;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final boolean lowRam;
    private SwipeCaption captions;
    private long nextSwipeFrame;
    private long nextAt,visit=-1;
    private int attempts;
    private volatile int generation;
    private boolean pending;
    private Candidate settling;
    private long seenAt;
    VisualAssist(CleanerService service,Handler main,RecognitionSettings settings){
        this.service=service;this.settings=settings;this.main=main;
        android.app.ActivityManager m=service.getSystemService(android.app.ActivityManager.class);
        lowRam=m!=null&&m.isLowRamDevice();
    }
    void cancel(){generation++;pending=false;settling=null;}
    void close(){cancel();worker.shutdown();}
    static final class Candidate {
        final AccessibilityNodeInfo control;
        final Rect area;
        final int window;
        final String pkg;
        final boolean icon;
        final AccessibilityNodeInfo adLayer;
        final Rect windowFrame=new Rect();
        ExitLocator.Read caption;
        boolean verifiedDrawn;
        boolean swipe;
        int instruction;
        Candidate(AccessibilityNodeInfo root,AccessibilityNodeInfo control,Rect crop,boolean icon){
            this(root,control,crop,icon,null);
        }
        Candidate(AccessibilityNodeInfo root,AccessibilityNodeInfo control,Rect crop,boolean icon,AccessibilityNodeInfo adLayer){
            this.adLayer=adLayer;
            this.control=control;area=crop;this.icon=icon;
            window=root.getWindowId();pkg=String.valueOf(root.getPackageName());
        }
        boolean same(Candidate other){
            return other!=null && other.window==window && pkg.equals(other.pkg) && area.equals(other.area)
                    && java.util.Objects.equals(control,other.control)
                    && java.util.Objects.equals(adLayer,other.adLayer) && icon==other.icon;
        }
    }
    static Candidate candidate(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect screen) {
        if(root==null||nodes.isEmpty()||screen.isEmpty()||root.getWindowId()<0)return null;
        boolean layer=false;
        AccessibilityNodeInfo cover=null;
        boolean badge=false;
        Candidate only=null;
        for(AccessibilityNodeInfo item:nodes){
            if(!TimedAd.onPage(root,item,screen))continue;
            if(item.isPassword()||item.isEditable()||item.isCheckable()||SplashSkipper.unsafeWindowNode(item,true)
                    ||CustomSkipRule.sensitiveText(SplashSkipper.label(item.getText()))
                    ||CustomSkipRule.sensitiveText(SplashSkipper.label(item.getContentDescription())))return null;
            if(AdExitEvidence.layer(item)||AdPanel.isLayer(item)){
                Rect box=PlayerAd.bounds(item);
                if(box.width()>=screen.width()*.7&&box.height()>=screen.height()*.55){
                    layer=true;
                    if(cover==null||box.width()*box.height()<PlayerAd.bounds(cover).width()*PlayerAd.bounds(cover).height())cover=item;
                }
            }
            if(TimedAd.lockedControl(item))return null;
            if(TimedAd.tagged(item)&&!item.isClickable())badge=true;
            if(!item.isClickable()||!item.isEnabled()||item.isLongClickable()||item.getChildCount()!=0
                    ||!TextUtils.isEmpty(item.getText())||!TextUtils.isEmpty(item.getContentDescription()))continue;
            Rect b=PlayerAd.bounds(item);
            if(!screen.contains(b)||b.height()<24||b.width()<24||b.height()>screen.height()/8
                    ||b.width()>screen.width()*.35||b.bottom>screen.height()*.3
                    ||(b.right>screen.width()*.35&&b.left<screen.width()*.65))continue;
            if(!SplashSkipper.safeClickTarget(item))continue;
            if(!AdSurface.launchControl(root,item,screen)){
                AccessibilityNodeInfo ad=AdPanel.owner(root,item,screen);
                if(ad==null||AdPanel.inCollection(root,item))continue;
                boolean marked=false;
                for(AccessibilityNodeInfo other:nodes){
                    if(other.isVisibleToUser()&&!other.isClickable()&&TimedAd.tagged(other)
                            &&ad.equals(AdPanel.owner(root,other,screen))){marked=true;break;}
                }
                if(!marked)continue;
            }
            if(only!=null&&!only.control.equals(item))return null;
            only=new Candidate(root,item,b,AdExitEvidence.namedExit(item));
        }
        if(!layer)return null;
        if(only!=null)return only;
        // Without a separate in-panel badge, opaque views stay diagnostic-only.
        Rect roi=new Rect(screen.left+(int)(screen.width()*.61),screen.top+(int)(screen.height()*.025),
                screen.right,Math.min(screen.bottom,screen.top+(int)(screen.height()*.025+screen.width()*.312)));
        if(cover!=null&&!roi.intersect(PlayerAd.bounds(cover)))return null;
        if(roi.width()<screen.width()/5||roi.height()<screen.width()/10)return null;
        boolean supported=badge&&cover!=null;
        if(supported){
            supported=false;
            for(AccessibilityNodeInfo item:UiDriver.walkComplete(cover)){
                if(TimedAd.onPage(root,item,screen)&&TimedAd.tagged(item)&&!item.isClickable()){
                    supported=true;break;
                }
            }
        }
        return new Candidate(root,null,roi,false,supported?cover:null);
    }
    Candidate current(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect screen){
        Candidate c=candidate(root,nodes,screen);
        if(c==null||c.control!=null)return c;
        // A transparent status bar is a separate window. Clip the probe to the
        // visible area below it; all other occlusions still invalidate the probe.
        List<AccessibilityWindowInfo> windows=service.getWindows();
        if(windows==null)return null;
        for(AccessibilityWindowInfo w:windows){
            if(w.getType()!=AccessibilityWindowInfo.TYPE_SYSTEM)continue;
            Rect bar=new Rect();w.getBoundsInScreen(bar);
            if(bar.top<=screen.top&&bar.width()>=screen.width()*.8&&bar.bottom<=screen.top+screen.height()/9
                    &&Rect.intersects(c.area,bar))c.area.top=Math.max(c.area.top,bar.bottom);
        }
        if(c.area.height()<screen.width()/10)return null;
        return c;
    }
    void request(long currentVisit,AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect screen,
                 Consumer<Candidate> onMatch) {
        if(Build.VERSION.SDK_INT<30||pending||visit==currentVisit&&attempts>=2||SystemClock.elapsedRealtime()<nextAt
                ||!settings.allowed(String.valueOf(root.getPackageName()))||!settings.installed())return;
        Candidate c=current(root,nodes,screen);
        if(c==null){settling=null;return;}
        long began=SystemClock.elapsedRealtime();
        // During launch the accessibility tree can precede the first composited
        // frame. Reuse existing native probes to confirm the position.
        if(!c.same(settling)){
            settling=c;
            seenAt=began;
            return;
        }
        android.os.PowerManager power=service.getSystemService(android.os.PowerManager.class);
        boolean economy=lowRam||power!=null&&power.isPowerSaveMode();
        if(began-seenAt<(economy?300:SETTLE_MS)||!activeSurface(root,c,screen))return;
        settling=null;
        int ticket=++generation;
        // A first frame can still contain the loading placeholder. Allow one
        // follow-up on stable surfaces, never continuously capture a player.
        attempts=economy?2:visit==currentVisit?attempts+1:1;
        visit=currentVisit;pending=true;nextAt=began+(economy?2*INTERVAL:attempts==1?1050:INTERVAL);
        main.postDelayed(()->{if(ticket==generation&&pending)cancel();},MAX_AGE);
        try{capture(c,screen,ticket,began,null,onMatch);}
        catch(IllegalStateException|SecurityException unavailable){cancel();}
    }
    boolean stillActive(AccessibilityNodeInfo root,Candidate candidate,Rect display){
        return Build.VERSION.SDK_INT>=30&&activeSurface(root,candidate,display);
    }
    void readSwipe(AccessibilityNodeInfo root,Rect display,Rect region,Consumer<Integer> result){
        long now=SystemClock.elapsedRealtime();
        if(Build.VERSION.SDK_INT<30||pending||now<nextSwipeFrame||!settings.swipeAllowed(String.valueOf(root.getPackageName())))return;
        Candidate c=new Candidate(root,null,new Rect(region),false);
        if(!activeSurface(root,c,display))return;
        c.swipe=true;
        int ticket=++generation;
        pending=true;
        nextSwipeFrame=now+480;
        main.postDelayed(()->{if(ticket==generation&&pending)cancel();},MAX_AGE);
        try{capture(c,display,ticket,now,null,read->result.accept(read.instruction));}
        catch(IllegalStateException|SecurityException unavailable){cancel();}
    }
    private static SwipeCaption.Ink drawPhrase(String text){
        android.graphics.Paint paint=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG|android.graphics.Paint.SUBPIXEL_TEXT_FLAG);
        paint.setTextSize(44);paint.setColor(android.graphics.Color.WHITE);
        int w=(int)Math.ceil(paint.measureText(text))+16,h=72;
        Bitmap sheet=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        int[] pixels=new int[w*h];
        try{
            new android.graphics.Canvas(sheet).drawText(text,8,52,paint);
            sheet.getPixels(pixels,0,w,0,0,w,h);
            for(int i=0;i<pixels.length;i++)pixels[i]=(pixels[i]>>>24)>110?-1:0;
            return new SwipeCaption.Ink(pixels,w,h);
        }finally{sheet.recycle();}
    }
    @TargetApi(30)
    private int recognizeSwipe(Bitmap image,Candidate c,int offsetY){
        Rect r=new Rect(c.area);r.offset(0,-offsetY);
        if(!settings.swipeAllowed(c.pkg)||r.left<0||r.top<0||r.right>image.getWidth()||r.bottom>image.getHeight()
                ||r.isEmpty()||r.width()>1800||r.height()>500)return 0;
        Bitmap hardware=Bitmap.createBitmap(image,r.left,r.top,r.width(),r.height());
        Bitmap crop=hardware.copy(Bitmap.Config.ARGB_8888,false);
        try{
            if(crop==null)return 0;
            if(captions==null)captions=new SwipeCaption(VisualAssist::drawPhrase);
            int[] pixels=new int[r.width()*r.height()];
            crop.getPixels(pixels,0,r.width(),0,0,r.width(),r.height());
            return captions.read(pixels,r.width(),r.height());
        }finally{
            if(crop!=null)crop.recycle();
            if(hardware!=image)hardware.recycle();
        }
    }
    static boolean usableFrame(Rect display,Rect visible,Rect target){
        // An edge-to-edge activity can still be inset by a status/navigation bar.
        // Split, floating, off-display and partially covered buttons are excluded.
        return display.contains(visible)&&visible.contains(target)
                &&display.left==visible.left&&display.right==visible.right
                &&visible.top-display.top<=display.height()/9
                &&display.bottom-visible.bottom<=display.height()/9;
    }
    @TargetApi(30)
    private boolean activeSurface(AccessibilityNodeInfo root,Candidate candidate,Rect display){
        if(root==null||root.getWindowId()!=candidate.window||!TextUtils.equals(candidate.pkg,root.getPackageName())
                ||!settings.allowed(candidate.pkg)||service.busy)return false;
        AccessibilityWindowInfo window=root.getWindow();
        if(window==null||!window.isActive()||!window.isFocused()||window.getId()!=candidate.window
                ||window.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION||window.getDisplayId()!=Display.DEFAULT_DISPLAY)return false;
        Rect visible=new Rect();window.getBoundsInScreen(visible);
        if(!usableFrame(display,visible,candidate.area))return false;
        if(!candidate.windowFrame.isEmpty()&&!candidate.windowFrame.equals(visible))return false;
        candidate.windowFrame.set(visible);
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
    private void capture(Candidate c,Rect screen,int ticket,long began,ExitLocator.Read first,Consumer<Candidate> onMatch){
        AccessibilityService.TakeScreenshotCallback callback=new AccessibilityService.TakeScreenshotCallback(){
            @Override public void onSuccess(AccessibilityService.ScreenshotResult shot){
                boolean match=false;
                try(HardwareBuffer buffer=shot.getHardwareBuffer()){
                    if(ticket!=generation||!settings.allowed(c.pkg)||buffer.getWidth()!=screen.width())return;
                    boolean cropped=buffer.getHeight()!=screen.height();
                    if(cropped&&(Build.VERSION.SDK_INT<34||buffer.getHeight()!=c.windowFrame.height()))return;
                    Bitmap image=Bitmap.wrapHardwareBuffer(buffer,shot.getColorSpace());
                    if(image==null)return;
                    try{
                        int offset=cropped?c.windowFrame.top:0;
                        if(c.swipe){c.instruction=recognizeSwipe(image,c,offset);match=true;}
                        else match=recognize(image,c,screen.width(),settings.reader(),offset);
                    }
                    finally{image.recycle();}
                }catch(IOException|RuntimeException invalid){match=false;}
                boolean success=match;
                main.post(()->{
                    if(ticket!=generation)return;
                    if(!success||SystemClock.elapsedRealtime()-began>=MAX_AGE||!settings.allowed(c.pkg)){
                        pending=false;return;
                    }
                    if(c.swipe&&!settings.swipeAllowed(c.pkg)){pending=false;return;}
                    if(c.control==null&&c.adLayer!=null&&c.caption!=null&&settings.drawnAllowed(c.pkg)){
                        if(first==null){
                            ExitLocator.Read read=c.caption;
                            main.postDelayed(()->{
                                if(ticket!=generation)return;
                                AccessibilityNodeInfo fresh=service.getRootInActiveWindow();
                                if(!settings.drawnAllowed(c.pkg)||!activeSurface(fresh,c,screen)
                                        ||!c.same(current(fresh,UiDriver.walkComplete(fresh),screen))){cancel();return;}
                                try{capture(c,screen,ticket,began,read,onMatch);}
                                catch(IllegalStateException|SecurityException unavailable){cancel();}
                            },420);
                            return;
                        }
                        c.verifiedDrawn=first.agrees(c.caption);
                    }
                    pending=false;
                    if(!c.swipe)attempts=2;
                    onMatch.accept(c);
                });
            }
            @Override public void onFailure(int code){main.post(()->{if(ticket==generation)cancel();});}
        };
        // Keep OS callbacks on the main executor; refuse work after service destruction.
        AccessibilityService.TakeScreenshotCallback dispatch=new AccessibilityService.TakeScreenshotCallback(){
            @Override public void onSuccess(AccessibilityService.ScreenshotResult shot){
                if(ticket!=generation||worker.isShutdown()||c.swipe&&!settings.swipeAllowed(c.pkg)
                        ||!activeSurface(service.getRootInActiveWindow(),c,screen)){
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
        return recognize(image,c,displayWidth,model,0);
    }
    @TargetApi(30)
    private static boolean recognize(Bitmap image,Candidate c,int displayWidth,ExitReader model,int offsetY){
        Rect r=new Rect(c.area);r.offset(0,-offsetY);
        if(r.isEmpty()||r.left<0||r.top<0||r.right>image.getWidth()||r.bottom>image.getHeight())return false;
        float scale=c.control==null&&model.network!=null?Math.min(1f,Math.min(274f/r.width(),224f/r.height()))
                :Math.min(1f,Math.min(180f/r.width(),144f/r.height()));
        android.graphics.Matrix transform=new android.graphics.Matrix();transform.setScale(scale,scale);
        Bitmap cut=Bitmap.createBitmap(image,r.left,r.top,r.width(),r.height(),transform,true);
        Bitmap crop=cut.getConfig()==Bitmap.Config.HARDWARE?cut.copy(Bitmap.Config.ARGB_8888,false):cut;
        try{
            if(crop==null)return false;
            int w=crop.getWidth(),h=crop.getHeight();
            int[] pixels=new int[w*h];
            crop.getPixels(pixels,0,w,0,0,w,h);
            int min=(int)(displayWidth*scale*.021f),max=(int)(displayWidth*scale*.053f);
            if(model.network!=null){
                if(c.control!=null){
                    ExitNetwork.Detection d=model.network.detect(pixels,w,h);
                    return d!=null&&d.accepted(c.icon);
                }
                ExitLocator.Read detected=ExitLocator.find(model.network,pixels,w,h,min,max);
                c.caption=detected==null?null:new ExitLocator.Read(detected.word,r.left+Math.round(detected.x/scale),
                        c.area.top+Math.round(detected.y/scale),Math.round(detected.size/scale),detected.score);
                return c.caption!=null;
            }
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

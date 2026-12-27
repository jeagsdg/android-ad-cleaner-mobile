package app.clearscreen;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ComponentName;
import android.graphics.Point;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowAccessibilityService;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24, 25, 28}, shadows = SplashSkipperTest.ActiveRootService.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class SplashSkipperTest {
    private static final String PKG = "test.app";
    private static LaunchTarget previewTarget(android.content.Context context) {
        android.content.pm.PackageInfo app = new android.content.pm.PackageInfo();
        app.packageName = PKG;
        app.firstInstallTime = app.lastUpdateTime = 100;
        shadowOf(context.getPackageManager()).installPackage(app);
        return new LaunchTarget(context, PKG);
    }

    @Implements(AccessibilityService.class)
    public static class ActiveRootService extends ShadowAccessibilityService {
        Supplier<AccessibilityNodeInfo> activeRoot;
        AccessibilityService.GestureResultCallback tapCallback;
        boolean acceptTap;
        int tapCount;
        Runnable onClear;

        @Implementation(minSdk=33) public boolean clearCachedSubtree(AccessibilityNodeInfo node) {
            if(onClear!=null)onClear.run();
            return true;
        }
        @Implementation protected AccessibilityNodeInfo getRootInActiveWindow() {
            return activeRoot == null ? null : activeRoot.get();
        }
        @Implementation public boolean dispatchGesture(GestureDescription gesture,
                AccessibilityService.GestureResultCallback callback, android.os.Handler handler) {
            if (!acceptTap) return false;
            tapCount++;
            tapCallback = callback;
            return true;
        }
    }

    @Test public void restrictedMediaHostsOnlyExposeTheNativeSdkSkipDuringLaunch(){
        for(String[] host:new String[][]{
                {"com.android.mediacenter","com.android.mediacenter.PageActivity"},
                {"com.huawei.himovie","com.huawei.himovie.ui.login.SplashScreenActivity"}}){
            CleanerService service=Robolectric.buildService(CleanerService.class).create().get();
            ActiveRootService access=Shadow.extract(service);
            shadowOf(service.getPackageManager()).addActivityIfNotPresent(new ComponentName(host[0],host[1]));
            Point d=new Point();
            service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(d);
            Rect area=new Rect(0,0,d.x,d.y);
            AccessibilityNodeInfo root=node("",area);
            String sdk="com.huawei.hms.ads.uiengine:id/";
            AccessibilityNodeInfo poster=TimedAdTest.add(root,"",false,area);
            poster.setViewIdResourceName(sdk+"hiad_splash_image_view");
            AccessibilityNodeInfo source=TimedAdTest.add(root,"",false,new Rect(8,16,50,56));
            source.setViewIdResourceName(sdk+"hiad_full_logo_region");
            AccessibilityNodeInfo exit=TimedAdTest.add(root,"跳过 5",true,new Rect(d.x*3/4,d.y/20,d.x-8,d.y/10));
            exit.setViewIdResourceName(sdk+"hiad_skip_text");
            for(AccessibilityNodeInfo n:List.of(root,poster,source,exit))n.setPackageName(host[0]);
            assertEquals(host[0],exit,AdSurface.sdkSplash(root,UiDriver.walkComplete(root),area));
            assertEquals(host[0],exit,SplashSkipper.match(root,SplashRules.EMPTY,host[1]));
            assertNull(SplashSkipper.match(root,SplashRules.EMPTY,host[0]+".LoginActivity"));
            poster.setVisibleToUser(false);assertNull(SplashSkipper.match(root,SplashRules.EMPTY,host[1]));
            poster.setVisibleToUser(true);source.setText("用户协议");
            assertNull(SplashSkipper.match(root,SplashRules.EMPTY,host[1]));
            source.setText("");exit.setViewIdResourceName(host[0]+":id/hiad_skip_text");
            assertNull(SplashSkipper.match(root,SplashRules.EMPTY,host[1]));
            exit.setViewIdResourceName(sdk+"hiad_skip_text");
            access.activeRoot=()->root;
            new Store(service).setSplashEnabled(true);
            SplashSkipper skipper=new SplashSkipper(service);
            try{
                sendWindowEvent(skipper,AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,host[0],root.getWindowId(),host[1]);
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1200));
                assertEquals(host[0],List.of(AccessibilityNodeInfo.ACTION_CLICK),shadowOf(exit).getPerformedActions());
                assertTrue(shadowOf(source).getPerformedActions().isEmpty());
            }finally{skipper.close();}
        }
    }

    @Test @Config(qualifiers="w360dp-h800dp-xxhdpi")
    public void confirmedExitOnlyDescribesTheVisitWhereItHappened() {
        CleanerService service=Robolectric.buildService(CleanerService.class).create().get();
        ActiveRootService view=Shadow.extract(service);
        Store store=new Store(service);
        store.setSplashEnabled(true);
        store.setSkipToastEnabled(false);
        long before=store.splashCount();
        Point display=new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(display);
        Rect bounds=new Rect(0,0,display.x,display.y);
        AccessibilityNodeInfo ad=node("",bounds);
        AccessibilityNodeInfo exit=node("关闭广告",new Rect(display.x*3/4,display.y/20,
                display.x*19/20,display.y/10));
        exit.setClickable(true);
        shadowOf(ad).addChild(exit);
        shadowOf(exit).setOnPerformActionListener((action,args)->true);
        AccessibilityNodeInfo content=node("普通内容",bounds);
        AccessibilityNodeInfo home=node("净屏",bounds);
        home.setPackageName(service.getPackageName());
        SplashSkipper skipper=new SplashSkipper(service);
        try {
            view.activeRoot=()->ad;
            sendWindowEvent(skipper,AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
            assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK),shadowOf(exit).getPerformedActions());
            view.activeRoot=()->content;
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
            assertEquals(before+1,store.splashCount());
            String confirmed=skipper.lastOutcome(PKG,true);
            assertFalse(confirmed.isEmpty());
            sendWindowEvent(skipper,AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
            assertEquals(confirmed,skipper.lastOutcome(PKG,true));
            view.activeRoot=()->home;
            sendWindowEvent(skipper,AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,service.getPackageName());
            assertEquals(PKG,skipper.recentApp());
            assertEquals(confirmed,skipper.lastOutcome(PKG,true));
            view.activeRoot=()->content;
            sendWindowEvent(skipper,AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
            assertEquals("A second visit without an exit must not inherit a prior success",
                    "",skipper.lastOutcome(PKG,true));
            assertEquals(before+1,store.splashCount());
        } finally {
            skipper.close();
        }
    }

    @Test public void genericPopupCanRetryWindowCheckButOnlyAttemptsOneClick() {
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        ActiveRootService shadowService = Shadow.extract(service);
        Point display = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(display);
        AccessibilityNodeInfo root = node("", new Rect(0, 0, display.x, display.y));
        AccessibilityNodeInfo panel = node("", new Rect(display.x / 5, display.y / 3,
                display.x * 4 / 5, display.y * 2 / 3));
        AccessibilityNodeInfo button = node("关闭广告", new Rect(display.x / 3, display.y / 2,
                display.x * 2 / 3, display.y * 3 / 5));
        button.setClickable(true);
        shadowOf(button).setOnPerformActionListener((action, args) -> false);
        shadowOf(root).addChild(panel);
        shadowOf(panel).addChild(button);
        shadowOf(panel).addChild(node("广告", new Rect(display.x / 4, display.y * 2 / 5,
                display.x * 3 / 4, display.y / 2)));
        new Store(service).setPopupEnabled(true);
        SplashSkipper skipper = new SplashSkipper(service);
        try {
            shadowService.activeRoot = () -> root;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(65));

            AtomicInteger reads = new AtomicInteger();
            shadowService.activeRoot = () -> reads.getAndIncrement() == 0 ? root : null;
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(180));
            assertEquals(2, reads.get());
            assertTrue(shadowOf(button).getPerformedActions().isEmpty());

            shadowService.activeRoot = () -> root;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK), shadowOf(button).getPerformedActions());

            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK), shadowOf(button).getPerformedActions());
        } finally {
            skipper.close();
        }
    }

    @Test public void translatedWindowCannotClickAnOffscreenLaunchButton() {
        CleanerService service=Robolectric.buildService(CleanerService.class).create().get();
        Point size=new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(size);
        AccessibilityWindowInfo win=AccessibilityWindowInfo.obtain();
        shadowOf(win).setId(44);
        int top=size.y*95/100;
        AccessibilityNodeInfo root=windowNode("",new Rect(0,top,size.x,top+size.y),win);
        AccessibilityNodeInfo exit=windowNode("跳过广告",new Rect(size.x*70/100,top+size.y/12,
                size.x*94/100,top+size.y/6),win);
        exit.setClickable(true);
        shadowOf(root).addChild(exit);
        assertEquals(exit,SplashSkipper.match(root));
        ActiveRootService shadow=Shadow.extract(service);
        shadow.activeRoot=()->root;
        new Store(service).setSplashEnabled(true);
        SplashSkipper skipper=new SplashSkipper(service);
        try{
            sendWindowEvent(skipper,AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,PKG,44);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(900));
            assertTrue(shadowOf(exit).getPerformedActions().isEmpty());
            assertTrue(shadow.getGesturesDispatched().isEmpty());
        }finally{skipper.close();service.onDestroy();}
    }

    @Test public void coldCatalogUsesFreshWindowAndHonorsInterruption(){
        CleanerService service=Robolectric.buildService(CleanerService.class).create().get();
        try {
            new Store(service).setSplashEnabled(true);
            ActiveRootService shadow=Shadow.extract(service);
            RulePacks packs=RulePacks.get(service);
            Point size=new Point();
            service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(size);
            for(int mode=0;mode<4;mode++){
                AccessibilityWindowInfo win=AccessibilityWindowInfo.obtain();
                shadowOf(win).setId(61);
                AccessibilityNodeInfo root=windowNode("",new Rect(0,0,size.x,size.y),win);
                AccessibilityNodeInfo exit=windowNode("跳过广告",new Rect(size.x*3/4,25,size.x-9,65),win);
                exit.setClickable(true);shadowOf(root).addChild(exit);
                shadow.activeRoot=()->root;
                SplashSkipper pending=new SplashSkipper(service,null);
                sendWindowEvent(pending,AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,PKG,61);
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
                assertTrue(shadowOf(exit).getPerformedActions().isEmpty());
                if(mode==1)sendWindowEvent(pending,AccessibilityEvent.TYPE_VIEW_SCROLLED,PKG,61);
                if(mode==2)shadow.activeRoot=()->node("播放内容",new Rect(0,0,size.x,size.y));
                if(mode==3)pending.close();
                pending.catalogReady(packs);
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1800));
                assertEquals("scenario "+mode,mode==0?1:0,shadowOf(exit).getPerformedActions().size());
                if(mode!=3)pending.close();
            }
        }finally{service.onDestroy();}
    }

    @Test public void refusedNativeClickCanUseTheVerifiedCaptionOnce() {
        checkRefusedClick(AfterClick.REFUSED);
    }

    @Test public void acceptedClicksDoNotTriggerAnotherGesture() {
        checkRefusedClick(AfterClick.ACCEPTED);
    }

    @Test public void lateActivityNameCanOnlyCompleteTheSameUnchangedLaunch() {
        checkRefusedClick(AfterClick.LATE_NAME);
        checkRefusedClick(AfterClick.LATE_LOGIN);
        checkRefusedClick(AfterClick.CHANGED_PAGE);
        checkRefusedClick(AfterClick.LATE_COVER);
    }

    @Test public void refusedClickCanOutlastEntryMotionButCannotFollowTheButton() {
        checkRefusedClick(AfterClick.RETURNED);
        checkRefusedClick(AfterClick.RETURNED_COVERED);
        checkRefusedClick(AfterClick.RETURNED_MOVED);
        checkRefusedClick(AfterClick.RETURNED_SCROLL);
        checkRefusedClick(AfterClick.RETURNED_LATE);
        checkRefusedClick(AfterClick.RETURNED_OTHER_PAGE);
    }

    // Robolectric 4.12 copies the window bounds, but drops its Android 11+ touch region.
    @Implements(AccessibilityWindowInfo.class)
    public static class FullWindow extends org.robolectric.shadows.ShadowAccessibilityWindowInfo {
        @Implementation(minSdk=30) protected void getRegionInScreen(android.graphics.Region out){
            Rect bounds=new Rect();
            getBoundsInScreen(bounds);
            out.set(bounds);
        }
    }

    @Test @Config(sdk=34,shadows={ActiveRootService.class,FullWindow.class})
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void rechecksTheLiveTreeAfterARefusedNativeRequest() {
        checkRefusedClick(AfterClick.STALE_COVER);
        checkRefusedClick(AfterClick.REFUSED);
        checkRefusedClick(AfterClick.ACCEPTED);
    }

    @Test @Config(sdk=34,shadows={ActiveRootService.class,FullWindow.class})
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void discardsASplitFrameWhenReadingTheWindowBlockedOnTheOtherApp(){
        checkRefusedClick(AfterClick.BLOCKED_COVER);
        checkRefusedClick(AfterClick.BLOCKED_EXPIRED);
        checkRefusedClick(AfterClick.BLOCKED_MOVED);
        checkRefusedClick(AfterClick.BLOCKED_READ);
    }

    @Test public void launchAnimationWaitsForTheFullWindowBeforeStartingAnAction() {
        checkRefusedClick(AfterClick.ENTERING);
        checkRefusedClick(AfterClick.SHIFTED_ROOT);
    }

    @Test @Config(sdk=34) public void launchDoesNotUseAnEarlierFrameOfTheButton() {
        Rect display=new Rect(0,0,1080,2400);
        AccessibilityWindowInfo window=AccessibilityWindowInfo.obtain();
        shadowOf(window).setId(42);
        shadowOf(window).setBoundsInScreen(display);
        AccessibilityNodeInfo root=windowNode("",display,window);
        Rect settled=new Rect(810,0,1080,300);
        AccessibilityNodeInfo target=windowNode("跳过",new Rect(810,55,1080,355),window);
        // The Android 14 Robolectric shadow drops boundsInWindow on child copies.
        // Supply both coordinates on the original node, as reported by the device.
        target.setBoundsInWindow(settled);
        List<AccessibilityNodeInfo> nodes=List.of(root,target);
        assertTrue(SplashSkipper.movingSplash(root,target,display,nodes));
        target.setBoundsInScreen(settled);
        assertFalse(SplashSkipper.movingSplash(root,target,display,nodes));
        shadowOf(window).setBoundsInScreen(new Rect(0,300,1080,2400));
        target.setBoundsInScreen(new Rect(810,300,1080,600));
        assertFalse(SplashSkipper.movingSplash(root,target,display,nodes));
    }

    @Test @Config(sdk=34) public void settledButtonWaitsForItsOuterLayerButNotAnUnrelatedTile() {
        Rect display=new Rect(0,0,1080,2400);
        AccessibilityWindowInfo window=AccessibilityWindowInfo.obtain();
        shadowOf(window).setId(42);
        shadowOf(window).setBoundsInScreen(display);
        AccessibilityNodeInfo root=windowNode("",display,window);
        AccessibilityNodeInfo layer=windowNode("",new Rect(0,4,1080,2404),window);
        layer.setBoundsInWindow(display);
        Rect button=new Rect(927,141,1035,249);
        AccessibilityNodeInfo target=windowNode("跳过",button,window);
        target.setBoundsInWindow(button);
        AccessibilityNodeInfo tile=windowNode("",new Rect(120,812,480,992),window);
        tile.setBoundsInWindow(new Rect(120,800,480,980));
        List<AccessibilityNodeInfo> nodes=List.of(root,layer,target,tile);
        assertTrue(SplashSkipper.movingSplash(root,target,display,nodes));
        layer.setBoundsInScreen(display);
        assertFalse(SplashSkipper.movingSplash(root,target,display,nodes));
        layer.setBoundsInWindow(new Rect(0,1968,1080,2400));
        layer.setBoundsInScreen(new Rect(0,1964,1080,2396));
        assertTrue(SplashSkipper.movingSplash(root,target,display,nodes));
        layer.setVisibleToUser(false);
        assertFalse(SplashSkipper.movingSplash(root,target,display,nodes));
        tile.setBoundsInWindow(new Rect(0,800,1080,980));
        tile.setBoundsInScreen(new Rect(0,804,1080,984));
        assertFalse(SplashSkipper.movingSplash(root,target,display,nodes));
    }

    @Test public void rejectedClickCannotCarryAcrossInputOrAChangedPage() {
        for (AfterClick change : List.of(AfterClick.SCROLL, AfterClick.CONTENT, AfterClick.MOVED,
                AfterClick.OUTGOING, AfterClick.COVERED, AfterClick.DOWNLOAD, AfterClick.DISABLED, AfterClick.CAREFUL)) checkRefusedClick(change);
    }

    @Test @Config(sdk=34,shadows={ActiveRootService.class,FullWindow.class})
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void afterRefusalOnlyTheOriginalWindowCanFinishRegistering() {
        checkRefusedClick(AfterClick.LIST_RETURNS);
        checkRefusedClick(AfterClick.LIST_SLOW);
        checkRefusedClick(AfterClick.LIST_EXPIRED);
        checkRefusedClick(AfterClick.LIST_SCROLL);
        checkRefusedClick(AfterClick.LIST_MISSING);
        checkRefusedClick(AfterClick.LIST_COVERED);
    }

    @Test public void aSlowNativeRefusalStillNeedsAFreshUnchangedControl(){
        checkRefusedClick(AfterClick.SLOW_REFUSAL);
        checkRefusedClick(AfterClick.SLOW_MOVED);
        checkRefusedClick(AfterClick.SLOW_EXPIRED);
    }

    @Test public void aMovingButtonOnlyGetsExtraTimeWhenTheWholeWindowMoves() {
        checkRefusedClick(AfterClick.SLIDE);
        checkRefusedClick(AfterClick.SLIDE_CLIPPED);
        checkRefusedClick(AfterClick.SLIDE_EXPIRED);
        checkRefusedClick(AfterClick.SLIDE_COVERED);
        checkRefusedClick(AfterClick.SLIDE_MOVED);
        checkRefusedClick(AfterClick.SLIDE_SCROLL);
        checkRefusedClick(AfterClick.RETURNED_LATE);
    }

    @Test public void oneAlignedReadingAfterARefusalCannotHideAWindowChange() {
        checkRefusedClick(AfterClick.SECOND_FRAME_COVER);
        checkRefusedClick(AfterClick.SECOND_FRAME_SCROLL);
        checkRefusedClick(AfterClick.SECOND_FRAME_MOVE);
    }

    @Test public void returningJustBeforeTheDeadlineStillRequiresConfirmation() {
        checkRefusedClick(AfterClick.SLIDE_BOUNDARY);
        checkRefusedClick(AfterClick.SLIDE_BOUNDARY_COVER);
        checkRefusedClick(AfterClick.SLIDE_BOUNDARY_SCROLL);
        checkRefusedClick(AfterClick.SLIDE_EXPIRED);
    }

    private enum AfterClick { REFUSED, ACCEPTED, SCROLL, CONTENT, MOVED, DOWNLOAD, DISABLED, CAREFUL,
        SLOW_REFUSAL, SLOW_MOVED, SLOW_EXPIRED, LIST_SLOW, LIST_EXPIRED, LIST_SCROLL,
        BLOCKED_READ, BLOCKED_COVER, BLOCKED_EXPIRED, BLOCKED_MOVED,
        LIST_RETURNS, LIST_MISSING, LIST_COVERED, SLIDE, SLIDE_CLIPPED, SLIDE_EXPIRED, SLIDE_COVERED, SLIDE_MOVED, SLIDE_SCROLL,
        SECOND_FRAME_COVER, SECOND_FRAME_SCROLL, SECOND_FRAME_MOVE,
        SLIDE_BOUNDARY, SLIDE_BOUNDARY_COVER, SLIDE_BOUNDARY_SCROLL,
        ENTERING, SHIFTED_ROOT, OUTGOING, COVERED, LATE_NAME, LATE_LOGIN, CHANGED_PAGE, LATE_COVER,
        RETURNED, RETURNED_COVERED, RETURNED_MOVED, RETURNED_SCROLL, RETURNED_LATE, RETURNED_OTHER_PAGE, STALE_COVER }

    @Test public void coordinateOnlyExitRequiresTwoClearFrames() {
        for (String scenario : List.of("stable","moved","cover","blankCover","partial","changed","scroll","click"))
            checkCoordinateExit(scenario);
    }

    private static void checkCoordinateExit(String scenario) {
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        ActiveRootService access = Shadow.extract(service);
        access.acceptTap = true;
        Store store = new Store(service);
        store.setSplashEnabled(true);
        store.setPopupEnabled(false);
        store.setSkipToastEnabled(false);
        android.provider.Settings.Secure.putString(service.getContentResolver(),
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                PermissionAccess.component(service).flattenToShortString());
        Point size = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(size);
        Rect screen = new Rect(0, 0, size.x, size.y);
        AccessibilityWindowInfo window = AccessibilityWindowInfo.obtain();
        shadowOf(window).setId(42);
        shadowOf(window).setType(AccessibilityWindowInfo.TYPE_APPLICATION);
        shadowOf(window).setActive(true);
        shadowOf(window).setBoundsInScreen(screen);
        shadowOf(service).setWindows(List.of(window));
        AccessibilityNodeInfo root = windowNode("", screen, window);
        AccessibilityNodeInfo layer = windowNode("", screen, window);
        AccessibilityNodeInfo poster = windowNode("", screen, window);
        poster.setContentDescription("启动图广告");
        poster.setClickable(true);
        AccessibilityNodeInfo button = windowNode("", new Rect(size.x*3/4, 0, size.x, size.y/8), window);
        button.setContentDescription("跳过");
        Rect ink = new Rect(size.x*4/5, size.y/14, size.x*19/20, size.y/9);
        AccessibilityNodeInfo label = windowNode("跳过", ink, window);
        label.setClassName("android.widget.TextView");
        shadowOf(root).addChild(layer);
        shadowOf(layer).addChild(poster);
        shadowOf(layer).addChild(button);
        shadowOf(button).addChild(label);
        if(scenario.equals("partial")){
            AccessibilityNodeInfo row=windowNode("",new Rect(0,ink.centerY()+3,size.x,ink.bottom+10),window);
            row.setClickable(true);
            shadowOf(root).addChild(row);
        }
        shadowOf(window).setRoot(root);
        access.activeRoot = () -> root;
        SplashSkipper skipper = new SplashSkipper(service);
        try {
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, 42, null);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(110));
            assertEquals("spent a tap on the initial frame", 0, access.tapCount);
            assertTrue(scenario, (boolean)ReflectionHelpers.getField(skipper,"splashWaiting"));
            switch (scenario) {
                case "moved":
                    Rect shifted = new Rect(screen);
                    shifted.offset(0,55);
                    root.setBoundsInScreen(shifted);
                    break;
                case "cover":
                case "blankCover":
                    AccessibilityNodeInfo overlay = windowNode(scenario.equals("cover") ? "下载" : "", ink, window);
                    overlay.setClickable(true);
                    shadowOf(root).addChild(overlay);
                    break;
                case "changed": label.setText("去下载"); break;
                case "scroll": sendWindowEvent(skipper,AccessibilityEvent.TYPE_VIEW_SCROLLED,PKG,42); break;
                case "click": sendWindowEvent(skipper,AccessibilityEvent.TYPE_VIEW_CLICKED,PKG,42); break;
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1100));
            if (scenario.equals("moved")) {
                assertEquals(scenario, 0, access.tapCount);
                root.setBoundsInScreen(screen);
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(850));
            }
            assertEquals(scenario, List.of("stable","moved","partial").contains(scenario) ? 1 : 0, access.tapCount);
        } finally {
            skipper.close();
            service.onDestroy();
        }
    }

    private static void checkRefusedClick(AfterClick change) {
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        ActiveRootService access = Shadow.extract(service);
        access.acceptTap = true;
        Store store = new Store(service);
        store.setSplashEnabled(true);
        store.setPopupEnabled(false);
        store.setSkipToastEnabled(false);
        android.provider.Settings.Secure.putString(service.getContentResolver(),
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                PermissionAccess.component(service).flattenToShortString());
        Point size = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(size);
        Rect screen = new Rect(0, 0, size.x, size.y);
        AccessibilityWindowInfo window = AccessibilityWindowInfo.obtain();
        shadowOf(window).setId(42);
        shadowOf(window).setType(AccessibilityWindowInfo.TYPE_APPLICATION);
        shadowOf(window).setActive(true);
        shadowOf(window).setBoundsInScreen(screen);
        shadowOf(service).setWindows(List.of(window));
        if(android.os.Build.VERSION.SDK_INT>=30)shadowOf(service).setWindowsOnDisplay(Display.DEFAULT_DISPLAY,List.of(window));
        AccessibilityNodeInfo root = windowNode("", screen, window);
        AccessibilityNodeInfo poster = windowNode("", screen, window);
        poster.setContentDescription("启动图广告");
        poster.setClickable(true);
        AccessibilityNodeInfo button = windowNode("", new Rect(size.x*3/4, 0, size.x, size.y/8), window);
        button.setContentDescription("跳过");
        button.setClickable(true);
        Rect ink = new Rect(size.x*4/5, size.y/14, size.x*19/20, size.y/9);
        AccessibilityNodeInfo label = windowNode("跳过", ink, window);
        label.setClassName("android.widget.TextView");
        AccessibilityNodeInfo surface=windowNode("",screen,window);
        shadowOf(root).addChild(surface);
        shadowOf(surface).addChild(poster);
        shadowOf(surface).addChild(button);
        shadowOf(button).addChild(label);
        shadowOf(window).setRoot(root);
        access.activeRoot = () -> root;
        shadowOf(button).setOnPerformActionListener((action, args) -> {
            if(change.name().startsWith("SLOW_"))
                org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMillis(change==AfterClick.SLOW_EXPIRED?1100:670));
            return change == AfterClick.ACCEPTED;
        });
        SplashSkipper skipper = new SplashSkipper(service);
        boolean settling=change==AfterClick.ENTERING||change==AfterClick.SHIFTED_ROOT;
        Rect shifted=new Rect(screen);
        shifted.offset(0,Math.max(1,screen.height()/45));
        if(change==AfterClick.ENTERING)shadowOf(window).setBoundsInScreen(shifted);
        if(change==AfterClick.SHIFTED_ROOT)root.setBoundsInScreen(shifted);
        try {
            String first=change==AfterClick.CHANGED_PAGE?PKG+".FirstActivity":null;
            if(first!=null)shadowOf(service.getPackageManager()).addActivityIfNotPresent(new ComponentName(PKG,first));
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, window.getId(),first);
            if(settling){
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(230));
                assertTrue(change.name(),shadowOf(button).getPerformedActions().isEmpty());
                assertNull(access.tapCallback);
                shadowOf(window).setBoundsInScreen(screen);
                root.setBoundsInScreen(screen);
            }
            for (int i=0;i<120 && shadowOf(button).getPerformedActions().isEmpty();i++)
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10));
            assertEquals(change.name(),List.of(AccessibilityNodeInfo.ACTION_CLICK),shadowOf(button).getPerformedActions());
            assertNull(access.tapCallback);
            if(change.name().startsWith("LIST_")){
                shadowOf(service).setWindowsOnDisplay(Display.DEFAULT_DISPLAY,List.of());
                long wait=change==AfterClick.LIST_EXPIRED?1050:change==AfterClick.LIST_RETURNS?225:590;
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(wait));
                assertNull(access.tapCallback);
                if(change!=AfterClick.LIST_MISSING)
                    shadowOf(service).setWindowsOnDisplay(Display.DEFAULT_DISPLAY,List.of(window));
            }
            if(change.name().startsWith("SLIDE")){
                // The first frame was aligned. During the system transition even
                // the exit moves with the window, returning after the 500 ms mark.
                Rect original=PlayerAd.bounds(button);
                Rect moving=new Rect(original);
                moving.offset(0,shifted.top);
                Rect visible=new Rect(shifted);
                if(change==AfterClick.SLIDE_CLIPPED)assertTrue(visible.intersect(screen));
                shadowOf(window).setBoundsInScreen(visible);
                root.setBoundsInScreen(shifted);
                button.setBoundsInScreen(moving);
                boolean boundary=change.name().startsWith("SLIDE_BOUNDARY");
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(change==AfterClick.SLIDE_EXPIRED?1050:boundary?910:620));
                assertNull(access.tapCallback);
                shadowOf(window).setBoundsInScreen(screen);
                root.setBoundsInScreen(screen);
                button.setBoundsInScreen(original);
                if(boundary){
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(60));
                    assertNull(access.tapCallback);
                }
            }
            if(change.name().startsWith("SECOND_FRAME_")){
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(135));
                assertNull("accepted the first stale frame",access.tapCallback);
            }
            if(change.name().startsWith("RETURNED")){
                // The first frame lined up, then the whole launch window slid down.
                shadowOf(window).setBoundsInScreen(shifted);
                root.setBoundsInScreen(shifted);
                String late=PKG+".PosterActivity";
                shadowOf(service.getPackageManager()).addActivityIfNotPresent(new ComponentName(PKG,late));
                sendWindowEvent(skipper,AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,PKG,window.getId(),late);
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(change==AfterClick.RETURNED_LATE?530:235));
                assertNull(access.tapCallback);
                shadowOf(window).setBoundsInScreen(screen);
                root.setBoundsInScreen(screen);
                if(change==AfterClick.RETURNED_OTHER_PAGE){
                    String other=PKG+".NextActivity";
                    shadowOf(service.getPackageManager()).addActivityIfNotPresent(new ComponentName(PKG,other));
                    sendWindowEvent(skipper,AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,PKG,window.getId(),other);
                }
            }
            if(change==AfterClick.LATE_NAME||change==AfterClick.LATE_LOGIN
                    ||change==AfterClick.CHANGED_PAGE||change==AfterClick.LATE_COVER){
                String page=PKG+(change==AfterClick.LATE_LOGIN?".LoginActivity":".PosterActivity");
                shadowOf(service.getPackageManager()).addActivityIfNotPresent(new ComponentName(PKG,page));
                sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, window.getId(),page);
            }
            switch (change) {
                case BLOCKED_READ:
                case BLOCKED_COVER:
                case BLOCKED_EXPIRED:
                case BLOCKED_MOVED:
                    // A window and its child can be read on opposite sides of
                    // a layout pass while the other process is unresponsive.
                    access.onClear=()->{
                        root.setBoundsInScreen(shifted);
                        org.robolectric.shadows.ShadowSystemClock.advanceBy(
                                Duration.ofMillis(change==AfterClick.BLOCKED_EXPIRED?970:480));
                        access.onClear=()->{
                            root.setBoundsInScreen(screen);
                            access.onClear=null;
                            if(change==AfterClick.BLOCKED_MOVED){
                                ink.offset(-3,0);label.setBoundsInScreen(ink);
                            }
                            if(change==AfterClick.BLOCKED_COVER)access.onClear=()->{
                                AccessibilityNodeInfo overlay=windowNode("下载",ink,window);
                                overlay.setClickable(true);
                                shadowOf(root).addChild(overlay);
                                access.onClear=null;
                            };
                        };
                    };
                    break;
                case STALE_COVER:
                    access.onClear=()->{
                        AccessibilityNodeInfo action=windowNode("下载",new Rect(ink),window);
                        action.setClickable(true);
                        shadowOf(root).addChild(action);
                        access.onClear=null;
                    };
                    break;
                case SLIDE_BOUNDARY_SCROLL:
                case LIST_SCROLL:
                case SECOND_FRAME_SCROLL:
                case SLIDE_SCROLL:
                case RETURNED_SCROLL:
                case SCROLL: sendWindowEvent(skipper, AccessibilityEvent.TYPE_VIEW_SCROLLED, PKG, window.getId());break;
                case CONTENT: access.activeRoot = () -> windowNode("内容", screen, window);break;
                case SECOND_FRAME_MOVE:
                case SLOW_MOVED:
                case SLIDE_MOVED:
                case RETURNED_MOVED:
                case MOVED: ink.offset(-3,0);label.setBoundsInScreen(ink);break;
                case OUTGOING: shadowOf(window).setBoundsInScreen(shifted);break;
                case SLIDE_BOUNDARY_COVER:
                case SECOND_FRAME_COVER:
                case LIST_COVERED:
                case SLIDE_COVERED:
                case RETURNED_COVERED:
                case LATE_COVER:
                case COVERED:
                    AccessibilityNodeInfo cover=windowNode("下载",new Rect(ink),window);
                    cover.setClickable(true);
                    shadowOf(root).addChild(cover);
                    break;
                case DOWNLOAD: label.setText("跳过并下载");break;
                case DISABLED: store.setSplashEnabled(false);break;
                case CAREFUL: new RecognitionSettings(service).override(PKG, RecognitionSettings.Mode.CAREFUL);break;
                default: break;
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
            if(change.name().startsWith("BLOCKED_"))shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(900));
            if(change==AfterClick.STALE_COVER)assertNull("still using the cached controls",access.onClear);
            boolean retry=change==AfterClick.REFUSED||change==AfterClick.LATE_NAME||change==AfterClick.RETURNED
                    ||change==AfterClick.SLOW_REFUSAL||change==AfterClick.LIST_SLOW||change==AfterClick.BLOCKED_READ
                    ||change==AfterClick.LIST_RETURNS||change==AfterClick.SLIDE||change==AfterClick.SLIDE_CLIPPED
                    ||change==AfterClick.SLIDE_BOUNDARY||settling;
            if (retry) {
                assertNotNull(change.name(),access.tapCallback);
                access.tapCallback.onCompleted(null);
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertEquals(change.name(),retry ? 1 : 0,access.tapCount);
            assertEquals(1,shadowOf(button).getPerformedActions().size());
            assertTrue(shadowOf(poster).getPerformedActions().isEmpty());
        } finally {
            skipper.close();
            new RecognitionSettings(service).override(PKG,null);
            service.onDestroy();
        }
    }

    @Test public void genericPopupRetriesOneMissingRootWithoutAnotherContentEvent() {
        assertInitialPopupRootRetry(PopupRootChange.RECOVERED);
        assertInitialPopupRootRetry(PopupRootChange.STILL_MISSING);
    }

    @Test public void adBadgeCanPrecedeTheFirstUsablePopupButtonWithoutAnotherEvent() {
        checkStagedPopup(true, false, true);
    }

    @Test public void stagedPopupRecheckRequiresTheBadgeAndStopsAfterInputOrOneRead() {
        checkStagedPopup(false, false, true);
        checkStagedPopup(true, true, true);
        checkStagedPopup(true, false, false);
    }

    private static void checkStagedPopup(boolean ad, boolean userInput, boolean ready) {
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        ActiveRootService active = Shadow.extract(service);
        Store store = new Store(service);
        store.setSplashEnabled(false);
        store.setPopupEnabled(true);
        store.setSkipToastEnabled(false);
        Point size = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(size);
        AccessibilityWindowInfo window = windowOnDisplay(42, Display.DEFAULT_DISPLAY);
        AccessibilityNodeInfo root = windowNode("", new Rect(0, 0, size.x, size.y), window);
        AccessibilityNodeInfo exit = addGenericPopup(root, size, window, ad ? "广告" : "普通内容");
        exit.setEnabled(false);
        shadowOf(exit).setOnPerformActionListener((action, args) -> false);
        SplashSkipper skipper = new SplashSkipper(service);
        try {
            active.activeRoot = () -> root;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, window.getId());
            AtomicInteger reads = new AtomicInteger();
            active.activeRoot = () -> { reads.incrementAndGet(); return root; };
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(150));
            assertEquals(1, reads.get());
            assertTrue(shadowOf(exit).getPerformedActions().isEmpty());
            if (userInput) sendWindowEvent(skipper, AccessibilityEvent.TYPE_VIEW_SCROLLED, PKG, window.getId());
            exit.setEnabled(ready);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3));
            if (ad && ready && !userInput) {
                assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK), shadowOf(exit).getPerformedActions());
            } else {
                assertTrue(shadowOf(exit).getPerformedActions().isEmpty());
                assertEquals(ad && !userInput ? 2 : 1, reads.get());
            }
        } finally {
            skipper.close();
        }
    }

    @Test public void partiallyReadPopupWaitsForOneCompleteTreeInTheSameWindow() {
        assertPartialPopupTreeRetry(false);
        assertPartialPopupTreeRetry(true);
    }

    private static void assertPartialPopupTreeRetry(boolean recovers) {
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        ActiveRootService shadowService = Shadow.extract(service);
        Store store = new Store(service);
        store.setSplashEnabled(false);
        store.setPopupEnabled(true);
        store.setSkipToastEnabled(false);
        Point display = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(display);
        Rect screen = new Rect(0, 0, display.x, display.y);
        AccessibilityWindowInfo window = windowOnDisplay(42, Display.DEFAULT_DISPLAY);
        AccessibilityNodeInfo partial = windowNode("", screen, window);
        AccessibilityNodeInfo full = windowNode("", screen, window);
        AccessibilityNodeInfo partialButton = addGenericPopup(partial, display, window);
        AccessibilityNodeInfo fullButton = addGenericPopup(full, display, window);
        shadowOf(partialButton).setOnPerformActionListener((action, args) -> false);
        shadowOf(fullButton).setOnPerformActionListener((action, args) -> false);
        List<AccessibilityNodeInfo> children = ReflectionHelpers.getField(shadowOf(partial), "children");
        children.add(null);
        assertNull(partial.getChild(partial.getChildCount() - 1));

        SplashSkipper skipper = new SplashSkipper(service);
        try {
            shadowService.activeRoot = () -> partial;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, window.getId());
            AtomicInteger reads = new AtomicInteger();
            shadowService.activeRoot = () -> reads.getAndIncrement() == 0 || !recovers ? partial : full;
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertTrue(shadowOf(partialButton).getPerformedActions().isEmpty());
            if (recovers) {
                assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK), shadowOf(fullButton).getPerformedActions());
            } else {
                assertEquals(2, reads.get());
                assertTrue(shadowOf(fullButton).getPerformedActions().isEmpty());
            }
        } finally {
            skipper.close();
        }
    }

    @Test public void genericPopupRootRetryDoesNotSurviveInputOrAWindowChange() {
        assertInitialPopupRootRetry(PopupRootChange.USER_CLICK);
        assertInitialPopupRootRetry(PopupRootChange.NEW_WINDOW);
        assertInitialPopupRootRetry(PopupRootChange.NEW_PACKAGE);
        assertInitialPopupRootRetry(PopupRootChange.MISMATCH);
    }

    @Test @Config(sdk = 34)
    public void scrollingCancelsTheQueuedPopupRootRetry() {
        assertInitialPopupRootRetry(PopupRootChange.USER_SCROLL);
    }

    private enum PopupRootChange { RECOVERED, STILL_MISSING, USER_CLICK, USER_SCROLL, NEW_WINDOW, NEW_PACKAGE, MISMATCH }

    private static void assertInitialPopupRootRetry(PopupRootChange change) {
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        ActiveRootService shadowService = Shadow.extract(service);
        Store store = new Store(service);
        store.setPopupEnabled(true);
        store.setSplashEnabled(false);
        Point display = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(display);
        Rect screen = new Rect(0, 0, display.x, display.y);
        AccessibilityWindowInfo window = windowOnDisplay(42, Display.DEFAULT_DISPLAY);
        AccessibilityWindowInfo nextWindow = windowOnDisplay(43, Display.DEFAULT_DISPLAY);
        AccessibilityNodeInfo root = windowNode("", screen, window);
        AccessibilityNodeInfo nextRoot = windowNode("", screen, nextWindow);
        AccessibilityNodeInfo button = addGenericPopup(root, display, window);
        AccessibilityNodeInfo nextButton = addGenericPopup(nextRoot, display, nextWindow);
        shadowOf(button).setOnPerformActionListener((action, args) -> false);
        shadowOf(nextButton).setOnPerformActionListener((action, args) -> false);
        SplashSkipper skipper = new SplashSkipper(service);
        try {
            shadowService.activeRoot = () -> root;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, window.getId());
            AtomicInteger probes = new AtomicInteger();
            shadowService.activeRoot = () -> {
                probes.incrementAndGet();
                return change == PopupRootChange.MISMATCH ? nextRoot : null;
            };
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(65));
            assertEquals(1, probes.get());
            assertTrue(shadowOf(button).getPerformedActions().isEmpty());

            if (change == PopupRootChange.USER_CLICK) {
                sendWindowEvent(skipper, AccessibilityEvent.TYPE_VIEW_CLICKED, PKG, window.getId());
            }
            if (change == PopupRootChange.USER_SCROLL) {
                sendWindowEvent(skipper, AccessibilityEvent.TYPE_VIEW_SCROLLED, PKG, window.getId());
            }
            if (change == PopupRootChange.NEW_WINDOW || change == PopupRootChange.NEW_PACKAGE) {
                String pkg = change == PopupRootChange.NEW_PACKAGE ? "another.app" : PKG;
                for (AccessibilityNodeInfo node : UiDriver.walkComplete(nextRoot)) node.setPackageName(pkg);
                shadowService.activeRoot = () -> nextRoot;
                AccessibilityEvent changed = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
                changed.setPackageName(pkg);
                shadowOf(changed).setWindowId(nextWindow.getId());
                changed.setContentChangeTypes(AccessibilityEvent.CONTENT_CHANGE_TYPE_STATE_DESCRIPTION);
                skipper.event(changed);
                changed.recycle();
            }
            shadowService.activeRoot = () -> {
                probes.incrementAndGet();
                switch (change) {
                    case STILL_MISSING: return null;
                    case NEW_WINDOW:
                    case NEW_PACKAGE: return nextRoot;
                    default: return root;
                }
            };
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            if (change == PopupRootChange.RECOVERED) {
                assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK), shadowOf(button).getPerformedActions());
                sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, PKG, window.getId());
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
                assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK), shadowOf(button).getPerformedActions());
            } else {
                assertEquals(change.name(), change == PopupRootChange.STILL_MISSING ? 2 : 1, probes.get());
                assertTrue(change.name(), shadowOf(button).getPerformedActions().isEmpty());
                assertTrue(change.name(), shadowOf(nextButton).getPerformedActions().isEmpty());
            }
        } finally {
            skipper.close();
        }
    }

    @Test public void catalogPopupCanRetryWindowCheckButDoesNotRetryARejectedClick() {
        String pkg = "com.sdu.didi.psnger";
        String activity = "com.didi.sdk.app.MainActivity";
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        shadowOf(service.getPackageManager()).addActivityIfNotPresent(new ComponentName(pkg, activity));
        ActiveRootService shadowService = Shadow.extract(service);
        Point display = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(display);
        Rect closeBounds = new Rect(display.x * 3 / 4, display.y / 4,
                display.x * 9 / 10, display.y / 4 + 36);
        AccessibilityWindowInfo window = windowOnDisplay(42, Display.DEFAULT_DISPLAY);
        AccessibilityNodeInfo root = windowNode("", new Rect(0, 0, display.x, display.y), window);
        root.setPackageName(pkg);
        AccessibilityNodeInfo banner = windowNode("", closeBounds, window);
        banner.setPackageName(pkg);
        banner.setClassName("android.widget.ImageView");
        banner.setViewIdResourceName(pkg + ":id/second_entrance_img");
        AccessibilityNodeInfo button = windowNode("", closeBounds, window);
        button.setPackageName(pkg);
        button.setClassName("android.widget.ImageView");
        button.setViewIdResourceName(pkg + ":id/left_close_img");
        button.setClickable(true);
        shadowOf(button).setOnPerformActionListener((action, args) -> false);
        shadowOf(root).addChild(banner);
        shadowOf(root).addChild(button);
        new Store(service).setPopupEnabled(true);
        SplashSkipper skipper = new SplashSkipper(service);
        try {
            shadowService.activeRoot = () -> root;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, pkg, window.getId(), activity);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(65));

            AtomicInteger reads = new AtomicInteger();
            shadowService.activeRoot = () -> reads.getAndIncrement() == 0 ? root : null;
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(130));
            assertEquals(2, reads.get());
            assertTrue(shadowOf(button).getPerformedActions().isEmpty());

            shadowService.activeRoot = () -> root;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, pkg, window.getId());
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK), shadowOf(button).getPerformedActions());

            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, pkg, window.getId());
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK), shadowOf(button).getPerformedActions());
        } finally {
            skipper.close();
        }
    }

    @Test public void timeLimitedCatalogPopupRestartsOnlyForANewVerifiedActivityWindow() {
        String pkg = "com.jingdong.pdj";
        String activity = "pdj.main.MainActivity";
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        shadowOf(service.getPackageManager()).addActivityIfNotPresent(new ComponentName(pkg, activity));
        ActiveRootService shadowService = Shadow.extract(service);
        Point display = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(display);
        new Store(service).setPopupEnabled(true);
        SplashSkipper skipper = new SplashSkipper(service);
        try {
            for (int windowId = 41; windowId <= 43; windowId++) {
                AccessibilityWindowInfo window = AccessibilityWindowInfo.obtain();
                shadowOf(window).setId(windowId);
                AccessibilityNodeInfo root = windowNode("", new Rect(0, 0, display.x, display.y), window);
                root.setPackageName(pkg);
                AccessibilityNodeInfo close = windowNode("", new Rect(display.x * 3 / 4, display.y / 4,
                        display.x * 9 / 10, display.y / 4 + 36), window);
                close.setPackageName(pkg);
                close.setContentDescription("关闭");
                close.setViewIdResourceName(pkg + ":id/ivClose");
                close.setClickable(true);
                shadowOf(close).setOnPerformActionListener((action, args) -> false);
                shadowOf(root).addChild(close);
                shadowService.activeRoot = () -> root;

                String windowClass = windowId == 42 ? "android.app.Dialog" : activity;
                if (windowId == 41) {
                    close.setVisibleToUser(false);
                    sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, pkg, windowId, windowClass);
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(11));
                    close.setVisibleToUser(true);
                }
                sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, pkg, windowId, windowClass);
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
                assertEquals("window " + windowId,
                        windowId == 43 ? List.of(AccessibilityNodeInfo.ACTION_CLICK) : List.of(),
                        shadowOf(close).getPerformedActions());
            }
        } finally {
            skipper.close();
        }
    }

    @Test public void splashRevalidatesNativeClickWhenTheSameNodeChangesPurpose() {
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        ActiveRootService shadowService = Shadow.extract(service);
        Store store = new Store(service);
        store.setSplashEnabled(true);
        Point display = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(display);
        AccessibilityNodeInfo root = node("", new Rect(0, 0, display.x, display.y));
        AccessibilityNodeInfo button = node("跳过 5", new Rect(display.x * 3 / 4, display.y / 20,
                display.x * 19 / 20, display.y / 10));
        button.setClickable(true);
        shadowOf(button).setOnPerformActionListener((action, args) -> false);
        shadowOf(root).addChild(button);
        shadowOf(root).addChild(node("广告", new Rect(0, display.y * 3 / 4, display.x / 12, display.y * 4 / 5)));
        SplashSkipper skipper = new SplashSkipper(service);
        try {
            shadowService.activeRoot = () -> root;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
            AtomicInteger reads = new AtomicInteger();
            shadowService.activeRoot = () -> {
                if (reads.incrementAndGet() == 2) button.setText("查看详情");
                return root;
            };
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250));
            assertTrue(reads.get() >= 2);
            assertTrue(shadowOf(button).getPerformedActions().isEmpty());

            button.setText("跳过 5");
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350));
            assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK), shadowOf(button).getPerformedActions());
        } finally {
            skipper.close();
        }
    }

    @Test public void splashPreviewMatchesWithoutClickingAndReopeningAfterClearSkips() {
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        ActiveRootService shadowService = Shadow.extract(service);
        Store store = new Store(service);
        store.setSplashEnabled(true);
        store.setSkipToastEnabled(false);
        long before = store.splashCount();
        Point display = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(display);
        Rect screen = new Rect(0, 0, display.x, display.y);
        AccessibilityNodeInfo home = node("净屏", screen);
        home.setPackageName(service.getPackageName());
        AccessibilityNodeInfo ad = node("", screen);
        AccessibilityNodeInfo button = node("跳过 5", new Rect(display.x * 3 / 4, display.y / 20,
                display.x * 19 / 20, display.y / 10));
        button.setClickable(true);
        shadowOf(ad).addChild(button);
        shadowOf(ad).addChild(node("广告", new Rect(0, display.y * 3 / 4, display.x / 12, display.y * 4 / 5)));
        AccessibilityNodeInfo content = node("已进入测试内容", screen);
        shadowOf(button).setOnPerformActionListener((action, args) -> {
            shadowService.activeRoot = () -> content;
            return true;
        });

        CustomSkipRule draft = new CustomSkipRule(PKG, "", CustomSkipRule.SPLASH, "", "跳过 5", "");
        SplashSkipper skipper = new SplashSkipper(service);
        try {
            shadowService.activeRoot = () -> home;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, service.getPackageName());
            assertTrue(skipper.startRulePreview(List.of(draft), previewTarget(service)));
            SkipDiagnostics.LOCAL.start(PKG, 1);
            shadowService.activeRoot = () -> ad;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
            assertTrue(RulePreview.LOCAL.summary(true).contains("规则匹配通过"));
            assertTrue(SkipDiagnostics.LOCAL.summary(true, true)
                    .startsWith("净屏开屏诊断\n" + SkipDiagnostics.Phase.PREVIEW_ACTIVE.label));
            assertTrue(shadowOf(button).getPerformedActions().isEmpty());
            assertEquals(before, store.splashCount());

            shadowService.activeRoot = () -> home;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, service.getPackageName());
            RulePreview.LOCAL.clear();
            shadowService.activeRoot = () -> ad;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
            assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK), shadowOf(button).getPerformedActions());
            assertSame(content, service.getRootInActiveWindow());
            assertEquals(before + 1, store.splashCount());
            assertTrue(SkipDiagnostics.LOCAL.summary(true, true)
                    .startsWith("净屏开屏诊断\n" + SkipDiagnostics.Phase.CONFIRMED.label));
        } finally {
            RulePreview.LOCAL.clear();
            SkipDiagnostics.LOCAL.clear();
            skipper.close();
        }
    }

    // All tests using the fixed 1080 x 2400 fixtures below must also model
    // that display, otherwise a valid top-right node is outside Robolectric's screen.
    @Test @Config(qualifiers="w360dp-h800dp-xxhdpi")
    public void delayedLaunchWindowCanConfirmAfterPollingEnds() {
        assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK), clicksAfterDelayedWindow(42, 42, 550, 0, null));
    }

    @Test public void previewReadsAControlDrawnWithoutAnotherAccessibilityEvent() {
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        LaunchTarget target = previewTarget(service);
        String activity = PKG + ".MainActivity";
        shadowOf(service.getPackageManager()).addActivityIfNotPresent(new ComponentName(PKG, activity));
        ActiveRootService shadowService = Shadow.extract(service);
        Point display = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(display);
        AccessibilityWindowInfo window = windowOnDisplay(42, Display.DEFAULT_DISPLAY);
        AccessibilityNodeInfo root = windowNode("", new Rect(0, 0, display.x, display.y), window);
        AccessibilityNodeInfo button = windowNode("跳过 5", new Rect(display.x * 3 / 4, display.y / 20,
                display.x * 19 / 20, display.y / 10), window);
        button.setClickable(true);
        CustomSkipRule rule = new CustomSkipRule(PKG, activity, CustomSkipRule.SPLASH, "", "跳过 5", "");
        SplashSkipper skipper = new SplashSkipper(service);
        try {
            assertTrue(skipper.startRulePreview(List.of(rule), target));
            shadowService.activeRoot = () -> root;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, window.getId(), activity);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(120));
            assertTrue(RulePreview.LOCAL.summary(true).contains(SkipDiagnostics.Phase.NO_READABLE_TARGET.label));

            shadowOf(root).addChild(button);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500));
            assertTrue(RulePreview.LOCAL.summary(true).contains("规则匹配通过"));
            assertTrue(shadowOf(button).getPerformedActions().isEmpty());
        } finally {
            RulePreview.LOCAL.clear();
            skipper.close();
        }
    }

    @Test public void returnRuleNeedsAVerifiedWindowInPreviewAndExecution() {
        verifyReturnRuleWindow(-1, false);
        verifyReturnRuleWindow(42, true);
    }

    private static void verifyReturnRuleWindow(int windowId, boolean eligible) {
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        ActiveRootService shadowService = Shadow.extract(service);
        Point display = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(display);
        AccessibilityNodeInfo home = node("净屏", new Rect(0, 0, display.x, display.y));
        home.setPackageName(service.getPackageName());
        AccessibilityNodeInfo modal = node("", new Rect(display.x / 5, display.y / 3,
                display.x * 4 / 5, display.y * 2 / 3));
        AccessibilityNodeInfo prompt = node("发现新版本", new Rect(display.x / 4, display.y * 2 / 5,
                display.x * 3 / 4, display.y / 2));
        if (windowId >= 0) {
            AccessibilityWindowInfo window = AccessibilityWindowInfo.obtain();
            shadowOf(window).setId(windowId);
            shadowOf(modal).setAccessibilityWindowInfo(window);
            shadowOf(prompt).setAccessibilityWindowInfo(window);
        }
        shadowOf(modal).addChild(prompt);
        CustomSkipRule rule = new CustomSkipRule(PKG, CustomSkipRule.POPUP, CustomSkipRule.BACK,
                "=发现新版本", false, 0, false, 1);
        Store store = new Store(service);
        store.setPopupEnabled(true);
        store.saveCustomSkipRules(List.of(rule));
        SplashSkipper skipper = new SplashSkipper(service);
        try {
            assertTrue(skipper.startRulePreview(List.of(rule), previewTarget(service)));
            shadowService.activeRoot = () -> modal;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, windowId);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
            String report = RulePreview.LOCAL.summary(true);
            assertEquals(eligible, report.contains("规则匹配通过"));
            if (!eligible) assertTrue(report.contains(SkipDiagnostics.Phase.WINDOW_UNAVAILABLE.label));
            assertTrue(shadowService.getGlobalActionsPerformed().isEmpty());

            shadowService.activeRoot = () -> home;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, service.getPackageName());
            RulePreview.LOCAL.clear();
            shadowService.activeRoot = () -> modal;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, windowId);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
            assertTrue("allow time for a dialog message before backing out",
                    shadowService.getGlobalActionsPerformed().isEmpty());
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
            assertEquals(eligible ? List.of(AccessibilityService.GLOBAL_ACTION_BACK) : List.of(),
                    shadowService.getGlobalActionsPerformed());
        } finally {
            RulePreview.LOCAL.clear();
            skipper.close();
        }
    }

    @Test public void userClickBeforeSplashReadbackDoesNotCountAsAutomaticDismissal() throws Exception {
        assertDismissalAfterClick(true, false);
    }

    @Test public void userClickBeforePopupReadbackDoesNotCountAsAutomaticDismissal() throws Exception {
        assertDismissalAfterClick(false, false);
    }

    @Test public void popupServiceOwnClickEventStillAllowsConfirmation() throws Exception {
        assertDismissalAfterClick(false, true);
    }

    @Test public void popupWithoutAnEventSourceRequiresUniqueClickEvidence() {
        assertSourceLessPopupClick("关闭广告", false, true);
        assertSourceLessPopupClick("查看详情", false, false);
        assertSourceLessPopupClick("关闭广告", true, false);
    }

    private enum TapOutcome { DISMISSED, CANCELLED, NEW_ACTIVITY, REPLACED, CONFLICT,
        QUEUED, LATE_INPUT, QUEUED_REPLACED, OBSOLETE }

    @Test public void onlyTheOriginalCompletedGestureCanClaimASourceLessClick() {
        for (TapOutcome outcome : TapOutcome.values()) checkGestureEcho(outcome);
    }

    @Test public void aBlockedDialogCanPostItsTapAsTheHostReturns() {
        checkDialogTap(360, 14, 41, "关闭广告", true);
    }

    @Test public void aSlowDialogDoesNotClaimAnUnrelatedOrLaterTap() {
        checkDialogTap(360, 170, 41, "关闭广告", false);
        checkDialogTap(360, 14, 41, "查看详情", false);
        checkDialogTap(360, 14, 43, "关闭广告", false);
        checkDialogTap(360, 14, 42, "关闭广告", false);
        checkDialogTap(0, 375, 41, "关闭广告", false);
    }

    @Test public void aRestartedHostCanBeObservedBeforeItsDialogWithoutAnActivityEvent() {
        checkDialogTap(360, 14, 43, "关闭广告", true, DialogRoute.RESTARTED);
    }

    @Test public void aRestartedHostDoesNotExplainAJumpToAnotherWindow() {
        checkDialogTap(360, 14, 41, "关闭广告", false, DialogRoute.RESTARTED);
        checkDialogTap(360, 14, 44, "关闭广告", false, DialogRoute.RESTARTED);
        checkDialogTap(360, 170, 43, "关闭广告", false, DialogRoute.RESTARTED);
        checkDialogTap(360, 14, 43, "关闭广告", false, DialogRoute.EXPIRED);
    }

    @Test public void theActiveWindowListCanVerifyAnUnavailableRootAfterADialogTap() {
        checkDialogTap(360, 14, 41, "关闭广告", true, DialogRoute.WINDOW_LIST);
        checkDialogTap(360, 14, 41, "关闭广告", false, DialogRoute.MISSING);
    }

    @Test public void aStalledButtonCanPostAfterAnotherUiFrame() {
        checkDialogTap(360, 64, 41, "关闭广告", true);
    }

    @Test public void aLaterUserClickCannotBeClaimedAfterAStall() {
        checkDialogTap(360, 120, 41, "关闭广告", false);
        checkDialogTap(360, 64, 41, "查看详情", false);
        checkDialogTap(360, 64, 42, "关闭广告", false);
        checkDialogTap(360, 64, 43, "关闭广告", false);
    }

    @Test public void aReplacementPageCanAnnounceItsContentBeforeTheDialog() {
        checkDialogTap(360, 14, 43, "关闭广告", true, DialogRoute.CONTENT_FIRST);
    }

    @Test public void aConfirmedReturnCanPrecedeTheNextWindowAnnouncement() {
        checkDialogTap(360, 64, 43, "关闭广告", true, DialogRoute.CONTENT_FIRST);
    }

    @Test public void aContentSignalDoesNotExplainAnOlderOrUnrelatedWindow() {
        checkDialogTap(360, 14, 41, "关闭广告", false, DialogRoute.CONTENT_FIRST);
        checkDialogTap(360, 14, 44, "关闭广告", false, DialogRoute.CONTENT_FIRST);
        checkDialogTap(360, 14, 43, "关闭广告", false, DialogRoute.CONTENT_EXPIRED);
    }

    @Test public void scrollingTheReplacementPageCancelsPendingAttribution() {
        checkDialogTap(360, 64, 43, "关闭广告", true, DialogRoute.CONTENT_INPUT);
    }

    private enum DialogRoute { DIRECT, RESTARTED, EXPIRED, WINDOW_LIST, MISSING, CONTENT_FIRST, CONTENT_EXPIRED, CONTENT_INPUT }

    private static void checkDialogTap(int blocked, int delay, int destination, String caption, boolean expected) {
        checkDialogTap(blocked, delay, destination, caption, expected, DialogRoute.DIRECT);
    }

    private static void checkDialogTap(int blocked, int delay, int destination, String caption, boolean expected,
                                       DialogRoute route) {
        boolean restarted = route == DialogRoute.RESTARTED || route == DialogRoute.EXPIRED;
        boolean contentFirst = route == DialogRoute.CONTENT_FIRST || route == DialogRoute.CONTENT_EXPIRED
                || route == DialogRoute.CONTENT_INPUT;
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        ActiveRootService access = Shadow.extract(service);
        access.acceptTap = true;
        Store store = new Store(service);
        store.setPopupEnabled(true);
        store.setSkipToastEnabled(false);
        store.saveCustomSkipRules(List.of(new CustomSkipRule(PKG, CustomSkipRule.POPUP,
                "关闭广告", "广告", false, 0, true, 1)));
        android.provider.Settings.Secure.putString(service.getContentResolver(),
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                PermissionAccess.component(service).flattenToShortString());
        String activity = PKG + ".Watch";
        shadowOf(service.getPackageManager()).addActivityIfNotPresent(new ComponentName(PKG, activity));
        Point size = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(size);
        Rect bounds = new Rect(0, 0, size.x, size.y);
        AccessibilityWindowInfo host = windowOnDisplay(41, Display.DEFAULT_DISPLAY);
        AccessibilityWindowInfo dialog = windowOnDisplay(42, Display.DEFAULT_DISPLAY);
        shadowOf(dialog).setType(AccessibilityWindowInfo.TYPE_APPLICATION);
        shadowOf(dialog).setActive(true);
        shadowOf(dialog).setBoundsInScreen(bounds);
        shadowOf(service).setWindows(List.of(dialog));
        AccessibilityNodeInfo content = windowNode("正文", bounds, host);
        AccessibilityNodeInfo root = windowNode("", bounds, dialog);
        AccessibilityNodeInfo button = addGenericPopup(root, size, dialog);
        button.setClassName("android.widget.Button");
        shadowOf(dialog).setRoot(root);
        long before = store.popupCount();
        SplashSkipper skipper = new SplashSkipper(service);
        try {
            access.activeRoot = () -> content;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, 41, activity);
            if (restarted) {
                // The system reports the transient starting window (40), but its live
                // root already belongs to the replacement page. Only the dialog
                // gets a subsequent state event until the gesture closes it.
                access.activeRoot = () -> windowNode("正文", bounds,
                        windowOnDisplay(43, Display.DEFAULT_DISPLAY));
                sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, 40, "android.view.View");
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(route == DialogRoute.EXPIRED ? 1600 : 410));
            }
            if (contentFirst) {
                // The replacement page has no activity announcement before the modal.
                // It also takes longer than the verification retry to announce its return.
                access.activeRoot = () -> windowNode("正文", bounds,
                        windowOnDisplay(43, Display.DEFAULT_DISPLAY));
                sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, PKG, 43, "android.view.View");
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(route == DialogRoute.CONTENT_EXPIRED ? 1600 : 410));
            }
            access.activeRoot = () -> root;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, 42, "android.app.AlertDialog");
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
            assertNotNull(access.tapCallback);
            access.tapCallback.onCompleted(null);
            long interactions = ReflectionHelpers.getField(skipper, "userInteraction");
            // The receiving app processes ACTION_UP just as a blocked window query returns.
            AtomicInteger reads = new AtomicInteger();
            access.activeRoot = () -> {
                if (reads.incrementAndGet() == 1)
                    org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMillis(blocked));
                return root;
            };
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(351));
            assertTrue(reads.get() > 0);
            access.activeRoot = () -> destination == 42 ? root :
                    windowNode("正文", bounds, windowOnDisplay(destination, Display.DEFAULT_DISPLAY));
            if (route == DialogRoute.WINDOW_LIST || route == DialogRoute.MISSING) {
                access.activeRoot = () -> null;
                shadowOf(host).setType(AccessibilityWindowInfo.TYPE_APPLICATION);
                shadowOf(host).setActive(true);
                shadowOf(host).setFocused(route == DialogRoute.WINDOW_LIST);
                shadowOf(host).setRoot(content);
                shadowOf(service).setWindows(List.of(host));
            }
            org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMillis(delay));
            AccessibilityEvent click = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_VIEW_CLICKED);
            click.setPackageName(PKG);
            click.setClassName(button.getClassName());
            click.setEventTime(SystemClock.uptimeMillis());
            click.getText().add(caption);
            shadowOf(click).setWindowId(42);
            shadowOf(click).setSourceNode(null);
            skipper.event(click);
            click.recycle();
            long after = ReflectionHelpers.getField(skipper, "userInteraction");
            assertEquals(interactions + (expected ? 0 : 1), after);
            if (restarted)
                sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, destination, activity);
            else if (!contentFirst) access.activeRoot = () -> content;
            if (route == DialogRoute.CONTENT_INPUT) {
                sendWindowEvent(skipper, AccessibilityEvent.TYPE_VIEW_SCROLLED, PKG, destination);
                assertEquals(after + 1, (long)ReflectionHelpers.getField(skipper, "userInteraction"));
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1200));
            assertEquals(before + (expected && route != DialogRoute.CONTENT_INPUT ? 1 : 0), store.popupCount());
        } finally {
            skipper.close();
            service.onDestroy();
        }
    }

    private static void checkGestureEcho(TapOutcome outcome) {
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        ActiveRootService access = Shadow.extract(service);
        access.acceptTap = true;
        Store store = new Store(service);
        store.setPopupEnabled(true);
        store.setSkipToastEnabled(false);
        store.saveCustomSkipRules(List.of(new CustomSkipRule(PKG, CustomSkipRule.POPUP,
                "关闭广告", "广告", false, 0, true, 1)));
        android.provider.Settings.Secure.putString(service.getContentResolver(),
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                PermissionAccess.component(service).flattenToShortString());
        for (String page : List.of(PKG + ".First", PKG + ".Next"))
            shadowOf(service.getPackageManager()).addActivityIfNotPresent(new ComponentName(PKG, page));
        Point display = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(display);
        Rect screen = new Rect(0, 0, display.x, display.y);
        AccessibilityWindowInfo window = AccessibilityWindowInfo.obtain();
        shadowOf(window).setId(42);
        shadowOf(window).setType(AccessibilityWindowInfo.TYPE_APPLICATION);
        shadowOf(window).setActive(true);
        shadowOf(window).setBoundsInScreen(screen);
        shadowOf(service).setWindows(List.of(window));
        AccessibilityNodeInfo ad = windowNode("", screen, window);
        AccessibilityNodeInfo exit = addGenericPopup(ad, display, window);
        exit.setClassName("android.widget.Button");
        exit.setViewIdResourceName(PKG + ":id/close");
        shadowOf(window).setRoot(ad);
        access.activeRoot = () -> ad;
        long before = store.popupCount();
        SplashSkipper skipper = new SplashSkipper(service);
        try {
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, 42, PKG + ".First");
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
            assertNotNull(access.tapCallback);
            if (outcome == TapOutcome.CANCELLED) access.tapCallback.onCancelled(null);
            else access.tapCallback.onCompleted(null);
            AccessibilityNodeInfo content = windowNode("内容", screen, window);
            access.activeRoot = () -> content;
            shadowOf(window).setRoot(content);
            if (outcome == TapOutcome.NEW_ACTIVITY)
                sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, 42, PKG + ".Next");
            if (outcome == TapOutcome.REPLACED || outcome == TapOutcome.QUEUED_REPLACED) {
                AccessibilityNodeInfo second = windowNode("关闭广告", new Rect(5, 15, 95, 55), window);
                second.setClassName(exit.getClassName());
                second.setViewIdResourceName(PKG + ":id/other_close");
                second.setClickable(true);
                shadowOf(content).addChild(second);
            }
            long interactions = ReflectionHelpers.getField(skipper, "userInteraction");
            // Event time is assigned on input. Advancing the clock without draining
            // the main queue simulates Android delivering it after the dialog closed.
            long created=SystemClock.uptimeMillis();
            if(outcome==TapOutcome.QUEUED || outcome==TapOutcome.QUEUED_REPLACED || outcome==TapOutcome.LATE_INPUT)
                org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMillis(1050));
            if(outcome==TapOutcome.OBSOLETE)
                org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMillis(3500));
            AccessibilityEvent click = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_VIEW_CLICKED);
            click.setPackageName(PKG);
            click.setClassName(exit.getClassName());
            click.setEventTime(outcome==TapOutcome.LATE_INPUT ? SystemClock.uptimeMillis() : created);
            click.getText().add("关闭广告");
            if (outcome == TapOutcome.CONFLICT) click.setContentDescription("其它按钮");
            shadowOf(click).setWindowId(42);
            shadowOf(click).setSourceNode(null);
            skipper.event(click);
            click.recycle();
            boolean ours = outcome == TapOutcome.DISMISSED || outcome == TapOutcome.QUEUED;
            long after = ReflectionHelpers.getField(skipper, "userInteraction");
            assertEquals(outcome.name(), interactions + (ours ? 0 : 1), after);
            access.activeRoot = () -> windowNode("内容", screen, window);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1100));
            assertEquals(outcome.name(), before + (ours ? 1 : 0), store.popupCount());
        } finally {
            skipper.close();
            service.onDestroy();
        }
    }

    private static void assertSourceLessPopupClick(String eventText, boolean ambiguous, boolean confirmed) {
        assertSourceLessPopupClick(eventText,ambiguous,confirmed,false,0);
    }
    @Test public void savedRuleAcceptsOnlyAnAttributedUniqueSourceLessEcho(){
        assertSourceLessPopupClick("关闭广告",false,true,true,AccessibilityNodeInfo.ACTION_CLICK);
        assertSourceLessPopupClick("关闭广告",false,false,true,0);
        assertSourceLessPopupClick("查看详情",false,false,true,AccessibilityNodeInfo.ACTION_CLICK);
    }
    @Test public void savedRuleAcceptsAnOnTimeActionDeliveredAfterTheWindowCloses(){
        assertSourceLessPopupClick("关闭广告",false,true,true,AccessibilityNodeInfo.ACTION_CLICK,1050,0);
    }
    @Test public void delayedAttributedBuiltinClickStillRequiresTheOriginalLabel(){
        assertSourceLessPopupClick("关闭广告",false,true,false,AccessibilityNodeInfo.ACTION_CLICK,1050,0);
        assertSourceLessPopupClick("查看详情",false,false,false,AccessibilityNodeInfo.ACTION_CLICK,1050,0);
        assertSourceLessPopupClick("关闭广告",false,false,false,0,1050,0);
    }
    @Test public void lateDeliveryCannotTurnNewOrUnattributedInputIntoARuleAction(){
        assertSourceLessPopupClick("关闭广告",false,false,true,0,1050,0);
        assertSourceLessPopupClick("关闭广告",false,false,true,AccessibilityNodeInfo.ACTION_CLICK,1050,1000);
        assertSourceLessPopupClick("关闭广告",false,false,true,AccessibilityNodeInfo.ACTION_CLICK,3500,0);
        assertSourceLessPopupClick("查看详情",false,false,true,AccessibilityNodeInfo.ACTION_CLICK,1050,0);
        assertSourceLessPopupClick("关闭广告",true,false,true,AccessibilityNodeInfo.ACTION_CLICK,1050,0);
    }
    private static void assertSourceLessPopupClick(String eventText, boolean ambiguous, boolean confirmed,
                                                   boolean savedRule,int actionId) {
        assertSourceLessPopupClick(eventText,ambiguous,confirmed,savedRule,actionId,0,0);
    }
    private static void assertSourceLessPopupClick(String eventText, boolean ambiguous, boolean confirmed,
                                                   boolean savedRule,int actionId,long deliveryDelay,long eventDelay) {
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        ActiveRootService shadowService = Shadow.extract(service);
        Store store = new Store(service);
        if(savedRule)store.saveCustomSkipRules(List.of(new CustomSkipRule(PKG,"",CustomSkipRule.POPUP,"","关闭广告","广告")));
        store.setPopupEnabled(true);
        store.setSkipToastEnabled(false);
        long before = store.popupCount();
        Point display = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(display);
        AccessibilityWindowInfo window = AccessibilityWindowInfo.obtain();
        shadowOf(window).setId(42);
        Rect screen = new Rect(0, 0, display.x, display.y);
        AccessibilityNodeInfo root = windowNode("", screen, window);
        AccessibilityNodeInfo button = addGenericPopup(root, display, window);
        button.setClassName("android.widget.Button");
        shadowOf(button).setOnPerformActionListener((action, args) -> true);
        if (ambiguous) {
            AccessibilityNodeInfo duplicate = windowNode("关闭广告",
                    new Rect(15, 15, display.x / 4, display.y / 10), window);
            duplicate.setClassName("android.widget.Button");
            duplicate.setClickable(true);
            shadowOf(root).addChild(duplicate);
        }
        SplashSkipper skipper = new SplashSkipper(service);
        try {
            shadowService.activeRoot = () -> root;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, 42);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
            assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK), shadowOf(button).getPerformedActions());

            AccessibilityEvent event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_VIEW_CLICKED);
            event.setPackageName(PKG);
            event.setClassName("android.widget.Button");
            event.setEventTime(SystemClock.uptimeMillis()+eventDelay);
            event.getText().add(eventText);
            event.setAction(actionId);
            shadowOf(event).setSourceNode(null);
            shadowOf(event).setWindowId(42);
            assertNull(event.getSource());
            if(deliveryDelay>0)
                org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMillis(deliveryDelay));
            skipper.event(event);
            event.recycle();
            AccessibilityNodeInfo content = windowNode("普通内容", screen, window);
            shadowService.activeRoot = () -> content;
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
            assertEquals(before + (confirmed ? 1 : 0), store.popupCount());
        } finally {
            skipper.close();
        }
    }

    @Test public void partialReadbackCannotCountTheAdAsGone() throws Exception {
        assertDismissalAfterClick(true, true, true);
        assertDismissalAfterClick(false, true, true);
    }

    @Test @Config(qualifiers="w360dp-h800dp-xxhdpi")
    public void naturalCountdownEndIsNotAttributedToAnAcceptedSplashClick() {
        CleanerService service=Robolectric.buildService(CleanerService.class).create().get();
        Store store=new Store(service);store.setSplashEnabled(true);store.setPopupEnabled(false);
        ActiveRootService shadowService=Shadow.extract(service);
        Rect screen=new Rect(0,0,1080,2400);
        AccessibilityNodeInfo root=node("",screen),button=node("关闭广告",new Rect(856,82,1026,154));
        shadowOf(root).addChild(node("广告",new Rect(32,71,117,122)));
        shadowOf(root).addChild(node("1秒后可跳过",new Rect(30,153,250,220)));
        button.setClickable(true);shadowOf(root).addChild(button);
        shadowOf(button).setOnPerformActionListener((action,args)->true);
        SplashSkipper skipper=new SplashSkipper(service);
        try {
            shadowService.activeRoot=()->root;
            sendWindowEvent(skipper,AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(260));
            assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK),shadowOf(button).getPerformedActions());
            shadowService.activeRoot=()->node("普通内容",screen);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertEquals(0,store.splashCount());
            assertEquals(0,store.sessionValue("CLOSED"));
        } finally {skipper.close();}
    }

    private static void assertDismissalAfterClick(boolean splash, boolean ownClick) throws Exception {
        assertDismissalAfterClick(splash, ownClick, false);
    }

    @Test public void delayedEventWithASourceRequiresTheSameControlAndSystemAction() throws Exception {
        assertDismissalAfterClick(true,true,false,AccessibilityNodeInfo.ACTION_CLICK);
        assertDismissalAfterClick(false,true,false,AccessibilityNodeInfo.ACTION_CLICK);
        assertDismissalAfterClick(false,false,false,AccessibilityNodeInfo.ACTION_CLICK);
        assertDismissalAfterClick(false,true,false,0);
    }

    private static void assertDismissalAfterClick(boolean splash, boolean ownClick, boolean partialReadback) throws Exception {
        assertDismissalAfterClick(splash,ownClick,partialReadback,-1);
    }

    private static void assertDismissalAfterClick(boolean splash, boolean ownClick, boolean partialReadback,
                                                  int delayedAction) throws Exception {
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        ActiveRootService shadowService = Shadow.extract(service);
        Store store = new Store(service);
        long before=splash ? store.splashCount() : store.popupCount();
        store.setSplashEnabled(splash);
        store.setPopupEnabled(!splash);
        store.setSkipToastEnabled(false);
        store.setKeepSkipDetails(true);
        Point display = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(display);
        Rect screen = new Rect(0, 0, display.x, display.y);
        AccessibilityNodeInfo root = node("", screen);
        AccessibilityNodeInfo panel = splash ? root : node("", new Rect(display.x / 5, display.y / 3,
                display.x * 4 / 5, display.y * 2 / 3));
        if (!splash) {
            shadowOf(root).addChild(panel);
            shadowOf(panel).addChild(node("广告", new Rect(display.x / 4, display.y * 2 / 5,
                    display.x * 3 / 4, display.y / 2)));
        }
        Rect bounds = splash ? new Rect(display.x * 3 / 4, display.y / 20, display.x * 19 / 20, display.y / 10)
                : new Rect(display.x / 3, display.y / 2, display.x * 2 / 3, display.y * 3 / 5);
        AccessibilityNodeInfo button = node("关闭广告", bounds);
        button.setClickable(true);
        shadowOf(panel).addChild(button);
        shadowOf(button).setOnPerformActionListener((action, args) -> true);
        AccessibilityNodeInfo content = node("普通内容", screen);
        if (partialReadback) {
            shadowOf(content).addChild(node("普通标题", screen));
            List<AccessibilityNodeInfo> children = ReflectionHelpers.getField(shadowOf(content), "children");
            children.add(null);
        }
        SplashSkipper skipper = new SplashSkipper(service);
        try {
            shadowService.activeRoot = () -> root;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
            assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK), shadowOf(button).getPerformedActions());
            AccessibilityEvent clicked = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_VIEW_CLICKED);
            clicked.setPackageName(PKG);
            shadowOf(clicked).setWindowId(button.getWindowId());
            shadowOf(clicked).setSourceNode(ownClick ? button : content);
            if(delayedAction>=0){
                clicked.setAction(delayedAction);
                clicked.setEventTime(SystemClock.uptimeMillis());
                org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMillis(1050));
            }
            skipper.event(clicked);
            clicked.recycle();
            shadowService.activeRoot = () -> content;
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
            boolean confirmed = ownClick && !partialReadback && delayedAction!=0;
            assertEquals(before+(confirmed ? 1 : 0), splash ? store.splashCount() : store.popupCount());
            assertEquals(confirmed, store.read(splash ? "splash-history" : "popup-history")
                    .getJSONObject(0).getBoolean("confirmed"));
        } finally {
            skipper.close();
        }
    }

    @Test @Config(qualifiers="w360dp-h800dp-xxhdpi")
    public void delayedContentNeedsAFreshSignalForTheSameWindow() {
        assertTrue(clicksAfterDelayedWindow(null, 42, 550, 0, null).isEmpty());
        assertTrue(clicksAfterDelayedWindow(42, 43, 550, 0, null).isEmpty());
        assertTrue(clicksAfterDelayedWindow(42, 42, 1_500, 0, null).isEmpty());
        assertTrue(clicksAfterDelayedWindow(42, 42, 550, 0, AccessibilityEvent.TYPE_VIEW_CLICKED).isEmpty());
    }

    @Test @Config(qualifiers="w360dp-h800dp-xxhdpi")
    public void delayedWindowDoesNotRestartLaunchDeadline() {
        assertTrue(clicksAfterDelayedWindow(42, 42, 550, SplashSkipper.WINDOW_MS - 450, null).isEmpty());
    }

    @Test @Config(sdk = 34,qualifiers="w360dp-h800dp-xxhdpi")
    public void scrollInThePendingLaunchWindowCancelsTheQueuedDismissal() {
        assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK), clicksAfterDelayedWindow(42, 42, 550, 0, null));
        assertTrue(clicksAfterDelayedWindow(42, 42, 550, 0, AccessibilityEvent.TYPE_VIEW_SCROLLED).isEmpty());
    }

    private static List<Integer> clicksAfterDelayedWindow(Integer stateWindow, int rootWindow,
                                                          long rootDelay, long buttonDelay, Integer inputType) {
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        ActiveRootService shadowService = Shadow.extract(service);
        Store store = new Store(service);
        store.setSplashEnabled(true);
        store.setSkipToastEnabled(false);
        AccessibilityWindowInfo window = AccessibilityWindowInfo.obtain();
        shadowOf(window).setId(rootWindow);
        AccessibilityNodeInfo root = node("", new Rect(0, 0, 1080, 2400));
        AccessibilityNodeInfo button = node("关闭广告", new Rect(810, 120, 1030, 220));
        button.setClickable(true);
        shadowOf(root).setAccessibilityWindowInfo(window);
        shadowOf(button).setAccessibilityWindowInfo(window);
        shadowOf(button).setOnPerformActionListener((action, args) -> false);
        if (buttonDelay == 0) shadowOf(root).addChild(button);

        SplashSkipper skipper = new SplashSkipper(service);
        try {
            if (stateWindow != null)
                sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, stateWindow);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(rootDelay));
            if (inputType != null) sendWindowEvent(skipper, inputType, PKG, rootWindow);
            shadowService.activeRoot = () -> root;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, PKG, rootWindow);
            if (buttonDelay > 0) {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(buttonDelay));
                shadowOf(root).addChild(button);
                sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, PKG, rootWindow);
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
            return shadowOf(button).getPerformedActions();
        } finally {
            skipper.close();
        }
    }

    @Test @Config(qualifiers="w360dp-h800dp-xxhdpi")
    public void warmSplashAndServiceReconnectEachStartAFreshDiagnostic() {
        String pkg = "com.tencent.qqlive";
        String hotActivity = "com.tencent.qqlive.qadsplash.template.QAdHotSplashActivity";
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        shadowOf(service.getPackageManager()).addActivityIfNotPresent(new ComponentName(pkg, hotActivity));
        ActiveRootService shadowService = Shadow.extract(service);
        Store store = new Store(service);
        store.setSplashEnabled(true);
        store.setSkipToastEnabled(false);
        Rect screen = new Rect(0, 0, 1080, 2400);
        Rect corner = new Rect(810, 120, 1030, 220);
        AccessibilityNodeInfo ad = node("", screen);
        ad.setPackageName(pkg);
        AccessibilityNodeInfo close = node("关闭广告", corner);
        close.setPackageName(pkg);
        close.setClickable(true);
        shadowOf(ad).addChild(close);
        AccessibilityNodeInfo content = node("普通内容", screen);
        content.setPackageName(pkg);
        shadowOf(close).setOnPerformActionListener((action, args) -> {
            shadowService.activeRoot = () -> content;
            return true;
        });

        SkipDiagnostics diagnostics = SkipDiagnostics.LOCAL;
        diagnostics.start(pkg, 1);
        SplashSkipper first = new SplashSkipper(service);
        try {
            shadowService.activeRoot = () -> ad;
            sendWindowEvent(first, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, pkg);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertTrue(diagnostics.summary(true, true)
                    .startsWith("净屏开屏诊断\n" + SkipDiagnostics.Phase.CONFIRMED.label));

            AccessibilityEvent opened = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
            opened.setPackageName(pkg);
            opened.setClassName(hotActivity);
            first.event(opened);
            opened.recycle();
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
            String warmReport = diagnostics.summary(true, true);
            assertTrue(warmReport.contains(SkipDiagnostics.Phase.NO_READABLE_TARGET.label));
            assertFalse(warmReport.contains("CONFIRMED"));

            first.close();
            SplashSkipper reconnected = new SplashSkipper(service);
            try {
                AccessibilityNodeInfo skip = node("跳过 5", corner);
                skip.setPackageName(pkg);
                skip.setClickable(true);
                shadowOf(content).addChild(skip);
                sendWindowEvent(reconnected, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, pkg);
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
                String report = diagnostics.summary(true, true);
                assertTrue(report.contains(SkipDiagnostics.Phase.AD_EVIDENCE_MISSING.label));
                assertFalse(report.contains("NO_READABLE_TARGET"));
            } finally {
                reconnected.close();
            }
        } finally {
            first.close();
            diagnostics.clear();
        }
    }

    @Test public void wechatMiniProgramEntryRearmsOnlyForTheExactCatalogRule() {
        String pkg = "com.tencent.mm";
        String home = pkg + ".ui.LauncherUI";
        String miniProgram = pkg + ".plugin.appbrand.ui.AppBrandPluginUI";
        String standardMiniProgram = pkg + ".plugin.appbrand.ui.AppBrandUI00";
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        for (String activity : List.of(home, miniProgram, standardMiniProgram, miniProgram + "Other")) {
            shadowOf(service.getPackageManager()).addActivityIfNotPresent(new ComponentName(pkg, activity));
        }
        ActiveRootService shadowService = Shadow.extract(service);
        new Store(service).setSplashEnabled(true);
        SkipDiagnostics diagnostics = SkipDiagnostics.LOCAL;
        SplashSkipper skipper = new SplashSkipper(service);
        try {
            Rect screen = new Rect(0, 0, 1080, 2400);
            AccessibilityWindowInfo homeWindow = AccessibilityWindowInfo.obtain();
            shadowOf(homeWindow).setId(41);
            AccessibilityNodeInfo homeRoot = windowNode("", screen, homeWindow);
            homeRoot.setPackageName(pkg);
            assertEquals(41, homeRoot.getWindowId());
            shadowService.activeRoot = () -> homeRoot;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, pkg, 41, home);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SplashSkipper.WINDOW_MS + 400));

            AccessibilityWindowInfo miniProgramWindow = AccessibilityWindowInfo.obtain();
            shadowOf(miniProgramWindow).setId(42);
            AccessibilityNodeInfo miniProgramRoot = windowNode("", screen, miniProgramWindow);
            miniProgramRoot.setPackageName(pkg);
            assertEquals(42, miniProgramRoot.getWindowId());
            AccessibilityNodeInfo genericClose = windowNode("关闭广告", new Rect(820, 100, 1010, 190), miniProgramWindow);
            genericClose.setPackageName(pkg);
            genericClose.setClickable(true);
            shadowOf(miniProgramRoot).addChild(genericClose);

            diagnostics.start(pkg, 1);
            shadowService.activeRoot = () -> miniProgramRoot;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, pkg, 42, miniProgram + "Other");
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
            assertFalse(diagnostics.summary(true, true).contains("\n观察开始 "));
            assertTrue(shadowOf(genericClose).getPerformedActions().isEmpty());

            shadowService.activeRoot = () -> homeRoot;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, pkg, 41, home);
            shadowService.activeRoot = () -> miniProgramRoot;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, pkg, 42, miniProgram);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
            String report = diagnostics.summary(true, true);
            assertTrue(report, report.contains("\n观察开始 "));
            assertTrue(shadowOf(genericClose).getPerformedActions().isEmpty());

            diagnostics.start(pkg, 1);
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, pkg, 42, miniProgram);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
            assertFalse(diagnostics.summary(true, true).contains("\n观察开始 "));

            shadowService.activeRoot = () -> homeRoot;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, pkg, 41, home);
            diagnostics.start(pkg, 1);
            shadowService.activeRoot = () -> miniProgramRoot;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, pkg, 42, standardMiniProgram);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1000));
            assertTrue(diagnostics.summary(true, true).contains("\n观察开始 "));
            assertTrue(shadowOf(genericClose).getPerformedActions().isEmpty());
        } finally {
            skipper.close();
            diagnostics.clear();
        }
    }

    @Test @Config(sdk = 28,qualifiers="w360dp-h800dp-xxhdpi")
    public void ookcamRecognizesTheDedicatedAdWindowAfterTheMainAppHasOpened() {
        String pkg = "com.okcam.ookcam";
        String home = pkg + ".MainActivity";
        String adPage = pkg + ".SplashActivity";
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        for (String activity : List.of(home, adPage)) {
            shadowOf(service.getPackageManager()).addActivityIfNotPresent(new ComponentName(pkg, activity));
        }
        ActiveRootService shadowService = Shadow.extract(service);
        Store store = new Store(service);
        store.setSplashEnabled(true);
        store.setPopupEnabled(false);
        store.setSkipToastEnabled(false);
        Rect screen = new Rect(0, 0, 1080, 2400);
        Rect corner = new Rect(820, 100, 1010, 190);
        AccessibilityWindowInfo homeWindow = windowOnDisplay(41, Display.DEFAULT_DISPLAY);
        AccessibilityWindowInfo adWindow = windowOnDisplay(42, Display.DEFAULT_DISPLAY);
        AccessibilityNodeInfo homeRoot = windowNode("", screen, homeWindow);
        homeRoot.setPackageName(pkg);
        AccessibilityNodeInfo adRoot = windowNode("", screen, adWindow);
        adRoot.setPackageName(pkg);
        AccessibilityNodeInfo host = windowNode("", screen, adWindow);
        host.setPackageName(pkg);
        host.setClassName("android.widget.RelativeLayout");
        host.setViewIdResourceName(pkg + ":id/adsFl");
        shadowOf(adRoot).addChild(host);
        AccessibilityNodeInfo genericClose = windowNode("关闭广告", corner, adWindow);
        genericClose.setPackageName(pkg);
        genericClose.setClickable(true);
        shadowOf(adRoot).addChild(genericClose);

        SplashSkipper skipper = new SplashSkipper(service);
        try {
            shadowService.activeRoot = () -> homeRoot;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, pkg, 41, home);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SplashSkipper.WINDOW_MS + 400));

            shadowService.activeRoot = () -> adRoot;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, pkg, 42, adPage);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
            assertTrue(shadowOf(genericClose).getPerformedActions().isEmpty());

            AccessibilityNodeInfo creative = windowNode("", screen, adWindow);
            creative.setPackageName(pkg);
            creative.setViewIdResourceName(pkg + ":id/ksad_splash_root_container");
            shadowOf(host).addChild(creative);
            AccessibilityNodeInfo skip = windowNode("", corner, adWindow);
            skip.setPackageName(pkg);
            skip.setViewIdResourceName(pkg + ":id/ksad_skip_view_area");
            skip.setClickable(true);
            shadowOf(creative).addChild(skip);
            shadowOf(skip).setOnPerformActionListener((action, args) -> {
                shadowService.activeRoot = () -> homeRoot;
                return true;
            });

            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, pkg, 42);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK), shadowOf(skip).getPerformedActions());
            assertTrue(shadowOf(genericClose).getPerformedActions().isEmpty());
        } finally {
            skipper.close();
        }
    }

    @Test public void confirmedGenericPopupsDoNotDisableTheNextAdInTheSameVisit() {
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        ActiveRootService shadowService = Shadow.extract(service);
        Store store = new Store(service);
        store.setPopupEnabled(true);
        store.setSkipToastEnabled(false);
        long before = store.popupCount();
        Point display = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(display);
        AccessibilityWindowInfo window = AccessibilityWindowInfo.obtain();
        shadowOf(window).setId(42);
        Rect screen = new Rect(0, 0, display.x, display.y);
        AccessibilityNodeInfo content = windowNode("普通内容", screen, window);
        SplashSkipper skipper = new SplashSkipper(service);
        try {
            for (int index = 0; index < 8; index++) {
                AccessibilityNodeInfo root = windowNode("", screen, window);
                AccessibilityNodeInfo button = addGenericPopup(root, display, window);
                shadowOf(button).setOnPerformActionListener((action, args) -> {
                    shadowService.activeRoot = () -> content;
                    return true;
                });
                shadowService.activeRoot = () -> root;
                sendWindowEvent(skipper, index == 0 ? AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                        : AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, PKG, window.getId());
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));

                assertEquals("popup " + index, List.of(AccessibilityNodeInfo.ACTION_CLICK),
                        shadowOf(button).getPerformedActions());
                assertEquals(before + index + 1, store.popupCount());
            }
        } finally {
            skipper.close();
        }
    }

    @Test public void unconfirmedGenericPopupKeepsItsWindowLocked() {
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        ActiveRootService shadowService = Shadow.extract(service);
        Store store = new Store(service);
        store.setPopupEnabled(true);
        long before = store.popupCount();
        Point display = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(display);
        AccessibilityWindowInfo window = AccessibilityWindowInfo.obtain();
        shadowOf(window).setId(42);
        Rect screen = new Rect(0, 0, display.x, display.y);
        AccessibilityNodeInfo stuck = windowNode("", screen, window);
        AccessibilityNodeInfo button = addGenericPopup(stuck, display, window);
        shadowOf(button).setOnPerformActionListener((action, args) -> true);
        SplashSkipper skipper = new SplashSkipper(service);
        try {
            shadowService.activeRoot = () -> stuck;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, window.getId());
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK), shadowOf(button).getPerformedActions());
            assertEquals(before, store.popupCount());

            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, PKG, window.getId());
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK), shadowOf(button).getPerformedActions());

            AccessibilityNodeInfo replacement = windowNode("", screen, window);
            AccessibilityNodeInfo replacementButton = addGenericPopup(replacement, display, window);
            shadowService.activeRoot = () -> replacement;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, PKG, window.getId());
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertTrue(shadowOf(replacementButton).getPerformedActions().isEmpty());
            assertEquals(before, store.popupCount());
        } finally {
            skipper.close();
        }
    }

    @Test public void silentDialogDismissalConfirmsOnlyTheKnownHostWindow() {
        for (Dismissal kind : List.of(Dismissal.GENERIC_POPUP, Dismissal.CUSTOM_POPUP)) {
            assertSilentDialogReadback(kind, 41, Display.DEFAULT_DISPLAY, false, true);
            assertSilentDialogReadback(kind, 43, Display.DEFAULT_DISPLAY, false, false);
            assertSilentDialogReadback(kind, 41, Display.DEFAULT_DISPLAY, true, false);
        }
    }

    @Test @Config(sdk = 34) public void silentDialogReturnStillNeedsTheOriginalDisplay() {
        assertSilentDialogReadback(Dismissal.GENERIC_POPUP, 41, Display.DEFAULT_DISPLAY, false, true);
        assertSilentDialogReadback(Dismissal.GENERIC_POPUP, 41, 2, false, false);
    }

    @Test @Config(sdk = 34) public void newDialogMayExposeItsButtonBeforeAndroidRegistersItsDisplay() {
        for (Dismissal kind : List.of(Dismissal.GENERIC_POPUP, Dismissal.CUSTOM_POPUP)) {
            assertSilentDialogReadback(kind, 41, Display.DEFAULT_DISPLAY, false, true, true);
            assertSilentDialogReadback(kind, 41, 2, false, false, true);
        }
    }

    @Test @Config(sdk = 34) public void interactionDuringDialogRegistrationCancelsThePendingAction() {
        for (Dismissal kind : List.of(Dismissal.GENERIC_POPUP, Dismissal.CUSTOM_POPUP)) {
            assertSilentDialogReadback(kind, 41, Display.DEFAULT_DISPLAY, true, false, true);
        }
    }

    private static void assertSilentDialogReadback(Dismissal kind, int destination, int destinationDisplay,
                                                   boolean userClicked, boolean confirmed) {
        assertSilentDialogReadback(kind, destination, destinationDisplay, userClicked, confirmed, false);
    }

    private static void assertSilentDialogReadback(Dismissal kind, int destination, int destinationDisplay,
                                                   boolean userClicked, boolean confirmed, boolean lateDisplay) {
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        String activity = PKG + ".MainActivity";
        shadowOf(service.getPackageManager()).addActivityIfNotPresent(new ComponentName(PKG, activity));
        ActiveRootService shadowService = Shadow.extract(service);
        Store store = new Store(service);
        store.setPopupEnabled(true);
        store.setSkipToastEnabled(false);
        store.saveCustomSkipRules(kind == Dismissal.CUSTOM_POPUP
                ? List.of(new CustomSkipRule(PKG, "", CustomSkipRule.POPUP, "", "关闭广告", "广告"))
                : List.of());
        long before = store.popupCount();
        Point display = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(display);
        Rect screen = new Rect(0, 0, display.x, display.y);
        AccessibilityWindowInfo host = windowOnDisplay(41, Display.DEFAULT_DISPLAY);
        AccessibilityWindowInfo dialog = windowOnDisplay(42, lateDisplay ? Display.INVALID_DISPLAY : Display.DEFAULT_DISPLAY);
        AccessibilityWindowInfo returned = windowOnDisplay(destination, destinationDisplay);
        AccessibilityNodeInfo home = windowNode("普通内容", screen, host);
        AccessibilityNodeInfo popup = windowNode("", screen, dialog);
        AccessibilityNodeInfo content = windowNode("普通内容", screen, returned);
        AccessibilityNodeInfo button = addGenericPopup(popup, display, dialog);
        shadowOf(button).setOnPerformActionListener((action, args) -> {
            shadowService.activeRoot = () -> content;
            return true;
        });
        SplashSkipper skipper = new SplashSkipper(service);
        try {
            shadowService.activeRoot = () -> home;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, host.getId(), activity);
            shadowService.activeRoot = () -> popup;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, dialog.getId(), "android.app.Dialog");
            if (lateDisplay) {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(90));
                assertTrue(kind.name(), shadowOf(button).getPerformedActions().isEmpty());
                ReflectionHelpers.setField(dialog, "mDisplayId", Display.DEFAULT_DISPLAY);
                if (userClicked) {
                    sendWindowEvent(skipper, AccessibilityEvent.TYPE_VIEW_CLICKED, PKG, dialog.getId());
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
                    assertTrue(shadowOf(button).getPerformedActions().isEmpty());
                    assertEquals(before, store.popupCount());
                    return;
                }
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
            assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK), shadowOf(button).getPerformedActions());
            if (userClicked) sendWindowEvent(skipper, AccessibilityEvent.TYPE_VIEW_CLICKED, PKG, destination);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertEquals(kind.name(), before + (confirmed ? 1 : 0), store.popupCount());
        } finally {
            skipper.close();
        }
    }

    @Test public void ambiguousPopupRechecksBodyThatArrivesAfterTheTitleAndButton() {
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        ActiveRootService shadowService = Shadow.extract(service);
        Store store = new Store(service);
        store.setPopupEnabled(true);
        store.saveCustomSkipRules(List.of(new CustomSkipRule(PKG, "", CustomSkipRule.POPUP,
                "", "以后再说", "有新版本可用")));
        Point display = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(display);
        AccessibilityWindowInfo window = AccessibilityWindowInfo.obtain();
        shadowOf(window).setId(85);
        AccessibilityNodeInfo root = windowNode("", new Rect(0, 0, display.x, display.y), window);
        AccessibilityNodeInfo panel = windowNode("", new Rect(display.x / 5, display.y / 3,
                display.x * 4 / 5, display.y * 2 / 3), window);
        AccessibilityNodeInfo button = windowNode("以后再说", new Rect(display.x / 3, display.y / 2,
                display.x * 2 / 3, display.y * 3 / 5), window);
        button.setClickable(true);
        shadowOf(root).addChild(panel);
        shadowOf(panel).addChild(button);
        shadowOf(panel).addChild(windowNode("有新版本可用", new Rect(display.x / 4, display.y * 2 / 5,
                display.x * 3 / 4, display.y / 2), window));
        shadowOf(button).setOnPerformActionListener((action, args) -> true);
        SplashSkipper skipper = new SplashSkipper(service);
        try {
            shadowService.activeRoot = () -> root;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, window.getId());
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(240));
            assertTrue(shadowOf(button).getPerformedActions().isEmpty());
            AccessibilityNodeInfo message = windowNode("请阅读隐私协议", new Rect(display.x / 4, display.y / 2,
                    display.x * 3 / 4, display.y * 3 / 5), window);
            shadowOf(panel).addChild(message);
            // The app need not send a second event when the text is laid out.
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
            assertTrue(shadowOf(button).getPerformedActions().isEmpty());
            message.setText("优化运行速度");
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, PKG, window.getId());
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
            assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK), shadowOf(button).getPerformedActions());
        } finally {
            skipper.close();
        }
    }

    @Test public void customPopupRevalidatesNativeClickWhenTheSameNodeChangesPurpose() {
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        ActiveRootService shadowService = Shadow.extract(service);
        Store store = new Store(service);
        store.setPopupEnabled(true);
        store.saveCustomSkipRules(List.of(new CustomSkipRule(PKG, "", CustomSkipRule.POPUP, "", "关闭广告", "广告")));
        Point display = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(display);
        AccessibilityWindowInfo window = AccessibilityWindowInfo.obtain();
        shadowOf(window).setId(42);
        AccessibilityNodeInfo root = windowNode("", new Rect(0, 0, display.x, display.y), window);
        AccessibilityNodeInfo button = addGenericPopup(root, display, window);
        shadowOf(button).setOnPerformActionListener((action, args) -> false);
        SplashSkipper skipper = new SplashSkipper(service);
        try {
            shadowService.activeRoot = () -> root;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, window.getId());
            AtomicInteger reads = new AtomicInteger();
            shadowService.activeRoot = () -> {
                if (reads.incrementAndGet() == 2) button.setText("查看详情");
                return root;
            };
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250));
            assertTrue(reads.get() >= 2);
            assertTrue(shadowOf(button).getPerformedActions().isEmpty());

            button.setText("关闭广告");
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, PKG, window.getId());
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350));
            assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK), shadowOf(button).getPerformedActions());
        } finally {
            skipper.close();
        }
    }

    @Test @Config(sdk = 34) public void sameDisplayWindowChangeStillConfirmsDismissal() {
        for (Dismissal kind : Dismissal.values()) {
            assertWindowReadback(kind, Display.DEFAULT_DISPLAY, 43, Display.DEFAULT_DISPLAY, true);
        }
    }

    @Test @Config(sdk = 34) public void anotherDisplayCannotConfirmDismissal() {
        for (Dismissal kind : Dismissal.values()) {
            assertWindowReadback(kind, Display.DEFAULT_DISPLAY, 43, 2, false);
        }
    }

    @Test @Config(sdk = 34) public void unknownDisplayRequiresTheOriginalWindow() {
        assertWindowReadback(Dismissal.SPLASH, Display.INVALID_DISPLAY, 42, Display.INVALID_DISPLAY, true);
        assertWindowReadback(Dismissal.SPLASH, Display.INVALID_DISPLAY, 43, Display.DEFAULT_DISPLAY, false);
    }

    private enum Dismissal { SPLASH, GENERIC_POPUP, CUSTOM_POPUP }

    private static void assertWindowReadback(Dismissal kind, int sourceDisplay, int destinationWindow,
                                             int destinationDisplay, boolean confirmed) {
        CleanerService service = Robolectric.buildService(CleanerService.class).create().get();
        ActiveRootService shadowService = Shadow.extract(service);
        Store store = new Store(service);
        boolean splash = kind == Dismissal.SPLASH;
        store.setSplashEnabled(splash);
        store.setPopupEnabled(!splash);
        store.setSkipToastEnabled(false);
        store.setKeepSkipDetails(true);
        store.saveCustomSkipRules(kind == Dismissal.CUSTOM_POPUP
                ? List.of(new CustomSkipRule(PKG, "", CustomSkipRule.POPUP, "", "关闭广告", "广告"))
                : List.of());
        long before = splash ? store.splashCount() : store.popupCount();
        Point display = new Point();
        service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(display);
        Rect screen = new Rect(0, 0, display.x, display.y);
        AccessibilityWindowInfo origin = windowOnDisplay(42, sourceDisplay);
        AccessibilityWindowInfo replacement = windowOnDisplay(destinationWindow, destinationDisplay);
        AccessibilityNodeInfo ad = windowNode("", screen, origin);
        AccessibilityNodeInfo content = windowNode("普通内容", screen, replacement);
        AccessibilityNodeInfo button;
        if (splash) {
            button = windowNode("关闭广告", new Rect(display.x * 3 / 4, display.y / 20,
                    display.x * 19 / 20, display.y / 10), origin);
            button.setClickable(true);
            shadowOf(ad).addChild(button);
        } else {
            button = addGenericPopup(ad, display, origin);
        }
        shadowOf(button).setOnPerformActionListener((action, args) -> true);
        SplashSkipper skipper = new SplashSkipper(service);
        try {
            shadowService.activeRoot = () -> ad;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, origin.getId());
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
            assertEquals(List.of(AccessibilityNodeInfo.ACTION_CLICK), shadowOf(button).getPerformedActions());
            assertEquals(before, splash ? store.splashCount() : store.popupCount());

            shadowService.activeRoot = () -> content;
            sendWindowEvent(skipper, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, PKG, replacement.getId());
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertEquals(kind.name(), before + (confirmed ? 1 : 0), splash ? store.splashCount() : store.popupCount());
            org.json.JSONObject latest = store.read(splash ? "splash-history" : "popup-history").optJSONObject(0);
            assertNotNull(latest);
            assertEquals(confirmed, latest.optBoolean("confirmed"));
        } finally {
            skipper.close();
        }
    }

    private static AccessibilityWindowInfo windowOnDisplay(int id, int display) {
        AccessibilityWindowInfo window = AccessibilityWindowInfo.obtain();
        shadowOf(window).setId(id);
        if (android.os.Build.VERSION.SDK_INT >= 30) org.robolectric.util.ReflectionHelpers.setField(window, "mDisplayId", display);
        return window;
    }

    private static AccessibilityNodeInfo addGenericPopup(
            AccessibilityNodeInfo root, Point display, AccessibilityWindowInfo window) {
        return addGenericPopup(root, display, window, "广告");
    }

    private static AccessibilityNodeInfo addGenericPopup(
            AccessibilityNodeInfo root, Point display, AccessibilityWindowInfo window, String badge) {
        AccessibilityNodeInfo panel = windowNode("", new Rect(display.x / 5, display.y / 3,
                display.x * 4 / 5, display.y * 2 / 3), window);
        AccessibilityNodeInfo button = windowNode("关闭广告", new Rect(display.x / 3, display.y / 2,
                display.x * 2 / 3, display.y * 3 / 5), window);
        button.setClickable(true);
        shadowOf(root).addChild(panel);
        shadowOf(panel).addChild(button);
        shadowOf(panel).addChild(windowNode(badge, new Rect(display.x / 4, display.y * 2 / 5,
                display.x * 3 / 4, display.y / 2), window));
        return button;
    }

    private static AccessibilityNodeInfo windowNode(String text, Rect bounds, AccessibilityWindowInfo window) {
        AccessibilityNodeInfo node = node(text, bounds);
        shadowOf(node).setAccessibilityWindowInfo(window);
        return node;
    }

    private static AccessibilityNodeInfo node(String text, Rect bounds) {
        AccessibilityNodeInfo node = AccessibilityNodeInfo.obtain();
        node.setPackageName(PKG);
        node.setVisibleToUser(true);
        node.setEnabled(true);
        node.setText(text);
        node.setBoundsInScreen(bounds);
        return node;
    }

    private static void sendWindowEvent(SplashSkipper skipper, int type) {
        sendWindowEvent(skipper, type, PKG);
    }

    private static void sendWindowEvent(SplashSkipper skipper, int type, String pkg) {
        sendWindowEvent(skipper, type, pkg, -1);
    }

    private static void sendWindowEvent(SplashSkipper skipper, int type, String pkg, int windowId) {
        sendWindowEvent(skipper, type, pkg, windowId, null);
    }

    private static void sendWindowEvent(SplashSkipper skipper, int type, String pkg, int windowId, String windowClass) {
        AccessibilityEvent event = AccessibilityEvent.obtain(type);
        event.setPackageName(pkg);
        event.setClassName(windowClass);
        shadowOf(event).setWindowId(windowId);
        skipper.event(event);
        event.recycle();
    }
}

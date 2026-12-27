package app.clearscreen;

import android.app.KeyguardManager;
import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.*;
import android.graphics.Path;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.*;
import android.text.TextUtils;
import android.view.Display;
import android.view.ViewConfiguration;
import android.view.accessibility.*;
import java.text.Normalizer;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** Opt-in launch and in-app dismissal through verified accessibility controls. */
final class SplashSkipper {
    static final long WINDOW_MS=12000;
    private static final long WINDOW_SIGNAL_MS=1200;
    private static final String WECHAT_PACKAGE="com.tencent.mm";
    private static final String WECHAT_PLUGIN_SPLASH=WECHAT_PACKAGE+".plugin.appbrand.ui.AppBrandPluginUI";
    private static final String WECHAT_MINI_APP_SPLASH=WECHAT_PACKAGE+".plugin.appbrand.ui.AppBrandUI00";
    private static final String OOKCAM_PACKAGE="com.okcam.ookcam";
    private static final String OOKCAM_AD_SPLASH=OOKCAM_PACKAGE+".SplashActivity";
    private static final String QIYI_LITE_PACKAGE="com.qiyi.video.lite";
    private static final String QIYI_LITE_HOME=QIYI_LITE_PACKAGE+".homepage.HomeActivity";
    private static final String QIYI_LITE_RESOURCE=QIYI_LITE_PACKAGE+":id/unused_res_a";
    private static final long QUICK_SCAN_MS=36;
    private static final long USER_INPUT_PAUSE_MS=900;
    private static final long OWN_CLICK_ECHO_MS=550;
    private static final long CLICK_DELIVERY_GRACE_MS=1_500;
    private static final long DIALOG_TAP_POST_MS=50;
    private static final long PREVIEW_INTERVAL_MS=250;
    private static final int PREVIEW_RETRY_LIMIT=6;
    private static final long POPUP_PROBE_INTERVAL_MS=240;
    private static final long DIALOG_REGISTRATION_MS=120;
    // A coordinate has no view identity once submitted to Android.
    private static final long TAP_FRAME_MS=180, TAP_ENTRY_MS=700;
    private static final long REFUSED_CLICK_MS=500;
    private static final long WINDOW_RECHECK_MS=75;
    private static final long POPUP_BODY_SETTLE_MS=300;
    private static final long POPUP_COOLDOWN_MS=750;
    private static final long MEDIA_COOLDOWN_MS=1500;
    private static final Pattern SPACE=Pattern.compile("[\\s\\u00a0\\u200b\\u200e\\u200f\\ufeff]+");
    private static final Pattern ARROW=Pattern.compile("[>›»〉]{1,2}$");
    private static final Pattern CONSENT=Pattern.compile(
            "同意.*|允[许許].*|接受.*|确认支付|確認支付|立即授[权權]|allow(?: .*)?|i agree",Pattern.CASE_INSENSITIVE);
    private static final Pattern EXPLICIT_SKIP=Pattern.compile(
            "(?:(?:点击|點擊|点此|點此)?(?:跳过(?:此)?广告|跳過(?:此)?廣告|关闭(?:此)?广告|關閉(?:此)?廣告)|略过广告|略過廣告|skip(?:this)?ads?|skipadvertisement|広告をスキップ|광고건너뛰기)");
    private static final String SKIP_WORD="(?:(?:点击|點擊|点此|點此|立即)?(?:跳过|跳過)|略过|略過|skip(?:now)?|スキップ|건너뛰기)";
    private static final String COUNTDOWN="(?:[0-9]{1,2}(?:s(?:ec(?:ond)?s?)?|秒[钟鐘]?|초)?)";
    private static final String TIMER="(?:[·:|,]?"+COUNTDOWN+"|\\("+COUNTDOWN+"\\))";
    private static final String AD_ACTION="(?:"+EXPLICIT_SKIP.pattern()+"|(?:广告|廣告)[·:|,]?(?:跳过|跳過|关闭|關閉)|(?:close|dismiss)(?:this)?ad(?:vertisement)?)";
    private static Pattern timedLabel(String action){
        return Pattern.compile("(?:"+action+")(?:"+TIMER+")?|(?:"+COUNTDOWN+"[·:|,]?)(?:"+action+")");
    }
    private static final Pattern SKIP_LABEL=timedLabel(SKIP_WORD);
    private static final Pattern EXPLICIT_LABEL=timedLabel(AD_ACTION);
    private static final Pattern AD_MARKER=Pattern.compile(
            "广告|廣告|推广|推廣|ad|advertisement|広告|광고|广告\\|已wi-?fi预加载|品牌广告|启动图广告");
    private static final Pattern ONBOARDING_PAGE=Pattern.compile("onboarding|tutorial|setupwizard|userguide|walkthrough",Pattern.CASE_INSENSITIVE);
    private static final Pattern REWARDED_AD=Pattern.compile(
            "观看广告领取|觀看廣告領取|看广告得奖励|看廣告得獎勵|观看视频领奖|看视频领奖|观看完整视频|獎勵將|奖励将"
                    +"|watch.*(?:earn|reward)|reward\\s+in|rewarded\\s+ad",Pattern.CASE_INSENSITIVE);
    private final CleanerService service;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable scheduledScan=this::scan;
    private final Runnable settleWindows=this::refreshWindowList;
    private long activeEventAt, pendingEventAt;
    private AccessibilityNodeInfo firstRoot;
    private long firstRootUntil;
    private final Store store;
    private final AdSessions sessions;
    private final RecognitionSettings recognition;
    private final ScanPacing pacing;
    private final AdHierarchy hierarchy;
    private long exitDelay;
    private final ExitMemory memory;
    final LearnedExit learned;
    private final LessonPrompt lessonPrompt;
    private boolean usedLearned;
    private final VisualAssist visual;
    private final QuietPrompts quiet;
    private long foregroundVersion=-1;
    private String remembered="",lastResource="";
    private RulePacks rulePacks;
    private SplashRules rules=SplashRules.EMPTY;
    private PopupAdRules popupAds;
    private final SkipFeedback feedback;
    private final SkipDiagnostics diagnostics = SkipDiagnostics.LOCAL;
    private final MissedAdCapture missedCapture = MissedAdCapture.LOCAL;
    private final Object diagnosticOwner = new Object();
    private SkipDiagnostics.Attempt diagnosticAttempt;
    private final RulePreview preview=RulePreview.LOCAL;
    private String foreground="",launcher="";
    private String activity="";
    private String eventWindowClass="";
    private long deadline, foregroundVisit, nextPopupClick, nextGenericProbe, popupDue, userInteraction;
    private long scanAt=Long.MAX_VALUE, nextSplashProbe, lastSplashProbe;
    private long activitySince;
    private long lastPageDownVisit=-1, launchStarted;
    private AccessibilityNodeInfo lastPager;
    private long stableLayoutUntil;
    private final SwipeAd.Watch swipeWatch=new SwipeAd.Watch();
    private SwipeAd.Frame lastAdvanced;
    private SwipeAd.Frame paintedCard;
    private Rect paintedBox;
    private final SwipeCaption.Watch paintedWatch=new SwipeCaption.Watch();
    private final TimedAd.Watch launchAd=new TimedAd.Watch(), popupAd=new TimedAd.Watch();
    private long pauseUntil, nextPopupProbe, nextPreviewProbe, previewDue=Long.MAX_VALUE, lastHotSplash;
    private boolean exactActivitySplash,verifiedLayerOnly;
    private int gesturesInFlight, activityWindow=-1;
    private final ArrayDeque<ClickEcho> ownClicks=new ArrayDeque<>();
    private enum ClickKind { CONTROL, MENU, RULE_ACTION, TAP }
    private static final class ClickEcho {
        final AccessibilityNodeInfo target;
        final long started,until;
        final String label;
        final ClickKind kind;
        ConfirmationWindow stalledDialog;
        long dialogResponded;
        ClickEcho(AccessibilityNodeInfo target,long started,String label,ClickKind kind){
            this.target=target;
            this.started=started;
            this.label=label;
            this.kind=kind;
            until=SystemClock.elapsedRealtime()+OWN_CLICK_ECHO_MS;
        }
        boolean inDispatchWindow(AccessibilityEvent e){
            long age=e.getEventTime()-started;
            if(age<0)return false;
            if(age<=OWN_CLICK_ECHO_MS)return true;
            if(stalledDialog==null||e.getAction()!=0)return false;
            // A blocked UI thread can answer our node query before it posts the click.
            // Only the verified, dismissed dialog below may use the system tap interval.
            long lag=e.getEventTime()-dialogResponded;
            return lag>=-DIALOG_TAP_POST_MS&&lag<=ViewConfiguration.getTapTimeout();
        }
        boolean acceptsDelayedEvent(AccessibilityEvent e,AccessibilityNodeInfo source){
            // Source resolution can block while Android removes the dialog. The
            // original click must still have happened inside the dispatch window.
            if(!inDispatchWindow(e))return false;
            if(kind==ClickKind.TAP)return source==null;
            // Menu transitions have weaker identity checks. For a control or
            // saved rule, require Android to attribute this to ACTION_CLICK.
            return kind!=ClickKind.MENU&&e.getAction()==AccessibilityNodeInfo.ACTION_CLICK;
        }
        boolean matches(AccessibilityEvent e,AccessibilityNodeInfo source){
            if(source!=null)return target.equals(source);
            if(kind==ClickKind.RULE_ACTION && e.getAction()!=AccessibilityNodeInfo.ACTION_CLICK)return false;
            if(!inDispatchWindow(e)||e.getWindowId()!=target.getWindowId()
                    ||!TextUtils.equals(e.getPackageName(),target.getPackageName())||!TextUtils.equals(e.getClassName(),target.getClassName()))return false;
            // Android explicitly attributes this event to accessibility ACTION_CLICK. On
            // transient menu rows it can drop the source and deliver empty or merged text.
            // Match only a still-outstanding menu action of the same class, app and window;
            // regular physical clicks (action=0) continue to require unique text evidence.
            if(kind==ClickKind.MENU&&e.getAction()==AccessibilityNodeInfo.ACTION_CLICK)return true;
            if(label.isEmpty()||e.getText().size()>1)return false;
            String description=SplashSkipper.label(e.getContentDescription());
            String text=e.getText().isEmpty()?"":SplashSkipper.label(e.getText().get(0));
            return (!description.isEmpty()||!text.isEmpty())
                    &&(description.isEmpty()||label.equals(description))&&(text.isEmpty()||label.equals(text));
        }
    }
    private boolean attempted,closed,popupPending,popupVerifying,splashWaiting,splashVerifying,mediaPending;
    private boolean popupRootRetryPending;
    private Runnable delayedSplash;
    private Runnable pendingWindow;
    private String pendingPackage="";
    private String pendingClass="";
    private int pendingWindowId=-1;
    private int unannouncedRoot=-1, dialogPredecessor=-1;
    private long unannouncedUntil;
    private long pendingStateAt;
    private int popupRetries;
    private int previewRetries;
    private int popupStep;
    private int activeWindow=-1;
    private long nextMediaProbe;
    private final Set<CustomSkipRule> attemptedPopups=new HashSet<>();
    private final Map<CustomSkipRule,Integer> confirmedPopups=new HashMap<>();
    private final Set<Integer> genericUnconfirmedWindows=new HashSet<>();
    private final Set<Integer> attemptedReminders=new HashSet<>();
    private final Map<PopupAdRules.Rule,Integer> catalogAttempts=new HashMap<>();
    private final Set<PopupAdRules.Rule> catalogUnconfirmed=new HashSet<>();
    private List<CustomSkipRule> popupRuleSnapshot=Collections.emptyList();
    SplashSkipper(CleanerService service){
        this(service,RulePacks.get(service));
    }
    SplashSkipper(CleanerService service,RulePacks initial){
        this.service=service;store=new Store(service);sessions=new AdSessions(store.adSessionSink());
        rulePacks=initial;useCurrentCatalog();
        recognition=new RecognitionSettings(service);
        pacing=new ScanPacing(service);
        hierarchy=new AdHierarchy(service,main);
        quiet=new QuietPrompts(service);
        memory=new ExitMemory(service);
        learned=new LearnedExit(service);
        lessonPrompt=new LessonPrompt(service,main,this::tryLesson,learned::cancel);
        visual=new VisualAssist(service,main,recognition);
        feedback = new SkipFeedback(service, main);
        try{android.content.pm.ResolveInfo info=service.getPackageManager().resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),0);if(info!=null&&info.activityInfo!=null)launcher=info.activityInfo.packageName;}catch(Exception ignored){}
    }
    void catalogReady(RulePacks packs){
        if(closed||rulePacks!=null)return;
        rulePacks=packs;
        useCurrentCatalog();
        ScreenWidget.refresh(service);
        // Use only current window state. Do not replay stale clicks or resume
        // timers cancelled by user input during the cold start.
        firstRoot=null;
        schedule();
    }
    private void useCurrentCatalog(){
        if(rulePacks==null)return;
        RulePacks.State state=rulePacks.state();
        rules=state.splashRules;
        popupAds=state.popupRules;
    }
    void close(){
        closed=true;
        lessonPrompt.hide();
        learned.cancel();
        recentOutcome.clear();
        hierarchy.restore();
        visual.close();
        RuleScope.clearEvent();
        sessions.leave();
        diagnostics.disconnected(diagnosticOwner);
        if(CleanerService.get()==service){
            preview.clear();
            missedCapture.finish();
        }
        feedback.clear();
        main.removeCallbacksAndMessages(null);
    }
    void interruptFeedback(){feedback.clear();}
    void screenOff(){
        if(closed)return;
        missedCapture.finish();
        preview.clear();
        learned.cancel();
        recentOutcome.clear();
        latestConfirmedAt=0;
        feedback.clear();
        if(!foreground.isEmpty()||pendingWindow!=null){
            sessions.leave();stopCurrentInput();foreground="";foregroundVisit++;
            main.removeCallbacks(scheduledScan);scanAt=Long.MAX_VALUE;
        }
    }
    void stopForPicker(){
        missedCapture.finish();
        learned.cancel();
        sessions.leave();
        feedback.clear();
        stopCurrentInput();
        foreground="";foregroundVisit++;
        previewDue=Long.MAX_VALUE;
        main.removeCallbacks(scheduledScan);scanAt=Long.MAX_VALUE;
    }
    boolean startRulePreview(List<CustomSkipRule> drafts,LaunchTarget target){
        if(closed||service.busy||gesturesInFlight!=0||drafts.isEmpty())return false;
        if(foreground.equals(drafts.get(0).pkg)&&(splashVerifying||popupVerifying))return false;
        if(!PermissionAccess.stillSelected(service)||!preview.start(drafts,target))return false;
        missedCapture.finish();
        stopCurrentInput();
        feedback.clear();
        nextPreviewProbe=0;
        previewRetries=PREVIEW_RETRY_LIMIT;
        previewDue=preview.observes(foreground)?0:Long.MAX_VALUE;
        schedule();
        return true;
    }
    void event(AccessibilityEvent event){
        if(closed)return;
        if(service.busy)missedCapture.finish();
        // Window-list events often have neither a package nor a class. They can
        // wake a known visit, but cannot establish a launch or authorize a click.
        if(event.getEventType()==AccessibilityEvent.TYPE_WINDOWS_CHANGED){
            if(service.busy||foreground.isEmpty()||pendingWindow!=null)return;
            // Window bounds and layer animation can flood the service during a
            // launch. Only a change in the active window needs a fresh root.
            if(android.os.Build.VERSION.SDK_INT>=28){
                int changes=event.getWindowChanges();
                int structural=AccessibilityEvent.WINDOWS_CHANGE_ADDED|AccessibilityEvent.WINDOWS_CHANGE_REMOVED
                        |AccessibilityEvent.WINDOWS_CHANGE_ACTIVE|AccessibilityEvent.WINDOWS_CHANGE_FOCUSED;
                if(changes!=0&&(changes&structural)==0)return;
            }
            if(!preview.observes(foreground)&&(excluded(foreground)||CustomSkipRule.protectedPackage(foreground)))return;
            if(!store.splashEnabled()&&!store.popupEnabled()&&!preview.observes(foreground))return;
            // Active, focus and added can all describe one transition. Do not
            // stall the next app's event behind a synchronous read of the old app.
            main.removeCallbacks(settleWindows);
            if(!screenLocked())main.postDelayed(settleWindows,64);
            return;
        }
        if(event.getPackageName()==null)return;
        RuleScope.clearEvent();
        String pkg=event.getPackageName().toString();
        Set<String> media=store.mediaAssistEnabled();
        if(service.busy||(!store.splashEnabled()&&!store.popupEnabled()&&media.isEmpty()
                &&!preview.hasSession()&&!diagnostics.hasSession())){
            if(!foreground.isEmpty()){
                sessions.leave();
                feedback.clear();stopCurrentInput();foreground="";foregroundVisit++;
                previewDue=Long.MAX_VALUE;
                schedule();
            }else cancelWindowRetry();
            return;
        }
        if(pkg.equals(service.getPackageName())&&SkipFeedback.ACCESSIBILITY_CLASS.contentEquals(
                event.getClassName()==null?"":event.getClassName()))return;
        if(pkg.equals(service.getPackageName())&&event.getClassName()!=null
                &&LessonPrompt.CLASS_NAME.contentEquals(event.getClassName()))return;
        int type=event.getEventType();
        boolean state=type==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
        boolean content=type==AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED;
        boolean same=pkg.equals(foreground)&&event.getWindowId()==activeWindow&&activeWindow>=0;
        long generated=event.getEventTime();
        if(state||content){
            if(screenLocked()){
                screenOff();
                return;
            }
            if(!same&&event.getWindowId()>=0&&generated>0&&generated<activeEventAt)return;
            if(same){
                main.removeCallbacks(settleWindows);
                activeEventAt=Math.max(activeEventAt,generated);
                // A delayed transition from a previous window must not hold
                // a newer signal in the already verified foreground for 5 polls.
                if(content&&pendingWindow!=null&&generated>0&&generated>=pendingEventAt)cancelWindowRetry();
            }
        }
        if((store.splashEnabled()||store.popupEnabled())&&RuleScope.needsEventSource(pkg,store)&&!service.busy&&!excluded(pkg)
                &&((store.splashEnabled()&&!store.isSkipExcluded(CustomSkipRule.SPLASH,pkg))
                    ||(store.popupEnabled()&&!store.isSkipExcluded(CustomSkipRule.POPUP,pkg)))
                &&!CustomSkipRule.protectedPackage(pkg)&&!screenLocked())
            RuleScope.observeEvent(event);
        boolean previewing=preview.observes(pkg);
        boolean inActiveWindow=pkg.equals(foreground)&&event.getWindowId()==activeWindow;
        boolean inPendingWindow=pkg.equals(pendingPackage)&&event.getWindowId()==pendingWindowId;
        if(!previewing&&(type==AccessibilityEvent.TYPE_VIEW_CLICKED||type==AccessibilityEvent.TYPE_VIEW_SCROLLED
                ||type==AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED)
                &&(inActiveWindow||inPendingWindow||popupHostInput(pkg,event.getWindowId()))
                &&(type!=AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED||editableSource(event))){
            String lesson="";
            if(type==AccessibilityEvent.TYPE_VIEW_CLICKED){
                AccessibilityNodeInfo source=event.getSource();
                if(isOwnClick(event,source))return;
                if(inActiveWindow&&scanSplash()&&!splashVerifying&&!popupVerifying&&!service.busy
                        &&pkg.equals(learned.armed())&&!screenLocked()
                        &&PermissionAccess.stillSelected(service))lesson=learned.manualClick(pkg,source);
            }
            ownClicks.clear();
            if(deadline>0)note(SkipDiagnostics.Phase.USER_INPUT);
            if(popupStep>0){
                popupStep=0;
                confirmedPopups.keySet().removeIf(rule->rule.sequenceIndex>=0);
                attemptedPopups.removeIf(rule->rule.sequenceIndex>=0);
            }
            stopCurrentInput();
            if(!lesson.isEmpty())reviewManualExit(pkg,lesson);
            pauseUntil=SystemClock.elapsedRealtime()+USER_INPUT_PAUSE_MS;
            schedule();
            return;
        }
        // Returning from a just-confirmed capture can reuse the exact same
        // window when the intermediate launcher event was coalesced.
        boolean enteringCapture=same&&(state||content)&&missedCapture.pendingEntry(pkg);
        if(state){
            cancelWindowRetry();
            String windowClass=String.valueOf(event.getClassName());
            long stateAt=SystemClock.elapsedRealtime();
            // A repeated state announcement adds no new identity. The scan
            // and the dispatch below both verify the actual active window.
            if(!same||enteringCapture||!windowClass.equals(activity)||activeWindow!=activityWindow){
                AccessibilityNodeInfo root=signalRoot(event.getWindowId());
                if(matchesWindow(root,pkg,event.getWindowId())){
                    acceptWindow(pkg,windowClass,root.getWindowId(),stateAt);
                    noteActiveRoot(root,generated);
                }else{
                    // The active package may already be correct even when this
                    // event reports an intermediate splash window.
                    if(belongsTo(root,pkg)&&!pkg.equals(foreground)){
                        acceptWindow(pkg,"",root.getWindowId(),stateAt);
                        if(pkg.equals(foreground))queueWindowContent(media);
                    }
                    pendingPackage=pkg;
                    pendingClass=windowClass;
                    pendingWindowId=event.getWindowId();
                    pendingStateAt=stateAt;
                    pendingEventAt=generated;
                    unannouncedRoot=-1;
                    retryWindow(5,-1);
                    schedule();
                    return;
                }
            }
        }else if(content
                &&event.getWindowId()>=0&&(!same||enteringCapture)){
            // Confirm an actual window transition from the active root. A service rebind
            // without a preceding launch signal must not arm splash from ordinary content.
            AccessibilityNodeInfo root=signalRoot(event.getWindowId());
            if(matchesWindow(root,pkg,event.getWindowId())){
                long now=SystemClock.elapsedRealtime();
                boolean pendingForApp=pkg.equals(pendingPackage);
                boolean sameStateWindow=pendingForApp&&pendingWindowId==event.getWindowId();
                // After the short polling loop, only a matching window can confirm the earlier signal.
                boolean launchSignal=pendingForApp&&(pendingWindow!=null
                        ||(sameStateWindow&&now-pendingStateAt<=WINDOW_SIGNAL_MS));
                String windowClass=launchSignal&&sameStateWindow?pendingClass:"";
                long launchAt=foreground.isEmpty()?-1:now;
                if(launchSignal)launchAt=pendingStateAt;
                if(launchSignal||!pkg.equals(foreground))cancelWindowRetry();
                acceptWindow(pkg,windowClass,root.getWindowId(),launchAt);
                noteActiveRoot(root,generated);
                // A replacement page can report its content before any activity event.
                // Only remember the matching signal and live root for tap attribution.
                if(windowClass.isEmpty()&&activityWindow>=0&&activeWindow!=activityWindow
                        &&matchesWindow(root,foreground,activeWindow)&&!popupVerifying){
                    unannouncedRoot=activeWindow;
                    unannouncedUntil=now+WINDOW_SIGNAL_MS;
                }
            }
        }
        if(pkg.equals(foreground)&&(type==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                ||type==AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                ||(previewing&&(type==AccessibilityEvent.TYPE_VIEW_SCROLLED||type==AccessibilityEvent.TYPE_VIEW_CLICKED)))){
            int changes=event.getContentChangeTypes();
            boolean relevant=type!=AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED||changes==0
                    ||(changes&(AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE|AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT
                    |AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION))!=0;
            if(scanSplash()){
                if(relevant){
                    long age=launchAge();
                    pacing.changed();
                    long minimumGap=pacing.eventGap(age);
                    nextSplashProbe=Math.min(nextSplashProbe,lastSplashProbe+minimumGap);
                }
            }
            if(relevant){
                if(inActiveWindow&&(popupAd.sameWindow(activeWindow)||swipeWatch.active())){
                    // A timer tick or an unlock supersedes the fallback poll. Keep
                    // the interval between actual probes as the debounce boundary.
                    nextGenericProbe=Math.min(nextGenericProbe,nextPopupProbe);
                    popupDue=0;
                }
                if(inActiveWindow||type==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)missedCapture.requestProbe(pkg);
                queueWindowContent(media);
            }
        }
        schedule();
    }
    private AccessibilityNodeInfo signalRoot(int id){
        // getWindows is cheap during launch but its list can lag the active root.
        // A missing entry is not evidence that the foreground app is absent.
        if(id>=0){
            List<AccessibilityWindowInfo> list=service.getWindows();
            if(list!=null)for(AccessibilityWindowInfo win:list){
                if(win.getId()!=id||!win.isActive()||!win.isFocused()
                        ||win.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION)continue;
                AccessibilityNodeInfo root=win.getRoot();
                if(root!=null&&root.getWindowId()==id)return root;
            }
        }
        return service.getRootInActiveWindow();
    }
    private void noteActiveRoot(AccessibilityNodeInfo root,long generated){
        main.removeCallbacks(settleWindows);
        if(!matchesWindow(root,foreground,activeWindow))return;
        activeEventAt=Math.max(activeEventAt,generated);
        if(generated>0&&activeWindow>=0&&lastSplashProbe==0&&scanSplash()){
            firstRoot=root;
            firstRootUntil=SystemClock.elapsedRealtime()+24;
        }
    }
    private void refreshWindowList(){
        if(closed||service.busy||pendingWindow!=null||foreground.isEmpty()||screenLocked())return;
        if(!store.popupEnabled()&&!scanSplash()&&!preview.observes(foreground))return;
        AccessibilityNodeInfo root=service.getRootInActiveWindow();
        if(root==null)return;
        if(!belongsTo(root,foreground)){
            stopCurrentInput();
        }else{
            if(root.getWindowId()!=activeWindow)acceptWindow(foreground,"",root.getWindowId(),-1);
            queueWindowContent(store.mediaAssistEnabled());
        }
        schedule();
    }
    private static boolean editableSource(AccessibilityEvent event){
        AccessibilityNodeInfo source=event.getSource();
        return source!=null&&source.isEditable();
    }
    private boolean popupHostInput(String pkg,int windowId){
        return popupVerifying&&windowId>=0&&(windowId==activityWindow||windowId==dialogPredecessor)
                &&pkg.equals(foreground)
                &&matchesWindow(service.getRootInActiveWindow(),pkg,windowId);
    }
    private boolean isOwnClick(AccessibilityEvent event,AccessibilityNodeInfo source){
        long now=SystemClock.elapsedRealtime();
        for(Iterator<ClickEcho> it=ownClicks.iterator();it.hasNext();){
            ClickEcho echo=it.next();
            if(now>echo.until && (!(popupVerifying||splashVerifying)
                    || now-echo.until>CLICK_DELIVERY_GRACE_MS || !echo.acceptsDelayedEvent(event,source))){
                it.remove();
                continue;
            }
            if(!echo.matches(event,source))continue;
            it.remove();
            if(source!=null||event.getAction()==AccessibilityNodeInfo.ACTION_CLICK)return true;
            // A view may already have disappeared when Android reports the tap.
            // A different button with its caption in the same window is ambiguous.
            AccessibilityNodeInfo root=service.getRootInActiveWindow();
            if(event.getEventTime()-echo.started>OWN_CLICK_ECHO_MS){
                ConfirmationWindow dialog=echo.stalledDialog;
                if(!popupVerifying||pendingWindow!=null||dialog==null)return false;
                int host=dialogPredecessor>=0?dialogPredecessor:dialog.hostWindow;
                // The dialog may have detached before the active-root cache is
                // populated. Check the focused window for this exact host once.
                if(root==null)root=signalRoot(host);
                if(!returnedToPopupHost(root,foreground,dialog,host)||!dialog.matchesDisplayOf(root))return false;
                dialog.returnedAfterTap=host;
                return true;
            }
            if(!matchesWindow(root,foreground,event.getWindowId()))return true;
            List<AccessibilityNodeInfo> nodes=UiDriver.walkComplete(root);
            return !nodes.isEmpty()&&unambiguousTarget(nodes,echo.target,echo.label,true);
        }
        return false;
    }
    private void rememberClick(AccessibilityNodeInfo target){rememberClick(target,SystemClock.uptimeMillis(),"");}
    private void rememberClick(AccessibilityNodeInfo target,long started,String label){
        registerClick(new ClickEcho(target,started,label,ClickKind.CONTROL));
    }
    private void registerClick(ClickEcho echo){
        long now=SystemClock.elapsedRealtime();
        ownClicks.removeIf(e->e.until<now);
        ownClicks.addLast(echo);
    }
    private void stopCurrentInput(){
        unannouncedRoot=dialogPredecessor=-1;
        lessonPrompt.hide();
        learned.clearFrame();
        firstRoot=null;
        hierarchy.restore();
        main.removeCallbacks(settleWindows);
        visual.cancel();
        launchAd.clear();
        popupAd.clear();
        swipeWatch.clear();
        resetPainted();
        deadline=0;
        cancelWindowRetry();
        cancelDelayedSplash();
        popupPending=false;
        popupRootRetryPending=false;
        mediaPending=false;
        userInteraction++;
    }
    private void tryLesson(LearnedExit.Candidate chosen){
        if(!ready(foregroundVisit)||!scanSplash()||splashVerifying||popupVerifying||activeWindow<0
                ||!foreground.equals(learned.armed())||activityWindow!=activeWindow
                ||splashMode()!=SplashMatch.NORMAL||!splashRulesNow().isEmpty()
                ||recognition.mode(foreground)==RecognitionSettings.Mode.CAREFUL)return;
        AccessibilityNodeInfo root=service.getRootInActiveWindow();
        if(!matchesWindow(root,foreground,activeWindow)||displayId(root)!=Display.DEFAULT_DISPLAY)return;
        LearnedExit.Candidate now=LearnedExit.identify(root,UiDriver.walkComplete(root),screen(root),activity);
        if(now==null||!chosen.target.equals(now.target)||!chosen.key.equals(now.key))return;
        String key=learned.manualClick(foreground,now.target);
        if(key.isEmpty()||!now.target.performAction(AccessibilityNodeInfo.ACTION_CLICK)){
            feedback.show("按钮已变化，请重试");return;
        }
        rememberClick(now.target);
        stopCurrentInput();
        pauseUntil=SystemClock.elapsedRealtime()+USER_INPUT_PAUSE_MS;
        reviewManualExit(foreground,key);
        schedule();
    }
    private void reviewManualExit(String pkg,String key){
        long input=userInteraction,visit=foregroundVisit;
        int window=activeWindow;
        String host=activity;
        main.postDelayed(()->{
            if(closed||visit!=foregroundVisit||input!=userInteraction||activeWindow!=window||!host.equals(activity)
                    ||pendingWindow!=null||!verificationAllowed(pkg,true)||!pkg.equals(learned.armed()))return;
            AccessibilityNodeInfo after=service.getRootInActiveWindow();
            if(matchesWindow(after,pkg,window)&&learned.review(pkg,key,after,UiDriver.walkComplete(after)))
                feedback.show("已找到出口 · 回净屏首页确认保存");
        },480);
    }
    private static boolean belongsTo(AccessibilityNodeInfo root,String pkg){
        return root!=null&&pkg.contentEquals(root.getPackageName()==null?"":root.getPackageName());
    }
    private static boolean matchesWindow(AccessibilityNodeInfo root,String pkg,int windowId){
        return belongsTo(root,pkg)&&(windowId<0||root.getWindowId()==windowId);
    }
    private void cancelWindowRetry(){
        if(pendingWindow!=null)main.removeCallbacks(pendingWindow);
        pendingWindow=null;
        pendingPackage="";
        pendingClass="";
        pendingWindowId=-1;
        pendingStateAt=0;
        pendingEventAt=0;
    }
    private void retryWindow(int attempts,int previousRoot){
        pendingWindow=()->{
            pendingWindow=null;
            if(closed||service.busy||screenLocked()){cancelWindowRetry();return;}
            AccessibilityNodeInfo root=service.getRootInActiveWindow();
            if(matchesWindow(root,pendingPackage,pendingWindowId)){
                String pkg=pendingPackage,windowClass=pendingClass;
                long launchAt=pendingStateAt;
                long generated=pendingEventAt;
                cancelWindowRetry();
                acceptWindow(pkg,windowClass,root.getWindowId(),launchAt);
                noteActiveRoot(root,generated);
                if(pkg.equals(foreground))queueWindowContent(store.mediaAssistEnabled());
                schedule();
            }else{
                // A restarted activity can be covered by a dialog before Android
                // announces its window. Reuse the final two reads of the live root
                // for tap attribution only. They never start a scan or an action.
                int observed=pendingPackage.equals(foreground)&&belongsTo(root,foreground)?root.getWindowId():-1;
                if(attempts>1){retryWindow(attempts-1,observed);return;}
                if(observed>=0&&observed==previousRoot&&observed!=activeWindow){
                    unannouncedRoot=observed;
                    unannouncedUntil=pendingStateAt+WINDOW_SIGNAL_MS;
                }
                // A stale transition shouldn't keep a prior scan runnable spinning.
                // The retained signal still has to pass the window and age checks.
                schedule();
            }
        };
        main.postDelayed(pendingWindow,attempts==5?32:75);
    }
    private AccessibilityNodeInfo lastMenuTrigger;
    private long menuVisit=-1;
    private final RecentOutcome recentOutcome=new RecentOutcome();
    String lastOutcome(String pkg,boolean splash){return recentOutcome.read(pkg,splash);}
    String lastOutcome(String pkg){return recentOutcome.latest(pkg);}
    boolean readyToSkip(){return !closed&&rulePacks!=null;}
    List<String> recentApps(){
        if(closed||screenLocked()||!store.splashEnabled()&&!store.popupEnabled())recentOutcome.clear();
        List<String> result=recentOutcome.recent();
        result.removeIf(this::excluded);
        return result;
    }
    private long latestConfirmedAt;
    private String latestConfirmedKind="";
    String latestConfirmed(){
        return latestConfirmedAt>0 && SystemClock.elapsedRealtime()-latestConfirmedAt<300_000?latestConfirmedKind:"";
    }
    String recentApp(){
        List<String> rows=recentApps();
        return rows.isEmpty()?"":rows.get(0);
    }
    private void acceptWindow(String pkg,String windowClass,int windowId,long launchAt){
        if(transientSystem(pkg)){
            feedback.clear();
            stopCurrentInput();
            return;
        }
        if(!missedCapture.awaiting(pkg)||missedCapture.authorize(pkg,store,service))
            missedCapture.verifiedWindow(pkg);
        long now=SystemClock.elapsedRealtime();
        boolean newVisit=!pkg.equals(foreground);
        long visit=newVisit?foregroundVisit+1:foregroundVisit;
        if(!store.splashEnabled()&&!store.popupEnabled())recentOutcome.clear();
        else if(!pkg.isEmpty()&&!excluded(pkg)&&!CustomSkipRule.protectedPackage(pkg)){
            recentOutcome.visit(pkg,visit,now);
        }else if(pkg.equals(service.getPackageName())&&!foreground.isEmpty()&&!excluded(foreground)
                &&!CustomSkipRule.protectedPackage(foreground)){
            recentOutcome.visit(foreground,foregroundVisit,now);
        }
        boolean newWindow=activeWindow!=windowId;
        if(newVisit||newWindow)eventWindowClass="";
        if(launchAt>=0&&windowId>=0&&!windowClass.isEmpty())
            eventWindowClass=windowClass.startsWith(pkg+".")?windowClass:"";
        if(newVisit){
            sessions.leave();
            appBudgets.clear();pageBudgets.clear();
            useCurrentCatalog();
            feedback.clear();
            foreground=pkg;
            foregroundVersion=memory.enabled()&&!excluded(pkg)&&!CustomSkipRule.protectedPackage(pkg)?store.packageVersion(pkg):-1;
            remembered=memory.hint(pkg,foregroundVersion);
            pacing.begin(pkg,memory.enabled());
            lastResource="";
            usedLearned=false;
            activity="";
            activityWindow=-1;
            activitySince=now;
            ownClicks.clear();
            attempted=false;
            foregroundVisit=visit;
            stopCurrentInput();
            resetPopupProgress();
            genericUnconfirmedWindows.clear();
            attemptedReminders.clear();
            nextSplashProbe=0;
            lastSplashProbe=0;
            nextPopupClick=0;
            nextGenericProbe=0;
            nextPopupProbe=0;
            pauseUntil=0;
            previewDue=Long.MAX_VALUE;
            splashVerifying=false;
            popupVerifying=false;
            popupRetries=0;
        }
        String previousActivity=activity;
        boolean newActivity=rememberActivity(pkg,windowClass,windowId,launchAt>=0?launchAt:now);
        if(newActivity&&!previousActivity.isEmpty()&&!activity.equals(previousActivity))ownClicks.clear();
        if(newVisit&&launchAt>=0)armSplash(launchAt,false);
        if(newVisit||newActivity||newWindow){
            dialogPredecessor=!newVisit&&!newActivity&&now<=unannouncedUntil&&unannouncedRoot!=windowId
                    ?unannouncedRoot:-1;
            unannouncedRoot=-1;
            lessonPrompt.hide();
            learned.clearFrame();
            hierarchy.newWindow();
            pacing.changed();
            pageBudgets.clear();
            lastAdvanced=null;
            lastPager=null;
            lastPageDownVisit=-1;
            stableLayoutUntil=now+2300;
            swipeWatch.clear();
            resetPainted();
        }
        if(newWindow){
            visual.cancel();
            popupAd.clear();
            launchAd.clear();
            if(deadline>0)deadline=Math.min(deadline,launchStarted+WINDOW_MS);
            if(popupRootRetryPending){
                popupPending=false;
                popupRootRetryPending=false;
            }
            activeWindow=windowId;
            nextGenericProbe=0;
            nextPopupProbe=0;
        }
        if(!newVisit&&newActivity&&launchAt>=0&&!splashVerifying&&BiliAd.PKG.equals(pkg)&&BiliAd.HOME.equals(activity)
                &&!activity.equals(previousActivity)&&now>=pauseUntil){
            attempted=false;nextSplashProbe=now;armSplash(launchAt,false);verifiedLayerOnly=true;
        }else if(!newVisit&&newActivity&&newWindow&&launchAt>=0&&!splashVerifying
                &&(reviewedInAppSplash(pkg,activity)||rules.dedicatedPage(pkg,activity))&&!activity.equals(previousActivity)){
            // Some apps open a separate ad window without leaving the foreground package.
            attempted=false;
            nextSplashProbe=Math.max(now,pauseUntil);
            armSplash(launchAt,true);
        }else if(!newVisit&&newActivity&&pkg.equals("com.tencent.qqlive")
                &&activity.equals("com.tencent.qqlive.qadsplash.template.QAdHotSplashActivity")
                &&now>=pauseUntil&&now-lastHotSplash>=1500&&!splashVerifying){
            lastHotSplash=now;
            attempted=false;
            nextSplashProbe=now;
            armSplash(now,false);
        }
    }
    private static boolean reviewedInAppSplash(String pkg,String activity){
        return (WECHAT_PACKAGE.equals(pkg)&&(WECHAT_PLUGIN_SPLASH.equals(activity)||WECHAT_MINI_APP_SPLASH.equals(activity)))
                ||(OOKCAM_PACKAGE.equals(pkg)&&OOKCAM_AD_SPLASH.equals(activity))
                ||("com.coolapk.market".equals(pkg)&&"com.coolapk.market.view.splash.SplashAdActivity".equals(activity));
    }
    private void armSplash(long now,boolean exactActivityOnly){
        verifiedLayerOnly=false;launchStarted=now;
        launchAd.clear();
        cancelDelayedSplash();
        exactActivitySplash=exactActivityOnly;
        diagnosticAttempt=diagnostics.begin(foreground,diagnosticOwner);
        if(preview.observes(foreground)){
            deadline=0;
            note(SkipDiagnostics.Phase.PREVIEW_ACTIVE);
            return;
        }
        if(!store.splashEnabled())note(SkipDiagnostics.Phase.DISABLED);
        else if((CustomSkipRule.protectedPackage(foreground)&&!AdSurface.sdkOnly(foreground,activity))||excluded(foreground)
                ||store.isSkipExcluded(CustomSkipRule.SPLASH,foreground))note(SkipDiagnostics.Phase.EXCLUDED);
        else deadline=now+WINDOW_MS;
    }
    private static boolean transientSystem(String pkg){
        return pkg.equals("com.android.systemui")||pkg.contains("permissioncontroller")||pkg.contains("packageinstaller");
    }
    private void queueWindowContent(Set<String> media){
        if(preview.observes(foreground)){
            if(previewDue==Long.MAX_VALUE){
                previewDue=nextPreviewProbe;
                previewRetries=PREVIEW_RETRY_LIMIT;
            }
            return;
        }
        if(foreground.isEmpty()||excluded(foreground)||CustomSkipRule.protectedPackage(foreground)
                ||PopupAdRules.protectedActivity(activity))return;
        if(store.popupEnabled()&&!popupPending){
            List<CustomSkipRule> available=popupRules();
            boolean catalog=catalogPopupAllowed();
            popupPending=!available.isEmpty()||catalog||genericPopupAllowed();
            popupDue=available.isEmpty()&&!catalog?nextGenericProbe:0;
            popupRetries=available.stream().mapToInt(rule->rule.searches).max().orElse(1)-1;
        }
        mediaPending=!media.isEmpty()&&(foreground.equals("com.tencent.mm")||foreground.equals("com.tencent.mobileqq"));
    }
    private boolean rememberActivity(String pkg,String windowClass,int windowId,long observedAt){
        if(!windowClass.contains(".")||windowClass.startsWith("android.")||windowClass.startsWith("androidx."))return false;
        if(windowClass.startsWith("."))windowClass=pkg+windowClass;
        if(windowId==activityWindow&&windowClass.equals(activity))return false;
        try{
            service.getPackageManager().getActivityInfo(new ComponentName(pkg,windowClass),0);
            activitySince=observedAt;
            activity=windowClass;
            activityWindow=windowId;
            return true;
        }catch(android.content.pm.PackageManager.NameNotFoundException|SecurityException ignored){/* Dialog classes are not activities. */}
        return false;
    }
    private boolean excluded(String pkg){return pkg.equals(service.getPackageName())||pkg.equals(launcher)||pkg.equals("com.android.settings")||pkg.startsWith("com.android.launcher")||store.isSplashExcluded(pkg);}
    private List<CustomSkipRule> customRules(){
        try{return store.activeRules(foreground);}catch(IllegalArgumentException e){return Collections.emptyList();}
    }
    private static final class Budget {int attempts;long last;}
    private final Map<CustomSkipRule,Budget> appBudgets=new IdentityHashMap<>(),pageBudgets=new IdentityHashMap<>();
    private List<CustomSkipRule> splashRulesNow(){
        List<CustomSkipRule> rules=customRules();if(appBudgets.isEmpty()&&pageBudgets.isEmpty())return rules;
        List<CustomSkipRule> result=new ArrayList<>();long now=SystemClock.elapsedRealtime();
        for(CustomSkipRule r:rules){
            Budget b=r.scope==null?null:(r.scope.resetByApp?appBudgets:pageBudgets).get(r);
            if(b==null||b.attempts<r.scope.maximum&&now-b.last>=r.scope.cooldown)result.add(r);
        }
        return result;
    }
    private void used(CustomSkipRule rule){
        if(rule==null||rule.scope==null)return;
        Budget b=(rule.scope.resetByApp?appBudgets:pageBudgets).computeIfAbsent(rule,k->new Budget());
        b.attempts++;b.last=SystemClock.elapsedRealtime();
    }
    private boolean withinBudget(CustomSkipRule rule){
        if(rule.scope==null)return true;
        Budget b=(rule.scope.resetByApp?appBudgets:pageBudgets).get(rule);
        return rule.scope.maximum>0&&(b==null||b.attempts<rule.scope.maximum
                &&SystemClock.elapsedRealtime()-b.last>=rule.scope.cooldown);
    }
    private List<CustomSkipRule> popupRules(){
        if(CustomSkipRule.protectedPackage(foreground)||excluded(foreground)
                ||store.isSkipExcluded(CustomSkipRule.POPUP,foreground))return Collections.emptyList();
        List<CustomSkipRule> result=new ArrayList<>();
        List<CustomSkipRule> custom=customRules();
        if(custom!=popupRuleSnapshot){popupRuleSnapshot=custom;resetPopupProgress();}
        boolean customized=false;
        for(CustomSkipRule rule:custom)if(rule.appliesTo(foreground,activity,CustomSkipRule.POPUP)){
            if(!withinBudget(rule))continue;
            if(!rule.fromSubscription)customized=true;
            if(!attemptedPopups.contains(rule)&&(rule.sequenceIndex<0||rule.sequenceIndex==popupStep)
                    &&(!rule.legacy||rule.times==0||confirmedPopups.getOrDefault(rule,0)<rule.times))result.add(rule);
        }
        if(!customized)for(CustomSkipRule rule:PopupMatch.APP_PRESETS)
            if(rule.appliesTo(foreground,activity,CustomSkipRule.POPUP)
                    &&confirmedPopups.getOrDefault(rule,0)<rule.times)result.add(rule);
        return result;
    }
    private boolean genericPopupAllowed(){
        return !genericUnconfirmedWindows.contains(activeWindow)&&defaultPopupAllowed();
    }
    private boolean catalogPopupAllowed(){
        return popupAds!=null&&defaultPopupAllowed()&&popupAds.hasRules(foreground,catalogPage(),activityAge(),this::catalogRuleAvailable);
    }
    private String catalogPage(){
        // Some SDK dialogs report a private View class instead of an installed Activity.
        // Use it only when this package's reviewed catalog explicitly names that class.
        if(!eventWindowClass.isEmpty()&&!PopupAdRules.protectedActivity(activity)
                &&popupAds.hasExplicitScope(foreground,eventWindowClass))return eventWindowClass;
        return activity;
    }
    private boolean catalogRuleAvailable(PopupAdRules.Rule rule){
        if(rule.pageDown())return store.swipeAdsEnabled()&&activeWindow>=0&&activityWindow==activeWindow
                &&lastPageDownVisit!=foregroundVisit&&lastAdvanced==null;
        return !catalogUnconfirmed.contains(rule)&&catalogAttempts.getOrDefault(rule,0)<rule.maxPerVisit();
    }
    private long activityAge(){return SystemClock.elapsedRealtime()-activitySince;}
    private boolean defaultPopupAllowed(){
        if(foreground.isEmpty()||CustomSkipRule.protectedPackage(foreground)||excluded(foreground)
                ||store.isSkipExcluded(CustomSkipRule.POPUP,foreground))return false;
        for(CustomSkipRule rule:customRules())if(!rule.fromSubscription&&rule.appliesTo(foreground,activity,CustomSkipRule.POPUP))return false;
        return true;
    }
    private void resetPopupProgress(){
        attemptedPopups.clear();confirmedPopups.clear();popupStep=0;
        catalogAttempts.clear();
        catalogUnconfirmed.clear();
    }
    private boolean scanSplash(){
        return !attempted&&!splashWaiting&&automationAllowed()&&store.splashEnabled()&&deadline>SystemClock.elapsedRealtime()
                &&!store.isSkipExcluded(CustomSkipRule.SPLASH,foreground);
    }
    private boolean automationAllowed(){return !preview.observes(foreground);}
    private boolean screenLocked(){
        PowerManager power=service.getSystemService(PowerManager.class);
        if(power!=null&&!power.isInteractive())return true;
        KeyguardManager keyguard=service.getSystemService(KeyguardManager.class);
        return keyguard!=null&&keyguard.isKeyguardLocked();
    }
    private void note(SkipDiagnostics.Phase phase){
        diagnostics.note(foreground,diagnosticAttempt,phase);
        missedCapture.note(foreground,MissedAdCapture.Mode.SPLASH,phase);
    }
    private void schedule(){
        if(closed||rulePacks==null)return;
        long now=SystemClock.elapsedRealtime(), due=Long.MAX_VALUE;
        if(!service.busy&&preview.observes(foreground)){
            if(previewDue!=Long.MAX_VALUE)due=Math.max(now+QUICK_SCAN_MS,previewDue);
        }else if(!service.busy){
            if(scanSplash())due=Math.max(lastSplashProbe==0?now:now+QUICK_SCAN_MS,nextSplashProbe);
            if(deadline>0&&diagnostics.observes(foreground,diagnosticAttempt))due=Math.min(due,Math.max(now,deadline));
            long captureProbe=missedCapture.nextProbe(foreground);
            if(captureProbe!=Long.MAX_VALUE)due=Math.min(due,Math.max(now+QUICK_SCAN_MS,captureProbe));
            if(!splashWaiting&&!splashVerifying&&!popupVerifying){
                if(popupPending)due=Math.min(due,Math.max(now+QUICK_SCAN_MS,Math.max(pauseUntil,popupReadyAt())));
                if(mediaPending)due=Math.min(due,Math.max(now+150,Math.max(pauseUntil,nextMediaProbe)));
            }
        }
        if(due==Long.MAX_VALUE){
            if(scanAt!=Long.MAX_VALUE)main.removeCallbacks(scheduledScan);
            scanAt=Long.MAX_VALUE;
            return;
        }
        if(due>=scanAt)return;
        main.removeCallbacks(scheduledScan);
        scanAt=due;
        main.postDelayed(scheduledScan,due-now);
    }
    private void scan(){
        long cpu=android.os.Debug.threadCpuTimeNanos(),began=SystemClock.elapsedRealtimeNanos();
        String source=foreground;
        try{scanWindow();}
        finally{
            if(!closed&&!service.busy&&!source.isEmpty())service.health.record(source,
                    android.os.Debug.threadCpuTimeNanos()-cpu,SystemClock.elapsedRealtimeNanos()-began,store.keepsSkipDetails());
        }
    }
    private void scanWindow(){
        scanAt=Long.MAX_VALUE;
        if(closed)return;
        if(service.busy){missedCapture.finish();return;}
        long now=SystemClock.elapsedRealtime();
        if(deadline>0&&deadline<=now){note(SkipDiagnostics.Phase.SCAN_ENDED);deadline=0;}
        if(pendingWindow!=null)return; // retryWindow or the next verified event owns rescheduling
        if(preview.observes(foreground)){
            if(previewDue<=now){
                previewDue=Long.MAX_VALUE;
                nextPreviewProbe=now+PREVIEW_INTERVAL_MS;
                // The initial tree can precede drawing, with no later accessibility event.
                if(inspectPreview()&&previewRetries>0){
                    previewRetries--;
                    previewDue=nextPreviewProbe;
                }
            }
            schedule();
            return;
        }
        if(excluded(foreground)||CustomSkipRule.protectedPackage(foreground)
                &&!(activityWindow==activeWindow&&AdSurface.sdkOnly(foreground,activity)))return;
        boolean checkCapture=missedCapture.nextProbe(foreground)<=now
                &&missedCapture.authorize(foreground,store,service);
        boolean checkPopup=popupPending&&store.popupEnabled()&&!popupVerifying&&!splashWaiting&&!splashVerifying
                &&now>=pauseUntil&&now>=popupReadyAt();
        boolean retryingPopupRoot=popupRootRetryPending;
        if(checkPopup||!store.popupEnabled()){
            popupPending=false;
            popupRootRetryPending=false;
        }
        boolean checkMedia=mediaPending&&!popupVerifying&&!splashWaiting&&!splashVerifying
                &&now>=pauseUntil&&now>=nextMediaProbe;
        boolean checkSplash=scanSplash()&&now>=nextSplashProbe;
        if(!checkSplash&&!checkPopup&&!checkMedia){
            if(checkCapture)sampleMissedAdOnly();
            schedule();return;
        }
        if(checkSplash){
            long age=launchAge();
            lastSplashProbe=SystemClock.elapsedRealtime();
            nextSplashProbe=lastSplashProbe+pacing.next(age);
        }
        if(screenLocked()){
            learned.cancel();
            recentOutcome.clear();
            if(checkSplash)note(SkipDiagnostics.Phase.GUARDED);
            missedCapture.finish();
            stopCurrentInput();
            return;
        }
        AccessibilityNodeInfo root=scanRoot();
        if(root==null){
            if(checkSplash)note(SkipDiagnostics.Phase.WINDOW_UNAVAILABLE);
            if(checkPopup)missedCapture.note(foreground,MissedAdCapture.Mode.POPUP,SkipDiagnostics.Phase.WINDOW_UNAVAILABLE);
            if(checkCapture)missedCapture.defer(foreground);
            if(checkPopup)retryUnreadablePopup(retryingPopupRoot);
            if(checkMedia)mediaPending=false;
            schedule();return;
        }
        if(!belongsTo(root,foreground)){
            if(checkSplash)note(SkipDiagnostics.Phase.WINDOW_MISMATCH);
            if(checkPopup)missedCapture.note(foreground,MissedAdCapture.Mode.POPUP,SkipDiagnostics.Phase.WINDOW_MISMATCH);
            if(checkCapture)missedCapture.defer(foreground);
            if(scanSplash()&&launchAge()<=1200){schedule();return;}
            deadline=0;
            if(checkCapture)schedule();
            return;
        }
        boolean captureWindow=checkCapture&&root.getWindowId()==activeWindow;
        boolean captureProtected=captureWindow&&PopupAdRules.protectedActivity(activity);
        boolean captureNodes=captureWindow&&!captureProtected&&missedCapture.wantsDetails(foreground);
        List<AccessibilityNodeInfo> nodes=checkSplash||checkPopup||captureNodes?UiDriver.walkComplete(root):Collections.emptyList();
        Rect viewport=screen(root);
        if(captureWindow){
            missedCapture.sample(foreground,activity,activeWindow,
                    captureProtected?null:viewport,nodes);
        }else if(checkCapture)missedCapture.defer(foreground);
        boolean watchLaunch=checkSplash&&splashMode()==SplashMatch.NORMAL&&activityWindow==activeWindow;
        TimedAd.Evidence observed=activeWindow==root.getWindowId()&&(checkPopup||checkSplash&&!exactActivitySplash)
                ?TimedAd.inspect(root,nodes,viewport,watchLaunch,checkPopup):null;
        // A clock in an SDK layout may extend observation and request missing parents.
        // It does not supply a generic badge for a popup, visual action or lesson.
        TimedAd.Evidence timer=observed!=null&&observed.source==TimedAd.Source.BADGE?observed:null;
        TimedAd.Evidence exitClock=observed!=null&&observed.source==TimedAd.Source.EXIT_TIMER?observed:null;
        if(checkSplash){
            long normalEnd=verifiedLayerOnly?deadline:launchStarted+WINDOW_MS;
            TimedAd.Evidence evidence=exactActivitySplash||exitClock!=null?null:observed;
            if(evidence!=null&&evidence.seconds>=0)recentOutcome.observe(foreground,foregroundVisit,true,"上次观察到广告倒计时，尚未确认关闭。");
            if(evidence!=null&&evidence.seconds>=0)sessions.observed(foregroundVisit,now,evidence.seconds);
            boolean stillSame=launchAd.matches(evidence,now);
            if(now<normalEnd||stillSame){
                deadline=Math.max(normalEnd,launchAd.observe(evidence,now));
            }else{
                deadline=0;
                launchAd.clear();
            }
            List<CustomSkipRule> custom=splashRulesNow();
            Consumer<SkipDiagnostics.Phase> trace=diagnostics.observes(foreground,diagnosticAttempt)
                    ||missedCapture.observing(foreground,MissedAdCapture.Mode.SPLASH)?this::note:null;
            SplashHit hit=deadline>now?resolveExit(root,custom,trace,ExitMemory.prioritize(nodes,remembered),true):null;
            if(hit!=null&&recognition.mode(foreground)==RecognitionSettings.Mode.CAREFUL
                    &&(hit.usesGesture()||hit.priority<30)){note(SkipDiagnostics.Phase.TARGET_UNSAFE);hit=null;}
            if(hit!=null){
                sessions.candidate(foregroundVisit,now);
                if(checkPopup){
                    popupPending=true;
                    popupRootRetryPending=retryingPopupRoot;
                }
                long delay=hit.rule==null?0:hit.rule.delayMs;
                Rect expectedArea;
                if(hit.usesGesture()){
                    if(activeWindow<0||hit.target.getWindowId()!=activeWindow
                            ||movingSplash(root,hit.target,viewport,nodes)){
                        if(Build.VERSION.SDK_INT>=33)service.clearCachedSubtree(root);
                        note(SkipDiagnostics.Phase.TARGET_CHANGED);schedule();return;
                    }
                    expectedArea=gestureArea(root,hit.target,viewport,nodes);
                    if(expectedArea==null){
                        note(SkipDiagnostics.Phase.TARGET_UNSAFE);schedule();return;
                    }
                    delay=Math.max(delay,Math.max(TAP_FRAME_MS,TAP_ENTRY_MS-launchAge()));
                }else expectedArea=null;
                if(delay>0){
                    splashWaiting=true;
                    long visit=foregroundVisit;
                    long interaction=userInteraction;
                    SplashHit selected=hit;
                    String page=activity;
                    delayedSplash=()->finishDelayedSplash(visit,interaction,page,root,selected,expectedArea);
                    main.postDelayed(delayedSplash,delay);
                }else clickSplash(hit,expectedArea);
                return;
            }
        }
        // Window content can change before the corresponding event arrives. Only
        // splash detection may use an intermediate window of the same package.
        if(root.getWindowId()!=activeWindow){
            if(checkMedia)mediaPending=false;
            schedule();
            return;
        }
        // Reuse an already-read launch tree. A rotation can finish after the
        // only popup event, leaving a newly visible exit with no second event.
        if(!checkPopup&&checkSplash&&store.popupEnabled()&&store.swipeAdsEnabled()
                &&!popupVerifying&&!splashVerifying&&now>=pauseUntil&&now>=nextPopupClick&&now>=nextPopupProbe
                &&!swipeWatch.active()&&lastAdvanced==null
                &&(SwipeAd.hasCue(nodes)||now<stableLayoutUntil&&recognition.swipeAllowed(foreground))
                &&!PopupAdRules.protectedActivity(activity)&&defaultPopupAllowed()){
            checkPopup=true;
            popupPending=false;
        }
        if(checkPopup){
            nextPopupProbe=now+POPUP_PROBE_INTERVAL_MS;
            if(nodes.isEmpty()){
                missedCapture.note(foreground,MissedAdCapture.Mode.POPUP,SkipDiagnostics.Phase.TREE_UNAVAILABLE);
                retryUnreadablePopup(retryingPopupRoot);
            }
            else if(scanPopup(root,nodes,viewport,timer))return;
            else if(popupRetries>0){popupRetries--;popupPending=true;}
            else if(genericPopupAllowed()||catalogPopupAllowed()){
                TimedAd.Evidence evidence=exitClock==null?timer:exitClock;
                if(evidence!=null&&evidence.seconds>=0)sessions.observed(foregroundVisit,now,evidence.seconds);
                if(evidence==null&&!nodes.isEmpty())sessions.clearFrame(foregroundVisit,now);
                if(popupAd.observe(evidence,now)>now){
                    // Some SDKs change their exit without posting a new content event.
                    recentOutcome.observe(foreground,foregroundVisit,false,"上次观察到广告倒计时，尚未确认关闭。");
                    missedCapture.note(foreground,MissedAdCapture.Mode.POPUP,SkipDiagnostics.Phase.COUNTDOWN_LOCKED);
                    popupPending=true;
                    popupDue=popupAd.nextProbe(now);
                    nextGenericProbe=Math.min(nextGenericProbe,popupDue);
                }else if(timer!=null&&timer.seconds<0&&now<stableLayoutUntil
                        &&!popupPending&&!retryingPopupRoot&&genericPopupAllowed()){
                    // A dialog can publish its ad badge before enabling the exit,
                    // then send no further event. Re-read once in this window.
                    retryUnreadablePopup(false);
                    if(popupPending)popupDue=nextGenericProbe;
                }
            }
        }
        if(observed!=null&&!swipeWatch.active()&&!PopupAdRules.protectedActivity(activity)
                &&recognition.mode(foreground)!=RecognitionSettings.Mode.CAREFUL
                &&(checkSplash&&splashMode()==SplashMatch.NORMAL||checkPopup&&genericPopupAllowed())
                &&hierarchy.request(now,root,nodes,viewport,observed,checkSplash&&foreground.equals(learned.armed()))){
            // Discard the compressed snapshot. The next probe and dispatch must
            // both resolve their own target in the current window.
            firstRoot=null;
            if(checkSplash)nextSplashProbe=now+QUICK_SCAN_MS;
            if(checkPopup){
                popupPending=true;
                popupDue=nextPopupProbe;
                nextGenericProbe=nextPopupProbe;
            }
            schedule();
            return;
        }
        if(checkSplash&&timer==null&&nodes.size()>3&&!checkCapture&&!swipeWatch.active()
                &&!exactActivitySplash&&!verifiedLayerOnly&&!diagnostics.observes(foreground,diagnosticAttempt)
                &&!pacing.hasAdHints(nodes)){
            nextSplashProbe=Math.max(nextSplashProbe,lastSplashProbe+pacing.quietGap(launchAge()));
        }
        if(checkSplash&&recognition.mode(foreground)==RecognitionSettings.Mode.ENHANCED&&visualEligible()){
            long visit=foregroundVisit,input=userInteraction;
            visual.request(visit,root,nodes,viewport,candidate->visualResult(visit,input,candidate));
        }
        if(checkMedia){
            mediaPending=false;
            nextMediaProbe=now+300;
            AccessibilityNodeInfo mediaTarget=MediaAssist.find(root,activity,store.mediaAssistEnabled());
            if(mediaTarget!=null&&ready(foregroundVisit)&&matchesWindow(service.getRootInActiveWindow(),foreground,activeWindow)){
                nextMediaProbe=SystemClock.elapsedRealtime()+MEDIA_COOLDOWN_MS;
                if(mediaTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK))rememberClick(mediaTarget);
            }
        }
        schedule();
    }
    private void sampleMissedAdOnly(){
        if(screenLocked()){
            missedCapture.finish();
            return;
        }
        AccessibilityNodeInfo root=service.getRootInActiveWindow();
        if(activeWindow<0||!matchesWindow(root,foreground,activeWindow)){
            missedCapture.defer(foreground);
            return;
        }
        boolean guarded=PopupAdRules.protectedActivity(activity);
        List<AccessibilityNodeInfo> nodes=!guarded&&missedCapture.wantsDetails(foreground)
                ?UiDriver.walkComplete(root):Collections.emptyList();
        missedCapture.sample(foreground,activity,activeWindow,guarded?null:screen(root),nodes);
    }
    private AccessibilityNodeInfo scanRoot(){
        AccessibilityNodeInfo initial=firstRoot;
        firstRoot=null;
        if(initial!=null&&SystemClock.elapsedRealtime()<=firstRootUntil
                &&matchesWindow(initial,foreground,activeWindow))return initial;
        AccessibilityNodeInfo root=service.getRootInActiveWindow();
        if(root!=null||activeWindow<0||pendingWindow!=null)return root;
        List<AccessibilityWindowInfo> windows=service.getWindows();
        if(windows==null)return null;
        for(AccessibilityWindowInfo window:windows){
            if(window.getId()!=activeWindow||!window.isActive()||!window.isFocused()
                    ||window.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION)continue;
            AccessibilityNodeInfo other=window.getRoot();
            if(matchesWindow(other,foreground,activeWindow))return other;
        }
        return null;
    }
    private void retryUnreadablePopup(boolean alreadyRetried){
        if(popupRetries>0){
            popupRetries--;
            popupPending=true;
        }else if(!alreadyRetried&&activeWindow>=0&&pendingWindow==null
                &&(catalogPopupAllowed()||genericPopupAllowed())){
            // A verified window may be temporarily unreadable without a later content event.
            popupRootRetryPending=true;
            popupPending=true;
        }
    }
    private long popupReadyAt(){return Math.max(nextPopupProbe,Math.max(popupDue,nextPopupClick));}
    private String splashActivity(AccessibilityNodeInfo root){return root.getWindowId()==activityWindow?activity:"";}
    private SplashMatch splashMode(){return verifiedLayerOnly?SplashMatch.VERIFIED_LAYER:exactActivitySplash?SplashMatch.EXACT_ACTIVITY_ONLY:SplashMatch.NORMAL;}
    private boolean inspectPreview(){
        List<CustomSkipRule> drafts=preview.rulesFor(foreground);
        if(drafts.isEmpty())return false;
        if(!PermissionAccess.stillSelected(service)){preview.clear();return false;}
        boolean guarded=screenLocked()||PopupAdRules.protectedActivity(activity);
        AccessibilityNodeInfo root=guarded?null:service.getRootInActiveWindow();
        boolean valid=matchesWindow(root,foreground,activeWindow);
        List<AccessibilityNodeInfo> nodes=valid?UiDriver.walkComplete(root):Collections.emptyList();
        Rect display=valid?screen(root):new Rect();
        boolean retry=false;
        for(int i=0;i<drafts.size();i++){
            CustomSkipRule rule=drafts.get(i);
            SkipDiagnostics.Phase result=guarded?SkipDiagnostics.Phase.GUARDED
                    :!valid?SkipDiagnostics.Phase.WINDOW_UNAVAILABLE
                    :previewRule(root,display,nodes,rule);
            preview.note(drafts,i,result);
            retry|=result==SkipDiagnostics.Phase.WINDOW_UNAVAILABLE||result==SkipDiagnostics.Phase.TREE_UNAVAILABLE
                    ||result==SkipDiagnostics.Phase.NO_READABLE_TARGET;
        }
        return retry;
    }
    private SkipDiagnostics.Phase previewRule(AccessibilityNodeInfo root,Rect display,List<AccessibilityNodeInfo> nodes,CustomSkipRule rule){
        SkipDiagnostics.Phase[] result={SkipDiagnostics.Phase.NO_RULE_MATCH};
        Consumer<SkipDiagnostics.Phase> trace=phase->result[0]=phase;
        List<CustomSkipRule> selection=Collections.singletonList(rule);
        if(CustomSkipRule.SPLASH.equals(rule.mode)){
            SplashHit hit=splashHit(root,SplashRules.EMPTY,splashActivity(root),selection,0,trace,nodes,SplashMatch.CUSTOM_ONLY);
            if(hit!=null&&hit.usesGesture()&&tapGesture(hit.target)==null)return SkipDiagnostics.Phase.TOUCH_UNAVAILABLE;
        }else{
            if(!rule.appliesTo(foreground,activity,CustomSkipRule.POPUP))return SkipDiagnostics.Phase.PAGE_MISMATCH;
            PopupMatch hit=PopupMatch.find(root,display,selection,nodes,trace);
            if(hit!=null){
                if(rule.backsOut()&&!canReturnFrom(root,foreground,activeWindow))return SkipDiagnostics.Phase.WINDOW_UNAVAILABLE;
                if(rule.gesture&&hit.target!=null&&tapGesture(hit.target)==null)return SkipDiagnostics.Phase.TOUCH_UNAVAILABLE;
            }
        }
        return result[0];
    }
    private void finishDelayedSplash(long visit,long interaction,String page,AccessibilityNodeInfo root,
                                     SplashHit expected,Rect expectedArea){
        splashWaiting=false;
        delayedSplash=null;
        if(visit!=foregroundVisit||interaction!=userInteraction||!page.equals(activity)){schedule();return;}
        if(expected.usesGesture()&&Build.VERSION.SDK_INT>=33)service.clearCachedSubtree(root);
        clickSplash(expected,expectedArea);
    }
    private void cancelDelayedSplash(){
        if(delayedSplash!=null)main.removeCallbacks(delayedSplash);
        delayedSplash=null;
        splashWaiting=false;
    }
    private long launchAge(){return Math.max(0,SystemClock.elapsedRealtime()-launchStarted);}
    private boolean visualEligible(){
        return !popupVerifying&&!splashVerifying&&!verifiedLayerOnly&&!exactActivitySplash&&scanSplash()
                &&ready(foregroundVisit)&&recognition.allowed(foreground)&&!PopupAdRules.protectedActivity(activity)
                &&customRules().stream().noneMatch(r->r.replaceDefaults&&r.appliesTo(foreground,activity,CustomSkipRule.SPLASH));
    }
    private void visualResult(long visit,long input,VisualAssist.Candidate observed){
        // A late window-state event may still be awaiting its active root when
        // recognition finishes. Keep only the candidate, never the pixels.
        checkVisualExit(visit,input,observed,SystemClock.elapsedRealtime()+450);
    }
    private void checkVisualExit(long visit,long input,VisualAssist.Candidate observed,long expires){
        if(closed||visit!=foregroundVisit||input!=userInteraction||observed.window!=activeWindow
                ||!observed.pkg.equals(foreground)||SystemClock.elapsedRealtime()>expires)return;
        if(pendingWindow!=null){
            main.postDelayed(()->checkVisualExit(visit,input,observed,expires),65);
            return;
        }
        if(!visualEligible())return;
        if(observed.control==null&&!observed.verifiedDrawn){
            recentOutcome.observe(foreground,visit,true,SkipDiagnostics.Phase.VISUAL_ONLY.label);
            note(SkipDiagnostics.Phase.VISUAL_ONLY);
            return;
        }
        AccessibilityNodeInfo root=service.getRootInActiveWindow();
        if(!matchesWindow(root,foreground,activeWindow)||!observed.pkg.equals(foreground))return;
        List<AccessibilityNodeInfo> nodes=UiDriver.walkComplete(root);
        Rect display=screen(root);
        VisualAssist.Candidate current=visual.current(root,nodes,display);
        if(!observed.same(current)||!visual.stillActive(root,observed,display))return;
        if(splashHit(root,rules,splashActivity(root),splashRulesNow(),launchAge(),null,nodes,splashMode())!=null)return;
        if(current.control==null){
            Rect verified=drawnButton(observed,nodes,display);
            if(verified==null||current.adLayer==null||!recognition.drawnAllowed(foreground))return;
            dispatchSplash(root,nodes,new SplashHit(current.adLayer,null,20,false),verified);
            return;
        }
        if(tapGesture(current.control)==null||TimedAd.lockedControl(current.control))return;
        dispatchSplash(root,nodes,new SplashHit(current.control,null,20,false),null);
    }
    static Rect drawnButton(VisualAssist.Candidate observed,List<AccessibilityNodeInfo> nodes,Rect display){
        ExitLocator.Read word=observed.caption;
        if(!observed.verifiedDrawn||observed.adLayer==null||word==null||!word.explicit()||word.score<.999f
                ||word.size<display.width()*.017f||word.size>display.width()*.066f
                ||word.x<display.left+display.width()*.67f||word.y>display.top+display.height()*.24f)return null;
        int r=Math.max(4,word.size/2);
        Rect point=new Rect(word.x-r,word.y-r,word.x+r,word.y+r);
        if(!observed.area.contains(point)||!PlayerAd.bounds(observed.adLayer).contains(point))return null;
        for(AccessibilityNodeInfo n:nodes){
            if(!n.isVisibleToUser()||observed.adLayer.equals(n))continue;
            if(n.isPassword()||n.isEditable()||n.isCheckable()||TimedAd.lockedControl(n))return null;
            if(!Rect.intersects(point,PlayerAd.bounds(n)))continue;
            if(n.isClickable()||n.isLongClickable()||!TextUtils.isEmpty(n.getText())||!TextUtils.isEmpty(n.getContentDescription()))return null;
        }
        return point;
    }
    private SplashHit resolveExit(AccessibilityNodeInfo root,List<CustomSkipRule> custom,
                                  Consumer<SkipDiagnostics.Phase> trace,List<AccessibilityNodeInfo> nodes,boolean watching){
        if(watching)learned.clearFrame();
        SplashHit hit=splashHit(root,rules,splashActivity(root),custom,launchAge(),trace,nodes,splashMode());
        if(hit!=null||splashMode()!=SplashMatch.NORMAL||activityWindow!=activeWindow||root.getWindowId()!=activeWindow
                ||(!learned.has(foreground)&&!foreground.equals(learned.armed()))
                ||recognition.mode(foreground)==RecognitionSettings.Mode.CAREFUL
                ||ONBOARDING_PAGE.matcher(activity).find()||!custom.isEmpty()){
            if(watching)lessonPrompt.hide();
            return hit;
        }
        LearnedExit.Candidate candidate=LearnedExit.identify(root,nodes,screen(root),activity);
        if(watching&&foreground.equals(learned.armed())){
            learned.watch(foreground,candidate);
            if(displayId(root)==Display.DEFAULT_DISPLAY)lessonPrompt.offer(candidate,screen(root));
        }
        if(!foreground.equals(learned.armed())&&learned.matches(foreground,candidate)){
            if(trace!=null)trace.accept(SkipDiagnostics.Phase.TARGET_FOUND);
            return new SplashHit(candidate.target,null,SplashHit.LEARNED,false);
        }
        return null;
    }
    private void clickSplash(SplashHit expected,Rect expectedArea){
        if(!scanSplash()||!ready(foregroundVisit,true)){schedule();return;}
        AccessibilityNodeInfo root=service.getRootInActiveWindow();
        if(!matchesWindow(root,foreground,expected.target.getWindowId())){note(SkipDiagnostics.Phase.TARGET_CHANGED);schedule();return;}
        List<AccessibilityNodeInfo> verifiedNodes=UiDriver.walkComplete(root);
        SplashHit hit=resolveExit(root,splashRulesNow(),null,verifiedNodes,false);
        if(hit==null||hit.rule!=expected.rule||hit.usesGesture()!=expected.usesGesture()
                ||!hit.target.equals(expected.target)
                ||hit.usesGesture()&&(!PlayerAd.bounds(expected.target).equals(PlayerAd.bounds(hit.target))
                ||!Objects.equals(expected.target.getViewIdResourceName(),hit.target.getViewIdResourceName()))){
            note(SkipDiagnostics.Phase.TARGET_CHANGED);schedule();return;
        }
        if(recognition.mode(foreground)==RecognitionSettings.Mode.CAREFUL&&(hit.usesGesture()||hit.priority<30)){schedule();return;}
        dispatchSplash(root,verifiedNodes,hit,expectedArea);
    }
    // During the entry animation Android can return the window, root and button from
    // different frames. Wait for a fresh scan before spending the one click attempt.
    static boolean movingSplash(AccessibilityNodeInfo root,AccessibilityNodeInfo target,Rect display,
                                List<AccessibilityNodeInfo> nodes){
        Rect frame=PlayerAd.bounds(root);
        if(translated(frame,display))return true;
        AccessibilityWindowInfo window=root.getWindow();
        if(window==null)return false;
        window.getBoundsInScreen(frame);
        if(translated(frame,display))return true;
        if(Build.VERSION.SDK_INT<34||!frame.equals(display))return false;
        // The printed caption, button and enclosing ad can each settle on different
        // frames. Reuse the verified tree, without another walk or parent requests.
        Rect local=new Rect();
        if(offsetInWindow(target,frame,local))return true;
        int x=frame.centerX(),y=frame.centerY(),id=target.getWindowId();
        if(target.getChildCount()==1&&offsetInWindow(target.getChild(0),frame,local))return true;
        for(AccessibilityNodeInfo layer:nodes){
            if(!layer.isVisibleToUser()||layer.getWindowId()!=id||!offsetInWindow(layer,frame,local))continue;
            // A full-width footer can be part of the ad proof even below the exit.
            if(local.contains(x,y)||frame.contains(x,y)
                    ||local.width()==display.width()&&local.bottom==display.bottom)return true;
        }
        return false;
    }
    // Also return both rectangles to the caller for the same-frame hit test.
    @android.annotation.TargetApi(34)
    private static boolean offsetInWindow(AccessibilityNodeInfo node,Rect frame,Rect local){
        if(node==null)return false;
        node.getBoundsInScreen(frame);
        node.getBoundsInWindow(local);
        return !local.isEmpty()&&translated(frame,local);
    }
    private static boolean translated(Rect a,Rect b){
        return a.width()==b.width()&&a.height()==b.height()&&!a.equals(b);
    }
    // A system transition can begin after the first aligned frame. Only the
    // same translation of the entire window, root and button proves this.
    private static boolean followsWindow(AccessibilityNodeInfo root,AccessibilityNodeInfo button,
                                         Rect original,Rect display){
        AccessibilityWindowInfo window=root.getWindow();
        if(window==null||!window.isActive()||window.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION
                ||window.getId()!=button.getWindowId())return false;
        Rect frame=PlayerAd.bounds(root);
        if(!translated(frame,display))return false;
        Rect reported=new Rect();
        window.getBoundsInScreen(reported);
        // Some systems report the complete moving window, others the exact
        // portion still on screen. A cropped or resized root is never enough.
        if(!reported.equals(frame)){
            Rect visible=new Rect(frame);
            if(!visible.intersect(display)||!visible.equals(reported))return false;
        }
        Rect moved=PlayerAd.bounds(button);
        moved.offset(display.left-frame.left,display.top-frame.top);
        return moved.equals(original);
    }
    private void dispatchSplash(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> verifiedNodes,SplashHit hit,Rect areaToTap){
        Rect display=screen(root);
        boolean drawn=areaToTap!=null&&!hit.usesGesture();
        if(movingSplash(root,hit.target,display,verifiedNodes)){
            // Settling need not generate a content event. Refresh only this window
            // on the next paced scan, before spending the one click attempt.
            if(Build.VERSION.SDK_INT>=33)service.clearCachedSubtree(root);
            note(SkipDiagnostics.Phase.TARGET_CHANGED);schedule();return;
        }
        if(!drawn&&!display.contains(PlayerAd.bounds(hit.target))){
            note(SkipDiagnostics.Phase.TARGET_UNSAFE);schedule();return;
        }
        exitDelay=launchAge();
        if(hit.usesGesture()){
            if(activeWindow<0||hit.target.getWindowId()!=activeWindow){
                note(SkipDiagnostics.Phase.TARGET_CHANGED);schedule();return;
            }
            if(areaToTap==null||!areaToTap.equals(gestureArea(root,hit.target,display,verifiedNodes))){
                note(SkipDiagnostics.Phase.TARGET_UNSAFE);schedule();return;
            }
        }
        GestureDescription gesture=areaToTap==null?null:tapGesture(hit.target,areaToTap);
        if(areaToTap!=null&&gesture==null){note(SkipDiagnostics.Phase.TOUCH_UNAVAILABLE);schedule();return;}
        attempted=true;
        deadline=0;
        String pkg=foreground;
        AccessibilityNodeInfo target=hit.target;
        lastResource=drawn?null:target.getViewIdResourceName();
        usedLearned=hit.priority==SplashHit.LEARNED;
        long visit=foregroundVisit;
        long interaction=userInteraction;
        SkipDiagnostics.Attempt attempt=diagnosticAttempt;
        ConfirmationWindow origin=new ConfirmationWindow(root);
        origin.observeTimer(root,target,verifiedNodes);
        splashVerifying=true;
        long sentAt=SystemClock.elapsedRealtime();
        sessions.attempt(visit,sentAt);
        Runnable verify=()->main.postDelayed(()->verifySplash(pkg,visit,interaction,attempt,target,origin,false),350);
        if(gesture!=null){
            boolean sent=sendTap(gesture,target,drawn?Collections.emptyList():verifiedNodes,verify,
                    ()->finishSplash(pkg,visit,attempt,SkipDiagnostics.Phase.CANCELLED));
            if(sent){sessions.accepted(visit);used(hit.rule);note(SkipDiagnostics.Phase.SENT);}
            else finishSplash(pkg,visit,attempt,SkipDiagnostics.Phase.REJECTED);
        }else if(target.performAction(AccessibilityNodeInfo.ACTION_CLICK)){
            sessions.accepted(visit);
            used(hit.rule);rememberClick(target);
            note(SkipDiagnostics.Phase.SENT);
            verify.run();
        }else{
            // A successful click is never followed by a tap, even when the exit is slow to disappear.
            // A busy UI thread can spend the whole confirmation budget returning
            // false. Start it at receipt, but discard a stale native response.
            long refusedAt=SystemClock.elapsedRealtime();
            Rect area=refusedAt-sentAt<2*REFUSED_CLICK_MS&&hit.rule==null&&!usedLearned&&splashMode()==SplashMatch.NORMAL
                    &&recognition.mode(pkg)!=RecognitionSettings.Mode.CAREFUL
                    ?AdSurface.retryArea(root,target,splashActivity(root),PlayerAd.bounds(root),verifiedNodes):null;
            if(area==null){finishSplash(pkg,visit,attempt,SkipDiagnostics.Phase.REJECTED);return;}
            List<AccessibilityNodeInfo> originalControls=controlsAt(verifiedNodes,area);
            Rect originalButton=PlayerAd.bounds(target);
            long ordinaryDeadline=refusedAt+REFUSED_CLICK_MS;
            main.postDelayed(new Runnable(){
                long expires=ordinaryDeadline;
                long confirmBy;
                private long deadline(){return Math.max(expires,confirmBy);}
                // A transition and a late window list share one allowance.
                private void waitForWindow(){
                    confirmBy=0;
                    if(SystemClock.elapsedRealtime()<ordinaryDeadline)expires=ordinaryDeadline+REFUSED_CLICK_MS;
                }
                // Android can name the Activity after exposing the controls. Remember the
                // first name on this window so a later page cannot inherit the action.
                String page=activity;
                @Override public void run(){
                    if(closed||visit!=foregroundVisit||!splashVerifying)return;
                    if(interaction!=userInteraction){finishSplash(pkg,visit,attempt,SkipDiagnostics.Phase.USER_INPUT);return;}
                    if(page.isEmpty()&&origin.id==activityWindow&&!PopupAdRules.protectedActivity(activity))page=activity;
                    long readAt=SystemClock.elapsedRealtime();
                    if(readAt>=deadline()||origin.id!=activeWindow||!page.equals(activity)
                            ||!ready(visit)||!verificationAllowed(pkg,true)||splashMode()!=SplashMatch.NORMAL
                            ||recognition.mode(pkg)==RecognitionSettings.Mode.CAREFUL){
                        finishSplash(pkg,visit,attempt,SkipDiagnostics.Phase.REJECTED);return;
                    }
                    // Native refusal is exceptional. Drop only this window's cached tree,
                    // so a late overlay cannot be hidden by the earlier button snapshot.
                    if(Build.VERSION.SDK_INT>=33)service.clearCachedSubtree(root);
                    AccessibilityNodeInfo live=service.getRootInActiveWindow();
                    if(!matchesWindow(live,pkg,origin.id)||!origin.matchesDisplayOf(live)
                            ||origin.timer.expired(SystemClock.elapsedRealtime())){
                        finishSplash(pkg,visit,attempt,SkipDiagnostics.Phase.REJECTED);return;
                    }
                    // Use the live button for both the motion check and the exit decision.
                    // A real layout change still has to pass the original position check.
                    Rect display=screen(live);
                    List<AccessibilityNodeInfo> nodes=UiDriver.walkComplete(live);
                    int index=nodes.indexOf(target);
                    if(index<0){finishSplash(pkg,visit,attempt,SkipDiagnostics.Phase.REJECTED);return;}
                    AccessibilityNodeInfo button=nodes.get(index);
                    // A blocked accessibility read can span the whole layout
                    // transition. Never combine that root with a newer button.
                    // Yield to queued input, credit one slow read and start over
                    // inside the same one-second window used for a system slide.
                    long readMs=SystemClock.elapsedRealtime()-readAt;
                    if(expires==ordinaryDeadline&&readAt<ordinaryDeadline&&readMs>=2*WINDOW_RECHECK_MS){
                        expires+=Math.min(readMs,REFUSED_CLICK_MS);
                        confirmBy=0;
                        main.post(this);return;
                    }
                    if(movingSplash(live,button,display,nodes)){
                        confirmBy=0;
                        if(expires==ordinaryDeadline&&followsWindow(live,button,originalButton,display))waitForWindow();
                        main.postDelayed(this,WINDOW_RECHECK_MS);return;
                    }
                    AccessibilityNodeInfo confirmed=originalButton.equals(PlayerAd.bounds(button))&&display.contains(area)
                            ?unchangedExit(live,nodes,target,area,originalControls):null;
                    if(confirmed==null){finishSplash(pkg,visit,attempt,SkipDiagnostics.Phase.REJECTED);return;}
                    AccessibilityWindowInfo window=confirmed.getWindow();
                    List<AccessibilityWindowInfo> windows=touchWindows(window);
                    if(windows.isEmpty()){
                        waitForWindow();
                        main.postDelayed(this,WINDOW_RECHECK_MS);return;
                    }
                    GestureDescription tap=tapGesture(confirmed,area,window,windows);
                    // The first read after refusal can predate the window manager's
                    // update. Require two clear, aligned readings before a tap.
                    long now=SystemClock.elapsedRealtime();
                    if(tap!=null&&confirmBy==0&&now<expires){
                        // A button back in place on time gets one final read. This
                        // allowance never extends the deadline for finding it.
                        confirmBy=now+2*WINDOW_RECHECK_MS;
                        main.postDelayed(this,WINDOW_RECHECK_MS);return;
                    }
                    if(tap!=null&&confirmBy!=0&&now<deadline()&&sendTap(tap,confirmed,nodes,verify,
                            ()->finishSplash(pkg,visit,attempt,SkipDiagnostics.Phase.CANCELLED))){
                        sessions.accepted(visit);
                        note(SkipDiagnostics.Phase.SENT);
                    }else finishSplash(pkg,visit,attempt,SkipDiagnostics.Phase.REJECTED);
                }
            },100);
        }
    }
    // A sibling may intercept a touch even when the caption has not moved. Its
    // ancestors and the verified launch poster behind it are not overlays.
    private static Rect gestureArea(AccessibilityNodeInfo root,AccessibilityNodeInfo target,
                                    Rect display,List<AccessibilityNodeInfo> nodes){
        Rect area=PlayerAd.bounds(target);
        for(AccessibilityNodeInfo control:controlsAt(nodes,area)){
            if(control.equals(target))continue;
            AccessibilityNodeInfo parent=target.getParent();
            for(int depth=0;parent!=null&&!parent.equals(control)&&depth<40;depth++)parent=parent.getParent();
            if(!control.equals(parent))return AdSurface.posterTapArea(root,target,display,nodes);
            if(!safeActionLabel(control))return null;
        }
        return area;
    }
    // An overlay can appear outside the ad's own parent without changing the exit node.
    private static List<AccessibilityNodeInfo> controlsAt(List<AccessibilityNodeInfo> nodes,Rect area){
        List<AccessibilityNodeInfo> controls=new ArrayList<>();
        for(AccessibilityNodeInfo node:nodes){
            if(node.isVisibleToUser()&&node.isEnabled()&&(node.isClickable()||node.isLongClickable()||node.isScrollable())
                    &&PlayerAd.bounds(node).contains(area.centerX(),area.centerY()))controls.add(node);
        }
        return controls;
    }
    private AccessibilityNodeInfo unchangedExit(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,
                                               AccessibilityNodeInfo target,Rect area,
                                               List<AccessibilityNodeInfo> originalControls){
        SplashHit fresh=resolveExit(root,splashRulesNow(),null,nodes,false);
        if(fresh==null||fresh.rule!=null||fresh.usesGesture()||fresh.priority==SplashHit.LEARNED
                ||!target.equals(fresh.target)||!Objects.equals(target.getViewIdResourceName(),fresh.target.getViewIdResourceName())
                ||!originalControls.equals(controlsAt(nodes,area))
                ||!area.equals(AdSurface.retryArea(root,fresh.target,splashActivity(root),PlayerAd.bounds(root),nodes)))return null;
        return fresh.target;
    }
    private List<CustomSkipRule> applicablePopups(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes){
        List<CustomSkipRule> rows=popupRules();RuleScope.Window window=null;
        for(Iterator<CustomSkipRule> i=rows.iterator();i.hasNext();){CustomSkipRule rule=i.next();if(rule.scope==null)continue;
            if(window==null)window=new RuleScope.Window(root,nodes);
            if(!rule.scope.allows(activity,activityAge(),window))i.remove();
        }
        return rows;
    }
    private long popupDelay(AccessibilityNodeInfo root,long requested){
        // The dialog tree can arrive before Android publishes its display. Once
        // dismissed, its display cannot be read back to verify the return to the
        // host. Reuse the normal delayed action, which rechecks the live target.
        if(requested>=DIALOG_REGISTRATION_MS||activityWindow<0||root.getWindowId()==activityWindow)return requested;
        return displayId(root)==Display.INVALID_DISPLAY?DIALOG_REGISTRATION_MS:requested;
    }
    private boolean scanPopup(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect display,TimedAd.Evidence timer){
        if(PopupAdRules.protectedActivity(activity)||nodes.isEmpty()
                ||("com.tencent.qqlive".equals(foreground)&&PlayerAd.blockedPlayer(nodes)))return false;
        List<CustomSkipRule> available=applicablePopups(root,nodes);
        if(display.isEmpty())return false;
        PopupMatch hit=available.isEmpty()?null:PopupMatch.find(root,display,available,nodes,null,activityAge());
        if(hit==null&&catalogPopupAllowed()){
            PopupAdRules.Match catalog=popupAds.find(root,catalogPage(),display,activityAge(),nodes,this::catalogRuleAvailable);
            if(catalog!=null){
                sessions.candidate(foregroundVisit,SystemClock.elapsedRealtime());
                missedCapture.note(foreground,MissedAdCapture.Mode.POPUP,SkipDiagnostics.Phase.TARGET_FOUND);
                popupVerifying=true;
                long visit=foregroundVisit, interaction=userInteraction;
                int window=root.getWindowId();
                String host=activity;
                main.postDelayed(()->finishCatalogPopup(visit,interaction,window,host,catalog),
                        popupDelay(root,catalog.rule.pageDown()?100:32));
                return true;
            }
        }
        if(hit==null&&defaultPopupAllowed()&&store.swipeAdsEnabled()&&popupAds.swipeAllowed(foreground)
                &&scanSwipe(root,nodes,display))return true;
        if(hit==null&&genericPopupAllowed()){
            long now=SystemClock.elapsedRealtime();
            AccessibilityNodeInfo previous=popupAd.previousExit(root,now);
            if(now<nextGenericProbe&&previous==null){
                popupPending=true;
                popupDue=nextGenericProbe;
            }else{
                nextGenericProbe=now+(timer==null?650:240);
                PopupMatch ad=PopupMatch.findUsingApp(root,activity,display,nodes,timer);
                if(ad==null&&previous!=null)ad=PopupMatch.afterCountdown(root,display,nodes,previous);
                if(ad!=null&&recognition.mode(foreground)==RecognitionSettings.Mode.CAREFUL
                        &&(ad.touch||!explicitAd(ad.rule.label)))ad=null;
                if(ad!=null){
                    sessions.candidate(foregroundVisit,now);
                    missedCapture.note(foreground,MissedAdCapture.Mode.POPUP,SkipDiagnostics.Phase.TARGET_FOUND);
                    popupVerifying=true;
                    long visit=foregroundVisit, interaction=userInteraction;
                    int window=root.getWindowId();
                    String host=activity;
                    PopupMatch selected=ad;
                    main.postDelayed(()->finishGenericPopup(visit,interaction,window,host,selected),
                            popupDelay(root,ad.touch?145:32));
                    return true;
                }
                if(recognition.mode(foreground)!=RecognitionSettings.Mode.CAREFUL&&beginAdMenu(root,nodes,display))return true;
                if(quiet.any()&&!attemptedReminders.contains(activeWindow)){
                    PopupMatch prompt=quiet.find(root,nodes,display);
                    if(prompt!=null){
                        long visit=foregroundVisit,input=userInteraction;
                        int window=activeWindow;
                        popupVerifying=true;
                        main.postDelayed(()->dismissReminder(visit,input,window,prompt),130);
                        return true;
                    }
                }
            }
        }
        if(hit==null||attemptedPopups.contains(hit.rule))return false;
        if(hit.rule.times==0){
            popupStep++;
            popupPending=true;
            schedule();
            return true;
        }
        int window=root.getWindowId();
        sessions.candidate(foregroundVisit,SystemClock.elapsedRealtime());
        // A dialog can publish its title and “later” button before its privacy
        // message. Recheck the live window after layout for ambiguous actions.
        long delay=popupDelay(root,hit.rule.delayMs);
        if(hit.target==null||!explicitAd(UiDriver.text(hit.target)))
            delay=Math.max(delay,POPUP_BODY_SETTLE_MS);
        if(delay>0){
            popupVerifying=true;
            long visit=foregroundVisit;
            long interaction=userInteraction;
            main.postDelayed(()->finishDelayedPopup(visit,interaction,window,hit),delay);
        }else clickPopup(hit,window);
        return true;
    }
    private AccessibilityNodeInfo menuTrigger(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect screen){
        if(BiliAd.owns(root))return store.allowBiliFeedback()?BiliAd.entry(root,activity,nodes,screen):null;
        if(AdMenuEntry.COOLAPK.equals(foreground))
            return store.allowCoolapkFeedback()?AdMenuEntry.coolapkEntry(root,nodes,screen,activity):null;
        return AdMenuEntry.find(root,nodes,screen,store.allowAdDislike()&&AdMenuEntry.weiboPage(activity));
    }
    private boolean beginAdMenu(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect display){
        AccessibilityNodeInfo trigger=menuTrigger(root,nodes,display);
        if(trigger==null||!ready(foregroundVisit)||menuVisit==foregroundVisit&&trigger.equals(lastMenuTrigger))return false;
        String host=activity,pkg=foreground;long visit=foregroundVisit,input=userInteraction;
        ConfirmationWindow origin=new ConfirmationWindow(root,activityWindow,activity);
        menuVisit=visit;lastMenuTrigger=trigger;popupVerifying=true;
        // Do not count the entry click. Re-read both windows; the advertiser may open a different menu.
        main.postDelayed(()->{
            if(visit!=foregroundVisit)return;
            AccessibilityNodeInfo latest=service.getRootInActiveWindow();
            long started=SystemClock.uptimeMillis();
            if(input!=userInteraction||!ready(visit)||!store.popupEnabled()||!defaultPopupAllowed()
                    ||!host.equals(activity)||!matchesWindow(latest,pkg,origin.id)
                    ||!trigger.equals(menuTrigger(latest,UiDriver.walkComplete(latest),display))
                    ||!trigger.performAction(AccessibilityNodeInfo.ACTION_CLICK)){popupVerifying=false;schedule();return;}
            registerClick(new ClickEcho(trigger,started,"",ClickKind.MENU));
            awaitMenu(visit,input,host,pkg,origin,trigger,SystemClock.elapsedRealtime()+2400);
        },130);
        return true;
    }
    private void awaitMenu(long visit,long input,String host,String pkg,ConfirmationWindow origin,
                           AccessibilityNodeInfo trigger,long until){
        main.postDelayed(()->{
            if(visit!=foregroundVisit)return;
            if(!store.popupEnabled()||!ready(visit)||input!=userInteraction||!host.equals(activity)||!defaultPopupAllowed()){
                popupVerifying=false;schedule();return;
            }
            AccessibilityNodeInfo root=service.getRootInActiveWindow();
            if(matchesWindow(root,pkg,activeWindow)&&origin.matchesDisplayOf(root)){
                List<AccessibilityNodeInfo> nodes=UiDriver.walkComplete(root);
                AdSurface.Exit exit=AdSurface.menuExit(root,nodes,screen(root));
                if(exit==null&&store.allowBiliFeedback()&&BiliAd.PKG.equals(pkg))exit=BiliAd.feedback(root,host,nodes,screen(root));
                if(exit==null&&store.allowAdDislike()&&"com.sina.weibo".equals(pkg))exit=AdMenuEntry.dislike(root,nodes,screen(root),host);
                if(exit==null&&AdMenuEntry.COOLAPK.equals(pkg)&&store.allowCoolapkFeedback())
                    exit=AdMenuEntry.coolapkFeedback(root,nodes,screen(root),host);
                if(exit!=null){
                    String clickLabel=uniqueClickLabel(root,exit.button);
                    long at=SystemClock.uptimeMillis();
                    sessions.attempt(visit,SystemClock.elapsedRealtime());
                    if(exit.button.performAction(AccessibilityNodeInfo.ACTION_CLICK)){
                        sessions.accepted(visit);
                        registerClick(new ClickEcho(exit.button,at,clickLabel,ClickKind.MENU));nextPopupClick=SystemClock.elapsedRealtime()+POPUP_COOLDOWN_MS;
                        confirmAdMenu(visit,input,host,pkg,origin,trigger,exit.button,0);return;
                    }
                }
            }
            if(SystemClock.elapsedRealtime()<until){awaitMenu(visit,input,host,pkg,origin,trigger,until);return;}
            popupVerifying=false;schedule();
        },120);
    }
    private void confirmAdMenu(long visit,long input,String host,String pkg,ConfirmationWindow origin,
                               AccessibilityNodeInfo trigger,AccessibilityNodeInfo exit,int attempt){
        main.postDelayed(()->{
            if(visit!=foregroundVisit)return;
            AccessibilityNodeInfo root=service.getRootInActiveWindow();
            boolean same=input==userInteraction&&verificationAllowed(pkg,false)&&pendingWindow==null
                    &&host.equals(activity)&&matchesWindow(root,pkg,origin.id)&&origin.matchesDisplayOf(root);
            List<AccessibilityNodeInfo> nodes=same?UiDriver.walkComplete(root):Collections.emptyList();
            // The host can recycle the same view object for a content row. Verify actual
            // ad/menu semantics as well as host identity instead of treating a reused node ID as an ad.
            boolean confirmed=!nodes.isEmpty()&&menuTrigger(root,nodes,screen(root))==null
                    &&AdSurface.menuExit(root,nodes,screen(root))==null&&!visibleNode(nodes,exit);
            if(!confirmed&&input==userInteraction&&attempt<2){confirmAdMenu(visit,input,host,pkg,origin,trigger,exit,attempt+1);return;}
            if(confirmed)lastMenuTrigger=null;
            sessions.finish(visit,SystemClock.elapsedRealtime(),confirmed,null);
            recordPopup(pkg,visit,confirmed);finishPopupVerification();
        },attempt==0?320:430);
    }
    private void finishCatalogPopup(long visit,long interaction,int window,String host,PopupAdRules.Match expected){
        if(visit!=foregroundVisit)return;
        popupVerifying=false;
        if(store.popupEnabled()&&ready(visit)&&host.equals(activity)&&!PopupAdRules.protectedActivity(activity)&&interaction==userInteraction&&catalogPopupAllowed()){
            AccessibilityNodeInfo root=service.getRootInActiveWindow();
            if(belongsTo(root,foreground)&&root.getWindowId()==window){
                PopupAdRules.Match current=popupAds.find(root,catalogPage(),screen(root),activityAge(),
                        UiDriver.walkComplete(root),this::catalogRuleAvailable);
                if(current!=null&&current.rule==expected.rule&&current.target.equals(expected.target)
                        &&current.anchor.equals(expected.anchor)&&(!current.rule.pageDown()||window==activityWindow)){
                    if(current.rule.pageDown())pageDown(root,current.target);
                    else clickObservedPopup(current.target,current.rule);
                    return;
                }
            }
        }
        schedule();
    }
    private boolean scanSwipe(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect display){
        long now=SystemClock.elapsedRealtime();
        boolean visualAllowed=recognition.swipeAllowed(foreground);
        if(lastPageDownVisit==foregroundVisit){
            // An un-attributable scroll can interrupt verification. A later
            // clean episode re-arms the visit, without counting an automatic skip.
            if(lastPager!=null&&ShortDramaAd.resumed(lastPager,display,nodes)){
                lastPager=null;lastPageDownVisit=-1;
            }
            return false;
        }
        if(now<stableLayoutUntil&&visualAllowed){
            // The rotation animation may emit the only ad event before any
            // usable coordinates exist. Re-read even on popup-only installs.
            popupPending=true;
            popupDue=nextPopupProbe;
        }
        SwipeAd.Frame frame=SwipeAd.inspect(root,nodes,display,swipeWatch.active()||visualAllowed);
        if(frame==null){
            swipeWatch.clear();
            resetPainted();
            if(lastAdvanced!=null&&SwipeAd.playback(root,nodes))lastAdvanced=null;
            if(now<stableLayoutUntil&&SwipeAd.hasCue(nodes)){
                popupPending=true;
                popupDue=nextPopupProbe;
            }
            return false;
        }
        if(lastAdvanced!=null){
            if(lastAdvanced.sameCard(frame))return false;
            if(frame.seconds<1&&lastAdvanced.offer.equals(frame.offer))return false;
            lastAdvanced=null;
        }
        if(frame.seconds==SwipeAd.ABSENT&&!swipeWatch.active()&&visualAllowed)
            return scanPainted(root,nodes,display,frame,now);
        resetPainted();
        if(!swipeWatch.update(frame,now)){
            if(!swipeWatch.observing(now))return false;
            sessions.observed(foregroundVisit,now,-1);
            missedCapture.note(foreground,MissedAdCapture.Mode.POPUP,SkipDiagnostics.Phase.COUNTDOWN_LOCKED);
            popupPending=true;
            nextPopupProbe=now+swipeWatch.interval(now);
            popupDue=nextPopupProbe;
            schedule();return true;
        }
        if(frame.action==0&&recognition.mode(foreground)==RecognitionSettings.Mode.CAREFUL)return false;
        popupVerifying=true;
        long visit=foregroundVisit,input=userInteraction;
        String host=activity;
        sessions.candidate(visit,now);
        main.postDelayed(()->finishSwipe(visit,input,host,frame,null),85);
        return true;
    }
    private void resetPainted(){
        paintedCard=null;paintedBox=null;
    }
    private boolean scanPainted(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect display,SwipeAd.Frame frame,long now){
        Rect region=SwipeAd.captionBox(frame,nodes);
        if(region==null){resetPainted();return false;}
        if(!frame.sameExit(paintedCard)||!region.equals(paintedBox)){
            paintedCard=frame;paintedBox=region;paintedWatch.start(now);
        }
        if(!paintedWatch.active(now))return false;
        long visit=foregroundVisit,input=userInteraction;
        String host=activity;
        visual.readSwipe(root,display,region,result->{
            long at=SystemClock.elapsedRealtime();
            if(!frame.sameExit(paintedCard)||!region.equals(paintedBox)||input!=userInteraction
                    ||!ready(visit)||popupVerifying||splashVerifying||splashWaiting||!host.equals(activity))return;
            if(paintedWatch.update(result,at)){
                sessions.candidate(visit,at);
                finishSwipe(visit,input,host,frame,region);
            }
        });
        popupPending=true;popupDue=nextPopupProbe=now+paintedWatch.interval();
        schedule();return true;
    }
    private void finishSwipe(long visit,long input,String host,SwipeAd.Frame expected,Rect painted){
        if(closed||visit!=foregroundVisit)return;
        popupVerifying=false;
        if(input!=userInteraction||activeWindow!=expected.window||!ready(visit)||!activity.equals(host)
                ||!store.popupEnabled()||!store.swipeAdsEnabled()||!defaultPopupAllowed()
                ||!rulePacks.state().popupRules.swipeAllowed(foreground)){
            swipeWatch.clear();schedule();return;
        }
        AccessibilityNodeInfo root=service.getRootInActiveWindow();
        if(!matchesWindow(root,foreground,expected.window)){schedule();return;}
        List<AccessibilityNodeInfo> nodes=UiDriver.walkComplete(root);
        Rect screen=screen(root);
        SwipeAd.Frame current=SwipeAd.inspect(root,nodes,screen,expected.seconds==SwipeAd.ABSENT);
        if(!expected.sameExit(current)||(painted==null?!swipeWatch.update(current,SystemClock.elapsedRealtime()):
                !recognition.swipeAllowed(foreground)||!painted.equals(SwipeAd.captionBox(current,nodes)))){
            finishPopupVerification();return;
        }
        GestureDescription gesture=null;
        if(current.action==0){
            if(recognition.mode(foreground)==RecognitionSettings.Mode.CAREFUL
                    ||(gesture=swipeGesture(root,current,nodes))==null){schedule();return;}
        }
        swipeWatch.clear();
        resetPainted();
        lastAdvanced=current;
        String pkg=foreground;
        long now=SystemClock.elapsedRealtime();
        nextPopupClick=now+POPUP_COOLDOWN_MS;
        sessions.attempt(visit,now);
        popupVerifying=true;
        // A successful dispatch is not evidence of a page change. In particular
        // never follow a slow native response with a second swipe.
        Runnable confirm=()->main.postDelayed(()->verifySwipe(visit,input,host,pkg,current,0),300);
        Runnable failed=()->{
            if(visit!=foregroundVisit||closed)return;
            sessions.finish(visit,SystemClock.elapsedRealtime(),false,AdSessions.Metric.ACTION_FAILED);
            recordPopup(pkg,visit,false);finishPopupVerification();
        };
        if(current.action!=0){
            if(!current.pager.performAction(current.action)){failed.run();return;}
            confirm.run();
        }else if(!sendGesture(gesture,confirm,failed)){failed.run();return;}
        sessions.accepted(visit);
    }
    private GestureDescription swipeGesture(AccessibilityNodeInfo root,SwipeAd.Frame ad,List<AccessibilityNodeInfo> nodes){
        AccessibilityWindowInfo window=root.getWindow();
        if(window==null||window.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION||!window.isActive()
                ||!window.isFocused()||window.getId()!=ad.window||displayId(root)!=Display.DEFAULT_DISPLAY)return null;
        List<AccessibilityWindowInfo> windows=service.getWindows();
        List<Rect> overlays=new ArrayList<>();
        boolean listed=false;
        if(windows==null)return null;
        for(AccessibilityWindowInfo other:windows){
            if(other.getId()==ad.window){listed=true;continue;}
            if(other.getLayer()<window.getLayer())continue;
            Rect bounds=new Rect();other.getBoundsInScreen(bounds);
            overlays.add(bounds);
        }
        if(!listed)return null;
        Rect lane=SwipeAd.lane(ad,nodes,overlays);
        if(lane==null)return null;
        int x=lane.centerX(),start=lane.bottom,end=lane.top;
        if(!containsPoint(window,x,start)||!containsPoint(window,x,end))return null;
        Path path=new Path();path.moveTo(x,start);path.lineTo(x,end);
        return new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(path,0,215)).build();
    }
    private void verifySwipe(long visit,long input,String host,String pkg,SwipeAd.Frame original,int probe){
        if(visit!=foregroundVisit||closed)return;
        boolean eligible=userInteraction==input&&host.equals(activity)&&activeWindow==original.window
                &&verificationAllowed(pkg,false)&&store.swipeAdsEnabled();
        AccessibilityNodeInfo root=eligible&&pendingWindow==null?service.getRootInActiveWindow():null;
        boolean confirmed=false;
        if(matchesWindow(root,pkg,original.window)&&PlayerAd.bounds(root).equals(original.area)){
            List<AccessibilityNodeInfo> nodes=UiDriver.walkComplete(root);
            SwipeAd.Frame next=SwipeAd.inspect(root,nodes,screen(root));
            boolean another=next!=null&&!next.sameCard(original)&&next.seconds>0&&!next.offer.equals(original.offer);
            confirmed=another||SwipeAd.playback(root,nodes);
            if(confirmed)lastAdvanced=null;
        }
        if(!confirmed&&eligible&&probe<3){
            main.postDelayed(()->verifySwipe(visit,input,host,pkg,original,probe+1),probe==0?340:540);
            return;
        }
        sessions.finish(visit,SystemClock.elapsedRealtime(),confirmed,null);
        recordPopup(pkg,visit,confirmed,true);finishPopupVerification();
    }
    private void pageDown(AccessibilityNodeInfo root,AccessibilityNodeInfo pager){
        long visit=foregroundVisit,interaction=userInteraction;
        String pkg=foreground;
        ConfirmationWindow origin=new ConfirmationWindow(root,activityWindow,activity);
        lastPageDownVisit=visit;
        lastPager=pager;
        sessions.attempt(visit,SystemClock.elapsedRealtime());
        nextPopupClick=SystemClock.elapsedRealtime()+POPUP_COOLDOWN_MS;
        if(!pager.performAction(ShortDramaAd.PAGE_DOWN)){
            sessions.finish(visit,SystemClock.elapsedRealtime(),false,AdSessions.Metric.ACTION_FAILED);
            recordPopup(pkg,visit,false);
            schedule();
            return;
        }
        popupVerifying=true;
        sessions.accepted(visit);
        main.postDelayed(()->verifyPlayback(visit,interaction,pkg,origin,pager,0),350);
    }
    private void verifyPlayback(long visit,long input,String pkg,ConfirmationWindow origin,
                                AccessibilityNodeInfo pager,int probe){
        if(closed)return;
        boolean sameVisit=visit==foregroundVisit&&pkg.equals(foreground);
        boolean eligible=sameVisit&&input==userInteraction&&!screenLocked()&&store.popupEnabled()&&store.swipeAdsEnabled()
                &&!store.isSkipExcluded(CustomSkipRule.POPUP,pkg)&&!excluded(pkg)
                &&activityWindow==origin.id&&activeWindow==origin.id&&activity.equals(origin.hostActivity);
        AccessibilityNodeInfo root=eligible&&pendingWindow==null?service.getRootInActiveWindow():null;
        boolean resumed=matchesWindow(root,pkg,origin.id)&&origin.matchesDisplayOf(root)
                &&ShortDramaAd.resumed(pager,screen(root),UiDriver.walkComplete(root));
        if(!resumed&&eligible&&probe<3){
            main.postDelayed(()->verifyPlayback(visit,input,pkg,origin,pager,probe+1),probe==0?500:650);
            return;
        }
        if(sameVisit){
            if(resumed){lastPageDownVisit=-1;lastPager=null;}
            sessions.finish(visit,SystemClock.elapsedRealtime(),resumed,null);
            finishPopupVerification();
        }
        recordPopup(pkg,visit,resumed,true);
    }
    private void finishGenericPopup(long visit,long interaction,int window,String host,PopupMatch expected){
        if(visit!=foregroundVisit)return;
        popupVerifying=false;
        if(store.popupEnabled()&&ready(visit)&&host.equals(activity)&&!PopupAdRules.protectedActivity(activity)&&interaction==userInteraction&&genericPopupAllowed()){
            AccessibilityNodeInfo root=service.getRootInActiveWindow();
            if(belongsTo(root,foreground)&&root.getWindowId()==window){
                List<AccessibilityNodeInfo> nodes=UiDriver.walkComplete(root);
                Rect display=screen(root);
                PopupMatch current=PopupMatch.findUsingApp(root,activity,display,nodes);
                if(current==null)current=PopupMatch.afterCountdown(root,display,nodes,
                        popupAd.previousExit(root,SystemClock.elapsedRealtime()));
                if(current!=null&&current.touch==expected.touch&&expected.target.equals(current.target)&&expected.rule.context.equals(current.rule.context)){
                    clickObservedPopup(current.target,null,current.touch);
                    return;
                }
            }
        }
        schedule();
    }
    private void dismissReminder(long visit,long input,int window,PopupMatch expected){
        if(visit!=foregroundVisit)return;
        popupVerifying=false;
        if(!ready(visit)||input!=userInteraction||!store.popupEnabled()||!defaultPopupAllowed()
                ||window!=activeWindow||!quiet.any()){schedule();return;}
        AccessibilityNodeInfo root=service.getRootInActiveWindow();
        if(!matchesWindow(root,foreground,window)){schedule();return;}
        PopupMatch current=quiet.find(root,UiDriver.walkComplete(root),screen(root));
        if(current!=null&&expected.target.equals(current.target)&&expected.rule.label.equals(current.rule.label)
                &&expected.rule.context.equals(current.rule.context)){
            nextPopupClick=SystemClock.elapsedRealtime()+POPUP_COOLDOWN_MS;
            attemptedReminders.add(window);
            if(current.target.performAction(AccessibilityNodeInfo.ACTION_CLICK)){
                rememberClick(current.target);
                main.postDelayed(()->{
                    if(visit!=foregroundVisit||input!=userInteraction||!ready(visit))return;
                    AccessibilityNodeInfo now=service.getRootInActiveWindow();
                    if(!belongsTo(now,foreground))return;
                    List<AccessibilityNodeInfo> latest=UiDriver.walkComplete(now);
                    if(!latest.isEmpty()&&!PopupMatch.promptVisible(latest,current.rule)&&!visibleNode(latest,current.target)){
                        attemptedReminders.remove(window);
                        queueWindowContent(store.mediaAssistEnabled());schedule();
                    }
                },350);
            }
        }
        schedule();
    }
    private void finishDelayedPopup(long visit,long interaction,int window,PopupMatch expected){
        if(visit!=foregroundVisit)return;
        popupVerifying=false;
        if(interaction!=userInteraction){schedule();return;}
        clickPopup(expected,window);
    }
    private boolean ready(long visit){return ready(visit,false);}
    private boolean ready(long visit,boolean nativeSplash){
        return !closed&&!service.busy&&pendingWindow==null&&!excluded(foreground)
                &&gesturesInFlight==0&&automationAllowed()&&SystemClock.elapsedRealtime()>=pauseUntil
                &&(!PopupAdRules.protectedActivity(activity)
                    ||nativeSplash&&activityWindow==activeWindow&&AdSurface.sdkOnly(foreground,activity))
                &&visit==foregroundVisit&&!screenLocked()&&PermissionAccess.stillSelected(service);
    }
    private Rect screen(AccessibilityNodeInfo node){
        DisplayManager manager=service.getSystemService(DisplayManager.class);
        AccessibilityWindowInfo window=Build.VERSION.SDK_INT>=30?node.getWindow():null;
        int id=Build.VERSION.SDK_INT>=30&&window!=null?window.getDisplayId():Display.DEFAULT_DISPLAY;
        // Node-based matching can still work on OEMs which omit window metadata.
        Display display=manager==null?null:manager.getDisplay(id==Display.INVALID_DISPLAY?Display.DEFAULT_DISPLAY:id);
        if(display==null)return new Rect();
        android.graphics.Point size=new android.graphics.Point();
        display.getRealSize(size);
        Rect displayBounds=new Rect(0,0,size.x,size.y);
        if(id==Display.DEFAULT_DISPLAY&&window!=null)alignRotation(displayBounds,node,window);
        return displayBounds;
    }
    // After a service restart, Display can retain the previous orientation.
    // Only correct an exact transpose, backed by both the foreground window
    // and its root. A cropped, floating or split window is never the screen.
    static void alignRotation(Rect display,AccessibilityNodeInfo root,AccessibilityWindowInfo window){
        if(Build.VERSION.SDK_INT<30)return;
        Rect bounds=PlayerAd.bounds(root);
        if(bounds.left!=0||bounds.top!=0||bounds.width()!=display.height()||bounds.height()!=display.width()
                ||display.width()==display.height()||window.getId()!=root.getWindowId()
                ||window.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION
                ||!window.isActive()||!window.isFocused()||window.isInPictureInPictureMode())return;
        Rect visible=new Rect();
        window.getBoundsInScreen(visible);
        if(bounds.equals(visible))display.set(bounds);
    }
    private static int displayId(AccessibilityNodeInfo node){
        if(Build.VERSION.SDK_INT<30)return Display.DEFAULT_DISPLAY;
        AccessibilityWindowInfo window=node.getWindow();
        return window==null?Display.INVALID_DISPLAY:window.getDisplayId();
    }
    private final class ConfirmationWindow {
        final int id;
        private final int display;
        private final int hostWindow;
        private int returnedAfterTap=-1;
        private final String hostActivity;
        private TimedAd.ExitTiming timer;
        void observeTimer(AccessibilityNodeInfo root,AccessibilityNodeInfo target,List<AccessibilityNodeInfo> verifiedNodes){
            Rect bounds=new Rect();root.getBoundsInScreen(bounds);
            TimedAd.Evidence before=TimedAd.inspect(root,verifiedNodes,bounds);
            timer=new TimedAd.ExitTiming(before,target,SystemClock.elapsedRealtime());
            if(target!=null && (TimedAd.seconds(target.getText())>=0||TimedAd.seconds(target.getContentDescription())>=0
                    ||TimedAd.fullPageExit(root,target,bounds,before)))sessions.linkExitTimer(foregroundVisit,timer.earliestEnd);
        }
        boolean ambiguousEnd(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes){
            return timer!=null&&(timer.expired(SystemClock.elapsedRealtime())||timer.stillPresent(root,nodes));
        }

        ConfirmationWindow(AccessibilityNodeInfo root){
            this(root,-1,"");
        }

        ConfirmationWindow(AccessibilityNodeInfo root,int hostWindow,String hostActivity){
            id=root.getWindowId();
            display=displayId(root);
            this.hostWindow=hostWindow;
            this.hostActivity=hostActivity;
        }

        boolean matchesDisplayOf(AccessibilityNodeInfo root){
            if(Build.VERSION.SDK_INT<30)return true;
            int current=displayId(root);
            if(display!=Display.INVALID_DISPLAY&&current!=Display.INVALID_DISPLAY)return display==current;
            return id>=0&&root.getWindowId()==id;
        }
    }
    private static boolean canReturnFrom(AccessibilityNodeInfo root,String pkg,int window){
        return window>=0&&matchesWindow(root,pkg,window)&&displayId(root)==Display.DEFAULT_DISPLAY;
    }
    private boolean returnedToPopupHost(AccessibilityNodeInfo root,String pkg,ConfirmationWindow origin){
        int host=origin.returnedAfterTap>=0?origin.returnedAfterTap:origin.hostWindow;
        return returnedToPopupHost(root,pkg,origin,host);
    }
    private boolean returnedToPopupHost(AccessibilityNodeInfo root,String pkg,ConfirmationWindow origin,int host){
        // Older Android releases can restore the host without emitting a window change.
        return origin.id>=0&&activeWindow==origin.id&&host>=0&&host!=origin.id
                &&activityWindow==origin.hostWindow&&activity.equals(origin.hostActivity)
                &&matchesWindow(root,pkg,host);
    }
    private void clickPopup(PopupMatch expected,int window){
        long visit=foregroundVisit;
        if(!store.popupEnabled()||!ready(visit)){schedule();return;}
        AccessibilityNodeInfo root=service.getRootInActiveWindow();
        if(!matchesWindow(root,foreground,window)){schedule();return;}
        List<AccessibilityNodeInfo> visible=UiDriver.walkComplete(root);
        PopupMatch hit=PopupMatch.find(root,screen(root),applicablePopups(root,visible),visible,null,activityAge());
        if(hit==null||hit.rule!=expected.rule||!Objects.equals(hit.target,expected.target)){schedule();return;}
        attemptedPopups.add(hit.rule);
        nextPopupClick=SystemClock.elapsedRealtime()+POPUP_COOLDOWN_MS;
        String pkg=foreground;
        long interaction=userInteraction;
        ConfirmationWindow origin=new ConfirmationWindow(root,activityWindow,activity);
        Runnable verify=()->main.postDelayed(()->verifyPopup(pkg,visit,interaction,hit,origin,false),350);
        origin.observeTimer(root,hit.target,visible);
        boolean sent;
        sessions.attempt(visit,SystemClock.elapsedRealtime());
        if(hit.rule.backsOut()){
            sent=canReturnFrom(root,pkg,window)
                    &&service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
        }else if(hit.rule.gesture){
            GestureDescription gesture=hit.target.getWindowId()==window?tapGesture(hit.target):null;
            sent=gesture!=null&&sendTap(gesture,hit.target,visible,verify,()->{
                if(visit==foregroundVisit&&pkg.equals(foreground))finishPopupVerification();
                recordPopup(pkg,visit,false);
            });
            if(sent){used(hit.rule);sessions.accepted(visit);popupVerifying=true;return;}
        }else{
            // A dialog can disappear before Android delivers its click event.
            // Capture the identity while the target still exists in the verified tree.
            String caption=uniqueClickLabel(visible,hit.target);
            long started=SystemClock.uptimeMillis();
            sent=hit.target.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            if(sent)registerClick(new ClickEcho(hit.target,started,caption,ClickKind.RULE_ACTION));
        }
        if(!sent){sessions.finish(visit,SystemClock.elapsedRealtime(),false,AdSessions.Metric.ACTION_FAILED);recordPopup(pkg,visit,false);schedule();return;}
        used(hit.rule);
        sessions.accepted(visit);
        popupVerifying=true;
        verify.run();
    }
    private void clickObservedPopup(AccessibilityNodeInfo target,PopupAdRules.Rule rule){
        clickObservedPopup(target,rule,false);
    }
    private void clickObservedPopup(AccessibilityNodeInfo target,PopupAdRules.Rule rule,boolean touch){
        if(!ready(foregroundVisit)){schedule();return;}
        AccessibilityNodeInfo root=service.getRootInActiveWindow();
        if(!matchesWindow(root,foreground,target.getWindowId())){schedule();return;}
        ConfirmationWindow origin=new ConfirmationWindow(root,activityWindow,activity);
        if(rule==null){
            genericUnconfirmedWindows.add(origin.id);
        }else {
            catalogAttempts.merge(rule, 1, Integer::sum);
            catalogUnconfirmed.add(rule);
        }
        nextPopupClick=SystemClock.elapsedRealtime()+POPUP_COOLDOWN_MS;
        String pkg=foreground;
        long visit=foregroundVisit;
        long interaction=userInteraction;
        List<AccessibilityNodeInfo> verifiedNodes=UiDriver.walkComplete(root);
        origin.observeTimer(root,target,verifiedNodes);
        if(touch){
            GestureDescription gesture=tapGesture(target);
            if(gesture==null){recordPopup(pkg,visit,false);schedule();return;}
            popupVerifying=true;
            sessions.attempt(visit,SystemClock.elapsedRealtime());
            boolean sent=sendTap(gesture,target,verifiedNodes,()->main.postDelayed(()->verifyObservedPopup(pkg,visit,interaction,target,rule,origin,false),350),
                    ()->{if(visit==foregroundVisit)finishPopupVerification();recordPopup(pkg,visit,false);});
            if(!sent){sessions.finish(visit,SystemClock.elapsedRealtime(),false,AdSessions.Metric.ACTION_FAILED);finishPopupVerification();recordPopup(pkg,visit,false);}
            else sessions.accepted(visit);
            return;
        }
        String uniqueLabel=uniqueClickLabel(verifiedNodes,target);
        long started=SystemClock.uptimeMillis();
        sessions.attempt(visit,SystemClock.elapsedRealtime());
        if(!target.performAction(AccessibilityNodeInfo.ACTION_CLICK)){
            missedCapture.note(pkg,MissedAdCapture.Mode.POPUP,SkipDiagnostics.Phase.REJECTED);
            sessions.finish(visit,SystemClock.elapsedRealtime(),false,AdSessions.Metric.ACTION_FAILED);
            recordPopup(pkg,visit,false);
            schedule();
            return;
        }
        rememberClick(target,started,uniqueLabel);
        sessions.accepted(visit);
        missedCapture.note(pkg,MissedAdCapture.Mode.POPUP,SkipDiagnostics.Phase.SENT);
        popupVerifying=true;
        main.postDelayed(()->verifyObservedPopup(pkg,visit,interaction,target,rule,origin,false),350);
    }
    private static String uniqueClickLabel(AccessibilityNodeInfo root,AccessibilityNodeInfo target){
        return uniqueClickLabel(UiDriver.walkComplete(root),target);
    }
    private static String uniqueClickLabel(List<AccessibilityNodeInfo> nodes,AccessibilityNodeInfo target){
        String expected=UiDriver.text(target);
        if(target.getWindowId()<0||target.getClassName()==null||expected.isEmpty())return "";
        return unambiguousTarget(nodes,target,expected,false)?expected:"";
    }
    private static boolean unambiguousTarget(List<AccessibilityNodeInfo> nodes,AccessibilityNodeInfo target,
                                             String expected,boolean allowDismissed){
        boolean found=false;
        for(AccessibilityNodeInfo node:nodes){
            if(!node.isVisibleToUser()||node.getWindowId()!=target.getWindowId()
                    ||!TextUtils.equals(node.getPackageName(),target.getPackageName())
                    ||!TextUtils.equals(node.getClassName(),target.getClassName())
                    ||(!expected.equals(label(node.getText()))&&!expected.equals(label(node.getContentDescription()))))continue;
            if(found||!target.equals(node)||!TextUtils.equals(target.getViewIdResourceName(),node.getViewIdResourceName()))return false;
            found=true;
        }
        return found||allowDismissed;
    }
    private void verifyObservedPopup(String pkg,long visit,long interaction,AccessibilityNodeInfo target,
                                     PopupAdRules.Rule rule,ConfirmationWindow origin,boolean retried){
        if(closed)return;
        long queryAt=SystemClock.uptimeMillis();
        AccessibilityNodeInfo root=service.getRootInActiveWindow();
        boolean sameVisit=visit==foregroundVisit&&pkg.equals(foreground);
        boolean uninterrupted=sameVisit&&interaction==userInteraction&&verificationAllowed(pkg,false);
        boolean returnedToHost=returnedToPopupHost(root,pkg,origin);
        boolean verifiedWindow=uninterrupted&&pendingWindow==null&&(matchesWindow(root,pkg,activeWindow)||returnedToHost)
                &&origin.matchesDisplayOf(root);
        List<AccessibilityNodeInfo> nodes=verifiedWindow?UiDriver.walkComplete(root):Collections.emptyList();
        boolean confirmed=!nodes.isEmpty()&&!visibleNode(nodes,target)&&!origin.ambiguousEnd(root,nodes)
                &&(rule==null||!popupAds.visible(root,catalogPage(),rule,nodes));
        if(!confirmed&&uninterrupted&&!retried){
            observeDialogStall(origin,target,queryAt,nodes);
            main.postDelayed(()->verifyObservedPopup(pkg,visit,interaction,target,rule,origin,true),500);
            return;
        }
        if(sameVisit){
            if(confirmed){
                if(returnedToHost)acceptWindow(pkg,"",root.getWindowId(),-1);
                if(rule==null)genericUnconfirmedWindows.remove(origin.id);
                else catalogUnconfirmed.remove(rule);
            }
            finishPopupVerification();
        }
        sessions.finish(visit,SystemClock.elapsedRealtime(),confirmed,verifiedWindow&&visibleNode(nodes,target)?AdSessions.Metric.STILL_VISIBLE:null);
        recordPopup(pkg,visit,confirmed);
    }
    private void finishPopupVerification(){
        popupVerifying=false;
        if(store.popupEnabled()){
            popupPending=true;
            popupDue=0;
            schedule();
        }
    }
    private GestureDescription tapGesture(AccessibilityNodeInfo target){
        Rect bounds=new Rect();
        target.getBoundsInScreen(bounds);
        return tapGesture(target,bounds);
    }
    private GestureDescription tapGesture(AccessibilityNodeInfo target,Rect bounds){
        AccessibilityWindowInfo window=target.getWindow();
        return tapGesture(target,bounds,window,touchWindows(window));
    }
    private List<AccessibilityWindowInfo> touchWindows(AccessibilityWindowInfo window){
        if(window==null)return Collections.emptyList();
        List<AccessibilityWindowInfo> windows=Build.VERSION.SDK_INT>=30
                ?service.getWindowsOnAllDisplays().get(window.getDisplayId()):service.getWindows();
        return windows==null?Collections.emptyList():windows;
    }
    private GestureDescription tapGesture(AccessibilityNodeInfo target,Rect bounds,
                                          AccessibilityWindowInfo window,List<AccessibilityWindowInfo> windows){
        if(window==null||window.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION||!window.isActive()
                ||window.getId()!=target.getWindowId()||bounds.isEmpty()||!screen(target).contains(bounds))return null;
        int display=Build.VERSION.SDK_INT>=30?window.getDisplayId():Display.DEFAULT_DISPLAY;
        if(display==Display.INVALID_DISPLAY||!containsPoint(window,bounds.centerX(),bounds.centerY()))return null;
        boolean listed=false;
        for(AccessibilityWindowInfo other:windows){
            if(other.getId()==window.getId()){listed=true;continue;}
            if(other.getLayer()>=window.getLayer()&&containsPoint(other,bounds.centerX(),bounds.centerY()))return null;
        }
        if(!listed)return null;
        Path path=new Path();
        path.moveTo(bounds.exactCenterX(),bounds.exactCenterY());
        GestureDescription.Builder gesture=new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path,0,35));
        if(Build.VERSION.SDK_INT>=30)gesture.setDisplayId(display);
        return gesture.build();
    }
    private static boolean containsPoint(AccessibilityWindowInfo window,int x,int y){
        if(Build.VERSION.SDK_INT>=30){
            android.graphics.Region touchable=new android.graphics.Region();
            window.getRegionInScreen(touchable);
            return touchable.contains(x,y);
        }
        Rect bounds=new Rect();
        window.getBoundsInScreen(bounds);
        return bounds.contains(x,y);
    }
    private boolean sendTap(GestureDescription gesture,AccessibilityNodeInfo target,List<AccessibilityNodeInfo> nodes,
                            Runnable completed,Runnable cancelled){
        // Tapping a dismissing dialog can produce a source-less TYPE_VIEW_CLICKED
        // with action=0. Keep the unique label only for the pending echo.
        String label=nodes.isEmpty()?"":uniqueClickLabel(nodes,target);
        ClickEcho echo=new ClickEcho(target,SystemClock.uptimeMillis(),label,ClickKind.TAP);
        registerClick(echo);
        if(!sendGesture(gesture,completed,()->{ownClicks.remove(echo);cancelled.run();})){
            ownClicks.remove(echo);
            return false;
        }
        return true;
    }
    private boolean sendGesture(GestureDescription gesture,Runnable completed,Runnable cancelled){
        if(gesturesInFlight!=0||!automationAllowed()||!PermissionAccess.stillSelected(service))return false;
        boolean sent=service.dispatchGesture(gesture,new AccessibilityService.GestureResultCallback(){
            @Override public void onCompleted(GestureDescription delivered){gesturesInFlight--;if(!closed)completed.run();}
            @Override public void onCancelled(GestureDescription interrupted){gesturesInFlight--;if(!closed)cancelled.run();}
        },main);
        if(sent)gesturesInFlight++;
        return sent;
    }
    // A stalled dialog can service our first read before posting the click from
    // ACTION_UP. Match that post only at the end of the observed stall and only
    // if the original host is back by the time Android delivers the event.
    private void observeDialogStall(ConfirmationWindow origin,AccessibilityNodeInfo target,long queryAt,
                                    List<AccessibilityNodeInfo> nodes){
        ClickEcho echo=ownClicks.peekLast();
        if(echo==null||echo.kind!=ClickKind.TAP||echo.label.isEmpty()||!echo.target.equals(target)
                ||origin.hostWindow<0||origin.hostWindow==origin.id||origin.id!=activeWindow
                ||queryAt-echo.started>OWN_CLICK_ECHO_MS)return;
        long now=SystemClock.uptimeMillis();
        if(now-queryAt<100||now-echo.started<OWN_CLICK_ECHO_MS-DIALOG_TAP_POST_MS
                ||!unambiguousTarget(nodes,target,echo.label,false))return;
        echo.dialogResponded=now;
        echo.stalledDialog=origin;
    }
    private void verifyPopup(String pkg,long visit,long interaction,PopupMatch hit,ConfirmationWindow origin,boolean retried){
        if(closed)return;
        CustomSkipRule rule=hit.rule;
        long queryAt=SystemClock.uptimeMillis();
        AccessibilityNodeInfo root=service.getRootInActiveWindow();
        boolean sameVisit=visit==foregroundVisit&&pkg.equals(foreground);
        boolean uninterrupted=sameVisit&&interaction==userInteraction&&verificationAllowed(pkg,false);
        boolean returnedToHost=returnedToPopupHost(root,pkg,origin);
        boolean verifiedWindow=uninterrupted&&pendingWindow==null&&(matchesWindow(root,pkg,activeWindow)||returnedToHost)
                &&origin.matchesDisplayOf(root);
        List<AccessibilityNodeInfo> nodes=verifiedWindow?UiDriver.walkComplete(root):Collections.emptyList();
        boolean confirmed=!nodes.isEmpty()&&!origin.ambiguousEnd(root,nodes)
                &&!PopupMatch.promptVisible(nodes,rule)&&(hit.target==null||!visibleNode(nodes,hit.target));
        if(!confirmed&&uninterrupted&&!retried){
            observeDialogStall(origin,hit.target,queryAt,nodes);
            main.postDelayed(()->verifyPopup(pkg,visit,interaction,hit,origin,true),500);
            return;
        }
        if(sameVisit){
            if(confirmed&&returnedToHost)acceptWindow(pkg,"",root.getWindowId(),-1);
            if(confirmed&&(customRules().contains(rule)||PopupMatch.APP_PRESETS.contains(rule))){
                attemptedPopups.remove(rule);
                int count=confirmedPopups.merge(rule,1,Integer::sum);
                if(rule.sequenceIndex==popupStep&&count>=rule.times)popupStep++;
            }
            finishPopupVerification();
        }
        sessions.finish(visit,SystemClock.elapsedRealtime(),confirmed,null);
        recordPopup(pkg,visit,confirmed);
    }
    private void recordPopup(String pkg,long visit,boolean confirmed){
        recordPopup(pkg,visit,confirmed,false);
    }
    private void recordPopup(String pkg,long visit,boolean confirmed,boolean swipe){
        if(confirmed){latestConfirmedAt=SystemClock.elapsedRealtime();latestConfirmedKind=swipe?"上滑广告":"应用内广告";}
        recentOutcome.observe(pkg,visit,false,confirmed?"上次已确认广告关闭。":"上次尝试退出，但没有确认广告已关闭。");
        try{store.recordPopup(pkg,confirmed,swipe);}catch(RuntimeException ignored){/* History failure never retries a screen click. */}
        missedCapture.note(pkg,MissedAdCapture.Mode.POPUP,
                confirmed?SkipDiagnostics.Phase.CONFIRMED:SkipDiagnostics.Phase.UNCONFIRMED);
        if(confirmed)showFeedback(pkg,swipe?"净屏 · 已上滑跳过广告":"净屏 · 弹窗已关闭");
    }
    private void verifySplash(String pkg,long visit,long interaction,SkipDiagnostics.Attempt attempt,
                              AccessibilityNodeInfo target,ConfirmationWindow origin,boolean retried){
        if(closed)return;
        AccessibilityNodeInfo root=service.getRootInActiveWindow();
        boolean sameVisit=visit==foregroundVisit&&pkg.equals(foreground);
        if(sameVisit&&!verificationAllowed(pkg,true)){finishSplash(pkg,visit,attempt,SkipDiagnostics.Phase.UNCONFIRMED);return;}
        if(sameVisit&&interaction!=userInteraction){finishSplash(pkg,visit,attempt,SkipDiagnostics.Phase.USER_INPUT);return;}
        boolean verifiedWindow=sameVisit&&pendingWindow==null&&matchesWindow(root,pkg,activeWindow)
                &&origin.matchesDisplayOf(root);
        List<AccessibilityNodeInfo> nodes=verifiedWindow?UiDriver.walkComplete(root):Collections.emptyList();
        boolean previousGone=verifiedWindow&&!visibleNode(nodes,target);
        if(previousGone){
            // Rebinding or moving an exit within the same ad can replace its node identity.
            SplashHit remaining=splashHit(root,rules,splashActivity(root),splashRulesNow(),launchAge(),null,nodes,splashMode());
            if(remaining!=null&&BiliAd.splash(root,splashActivity(root),remaining.target,screen(root))
                    &&BiliAd.PKG.equals(pkg)&&target.getViewIdResourceName()!=null
                    &&!Objects.equals(remaining.target.getViewIdResourceName(),target.getViewIdResourceName())){
                finishSplash(pkg,visit,attempt,SkipDiagnostics.Phase.NEXT_STAGE);return;
            }
            if(origin.timer!=null&&origin.timer.expired(SystemClock.elapsedRealtime())){
                finishSplash(pkg,visit,attempt,SkipDiagnostics.Phase.NATURAL_END_POSSIBLE);return;
            }
            if(remaining==null&&!origin.ambiguousEnd(root,nodes)){
                finishSplash(pkg,visit,attempt,SkipDiagnostics.Phase.CONFIRMED);return;
            }
            if(retried){finishSplash(pkg,visit,attempt,SkipDiagnostics.Phase.TARGET_STILL_VISIBLE);return;}
        }
        if(sameVisit&&!retried){main.postDelayed(()->verifySplash(pkg,visit,interaction,attempt,target,origin,true),500);return;}
        finishSplash(pkg,visit,attempt,verifiedWindow&&!nodes.isEmpty()?SkipDiagnostics.Phase.TARGET_STILL_VISIBLE
                :belongsTo(root,pkg)||root==null?SkipDiagnostics.Phase.UNCONFIRMED:SkipDiagnostics.Phase.LEFT_WINDOW);
    }
    private void finishSplash(String pkg,long visit,SkipDiagnostics.Attempt attempt,SkipDiagnostics.Phase phase){
        if(closed)return;
        if(visit==foregroundVisit&&pkg.equals(foreground)){
            splashVerifying=false;
            if((phase==SkipDiagnostics.Phase.CONFIRMED||phase==SkipDiagnostics.Phase.NEXT_STAGE)&&!exactActivitySplash&&automationAllowed()){
                // Confirmed exit, then short recheck only for another independently identified ad layer.
                long now=SystemClock.elapsedRealtime();
                verifiedLayerOnly=true;attempted=false;deadline=now+1800;nextSplashProbe=now+160;
            }
            schedule();
        }
        diagnostics.note(pkg,attempt,phase);
        if(visit==foregroundVisit)missedCapture.note(pkg,MissedAdCapture.Mode.SPLASH,phase);
        boolean confirmed=phase==SkipDiagnostics.Phase.CONFIRMED;
        if(usedLearned&&!confirmed&&visit==foregroundVisit&&pkg.equals(foreground))learned.forget(pkg);
        if(confirmed&&visit==foregroundVisit&&pkg.equals(foreground)&&memory.enabled())
            pacing.confirmed(pkg,exitDelay);
        if(visit==foregroundVisit&&pkg.equals(foreground)&&foregroundVersion>=0)
            memory.observe(pkg,foregroundVersion,lastResource,confirmed);
        if(visit==foregroundVisit&&(phase==SkipDiagnostics.Phase.NEXT_STAGE||phase==SkipDiagnostics.Phase.NATURAL_END_POSSIBLE))sessions.leave();
        if(confirmed){latestConfirmedAt=SystemClock.elapsedRealtime();latestConfirmedKind="开屏广告";}
        sessions.finish(visit,SystemClock.elapsedRealtime(),confirmed,
                phase==SkipDiagnostics.Phase.REJECTED?AdSessions.Metric.ACTION_FAILED:
                phase==SkipDiagnostics.Phase.TARGET_STILL_VISIBLE?AdSessions.Metric.STILL_VISIBLE:
                phase==SkipDiagnostics.Phase.USER_INPUT?AdSessions.Metric.USER_INTERRUPTED:null);
        recentOutcome.observe(pkg,visit,true,confirmed?"上次已确认跳过开屏。":"上次找到开屏出口，但没有确认广告消失。");
        try{store.recordSplash(pkg,confirmed);}catch(RuntimeException ignored){/* History failure never retries a screen click. */}
        if(confirmed)showFeedback(pkg,"净屏 · 开屏已跳过");
    }
    private static boolean visibleNode(List<AccessibilityNodeInfo> nodes,AccessibilityNodeInfo target){
        if(nodes.isEmpty())return true;
        Rect before=new Rect();target.getBoundsInScreen(before);
        Rect after=new Rect();
        String resource=target.getViewIdResourceName(), oldLabel=UiDriver.text(target);
        for(AccessibilityNodeInfo node:nodes){
            if(!node.isVisibleToUser())continue;
            if(target.equals(node))return true;
            if(node.getWindowId()!=target.getWindowId()||!Objects.equals(node.getClassName(),target.getClassName())
                    ||!Objects.equals(node.getPackageName(),target.getPackageName()))continue;
            node.getBoundsInScreen(after);
            if(!Rect.intersects(before,after))continue;
            if(resource!=null&&resource.equals(node.getViewIdResourceName()))return true;
            String newLabel=UiDriver.text(node);
            if(resource==null&&!oldLabel.isEmpty()&&(oldLabel.equals(newLabel)||(skipLabel(oldLabel)&&skipLabel(newLabel))))return true;
        }
        return false;
    }
    private void showFeedback(String pkg,String message){
        if(closed||service.busy||!store.skipToastEnabled()||!pkg.equals(foreground))return;
        AccessibilityNodeInfo root=service.getRootInActiveWindow();
        if(belongsTo(root,pkg)&&displayId(root)==Display.DEFAULT_DISPLAY)feedback.show(message);
    }
    private boolean verificationAllowed(String pkg,boolean splash) {
        return !service.busy&&!screenLocked()&&!excluded(pkg)&&automationAllowed()
                &&(splash?store.splashEnabled():store.popupEnabled())
                &&!store.isSkipExcluded(splash?CustomSkipRule.SPLASH:CustomSkipRule.POPUP,pkg)
                &&PermissionAccess.stillSelected(service);
    }
    static boolean skipLabel(String value){
        if(value.length()<2||value.length()>80)return false;
        String normalized=normalizedLabel(value);
        return SKIP_LABEL.matcher(normalized).matches()||EXPLICIT_LABEL.matcher(normalized).matches();
    }
    private static String normalizedLabel(String value){
        if(value.isEmpty()||value.length()>80)return "";
        String cleaned=SPACE.matcher(Normalizer.normalize(value,Normalizer.Form.NFKC)).replaceAll("").toLowerCase(Locale.ROOT);
        return ARROW.matcher(cleaned).replaceFirst("");
    }
    static boolean explicitAd(String value){
        return value.length()>=3&&value.length()<=80&&EXPLICIT_LABEL.matcher(normalizedLabel(value)).matches();
    }
    static boolean rewardAd(String value){
        return !value.isEmpty()&&REWARDED_AD.matcher(value).find();
    }
    static String label(CharSequence value){
        return value==null?"":value.toString().trim();
    }
    static AccessibilityNodeInfo match(AccessibilityNodeInfo root){
        return match(root,SplashRules.EMPTY,"");
    }
    static AccessibilityNodeInfo match(AccessibilityNodeInfo root,SplashRules rules,String activity){
        return match(root,rules,activity,Collections.emptyList());
    }
    static AccessibilityNodeInfo match(AccessibilityNodeInfo root,SplashRules rules,String activity,long elapsed){
        SplashHit hit=splashHit(root,rules,activity,Collections.emptyList(),elapsed);
        return hit==null?null:hit.target;
    }
    static AccessibilityNodeInfo match(AccessibilityNodeInfo root,SplashRules rules,String activity,List<CustomSkipRule> custom){
        SplashHit hit=splashHit(root,rules,activity,custom,0);
        return hit==null?null:hit.target;
    }
    private static final class SplashHit {
        static final int LEARNED=25;
        final AccessibilityNodeInfo target;
        final CustomSkipRule rule;
        final int priority;
        final boolean tap;
        SplashHit(AccessibilityNodeInfo target,CustomSkipRule rule,int priority,boolean tap){
            this.target=target;this.rule=rule;this.priority=priority;this.tap=tap;
        }
        boolean usesGesture(){return tap||(rule!=null&&rule.gesture);}
    }
    private enum SplashMatch { NORMAL, CUSTOM_ONLY, EXACT_ACTIVITY_ONLY, VERIFIED_LAYER }
    private static SplashHit splashHit(AccessibilityNodeInfo root,SplashRules rules,String activity,List<CustomSkipRule> custom,long elapsed){
        return splashHit(root,rules,activity,custom,elapsed,null,UiDriver.walkComplete(root),SplashMatch.NORMAL);
    }
    private static SplashHit splashHit(AccessibilityNodeInfo root,SplashRules rules,String activity,List<CustomSkipRule> custom,
                                       long elapsed,Consumer<SkipDiagnostics.Phase> trace,List<AccessibilityNodeInfo> nodes,
                                       SplashMatch mode){
        if(root==null)return noHit(trace,SkipDiagnostics.Phase.WINDOW_UNAVAILABLE);
        Rect screen=new Rect();root.getBoundsInScreen(screen);
        if(screen.width()<100||screen.height()<100)return noHit(trace,SkipDiagnostics.Phase.WINDOW_UNAVAILABLE);
        String pkg=String.valueOf(root.getPackageName());
        if(CustomSkipRule.protectedPackage(pkg)||PopupAdRules.protectedActivity(activity)){
            if(mode==SplashMatch.NORMAL&&AdSurface.sdkOnly(pkg,activity)&&custom.isEmpty()){
                AccessibilityNodeInfo sdk=AdSurface.sdkSplash(root,nodes,screen);
                if(sdk!=null)return new SplashHit(sdk,null,40,false);
            }
            return noHit(trace,SkipDiagnostics.Phase.GUARDED);
        }
        boolean exactActivityOnly=mode==SplashMatch.EXACT_ACTIVITY_ONLY;
        if(exactActivityOnly&&!reviewedInAppSplash(pkg,activity)&&!rules.dedicatedPage(pkg,activity))
            return noHit(trace,SkipDiagnostics.Phase.PAGE_MISMATCH);
        int window=root.getWindowId();
        if(nodes.isEmpty())return noHit(trace,SkipDiagnostics.Phase.TREE_UNAVAILABLE);
        // During a task transition an entire full-height decor window, even
        // its status bar, can still be marked visible below the display.
        if(screen.height()>screen.width()&&Math.abs((long)screen.top)>screen.height()*.75){
            for(AccessibilityNodeInfo n:nodes){
                if("android:id/statusBarBackground".equals(n.getViewIdResourceName())
                        &&PlayerAd.bounds(n).top==screen.top)return noHit(trace,SkipDiagnostics.Phase.WINDOW_UNAVAILABLE);
            }
        }
        if("com.autonavi.minimap".equals(pkg)&&"com.autonavi.map.activity.NewMapActivity".equals(activity)){
            // Some launch windows report a scaled root while the native ad
            // layer and its child controls use the same unscaled coordinates.
            for(AccessibilityNodeInfo n:nodes)if(n.isVisibleToUser()&&n.getWindowId()==window
                    &&"com.autonavi.minimap:id/fl_splash_container".equals(n.getViewIdResourceName())){
                Rect adLayer=PlayerAd.bounds(n);
                if(adLayer.contains(screen)&&adLayer.left==screen.left&&adLayer.top==screen.top
                        &&adLayer.width()<=screen.width()*1.25&&adLayer.height()<=screen.height()*1.25)screen.set(adLayer);
            }
        }
        if("com.tencent.qqlive".equals(pkg)&&PlayerAd.blockedPlayer(nodes))return noHit(trace,SkipDiagnostics.Phase.GUARDED);
        List<CustomSkipRule> scoped=new ArrayList<>();
        RuleScope.Window query=null;
        for(CustomSkipRule rule:custom)if(rule.appliesTo(pkg,activity,CustomSkipRule.SPLASH)){
            if(rule.scope!=null){
                if(query==null)query=new RuleScope.Window(root,nodes);
                if(!rule.scope.allows(activity,elapsed,query))continue;
            }
            scoped.add(rule);
        }
        if(scoped.size()>1)scoped.sort((a,b)->RuleScope.compare(a,b,elapsed));
        if((mode==SplashMatch.CUSTOM_ONLY&&scoped.isEmpty())||(exactActivityOnly&&!scoped.isEmpty()))
            return noHit(trace,SkipDiagnostics.Phase.PAGE_MISMATCH);
        boolean useDefaults=mode!=SplashMatch.CUSTOM_ONLY&&scoped.stream().noneMatch(rule->rule.replaceDefaults);
        boolean useGeneric=useDefaults&&!exactActivityOnly;
        boolean onboarding=useGeneric&&activity!=null&&ONBOARDING_PAGE.matcher(activity).find();
        boolean checkCoveredSearch=useGeneric&&QIYI_LITE_PACKAGE.equals(pkg)&&QIYI_LITE_HOME.equals(activity);
        boolean ad=false;
        boolean coveredFeed=false;
        AccessibilityNodeInfo coveredSearch=null;
        for(AccessibilityNodeInfo node:nodes){
            if(!node.isVisibleToUser())continue;
            if(node.isEditable()&&useGeneric&&AdSurface.coveredFeedTitle(root,node,screen,nodes)){
                coveredFeed=true;
                continue;
            }
            if(unsafeWindowNode(node,!checkCoveredSearch))return noHit(trace,SkipDiagnostics.Phase.GUARDED);
            if(node.isEditable()){
                if(coveredSearch!=null||!belongsTo(node,pkg)||node.getWindowId()!=window||node.isFocusable()
                        ||node.isAccessibilityFocused()||!TextUtils.equals(node.getClassName(),"android.widget.EditText")
                        ||!QIYI_LITE_RESOURCE.equals(node.getViewIdResourceName())
                        ||!TextUtils.isEmpty(node.getText())||!TextUtils.isEmpty(node.getContentDescription()))
                    return noHit(trace,SkipDiagnostics.Phase.GUARDED);
                coveredSearch=node;
            }
            if(useGeneric&&!ad&&belongsTo(node,pkg)&&node.getWindowId()==window){
                ad=adMarker(label(node.getText()))||adMarker(label(node.getContentDescription()));
            }
        }
        SplashRules.Prepared defaults=useDefaults?rules.prepare(pkg,activity,elapsed,nodes,exactActivityOnly):null;
        boolean readable=false,missingAd=false,unsafe=false,ambiguous=false;
        SplashHit best=null;
        Rect bounds=new Rect();
        for(AccessibilityNodeInfo node:nodes){
            if(!node.isVisibleToUser()||node.getWindowId()!=window||!belongsTo(node,pkg))continue;
            String text=label(node.getText()),desc=label(node.getContentDescription());
            if(TimedAd.lockedControl(node))continue;
            CustomSkipRule userRule=null;
            for(CustomSkipRule rule:scoped)if(rule.matchesButton(node)){userRule=rule;break;}
            SplashRules.Action action=userRule==null&&defaults!=null?defaults.action(node,text.isEmpty()?desc:text):null;
            if(coveredSearch!=null&&(action!=SplashRules.Action.CLICK||!coversQiyiLiteSearch(node,coveredSearch)))continue;
            if(useGeneric&&action==null&&BiliAd.PKG.equals(pkg)&&BiliAd.splash(root,activity,node,screen))action=SplashRules.Action.CLICK;
            if(useGeneric&&action==null&&"com.chinamobile.mcloud".equals(pkg)
                    &&AdSurface.cloudSkip(root,node,activity,screen))action=SplashRules.Action.CLICK;
            if(useGeneric&&action==null&&!onboarding&&AdSurface.sdkButton(node)
                    &&node.equals(AdSurface.sdkSplash(root,nodes,screen)))action=SplashRules.Action.CLICK;
            boolean roundExit=useGeneric&&"com.coolapk.market".equals(pkg)&&AdSurface.coolapkExit(root,activity,node,screen);
            if(coveredFeed&&!roundExit)continue;
            if(roundExit&&action==null)action=SplashRules.Action.CLICK;
            if(useGeneric&&action==null&&!onboarding&&"com.hupu.games".equals(pkg)&&AdSurface.hupuTimer(root,node,screen))
                action=SplashRules.Action.CLICK;
            if(useDefaults&&action==null&&(OOKCAM_PACKAGE.equals(pkg)||AdMenuEntry.COOLAPK.equals(pkg))
                    &&AdSurface.splitCaption(root,activity,node,screen))
                action=SplashRules.Action.TAP;
            if(useGeneric&&action==null&&userRule==null&&!onboarding&&"跳过".equals(text)
                    &&clickable(node)==null&&AdSurface.posterCaption(root,node,screen))
                action=SplashRules.Action.TAP;
            if(mode==SplashMatch.VERIFIED_LAYER && (!useDefaults || !(BiliAd.PKG.equals(pkg)?BiliAd.splash(root,activity,node,screen):
                    (skipLabel(text)||skipLabel(desc))&&AdSurface.launchControl(root,node,screen))))continue;
            boolean known=userRule!=null||action!=null;
            if(!known&&(!useGeneric||(!skipLabel(text)&&!skipLabel(desc))))continue;
            readable=true;
            boolean explicit=explicitAd(text)||explicitAd(desc);
            if(!known&&!explicit&&onboarding){unsafe=true;continue;}
            AccessibilityNodeInfo overlayTarget=!known&&useGeneric&&!onboarding?AdSurface.overlaidExit(root,node,screen):null;
            boolean musicCard=useGeneric&&AdSurface.musicSplash(root,activity,node,screen);
            boolean poster=!known&&!explicit&&useGeneric&&!onboarding&&AdSurface.timedPoster(root,node,nodes,screen);
            boolean hasLayer=poster||overlayTarget!=null||musicCard||(!known&&!explicit&&(AdSurface.launchControl(root,node,screen)
                    ||AdSurface.coverWithCountdown(root,node,screen)||AdSurface.posterSkip(root,node,screen)
                    ||AdSurface.singleTimedCover(root,activity,node,screen)));
            if(!known&&!explicit&&!ad&&!hasLayer&&!LiveRoomAd.launchExit(pkg,activity,root,node,screen)){missingAd=true;continue;}
            if(!node.isEnabled()||node.isCheckable()||!safeActionLabel(text)||!safeActionLabel(desc)){unsafe=true;continue;}
            boolean paired=useGeneric && !known && !onboarding && !WECHAT_PACKAGE.equals(pkg) && ad && (skipLabel(text)||skipLabel(desc))
                    && pairedAdBadge(node,nodes,pkg,window,screen);
            boolean tap=action==SplashRules.Action.TAP || (paired && overlayTarget==null && clickable(node)==null);
            if(tap&&!safeTouchLeaf(node)){unsafe=true;continue;}
            AccessibilityNodeInfo click=tap?node:overlayTarget!=null?overlayTarget:userRule==null?clickable(node):ruleClickTarget(node,userRule);
            if(!belongsTo(click,pkg)||click.getWindowId()!=window||TimedAd.lockedControl(click)){unsafe=true;continue;}
            // A clickable search suggestion can literally be named “跳过广告”. Its row is content.
            if(!known && (AdPanel.inCollection(root,click)||(!node.equals(click)&&inSearchResults(activity,click)))){
                unsafe=true;continue;
            }
            click.getBoundsInScreen(bounds);
            boolean leftSkip=hasLayer&&ad&&bounds.right<=screen.left+screen.width()*.25&&AdExitEvidence.leftSkip(click);
            boolean horizontal=bounds.left>=screen.left+screen.width()*.5||((explicit||known||leftSkip)&&bounds.right<=screen.left+screen.width()*.5);
            boolean bottom=bounds.top>=screen.top+screen.height()*.75;
            boolean corner=horizontal&&(bounds.bottom<=screen.top+screen.height()*.27||((explicit||known)&&bottom));
            boolean adFooter=bottom&&(explicit&&ad||poster);
            boolean placement=action==SplashRules.Action.CLICK_LOWER_LEFT
                    ?node.equals(click)&&click.getChildCount()==0&&bounds.right<=screen.left+screen.width()*.18
                    &&bounds.top>=screen.top+screen.height()*.60&&bounds.bottom<=screen.top+screen.height()*.86
                    &&bounds.height()<=screen.height()*.10
                    :corner||adFooter;
            if(!screen.contains(bounds)||!(placement || paired && bounds.bottom<=screen.top+screen.height()*.27)
                    ||bounds.width()>screen.width()*.48||bounds.height()>screen.height()*(musicCard?.23:.16)||bounds.width()<12||bounds.height()<12
                    ||(!tap&&userRule==null&&!safeClickTarget(click))){unsafe=true;continue;}
            int priority=AdExitEvidence.rank(userRule!=null,known,explicit,hasLayer,paired);
            int ordered=best!=null&&priority==best.priority?RuleScope.compare(userRule,best.rule,elapsed):0;
            if(best==null||best.priority<priority||ordered<0){
                best=new SplashHit(click,userRule,priority,tap);
                ambiguous=false;
            }else if(best.priority==priority&&ordered==0&&!best.target.equals(click)){
                ambiguous=true;
            }
        }
        if(ambiguous)return noHit(trace,SkipDiagnostics.Phase.AMBIGUOUS);
        if(best==null&&useGeneric&&!onboarding&&coveredSearch==null&&!coveredFeed&&mode==SplashMatch.NORMAL){
            AccessibilityNodeInfo sdk=SdkExit.find(root,nodes,screen,activity,true);
            if(sdk!=null)return new SplashHit(sdk,null,40,false);
        }
        if(best==null&&ad&&useGeneric&&!onboarding&&coveredSearch==null&&!coveredFeed&&mode==SplashMatch.NORMAL){
            AccessibilityNodeInfo adaptive=AdPanel.find(root,nodes,screen);
            if(adaptive!=null)return new SplashHit(adaptive,null,20,false);
            AccessibilityNodeInfo exit=AdExitEvidence.panelExit(root,nodes,screen);
            if(exit!=null&&AdSurface.launchControl(root,exit,screen)){
                exit.getBoundsInScreen(bounds);
                if(bounds.bottom<=screen.top+screen.height()*.28
                        &&(bounds.left>=screen.centerX()||bounds.right<=screen.left+screen.width()*.38))
                    best=new SplashHit(exit,null,AdExitEvidence.rank(false,false,false,true,false),false);
            }
        }
        if(best==null){
            if(coveredSearch!=null)return noHit(trace,SkipDiagnostics.Phase.GUARDED);
            if(unsafe)return noHit(trace,SkipDiagnostics.Phase.TARGET_UNSAFE);
            SkipDiagnostics.Phase reason=trace!=null&&useDefaults?rules.explainMiss(pkg,activity,elapsed,window,nodes):null;
            if(reason!=null)return noHit(trace,reason);
            return noHit(trace,missingAd?SkipDiagnostics.Phase.AD_EVIDENCE_MISSING
                    :readable?SkipDiagnostics.Phase.NO_RULE_MATCH:SkipDiagnostics.Phase.NO_READABLE_TARGET);
        }
        if(trace!=null)trace.accept(SkipDiagnostics.Phase.TARGET_FOUND);
        return best;
    }
    // Snapshot 13797162 exposes an unfocusable Home search field behind a native launch ad.
    // Require the reviewed click target, the ad's separate CTA, and the covered Home sibling.
    private static boolean coversQiyiLiteSearch(AccessibilityNodeInfo close,AccessibilityNodeInfo search){
        if(!close.isClickable()||!QIYI_LITE_RESOURCE.equals(close.getViewIdResourceName()))return false;
        AccessibilityNodeInfo closeLabel=childAt(childAt(close,0),1);
        if(closeLabel==null||!closeLabel.isVisibleToUser()||!TextUtils.equals(closeLabel.getText(),"关闭"))return false;
        AccessibilityNodeInfo creative=ancestorAt(close,2);
        AccessibilityNodeInfo creativeLink=childAt(creative,3);
        AccessibilityNodeInfo linkLabel=childAt(childAt(creativeLink,0),0);
        if(creativeLink==null||!creativeLink.isVisibleToUser()||!creativeLink.isClickable()||linkLabel==null
                ||!linkLabel.isVisibleToUser()||!TextUtils.equals(linkLabel.getText(),"点击跳转至详情页面或第三方应用"))
            return false;
        AccessibilityNodeInfo page=ancestorAt(creative,4);
        AccessibilityNodeInfo home=childAt(page,1);
        if(home==null||!home.equals(ancestorAt(search,5)))return false;
        Rect canvas=new Rect(),field=new Rect();
        creative.getBoundsInScreen(canvas);
        search.getBoundsInScreen(field);
        return !field.isEmpty()&&canvas.contains(field);
    }
    private static AccessibilityNodeInfo childAt(AccessibilityNodeInfo node,int index){
        return node!=null&&index<node.getChildCount()?node.getChild(index):null;
    }
    private static AccessibilityNodeInfo ancestorAt(AccessibilityNodeInfo node,int depth){
        for(int i=0;i<depth&&node!=null;i++)node=node.getParent();
        return node;
    }
    static boolean adMarker(String value){
        return !value.isEmpty()&&AD_MARKER.matcher(normalizedLabel(value)).matches();
    }
    // Web-rendered splash bars can expose two neighboring text leaves but no click action.
    // Require the visible ad badge immediately to the left in the same compact header row.
    private static boolean inSearchResults(String activity,AccessibilityNodeInfo target){
        if(activity==null || !activity.toLowerCase(Locale.ROOT).contains("search"))return false;
        for(AccessibilityNodeInfo p=target.getParent();p!=null;p=p.getParent()){
            String cls=String.valueOf(p.getClassName()),id=String.valueOf(p.getViewIdResourceName());
            if(cls.endsWith("RecyclerView")||cls.endsWith("ListView")||id.endsWith(":id/recycler_view"))return true;
        }
        return false;
    }
    private static boolean pairedAdBadge(AccessibilityNodeInfo target,List<AccessibilityNodeInfo> nodes,
                                         String pkg,int window,Rect screen){
        if(target.getChildCount()!=0)return false;
        Rect button=new Rect(),badge=new Rect();target.getBoundsInScreen(button);
        if(!screen.contains(button)||button.height()<12||button.height()>screen.height()/18
                ||button.width()>screen.width()/4||button.bottom>screen.top+screen.height()/4)return false;
        for(AccessibilityNodeInfo n:nodes){
            if(n.getWindowId()!=window||!belongsTo(n,pkg)||!n.isVisibleToUser()||n.isClickable()
                    ||n.getChildCount()!=0||!(adMarker(label(n.getText()))||adMarker(label(n.getContentDescription()))))continue;
            n.getBoundsInScreen(badge);int gap=button.left-badge.right;
            if(screen.contains(badge)&&badge.width()>0&&badge.width()<=screen.width()/5 && badge.height()>0
                    && gap>=0 && gap<=screen.width()/10 && Math.abs(badge.centerY()-button.centerY())<=button.height()/4
                    && badge.height()<=button.height()*2 && button.height()<=badge.height()*2)return true;
        }
        return false;
    }
    static boolean unsafeWindowNode(AccessibilityNodeInfo node,boolean anyInput){
        if(node.isEditable()&&(anyInput||node.isFocused()))return true;
        String text=label(node.getText()),desc=label(node.getContentDescription());
        return rewardAd(text)||rewardAd(desc)||(node.isClickable()&&(consentLabel(text)||consentLabel(desc)));
    }
    private static SplashHit noHit(Consumer<SkipDiagnostics.Phase> trace,SkipDiagnostics.Phase phase){
        if(trace!=null)trace.accept(phase);
        return null;
    }
    private static boolean consentLabel(String value){
        return !value.isEmpty()&&CONSENT.matcher(value).matches();
    }
    static AccessibilityNodeInfo ruleClickTarget(AccessibilityNodeInfo node,CustomSkipRule rule){
        AccessibilityNodeInfo target=clickable(node);
        if(target==null){
            if(!rule.gesture||!node.isVisibleToUser()||!node.isEnabled()||!safeTouchLeaf(node))return null;
            target=node;
        }else if(!safeClickTarget(target))return null;
        if(!rule.pkg.equals(String.valueOf(target.getPackageName()))||!safeActionLabel(target))return null;
        return target;
    }
    static AccessibilityNodeInfo clickable(AccessibilityNodeInfo node){
        for(int i=0;i<2&&!node.isClickable();i++){
            AccessibilityNodeInfo parent=node.getParent();
            if(parent==null)return null;
            node=parent;
        }
        return node.isClickable()&&node.isEnabled()&&node.isVisibleToUser()&&!node.isCheckable()?node:null;
    }
    static boolean safeClickTarget(AccessibilityNodeInfo target){
        int actionable=0;
        List<AccessibilityNodeInfo> parts=UiDriver.walkComplete(target);
        for(AccessibilityNodeInfo child:parts){
            if(child.isEditable()||child.isCheckable())return false;
            if(!child.isVisibleToUser())continue;
            if(!safeActionLabel(child))return false;
            if(child.isClickable()&&++actionable>1)return false;
        }
        return actionable==1&&!AdPanel.conflictingCaption(parts);
    }
    private static boolean safeTouchLeaf(AccessibilityNodeInfo node){
        if(node.isEditable()||node.isCheckable()||node.getChildCount()!=0)return false;
        AccessibilityNodeInfo parent=node.getParent();
        for(int depth=0;parent!=null&&depth<40;depth++,parent=parent.getParent()){
            if(parent.isEditable()||parent.isCheckable()||!safeActionLabel(parent))return false;
        }
        return parent==null;
    }
    static boolean safeActionLabel(AccessibilityNodeInfo node){
        return safeActionLabel(label(node.getText()))&&safeActionLabel(label(node.getContentDescription()));
    }
    private static boolean safeActionLabel(String value){
        return !CustomSkipRule.unsafeButton(value)&&!CustomSkipRule.sensitiveText(value);
    }
}

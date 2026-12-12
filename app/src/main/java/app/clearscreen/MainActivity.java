package app.clearscreen;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MainActivity extends Activity {
    static final int BG = 0xfff4f6f6, INK = 0xff15251f, MUTED = 0xff546660;
    static final int GREEN = 0xff08704f, MINT = 0xffdef4e9, LIME = 0xffc7f48d;
    static final int PURIFY=19;
    static final int COMMUNITY_RULES=43;
    static final int COMMUNITY_HUB=44;
    final CommunityHub hub=new CommunityHub(this);
    private final DnsSourcePage domainSources=new DnsSourcePage(this);
    static final int SKIP_MANAGEMENT = 7, CUSTOM_RULES = 9, POPUP_MANAGEMENT = 10;
    static final int APP_ADS = 11, APP_AD_DETAIL = 12, UPDATE_PAGE = 13, ACCESSIBILITY_RECOVERY = 14;
    static final int SYSTEM_CLEAN_PREVIEW = 15, RULE_DIRECTORY = 16, APP_AD_MISS = 17;
    static final int TRENDS=18;
    private int primaryTab,trendDays=7,supportParent;
    private int pageHost;
    private DailyOverview daily;
    private StatusEmblem emblem;
    boolean dark(){
        return (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                ==android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }
    int tint(int color){
        if(!dark())return color;
        if(color==INK)return 0xfff2f7f4;
        if(color==MUTED)return 0xffb2c4bb;
        if(color==GREEN)return 0xff83dfb9;
        if(color==BG)return 0xff101513;
        if(color==MINT)return 0xff224237;
        if(color==0xff9d302a)return 0xffffa792;
        return color;
    }
    int surface(){return dark()?0xff1b2521:Color.WHITE;}
    private static final int VPN_CONSENT = 41;
    static final int START_FILTER_NOTIFICATIONS = 42, FILTER_NOTIFICATIONS = 43;
    static final int KEEP_ALIVE_NOTIFICATIONS = 44;
    static final int COLOROS_FILTER_NOTIFICATIONS = 45;
    private static final String FILTER_NOTIFICATION_PERMISSION_ANSWERED = "filter-notification-permission-answered";
    private static final long UPDATE_INTERVAL_MS = 24 * 60 * 60 * 1000L;
    private static final long UPDATE_RETRY_INTERVAL_MS = 60 * 60 * 1000L;
    private static final AtomicBoolean UPDATE_RUNNING = new AtomicBoolean();
    private static WeakReference<MainActivity> updateScreen = new WeakReference<>(null);
    private static String pendingDiagnosticReport;
    Store store;
    LinearLayout shell, body;
    int tab = 0;
    int permissionParent, rulesParent = SKIP_MANAGEMENT;
    private int appAdsParent, updateParent;
    private int recoveryParent;
    private int directoryParent;
    boolean onlyUnfinished = false;
    final Handler permissionHandler = new Handler(Looper.getMainLooper());
    PermissionAccess.State lastPermissionState;
    TextView filterStatus, filterCounter, keepAliveStatus, adState;
    Button filterButton;
    TextView homeSplashStatus, homeSplashCount, homePopupStatus, homeCleanStatus;
    Button homeSplashButton, homeOpenApp, homeMissed;
    LocalRuleForm ruleForm;
    Button homeRecovery;
    Button homePreviewStatus;
    FilterStore filterStore;
    private AppAdManagement appAdManagement;
    private ReleaseUpdatePage releaseUpdatePage;
    private AccessibilityRecoveryPage recoveryPage;
    private SystemCleanPreviewPage cleanPreviewPage;
    private RuleDirectoryPage directoryPage;
    ScrollView pageScroll;
    int renderedTab=-1;
    boolean shownKeepAliveEnabled;
    private boolean inForeground, returningFromAuthorization, pendingFilterStart;
    private LinearLayout homeUpdateContainer;
    private ReleaseUpdates.Info shownRelease;
    private TextView updateCheckStatus;
    private android.window.OnBackInvokedCallback systemBack;
    final Runnable permissionRefresh = new Runnable() {
        @Override public void run() {
            PermissionAccess.State current = PermissionAccess.state(MainActivity.this);
            completeAuthorization(current);
            if (current != lastPermissionState) {
                lastPermissionState = current;
                if (tab == 4 || tab == SKIP_MANAGEMENT || tab == POPUP_MANAGEMENT) render();
            }
            if (tab == SKIP_MANAGEMENT && shownKeepAliveEnabled != store.skipKeepAliveEnabled()) render();
            if (tab == ACCESSIBILITY_RECOVERY && recoveryPage.changed()) render();
            refreshFilter();
            refreshHome();
            if (adState != null) updateText(adState, adStatus(tab == SKIP_MANAGEMENT
                    ? store.splashEnabled() : store.popupEnabled(), CleanerService.get() != null));
            refreshKeepAlive();
            if (tab == UPDATE_PAGE) releaseUpdatePage.refresh();
            permissionHandler.postDelayed(this, 1000);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        store = new Store(this);
        filterStore = new FilterStore(this);
        appAdManagement = new AppAdManagement(this, state);
        releaseUpdatePage = new ReleaseUpdatePage(this);
        recoveryPage = new AccessibilityRecoveryPage(this);
        cleanPreviewPage = new SystemCleanPreviewPage(this, state);
        directoryPage = new RuleDirectoryPage(this, state);
        tab = state != null ? state.getInt("tab") : getIntent().getIntExtra("tab", 0);
        if (state != null) {
            primaryTab=state.getInt("primaryTab",0);
            supportParent=state.getInt("supportParent",0);
            pageHost=state.getInt("pageHost",0);
            trendDays=state.getInt("trendDays",7);
            permissionParent = state.getInt("permissionParent");
            rulesParent = state.getInt("rulesParent", SKIP_MANAGEMENT);
            appAdsParent = state.getInt("appAdsParent");
            updateParent = state.getInt("updateParent");
            recoveryParent = state.getInt("recoveryParent");
            directoryParent = state.getInt("directoryParent");
            onlyUnfinished = state.getBoolean("onlyUnfinished");
            returningFromAuthorization = state.getBoolean("returningFromAuthorization");
            pendingFilterStart = state.getBoolean("pendingFilterStart");
        }
        render();
        if(state!=null&&state.containsKey("localRuleDraft"))LocalRuleForm.restore(this,state.getBundle("localRuleDraft"));
    }
    private boolean setRecentVisibility(boolean hidden){
        ActivityManager manager=getSystemService(ActivityManager.class);
        if(manager==null)return false;
        try{
            for(ActivityManager.AppTask task:manager.getAppTasks()){
                ActivityManager.RecentTaskInfo info=task.getTaskInfo();
                int id=Build.VERSION.SDK_INT>=29?info.taskId:info.id;
                if(id==getTaskId()){task.setExcludeFromRecents(hidden);return true;}
            }
        }catch(IllegalArgumentException|SecurityException ignored){ }
        return false;
    }
    @Override protected void onResume() {
        super.onResume();
        inForeground = true;
        if(store.hideRecents())setRecentVisibility(true);
        updateScreen = new WeakReference<>(this);
        lastPermissionState = PermissionAccess.state(this);
        if (store != null) SkipKeepAliveService.onForeground(this);
        if (store != null && !completeAuthorization(lastPermissionState)) render();
        appAdManagement.restoreSavedListPosition();
        permissionHandler.removeCallbacks(permissionRefresh);
        permissionHandler.postDelayed(permissionRefresh, 1000);
        if (store != null && store.updateChecksEnabled()) checkForUpdates(false);
        directoryPage.foregroundCheck();
        SourceChecks.onForeground(this);
        CleanerService connectedService=CleanerService.get();
        if(connectedService!=null&&connectedService.picker!=null)connectedService.picker.restore(this);
    }
    @Override protected void onPostResume() {
        super.onPostResume();
        if (pendingFilterStart) startFilter();
        else QuickStartGuide.afterUpdate(this);
    }
    @Override protected void onPause() {
        inForeground = false;
        if (updateScreen.get() == this) updateScreen.clear();
        permissionHandler.removeCallbacks(permissionRefresh);
        super.onPause();
    }
    @Override protected void onDestroy() {
        if (Build.VERSION.SDK_INT >= 33 && systemBack != null)
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(systemBack);
        super.onDestroy();
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("primaryTab",primaryTab);
        state.putInt("supportParent",supportParent);
        state.putInt("pageHost",pageHost);
        state.putInt("trendDays",trendDays);
        if(ruleForm!=null)state.putBundle("localRuleDraft",ruleForm.state());
        state.putInt("tab", tab);
        state.putInt("permissionParent", permissionParent);
        state.putInt("rulesParent", rulesParent);
        state.putInt("appAdsParent", appAdsParent);
        state.putInt("updateParent", updateParent);
        state.putInt("recoveryParent", recoveryParent);
        state.putInt("directoryParent", directoryParent);
        state.putBoolean("onlyUnfinished", onlyUnfinished);
        state.putBoolean("returningFromAuthorization", returningFromAuthorization);
        state.putBoolean("pendingFilterStart", pendingFilterStart);
        appAdManagement.save(state);
        cleanPreviewPage.save(state);
        directoryPage.save(state);
        super.onSaveInstanceState(state);
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        primaryTab=0;pageHost=0;
        tab = intent.getIntExtra("tab", 0);
        if (tab == 1) onlyUnfinished = false;
        if (tab == ACCESSIBILITY_RECOVERY) recoveryParent = 0;
        render();
    }
    int dp(float value) { return (int) (getResources().getDisplayMetrics().density * value + .5f); }
    LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }
    GradientDrawable shape(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }
    TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(tint(color));
        view.setLineSpacing(dp(3), 1);
        view.setIncludeFontPadding(false);
        return view;
    }
    TextView bold(String value, int size, int color) {
        TextView view = text(value, size, color);
        view.setTypeface(null, Typeface.BOLD);
        return view;
    }
    TextView heading(String value, int size, int color) {
        TextView view = bold(value, size, color);
        if (Build.VERSION.SDK_INT >= 28) view.setAccessibilityHeading(true);
        return view;
    }
    void space(LinearLayout parent, int height) { parent.addView(new View(this), new LinearLayout.LayoutParams(1, dp(height))); }
    void paragraph(LinearLayout parent, String value) { parent.addView(text(value, 14, MUTED)); }
    void styleSearch(EditText input){
        input.setMinHeight(dp(50));input.setTextSize(16);input.setTextColor(tint(INK));
        input.setHintTextColor(tint(MUTED));
        input.setPaddingRelative(dp(14),dp(6),dp(10),dp(6));
        android.graphics.drawable.Drawable icon=getDrawable(R.drawable.ic_find).mutate();
        icon.setTint(tint(MUTED));icon.setBounds(0,0,dp(20),dp(20));
        input.setCompoundDrawablesRelative(icon,null,null,null);
        input.setCompoundDrawablePadding(dp(9));
        input.setBackground(shape(dark()?0xff111a16:0xffeff3f2,16));
    }
    void shortcut(LinearLayout row,String label,int resource,Runnable action){
        LinearLayout item=column();item.setGravity(Gravity.CENTER);
        item.setMinimumHeight(dp(84));item.setFocusable(true);
        item.setBackground(touchBackground(surface(),19,0x24158359));
        item.setOnClickListener(v->action.run());
        ImageView image=new ImageView(this);image.setImageResource(resource);image.setColorFilter(tint(GREEN));
        item.addView(image,new LinearLayout.LayoutParams(dp(26),dp(26)));
        space(item,7);
        TextView title=bold(label,14,INK);title.setGravity(Gravity.CENTER);item.addView(title);
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,-2,1);
        if(row.getChildCount()>0)params.setMarginStart(dp(8));
        row.addView(item,params);
    }
    LinearLayout card(LinearLayout parent) {
        LinearLayout card = column();
        card.setPadding(dp(18), dp(16), dp(18), dp(16));
        card.setBackground(shape(surface(), 20));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(12);
        parent.addView(card, params);
        return card;
    }
    Button button(String value, boolean primary, Runnable action) {
        Button button = new Button(this);
        button.setText(value);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setTypeface(null, Typeface.BOLD);
        button.setTextColor(primary ? Color.WHITE : tint(GREEN));
        button.setStateListAnimator(null);
        button.setElevation(0);
        button.setBackground(touchBackground(primary ? GREEN : tint(MINT), 14, primary ? 0x28ffffff : 0x1a16624c));
        button.setMinHeight(dp(48));
        button.setPadding(dp(16), dp(10), dp(16), dp(10));
        button.setOnClickListener(v -> action.run());
        return button;
    }
    void action(LinearLayout parent, String label, boolean primary, Runnable action) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(12);
        parent.addView(button(label, primary, action), params);
    }
    void linkAction(LinearLayout parent,String label,Runnable action){
        Button link=button(label,false,action);link.setTextColor(tint(INK));link.setTypeface(null,Typeface.NORMAL);link.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);link.setPadding(0,dp(10),0,dp(10));
        link.setBackground(touchBackground(Color.TRANSPARENT, 10, 0x1416624c));
        android.graphics.drawable.Drawable arrow = getDrawable(R.drawable.ic_next);
        arrow.mutate().setTint(tint(MUTED));
        arrow.setBounds(0, 0, dp(18), dp(18));
        link.setCompoundDrawablesRelative(null, null, arrow, null);
        parent.addView(link, new LinearLayout.LayoutParams(-1, -2));
    }
    void header(String eyebrow, String title, String sub) {
        if (!eyebrow.isEmpty()) {
            TextView category = bold(eyebrow, 12, GREEN);
            body.addView(category);
            space(body, 8);
        }
        body.addView(heading(title, 26, INK));
        if (!sub.isEmpty()) {
            space(body, 8);
            paragraph(body, sub);
        }
        space(body, 16);
    }
    android.graphics.drawable.RippleDrawable touchBackground(int base, int radius, int ripple) {
        return new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(ripple),
                base == Color.TRANSPARENT ? null : shape(base, radius), shape(Color.WHITE, radius));
    }
    void showPage(int page) {
        if(page==8&&tab!=8)supportParent=tab;
        if(tab==PURIFY&&page!=0&&page!=PURIFY)pageHost=PURIFY;
        tab=page;
        render();
    }
    private void openAppAds() {
        appAdsParent = tab;
        showPage(APP_ADS);
    }
    void openRecoveryPage() {
        recoveryParent = tab;
        showPage(ACCESSIBILITY_RECOVERY);
    }
    void openRuleDirectory() { openRuleDirectory(""); }
    void openRuleDirectory(String packageName) {
        directoryParent = tab;
        directoryPage.scopeTo(packageName);
        showPage(RULE_DIRECTORY);
    }
    void pageBackBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPaddingRelative(dp(12), 0, dp(12), 0);
        String label = tab == COMMUNITY_RULES||tab==COMMUNITY_HUB ? "返回精选规则" : tab == 5 ? "返回权限设置" : tab == CUSTOM_RULES ? rulesParent == APP_AD_DETAIL
                ? "返回应用详情" : rulesParent == POPUP_MANAGEMENT ? "返回弹窗管理"
                : rulesParent==COMMUNITY_HUB?"返回社区规则":rulesParent == RULE_DIRECTORY ? "返回精选规则" : "返回开屏管理"
                : tab == APP_AD_DETAIL ? "返回应用列表" : tab == APP_AD_MISS ? appAdManagement.missedBackLabel()
                : tab == APP_ADS && appAdsParent == SKIP_MANAGEMENT ? "返回开屏管理"
                : tab == RULE_DIRECTORY && directoryParent == APP_AD_DETAIL ? "返回应用详情"
                : tab == RULE_DIRECTORY && directoryParent == APP_ADS ? "返回应用列表"
                : tab == RULE_DIRECTORY && directoryParent == TRENDS || tab == 8 && supportParent == TRENDS ? "返回处理记录"
                : tab == UPDATE_PAGE && updateParent == 3 || tab == 8 && supportParent == 3 ? primaryTab==3 ? "返回我的" : "返回使用说明"
                : tab == TRENDS && primaryTab==3 ? "返回我的"
                : tab == ACCESSIBILITY_RECOVERY && recoveryParent == SKIP_MANAGEMENT ? "返回开屏管理"
                : tab == ACCESSIBILITY_RECOVERY && recoveryParent == APP_AD_MISS ? "返回漏跳诊断"
                : tab == 4 && permissionParent != 0 ? "返回上页"
                : pageHost==PURIFY&&primaryTab==PURIFY?"返回净化":"返回首页";
        Button back = button(label, false, this::backToParentPage);
        back.setTextColor(tint(INK));
        back.setTextSize(14);
        back.setBackground(touchBackground(Color.TRANSPARENT, 12, 0x1416624c));
        android.graphics.drawable.Drawable arrow = getDrawable(R.drawable.ic_back);
        arrow.mutate().setTint(tint(INK));
        arrow.setBounds(0, 0, dp(18), dp(18));
        back.setCompoundDrawablesRelative(arrow, null, null, null);
        back.setCompoundDrawablePadding(dp(6));
        bar.addView(back, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(pageWidth(), -2);
        layout.gravity = Gravity.CENTER_HORIZONTAL;
        shell.addView(bar, layout);
    }
    private int pageWidth() {
        return getResources().getConfiguration().screenWidthDp >= 640 ? dp(560) : -1;
    }
    void render() {
        if (tab == ACCESSIBILITY_RECOVERY && !AccessibilityRecovery.supported()) tab = 0;
        int restoreY=pageScroll!=null&&renderedTab==tab?pageScroll.getScrollY():0;
        renderedTab=tab;
        syncSystemBack();
        filterStatus=null;filterCounter=null;filterButton=null;keepAliveStatus=null;adState=null;
        homeSplashStatus=null;homeSplashCount=null;homeSplashButton=null;homeOpenApp=null;homePopupStatus=null;homeCleanStatus=null;homeRecovery=null;
        homeUpdateContainer=null;shownRelease=null;updateCheckStatus=null;homePreviewStatus=null;homeMissed=null;
        shell = column();
        daily=null;emblem=null;
        shell.setBackgroundColor(tint(BG));
        shell.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                int types = WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                    types |= WindowInsets.Type.ime();
                }
                Insets safe = insets.getInsets(types);
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            } else view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(shell);
        shell.requestApplyInsets();
        boolean primary=tab==0||tab==primaryTab;
        if (!primary) pageBackBar();
        ScrollView scroll = new ScrollView(this);
        pageScroll=scroll;
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        body = column();
        body.setPadding(dp(18),dp(primary?12:4),dp(18),dp(18));
        scroll.addView(body, new FrameLayout.LayoutParams(pageWidth(), -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        shell.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        if (tab == 0) home(); else if (tab == 1) checks(); else if (tab == 2) history();
        else if(tab==PURIFY)PurifyPage.show(this);
        else if (tab == 4) permissionSetup(); else if (tab == 5) permissionHelp(); else if(tab==6) networkPage();
        else if (tab == SKIP_MANAGEMENT) splashPage(); else if (tab == POPUP_MANAGEMENT) popupPage();
        else if (tab == COMMUNITY_RULES) CommunityRulesPage.show(this);
        else if (tab == COMMUNITY_HUB) hub.show();
        else if (tab == CUSTOM_RULES) customRulesPage();
        else if (tab == APP_ADS) appAdManagement.list(); else if (tab == APP_AD_DETAIL) appAdManagement.detail();
        else if (tab == APP_AD_MISS) appAdManagement.missedAd();
        else if (tab == SYSTEM_CLEAN_PREVIEW) cleanPreviewPage.render();
        else if (tab == RULE_DIRECTORY) directoryPage.render();
        else if (tab == ACCESSIBILITY_RECOVERY) recoveryPage.render();
        else if(tab==TRENDS)DailyOverview.detail(this,trendDays,days->{trendDays=days;render();});
        else if (tab == UPDATE_PAGE && networkFilterAvailable()) releaseUpdatePage.render(newerRelease(store.cachedRelease()));
        else if(tab==8) supportPage(); else about();
        if(primary)MainNavigation.attach(this,shell,tab,this::selectPrimary);
        if(restoreY>0)scroll.post(()->scroll.scrollTo(0,restoreY));
    }
    private void selectPrimary(int target){
        if(tab==target){pageScroll.smoothScrollTo(0,0);return;}
        pageHost=0;
        primaryTab=target;
        if(target==APP_ADS)appAdsParent=0;
        if(target==RULE_DIRECTORY){directoryParent=0;directoryPage.scopeTo("");}
        showPage(target);
        if(Build.VERSION.SDK_INT<26||android.animation.ValueAnimator.areAnimatorsEnabled()){
            body.setTranslationY(dp(6));body.setAlpha(.78f);
            body.animate().translationY(0).alpha(1f).setDuration(160).start();
        }
    }
    void backToParentPage() {
        boolean fromAppDetail = tab == APP_AD_DETAIL;
        if (tab == APP_AD_MISS) appAdManagement.leaveMissedAd();
        if (tab == 4) returningFromAuthorization = false;
        tab = tab == COMMUNITY_RULES||tab==COMMUNITY_HUB ? RULE_DIRECTORY : tab == 5 ? 4 : tab == 4 ? permissionParent : tab == CUSTOM_RULES ? rulesParent
                : tab == APP_AD_DETAIL ? APP_ADS : tab == APP_AD_MISS ? appAdManagement.missedParent() : tab == APP_ADS ? appAdsParent : tab == UPDATE_PAGE ? updateParent
                : tab == ACCESSIBILITY_RECOVERY ? recoveryParent : tab == RULE_DIRECTORY ? directoryParent
                : tab == 8 ? supportParent : tab == TRENDS && primaryTab == 3 ? 3
                : tab!=PURIFY&&pageHost==PURIFY&&primaryTab==PURIFY?PURIFY:0;
        if(tab==PURIFY||tab==0)pageHost=0;
        render();
        if (fromAppDetail) appAdManagement.restoreListPosition();
        if(tab==0)primaryTab=0;
    }
    @Override public void onBackPressed() {
        if (tab != 0) backToParentPage(); else super.onBackPressed();
    }
    private void syncSystemBack() {
        if (Build.VERSION.SDK_INT < 33) return;
        if (tab == 0 && systemBack != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(systemBack);
            systemBack = null;
        } else if (tab != 0 && systemBack == null) {
            systemBack = this::backToParentPage;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, systemBack);
        }
    }
    void home() {
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.ic_app);
        mark.setBackground(shape(GREEN, 11));
        mark.setClipToOutline(true);
        android.content.res.Configuration config = getResources().getConfiguration();
        boolean compactHeader = config.screenWidthDp < 355 || config.screenWidthDp < 400 && config.fontScale >= 1.10f;
        if (!compactHeader) top.addView(mark, new LinearLayout.LayoutParams(dp(35), dp(35)));
        TextView name = heading("净屏", 25, INK);
        name.setSingleLine(true);
        LinearLayout.LayoutParams nameLayout = new LinearLayout.LayoutParams(0, -2, 1);
        nameLayout.setMarginStart(compactHeader ? 0 : dp(8));
        top.addView(name, nameLayout);
        Button help = button("使用说明", false, () -> showPage(3));
        help.setTextSize(14);
        help.setMinWidth(0);
        help.setMinimumWidth(0);
        help.setPadding(dp(5), dp(8), dp(5), dp(8));
        help.setBackground(touchBackground(Color.TRANSPARENT, 12, 0x1416624c));
        top.addView(help, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams supportLayout = new LinearLayout.LayoutParams(-2, -2);
        supportLayout.setMarginStart(dp(8));
        top.addView(supportButton(), supportLayout);
        body.addView(top);
        space(body,16);

        LinearLayout splash = card(body);
        GradientDrawable backdrop=new GradientDrawable(GradientDrawable.Orientation.BL_TR,
                new int[]{0xff0a4337,0xff075d46,0xff138258});
        backdrop.setCornerRadius(dp(27));
        splash.setBackground(backdrop);
        splash.setPaddingRelative(dp(20),dp(10),dp(20),dp(9));
        LinearLayout headline=new LinearLayout(this);
        headline.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout status=column();
        TextView category=bold("广告跳过",14,0xffc3f4dc);
        category.setLetterSpacing(.08f);
        status.addView(category);space(status,6);
        homeSplashStatus = heading("",compactHeader?24:30,Color.WHITE);
        homeSplashStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.addView(homeSplashStatus);
        headline.addView(status,new LinearLayout.LayoutParams(0,-2,1));
        emblem=new StatusEmblem(this);
        headline.addView(emblem,new LinearLayout.LayoutParams(dp(compactHeader?84:118),dp(compactHeader?87:103)));
        splash.addView(headline);
        homeSplashCount = text("",14,0xffddf3e6);
        splash.addView(homeSplashCount);
        space(splash,14);
        homeOpenApp = button("打开一个常用应用", true, () -> {
            if(store.splashEnabled()&&!store.popupEnabled())enableRecommended();
            else chooseInstalledApp(this::openInstalledApp, "请从桌面打开常用应用");
        });
        homeOpenApp.setTextColor(INK);
        homeOpenApp.setBackground(touchBackground(LIME, 14, 0x20162e24));
        homeSplashButton = button("", true, () -> {
            if(store.pausedFromWidget()){
                resumeSelected();
            }else if(!store.splashEnabled()&&!store.popupEnabled()){
                enableRecommended();
            }else if (CleanerService.get() == null
                    && PermissionAccess.state(this) == PermissionAccess.State.DISCONNECTED
                    && AccessibilityRecovery.supported()) openRecoveryPage();
            else if (CleanerService.get() == null) beginAccessibility();
            else if(store.splashEnabled()&&store.popupEnabled()){
                store.toggleFromWidget();
                SkipKeepAliveService.sync(this);
                render();
            }
            else if(!store.splashEnabled())enableAdFeatures(true,false);
            else toggleSplash();
        });
        splash.addView(homeSplashButton, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout actions = new LinearLayout(this);
        actions.addView(homeTextButton("管理开屏跳过", () -> showPage(SKIP_MANAGEMENT)),
                new LinearLayout.LayoutParams(0, -2, 1));
        homeMissed = homeTextButton("", () -> {
            if(store.splashEnabled()||store.popupEnabled())openRecentMiss();
            else if(!store.pausedFromWidget())enableAdFeatures(true,false);
        });
        actions.addView(homeMissed, new LinearLayout.LayoutParams(0, -2, 1));
        splash.addView(actions);
        if (AccessibilityRecovery.supported()) {
            homeRecovery = button("", false, this::openRecoveryPage);
            homeRecovery.setTextColor(0xffe5f1e8);
            homeRecovery.setTextSize(14);
            homeRecovery.setBackground(touchBackground(Color.TRANSPARENT, 12, 0x28ffffff));
            splash.addView(homeRecovery, new LinearLayout.LayoutParams(-1, -2));
        }
        splash.addView(homeOpenApp, new LinearLayout.LayoutParams(-1, -2));

        homeUpdateContainer = column();
        body.addView(homeUpdateContainer);
        refreshUpdateNotice();
        homePreviewStatus = button("规则试运行中 · 查看结果", false, this::showRulePreview);
        LinearLayout.LayoutParams previewLayout = new LinearLayout.LayoutParams(-1, -2);
        previewLayout.bottomMargin = dp(12);
        body.addView(homePreviewStatus, previewLayout);

        daily=new DailyOverview(this,body);
        Milestones.banner(this);

        sectionTitle("常用功能");
        LinearLayout features = card(body);
        features.setPadding(dp(9), dp(4), dp(9), dp(4));
        homePopupStatus = featureRow(features, R.drawable.ic_popup, "使用中广告", () -> showPage(POPUP_MANAGEMENT));
        featureRow(features,R.drawable.ic_add_rule,"新增规则",()->addRuleForApp(""))
                .setText("按广告上的文字创建");
        featureRow(features, R.drawable.ic_apps, "应用广告管理", this::openAppAds)
                .setText("指定应用或暂停处理");
        sectionTitle("更多工具");
        LinearLayout tools = card(body);
        tools.setPadding(dp(9), dp(4), dp(9), dp(4));
        featureRow(tools,R.drawable.ic_focus,"识别方式",()->new RecognitionPage(this).open())
                .setText(getString(R.string.recognition_mode_description,RecognitionPage.modeName(new RecognitionSettings(this).mode())));
        featureRow(tools, R.drawable.ic_rules, "精选规则", this::openRuleDirectory)
                .setText("查看来源与适配版本");
        if (networkFilterAvailable())
            filterStatus = featureRow(tools, R.drawable.ic_network, "网络广告过滤", () -> showPage(6));
        homeCleanStatus = featureRow(tools, R.drawable.ic_settings, "系统广告设置", () -> {
            CleanerService service = CleanerService.get();
            if (service != null && service.busy) service.stop();
            else if (service != null && service.systemPreview() != null) showPage(SYSTEM_CLEAN_PREVIEW);
            else chooseClean();
        });
        refreshFilter();
        refreshHome();

        LinearLayout more = card(body);
        more.setPadding(dp(16), dp(4), dp(16), dp(4));
        linkAction(more, "查看清理结果", () -> { onlyUnfinished = false; showPage(1); });
        linkAction(more, "改动记录与恢复", () -> showPage(2));
    }

    private Button supportButton() {
        Button support = button("赞赏作者", false, () -> showPage(8));
        support.setTextColor(dark()?0xffffc793:0xff863910);
        support.setTextSize(14);
        support.setPadding(dp(12), dp(6), dp(12), dp(6));
        support.setBackground(touchBackground(dark()?0xff4d3023:0xffffe3cb,24,0x1877351f));
        android.graphics.drawable.Drawable heart = getDrawable(R.drawable.ic_support);
        heart.mutate().setTint(support.getCurrentTextColor());
        heart.setBounds(0, 0, dp(18), dp(18));
        support.setCompoundDrawablesRelative(heart, null, null, null);
        support.setCompoundDrawablePadding(dp(5));
        return support;
    }

    private Button homeTextButton(String label, Runnable action) {
        Button button = button(label, false, action);
        button.setTextColor(0xffe5f1e8);
        button.setTextSize(14);
        button.setPadding(dp(2), dp(8), dp(2), dp(8));
        button.setBackground(touchBackground(Color.TRANSPARENT, 12, 0x28ffffff));
        return button;
    }

    void sectionTitle(String label) {
        space(body, 6);
        TextView heading = heading(label,17,INK);
        heading.setPaddingRelative(dp(2), 0, 0, 0);
        body.addView(heading);
        space(body, 9);
    }

    TextView featureRow(LinearLayout parent, int icon, String title, Runnable action) {
        return featureRow(parent, getDrawable(icon), title, action, false);
    }
    TextView featureRow(LinearLayout parent, android.graphics.drawable.Drawable icon, String title, Runnable action) {
        return featureRow(parent, icon, title, action, true);
    }
    private TextView featureRow(LinearLayout parent, android.graphics.drawable.Drawable icon, String title,
                                Runnable action, boolean appIcon) {
        if (parent.getChildCount() > 0) {
            View divider = new View(this);
            divider.setBackgroundColor(dark()?0xff2e3c35:0xffebefec);
            LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(-1, dp(1));
            line.setMarginStart(dp(54));
            line.setMarginEnd(dp(8));
            parent.addView(divider, line);
        }
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(62));
        row.setPaddingRelative(dp(8), dp(8), dp(8), dp(8));
        row.setBackground(touchBackground(Color.TRANSPARENT, 14, 0x1416624c));
        ImageView symbol = new ImageView(this);
        symbol.setImageDrawable(icon);
        int iconPadding = dp(appIcon ? 3 : 9);
        symbol.setPadding(iconPadding, iconPadding, iconPadding, iconPadding);
        if (!appIcon){
            symbol.setBackground(shape(tint(MINT),11));
            symbol.setColorFilter(tint(GREEN));
        }
        row.addView(symbol, new LinearLayout.LayoutParams(dp(38), dp(38)));
        LinearLayout copy = column();
        LinearLayout.LayoutParams copyLayout = new LinearLayout.LayoutParams(0, -2, 1);
        copyLayout.setMarginStart(dp(11));
        copyLayout.setMarginEnd(dp(8));
        copy.addView(bold(title, 16, INK));
        space(copy, 4);
        TextView status = text("", 13, MUTED);
        copy.addView(status);
        row.addView(copy, copyLayout);
        ImageView arrow = new ImageView(this);
        arrow.setImageResource(R.drawable.ic_next);
        arrow.setColorFilter(tint(MUTED));
        row.addView(arrow, new LinearLayout.LayoutParams(dp(18), dp(18)));
        row.setFocusable(true);
        row.setOnClickListener(view -> action.run());
        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
                info.setContentDescription(title + "，" + status.getText());
            }
        });
        for (View child : new View[]{symbol, copy, arrow}) child.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return status;
    }

    void refreshHome() {
        if (homeSplashStatus == null) return;
        CleanerService service = CleanerService.get();
        boolean connected = service != null;
        boolean busy = connected && service.busy;
        boolean splash = store.splashEnabled();
        boolean active = splash && connected;
        PermissionAccess.State access = connected ? PermissionAccess.State.READY : PermissionAccess.state(this);
        boolean popup=store.popupEnabled();
        boolean anyMode=splash||popup;
        if(daily!=null)daily.refresh();
        if(emblem!=null)emblem.connected(connected&&anyMode&&!busy);
        boolean unbound = anyMode && access == PermissionAccess.State.DISCONNECTED;
        boolean unknown = anyMode && access == PermissionAccess.State.UNKNOWN;
        updateText(homeSplashStatus, store.pausedFromWidget()?"已暂停":!anyMode ? connected?"无障碍已连接":"尚未开启" : unbound ? "开关已开启，服务未连接"
                : unknown ? "暂时无法读取系统开关" : !connected ? "无障碍开关已关闭"
                : busy ? "清理期间暂停" : "正在运行");
        String buttonLabel = store.pausedFromWidget()?"恢复广告处理":!anyMode ? "一键开启" : unbound && AccessibilityRecovery.supported() ? "检查并重新连接"
                : !connected ? "打开手机设置" : !splash ? "开启开屏跳过" : popup?"一键暂停":"暂停开屏跳过";
        if (!buttonLabel.contentEquals(homeSplashButton.getText())) {
            homeSplashButton.setText(buttonLabel);
            homeSplashButton.setTextColor(active ? 0xffe5f1e8 : INK);
            homeSplashButton.setBackground(active ? touchBackground(0x24ffffff,16,0x28ffffff)
                    : touchBackground(LIME,16,0x20162e24));
        }
        long count = store.splashCount();
        String guidance;
        if(store.pausedFromWidget())guidance="将按暂停前的选择恢复。";
        else if(unbound)guidance="等待系统重新连接。连接前不能跳过广告。";
        else if(unknown)guidance="可在手机的无障碍设置中查看净屏的开关。";
        else if(!connected&&anyMode)guidance="请在手机的无障碍设置中重新开启净屏。";
        else if(!anyMode)guidance=recommendedSummary()+(connected?"":"\n下一步，在系统中开启「净屏」无障碍。");
        else if(busy)guidance="系统设置清理结束后会继续。";
        else {
            guidance=splash&&popup?(store.swipeAdsEnabled()?"已开启开屏跳过、弹窗关闭和视频上滑":"已开启开屏跳过和弹窗关闭，视频上滑已关")
                    :splash?"仅跳过开屏广告":"使用中广告已开启";
            String last=service.latestConfirmed();
            if(!last.isEmpty())guidance+="\n刚刚关闭了"+last;
            String recovery=recentRecoveryNote();if(!recovery.isEmpty())guidance+=" "+recovery;
        }
        updateText(homeSplashCount, guidance);
        updateText(homeMissed,anyMode?"刚才没跳过":"只跳开屏");
        homeMissed.setVisibility(store.pausedFromWidget()?View.GONE:View.VISIBLE);
        updateText(homeOpenApp,popup?"打开一个常用应用":store.swipeAdsEnabled()?"同时开启弹窗和视频上滑":"开启使用中广告");
        homeOpenApp.setVisibility(active&&!busy&&(!popup||count==0)?View.VISIBLE:View.GONE);
        if (homeRecovery != null) updateText(homeRecovery, SkipKeepAliveService.recoveryRunning()
                ? "无障碍连接守护已开启" : "无障碍连接守护");
        updateText(homePopupStatus, !store.popupEnabled() ? "未开启"
                : !connected ? "待连接无障碍" : busy ? "清理期间暂停" : "运行中 · 已确认 " + store.popupCount() + " 次");
        updateText(homeCleanStatus, busy ? "任务进行中 · 点此停止"
                : connected && service.systemPreview() != null ? "查看上次预览" : store.lastRun().isEmpty()
                ? "检查推荐 · 可恢复" : "上次清理结果可查看");
        if (homePreviewStatus != null) homePreviewStatus.setVisibility(RulePreview.LOCAL.hasSession() ? View.VISIBLE : View.GONE);
    }

    private String recentRecoveryNote() {
        AccessibilityReliability.Event event = AccessibilityReliability.recentRecovery(this);
        long age = System.currentTimeMillis() - event.timeMillis;
        if (age < 0 || age >= 24 * 60 * 60_000L || event.timeMillis == 0) return "";
        if (event.kind != AccessibilityReliability.Kind.RECOVERED) return "";
        return android.text.format.DateUtils.formatDateTime(this, event.timeMillis,
                android.text.format.DateUtils.FORMAT_SHOW_TIME
                        | (android.text.format.DateUtils.isToday(event.timeMillis) ? 0
                        : android.text.format.DateUtils.FORMAT_SHOW_DATE)) + " 已恢复连接";
    }

    void chooseClean() {
        CleanerService service = CleanerService.get();
        if (service == null) { accessibility(); return; }
        if (service.busy) { toast("已有任务正在执行"); return; }
        try {
            List<Rule> candidates = new ArrayList<>(store.plan());
            for (Rule rule : store.available()) if (rule.manual) candidates.add(rule);
            chooseRules(candidates, false);
        } catch (IllegalStateException failure) {
            toast("暂时无法读取清理项目，请先查看诊断");
        }
    }

    void chooseRules(List<Rule> candidates, boolean retry) {
        List<Rule> rules = new ArrayList<>();
        List<Rule> manualRules = new ArrayList<>();
        for (Rule rule : candidates) {
            if (rule.manual) manualRules.add(rule); else rules.add(rule);
        }
        int manualCount = manualRules.size();
        if (rules.isEmpty()) {
            String message = "本机暂未找到可自动处理的项目。未适配不会被显示为已清理。";
            if (manualCount > 0) message += " 有 " + manualCount + " 项可查看手动路径。";
            AlertDialog.Builder empty = new AlertDialog.Builder(this).setTitle("暂未找到适用项目").setMessage(message)
                .setPositiveButton("查看适配范围", (d,w) -> { tab = 3; render(); })
                .setNegativeButton("返回", null);
            if (manualCount > 0) empty.setNeutralButton("查看手动项", (d,w) -> showManualRules(manualRules));
            empty.show();
            return;
        }
        String[] labels = rules.stream().map(r -> r.title + " · " + TextUtils.join("、", r.targets)).toArray(String[]::new);
        boolean[] pick = new boolean[rules.size()];
        Arrays.fill(pick, true);
        int targets = rules.stream().mapToInt(rule -> rule.targets.size()).sum();
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
                .setTitle((retry ? "重试范围" : "检查系统广告开关") + " · " + targets + " 个候选开关");
        if (manualCount > 0) dialog.setNeutralButton("手动项（" + manualCount + "）", (d,w) -> showManualRules(manualRules));
        dialog.setMultiChoiceItems(labels, pick, (d,w,checked) -> pick[w] = checked)
            .setPositiveButton(retry ? "开始重试" : "读取并预览", null).setNegativeButton("取消", null);
        AlertDialog selection = dialog.create();
        selection.setOnShowListener(ignored -> selection.getButton(AlertDialog.BUTTON_POSITIVE)
            .setOnClickListener(button -> {
                List<Rule> chosen = new ArrayList<>();
                for (int i = 0; i < pick.length; i++) if (pick[i]) chosen.add(rules.get(i));
                if (chosen.isEmpty()) { toast("请至少选择一项"); return; }
                CleanerService current = CleanerService.get();
                if (current == null) { toast("自动操作权限已断开，请重新开启"); return; }
                if (current.busy) { toast("已有任务正在执行"); return; }
                selection.dismiss();
                if (retry) current.retry(chosen); else current.previewClean(chosen);
            }));
        selection.show();
    }

    void showManualRules(List<Rule> rules) {
        String[] titles = rules.stream().map(r -> r.title + "\n" + r.explanation).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle("需手动处理的项目")
            .setItems(titles, (d,w) -> ruleDetails(rules.get(w)))
            .setNegativeButton("关闭", null).show();
    }

    boolean isUnfinished(String status) {
        return !status.equals("changed") && !status.equals("already") && !status.equals("restored");
    }

    String appGroup(Rule r) {
        if (r.notification() && !r.channelApp.isEmpty()) return r.channelApp;
        try { return getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(r.pkg, 0)).toString(); }
        catch (Exception ignored) { return r.pkg.isEmpty() ? "其他项目" : r.pkg; }
    }

    void checks() {
        header("系统广告设置", "清理结果", "逐项查看已核验的改动和未完成原因。");
        JSONArray scan;
        try { scan = store.read("scan"); }
        catch (IllegalStateException failure) { paragraph(card(body), "清理记录暂时无法读取。"); return; }
        String lastRun = store.lastRun();
        if (scan.length() == 0) {
            paragraph(card(body), lastRun.isEmpty() ? "还没有清理结果。" : lastRun);
            if (lastRun.isEmpty()) action(body, "检查系统广告设置", true, this::chooseClean);
            if (!lastRun.isEmpty()) action(body, "改动记录与恢复", false, () -> showPage(2));
            return;
        }
        int completed = 0, unfinished = 0, retryable = 0, unvisited = 0, awaitingVerification = 0;
        for (int i = 0; i < scan.length(); i++) {
            JSONObject item = scan.optJSONObject(i);
            if (item == null || item.optJSONObject("rule") == null) continue;
            String status = item.optString("status");
            if (CleanerService.unfinished(item)) retryable++;
            if (status.equals("queued")) unvisited++;
            else if (CleanerService.needsContinuation(item)) awaitingVerification++;
            if (isUnfinished(status)) unfinished++;
            else completed++;
        }
        if (completed + unfinished == 0) {
            paragraph(card(body), "这次没有可读取的清理明细。已保存的改动可从恢复记录查看。");
            action(body, "改动记录与恢复", false, () -> showPage(2));
            return;
        }
        boolean canFilter = completed > 0 && unfinished > 0;
        if (!canFilter) onlyUnfinished = false;
        LinearLayout summary = card(body);
        summary.addView(bold("已完成 " + completed + " 项 · 未完成 " + unfinished + " 项", 16, INK));
        if (!lastRun.isEmpty()) { space(summary, 6); paragraph(summary, lastRun); }
        if (unvisited > 0 || awaitingVerification > 0) {
            space(summary, 6);
            paragraph(summary, "尚未执行 " + unvisited + " 项 · 待核对 " + awaitingVerification + " 项");
        }
        if (canFilter) {
            action(body, onlyUnfinished ? "显示全部结果" : "只看未完成（" + unfinished + "）", false,
                    () -> { onlyUnfinished = !onlyUnfinished; render(); });
        }
        if (retryable > 0) {
            if (unvisited > 0 || awaitingVerification > 0)
                action(body, "继续上次清理", true, this::resumeClean);
            action(body, "重试未完成", unvisited == 0 && awaitingVerification == 0, () -> {
                if (CleanerService.get() == null) { accessibility(); return; }
                try { chooseRules(store.retryRules(), true); }
                catch (IllegalStateException failure) { toast("暂时无法读取未完成项目"); }
            });
            space(body, 16);
        }
        LinkedHashMap<String,List<JSONObject>> groups = new LinkedHashMap<>();
        for (int i = 0; i < scan.length(); i++) {
            JSONObject item = scan.optJSONObject(i);
            if (item == null || item.optJSONObject("rule") == null) continue;
            if (onlyUnfinished && !isUnfinished(item.optString("status"))) continue;
            Rule rule = new Rule(item.optJSONObject("rule"));
            groups.computeIfAbsent(appGroup(rule), key -> new ArrayList<>()).add(item);
        }
        for (Map.Entry<String,List<JSONObject>> group : groups.entrySet()) {
            body.addView(bold(group.getKey(), 16, INK));
            space(body, 8);
            for (JSONObject item : group.getValue()) {
                Rule rule = new Rule(item.optJSONObject("rule"));
                LinearLayout c = card(body);
                String label = item.optString("label");
                c.addView(bold(label.isEmpty() ? rule.title : label, 16, INK));
                space(c, 6);
                c.addView(text(rule.title + " · " + statusName(item.optString("status")), 13, GREEN));
                space(c, 6);
                paragraph(c, item.optString("message"));
                String route = item.optString("route");
                int attempts = item.optInt("attemptCount");
                if (!route.isEmpty() || attempts > 0) {
                    space(c, 5);
                    paragraph(c, (route.isEmpty() ? "" : "最近入口 " + route)
                            + (attempts > 0 ? (route.isEmpty() ? "" : " · ") + "尝试 " + attempts + " 次" : ""));
                }
                if (CleanerService.unfinished(item))
                    action(c, "重试这项", false, () -> retryCleanItem(item));
                if (item.optString("status").equals("stale_preview"))
                    action(c, "重新检查系统开关", false, this::chooseClean);
                action(c, "查看原设置路径", false, () -> ruleDetails(rule));
            }
        }
        action(body, "改动记录与恢复", false, () -> { tab = 2; render(); });
    }
    private void resumeClean() {
        CleanerService service = CleanerService.get();
        if (service == null) { accessibility(); return; }
        if (service.busy) { toast("已有任务正在执行"); return; }
        List<Rule> remaining;
        try { remaining = store.resumeRules(); }
        catch (IllegalStateException failure) { toast("暂时无法读取上次的进度"); return; }
        if (remaining.isEmpty()) { toast("本机暂未找到可继续的项目"); return; }
        int targets = remaining.stream().mapToInt(rule -> rule.targets.size()).sum();
        new AlertDialog.Builder(this).setTitle("继续上次清理？")
                .setMessage("会核对上次中断的操作，再处理 " + targets + " 个候选开关。已完成项保留在结果中。")
                .setPositiveButton("继续", (dialog, which) -> {
                    CleanerService current = CleanerService.get();
                    if (current == null) { accessibility(); return; }
                    if (current.busy) { toast("已有任务正在执行"); return; }
                    current.resume(remaining);
                }).setNegativeButton("取消", null).show();
    }
    private void retryCleanItem(JSONObject item) {
        if (CleanerService.get() == null) { accessibility(); return; }
        try {
            List<Rule> targets = store.retrySelection(item);
            if (targets.isEmpty()) toast("本机暂未找到可重试的对应开关");
            else chooseRules(targets, true);
        } catch (IllegalStateException failure) { toast("暂时无法读取对应开关"); }
    }
    String statusName(String status) {
        switch (status) {
            case "available": return "可调整";
            case "already": return "已是目标状态";
            case "changed": return "已核验";
            case "restored": return "已恢复";
            case "missing": return "未找到";
            case "queued": return "尚未执行";
            case "checking": return "检查未完成";
            case "verify": return "需要核对开关状态";
            case "blocked": return "需要手动处理";
            case "skipped": return "已跳过";
            case "stale_preview": return "设置已变化，需重新预览";
            case "failed": return "未完成";
            case "pending": case "unknown": return "结果待核对";
            case Store.NOT_APPLIED: return "未执行改动";
            case "restoring": case "restore_failed": return "恢复待核对";
            default: return status;
        }
    }
    void history() {
        header("系统广告设置", "改动记录与恢复", "核对每项改动，按需恢复原始状态。");
        JSONArray journal;
        List<JSONObject> restorable;
        try {
            journal = store.read("journal");
            restorable = store.restorable();
        } catch (IllegalStateException failure) {
            paragraph(card(body), "改动记录暂时无法读取。自动恢复已停止。");
            return;
        }
        Set<String> restorableIds = new HashSet<>();
        for (JSONObject entry : restorable) restorableIds.add(entry.optString("id"));
        if (journal.length() == 0) {
            LinearLayout empty = card(body);
            empty.addView(bold("还没有改动记录", 18, INK));
            space(empty, 8);
            paragraph(empty, "清理后，这里会显示每个开关的状态及恢复入口。");
        }
        if (!restorable.isEmpty()) {
            action(body, "恢复全部（" + restorable.size() + " 项）", false, () -> confirmRestoreAll(restorable));
            space(body, 16);
        }
        for (int i = journal.length() - 1; i >= 0; i--) {
            JSONObject item = journal.optJSONObject(i);
            if (item == null || item.optJSONObject("rule") == null) continue;
            Rule rule = new Rule(item.optJSONObject("rule"));
            LinearLayout c = card(body);
            c.addView(bold(item.optString("label"), 17, INK));
            space(c, 6);
            String source = appGroup(rule);
            paragraph(c, source.equals(rule.title) || rule.title.startsWith(source + " · ")
                    ? rule.title : source + " · " + rule.title);
            space(c, 6);
            String status = item.optString("status");
            String before = item.optBoolean("before") ? "开" : "关";
            String after = item.optBoolean("after") ? "开" : "关";
            paragraph(c, status.equals("restored") || Store.NOT_APPLIED.equals(status)
                    ? "原值：" + before + " · " + statusName(status)
                    : before + " → " + after + " · " + statusName(status));
            space(c, 6);
            paragraph(c, new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(item.optLong("time")))
                    + " · " + item.optString("message"));
            if (restorableIds.contains(item.optString("id"))) action(c, "恢复原始状态", false, () -> confirmRestore(item));
            action(c, "查看原设置路径", false, () -> ruleDetails(rule));
        }
        action(body, "诊断报告", false, this::diagnostics);
    }

    void confirmRestore(JSONObject item) {
        if (CleanerService.get() == null) { accessibility(); return; }
        String before = item.optBoolean("before") ? "开" : "关";
        new AlertDialog.Builder(this).setTitle("恢复「" + item.optString("label") + "」")
            .setMessage("将核对当前状态，再尝试恢复为「" + before + "」。系统更新或路径变化时会停止，并保留手动路径。")
            .setPositiveButton("检查并恢复", (d,w) -> {
                CleanerService service = CleanerService.get();
                if (service == null) { toast("自动操作权限已断开，请重新开启"); return; }
                if (service.busy) { toast("已有任务正在执行"); return; }
                service.restore(item);
            }).setNegativeButton("取消", null).show();
    }

    void confirmRestoreAll(List<JSONObject> entries) {
        if (CleanerService.get() == null) { accessibility(); return; }
        new AlertDialog.Builder(this).setTitle("恢复全部改动？")
            .setMessage("将逐项检查并尝试恢复 " + entries.size() + " 项的原始状态。无法确认的项目会跳过，请保持屏幕亮起。")
            .setPositiveButton("检查并恢复", (d,w) -> {
                CleanerService service = CleanerService.get();
                if (service == null) { toast("自动操作权限已断开，请重新开启"); return; }
                if (service.busy) { toast("已有任务正在执行"); return; }
                service.restoreAll(entries);
            }).setNegativeButton("取消", null).show();
    }

    void diagnostics() {
        String compact;
        try { compact = store.compactDiagnosticReport(); }
        catch (IllegalStateException failure) { toast("本地记录无法读取，报告未生成"); return; }
        LinearLayout content = skipDialogContent();
        paragraph(content, "简要报告包含系统版本、授权状态和最近一次清理结果。完整报告还包含构建标识和历史改动。");
        TextView preview = text(compact, 13, INK);
        preview.setTypeface(Typeface.MONOSPACE);
        preview.setTextIsSelectable(true);
        historyToggle(content, "查看完整报告", false, detailed -> {
            try { preview.setText(detailed ? store.exportText() : compact); }
            catch (IllegalStateException failure) {
                preview.setText(compact);
                toast("完整报告暂时无法读取，当前显示简要报告");
            }
        });
        content.addView(preview);
        new AlertDialog.Builder(this).setTitle("预览诊断报告").setView(scrollDialogContent(content))
                .setPositiveButton("复制报告", (dialog, which) -> copyDiagnosticText("净屏诊断报告", preview.getText().toString()))
                .setNeutralButton("导出文件", (dialog, which) -> saveDiagnosticFile(preview.getText().toString()))
                .setNegativeButton("关闭", null).show();
    }
    void saveSample(String json){ saveDiagnosticFile(json,"application/json","净屏-页面样本.json"); }
    void saveDiagnosticFile(String report){saveDiagnosticFile(report,"text/plain","净屏-诊断报告.txt");}
    private void saveDiagnosticFile(String report,String type,String title) {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(type)
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, title);
        try {
            pendingDiagnosticReport = report;
            startActivityForResult(intent, 20);
        } catch (ActivityNotFoundException | SecurityException failure) {
            pendingDiagnosticReport = null;
            toast("此设备无法打开文件保存窗口，可以复制报告");
        }
    }
    void copyDiagnosticText(String title, String report) {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard == null) { toast("剪贴板暂不可用"); return; }
        ClipData clip = ClipData.newPlainText(title, report);
        if (Build.VERSION.SDK_INT >= 33) {
            PersistableBundle extras = new PersistableBundle();
            extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
            clip.getDescription().setExtras(extras);
        }
        try {
            clipboard.setPrimaryClip(clip);
            toast("已复制诊断");
        } catch (RuntimeException failure) { toast("暂时无法复制此报告"); }
    }
    void launchDiagnostics() {
        launchDiagnostics(null, "");
    }
    void launchDiagnostics(String pkg, String appName) {
        SkipDiagnostics session = SkipDiagnostics.LOCAL;
        String report = pkg == null || session.targets(pkg)
                ? session.summary(CleanerService.get() != null, store.splashEnabled()) : "";
        if (report.isEmpty()) {
            if (pkg != null) {
                startAppDiagnostic(pkg, appName);
                return;
            }
            new AlertDialog.Builder(this).setTitle("开屏漏跳诊断")
                    .setMessage("选择一个应用，查看它的开屏广告为什么没有跳过。结果会在手机内存中保留 5 分钟，可以查看和复制。")
                    .setPositiveButton("选择应用", (d, w) -> chooseDiagnosticApp())
                    .setNegativeButton("取消", null).show();
            return;
        }
        AlertDialog.Builder result = new AlertDialog.Builder(this)
                .setTitle(pkg == null ? "开屏诊断结果" : appName + " · 开屏诊断")
                .setMessage(report)
                .setPositiveButton("复制摘要", (d, w) -> {
                    if (pkg == null ? !session.hasSession() : !session.targets(pkg)) {
                        toast("诊断已过期，请重新开始");
                        return;
                    }
                    copyDiagnosticText("净屏开屏诊断", report);
                });
        if (pkg == null) {
            result.setNeutralButton("重新选择应用", (d, w) -> chooseDiagnosticApp())
                    .setNegativeButton("结束并清除", (d, w) -> session.clear());
        } else {
            result.setNeutralButton("结束诊断", (d, w) -> { if (session.targets(pkg)) session.clear(); })
                    .setNegativeButton("关闭", null);
        }
        result.show();
    }
    private void chooseDiagnosticApp() {
        chooseInstalledApp(pkg -> startAppDiagnostic(pkg, launcherApps().getOrDefault(pkg, pkg)),
                "找不到可供诊断的应用");
    }
    private void startAppDiagnostic(String pkg, String appName) {
        Runnable start = () -> SkipDiagnostics.startLocal(pkg, store.packageVersion(pkg));
        new AlertDialog.Builder(this).setTitle(appName + " · 开屏漏跳诊断")
                .setMessage("打开应用，等开屏结束后回到这里查看结果。诊断结果保留 5 分钟。")
                .setPositiveButton("开始并打开", (d, w) -> { start.run(); openInstalledApp(pkg); })
                .setNeutralButton("稍后打开", (d, w) -> start.run())
                .setNegativeButton("取消", null).show();
    }
    void openInstalledApp(String pkg) {
        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch != null) { startActivity(launch); return; }
        } catch (ActivityNotFoundException | SecurityException ignored) { }
        toast("请从桌面打开应用");
    }
    void historyToggle(LinearLayout card, String title, boolean enabled, java.util.function.Consumer<Boolean> save) {
        Switch toggle = new Switch(this);
        toggle.setText(title);
        toggle.setTextColor(tint(INK));
        toggle.setTextSize(16);
        toggle.setMinHeight(dp(48));
        toggle.setSwitchPadding(dp(12));
        int[][] states = {{android.R.attr.state_checked}, {}};
        android.content.res.ColorStateList trackColors=new android.content.res.ColorStateList(states,dark()
                ?new int[]{0xff1bb27d,0xff60736b}:new int[]{GREEN,0xff98ada5});
        // Switch subtracts drawable padding when it positions the thumb. Draw
        // the rim inside the circle so it stays visible on a white surface.
        GradientDrawable thumb=shape(Color.WHITE,14);
        thumb.setSize(dp(26),dp(26));
        thumb.setStroke(dp(2.5f),trackColors);
        GradientDrawable track=shape(0xff9caeaa,14);
        track.setSize(dp(52),dp(26));
        toggle.setSwitchMinWidth(dp(52));
        toggle.setThumbTintList(null);
        toggle.setThumbDrawable(thumb);
        toggle.setTrackDrawable(track);toggle.setSplitTrack(false);
        toggle.setTrackTintList(trackColors);
        toggle.setPaddingRelative(0, dp(8), 0, dp(8));
        toggle.setGravity(Gravity.CENTER_VERTICAL);
        toggle.setChecked(enabled);
        toggle.setOnCheckedChangeListener((button, checked) -> save.accept(checked));
        card.addView(toggle, new LinearLayout.LayoutParams(-1, -2));
    }
    void about() {
        boolean network = networkFilterAvailable();
        boolean channels = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O;
        String edition="净屏 "+store.appVersion()+(network?" · 完整版":" · 纯离线版");
        header("",primaryTab==3?"我的":"使用说明",primaryTab==3?"":edition);
        if(primaryTab==3){
            LinearLayout intro=card(body);
            intro.setBackground(touchBackground(dark()?0xff193e31:0xffdef4e9,22,0x25188162));
            intro.setOnClickListener(v->showPage(8));intro.setFocusable(true);
            LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);
            ImageView logo=new ImageView(this);logo.setImageResource(R.drawable.ic_app);
            logo.setBackground(shape(GREEN,15));logo.setClipToOutline(true);
            row.addView(logo,new LinearLayout.LayoutParams(dp(52),dp(52)));
            LinearLayout brand=column();brand.setPaddingRelative(dp(14),0,0,0);
            brand.addView(bold(edition,17,INK));space(brand,5);
            brand.addView(text("免费开源  ·  支持维护  ›",14,GREEN));
            row.addView(brand,new LinearLayout.LayoutParams(0,-2,1));intro.addView(row);
            LinearLayout essentials=card(body);
            linkAction(essentials,"开启指南",()->QuickStartGuide.show(this,false));
            linkAction(essentials,"处理记录与趋势",()->showPage(TRENDS));
            linkAction(essentials,"运行诊断与耗电",()->ServiceHealth.open(this));
            linkAction(essentials,"添加桌面小组件",()->ScreenWidget.pin(this));
            linkAction(essentials,"选择识别方式",()->new RecognitionPage(this).open());
            linkAction(essentials,"赞赏作者",()->showPage(8));
            linkAction(essentials,"查看源码与更新记录",()->openUpdateLink(ReleaseUpdates.repositoryUri()));
        }
        LinearLayout visibility=card(body);
        historyToggle(visibility,"在最近任务中隐藏",store.hideRecents(),hidden->{
            if(setRecentVisibility(hidden))store.setHideRecents(hidden);
            else toast("系统未能修改最近任务设置，请重新打开净屏再试。");
            render();
        });
        paragraph(visibility,"只隐藏净屏的任务卡片。仍可从桌面打开，在这里恢复显示。");
        LinearLayout capability = card(body);
        capability.addView(bold("净屏能做什么", 18, INK));
        space(capability, 8);
        paragraph(capability, "跳过开屏、处理广告弹窗，按需关闭系统推荐。" + (network ? "也可开启网络广告过滤。" : ""));
        linkAction(capability, "查看本机处理统计", this::showObservedSessions);
        linkAction(capability, "了解处理范围", () -> new AlertDialog.Builder(this).setTitle("处理范围")
                .setMessage("开屏与弹窗\n识别明确的广告控件，按内置和本机规则处理。微信与 QQ 原图辅助可在开屏管理中单独开启。"
                        + "\n\n系统广告设置\n检查已匹配的推荐开关" + (channels ? "和营销通知渠道" : "")
                        + "，保留可核对的改动记录。"
                        + (channels ? "" : "营销通知渠道检查适用于 Android 8.0 及以上。")
                        + (network ? "\n\n网络过滤\n拦截本地规则中的广告域名。视频内嵌、同域名、缓存或应用自带加密 DNS 的广告可能保留。" : "")
                        + "\n\n适用系统\n支持 Android 7.0 及以上。不同厂商和版本的设置路径可能变化，原生鸿蒙无法安装此安卓应用。")
                .setPositiveButton("知道了", null).show());

        LinearLayout privacy = card(body);
        privacy.addView(bold("数据留在你的手机", 18, INK));
        space(privacy, 8);
        paragraph(privacy, "开屏与弹窗在本机处理，无账号、统计分析或自动上报。"
                + (network ? "网络过滤使用当前网络的 DNS。" : "纯离线版没有联网权限。"));
        historyToggle(privacy, "保留开屏与弹窗明细", store.keepsSkipDetails(), store::setKeepSkipDetails);
        if (network) historyToggle(privacy, "保留最近拦截域名", new FilterStore(this).keepsDomainDetails(),
                enabled -> AdFilterService.setKeepDomainDetails(this, enabled));
        else if(new FilterStore(this).keepsDomainDetails()){
            linkAction(privacy,"清除完整版留下的域名明细",()->new AlertDialog.Builder(this)
                    .setTitle("清除域名明细？")
                    .setMessage("一并关闭域名记录。累计次数、拦截和放行名单都会保留。")
                    .setNegativeButton("取消",null)
                    .setPositiveButton("清除",(d,w)->{AdFilterService.setKeepDomainDetails(this,false);render();}).show());
        }
        linkAction(privacy, "查看数据与隐私说明", () -> new AlertDialog.Builder(this).setTitle("数据与隐私")
                .setMessage("开屏、弹窗与自定义规则在这台设备上运行，没有账号、分析服务或自动上报。"
                        + (network ? "\n\n网络过滤会把放行的查询交给当前网络的 DNS。应用更新及官方规则从 GitHub 检查。社区订阅默认手动检查；为某个来源开启每日检查后，净屏会从该地址获取规则。只有你点击生成 AI 规则时，才会向你填写的服务发送目标包名和描述；密钥不会保存在净屏。" : "\n\n纯离线版没有 Android 联网权限。")
                        + "\n\n近 30 天按日统计，应用排行随明细开关启用。关闭时清除已有明细，保留合计。系统设置的恢复记录保存在本机。"
                        + "\n\n增强模式只在你逐个授权的应用内临时核对疑似广告画面，不保存或上传截图。控件记忆可在识别方式里单独关闭并清除。"
                        + "\n\n诊断由你手动开启，先预览，再决定是否复制或导出。")
                .setPositiveButton("知道了", null).show());
        LinearLayout help = card(body);
        help.addView(bold("权限与工具", 18, INK));
        if(primaryTab!=3)linkAction(help,"运行诊断与耗电",()->ServiceHealth.open(this));
        linkAction(help, "权限与帮助", this::accessibility);
        if (channels) linkAction(help, "通知渠道检查", this::notificationPermission);
        linkAction(help, "开屏漏跳诊断", this::launchDiagnostics);
        linkAction(help, "诊断报告", this::diagnostics);
        if (channels) linkAction(help, "清除通知渠道缓存", () -> new AlertDialog.Builder(this)
                .setTitle("清除渠道缓存？").setMessage("不会改变任何通知设置。通知访问权限仍开启时，后续出现的渠道会重新记录。")
                .setPositiveButton("清除", (d,w) -> { store.save("channels", new JSONArray()); toast("已清除渠道缓存"); })
                .setNegativeButton("取消", null).show());

        LinearLayout updates = card(body);
        updates.addView(bold("应用更新", 18, INK));
        if (network) {
            space(updates, 8);
            paragraph(updates, "有新版本时在首页提醒，也可以手动检查。");
            updateCheckStatus = text("", 13, MUTED);
            updates.addView(updateCheckStatus);
            refreshUpdateCheckStatus();
            historyToggle(updates, "自动提示新版本", store.updateChecksEnabled(), enabled -> {
                store.setUpdateChecksEnabled(enabled);
                if (enabled) checkForUpdates(false);
            });
            if (newerRelease(store.cachedRelease()) != null) linkAction(updates, "查看更新", this::showAvailableRelease);
            linkAction(updates, "检查更新", () -> checkForUpdates(true));
        } else {
            paragraph(updates, "纯离线版可以在浏览器中查看新版本。");
            linkAction(updates, "打开 GitHub 下载页", () -> openUpdateLink(ReleaseUpdates.repositoryUri()));
        }

        LinearLayout local = card(body);
        local.addView(bold("本机适配", 18, INK));
        space(local, 10);
        local.addView(bold(store.deviceName(), 15, INK));
        space(local, 4);
        paragraph(local, store.deviceDescription());
        space(local, 8);
        paragraph(local, "可尝试 " + store.available().size() + " 组适用规则。不同品牌和系统版本可能改变页面，厂商路径仍需实机验证。");
        linkAction(local, "打开系统隐私设置", () -> {
            if (!PermissionAccess.openPrivacySettings(this::startActivity))
                toast("请从系统设置搜索「隐私」");
        });
        action(local, "查看全部参考路径", false, () -> {
            List<Rule> rules = store.allRules();
            String[] titles = rules.stream().map(r -> TextUtils.join("/", r.brands) + " · " + r.title).toArray(String[]::new);
            new AlertDialog.Builder(this).setTitle("参考路径").setItems(titles, (d,w) -> ruleDetails(rules.get(w)))
                    .setNegativeButton("关闭", null).show();
        });
        LinearLayout credits = card(body);
        credits.addView(bold("开源与许可", 18, INK));
        space(credits, 8);
        paragraph(credits, "感谢开源规则与项目的支持。");
        linkAction(credits, "系统规则 · MIT", () -> new AlertDialog.Builder(this).setTitle("MIT · android-ad-cleaner")
                .setMessage(store.asset("upstream-license.txt")).setPositiveButton("关闭", null).show());
        linkAction(credits,"网络规则 · Unlicense",()->new AlertDialog.Builder(this).setTitle("Block List Project · Unlicense").setMessage(store.asset("dns-license.txt")).setPositiveButton("关闭",null).show());
        linkAction(credits,"开屏规则 · MIT",()->new AlertDialog.Builder(this).setTitle("ganlinte/GKD-subscription · MIT").setMessage(store.asset("splash-license.txt")).setPositiveButton("关闭",null).show());
        linkAction(credits,"支持作者",()->showPage(8));
    }
    void ruleDetails(Rule rule) {
        StringBuilder details = new StringBuilder(rule.explanation).append("\n\n处理范围：\n")
                .append(TextUtils.join("、", rule.targets)).append("\n\n手动路径：\n");
        details.append(rule.pathDescription());
        details.append("\n\n来源：").append(rule.source.isEmpty() ? "本机已出现的通知渠道" : rule.source)
                .append("\n自动恢复需要原页面仍可访问；应用升级可能改变路径。");
        new AlertDialog.Builder(this).setTitle(rule.title).setMessage(details)
                .setPositiveButton("打开设置入口", (d,w) -> openRule(rule))
                .setNegativeButton("关闭", null).show();
    }
    void openRule(Rule rule) {
        if (rule.notification()) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                toast("此系统没有单独的通知渠道设置");
                return;
            }
            if (tryOpenRule(new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, rule.pkg).putExtra(Settings.EXTRA_CHANNEL_ID, rule.channelId))) return;
        } else for (Route route : rule.routes) {
            if (!route.skipWhenPackagePresent.isEmpty() && Route.installed(this, route.skipWhenPackagePresent)) continue;
            if (!route.pkg.equals(route.foreground) && !Route.installed(this, route.foreground)) continue;
            if (tryOpenRule(route.launchIntent(this))) return;
        }
        toast("此入口无法直接打开，请按路径手动进入");
    }
    boolean tryOpenRule(Intent intent) {
        if (intent == null) return false;
        try { startActivity(intent); return true; }
        catch (ActivityNotFoundException | SecurityException failure) { return false; }
    }
    private boolean isAccessibilityPermissionPage() {
        return tab == 4 || tab == 5;
    }
    void showObservedSessions() {
        long safe=store.sessionValue("SAFE_EXIT"), attempted=store.sessionValue("ATTEMPTED"),
                closed=store.sessionValue("CLOSED");
        long seen=store.sessionValue("DETECTED"), noExit=store.sessionValue("NO_SAFE_EXIT"), unknown=store.sessionValue("UNCERTAIN");
        String label="从 3.0.0 起按观察到的广告计数。同一次广告重复扫描只计一次。"
                +"\n\n观察到广告："+store.sessionValue("DETECTED")
                +"\n匹配到出口："+store.sessionValue("MATCHED")+"\n有可操作出口："+safe
                +"\n发起操作："+attempted+"\n系统接受操作："+store.sessionValue("ACCEPTED")
                +"\n操作后确认关闭："+closed+"\n有倒计时证据的提前关闭："+store.sessionValue("EARLY")
                +"\n观察期间未发现安全出口："+store.sessionValue("NO_SAFE_EXIT")
                +"\n离开时结果仍不确定："+unknown+"\n仍在观察或观察被中断："+Math.max(0,seen-closed-noExit-unknown)
                +"\n动作被拒："+store.sessionValue("ACTION_FAILED")+" · 目标仍可见："+store.sessionValue("STILL_VISIBLE")
                +"\n\n用户补充：自然结束 "+store.sessionValue("NATURAL_REPORTED")
                +" · 手动关闭 "+store.sessionValue("MANUAL_REPORTED")+" · 误点 "+store.sessionValue("MISCLICK_REPORTED")
                +(closed==0?"":"\n从发现出口到确认关闭，平均 "+store.sessionValue("LATENCY_TOTAL_MS")/closed+" 毫秒。")
                +"\n\n完全漏检的广告不会进入这些数字。";
        new AlertDialog.Builder(this).setTitle("本机处理统计").setMessage(label).setPositiveButton("完成",null).show();
    }
    void accessibility() {
        if (!isAccessibilityPermissionPage()) permissionParent = tab;
        showPage(4);
    }
    private void beginAccessibility() {
        accessibility();
        openAccessibilitySettings();
    }
    void permissionSetup() {
        PermissionAccess.State state = PermissionAccess.state(this);
        header("", "无障碍授权", "");
        LinearLayout status = card(body);
        status.addView(bold(PermissionAccess.title(state), 18, GREEN));
        space(status, 10);
        paragraph(status, PermissionAccess.hint(state));
        space(status, 12);
        paragraph(status, "授权后，净屏可读取并操作屏幕控件，用于你发起的设置清理和你开启的开屏跳过、弹窗处理及原图辅助。可随时在系统设置撤销授权。");
        String primaryAction = state == PermissionAccess.State.READY ? "完成" : "打开手机设置";
        action(status, primaryAction, true,
                () -> { if (PermissionAccess.state(this) == PermissionAccess.State.READY) backToParentPage();
                        else openAccessibilitySettings(); });
        if (state == PermissionAccess.State.READY) {
            action(status, "测试本机点击", false, () -> LocalConnectionCheck.show(this));
            action(status, "管理系统授权", false, this::openAccessibilitySettings);
        }
        action(status, "开启遇到问题", false, () -> { tab = 5; render(); });

        if (networkFilterAvailable()) paragraph(body, "只使用网络过滤时，无需此权限。");
    }
    void openAccessibilitySettings() {
        boolean waiting = PermissionAccess.state(this) != PermissionAccess.State.READY;
        PermissionAccess.Destination destination = PermissionAccess.openAccessibility(this, this::startActivity);
        returningFromAuthorization = isAccessibilityPermissionPage() && waiting
                && destination != PermissionAccess.Destination.UNAVAILABLE;
        if (destination == PermissionAccess.Destination.ACCESSIBILITY)
            toast(waiting ? "请找到「净屏」并开启服务，完成后返回" : "请找到「净屏」管理服务");
        else if (destination == PermissionAccess.Destination.SETTINGS)
            toast("此系统未提供直达入口，请在设置中搜索「无障碍」，找到净屏");
        else if (destination == PermissionAccess.Destination.UNAVAILABLE)
            toast("无法打开系统设置，请手动打开设置并搜索「无障碍」");
    }
    private boolean completeAuthorization(PermissionAccess.State state) {
        if (!returningFromAuthorization || !isAccessibilityPermissionPage()
                || state != PermissionAccess.State.READY) return false;
        returningFromAuthorization = false;
        showPage(permissionParent);
        toast("无障碍已连接");
        return true;
    }
    void permissionHelp() {
        header("权限帮助", "按你看到的情况处理", "适用于支持的 Android 设备；净屏不会自动解除系统限制。");
        LinearLayout restricted = card(body);
        restricted.addView(bold("系统提示受限", 18, INK));
        space(restricted, 10);
        paragraph(restricted, PermissionAccess.restrictedHelp());
        action(restricted, "打开净屏应用详情", false, this::openOwnAppInfo);
        LinearLayout missing = card(body);
        missing.addView(bold("没有解除入口", 18, INK));
        space(missing, 10);
        if (networkFilterAvailable() && PermissionAccess.showColorOsNotificationHelp()) {
            paragraph(missing, "若「权限管理」灰显并写着「未请求任何权限」，可尝试允许净屏发送网络过滤状态通知，再回到应用详情检查权限管理。是否出现解除入口由系统决定，此步骤仍待 ColorOS 实机验证。若覆盖安装后仍被拦截，可跳过重复安装。");
            if (PermissionAccess.needsNotificationPermission(this)) {
                action(missing, "申请过滤状态通知", false, () -> requestPermissions(
                        new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, COLOROS_FILTER_NOTIFICATIONS));
            } else {
                action(missing, "重新检查权限管理", false, this::openOwnAppInfo);
            }
        }
        if (networkFilterAvailable()) {
            paragraph(missing, "若系统始终没有提供解除入口，可以先使用独立的网络过滤。它拦截部分广告域名，开屏跳过和设置清理仍需要无障碍权限。");
            action(missing,"使用网络过滤",true,()->{tab=6;render();});
        }
        action(missing, "保存当前安装包", false, this::saveInstalledApk);
        action(missing, "查看并复制诊断", false, this::diagnostics);
        LinearLayout disconnected = card(body);
        disconnected.addView(bold("开关已开，仍无法清理", 18, INK));
        space(disconnected, 10);
        paragraph(disconnected, "先返回净屏稍等系统连接。若一直显示服务未连接，可在系统中关闭净屏服务后重新开启，再返回检查。仍未恢复时再尝试重启手机。\n\n关闭服务会中断正在进行的任务；重新连接后由你决定是否继续。");
        action(disconnected, "打开无障碍设置", false, this::openAccessibilitySettings);
    }
    void openOwnAppInfo() {
        if (!PermissionAccess.openAppInfo(this, this::startActivity))
            toast("请长按桌面的净屏图标，打开应用信息或应用详情");
    }
    void saveInstalledApk() {
        // This release is a single APK. A split installation cannot be reinstalled from its base alone.
        if (getApplicationInfo().splitSourceDirs != null && getApplicationInfo().splitSourceDirs.length > 0) {
            toast("当前是分包安装，请使用原下载渠道的完整安装包");
            return;
        }
        new AlertDialog.Builder(this).setTitle("保存原签名安装包")
                .setMessage("将当前版本保存到你选择的位置，建议选择「下载」。然后打开手机自带文件管理，找到这个 APK 并覆盖安装。\n\n无需卸载，现有记录会保留。安装与授权仍由系统确认，此方法不保证解除限制。")
                .setPositiveButton("选择保存位置", (d,w) -> {
                    try {
                        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                                .addCategory(Intent.CATEGORY_OPENABLE)
                                .setType("application/vnd.android.package-archive")
                                .putExtra(Intent.EXTRA_TITLE, "ClearScreen-" + store.appVersion() + ".apk"), 21);
                    } catch (ActivityNotFoundException | SecurityException e) {
                        toast("此系统无法打开文件保存窗口，请使用原下载渠道的 APK");
                    }
                }).setNegativeButton("取消", null).show();
    }
    void notificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        new AlertDialog.Builder(this).setTitle("发现营销通知渠道")
                .setMessage("系统的通知访问权限可以访问通知内容；净屏只提取应用名、渠道名称和渠道标识，在本机筛选候选项，不存储正文、不上传、不自动清除通知。\n\n只能发现已出现过的通知渠道，不代表手机上全部渠道。")
                .setPositiveButton("前往授权", (d,w) -> {
                    if (!PermissionAccess.openNotificationAccess(this::startActivity))
                        new AlertDialog.Builder(this).setTitle("暂时无法打开通知访问")
                                .setMessage("系统没有提供此入口，或禁止当前应用打开它。请在手机设置中搜索「通知使用权」或「通知访问权限」，选择净屏。\n\n若系统明确提示未知来源应用受限，可查看权限帮助；营销通知检查是可选功能，不影响网络过滤。")
                                .setPositiveButton("查看权限帮助", (dialog,which) -> {
                                    if (!isAccessibilityPermissionPage()) permissionParent = tab;
                                    showPage(5);
                                })
                                .setNegativeButton("暂不开启", null).show();
                })
                .setNegativeButton("取消", null).show();
    }
    void toast(String value) { Toast.makeText(this, value, Toast.LENGTH_LONG).show(); }
    boolean networkFilterAvailable() { return getResources().getBoolean(R.bool.network_filter_available); }
    private ReleaseUpdates.Info newerRelease(ReleaseUpdates.Info release) {
        long installed = store.packageVersion(getPackageName());
        return release != null && installed >= 0 && release.versionCode > installed ? release : null;
    }
    private void refreshUpdateNotice() {
        if (homeUpdateContainer == null) return;
        ReleaseUpdates.Info release = store.updateChecksEnabled() ? newerRelease(store.cachedRelease()) : null;
        if ((release == null && shownRelease == null) || (release != null && shownRelease != null
                && release.versionCode == shownRelease.versionCode && release.versionName.equals(shownRelease.versionName)
                && release.notes.equals(shownRelease.notes))) return;
        shownRelease = release;
        homeUpdateContainer.removeAllViews();
        if (release == null) return;
        LinearLayout update = card(homeUpdateContainer);
        update.addView(bold("净屏 " + release.versionName + " 可更新", 17, INK));
        linkAction(update, "查看更新", this::showAvailableRelease);
    }
    private void refreshUpdateCheckStatus() {
        if (updateCheckStatus == null) return;
        long last = store.lastUpdateCheck();
        String status = UPDATE_RUNNING.get() ? "正在检查更新"
                : last == 0 ? "尚未成功检查" : "最近成功检查 "
                + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
                        .format(new Date(last));
        updateText(updateCheckStatus, status);
    }
    private void checkForUpdates(boolean manual) {
        if (!networkFilterAvailable() || (!manual && !store.updateChecksEnabled())) return;
        long now = System.currentTimeMillis();
        if (!manual && (withinUpdateInterval(now, store.lastUpdateCheck(), UPDATE_INTERVAL_MS)
                || withinUpdateInterval(now, store.lastUpdateAttempt(), UPDATE_RETRY_INTERVAL_MS))) return;
        if (!UPDATE_RUNNING.compareAndSet(false, true)) { if (manual) toast("正在检查更新"); return; }
        store.noteUpdateAttempt(now);
        refreshUpdateCheckStatus();
        if (manual) toast("正在检查更新");
        View manualRequestPage = manual ? body : null;
        Store updateStore = store;
        new Thread(() -> {
            ReleaseUpdates.Info release = null;
            try {
                release = ReleaseUpdates.fetch();
                updateStore.cacheRelease(release);
                updateStore.noteUpdateCheck(System.currentTimeMillis());
            }
            catch (java.io.IOException | SecurityException ignored) { }
            finally { UPDATE_RUNNING.set(false); }
            ReleaseUpdates.Info result = release;
            runOnUiThread(() -> applyUpdateCheckResult(manualRequestPage, result));
        }, "clearscreen-update").start();
    }
    void applyUpdateCheckResult(View manualRequestPage, ReleaseUpdates.Info result) {
        MainActivity active = updateScreen.get();
        if (active != null) {
            active.refreshUpdateCheckStatus();
            active.refreshUpdateNotice();
            if (active.tab == UPDATE_PAGE && result != null) active.render();
        }
        if (manualRequestPage == null || manualRequestPage != body || !inForeground || isFinishing() || isDestroyed()) return;
        if (result == null) toast("暂时无法读取 GitHub 版本，请稍后重试");
        else if (newerRelease(result) == null) toast("已是当前发布版本");
        else showAvailableRelease();
    }
    private static boolean withinUpdateInterval(long now, long last, long interval) {
        return last > 0 && last <= now && now - last < interval;
    }
    private void showAvailableRelease() {
        if (tab != UPDATE_PAGE) updateParent = tab;
        showPage(UPDATE_PAGE);
    }
    boolean isUpdatePageActive() {
        return inForeground && tab == UPDATE_PAGE && !isFinishing() && !isDestroyed();
    }
    void openUpdateLink(android.net.Uri uri) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)); }
        catch (ActivityNotFoundException | SecurityException failure) { toast("此设备无法打开浏览器"); }
    }
    void refreshFilter(){
        if(filterStatus!=null){
            String message=filterStore.message();
            String status=AdFilterService.running()?"运行中 · 本地 DNS 过滤"
                    :AdFilterService.active==null&&filterStore.enabled()?"服务已停止，请重新开启":message;
            if(AdFilterService.running()&&message.startsWith("未能应用绕过名单"))status+="\n"+message;
            updateText(filterStatus,status);
        }
        if(filterCounter!=null)updateText(filterCounter,getString(R.string.dns_counter,AdFilterService.blocked(this)));
        if(filterButton!=null)updateText(filterButton,AdFilterService.active!=null?"停止网络过滤":"开启网络过滤");
    }
    void updateText(TextView view,String value){if(!android.text.TextUtils.equals(view.getText(),value))view.setText(value);}
    void networkPage(){
        if(!networkFilterAvailable()){
            header("纯离线版", "网络过滤", "这个安装包没有 Android 联网权限。开屏和弹窗功能可在首页使用。");
            return;
        }
        header("本地 DNS", "网络广告过滤", "在广告域名解析时拦截。无需开启无障碍服务。");
        LinearLayout status=card(body);filterStatus=bold("",17,GREEN);status.addView(filterStatus);space(status,10);filterCounter=text("",14,MUTED);status.addView(filterCounter);
        filterButton=button("开启网络过滤",true,this::toggleFilter);LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);params.topMargin=dp(14);status.addView(filterButton,params);refreshFilter();
        LinearLayout recovery=card(body);recovery.addView(bold("拦截记录与放行",18,INK));space(recovery,8);
        paragraph(recovery,"如果应用加载异常，可先停止过滤，再按需放行完整域名。");
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) {
            paragraph(recovery, "停止过滤后仍无法联网？请在手机设置中搜索「VPN」，找到净屏并关闭「始终开启的 VPN」和「无 VPN 时阻止连接」。");
            linkAction(recovery, "打开系统 VPN 设置", () -> {
                if (!PermissionAccess.openVpnSettings(this::startActivity)) toast("请打开手机设置并搜索「VPN」");
            });
        }
        linkAction(recovery,"最近拦截与放行",this::blockedDomains);linkAction(recovery,"管理放行列表",this::allowedDomains);
        linkAction(recovery, "自定义拦截域名（" + filterStore.customHosts().size() + "）", this::customBlockDomains);
        linkAction(recovery,"管理域名来源",domainSources::open);
        linkAction(recovery, "绕过网络过滤的应用（" + filterStore.bypassedApps().size() + "）", this::filterAppExceptions);
        linkAction(recovery,"手动添加放行域名",this::addAllowedDomain);
        linkAction(recovery,"清除最近域名记录",()->{new FilterStore(this).clearHistory();toast("已清除最近域名，不影响累计统计");});
        LinearLayout scope=card(body);scope.addView(bold("覆盖范围",17,INK));space(scope,8);
        paragraph(scope,"内置 235,866 条广告域名规则，来源 Block List Project（固定版本）。只匹配完整域名。应用自带 DNS、缓存广告、同域名内容和内嵌视频广告可能不受影响。\n\nAndroid 7.0 起可安装；Android 9 使用加密 DNS 时暂不叠加此过滤。网络异常会退出过滤并恢复系统解析。后台被系统结束后需重新开启，不伪装为持续保护。");
        action(scope,"管理过滤通知",false,()->requestFilterNotifications(false));
    }
    void toggleFilter(){
        if(!networkFilterAvailable())return;
        if(AdFilterService.active!=null){startService(new Intent(this,AdFilterService.class).setAction(AdFilterService.STOP));refreshFilter();}
        else new AlertDialog.Builder(this).setTitle("开启本地网络过滤")
                .setMessage("系统会请求一次 VPN 授权，占用当前 VPN 位置，与其他 VPN 不能同时使用。仅 DNS 查询进入本地过滤，其他流量仍由原网络传输；未拦截的查询交给当前网络的 DNS，不解密 HTTPS。\n\n不能拦住全部广告。若应用加载异常，可停止过滤或放行被拦域名。运行时使用状态通知；不同系统仍可能限制后台运行。")
                .setPositiveButton("继续",(d,w)->requestFilterNotifications(true)).setNegativeButton("取消",null).show();
    }
    void requestFilterNotifications(boolean startAfter) {
        if (!networkFilterAvailable()) return;
        if (PermissionAccess.needsNotificationPermission(this)
                && !getPreferences(MODE_PRIVATE).getBoolean(FILTER_NOTIFICATION_PERMISSION_ANSWERED, false)) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},
                    startAfter ? START_FILTER_NOTIFICATIONS : FILTER_NOTIFICATIONS);
        } else if (startAfter) prepareFilter();
        else openNotificationSettings();
    }
    void openNotificationSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            openOwnAppInfo();
            return;
        }
        Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        try { startActivity(intent); }
        catch (ActivityNotFoundException | SecurityException failure) { toast("请在净屏应用详情管理通知"); }
    }
    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        boolean allowed = grants.length > 0 && grants[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
        if (request == AccessibilityRecoveryPage.NOTIFICATION_PERMISSION) {
            if (grants.length > 0 && tab == ACCESSIBILITY_RECOVERY) render();
            return;
        }
        if (request == START_FILTER_NOTIFICATIONS || request == FILTER_NOTIFICATIONS) {
            if (permissions.length == 0 || grants.length == 0) return;
            SharedPreferences preferences = getPreferences(MODE_PRIVATE);
            boolean firstAnswer = !preferences.getBoolean(FILTER_NOTIFICATION_PERMISSION_ANSWERED, false);
            if (firstAnswer) preferences.edit().putBoolean(FILTER_NOTIFICATION_PERMISSION_ANSWERED, true).apply();
            if (request == START_FILTER_NOTIFICATIONS) prepareFilter();
            else if (allowed) toast("过滤状态通知已允许");
            else if (firstAnswer && tab == 6) new AlertDialog.Builder(this).setTitle("过滤状态通知未开启")
                    .setMessage("如需显示过滤状态，可在系统通知设置中开启。")
                    .setPositiveButton("打开系统通知设置", (dialog, which) -> openNotificationSettings())
                    .setNegativeButton("稍后", null).show();
            return;
        }
        if (request == COLOROS_FILTER_NOTIFICATIONS && tab == 5) {
            render();
            if (allowed) toast("过滤状态通知已允许，可重新检查应用详情里的权限管理");
            else new AlertDialog.Builder(this).setTitle("过滤状态通知未开启")
                    .setMessage("通知权限是可选的。你仍可检查应用详情里的权限管理；如需显示过滤状态通知，可从系统通知设置开启。")
                    .setPositiveButton("检查权限管理", (dialog, which) -> openOwnAppInfo())
                    .setNeutralButton("管理过滤通知", (dialog, which) -> openNotificationSettings())
                    .setNegativeButton("返回", null).show();
        } else if (request == KEEP_ALIVE_NOTIFICATIONS) {
            if (allowed && SkipKeepAliveService.notificationsAllowed(this)) {
                setKeepAlive(true);
            } else toast("开启前台保活需要通知权限，可在系统通知设置中开启");
        }
    }
    void prepareFilter() {
        if (!networkFilterAvailable()) return;
        try {
            Intent consent = android.net.VpnService.prepare(this);
            if (consent == null) startFilter();
            else startActivityForResult(consent, VPN_CONSENT);
        } catch (RuntimeException failure) {
            toast("此设备无法打开 VPN 授权，请检查系统或工作资料限制");
        }
    }
    private void startFilter() {
        if (!networkFilterAvailable() || isFinishing() || isDestroyed()) return;
        if (!inForeground) {
            pendingFilterStart = true;
            return;
        }
        pendingFilterStart = false;
        try {
            if (android.net.VpnService.prepare(this) != null) {
                toast("VPN 授权已失效，请重新开启网络过滤");
                return;
            }
            // Consent can change before service dispatch. Start from the visible activity so
            // the service can recheck it and stop safely if it cannot enter the foreground.
            if (startService(new Intent(this, AdFilterService.class).setAction("start")) == null)
                toast("系统未允许启动网络过滤，请保持净屏在前台重试");
        } catch (RuntimeException failure) {
            toast("系统未允许启动网络过滤，请保持净屏在前台重试");
        }
        refreshFilter();
    }
    void blockedDomains(){
        FilterStore data=new FilterStore(this);
        if(!data.keepsDomainDetails()){
            new AlertDialog.Builder(this).setTitle("域名明细已关闭")
                    .setMessage("开启后会在本机保留最近被拦截的域名，方便查看或放行。")
                    .setPositiveButton("开启明细",(d,w)->AdFilterService.setKeepDomainDetails(this,true))
                    .setNegativeButton("关闭",null).show();
            return;
        }
        List<String> domains=data.recent();Collections.reverse(domains);
        if(domains.isEmpty()){toast("暂无拦截域名");return;}
        String[] rows=new String[domains.size()];
        for(int i=0;i<domains.size();i++){
            String host=domains.get(i);
            String source=AdFilterService.sourceFor(host);
            rows[i]=host+"\n"+(data.allowsHost(host)?"已放行":data.recentReason(host)
                    +(source.isEmpty()?"":" · 当前匹配 "+source));
        }
        new AlertDialog.Builder(this).setTitle("最近拦截 · 点选可放行").setItems(rows,(dialog,index)->{
            String host=domains.get(index);
            boolean restore=data.allowsHost(host);
            new AlertDialog.Builder(this).setTitle(restore?"恢复此域名的过滤？":"放行此域名？")
                    .setMessage(host+"\n上次拦截来源："+data.recentReason(host)
                            +"\n只调整这个完整域名。已缓存的连接可能需要重新打开应用。")
                    .setPositiveButton(restore?"恢复过滤":"放行",(d,w)->{
                        if(restore)data.allow(host,false);
                        else if(!data.restoreHost(host)){toast("未能放行，请检查域名");return;}
                        toast(restore?"已恢复过滤":"已放行该域名");
                        blockedDomains();
                    }).setNegativeButton("取消",null).show();
        }).setNegativeButton("关闭",null).show();
    }
    void allowedDomains(){
        List<String> domains=new ArrayList<>(new FilterStore(this).allowed());Collections.sort(domains);if(domains.isEmpty()){toast("放行列表为空");return;}
        new AlertDialog.Builder(this).setTitle("放行列表 · 点选移除").setItems(domains.toArray(new String[0]),(d,w)->new AlertDialog.Builder(this).setTitle("移除此放行项？").setMessage(domains.get(w)).setPositiveButton("移除",(x,y)->{new FilterStore(this).allow(domains.get(w),false);toast("已恢复按规则过滤");}).setNegativeButton("取消",null).show()).setNegativeButton("关闭",null).show();
    }
    private void filterAppExceptions() {
        if (!networkFilterAvailable()) return;
        chooseAppExclusions("绕过网络过滤的应用", filterStore.bypassedApps(), AdFilterService.running()
                ?"保存后自动应用，已有连接可能需要重新连接。":"网络过滤未开启；下次开启时使用这份名单。",
                this::saveFilterAppExceptions);
    }
    void saveFilterAppExceptions(Set<String> packages) {
        AdFilterService.saveBypassedApps(this,packages,message->{
            if(!isDestroyed()){render();toast(message);}
        });
    }
    void addAllowedDomain(){
        EditText field=new EditText(this);field.setSingleLine(true);field.setHint("例如 ads.example.com");field.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("放行完整域名").setView(field).setPositiveButton("添加",null).setNegativeButton("取消",null).create();dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{String value=DomainRules.normalize(field.getText().toString());if(value==null){field.setError("请输入完整域名，不带 https:// 或路径");return;}new FilterStore(this).allow(value,true);dialog.dismiss();toast("已加入放行列表");}));dialog.show();
    }
    private void customBlockDomains() {
        List<String> hosts = new ArrayList<>(filterStore.customHosts());
        Collections.sort(hosts);
        AlertDialog.Builder builder = new AlertDialog.Builder(this).setTitle("自定义拦截域名")
                .setPositiveButton("添加域名", (dialog, which) -> addBlockedDomain())
                .setNegativeButton("关闭", null);
        if (hosts.isEmpty()) builder.setMessage("可添加完整广告域名。精确匹配会在下一次 DNS 查询时生效。");
        else {
            String[] labels = hosts.stream().map(host -> filterStore.allowsHost(host) ? host + " · 已放行" : host)
                    .toArray(String[]::new);
            builder.setItems(labels, (dialog, which) -> {
                String host = hosts.get(which);
                new AlertDialog.Builder(this).setTitle("移除此自定义拦截项？").setMessage(host)
                        .setPositiveButton("移除", (confirm, index) -> {
                            filterStore.removeCustomHost(host);
                            render();
                        }).setNegativeButton("取消", null).show();
            });
        }
        builder.show();
    }
    private void addBlockedDomain() {
        LinearLayout content = skipDialogContent();
        paragraph(content, "只拦截填写的完整域名。建议确认它专用于广告，避免影响应用联网。");
        EditText field = skipRuleField(content, "完整域名", "ads.example.com", "");
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("添加拦截域名").setView(content)
                .setPositiveButton("添加", null).setNegativeButton("取消", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String host = DomainRules.normalize(field.getText().toString());
            if (!DomainRules.canBlockHost(host)) { field.setError("请输入可拦截的完整域名"); return; }
            if (filterStore.allowsHost(host)) {
                new AlertDialog.Builder(this).setTitle("此域名已放行")
                        .setMessage("如需拦截，先移除该域名的放行设置。")
                        .setPositiveButton("改为拦截", (confirm, which) -> saveBlockedDomain(host, true, field, dialog))
                        .setNegativeButton("取消", null).show();
            } else saveBlockedDomain(host, false, field, dialog);
        }));
        dialog.show();
    }
    private void saveBlockedDomain(String host, boolean removeAllow, EditText field, AlertDialog dialog) {
        if (!filterStore.blockHost(host, removeAllow)) {
            field.setError("最多保存 " + FilterStore.MAX_USER_HOSTS + " 个自定义拦截域名");
            return;
        }
        dialog.dismiss();
        render();
        toast("已保存拦截规则");
    }
    void splashPage(){
        header("自动跳过","开屏广告","识别明确的跳过按钮，减少打开应用时的等待。");
        boolean connected = CleanerService.get() != null;
        LinearLayout state=card(body);
        adState=bold(adStatus(store.splashEnabled(), connected),17,GREEN);
        state.addView(adState);space(state,8);
        paragraph(state,"已确认跳过 " + store.splashCount() + " 次。开始操作或进入授权页时暂停。");
        action(state,store.splashEnabled()?"关闭开屏跳过":"开启开屏跳过",true,this::toggleSplash);
        if (store.splashEnabled() && !connected) linkAction(state,"继续授权",this::accessibility);
        if (AccessibilityRecovery.supported()) linkAction(state, "无障碍连接守护", this::openRecoveryPage);

        LinearLayout options = card(body);
        options.addView(bold("应用与记录", 17, INK));
        linkAction(options, "管理应用与排除项", this::openAppAds);
        linkAction(options,"识别方式 · "+RecognitionPage.modeName(new RecognitionSettings(this).mode()),
                ()->new RecognitionPage(this).open());
        linkAction(options, "最近跳过记录", () -> skipHistory(false));
        linkAction(options, "开屏漏跳诊断", this::launchDiagnostics);
        linkAction(options, "管理自定义规则", this::openCustomRules);

        LinearLayout feedback = card(body);
        historyToggle(feedback, "显示净屏标记", store.skipToastEnabled(), store::setSkipToastEnabled);
        paragraph(feedback, "开屏或弹窗确认关闭后，短暂显示净屏勾标。");
        linkAction(feedback, "微信与 QQ 原图", this::mediaAssistSettings);

        LinearLayout keepAlive = card(body);
        keepAlive.addView(bold("前台保活", 17, INK));
        space(keepAlive, 8);
        keepAliveStatus = text("", 14, GREEN);
        keepAlive.addView(keepAliveStatus);
        refreshKeepAlive();
        space(keepAlive, 8);
        paragraph(keepAlive, "使用常驻通知帮助净屏留在后台。无障碍服务的连接和恢复由系统管理。");
        shownKeepAliveEnabled = store.skipKeepAliveEnabled();
        action(keepAlive, shownKeepAliveEnabled ? "关闭前台保活" : "开启前台保活", false, this::toggleKeepAlive);
        if (shownKeepAliveEnabled) linkAction(keepAlive, "重新检查运行状态", () -> {
            SkipKeepAliveService.sync(this);
            refreshKeepAlive();
        });
        if (!SkipKeepAliveService.notificationsAllowed(this)) linkAction(keepAlive, "管理系统通知", this::openNotificationSettings);
        linkAction(keepAlive, "检查后台限制", this::backgroundHelp);
    }

    String adStatus(boolean enabled, boolean connected) {
        CleanerService service = CleanerService.get();
        return !enabled ? "未开启" : !connected ? "待连接无障碍"
                : service != null && service.busy ? "清理期间暂停" : "运行中";
    }
    void openCustomRules() {
        rulesParent = tab;
        showPage(CUSTOM_RULES);
    }
    void popupPage() {
        header("自动处理", "使用中广告", "匹配广告标识和关闭按钮，或使用应用专用规则。");
        boolean enabled = store.popupEnabled();
        boolean connected = CleanerService.get() != null;
        LinearLayout state = card(body);
        adState = bold(adStatus(enabled, connected), 17, GREEN);
        state.addView(adState);
        space(state, 8);
        paragraph(state, "已确认处理 " + store.popupCount() + " 次。");
        action(state, enabled ? "关闭弹窗处理" : "开启弹窗处理", true, this::togglePopup);
        if (enabled && !connected) linkAction(state, "继续授权", this::accessibility);

        LinearLayout videos=card(body);
        historyToggle(videos,"上滑跳过视频广告",store.swipeAdsEnabled(),store::setSwipeAdsEnabled);
        paragraph(videos,"广告允许上滑后自动翻页，不等金币奖励。想看完领奖励，可关闭此项。");
        if(Build.VERSION.SDK_INT>=30)linkAction(videos,"识别画面里的上滑提示",()->new RecognitionPage(this).open());
        new QuietPrompts(this).controls(this);

        LinearLayout feedback=card(body);
        historyToggle(feedback,"允许用「不感兴趣」收起微博广告",store.allowAdDislike(),store::setAllowAdDislike);
        paragraph(feedback,"仅限净屏刚打开的微博广告菜单。开启会向微博提交不感兴趣，并影响推荐；不会举报或屏蔽博主。");
        historyToggle(feedback,"允许用反馈收起哔哩哔哩广告",store.allowBiliFeedback(),store::setAllowBiliFeedback);
        paragraph(feedback,"只处理净屏自己打开的广告菜单。选择不感兴趣会影响推荐；不会投诉或屏蔽 UP 主。");
        LinearLayout options = card(body);
        options.addView(bold("记录与规则", 17, INK));
        linkAction(options, "最近弹窗处理记录", () -> skipHistory(true));
        linkAction(options, "选择不处理的应用", () -> skipExclusions(CustomSkipRule.POPUP));
        linkAction(options, "管理自定义规则", this::openCustomRules);
    }
    void backgroundHelp() {
        Boolean restricted = PermissionAccess.backgroundRestricted(this), exempt = PermissionAccess.batteryExempt(this);
        boolean supported = AccessibilityRecovery.supported();
        String state = restricted == null ? "此设备未提供后台限制状态。"
                : restricted ? "系统已限制净屏在后台运行。" : "系统未报告净屏处于后台受限状态。";
        String battery = exempt == null ? "暂时无法读取电池优化状态。"
                : exempt ? "净屏已被系统列入电池优化豁免。" : "净屏仍受系统电池优化管理。";
        new AlertDialog.Builder(this).setTitle("后台运行状态")
                .setMessage(state + "\n" + battery + "\n\n"+PermissionAccess.backgroundHint())
                .setPositiveButton(supported ? "打开净屏应用详情" : "打开系统设置", (d, w) -> {
                    if (supported && PermissionAccess.openAppInfo(this, this::startActivity)) return;
                    if (!PermissionAccess.openBatterySettings(this, this::startActivity)) toast("请从系统设置手动打开净屏应用详情");
                }).setNegativeButton("关闭", null).show();
    }
    void chooseMissedApp(){ chooseInstalledApp(appAdManagement::openMissedFromHome,"暂未找到可诊断的应用"); }
    void openRecentMiss(){
        CleanerService service=CleanerService.get();String recent=service==null?"":service.recentAdApp();
        if(!recent.isEmpty()&&launcherApps().containsKey(recent))appAdManagement.openMissedFromHome(recent);
        else chooseMissedApp();
    }
    void toggleSplash(){
        if (store.splashEnabled()) {
            store.setSplashEnabled(false);
            SkipKeepAliveService.sync(this);
            render();
            return;
        }
        new AlertDialog.Builder(this).setTitle("开启开屏广告跳过？")
                .setMessage("在打开应用时自动点「跳过」。需要允许净屏使用无障碍服务。")
                .setPositiveButton("开启",(dialog,which)->enableAdFeatures(true,false))
                .setNegativeButton("取消",null).show();
    }
    void togglePopup() {
        if (store.popupEnabled()) {
            store.setPopupEnabled(false);
            SkipKeepAliveService.sync(this);
            render();
            return;
        }
        new AlertDialog.Builder(this).setTitle("开启使用中广告处理？")
                .setMessage("净屏通过无障碍服务识别广告、点击关闭控件，并按规则处理弹窗。视频广告允许上滑时可自动翻页，已有兼容规则也可能执行返回。可单独关闭上滑，或排除某个应用。")
                .setPositiveButton("开启", (dialog, which) -> enableAdFeatures(false, true))
                .setNegativeButton("取消", null).show();
    }
    String recommendedSummary(){
        return store.swipeAdsEnabled()?"自动跳开屏、关弹窗，视频广告允许时上滑。":"自动跳开屏、关弹窗，视频上滑保持关闭。";
    }
    void enableRecommended(){
        if(store.pausedFromWidget()){resumeSelected();return;}
        enableAdFeatures(true,true);
    }
    private void resumeSelected(){
        if(!store.pausedFromWidget())return;
        store.toggleFromWidget();
        SkipKeepAliveService.sync(this);
        if(CleanerService.get()==null)beginAccessibility();else render();
    }
    private void enableAdFeatures(boolean splash, boolean popup) {
        store.enableAdFeatures(splash, popup);
        SkipKeepAliveService.sync(this);
        if (CleanerService.get() == null) beginAccessibility(); else render();
    }
    void mediaAssistSettings() {
        String[] keys = {"wechat-view", "wechat-original", "qq-view", "qq-original"};
        String[] labels = {"微信 · 查看原图", "微信 · 勾选原图", "QQ · 查看原图", "QQ · 勾选原图"};
        Set<String> enabled = new HashSet<>(store.mediaAssistEnabled());
        LinearLayout content = skipDialogContent();
        paragraph(content, "查看原图会在图片浏览页点击「查看原图」。勾选原图会在选图页打开「原图」选项，图片由你自行发送。各项可独立开启，需要无障碍服务。");
        space(content, 8);
        for (int index = 0; index < keys.length; index++) {
            String key = keys[index];
            CheckBox option = new CheckBox(this);
            option.setText(labels[index]);
            option.setMinHeight(dp(48));
            option.setChecked(enabled.contains(key));
            option.setOnCheckedChangeListener((button, checked) -> {
                if (checked) enabled.add(key); else enabled.remove(key);
            });
            content.addView(option, new LinearLayout.LayoutParams(-1, -2));
        }
        new AlertDialog.Builder(this).setTitle("微信与 QQ 原图").setView(scrollDialogContent(content))
                .setPositiveButton("保存", (d, w) -> {
                    store.setMediaAssistEnabled(enabled);
                    if (!enabled.isEmpty() && CleanerService.get() == null) accessibility(); else render();
                }).setNegativeButton("取消", null).show();
    }
    void refreshKeepAlive() {
        if (keepAliveStatus == null) return;
        String status;
        if (!store.skipKeepAliveEnabled()) status = "已关闭";
        else if (!SkipKeepAliveService.notificationsAllowed(this)) status = "已开启 · 等待通知授权";
        else if (!store.splashEnabled() && !store.popupEnabled()) status = "已开启 · 等待开启开屏或弹窗功能";
        else if (CleanerService.get() == null) status = "已开启 · 等待无障碍连接";
        else status = SkipKeepAliveService.running() ? "已开启 · 运行中" : "已开启 · 等待前台服务启动";
        updateText(keepAliveStatus, status);
    }
    void toggleKeepAlive() {
        if (store.skipKeepAliveEnabled()) { setKeepAlive(false); return; }
        new AlertDialog.Builder(this).setTitle("开启前台保活？")
                .setMessage("净屏会在开屏或弹窗功能已开启、无障碍已连接时显示常驻通知。可随时关闭前台保活。")
                .setPositiveButton("继续", (d, w) -> {
                    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, KEEP_ALIVE_NOTIFICATIONS);
                    } else if (SkipKeepAliveService.notificationsAllowed(this)) setKeepAlive(true);
                    else openNotificationSettings();
                }).setNegativeButton("取消", null).show();
    }
    void setKeepAlive(boolean enabled) {
        store.setSkipKeepAliveEnabled(enabled);
        if (!enabled) SkipKeepAliveService.stopRecovery(this);
        SkipKeepAliveService.sync(this);
        render();
    }
    void customRulesPage() {
        header("开屏与弹窗", "自定义规则", "开屏规则随开屏跳过启用，弹窗规则随弹窗处理启用。规则保存在这台设备上。");
        List<CustomSkipRule> rules;
        try { rules = store.customSkipRules(); }
        catch (IllegalArgumentException | IllegalStateException failure) {
            paragraph(card(body), "已保存的规则暂时无法读取。可用净屏备份替换规则。");
            action(body, "还原规则备份", false, this::importSkipRules);
            return;
        }
        LinearLayout actions = card(body);
        actions.addView(bold("已保存 " + rules.size() + " / " + CustomSkipRule.MAX_RULES + " 条", 17, INK));
        action(actions, "添加规则", true, () -> editSkipRule(rules, -1));
        linkAction(actions,"去应用里选按钮",()->RulePicker.begin(this,""));
        linkAction(actions,"广告样本实验室",()->RuleLab.open(this));
        linkAction(actions,"从页面样本选按钮",()->SampleLibrary.open(this,sample->RuleCanvas.chooseMode(this,sample),null));
        if (networkFilterAvailable()) {
            LinearLayout studio = card(body);
            studio.addView(heading("描述广告，起草规则", 21, INK));
            paragraph(studio,"写下按钮上的文字，让你的 AI 生成一份可修改的草稿。");
            action(studio,"用 AI 起草规则",false,() -> AiRuleDraft.open(this,rules));
        }
        linkAction(actions,"本机样本库",()->SampleLibrary.open(this,sample->new AlertDialog.Builder(this)
                .setTitle("回放哪种规则？").setItems(new String[]{"开屏规则","弹窗规则"},(d,i)->SampleInspector.show(this,sample,i==0?"splash":"popup",null)).show(),null));
        linkAction(actions,"打开页面样本",()->{
            try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),47);}
            catch(ActivityNotFoundException e){toast("未找到文件选择器");}
        });
        linkAction(actions, "添加高级规则", () -> AdvancedRuleEditor.add(this, rules));
        if (RulePreview.LOCAL.hasSession()) linkAction(actions, "查看试运行结果", this::showRulePreview);
        linkAction(actions, "还原规则备份", this::importSkipRules);
        linkAction(actions, "导出规则", () -> exportSkipRules(rules));

        if (rules.isEmpty()) {
            paragraph(card(body), "暂无自定义规则。可为某个应用添加开屏跳过或关闭弹窗规则。");
            return;
        }
        Map<String, String> apps = launcherApps();
        for (int index = 0; index < rules.size(); index++) {
            final int position = index;
            CustomSkipRule rule = rules.get(index);
            if (rule.sequenceIndex > 0) continue;
            String name = apps.getOrDefault(rule.pkg, rule.pkg);
            LinearLayout entry = card(body);
            entry.setTag("local-rule:"+CommunityRules.key(rule));
            entry.addView(bold(name, 17, INK));
            space(entry, 8);
            paragraph(entry, skipRuleDetails(rule));
            historyToggle(entry,rule.sequenceIndex==0?"启用这组规则":"启用此规则",!rule.paused,enabled->{
                try{store.setLocalRulePaused(rule,!enabled);}
                catch(IllegalArgumentException|IllegalStateException invalid){toast(invalid.getMessage());}
                render();
            });
            linkAction(entry,"分享这条规则",()->RuleSharing.contribute(this,rule));
            if(rule.sequenceIndex<0&&!rule.backsOut())linkAction(entry,"检查与修复",()->RuleLab.troubleshoot(this,rule));
            linkAction(entry, "试运行", () -> beginRulePreview(rule.sequenceIndex < 0
                    ? Collections.singletonList(rule)
                    : rules.stream().filter(step -> step.sequenceIndex >= 0 && step.pkg.equals(rule.pkg))
                            .sorted(Comparator.comparingInt(step -> step.sequenceIndex))
                            .collect(java.util.stream.Collectors.toList())));
            if (rule.sequenceIndex == 0) {
                long stepCount = rules.stream().filter(step -> step.sequenceIndex >= 0 && step.pkg.equals(rule.pkg)).count();
                paragraph(entry, "共 " + stepCount + " 步");
                linkAction(entry, "编辑整组", () -> AdvancedRuleEditor.edit(this, rules, position));
            } else if (rule.legacy) {
                linkAction(entry, "编辑高级规则", () -> AdvancedRuleEditor.edit(this, rules, position));
            } else if (rule.gesture || rule.delayMs > 0 || rule.searches > 1) {
                linkAction(entry, rule.sequenceIndex >= 0 ? "删除整组规则" : "删除规则",
                        () -> confirmSkipRuleDelete(rules, position, null));
            }
            else linkAction(entry, "编辑规则", () -> editSkipRule(rules, position));
        }
    }
    void beginRulePreview(List<CustomSkipRule> drafts) {
        CleanerService current = CleanerService.get();
        if (current == null) {
            new AlertDialog.Builder(this).setTitle("试运行需要连接无障碍")
                    .setMessage("开启净屏服务后回到此页，重新点试运行。")
                    .setPositiveButton("前往系统设置", (dialog, which) -> openAccessibilitySettings())
                    .setNegativeButton("返回", null).show();
            return;
        }
        String pkg = drafts.get(0).pkg;
        new AlertDialog.Builder(this).setTitle("试运行此规则")
                .setMessage("打开目标应用后，净屏会观察可读控件，并临时暂停此应用的自动处理。"
                        + (drafts.size() > 1 ? "请手动切换到各步骤对应的页面。" : "")
                        + "回到这里查看匹配结果。")
                .setPositiveButton("开始并打开应用", (dialog, which) -> {
                    CleanerService service = CleanerService.get();
                    if (service == null || !service.startRulePreview(drafts)) {
                        toast("暂时无法开始试运行，请在清理或点击完成后重试");
                        return;
                    }
                    openInstalledApp(pkg);
                }).setNegativeButton("取消", null).show();
    }
    void showRulePreview() {
        String summary = RulePreview.LOCAL.summary(CleanerService.get() != null);
        if (summary.isEmpty()) {
            toast("没有进行中的试运行，请重新开始");
            return;
        }
        new AlertDialog.Builder(this).setTitle("规则试运行结果").setMessage(summary)
                .setPositiveButton("完成并清除", (dialog, which) -> { RulePreview.LOCAL.clear(); render(); })
                .setNegativeButton("继续观察", null).show();
    }
    String skipRuleDetails(CustomSkipRule rule) {
        StringBuilder detail = new StringBuilder(CustomSkipRule.POPUP.equals(rule.mode) ? "弹窗处理" : "开屏跳过");
        detail.append(" · ").append(rule.pkg);
        if (rule.legacy) detail.append(" · 高级规则");
        if (!rule.context.isEmpty()) detail.append(rule.legacy ? "\n页面匹配条件  " : "\n弹窗提示  ").append(rule.context);
        if (!rule.label.isEmpty()) detail.append(rule.legacy ? "\n操作条件  " : "\n按钮文字或描述  ").append(rule.label);
        if (!rule.viewId.isEmpty()) detail.append("\n控件 ID  ").append(rule.viewId);
        if (!rule.activity.isEmpty()) detail.append("\n页面类名  ").append(rule.activity);
        if (rule.replaceDefaults) detail.append("\n使用此应用的自定义开屏匹配");
        if (rule.gesture) detail.append("\n使用手势点击");
        if (rule.delayMs > 0) detail.append("\n延迟 ").append(rule.delayMs).append(" 毫秒");
        if (rule.searches > 1) detail.append("\n最多搜索 ").append(rule.searches).append(" 次");
        if (rule.sequenceIndex >= 0) detail.append("\n连续弹窗 · 第 ").append(rule.sequenceIndex + 1).append(" 步");
        if (rule.legacy && CustomSkipRule.POPUP.equals(rule.mode)) {
            if (rule.times == 0) detail.append("\n观察匹配后进入下一步");
            else detail.append("\n每次进入应用最多确认 ").append(rule.times).append(" 次");
        }
        return detail.toString();
    }
    LinearLayout skipDialogContent() {
        LinearLayout content = column();
        content.setPadding(dp(24), dp(8), dp(24), dp(8));
        return content;
    }
    ScrollView scrollDialogContent(LinearLayout content) {
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        return scroll;
    }
    EditText skipRuleField(LinearLayout content, String label, String hint, String value) {
        space(content, 12);
        EditText field = new EditText(this);
        field.setId(View.generateViewId());
        field.setSingleLine(true);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setHint(hint);
        field.setText(value);
        TextView caption = bold(label, 14, INK);
        caption.setLabelFor(field.getId());
        content.addView(caption);
        content.addView(field, new LinearLayout.LayoutParams(-1, -2));
        return field;
    }
    void editSkipRule(List<CustomSkipRule> rules, int index) {
        CustomSkipRule original=index<0?null:rules.get(index);
        showLocalRuleForm(original,original==null?"":original.pkg,original==null?CustomSkipRule.SPLASH:original.mode,null);
    }
    void addRuleForApp(String pkg) {
        addRuleForApp(pkg,CustomSkipRule.SPLASH,null);
    }
    void addRuleForApp(String pkg,String mode,Bundle preset) {
        showLocalRuleForm(null,pkg,mode,preset);
    }
    private void showLocalRuleForm(CustomSkipRule original,String pkg,String mode,Bundle preset) {
        try{
            if(original==null&&store.customSkipRules().size()>=CustomSkipRule.MAX_RULES){
                toast("本机规则已满，可先导出备份并整理规则");return;
            }
            ruleForm=new LocalRuleForm(this,original,pkg,mode,preset);
            ruleForm.show();
        }catch(IllegalArgumentException|IllegalStateException invalid){toast("无法打开规则："+invalid.getMessage());}
    }
    void confirmSkipRuleDelete(List<CustomSkipRule> rules, int index, AlertDialog editor) {
        CustomSkipRule rule = rules.get(index);
        boolean grouped = rule.sequenceIndex >= 0;
        List<CustomSkipRule> next = new ArrayList<>(rules);
        if (grouped) next.removeIf(entry -> entry.sequenceIndex >= 0 && entry.pkg.equals(rule.pkg));
        else next.remove(index);
        String title = grouped ? "删除整组弹窗规则？" : "删除这条规则？";
        String message = grouped ? "将删除 " + rule.pkg + " 的整组连续弹窗规则，共 " + (rules.size() - next.size()) + " 步。"
                : skipRuleDetails(rule);
        new AlertDialog.Builder(this).setTitle(title).setMessage(message)
                .setPositiveButton(grouped ? "删除整组" : "删除", (confirm, which) -> {
                    if (saveSkipRules(next, grouped ? "整组规则已删除" : "规则已删除") && editor != null) editor.dismiss();
                }).setNegativeButton("取消", null).show();
    }
    boolean saveSkipRules(List<CustomSkipRule> rules, String success) {
        try {
            store.saveCustomSkipRules(rules);
        } catch (IllegalArgumentException | IllegalStateException failure) {
            toast(failure.getMessage());
            return false;
        }
        render();
        toast(success);
        return true;
    }
    void chooseSkipRuleApp(EditText packageField) {
        chooseInstalledApp(packageField::setText, "请选择手动输入应用包名");
    }
    void chooseInstalledApp(java.util.function.Consumer<String> choice, String emptyMessage) {
        Map<String, String> apps = launcherApps();
        List<String> packages = new ArrayList<>(apps.keySet());
        packages.removeIf(CustomSkipRule::protectedPackage);
        packages.remove(getPackageName());
        java.text.Collator collator = java.text.Collator.getInstance();
        packages.sort((first, second) -> collator.compare(apps.get(first), apps.get(second)));
        if (packages.isEmpty()) { toast(emptyMessage); return; }
        LinearLayout content = skipDialogContent();
        EditText search = new EditText(this);
        search.setHint("搜索应用名称或包名");
        search.setSingleLine(true);
        content.addView(search);
        ListView list = new ListView(this);
        content.addView(list, new LinearLayout.LayoutParams(-1, dp(260)));
        Runnable refresh = () -> {
            String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
            List<String> shown = new ArrayList<>();
            List<String> labels = new ArrayList<>();
            for (String pkg : packages) {
                String name = apps.get(pkg);
                if (name.toLowerCase(Locale.ROOT).contains(query) || pkg.toLowerCase(Locale.ROOT).contains(query)) {
                    shown.add(pkg);
                    labels.add(name + "\n" + pkg);
                }
            }
            list.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_list_item_1,labels){
                @Override public View getView(int position,View convert,ViewGroup parent){
                    TextView row=(TextView)super.getView(position,convert,parent);
                    String value=getItem(position);int split=value.indexOf('\n');
                    android.text.SpannableString display=new android.text.SpannableString(value);
                    if(split>0){
                        display.setSpan(new android.text.style.StyleSpan(Typeface.BOLD),0,split,0);
                        display.setSpan(new android.text.style.RelativeSizeSpan(.80f),split+1,value.length(),0);
                        display.setSpan(new android.text.style.ForegroundColorSpan(tint(MUTED)),split+1,value.length(),0);
                    }
                    row.setTag(shown.get(position));
                    row.setSingleLine(false);row.setMaxLines(3);
                    row.setTextSize(16);row.setTextColor(tint(INK));row.setText(display);
                    row.setPaddingRelative(dp(10),dp(8),dp(10),dp(8));row.setMinHeight(dp(56));
                    row.setLayoutParams(new android.widget.AbsListView.LayoutParams(-1,-2));
                    row.setOnClickListener(v->{
                        int current=list.getPositionForView(v);
                        if(current!=android.widget.AdapterView.INVALID_POSITION)list.performItemClick(v,current,list.getItemIdAtPosition(current));
                    });
                    return row;
                }
            });
        };
        watchSkipSearch(search, refresh);
        refresh.run();
        AlertDialog picker = new AlertDialog.Builder(this).setTitle("选择已安装应用").setView(content)
                .setNegativeButton("取消", null).create();
        list.setOnItemClickListener((parent, row, position, id) -> {
            // A search update can replace the adapter between a press and its release.
            // Only the package bound to the visible row may be selected.
            if(row==null||!(row.getTag() instanceof String)||list.getPositionForView(row)!=position)return;
            String pkg=(String)row.getTag();
            picker.dismiss();
            choice.accept(pkg);
        });
        picker.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        picker.show();
    }
    void watchSkipSearch(EditText search, Runnable refresh) {
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            public void onTextChanged(CharSequence text, int start, int before, int count) { refresh.run(); }
            public void afterTextChanged(android.text.Editable text) { }
        });
    }
    void importSkipRules() {
        LinearLayout content = skipDialogContent();
        paragraph(content, "粘贴净屏导出的规则。预览后可以只添加新规则，也可以从备份替换全部。");
        EditText input = new EditText(this);
        input.setHint("粘贴净屏规则 JSON");
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setMinLines(4);
        input.setMaxLines(8);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(CustomSkipRule.MAX_JSON_LENGTH + 1)});
        content.addView(input, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog paste = new AlertDialog.Builder(this).setTitle("粘贴导入规则")
                .setView(scrollDialogContent(content))
                .setPositiveButton("预览", null).setNegativeButton("取消", null).create();
        paste.setOnShowListener(d -> paste.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                String json = input.getText().toString();
                if (json.indexOf('\0') >= 0) throw new IllegalArgumentException("规则包含无效字符");
                previewSkipImport(CustomSkipRule.parse(json), paste);
            } catch (IllegalArgumentException failure) {
                input.setError(failure.getMessage());
            } catch (StackOverflowError failure) {
                input.setError("规则 JSON 嵌套过深");
            }
        }));
        paste.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        paste.show();
    }
    void previewSkipImport(List<CustomSkipRule> incoming, AlertDialog paste) {
        LinearLayout content = skipDialogContent();
        String existing;
        try { existing = "现有 " + store.customSkipRules().size() + " 条自定义规则"; }
        catch (IllegalArgumentException | IllegalStateException failure) { existing = "当前无法读取的自定义规则"; }
        paragraph(content, incoming.isEmpty() ? "备份内容为空。替换全部会清空" + existing + "。"
                : existing+"。本次读到 "+incoming.size()+" 条。只添加新规则会保留原有规则与启停状态。");
        for (int index = 0; index < incoming.size(); index++) {
            space(content, 12);
            content.addView(text((index + 1) + ". " + skipRuleDetails(incoming.get(index)), 14, INK));
        }
        AlertDialog.Builder choice=new AlertDialog.Builder(this).setTitle("预览导入规则").setView(scrollDialogContent(content))
                .setNegativeButton("返回编辑", null)
                .setNeutralButton("替换全部", (d,w)->new AlertDialog.Builder(this).setTitle("从备份替换全部规则？")
                        .setMessage("本机自定义规则将替换为这 "+incoming.size()+" 条。")
                        .setPositiveButton("确认替换",(confirm,button)->{
                            if(saveSkipRules(incoming,"已从备份恢复 "+incoming.size()+" 条规则"))paste.dismiss();
                        }).setNegativeButton("取消",null).show());
        if(!incoming.isEmpty())choice.setPositiveButton("只添加新规则",(d,w)->{
            try{
                List<CustomSkipRule> current=store.customSkipRules();
                List<CustomSkipRule> merged=CustomSkipRule.appendNew(current,incoming);
                int added=merged.size()-current.size();
                if(added==0){toast("这些规则已经在本机了");return;}
                if(saveSkipRules(merged,"已添加 "+added+" 条新规则"))paste.dismiss();
            }catch(IllegalArgumentException|IllegalStateException invalid){toast(invalid.getMessage());}
        });
        choice.show();
    }
    void exportSkipRules(List<CustomSkipRule> rules) {
        String json = CustomSkipRule.export(rules);
        LinearLayout content = skipDialogContent();
        TextView preview = text(json, 13, INK);
        preview.setTypeface(Typeface.MONOSPACE);
        preview.setTextIsSelectable(true);
        content.addView(preview);
        new AlertDialog.Builder(this).setTitle("导出规则 JSON").setView(scrollDialogContent(content))
                .setPositiveButton("复制", (d, w) -> {
                    ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (clipboard == null) { toast("剪贴板暂不可用"); return; }
                    clipboard.setPrimaryClip(ClipData.newPlainText("净屏规则 JSON", json));
                    toast("规则 JSON 已复制");
                }).setNeutralButton("分享", (d, w) -> {
                    Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, "净屏规则 JSON").putExtra(Intent.EXTRA_TEXT, json);
                    try { startActivity(Intent.createChooser(send, "分享净屏规则")); }
                    catch (ActivityNotFoundException failure) { toast("此设备暂时无法分享文本"); }
                }).setNegativeButton("关闭", null).show();
    }
    void supportPage() {
        header("免费开源","赞赏作者","谢谢你使用净屏。赞赏由你决定，所有功能对每个人开放。");
        Milestones.progress(this);
        LinearLayout code = card(body);
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setContentDescription("微信赞赏码");
        try (java.io.InputStream input = getAssets().open("support-code.jpg")) {
            image.setImageDrawable(android.graphics.drawable.Drawable.createFromStream(input, null));
            int imageSize = dp(Math.min(224, Math.max(0, getResources().getConfiguration().screenWidthDp - 76)));
            LinearLayout.LayoutParams imageLayout = new LinearLayout.LayoutParams(imageSize, imageSize);
            imageLayout.gravity = Gravity.CENTER_HORIZONTAL;
            code.addView(image, imageLayout);
            action(code, "保存赞赏码", true, this::saveSupportCode);
            space(code, 10);
            paragraph(code, "保存后，在微信「扫一扫 → 相册」中选择图片。");
        } catch (java.io.IOException failure) {
            paragraph(code, "赞赏码暂时无法显示。");
        }
    }
    void saveSupportCode(){
        if(Build.VERSION.SDK_INT<29){try{startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/jpeg").putExtra(Intent.EXTRA_TITLE,"净屏-赞赏码.jpg"),22);}catch(Exception e){toast("此系统没有可用的图片保存窗口");}return;}
        android.net.Uri uri=null;
        try{ContentValues values=new ContentValues();values.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME,"净屏-赞赏码.jpg");values.put(android.provider.MediaStore.Images.Media.MIME_TYPE,"image/jpeg");values.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH,Environment.DIRECTORY_PICTURES+"/净屏");values.put(android.provider.MediaStore.Images.Media.IS_PENDING,1);
            uri=getContentResolver().insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);if(uri==null)throw new java.io.IOException();
            try(java.io.OutputStream output=getContentResolver().openOutputStream(uri)){copySupportCode(output);}
            ContentValues ready=new ContentValues();ready.put(android.provider.MediaStore.Images.Media.IS_PENDING,0);if(getContentResolver().update(uri,ready,null,null)!=1)throw new java.io.IOException("相册未确认保存");toast("已保存到相册，可在微信扫一扫中选择图片");
        }catch(Exception e){if(uri!=null)try{getContentResolver().delete(uri,null,null);}catch(Exception ignored){}toast("图片保存未完成，请检查可用存储空间后重试");}
    }
    void copySupportCode(java.io.OutputStream output)throws java.io.IOException{if(output==null)throw new java.io.IOException("没有可用的保存位置");try(java.io.InputStream input=getAssets().open("support-code.jpg")){byte[] bytes=new byte[8192];int n;while((n=input.read(bytes))!=-1)output.write(bytes,0,n);}output.flush();}
    Map<String, String> launcherApps() {
        Map<String, String> apps = new TreeMap<>();
        android.content.pm.PackageManager manager = getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (android.content.pm.ResolveInfo info : manager.queryIntentActivities(launcher, 0)) {
            if (info.activityInfo == null || info.activityInfo.packageName.equals(getPackageName())) continue;
            apps.put(info.activityInfo.packageName, String.valueOf(info.loadLabel(manager)));
        }
        return apps;
    }
    void chooseExclusionMode() {
        String[] modes = {null, CustomSkipRule.SPLASH, CustomSkipRule.POPUP};
        String[] labels = {"同时排除开屏与弹窗 · " + store.splashExcluded().size() + " 个应用",
                "仅排除开屏跳过 · " + store.skipExcluded(modes[1]).size() + " 个应用",
                "仅排除弹窗处理 · " + store.skipExcluded(modes[2]).size() + " 个应用"};
        new AlertDialog.Builder(this).setTitle("选择要排除的功能")
                .setItems(labels, (d, position) -> skipExclusions(modes[position])).setNegativeButton("取消", null).show();
    }
    void skipExclusions(String mode) {
        String title = mode == null ? "排除应用 · 开屏与弹窗" : CustomSkipRule.SPLASH.equals(mode) ? "排除应用 · 开屏跳过" : "排除应用 · 弹窗处理";
        chooseAppExclusions(title, mode == null ? store.splashExcluded() : store.skipExcluded(mode), "", excluded -> {
            if (mode == null) store.setSplashExcluded(excluded); else store.setSkipExcluded(mode, excluded);
            render();
            toast("排除列表已保存");
        });
    }
    private void chooseAppExclusions(String title, Set<String> excluded, String help,
                                     java.util.function.Consumer<Set<String>> save) {
        Map<String, String> applications = launcherApps();
        for (String pkg : excluded) applications.putIfAbsent(pkg, pkg);
        List<String> packages = new ArrayList<>(applications.keySet()), shown = new ArrayList<>();
        LinearLayout content=column();content.setPadding(dp(16),0,dp(16),0);
        if (!help.isEmpty()) { space(content, 10); paragraph(content, help); }
        EditText search=new EditText(this);search.setHint("搜索应用名称或包名");search.setSingleLine(true);content.addView(search);
        ListView list=new ListView(this);list.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);content.addView(list,new LinearLayout.LayoutParams(-1,dp(280)));
        Runnable refresh=()->{String query=search.getText().toString().trim().toLowerCase(Locale.ROOT);shown.clear();List<String> labels=new ArrayList<>();for(String pkg:packages)if(applications.get(pkg).toLowerCase(Locale.ROOT).contains(query)||pkg.toLowerCase(Locale.ROOT).contains(query)){shown.add(pkg);labels.add(applications.get(pkg));}list.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_list_item_multiple_choice,labels));for(int i=0;i<shown.size();i++)list.setItemChecked(i,excluded.contains(shown.get(i)));};
        list.setOnItemClickListener((p,v,position,id)->{String pkg=shown.get(position);if(list.isItemChecked(position))excluded.add(pkg);else excluded.remove(pkg);});
        watchSkipSearch(search, refresh);refresh.run();
        new AlertDialog.Builder(this).setTitle(title).setView(content)
                .setPositiveButton("保存", (d, w) -> save.accept(excluded))
                .setNegativeButton("取消", null).show();
    }
    void skipHistory(boolean popup) {
        String key = popup ? "popup-history" : "splash-history";
        String title = popup ? "最近弹窗处理记录" : "最近跳过记录";
        if (!store.keepsSkipDetails()) {
            new AlertDialog.Builder(this).setTitle(title)
                    .setMessage("处理明细已关闭。开启后只在本机保留应用、时间和处理结果。")
                    .setPositiveButton("开启明细", (d, w) -> store.setKeepSkipDetails(true))
                    .setNegativeButton("关闭", null).show();
            return;
        }
        JSONArray history;
        try { history = store.read(key); }
        catch (IllegalStateException failure) { toast(failure.getMessage()); return; }
        Map<String, String> apps = launcherApps();
        List<String> labels = new ArrayList<>(), packages = new ArrayList<>();
        SimpleDateFormat format = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);
        for (int i = 0; i < history.length(); i++) {
            JSONObject item = history.optJSONObject(i);
            if (item == null || item.optString("package").isEmpty()) continue;
            String pkg = item.optString("package"), name = apps.getOrDefault(pkg, pkg);
            String status = item.optBoolean("confirmed") ? popup ? "已确认处理" : "已确认跳过" : "点击结果未确认";
            long time = item.optLong("time");
            packages.add(pkg);
            labels.add(name + " · " + status + (time > 0 ? "\n" + format.format(new Date(time)) : ""));
        }
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle(title).setNegativeButton("关闭", null);
        if (labels.isEmpty()) dialog.setMessage("暂无记录");
        else dialog.setItems(labels.toArray(new String[0]), (d, position) -> {
            String pkg = packages.get(position);
            new AlertDialog.Builder(this).setTitle("排除此应用？")
                    .setMessage(apps.getOrDefault(pkg, pkg))
                    .setPositiveButton("排除两项", (confirm, which) -> excludeFromHistory(pkg, null))
                    .setNeutralButton(popup ? "仅排除弹窗" : "仅排除开屏", (confirm, which) ->
                            excludeFromHistory(pkg, popup ? CustomSkipRule.POPUP : CustomSkipRule.SPLASH))
                    .setNegativeButton("取消", null).show();
        });
        if (history.length() > 0) dialog.setNeutralButton("清除记录", (d, w) -> {
            try {
                store.clearAdDetails(popup?"popup":"splash");
                toast("已清除该类明细和应用统计，总累计次数保留");
            } catch (IllegalStateException failure) { toast(failure.getMessage()); }
        });
        dialog.show();
    }
    void excludeFromHistory(String pkg, String mode) {
        Set<String> excluded = mode == null ? store.splashExcluded() : store.skipExcluded(mode);
        excluded.add(pkg);
        if (mode == null) store.setSplashExcluded(excluded); else store.setSkipExcluded(mode, excluded);
        render();
        toast("已排除此应用");
    }
    private java.util.function.Consumer<RuleSample> comparison;
    void clearComparison(){comparison=null;}
    void pickComparison(java.util.function.Consumer<RuleSample> selected){
        comparison=selected;
        try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),48);}
        catch(ActivityNotFoundException e){comparison=null;toast("未找到文件选择器");}
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if(request==DnsSourcePage.REQUEST){
            if(result==RESULT_OK&&data!=null&&data.getData()!=null)domainSources.importFile(data.getData());
            return;
        }
        if(request==CommunityHub.FILE_REQUEST){
            if(result==RESULT_OK&&data!=null&&data.getData()!=null)hub.importFile(data.getData());
            return;
        }
        if(request==RecognitionPage.FILE_REQUEST){
            if(result==RESULT_OK&&data!=null&&data.getData()!=null)new RecognitionPage(this).install(data.getData());
            return;
        }
        if(request==49){if(result==RESULT_OK&&data!=null&&data.getData()!=null)CommunityRulesPage.readFile(this,data.getData());return;}
        if(request==48&&result!=RESULT_OK){clearComparison();return;}
        if((request==47||request==48)&&result==RESULT_OK&&data!=null&&data.getData()!=null){
            android.net.Uri uri=data.getData();new Thread(()->{
                try(java.io.InputStream in=getContentResolver().openInputStream(uri)){
                    RuleSample sample=SnapshotImport.read(in);runOnUiThread(()->{
                        if(request==48){java.util.function.Consumer<RuleSample> use=comparison;clearComparison();if(use!=null&&!isDestroyed())use.accept(sample);return;}
                        if(!isDestroyed())new AlertDialog.Builder(this).setTitle("回放哪种规则？")
                            .setItems(new String[]{"开屏规则","弹窗规则"},(d,i)->SampleInspector.show(this,sample,i==0?"splash":"popup",null)).show();});
                }catch(Exception failure){runOnUiThread(()->toast("未能读取样本：请选择净屏 JSON 或不含输入控件的 GKD 快照 JSON / ZIP"));}
            },"sample-read").start();return;
        }
        if (request == VPN_CONSENT) {
            if (result == RESULT_OK) startFilter();
            else {
                pendingFilterStart = false;
                toast("未开启 VPN，网络设置未改变");
            }
            return;
        }
        String report = request == 20 ? pendingDiagnosticReport : null;
        if (request == 20) pendingDiagnosticReport = null;
        if ((request != 19 && request != 20 && request != 21 && request!=22) || result != RESULT_OK || data == null || data.getData() == null) return;
        if (request == 20 && report == null) { toast("报告预览已失效，请重新生成"); return; }
        try (java.io.OutputStream out = getContentResolver().openOutputStream(data.getData())) {
            if (out == null) throw new IllegalStateException();
            if(request==22){copySupportCode(out);toast("赞赏码已保存");return;}
            if (request == 21) {
                try (java.io.InputStream in = new java.io.FileInputStream(getApplicationInfo().sourceDir)) {
                    byte[] buffer = new byte[8192];
                    int length;
                    while ((length = in.read(buffer)) != -1) out.write(buffer, 0, length);
                }
                out.flush();
                toast("安装包已保存。请用手机自带文件管理找到它并覆盖安装，无需卸载");
                return;
            }
            out.write((request == 20 ? report : store.export()).getBytes(StandardCharsets.UTF_8));
            toast("报告已导出");
        } catch (Exception e) { toast(request == 21 ? "安装包保存未完成，请重试" : request==22?"图片保存未完成，请重试":"导出未完成，请重试"); }
    }
}

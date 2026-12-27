package app.clearscreen;

import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import static app.clearscreen.MainActivity.*;

/** A single decision on entry. Once running, show confirmed results and
 * the shortest paths to fixing a miss, testing, and teaching an exit. */
final class HomePage {
    private final MainActivity a;
    private final Store store;
    private final LocalTrends trends;
    private final boolean compact;
    private final TextView state,number,caption,subline;
    private final TextView[] split=new TextView[3];
    private final LinearLayout stats,totals;
    private final Button pause,primary,alternative,preview,test;
    private final StatusEmblem emblem;
    private final Switch launches,panels,swipes;
    private final TextView launchStatus,panelStatus,swipeStatus,cleanStatus;
    private final LinearLayout lesson;
    private String currentLesson="";
    private long displayed=-1,nextDayCheck;
    private LocalTrends.Span today;
    private String recovered;
    private static final int LIGHT=0xffd9f6e8;

    HomePage(MainActivity activity){
        a=activity;store=a.store;trends=new LocalTrends(a);
        Configuration config=a.getResources().getConfiguration();
        compact=config.screenWidthDp<355||config.screenWidthDp<420&&config.fontScale>1.12f;
        header();
        a.attachHomeNotices();
        lesson=a.column();a.body.addView(lesson);
        LinearLayout hero=a.card(a.body);
        GradientDrawable gradient=new GradientDrawable(GradientDrawable.Orientation.BL_TR,
                new int[]{0xff053e34,0xff07634e,0xff118260});
        gradient.setCornerRadius(a.dp(27));hero.setBackground(gradient);
        hero.setPadding(a.dp(20),a.dp(10),a.dp(20),a.dp(13));
        LinearLayout bar=row();
        state=a.bold("",15,Color.WHITE);state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        bar.addView(state,flex());
        pause=quietAction("",this::pause);
        pause.setTextSize(13);pause.setCompoundDrawablePadding(a.dp(5));
        pause.setCompoundDrawablesRelative(icon(R.drawable.ic_pause,15,LIGHT),null,null,null);
        bar.addView(pause);hero.addView(bar);
        totals=row();
        LinearLayout figures=a.column();
        caption=a.text("",14,LIGHT);figures.addView(caption);
        number=a.heading("0",compact?44:51,Color.WHITE);
        number.setLetterSpacing(-.028f);number.setIncludeFontPadding(false);
        number.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        number.setSingleLine(true);
        if(Build.VERSION.SDK_INT>=26)number.setAutoSizeTextTypeUniformWithConfiguration(18,compact?43:51,1,TypedValue.COMPLEX_UNIT_SP);
        number.setGravity(Gravity.CENTER_VERTICAL);
        figures.addView(number,new LinearLayout.LayoutParams(-1,a.dp(compact?56:65)));
        subline=a.text("",13,LIGHT);figures.addView(subline);
        totals.addView(figures,flex());
        emblem=new StatusEmblem(a);
        totals.addView(emblem,new LinearLayout.LayoutParams(a.dp(compact?82:124),a.dp(compact?86:110)));
        hero.addView(totals);
        stats=row();stats.setGravity(Gravity.CENTER);
        for(int i=0;i<split.length;i++){
            if(i>0){View divider=new View(a);divider.setBackgroundColor(0x42ffffff);stats.addView(divider,new LinearLayout.LayoutParams(a.dp(1),a.dp(15)));}
            split[i]=a.bold("",14,Color.WHITE);split[i].setGravity(Gravity.CENTER);
            stats.addView(split[i],flex());
        }
        stats.setMinimumHeight(a.dp(42));
        stats.setBackground(a.touchBackground(0x18ffffff,14,0x18ffffff));
        stats.setFocusable(true);stats.setOnClickListener(v->a.showPage(TRENDS));
        LinearLayout.LayoutParams statParams=new LinearLayout.LayoutParams(-1,-2);
        statParams.topMargin=a.dp(12);hero.addView(stats,statParams);
        primary=a.button("",true,this::act);
        primary.setTextColor(INK);
        primary.setBackground(a.touchBackground(LIME,15,0x28162e24));
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
        params.topMargin=a.dp(14);hero.addView(primary,params);
        alternative=quietAction("",this::secondary);
        hero.addView(alternative,new LinearLayout.LayoutParams(-1,-2));

        preview=a.button("规则试运行中 · 查看结果",false,a::showRulePreview);
        params=new LinearLayout.LayoutParams(-1,-2);params.bottomMargin=a.dp(12);
        a.body.addView(preview,params);

        LinearLayout actions=row();
        actions.addView(shortcut("刚才没跳过",R.drawable.ic_find,a::openRecentMiss),new LinearLayout.LayoutParams(0,-2,1.14f));
        LinearLayout.LayoutParams add=new LinearLayout.LayoutParams(0,-2,1);
        add.setMarginStart(a.dp(10));
        actions.addView(shortcut("新增规则",R.drawable.ic_add_rule,()->a.addRuleForApp("")),add);
        a.body.addView(actions);
        LinearLayout title=row();title.setPadding(0,a.dp(7),0,a.dp(3));
        title.addView(a.heading("自动跳过",18,INK),flex());
        test=flat("试跳一次",()->LocalConnectionCheck.show(a));
        title.addView(test);a.body.addView(title);
        LinearLayout features=menu();
        launches=toggle("开屏跳过",a::toggleSplash);
        panels=toggle("应用内广告",a::togglePopup);
        swipes=toggle("视频上滑",()->{
            if(!store.popupEnabled()){a.togglePopup();return;}
            store.setSwipeAdsEnabled(!store.swipeAdsEnabled());refresh();
        });
        launchStatus=a.settingRow(features,R.drawable.ic_splash,"开屏跳过",()->a.showPage(SKIP_MANAGEMENT),launches);
        panelStatus=a.settingRow(features,R.drawable.ic_popup,"应用内广告",()->a.showPage(POPUP_MANAGEMENT),panels);
        swipeStatus=a.settingRow(features,R.drawable.ic_video_swipe,"视频上滑",this::swipeSettings,swipes);
        a.featureRow(features,R.drawable.ic_focus,"增强识别",()->new RecognitionPage(a).open())
                .setText(recognitionSummary());
        Milestones.banner(a);
        LinearLayout more=row();
        more.addView(a.heading("规则与工具",18,INK),flex());
        more.addView(flat("更多工具",()->a.showPage(PURIFY)));a.body.addView(more);
        LinearLayout tools=menu();
        a.featureRow(tools,R.drawable.ic_rules,"精选规则",a::openRuleDirectory).setText("规则库、社区与订阅");
        if(AccessibilityRecovery.supported())a.featureRow(tools,R.drawable.ic_apps,"无障碍连接守护",a::openRecoveryPage)
                .setText(SkipKeepAliveService.recoveryRunning()?"已开启 · 查看连接记录":"检查后台运行和断连原因");
        if(a.networkFilterAvailable())a.filterStatus=a.featureRow(tools,R.drawable.ic_network,"网络广告过滤",()->a.showPage(6));
        cleanStatus=a.featureRow(tools,R.drawable.ic_settings,"系统广告设置",this::systemSettings);
        LinearLayout record=a.card(a.body);
        record.setPadding(a.dp(16),a.dp(4),a.dp(16),a.dp(4));
        a.linkAction(record,"处理记录与趋势",()->a.showPage(TRENDS));
        a.linkAction(record,"查看清理结果",()->{a.onlyUnfinished=false;a.showPage(1);});
        a.linkAction(record,"改动记录与恢复",()->a.showPage(2));
        a.refreshFilter();
        refresh();
    }
    private LinearLayout row(){
        LinearLayout layout=new LinearLayout(a);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }
    private LinearLayout menu(){
        LinearLayout section=a.card(a.body);
        section.setPadding(a.dp(8),a.dp(3),a.dp(8),a.dp(3));return section;
    }
    private static LinearLayout.LayoutParams flex(){return new LinearLayout.LayoutParams(0,-2,1);}
    private Drawable icon(int res,int dp,int color){
        Drawable icon=a.getDrawable(res).mutate();icon.setTint(color);icon.setBounds(0,0,a.dp(dp),a.dp(dp));return icon;
    }
    private void header(){
        LinearLayout top=row();
        if(!compact){
            ImageView mark=new ImageView(a);
            mark.setImageResource(R.drawable.ic_app);mark.setBackground(a.shape(GREEN,11));
            mark.setClipToOutline(true);top.addView(mark,new LinearLayout.LayoutParams(a.dp(33),a.dp(33)));
        }
        LinearLayout.LayoutParams name=flex();name.setMarginStart(compact?0:a.dp(9));
        top.addView(a.heading("净屏",compact?22:24,INK),name);
        if(a.getResources().getConfiguration().fontScale<1.45f)top.addView(flat("使用说明",()->a.showPage(3)));
        LinearLayout.LayoutParams support=new LinearLayout.LayoutParams(-2,-2);
        support.setMarginStart(a.dp(compact?3:10));
        top.addView(a.supportButton(),support);
        a.body.addView(top);a.space(a.body,14);
    }
    private Button flat(String title,Runnable onClick){
        Button b=a.button(title,false,onClick);b.setTextSize(14);
        b.setMinWidth(0);b.setMinimumWidth(0);b.setPadding(a.dp(5),0,a.dp(5),0);
        b.setBackground(a.touchBackground(Color.TRANSPARENT,12,0x12146e54));return b;
    }
    private Button quietAction(String label,Runnable action){
        Button b=flat(label,action);b.setTextColor(LIGHT);b.setBackground(a.touchBackground(0,12,0x22ffffff));return b;
    }
    private Button shortcut(String label,int resource,Runnable action){
        Button b=a.button(label,false,action);
        b.setBackground(a.touchBackground(a.surface(),17,0x1a16624c));
        b.setTextSize(compact?14:15);
        b.setMinHeight(a.dp(59));b.setTextColor(a.tint(INK));
        Configuration c=a.getResources().getConfiguration();
        boolean stacked=c.fontScale>=1.4f&&c.screenWidthDp<420;
        int horizontal=a.dp(stacked?4:compact?9:15);
        b.setPadding(horizontal,a.dp(10),horizontal,a.dp(10));
        Drawable mark=icon(resource,22,a.tint(GREEN));
        b.setCompoundDrawablesRelative(stacked?null:mark,stacked?mark:null,null,null);
        b.setCompoundDrawablePadding(a.dp(5));
        return b;
    }
    private String recognitionSummary(){
        RecognitionSettings prefs=new RecognitionSettings(a);
        if(Build.VERSION.SDK_INT<30)return "选择识别方式和扫描速度";
        return prefs.mode()==RecognitionSettings.Mode.ENHANCED?"已开启 · 管理授权应用":"内置识别包 · 可按应用开启";
    }
    private Switch toggle(String title,Runnable action){
        Switch control=new Switch(a);
        control.setContentDescription(title+"开关");
        control.setMinWidth(a.dp(48));control.setMinimumWidth(a.dp(48));
        control.setOnClickListener(v->{
            // Settings remain authoritative while the permission prompt is open.
            control.setChecked(!control.isChecked());
            action.run();
        });
        return control;
    }
    private void swipeSettings(){
        boolean on=store.swipeAdsEnabled();
        new android.app.AlertDialog.Builder(a).setTitle("视频上滑")
                .setMessage("只在广告明确提示可以上滑后切到下一条。想看完广告领金币时，可单独关闭此项。")
                .setPositiveButton(on?"关闭上滑":"开启上滑",(d,w)->{
                    store.setSwipeAdsEnabled(!on);a.render();
                    if(!on&&!store.popupEnabled())a.toast("已记住选择，开启「应用内广告」后生效");
                }).setNeutralButton("视频与弹窗设置",(d,w)->a.showPage(POPUP_MANAGEMENT))
                .setNegativeButton("取消",null).show();
    }
    private void systemSettings(){
        CleanerService service=CleanerService.get();
        if(service!=null&&service.busy)service.stop();
        else if(service!=null&&service.systemPreview()!=null)a.showPage(SYSTEM_CLEAN_PREVIEW);
        else a.chooseClean();
    }
    private void pause(){
        if(!store.pausedFromWidget()&&store.toggleFromWidget()){
            SkipKeepAliveService.sync(a);a.render();
        }
    }
    private void act(){
        if(store.pausedFromWidget()){a.resumeSelected();return;}
        if(!store.splashEnabled()&&!store.popupEnabled()){a.enableRecommended();return;}
        PermissionAccess.State permission=PermissionAccess.state(a);
        if(permission==PermissionAccess.State.DISCONNECTED&&AccessibilityRecovery.supported())a.openRecoveryPage();
        else if(permission!=PermissionAccess.State.READY)a.beginAccessibility();
        else if(CleanerService.get()!=null&&CleanerService.get().busy)systemSettings();
        else refresh();
    }
    private void secondary(){
        if(store.pausedFromWidget())return;
        if(!store.splashEnabled()&&!store.popupEnabled())a.enableAdFeatures(true,false);
        else a.enableRecommended();
    }
    private void figures(boolean running){
        long count=store.splashCount()+store.popupCount(),now=System.currentTimeMillis();
        if(count!=displayed||now>=nextDayCheck||now<nextDayCheck-60000){
            displayed=count;nextDayCheck=now+60000;
            today=trends.readSpan(now,1);recovered=a.recentRecoveryNote();
        }
        a.updateText(caption,"今日已跳过");
        String value=today.count()+" 次";
        if(!value.contentEquals(number.getText())){
            android.text.SpannableString text=new android.text.SpannableString(value);
            text.setSpan(new android.text.style.RelativeSizeSpan(.42f),value.length()-2,value.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            number.setText(text);
        }
        String hint=today.savedMs>0?"估计省下 "+LocalTrends.duration(today.savedMs):"查看处理记录  ›";
        if(running&&today.count()==0&&displayed==0)hint="等待下一次广告";
        a.updateText(subline,hint);
        a.updateText(split[0],"开屏 "+today.splash);
        a.updateText(split[1],"弹窗等 "+today.panels());
        a.updateText(split[2],"上滑 "+today.swipe);
    }
    void refresh(){
        boolean splash=store.splashEnabled(),popup=store.popupEnabled(),enabled=splash||popup;
        boolean paused=store.pausedFromWidget();
        CleanerService service=CleanerService.get();
        PermissionAccess.State access=PermissionAccess.state(a);
        boolean connected=access==PermissionAccess.State.READY&&service!=null;
        boolean waiting=access==PermissionAccess.State.DISCONNECTED;
        boolean busy=connected&&service.busy;
        boolean loading=connected&&enabled&&!busy&&!service.readyToSkip();
        boolean running=connected&&enabled&&!busy&&!loading;
        boolean first=!enabled&&!paused;
        String title=paused?"已暂停":first?connected?"无障碍已连接":"尚未开启":waiting?"开关已开启，服务未连接"
                :access==PermissionAccess.State.UNKNOWN?"暂时无法读取系统开关":!connected?"无障碍开关已关闭"
                :busy?"清理期间暂停":loading?"正在准备规则":"正在运行";
        if(!title.contentEquals(state.getText())){
            state.setText(title);
            GradientDrawable dot=a.shape(running?LIME:paused?0xffcce4dc:0xffffd893,8);
            dot.setBounds(0,0,a.dp(8),a.dp(8));state.setCompoundDrawablePadding(a.dp(8));
            state.setCompoundDrawablesRelative(dot,null,null,null);
        }
        emblem.connected(running);
        boolean showStats=running||loading||paused;
        stats.setVisibility(showStats?View.VISIBLE:View.GONE);
        if(showStats){
            figures(running);
            if(!totals.isClickable())totals.setOnClickListener(v->a.showPage(TRENDS));
        }else{
            totals.setOnClickListener(null);totals.setClickable(false);
            a.updateText(caption,first?"打开应用时":"广告处理已暂停");
            a.updateText(number,first?"跳过广告":busy?"正在清理":waiting?"等待连接":"需要授权");
            a.updateText(subline,first?store.swipeAdsEnabled()?"开屏、弹窗和视频上滑":"开屏和弹窗，上滑已关"
                    :busy?"清理结束后自动恢复":waiting?"可查看后台连接记录":"打开「净屏」无障碍");
        }
        pause.setVisibility(running||loading?View.VISIBLE:View.GONE);
        a.updateText(pause,splash&&!popup?"暂停开屏跳过":"一键暂停");
        primary.setVisibility(showStats&&!paused?View.GONE:View.VISIBLE);
        a.updateText(primary,paused?"恢复广告处理":first?"一键开启":busy?"停止清理":waiting&&AccessibilityRecovery.supported()?"检查并重新连接":"打开手机设置");
        alternative.setVisibility(first||running&&(!splash||!popup)?View.VISIBLE:View.GONE);
        a.updateText(alternative,first?"只跳开屏":!splash?"开启开屏跳过":store.swipeAdsEnabled()?"同时开启弹窗和视频上滑":"同时开启弹窗");
        test.setVisibility(connected&&!busy?View.VISIBLE:View.GONE);
        launches.setChecked(splash);panels.setChecked(popup);swipes.setChecked(popup&&store.swipeAdsEnabled());
        launches.setEnabled(!paused);panels.setEnabled(!paused);swipes.setEnabled(!paused&&popup);
        String suffix=paused?"暂停中 · ":enabled&&!connected?"待连接 · ":"";
        a.updateText(launchStatus,running&&splash&&!recovered.isEmpty()?recovered:suffix+"打开应用时自动跳过");
        a.updateText(panelStatus,suffix+"关闭广告弹窗和插屏");
        a.updateText(swipeStatus,!popup&&!paused?store.swipeAdsEnabled()?"随应用内广告一起开启":"已单独关闭":suffix+"提示可以上滑时再翻页");
        a.updateText(cleanStatus,busy?"任务进行中 · 点此停止":connected&&service.systemPreview()!=null?"查看上次预览":"先预览，再决定是否调整");
        preview.setVisibility(RulePreview.LOCAL.hasSession()?View.VISIBLE:View.GONE);
        LearnedExit learning=connected?service.learning():null;
        String next=learning==null?"":learning.armed()+"|"+learning.suggestion();
        if(!currentLesson.equals(next)){
            currentLesson=next;lesson.removeAllViews();
            if(learning!=null)TeachingPage.notice(a,lesson,learning);
        }
    }
}

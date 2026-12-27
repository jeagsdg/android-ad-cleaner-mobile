package app.clearscreen;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.ViewConfiguration;
import android.widget.RemoteViews;

/** Home screen controls never enable a mode the owner had not selected. */
public final class ScreenWidget extends AppWidgetProvider {
    static final String PAUSE="app.clearscreen.WIDGET_PAUSE";
    static final String RESUME="app.clearscreen.WIDGET_RESUME";
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static boolean queued;
    private static long nextTapAt;

    static void pin(MainActivity a){
        AppWidgetManager manager=AppWidgetManager.getInstance(a);
        if(Build.VERSION.SDK_INT>=26&&manager!=null&&manager.isRequestPinAppWidgetSupported()){
            try{if(manager.requestPinAppWidget(new ComponentName(a,ScreenWidget.class),null,null))return;}
            catch(IllegalStateException|SecurityException ignored){}
        }
        a.toast("长按桌面空白处，在小组件列表中找到「净屏」");
    }
    static synchronized void refresh(Context context){
        if(queued)return;
        queued=true;
        Context app=context.getApplicationContext();
        MAIN.postDelayed(()->{
            synchronized(ScreenWidget.class){queued=false;}
            try{
                AppWidgetManager m=AppWidgetManager.getInstance(app);
                if(m!=null)update(app,m,m.getAppWidgetIds(new ComponentName(app,ScreenWidget.class)));
            }catch(RuntimeException ignored){/* Some launchers update on their own schedule. */}
        },380);
    }
    @Override public void onReceive(Context context,Intent intent){
        if(PAUSE.equals(intent.getAction())||RESUME.equals(intent.getAction())){
            // Fast launchers may replace the button between the two taps of one gesture.
            long now=SystemClock.uptimeMillis();
            if(now<nextTapAt)return;
            Store store=new Store(context);
            if(store.pausedFromWidget()==RESUME.equals(intent.getAction())&&store.toggleFromWidget()){
                nextTapAt=now+ViewConfiguration.getDoubleTapTimeout();
                SkipKeepAliveService.sync(context);
            }
            AppWidgetManager manager=AppWidgetManager.getInstance(context);
            if(manager!=null)update(context,manager,manager.getAppWidgetIds(new ComponentName(context,ScreenWidget.class)));
        }else super.onReceive(context,intent);
    }
    @Override public void onUpdate(Context context,AppWidgetManager manager,int[] ids){update(context,manager,ids);}
    private static void update(Context c,AppWidgetManager m,int[] ids){
        if(ids==null||ids.length==0)return;
        Store data=new Store(c);
        boolean enabled=data.splashEnabled()||data.popupEnabled();
        boolean paused=data.pausedFromWidget();
        long count=new LocalTrends(c).readSpan(System.currentTimeMillis(),1).count();
        int immutable=PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open=PendingIntent.getActivity(c,81,new Intent(c,MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("tab",0),immutable);
        PendingIntent toggle=PendingIntent.getBroadcast(c,paused?83:82,
                new Intent(c,ScreenWidget.class).setAction(paused?RESUME:PAUSE),immutable);
        RemoteViews view=new RemoteViews(c.getPackageName(),R.layout.screen_widget);
        CleanerService service=CleanerService.get();
        String state=paused?"已暂停":!enabled?"尚未开启":PermissionAccess.state(c)==PermissionAccess.State.OFF?"请开无障碍"
                :service==null?"等待连接":!service.readyToSkip()?"准备规则中":"正在运行";
        view.setTextViewText(R.id.widget_label,"净屏 · "+state);
        view.setTextViewText(R.id.widget_count,"今日 "+count+" 次");
        view.setTextViewText(R.id.widget_action,paused?"恢复":enabled?"暂停":"设置");
        view.setOnClickPendingIntent(R.id.widget_root,open);
        view.setOnClickPendingIntent(R.id.widget_action,enabled||paused?toggle:open);
        m.updateAppWidget(ids,view);
    }
}

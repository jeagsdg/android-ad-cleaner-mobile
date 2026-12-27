package app.clearscreen;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;

/** Temporary, user-operated picker. Touching the selection overlay never dispatches
 * a gesture into the underlying app. No screen capture or overlay permission. */
final class RulePicker {
    private final CleanerService service;
    private final WindowManager window;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable timeout=this::stop;
    private final Runnable offer=this::offerHandle;
    private View view;
    private String app="",mode="",page="";
    private LaunchTarget target, draftTarget;
    private int active=-1;
    private long latestTargetEvent;
    private boolean used;
    private Bundle pendingDraft;
    private long expires;
    RulePicker(CleanerService service){
        this.service=service;window=service.getSystemService(WindowManager.class);
    }

    static void begin(MainActivity screen,String scope){
        CleanerService service=CleanerService.get();
        if(service==null||PermissionAccess.state(screen)!=PermissionAccess.State.READY){
            screen.toast("请先连接净屏无障碍服务，再从目标应用选按钮");return;
        }
        if(service.busy){screen.toast("系统清理结束后再选按钮");return;}
        if(scope.isEmpty()){screen.chooseInstalledApp(selected->begin(screen,selected),"没有可供选择的应用");return;}
        if(CustomSkipRule.protectedPackage(scope)){screen.toast("此应用不开放选取");return;}
        LaunchTarget target=new LaunchTarget(screen,scope);
        if(target.launch==null){screen.toast("找不到启动入口，可从已保存样本选按钮");return;}
        String name=screen.launcherApps().getOrDefault(scope,scope);
        new AlertDialog.Builder(screen).setTitle("去「"+name+"」选按钮")
                .setMessage("打开应用后，广告出现时点「净屏 · 选按钮」。净屏会暂停对它的自动操作，读取一次可见控件并隐藏正文。点亮框只会起草规则，不会点广告。离开应用或 90 秒后结束。")
                .setPositiveButton("选择开屏按钮",(d,w)->start(screen,service,target,CustomSkipRule.SPLASH))
                .setNeutralButton("选择弹窗按钮",(d,w)->start(screen,service,target,CustomSkipRule.POPUP))
                .setNegativeButton("取消",null).show();
    }
    private static void start(MainActivity screen,CleanerService service,LaunchTarget target,String mode){
        if(service!=CleanerService.get()||service.busy||service.picker==null
                ||PermissionAccess.state(screen)!=PermissionAccess.State.READY){
            screen.toast("服务状态已变化，请重新检查");return;
        }
        if(!target.current(screen))return;
        service.startPicking();
        service.picker.arm(target,mode);
        try{screen.startActivity(target.launch);}
        catch(ActivityNotFoundException|SecurityException e){service.picker.stop();screen.toast("无法打开目标应用");}
    }
    void arm(LaunchTarget selected,String kind){
        stop();target=selected;app=selected.pkg;mode=kind;pendingDraft=null;draftTarget=null;
        latestTargetEvent=SystemClock.uptimeMillis();
        handler.postDelayed(timeout,90000);
    }
    boolean observes(String pkg){return !app.isEmpty()&&app.equals(pkg);}
    boolean active(){return !app.isEmpty();}
    void stop(){
        handler.removeCallbacks(offer);handler.removeCallbacks(timeout);
        detach();app="";mode="";active=-1;page="";used=false;target=null;
    }
    void close(){stop();pendingDraft=null;draftTarget=null;handler.removeCallbacksAndMessages(null);}
    private boolean current(){
        if(target!=null&&!service.busy&&PermissionAccess.stillSelected(service)&&target.installed())return true;
        stop();
        return false;
    }
    private void detach(){
        View old=view;view=null;
        if(old!=null&&old.isAttachedToWindow())try{window.removeViewImmediate(old);}catch(IllegalArgumentException ignored){}
    }
    void event(AccessibilityEvent event){
        if(app.isEmpty())return;
        if(service.busy){stop();return;}
        int type=event.getEventType();
        if(type==AccessibilityEvent.TYPE_WINDOWS_CHANGED){
            if(used)checkWindow();
            return;
        }
        if(event.getPackageName()==null)return;
        if(type!=AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED&&type!=AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)return;
        String pkg=event.getPackageName().toString();
        // Window registration can delay the launcher's state event until after
        // target content. Don't let it resume automatic clicks during selection.
        long when=event.getEventTime();
        boolean stale=when>0&&when<latestTargetEvent;
        if(!observes(pkg)){
            if(!used||stale||type!=AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)return;
            if(pkg.equals(service.getPackageName()))return;
            checkWindow();return;
        }
        if(type==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED&&event.getClassName()!=null){
            String name=event.getClassName().toString();
            if(PopupAdRules.protectedActivity(name)){stop();return;}
            if(stale&&active!=event.getWindowId())return;
            if((!stale||page.isEmpty())&&!name.startsWith("android.")&&!name.startsWith("androidx.")&&name.contains("."))page=name;
        }
        if(event.getWindowId()<0)return;
        latestTargetEvent=Math.max(latestTargetEvent,when);
        used=true;
        if(view==null||active!=event.getWindowId())checkWindow();
    }
    private void checkWindow(){
        handler.removeCallbacks(offer);
        handler.post(offer);
    }
    private AccessibilityNodeInfo focusedRoot(){
        if(!current())return null;
        android.os.PowerManager power=service.getSystemService(android.os.PowerManager.class);
        android.app.KeyguardManager guard=service.getSystemService(android.app.KeyguardManager.class);
        if(app.isEmpty()||service.busy||power==null||!power.isInteractive()||guard==null||guard.isKeyguardLocked()
                ||CustomSkipRule.protectedPackage(app)||PopupAdRules.protectedActivity(page))return null;
        AccessibilityNodeInfo node=service.getRootInActiveWindow();
        if(node==null||node.getWindowId()<0||node.getPackageName()==null)return null;
        AccessibilityWindowInfo info=node.getWindow();
        if(info==null||!info.isActive()||!info.isFocused()||info.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION)return null;
        if(android.os.Build.VERSION.SDK_INT>=30&&info.getDisplayId()!=android.view.Display.DEFAULT_DISPLAY)return null;
        return node;
    }
    private AccessibilityNodeInfo root(){
        AccessibilityNodeInfo node=focusedRoot();
        return node!=null&&node.getWindowId()==active&&app.contentEquals(node.getPackageName())?node:null;
    }
    private int dp(int v){return Math.round(v*service.getResources().getDisplayMetrics().density);}
    private TextView button(String text,Runnable action){
        TextView b=new TextView(service);b.setTextColor(Color.WHITE);b.setTextSize(15);b.setText(text);
        b.setGravity(Gravity.CENTER);b.setMinHeight(dp(48));b.setMinWidth(dp(48));
        b.setPadding(dp(12),0,dp(12),0);b.setOnClickListener(v->action.run());return b;
    }
    private void attach(View next,boolean sheet){
        detach();
        int size=sheet?-1:-2;
        WindowManager.LayoutParams p=new WindowManager.LayoutParams(size,size,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        p.gravity=sheet?Gravity.TOP|Gravity.START:Gravity.CENTER_VERTICAL|Gravity.END;
        p.x=sheet?0:dp(10);
        p.setTitle("净屏 · 手动选取");
        try{window.addView(next,p);view=next;}
        catch(WindowManager.BadTokenException|SecurityException|IllegalStateException unavailable){stop();}
    }
    private void offerHandle(){
        if(app.isEmpty())return;
        // Events can refer to an IME, a starting window or a dialog that no
        // longer exists. Only the focused application owns the picker.
        AccessibilityNodeInfo node=focusedRoot();
        if(node==null||!app.contentEquals(node.getPackageName())){
            if(!active())return;
            detach();
            if(node!=null&&active>=0){stop();return;}
            handler.postDelayed(offer,300);return;
        }
        if(active!=node.getWindowId()){detach();active=node.getWindowId();}
        if(view!=null)return;
        used=true;
        LinearLayout bar=new LinearLayout(service);
        GradientDrawable bg=new GradientDrawable();bg.setColor(0xff105942);bg.setCornerRadius(dp(24));
        bar.setBackground(bg);bar.setElevation(dp(7));
        bar.addView(button("净屏 · 选按钮",this::inspect));
        TextView exit=button("×",this::stop);exit.setContentDescription("结束选取");bar.addView(exit);
        attach(bar,false);
    }
    private void inspect(){
        AccessibilityNodeInfo root=root();
        if(root==null){stop();return;}
        List<AccessibilityNodeInfo> nodes=UiDriver.walkComplete(root);
        RuleSample sample=RuleSample.capture(app,page,active,nodes);
        if(sample==null||!sample.complete||nodes.isEmpty()){
            Toast.makeText(service,"页面含输入框或控件不完整，请换到广告页再试",Toast.LENGTH_SHORT).show();return;
        }
        List<RuleSample.Item> items=RuleCanvas.exits(sample);
        if(items.isEmpty()){
            Toast.makeText(service,"没有可识别的退出控件，可回净屏手动创建规则",Toast.LENGTH_SHORT).show();return;
        }
        attach(new MapView(sample,items),true);
    }
    static RuleSample.Item hit(List<RuleSample.Item> targets,int x,int y,int tolerance){
        RuleSample.Item best=null;long area=Long.MAX_VALUE;
        for(RuleSample.Item item:targets){
            Rect rect=new Rect(item.bounds);rect.inset(-tolerance,-tolerance);
            long size=rect.width()*(long)rect.height();
            if(rect.contains(x,y)&&size<area){best=item;area=size;}
        }
        return best;
    }
    private void choose(RuleSample sample,RuleSample.Item item){
        if(root()==null||!observes(sample.pkg)){stop();return;}
        Bundle draft=RuleCanvas.draft(sample,item);
        if(mode.equals(CustomSkipRule.POPUP)&&draft.getString("label","").isEmpty())
            draft.putString("label",item.text!=null?item.text:item.desc==null?"":item.desc);
        draft.putString("pkg",app);draft.putString("mode",mode);
        pendingDraft=draft;draftTarget=target;expires=SystemClock.elapsedRealtime()+60000;
        stop();
        try{service.startActivity(new Intent(service,MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("tab",MainActivity.CUSTOM_RULES));}
        catch(ActivityNotFoundException|SecurityException blocked){
            Toast.makeText(service,"回到净屏继续编辑，草稿保留一分钟",Toast.LENGTH_SHORT).show();
        }
        handler.postDelayed(()->{if(pendingDraft==draft){pendingDraft=null;draftTarget=null;}},60000);
    }
    void restore(MainActivity screen){
        if(used)stop();
        if(pendingDraft==null)return;
        Bundle draft=pendingDraft;pendingDraft=null;
        LaunchTarget selected=draftTarget;draftTarget=null;
        if(SystemClock.elapsedRealtime()>expires||screen.isFinishing())return;
        if(selected==null||!selected.current(screen))return;
        screen.addRuleForApp(draft.getString("pkg"),draft.getString("mode"),draft);
    }
    private final class MapView extends View {
        final RuleSample sample;
        final List<RuleSample.Item> items;
        final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG);
        final int[] origin=new int[2];
        final RectF rect=new RectF();
        private RuleSample.Item touched;
        private static final int SELECT=0x01040000;
        MapView(RuleSample sample,List<RuleSample.Item> items){
            super(service);this.sample=sample;this.items=items;
            setContentDescription("选择高亮的广告退出按钮，点空白取消");
            setClickable(true);
        }
        @Override protected void onDraw(Canvas c){
            getLocationOnScreen(origin);
            c.drawColor(0x66203532);
            brush.setColor(0xffb2f571);brush.setStrokeWidth(dp(3));brush.setStyle(Paint.Style.STROKE);
            for(RuleSample.Item item:items){
                rect.set(item.bounds);rect.offset(-origin[0],-origin[1]);rect.inset(-dp(5),-dp(5));
                c.drawRoundRect(rect,dp(14),dp(14),brush);
            }
            brush.setStyle(Paint.Style.FILL);brush.setColor(0xff104937);
            rect.set(dp(20),getHeight()*.53f-dp(26),getWidth()-dp(20),getHeight()*.53f+dp(26));
            c.drawRoundRect(rect,dp(24),dp(24),brush);
            brush.setColor(Color.WHITE);brush.setTextAlign(Paint.Align.CENTER);brush.setTextSize(dp(15));
            c.drawText("点亮框选按钮，点空白取消",getWidth()/2f,rect.centerY()+dp(5),brush);
        }
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info){
            super.onInitializeAccessibilityNodeInfo(info);
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_DISMISS);
            for(int i=0;i<items.size();i++)info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                    SELECT+i,"选择 "+(i+1)+" · "+items.get(i).title()));
        }
        @Override public boolean performAccessibilityAction(int action,Bundle args){
            if(action==AccessibilityNodeInfo.ACTION_DISMISS){stop();return true;}
            if(action>=SELECT&&action-SELECT<items.size()){
                choose(sample,items.get(action-SELECT));return true;
            }
            return super.performAccessibilityAction(action,args);
        }
        @Override public boolean performClick(){
            super.performClick();
            RuleSample.Item selected=touched;touched=null;
            if(selected==null&&items.size()==1)selected=items.get(0);
            if(selected!=null)choose(sample,selected);
            return true;
        }
        @Override public boolean onTouchEvent(MotionEvent e){
            if(e.getActionMasked()==MotionEvent.ACTION_UP){
                touched=hit(items,(int)e.getRawX(),(int)e.getRawY(),dp(9));
                if(touched==null){stop();return true;}
                performClick();
            }
            return true;
        }
    }
}

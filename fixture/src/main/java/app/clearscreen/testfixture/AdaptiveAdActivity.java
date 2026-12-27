package app.clearscreen.testfixture;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** A deterministic, offline ad fixture. Only actual clicks and content arrivals write results. */
public final class AdaptiveAdActivity extends Activity {
    private String scenario;
    private FrameLayout page;
    private boolean finished;
    private boolean locked;

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        String name=getIntent().getStringExtra("case");
        scenario=name==null?"plain":name;
        page=new FrameLayout(this);
        page.setBackgroundColor(0xff163e34);
        setContentView(page);
        log("START",false);
        if(scenario.equals("idle")||scenario.equals("late")){
            LinearLayout content=new LinearLayout(this);
            content.setOrientation(LinearLayout.VERTICAL);
            for(int i=1;i<=24;i++)content.addView(text("普通内容 "+i),-1,dp(28));
            page.addView(content,-1,-1);
            log("HOME",true);
            if(scenario.equals("late"))page.postDelayed(this::advert,4200);
        }else advert();
    }

    private int dp(int x){return Math.round(getResources().getDisplayMetrics().density*x);}
    private TextView text(String s){
        TextView v=new TextView(this);
        v.setGravity(Gravity.CENTER);
        v.setTextSize(16);v.setTextColor(Color.WHITE);
        v.setText(s);return v;
    }
    private void place(FrameLayout parent,View view,int width,int height,int gravity,int margin){
        FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(width<0?-1:dp(width),dp(height),gravity);
        p.setMargins(dp(12),dp(margin),dp(12),dp(70));
        parent.addView(view,p);
    }
    private int ref(String id){return getResources().getIdentifier(id,"id",getPackageName());}
    private void advert(){
        if(isFinishing()||isDestroyed()||finished)return;
        page.removeAllViews();
        FrameLayout panel=new FrameLayout(this);
        boolean sdk=scenario.startsWith("sdk"),cue=scenario.startsWith("cue");
        if(sdk)panel.setId(ref("main_adv_background"));
        else if(!cue&&!scenario.equals("unmarked"))panel.setId(ref(scenario.equals("nested")?"ksad_splash_root_container":"fl_third_splash_container"));
        page.addView(panel,-1,-1);
        if(sdk){
            android.widget.ImageView image=new android.widget.ImageView(this);
            if(!scenario.equals("sdkMissing"))image.setId(ref("adver_image_view"));
            image.setOnClickListener(v->log("OUTBOUND",true));
            panel.addView(image,-1,-1);
        }else if(!cue&&!scenario.equals("nobadge"))place(panel,text("广告"),46,30,Gravity.TOP|Gravity.LEFT,64);
        TextView cta=text("查看详情");
        cta.setBackgroundColor(0xffa44512);
        cta.setOnClickListener(v->log("OUTBOUND",true));
        place(panel,cta,-1,54,Gravity.BOTTOM,0);
        if(scenario.equals("consent")||scenario.equals("cueConsent")){
            TextView prompt=text("同意并支付");prompt.setOnClickListener(v->log("PAY",true));
            place(panel,prompt,120,48,Gravity.CENTER,0);
        }
        if(scenario.equals("reward")||scenario.equals("cueReward"))place(panel,text("观看广告领取"),150,54,Gravity.CENTER,0);
        if(scenario.equals("nested"))for(int i=0;i<7;i++){
            FrameLayout child=new FrameLayout(this);
            panel.addView(child,-1,-1);
            panel=child;
        }
        View target;
        boolean timer=scenario.startsWith("timer")||sdk||cue;
        if(scenario.contains("Silent")&&(cue||sdk)){
            int seconds=scenario.endsWith("15")?15:3;
            locked=true;
            // Repaints without a content-change accessibility event. A fresh
            // node query sees the new caption, while a cached node stays locked.
            View silent=new View(this){
                final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG);
                String caption(){
                    if(locked)return seconds+(sdk?"s后关闭":"秒后可跳过广告");
                    return scenario.contains("Bait")?"查看详情":sdk?"关闭":"跳过广告";
                }
                @Override public void onInitializeAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo info){
                    super.onInitializeAccessibilityNodeInfo(info);
                    info.setText(caption());
                }
                @Override protected void onDraw(Canvas c){
                    brush.setTextAlign(Paint.Align.CENTER);brush.setTextSize(dp(16));brush.setColor(Color.WHITE);
                    c.drawText(caption(),getWidth()/2f,getHeight()/2f-(brush.ascent()+brush.descent())/2,brush);
                }
            };
            if(sdk)silent.setId(ref("skip_ad_text_view"));
            silent.postDelayed(()->{
                if(finished||isDestroyed())return;
                locked=false;silent.invalidate();log("READY",true);
            },seconds*1000L);
            target=silent;
        }else if(scenario.equals("split")||scenario.equals("poison")){
            LinearLayout row=new LinearLayout(this);
            row.setGravity(Gravity.CENTER);
            String[] labels=scenario.equals("split")?new String[]{"跳","过","广告"}:new String[]{"跳过","并下载"};
            for(String label:labels)row.addView(text(label),-2,-1);
            target=row;
        }else if(scenario.equals("painted")||scenario.equals("learn")){
            target=new View(this){
                final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
                @Override protected void onDraw(Canvas c){
                    p.setTextAlign(Paint.Align.CENTER);p.setTextSize(dp(17));p.setColor(Color.WHITE);
                    c.drawText("跳过",getWidth()/2f,getHeight()/2f-(p.ascent()+p.descent())/2,p);
                }
            };
            if(scenario.equals("learn"))target.setId(ref("unknown_control"));
        }else{
            TextView label=text("×");
            if(scenario.equals("plain")||scenario.equals("late"))label.setText("跳过广告");
            if(scenario.equals("caption"))label.setText("跳过｜5秒钟");
            if(scenario.equals("english"))label.setText("Skip ad · 5 sec");
            if(scenario.equals("icon")){label.setText("");label.setId(ref("btn_splash_skip"));}
            if(scenario.equals("bait")){label.setContentDescription("查看详情");}
            if(scenario.equals("desc")){label.setText("");label.setContentDescription("点击关闭广告");}
            if(timer){
                locked=true;
                int seconds=scenario.endsWith("15")?15:scenario.endsWith("35")?35:scenario.endsWith("47")?47:3;
                if(cue){
                    String wait=seconds+"秒后可跳过广告";
                    label.setText(scenario.equals("cueDesc")?"":wait);
                    if(scenario.equals("cueDesc"))label.setContentDescription(wait);
                }else if(sdk){
                    label.setId(ref("skip_ad_text_view"));
                    label.setText(seconds+"s后关闭");
                }else{
                    label.setText("还需"+seconds+"秒后可关闭广告");
                    label.setContentDescription("跳过");
                }
                label.postDelayed(()->{
                    if(finished||isDestroyed())return;
                    if(scenario.equals("sdkFrozen")||scenario.equals("cueFrozen"))return;
                    locked=false;log("READY",true);
                    if(cue){
                        if(scenario.equals("cueDesc"))label.setContentDescription("跳过广告");
                        else if(scenario.equals("cueOther")){
                            label.setVisibility(View.INVISIBLE);
                            TextView other=text("跳过广告");
                            other.setOnClickListener(v->log("OTHER",true));
                            place(page,other,154,46,Gravity.TOP|Gravity.RIGHT,60);
                        }else{
                            if(scenario.equals("cueMoved"))label.setTranslationY(dp(360));
                            label.setText(scenario.equals("cueBait")?"跳过并下载":"跳过广告");
                        }
                    }else label.setText(scenario.equals("sdkBait")?"领取奖励":sdk?"关闭":"跳过");
                },seconds*1000L);
            }
            target=label;
        }
        if(scenario.equals("duplicate")){
            TextView other=text("关闭");
            other.setOnClickListener(v->log("OTHER",true));
            place(panel,other,62,32,Gravity.TOP|Gravity.RIGHT,130);
        }
        target.setBackgroundColor(0xff162420);
        target.setOnClickListener(v->{
            if(locked){log("EARLY",true);return;}
            if(finished){log("DOUBLE",true);return;}
            finished=true;
            log("EXIT",true);
            page.removeAllViews();
            page.addView(text("已进入正文"),-1,-1);
            log("CONTENT",true);
        });
        place(panel,target,sdk?114:timer?156:108,46,Gravity.TOP|Gravity.RIGHT,60);
        target.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener(){
            @Override public boolean onPreDraw(){
                target.getViewTreeObserver().removeOnPreDrawListener(this);
                log("VISIBLE",true);return true;
            }
        });
    }
    private void log(String step,boolean append){
        try(FileOutputStream f=openFileOutput("results.txt",append?MODE_APPEND:MODE_PRIVATE)){
            f.write((SystemClock.elapsedRealtime()+" "+step+"\n").getBytes(StandardCharsets.UTF_8));
        }catch(IOException e){throw new IllegalStateException(e);}
    }
}

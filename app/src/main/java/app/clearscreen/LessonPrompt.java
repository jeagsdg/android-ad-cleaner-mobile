package app.clearscreen;

import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.Consumer;

/** An explicit action for a user-started lesson. Some ads detach their button
 * inside its click listener before Android can send TYPE_VIEW_CLICKED. The bar
 * is separate from the target, and is never used as a coordinate overlay. */
final class LessonPrompt {
    static final String CLASS_NAME="app.clearscreen.LessonPrompt";
    private final CleanerService service;
    private final WindowManager windows;
    private final Handler main;
    private final Runnable dismiss=this::hide;
    private final Consumer<LearnedExit.Candidate> test;
    private final Runnable cancel;
    private LinearLayout bar;
    private LearnedExit.Candidate showing;

    LessonPrompt(CleanerService service,Handler main,Consumer<LearnedExit.Candidate> test,Runnable cancel){
        this.service=service;
        this.main=main;
        windows=service.getSystemService(WindowManager.class);
        this.test=test;
        this.cancel=cancel;
    }

    void offer(LearnedExit.Candidate candidate,Rect screen){
        if(showing!=null&&candidate!=null&&showing.key.equals(candidate.key)&&showing.target.equals(candidate.target)){
            showing=candidate;
            main.removeCallbacks(dismiss);
            main.postDelayed(dismiss,1400);
            return;
        }
        hide();
        if(candidate==null||windows==null)return;
        Rect button=PlayerAd.bounds(candidate.target);
        String location=(button.centerX()<screen.centerX()?"左":"右")+(button.centerY()<screen.centerY()?"上角":"下角");
        LinearLayout next=new LinearLayout(service){
            @Override public CharSequence getAccessibilityClassName(){return CLASS_NAME;}
        };
        next.setGravity(Gravity.CENTER_VERTICAL);
        next.setPadding(dp(12),dp(5),dp(5),dp(5));
        next.setBackground(shape(0xff123f34,22));
        next.setElevation(dp(5));
        TextView label=label("净屏教学",13,0xffd2f7e8);
        label.setPadding(0,0,dp(11),0);
        next.addView(label);
        TextView use=label("试点"+location,15,0xff103f32);
        use.setBackground(shape(0xffc7f48d,17));
        use.setPadding(dp(13),0,dp(13),0);
        use.setOnClickListener(v->{
            if(bar!=next||showing==null)return;
            LearnedExit.Candidate selected=showing;
            hide();
            test.accept(selected);
        });
        next.addView(use);
        TextView stop=label("结束",14,Color.WHITE);
        stop.setPadding(dp(12),0,dp(8),0);
        stop.setOnClickListener(v->{if(bar==next){hide();cancel.run();}});
        next.addView(stop);
        WindowManager.LayoutParams p=new WindowManager.LayoutParams(-2,-2,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        p.gravity=Gravity.CENTER;
        p.setTitle("净屏 · 教学试点");
        try{
            windows.addView(next,p);
            bar=next;showing=candidate;
            main.postDelayed(dismiss,1400);
        }catch(WindowManager.BadTokenException|SecurityException|IllegalStateException ignored){
            // A regular tap with a valid event source can still be learned.
        }
    }

    void hide(){
        if(bar==null)return;
        main.removeCallbacks(dismiss);
        LinearLayout old=bar;
        bar=null;showing=null;
        if(old!=null)try{windows.removeViewImmediate(old);}catch(IllegalArgumentException ignored){}
    }
    private TextView label(String text,int size,int color){
        TextView view=new TextView(service);
        view.setText(text);view.setTextSize(size);view.setTextColor(color);
        view.setGravity(Gravity.CENTER);view.setMinHeight(dp(48));view.setMinWidth(dp(48));
        return view;
    }
    private int dp(int value){return Math.round(service.getResources().getDisplayMetrics().density*value);}
    private GradientDrawable shape(int color,int radius){
        GradientDrawable background=new GradientDrawable();background.setColor(color);
        background.setCornerRadius(dp(radius));return background;
    }
}

package app.clearscreen;

import android.content.Context;
import android.content.SharedPreferences;
import android.widget.LinearLayout;

final class Milestones {
    private Milestones(){}
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences("thanks",0);}
    static long milestone(long count){
        if(count<50)return 0;
        long mark=50;
        for(long step:new long[]{100,500,1000,5000,10000,50000})if(count>=step)mark=step;
        return mark;
    }
    static void banner(MainActivity a){
        SharedPreferences settings=prefs(a);
        if(!settings.getBoolean("show",true))return;
        long step=milestone(a.store.splashCount()+a.store.popupCount());
        if(step==0||step<=settings.getLong("seen",0))return;
        LinearLayout card=a.card(a.body);
        card.setBackground(a.shape(a.dark()?0xff402a20:0xffffecdc,19));
        int tone=a.dark()?0xffffcb9e:0xff863a16;
        card.addView(a.bold("已为你关闭 "+step+" 次广告",17,tone));a.space(card,5);
        card.addView(a.text("如果净屏对你有用，欢迎支持下一次适配。",14,tone));
        LinearLayout actions=new LinearLayout(a);
        Runnable dismiss=()->{settings.edit().putLong("seen",step).apply();card.setVisibility(android.view.View.GONE);};
        android.widget.Button contribute=a.button("赞赏作者",false,()->{dismiss.run();a.showPage(8);});
        android.widget.Button mute=a.button("不再提醒",false,()->{settings.edit().putBoolean("show",false).apply();dismiss.run();});
        for(android.widget.Button b:new android.widget.Button[]{contribute,mute}){
            b.setTextColor(tone);b.setBackground(a.touchBackground(0,12,0x14863a16));
            actions.addView(b,new LinearLayout.LayoutParams(0,-2,1));
        }
        a.space(card,4);card.addView(actions);
        card.postDelayed(()->{
            if(card.isAttachedToWindow()&&card.isShown())settings.edit().putLong("seen",step).apply();
        },1400);
    }
    static void progress(MainActivity a){
        LinearLayout card=a.card(a.body);
        long count=a.store.splashCount()+a.store.popupCount();
        card.addView(a.bold(count==0?"把等待的时间还给你":"已陪你跳过 "+count+" 次广告",19,MainActivity.GREEN));
        a.space(card,6);
        a.paragraph(card,"我们维护开屏和弹窗规则，也在改进本地视觉识别。你的支持能帮助我们继续复查广告样本、调试机型和修复漏跳。");
        a.historyToggle(card,"显示里程碑赞赏提醒",prefs(a).getBoolean("show",true),
                enabled->prefs(a).edit().putBoolean("show",enabled).apply());
    }
}

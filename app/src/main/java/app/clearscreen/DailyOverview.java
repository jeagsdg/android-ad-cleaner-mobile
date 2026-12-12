package app.clearscreen;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/** Time-windowed totals start with this version. Optional app details can be removed independently. */
final class DailyOverview {
    private final MainActivity screen;
    private final LocalTrends data;
    private final TextView today,week,month,saved;
    private long shown=-1,nextRefresh;
    DailyOverview(MainActivity screen,LinearLayout host){
        this.screen=screen;data=new LocalTrends(screen);
        LinearLayout card=screen.card(host);
        card.setBackground(screen.touchBackground(screen.surface(),19,0x17177256));
        card.setPadding(screen.dp(17),screen.dp(15),screen.dp(15),screen.dp(17));
        LinearLayout title=new LinearLayout(screen);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.addView(screen.bold("处理记录",16,MainActivity.INK),new LinearLayout.LayoutParams(0,-2,1));
        title.addView(screen.text("查看趋势  ›",13,MainActivity.GREEN));
        card.addView(title);screen.space(card,13);
        LinearLayout row=new LinearLayout(screen);
        today=stat(screen,row,screen.getResources().getConfiguration().screenWidthDp<355?"今日":"今日已关闭",true);
        week=stat(screen,row,"近 7 天",false);
        month=stat(screen,row,"近 30 天",false);
        card.addView(row);
        saved=screen.text("",14,MainActivity.GREEN);saved.setPadding(0,screen.dp(11),0,0);card.addView(saved);
        card.setFocusable(true);card.setOnClickListener(v->screen.showPage(MainActivity.TRENDS));
        refresh();
    }
    private static TextView stat(MainActivity screen,LinearLayout row,String name,boolean prominent){
        LinearLayout cell=screen.column();cell.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView number=screen.bold("0",24,prominent?MainActivity.GREEN:MainActivity.INK);
        number.setSingleLine(true);number.setGravity(Gravity.CENTER);
        if(android.os.Build.VERSION.SDK_INT>=26)number.setAutoSizeTextTypeUniformWithConfiguration(13,25,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        number.setMinHeight(screen.dp(33));
        cell.addView(number);screen.space(cell,3);
        TextView tag=screen.text(name,12,MainActivity.MUTED);tag.setGravity(Gravity.CENTER);cell.addView(tag);
        row.addView(cell,new LinearLayout.LayoutParams(0,-2,1));
        return number;
    }
    void refresh(){
        long all=screen.store.splashCount()+screen.store.popupCount();
        long now=System.currentTimeMillis();
        if(all==shown&&now<nextRefresh)return;
        shown=all;nextRefresh=now+60000;
        LocalTrends.Span summary=data.readSpan(now,30);
        screen.updateText(today,Long.toString(summary.histogram[29]));
        long recent=0;
        for(int day=23;day<30;day++)recent+=summary.histogram[day];
        screen.updateText(week,Long.toString(recent));
        screen.updateText(month,Long.toString(summary.count()));
        long time=data.readSpan(now,1).savedMs;
        saved.setVisibility(time>0?View.VISIBLE:View.GONE);
        if(time>0)screen.updateText(saved,"今天估计省下 "+LocalTrends.duration(time));
    }
    static void detail(MainActivity screen,int days,IntConsumer change){
        screen.header("本机统计","处理记录","按实际确认关闭的时间统计，从 3.5 起记录。");
        LocalTrends.Span totals=new LocalTrends(screen).readSpan(System.currentTimeMillis(),days);
        LinearLayout tabs=new LinearLayout(screen);
        for(int range:new int[]{1,7,30}){
            Button b=screen.button(range==1?"今天":range+" 天",days==range,()->change.accept(range));
            b.setSelected(range==days);b.setPadding(screen.dp(4),0,screen.dp(4),0);
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,-2,1);
            if(range!=1)params.setMarginStart(screen.dp(6));
            tabs.addView(b,params);
        }
        screen.body.addView(tabs);screen.space(screen.body,12);
        LinearLayout main=screen.card(screen.body);
        main.addView(screen.bold("已确认关闭",15,MainActivity.MUTED));
        screen.space(main,5);main.addView(screen.heading(totals.count()+" 次",31,MainActivity.GREEN));
        screen.space(main,8);
        screen.paragraph(main,"开屏 "+totals.splash+" 次　·　使用中 "+totals.popup+" 次");
        if(days>1&&totals.count()>0){
            main.addView(new Bars(screen,totals.histogram),new LinearLayout.LayoutParams(-1,screen.dp(104)));
            LinearLayout legend=new LinearLayout(screen);
            legend.addView(screen.text((days-1)+" 天前",12,MainActivity.MUTED),new LinearLayout.LayoutParams(0,-2,1));
            legend.addView(screen.text("今天",12,MainActivity.MUTED));main.addView(legend);
        }
        screen.space(main,14);
        screen.paragraph(main,totals.savedMs>0?"估计节省 "+LocalTrends.duration(totals.savedMs):"暂无可核实的节省时间");
        screen.paragraph(main,"只计算带有倒计时证据、已确认提前关闭的广告。");
        screen.linkAction(main,days==1?"分享今日记录":days==7?"生成周报":"生成月报",()->ReportShare.preview(screen,totals));
        if(!totals.apps.isEmpty()&&screen.store.keepsSkipDetails()){
            screen.sectionTitle("关闭次数最多的应用");
            LinearLayout apps=screen.card(screen.body);
            List<Map.Entry<String,Long>> rows=new ArrayList<>(totals.apps.entrySet());
            rows.sort(Map.Entry.<String,Long>comparingByValue().reversed());
            Map<String,String> names=screen.launcherApps();
            for(Map.Entry<String,Long> row:rows.subList(0,Math.min(rows.size(),5))){
                String pkg=row.getKey();
                screen.linkAction(apps,names.getOrDefault(pkg,pkg)+"　"+row.getValue()+" 次",()->screen.openRuleDirectory(pkg));
            }
        }
        LinearLayout gaps=screen.card(screen.body);
        gaps.addView(screen.bold("需要留意",17,MainActivity.INK));
        screen.space(gaps,8);screen.paragraph(gaps,"无安全出口 "+totals.missed+" 次　·　结果不确定 "+totals.unconfirmed+" 次\n反馈误点 "+totals.wrong+" 次");
        screen.linkAction(gaps,"查看完整统计口径和累计数据",screen::showObservedSessions);
        screen.linkAction(gaps,"诊断刚才的漏跳",screen::openRecentMiss);
        screen.linkAction(screen.body,"支持净屏的维护",()->screen.showPage(8));
    }
    private static final class Bars extends View {
        final long[] counts;
        final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF box=new RectF();
        final long max;
        Bars(MainActivity context,long[] data){
            super(context);counts=data;long peak=1;
            StringBuilder spoken=new StringBuilder("从最早到今天每日关闭次数");
            for(long value:data){peak=Math.max(peak,value);spoken.append("，").append(value);}
            max=peak;setContentDescription(spoken);
        }
        @Override protected void onDraw(Canvas canvas){
            super.onDraw(canvas);
            float step=getWidth()/(float)counts.length,h=getHeight()*.77f,base=getHeight()*.91f;
            for(int i=0;i<counts.length;i++){
                float height=h*counts[i]/max;
                ink.setColor(counts[i]==0?0xff93a9a0:i==counts.length-1?0xff138562:0xff79c8a5);
                box.set(i*step+step*.18f,base-Math.max(2,height),step*(i+.82f),base);
                canvas.drawRoundRect(box,step*.12f,step*.12f,ink);
            }
        }
    }
}

package app.clearscreen;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.IntConsumer;

final class MainNavigation {
    private static final String[] LABELS={"首页","应用","净化","规则","我的"};
    private static final int[] PAGES={0,MainActivity.APP_ADS,MainActivity.PURIFY,MainActivity.RULE_DIRECTORY,3};
    static void attach(MainActivity screen,LinearLayout shell,int selected,IntConsumer open){
        LinearLayout strip=new LinearLayout(screen);
        strip.setGravity(Gravity.CENTER);strip.setBackgroundColor(screen.surface());
        strip.setPadding(screen.dp(6),screen.dp(6),screen.dp(6),screen.dp(6));
        for(int i=0;i<LABELS.length;i++){
            int page=PAGES[i];boolean active=page==selected;
            LinearLayout item=screen.column();item.setGravity(Gravity.CENTER);
            item.setSelected(active);item.setFocusable(true);item.setContentDescription(LABELS[i]);
            item.setOnClickListener(v->{
                if(!active)v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                open.accept(page);
            });
            item.setBackground(screen.touchBackground(0,16,0x20188165));
            int color=active?MainActivity.GREEN:MainActivity.MUTED;
            Icon icon=new Icon(screen,i,screen.tint(color));
            if(active)icon.setBackground(screen.shape(screen.tint(MainActivity.MINT),17));
            item.addView(icon,new LinearLayout.LayoutParams(screen.dp(49),screen.dp(31)));
            TextView title=active?screen.bold(LABELS[i],12,color):screen.text(LABELS[i],12,color);
            title.setGravity(Gravity.CENTER);
            title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            screen.space(item,2);item.addView(title);
            item.setMinimumHeight(screen.dp(51));
            strip.addView(item,new LinearLayout.LayoutParams(0,-2,1));
        }
        shell.addView(strip,new LinearLayout.LayoutParams(-1,-2));
    }
    private static final class Icon extends View{
        private final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path lines=new Path();
        Icon(MainActivity context,int kind,int color){
            super(context);
            ink.setStyle(Paint.Style.STROKE);ink.setStrokeWidth(1.9f);ink.setColor(color);
            ink.setStrokeJoin(Paint.Join.ROUND);ink.setStrokeCap(Paint.Cap.ROUND);
            if(kind==0){
                lines.moveTo(3,10);lines.lineTo(12,3);lines.lineTo(21,10);lines.lineTo(21,19);
                lines.quadTo(21,21,19,21);lines.lineTo(5,21);lines.quadTo(3,21,3,19);lines.close();
                lines.moveTo(9,16);lines.lineTo(15,16);
            }else if(kind==1){
                for(int y=3;y<=14;y+=11)for(int x=3;x<=14;x+=11)
                    lines.addRoundRect(new RectF(x,y,x+7,y+7),1.7f,1.7f,Path.Direction.CW);
            }else if(kind==2){
                lines.moveTo(12,2);lines.cubicTo(13,9,14,10,21,11);
                lines.cubicTo(14,12,13,13,12,21);lines.cubicTo(11,13,10,12,3,11);
                lines.cubicTo(10,10,11,9,12,2);lines.close();
                lines.moveTo(19,2);lines.lineTo(19,6);lines.moveTo(17,4);lines.lineTo(21,4);
                lines.moveTo(5,17);lines.lineTo(5,21);lines.moveTo(3,19);lines.lineTo(7,19);
            }else if(kind==3){
                lines.addRoundRect(new RectF(4,2.5f,20,21.5f),3,3,Path.Direction.CW);
                lines.moveTo(8,8);lines.lineTo(16,8);
                lines.moveTo(8,13);lines.lineTo(10.5f,15.5f);lines.lineTo(16,11);
            }else{
                lines.addCircle(12,7.4f,4.1f,Path.Direction.CW);
                lines.moveTo(4,20.5f);lines.cubicTo(4,12,20,12,20,20.5f);
            }
        }
        @Override protected void onDraw(Canvas canvas){
            float unit=getHeight()/30f;canvas.save();canvas.translate(getWidth()/2f-12*unit,3*unit);
            canvas.scale(unit,unit);canvas.drawPath(lines,ink);canvas.restore();
        }
    }
    private MainNavigation(){}
}

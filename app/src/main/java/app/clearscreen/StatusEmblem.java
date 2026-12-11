package app.clearscreen;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Draws an inline state indicator at text scale, with no idle animator. */
final class StatusEmblem extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path tick=new Path();
    private final RectF face=new RectF(15,11,49,53);
    private boolean active;
    StatusEmblem(MainActivity screen){
        super(screen);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        paint.setStrokeJoin(Paint.Join.ROUND);paint.setStrokeCap(Paint.Cap.ROUND);
        tick.moveTo(23,32);tick.lineTo(29,38);tick.lineTo(41,25);
    }
    void connected(boolean value){
        if(active==value)return;
        active=value;invalidate();
    }
    @Override protected void onDraw(Canvas c){
        float u=Math.min(getWidth(),getHeight())/64f;
        c.save();c.scale(u,u);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x2854e4bb);
        c.save();c.rotate(17,32,32);c.drawRoundRect(face,8,8,paint);c.restore();
        paint.setColor(active?0xffd7f5b5:0xffc7e6db);
        c.drawRoundRect(face,8,8,paint);
        paint.setColor(0xff17503d);paint.setStrokeWidth(3.6f);paint.setStyle(Paint.Style.STROKE);
        if(active)c.drawPath(tick,paint);
        else{c.drawLine(27,26,27,38,paint);c.drawLine(37,26,37,38,paint);}
        c.restore();
    }
}

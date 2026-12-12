package app.clearscreen;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/** Scalable panels and reflections drawn in the live theme. Animation is a single
 * entrance or state transition, so the home page is still at rest. */
final class StatusEmblem extends View {
    private final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF face=new RectF(-30,-36,30,36);
    private final Path check=new Path(),light=new Path();
    private final Shader glass=new LinearGradient(-28,-28,28,32,
            0xffffffff,0xffb2f5d8,Shader.TileMode.CLAMP);
    private final Shader back=new LinearGradient(-26,-35,28,32,
            0x9671e0b7,0x2929aa7c,Shader.TileMode.CLAMP);
    private boolean active;
    private float arrival=1;
    private ValueAnimator motion;

    StatusEmblem(Context c){
        super(c);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        ink.setStrokeCap(Paint.Cap.ROUND);ink.setStrokeJoin(Paint.Join.ROUND);
        check.moveTo(-16,0);check.lineTo(-6,10);check.lineTo(16,-12);
        light.moveTo(0,-1);
        light.cubicTo(.1f,-.24f,.24f,-.1f,1,0);light.cubicTo(.24f,.1f,.1f,.24f,0,1);
        light.cubicTo(-.1f,.24f,-.24f,.1f,-1,0);light.cubicTo(-.24f,-.1f,-.1f,-.24f,0,-1);
        light.close();
    }
    void connected(boolean value){
        if(active==value)return;
        active=value;
        if(isAttachedToWindow())animateOnce();
        invalidate();
    }
    private void animateOnce(){
        if(Build.VERSION.SDK_INT>=26&&!ValueAnimator.areAnimatorsEnabled())return;
        if(motion!=null)motion.cancel();
        motion=ValueAnimator.ofFloat(0,1);
        motion.setDuration(540);
        motion.setInterpolator(new DecelerateInterpolator(2));
        motion.addUpdateListener(v->{arrival=(float)v.getAnimatedValue();invalidate();});
        motion.start();
    }
    @Override protected void onAttachedToWindow(){super.onAttachedToWindow();animateOnce();}
    @Override protected void onDetachedFromWindow(){
        if(motion!=null)motion.cancel();
        super.onDetachedFromWindow();
    }
    private void glint(Canvas c,float x,float y,float r,int color){
        c.save();c.translate(x,y);c.rotate(18*(1-arrival));c.scale(r*arrival,r*arrival);
        ink.setStyle(Paint.Style.FILL);ink.setColor(color);c.drawPath(light,ink);c.restore();
    }
    private void layer(Canvas c,float x,float y,float angle,Shader material,float scale){
        c.save();c.translate(x,y);c.rotate(angle);c.scale(scale,scale);
        ink.setStyle(Paint.Style.FILL);
        ink.setAlpha(255);
        ink.setShader(material);c.drawRoundRect(face,16,16,ink);
        ink.setShader(null);ink.setStyle(Paint.Style.STROKE);ink.setStrokeWidth(1.5f);
        ink.setColor(0x99e2fff4);c.drawRoundRect(face,16,16,ink);c.restore();
    }
    @Override protected void onDraw(Canvas c){
        float u=Math.min(getWidth()/138f,getHeight()/110f);
        c.save();c.translate((getWidth()-138*u)/2,(getHeight()-110*u)/2);c.scale(u,u);
        layer(c,66-20*arrival,55,20*arrival,back,.89f);
        layer(c,72-8*arrival,54,5*arrival,back,.99f);
        c.save();c.translate(72+11*arrival,55);c.rotate(-11*arrival);
        ink.setStyle(Paint.Style.FILL);ink.setColor(0x54113a31);
        c.save();c.translate(0,6);c.drawRoundRect(face,16,16,ink);c.restore();
        layer(c,0,0,0,glass,1f);
        ink.setStrokeWidth(7.4f);ink.setColor(0xff087954);
        if(active)c.drawPath(check,ink);
        else{c.drawLine(-6,-9,-6,9,ink);c.drawLine(6,-9,6,9,ink);}
        c.restore();
        glint(c,117,20,14,0xffd7ff8e);
        glint(c,126,43,5,0xffc5ffe2);
        glint(c,24,82,8,0xffc8f780);
        glint(c,36,14,4,0xffffffff);
        c.restore();
    }
}

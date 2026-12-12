package app.clearscreen;

import android.app.AlertDialog;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** A wireframe of redacted controls. Geometry helps the user pick, never drives a coordinate tap. */
@android.annotation.SuppressLint("ViewConstructor") // Created with a live, redacted sample. Never inflated from XML.
final class RuleCanvas extends View {
    private final MainActivity screen;
    private final RuleSample sample;
    private final Rect frame=new Rect();
    private final RectF box=new RectF();
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<RuleSample.Item> targets;
    private int selection;
    private float scale,dx,dy;
    private Runnable changed;
    static void chooseMode(MainActivity screen,RuleSample sample){
        new AlertDialog.Builder(screen).setTitle("广告出现在哪里？")
                .setItems(new String[]{"打开应用时","使用过程中"},(d,i)->show(screen,sample,i==0?"splash":"popup",null))
                .setNegativeButton("取消",null).show();
    }
    static List<RuleSample.Item> exits(RuleSample sample) {
        List<RuleSample.Item> found=new ArrayList<>();
        for(RuleSample.Item item:sample.candidates){
            if(!item.visible||item.bounds.isEmpty())continue;
            String label=word(item);
            boolean clear=SplashSkipper.skipLabel(label)||label.matches("关闭|關閉|[xX×]");
            boolean named=item.id!=null&&item.id.toLowerCase(Locale.ROOT).matches(".*(skip|dismiss|ad_close|close_ad|iv_close).*");
            if(clear||named&&item.click)found.add(item);
        }
        return found;
    }
    private static String word(RuleSample.Item item){
        return item.text!=null?item.text:item.desc==null?"":item.desc;
    }
    static Bundle draft(RuleSample sample,RuleSample.Item selected){
        Bundle preset=new Bundle();
        String label=word(selected);
        boolean timed=label.matches(".*[0-9０-９].*");
        preset.putString("label",timed&&selected.id!=null?"":label);
        preset.putString("id",selected.id==null?"":selected.id);
        preset.putString("activity",sample.page);
        RuleSample.Item closest=null;
        for(RuleSample.Item parent=selected.parent;parent!=null&&closest==null;parent=parent.parent){
            for(RuleSample.Item item:sample.candidates){
                if(item==selected||!item.visible||item.click||item.text==null||!SplashSkipper.adMarker(item.text))continue;
                if(parent.bounds.contains(item.bounds)){closest=item;break;}
            }
        }
        if(closest!=null)preset.putString("prompt",closest.text);
        return preset;
    }
    static void show(MainActivity screen,RuleSample sample,String mode,MissedAdCapture.Session session){
        List<RuleSample.Item> targets=exits(sample);
        if(targets.isEmpty()){
            new AlertDialog.Builder(screen).setTitle("这次没找到可选的退出按钮")
                    .setMessage("可以重新采集广告出现时的页面，或按广告按钮上的文字手动填写。")
                    .setPositiveButton("手动填写",(d,w)->screen.addRuleForApp(sample.pkg,mode,null))
                    .setNegativeButton("返回",null).show();return;
        }
        LinearLayout content=screen.skipDialogContent();
        RuleCanvas map=new RuleCanvas(screen,sample,targets);
        screen.paragraph(content,"点选示意图中的按钮。页面正文已隐藏，规则会按控件特征匹配。");
        content.addView(map,new LinearLayout.LayoutParams(-1,screen.dp(238)));
        TextView selected=screen.bold("",17,MainActivity.INK);
        selected.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(selected);
        TextView detail=screen.text("",14,MainActivity.MUTED);
        screen.space(content,4);content.addView(detail);
        AlertDialog alert=new AlertDialog.Builder(screen).setTitle("从页面选按钮").setView(screen.scrollDialogContent(content))
                .setPositiveButton("生成规则",null).setNegativeButton("取消",null).create();
        map.changed=()->{
            RuleSample.Item item=targets.get(map.selection);
            selected.setText(screen.getString(R.string.map_item_title,map.selection+1,targets.size(),item.title()));
            try{
                RuleSample.Result result=sample.evaluate(item.selector());
                detail.setText(result.count==1&&sample.complete?"这份样本中只有一个匹配。保存前仍可修改。"
                        :result.explanation()+" 可在样本实验室补充限定条件。");
            }catch(IllegalArgumentException invalid){detail.setText("这个控件需要手动指定条件。");}
            map.invalidate();
        };
        if(targets.size()>1)screen.linkAction(content,"从列表选择",()->{
            String[] labels=new String[targets.size()];
            for(int i=0;i<targets.size();i++)labels[i]=(i+1)+"　"+targets.get(i).title();
            new AlertDialog.Builder(screen).setTitle("退出按钮").setSingleChoiceItems(labels,map.selection,(d,i)->{
                map.selection=i;map.changed.run();d.dismiss();
            }).setNegativeButton("取消",null).show();
        });
        if(screen.networkFilterAvailable())screen.linkAction(content,"用 AI 辅助起草",()->{
            if(!active(screen,sample,session))return;
            RuleSample.Item item=targets.get(map.selection);
            String label=word(item);
            String note=(mode.equals("popup")?"使用中弹窗":"开屏广告")+"，按钮写着「"+label+"」。";
            String prompt=draft(sample,item).getString("prompt","");
            if(!prompt.isEmpty())note+="提示为「"+prompt+"」。";
            alert.dismiss();AiRuleDraft.open(screen,screen.store.customSkipRules(),sample.pkg,note);
        });
        alert.setOnShowListener(d->alert.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(!active(screen,sample,session)){alert.dismiss();return;}
            RuleSample.Item item=targets.get(map.selection);
            Bundle preset=draft(sample,item);
            if(mode.equals("popup"))preset.putString("label",word(item));
            alert.dismiss();screen.addRuleForApp(sample.pkg,mode,preset);
        }));
        map.changed.run();alert.show();
    }
    private static boolean active(MainActivity screen,RuleSample sample,MissedAdCapture.Session session){
        if(session==null||MissedAdCapture.LOCAL.session(sample.pkg)==session)return true;
        screen.toast("本次采集已过期，请重新采集");return false;
    }
    private RuleCanvas(MainActivity screen,RuleSample sample,List<RuleSample.Item> targets){
        super(screen);this.screen=screen;this.sample=sample;this.targets=targets;
        for(RuleSample.Item item:sample.items)if(item.visible&&item.parent==null)frame.union(item.bounds);
        for(RuleSample.Item item:targets)frame.union(item.bounds);
        setClickable(true);setContentDescription("控件位置示意图，点击切换到下一个按钮");
    }
    private void project(Rect b){
        box.set(dx+scale*(b.left-frame.left),dy+scale*(b.top-frame.top),
                dx+scale*(b.right-frame.left),dy+scale*(b.bottom-frame.top));
    }
    @Override protected void onDraw(Canvas canvas){
        super.onDraw(canvas);
        int gap=screen.dp(21);
        scale=Math.min((getWidth()-2f*gap)/Math.max(1,frame.width()),(getHeight()-2f*gap)/Math.max(1,frame.height()));
        dx=(getWidth()-scale*frame.width())/2;dy=(getHeight()-scale*frame.height())/2;
        project(frame);paint.setColor(0xffe5eee8);canvas.drawRoundRect(box,screen.dp(8),screen.dp(8),paint);
        paint.setColor(0xffcadbd1);
        for(RuleSample.Item n:sample.items)if(n.visible&&n.children.length==0&&frame.contains(n.bounds)){
            project(n.bounds);if(box.width()>=4&&box.height()>=2&&box.height()<getHeight()*.24f)canvas.drawRoundRect(box,3,3,paint);
        }
        for(int i=0;i<=targets.size();i++){
            int index=i==targets.size()?selection:i;
            if(i==selection)continue;
            project(targets.get(index).bounds);float x=box.centerX(),y=box.centerY();
            paint.setColor(index==selection?MainActivity.GREEN:0xff506d60);
            canvas.drawCircle(x,y,screen.dp(index==selection?14:10),paint);
            paint.setColor(0xffffffff);paint.setTextAlign(Paint.Align.CENTER);paint.setTextSize(screen.dp(12));
            canvas.drawText(Integer.toString(index+1),x,y-(paint.ascent()+paint.descent())/2,paint);
        }
    }
    @Override public boolean performClick(){
        super.performClick();selection=(selection+1)%targets.size();changed.run();return true;
    }
    @Override public boolean onTouchEvent(MotionEvent event){
        if(event.getActionMasked()==MotionEvent.ACTION_UP){
            float best=screen.dp(24);int nearest=-1;
            for(int i=0;i<targets.size();i++){
                project(targets.get(i).bounds);
                float d=(float)Math.hypot(event.getX()-box.centerX(),event.getY()-box.centerY());
                if(d<best){best=d;nearest=i;}
            }
            if(nearest>=0){super.performClick();selection=nearest;changed.run();}
        }
        return true;
    }
}

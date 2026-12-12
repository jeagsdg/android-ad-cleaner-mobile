package app.clearscreen;

import android.app.AlertDialog;
import android.os.Bundle;
import android.widget.LinearLayout;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The lab reads only user-saved, redacted examples. It can suggest a replacement
 * or a tighter scope; installing it still goes through the normal preview flow. */
final class RuleLab {
    private RuleLab(){}
    static final class Family {
        final String pkg,mode,title;
        RuleSample latest;
        int examples;
        Family(RuleSample sample,String mode,String title){
            this.pkg=sample.pkg;this.latest=sample;this.mode=mode;this.title=title;
        }
    }
    static Map<String,Family> group(List<RuleSample> samples){
        Map<String,Family> result=new LinkedHashMap<>();
        for(RuleSample sample:samples){
            if(!sample.complete)continue;
            java.util.Set<String> seen=new java.util.HashSet<>();
            for(RuleSample.Item item:RuleCanvas.exits(sample)){
                String text=item.text!=null?item.text:item.desc!=null?item.desc:"";
                String byText=text.replaceAll("[0-9０-９]+","…");
                String key=item.id;
                String owner="";
                for(RuleSample.Item p=item.parent;p!=null;p=p.parent)
                    if(p.id!=null){owner=p.id;break;}
                String mode=SplashSkipper.skipLabel(text)||sample.page.toLowerCase(Locale.ROOT).contains("splash")
                        ?CustomSkipRule.SPLASH:CustomSkipRule.POPUP;
                String signature=sample.pkg+"\n"+mode+"\n"+owner+"\n"+(key==null?byText:key);
                if(!seen.add(signature))continue;
                String title=!byText.isEmpty()?byText:item.title();
                Family group=result.computeIfAbsent(signature,k->new Family(sample,mode,title));
                group.examples++;
            }
        }
        return result;
    }
    static void open(MainActivity a){
        new Thread(()->{
            List<RuleSample> examples=new ArrayList<>();
            int unavailable=0;
            try{
                List<File> files=new ArrayList<>(SampleLibrary.inventory(a,System.currentTimeMillis()).files);
                files.sort((x,y)->Long.compare(y.lastModified(),x.lastModified()));
                for(File file:files)try{examples.add(SampleLibrary.read(file));}catch(Exception broken){unavailable++;}
            }catch(Exception failure){unavailable++;}
            Map<String,Family> groups=group(examples);
            int skipped=unavailable;
            a.runOnUiThread(()->{
                if(a.isFinishing()||a.isDestroyed())return;
                LinearLayout content=a.skipDialogContent();
                a.paragraph(content,examples.size()+" 份本机样本，按应用、广告区域和退出控件归成 "+groups.size()+" 组。"
                        +(skipped>0?"另有 "+skipped+" 份无法读取。":""));
                AlertDialog dialog=new AlertDialog.Builder(a).setTitle("广告样本实验室")
                        .setView(a.scrollDialogContent(content)).setNegativeButton("关闭",null).create();
                if(groups.isEmpty()){
                    a.paragraph(content,"在「刚才没跳过」中记录一次脱敏页面并存入样本库。这里会归并倒计时不同、出口相同的样式。");
                    a.linkAction(content,"记录漏跳",()->{dialog.dismiss();a.openRecentMiss();});
                }else{
                    Map<String,String> names=a.launcherApps();
                    List<Family> ranked=new ArrayList<>(groups.values());
                    ranked.sort((x,y)->Integer.compare(y.examples,x.examples));
                    for(Family f:ranked)a.linkAction(content,names.getOrDefault(f.pkg,f.pkg)+"  ·  "+f.title+"  × "+f.examples,()->{
                        dialog.dismiss();RuleCanvas.show(a,f.latest,f.mode,null);
                    });
                }
                dialog.show();
            });
        },"local-sample-families").start();
    }
    private static boolean attributes(CustomSkipRule rule,RuleSample.Item n){
        if(!rule.viewId.isEmpty()&&!rule.viewId.equals(n.id))return false;
        if(rule.legacy){
            if(RuleSelector.structured(rule.label))
                return SelectorNode.matches(rule.pkg,n,new RuleSelector(rule.label).compiled,true);
            return new LegacySelector(rule.label).matchesAttributes(n.id==null?"":n.id,n.text==null?"":n.text,n.desc==null?"":n.desc);
        }
        return rule.label.isEmpty()||rule.label.equals(n.text)||rule.label.equals(n.desc);
    }
    static String explain(CustomSkipRule rule,RuleSample sample){
        if(!rule.pkg.equals(sample.pkg))return "请选择同一应用的页面。";
        if(!sample.complete)return "页面控件不完整，请重新采集后再对照。";
        if(!rule.activity.isEmpty()&&!rule.activity.equals(sample.page))return "页面已变化，原规则限定的页面和样本不同。";
        if(rule.backsOut()||rule.sequenceIndex>=0)return "连续步骤或返回动作需要在原应用试运行。";
        int id=0,word=0,targets=0;
        for(RuleSample.Item n:sample.items){
            if(!n.visible||n.bounds.isEmpty())continue;
            if(!rule.viewId.isEmpty()&&rule.viewId.equals(n.id))id++;
            if(rule.label.equals(n.text)||rule.label.equals(n.desc))word++;
            if(attributes(rule,n))targets++;
        }
        if(targets>1)return "同时匹配 "+targets+" 个控件，建议加上控件 ID 或限定页面。";
        if(targets==1)return "样本里能找到唯一目标。请再试运行，核对出现时机、广告提示和可点击状态。";
        if(!rule.viewId.isEmpty()&&id==0)return word>0?"按钮文字还在，控件 ID 已改变。":"当前页面找不到原来的控件 ID。";
        if(!rule.label.isEmpty()&&id>0)return "控件 ID 仍然存在，按钮文字或倒计时发生了变化。";
        return "未找到原来的控件。版本变化、文字脱敏或广告已消失都可能影响结果。";
    }
    static RuleSample.Item suggest(CustomSkipRule old,RuleSample sample){
        if(!sample.complete||!old.pkg.equals(sample.pkg)||old.sequenceIndex>=0||old.backsOut())return null;
        List<RuleSample.Item> exits=RuleCanvas.exits(sample);
        RuleSample.Item choice=null;
        int best=0;
        for(RuleSample.Item n:exits){
            String label=n.text!=null?n.text:n.desc==null?"":n.desc;
            int score=0;
            if(!old.viewId.isEmpty()&&old.viewId.equals(n.id))score+=8;
            if(!label.isEmpty()&&old.label.equals(label))score+=5;
            if(!label.isEmpty()&&SplashSkipper.explicitAd(label))score+=3;
            if(n.click)score++;
            if(score<=1)continue;
            if(score>best){best=score;choice=n;}else if(score==best)choice=null;
        }
        return choice;
    }
    static void troubleshoot(MainActivity a,CustomSkipRule rule){
        SampleLibrary.open(a,sample->{
            LinearLayout layout=a.skipDialogContent();
            a.paragraph(layout,explain(rule,sample));
            RuleSample.Item replacement=suggest(rule,sample);
            AlertDialog box=new AlertDialog.Builder(a).setTitle("检查规则").setView(a.scrollDialogContent(layout))
                    .setNegativeButton("返回",null).create();
            if(replacement!=null){
                a.space(layout,10);
                layout.addView(a.bold("建议复核  "+replacement.title(),16,MainActivity.GREEN));
                a.paragraph(layout,"先用普通页面排除误点，再预览并试运行。原规则不会自动改变。");
                a.linkAction(layout,"对照普通页并修改",()->{
                    box.dismiss();
                    SampleLibrary.open(a,negative->compare(a,rule,sample,negative,replacement),rule.pkg,"选同一应用的普通页");
                });
            }
            a.linkAction(layout,"在示意图中另选按钮",()->{box.dismiss();RuleCanvas.show(a,sample,rule.mode,null);});
            if(a.networkFilterAvailable()&&replacement!=null){
                a.linkAction(layout,"请 AI 帮我改写",()->{
                    box.dismiss();
                    Bundle data=RuleCanvas.draft(sample,replacement);
                    String text=replacement.text!=null?replacement.text:replacement.desc==null?"":replacement.desc;
                    String message=(rule.mode.equals("splash")?"开屏":"弹窗")+"按钮写着「"+text+"」。"
                            +(data.containsKey("prompt")?"独立提示是「"+data.getString("prompt")+"」。":"");
                    AiRuleDraft.open(a,a.store.customSkipRules(),rule.pkg,message);
                });
            }
            box.show();
        },rule.pkg,"选择最近一次广告页");
    }
    private static void compare(MainActivity a,CustomSkipRule rule,RuleSample ad,RuleSample ordinary,RuleSample.Item selected){
        if(!ordinary.complete||!ad.pkg.equals(ordinary.pkg)){
            a.toast("请使用目标应用的完整普通页样本");return;
        }
        String selector=selected.selector();
        int positive=ad.evaluate(selector).count,negative=ordinary.evaluate(selector).count;
        if(positive!=1||negative!=0){
            new AlertDialog.Builder(a).setTitle("需要更精确的条件")
                    .setMessage("广告页 "+positive+" 个匹配，普通页 "+negative+" 个匹配。请先补充上级控件或页面条件。")
                    .setPositiveButton("打开实验室",(d,w)->SampleInspector.show(a,ad,rule.mode,null)).setNegativeButton("返回",null).show();
            return;
        }
        Bundle draft=RuleCanvas.draft(ad,selected);
        draft.putBoolean("more",true);
        boolean editable=!rule.legacy&&!rule.gesture&&rule.scope==null&&rule.sequenceIndex<0&&rule.delayMs==0;
        new AlertDialog.Builder(a).setTitle("广告页 1 个，普通页 0 个")
                .setMessage("目标在这组样本中可区分。"+(editable?"接下来可以预览替换原规则。":"高级规则保留，新条件将另存为草稿。"))
                .setPositiveButton("查看修改",(d,w)->{
                    if(!editable){a.addRuleForApp(rule.pkg,rule.mode,draft);return;}
                    a.ruleForm=new LocalRuleForm(a,rule,rule.pkg,rule.mode,draft);
                    a.ruleForm.show();
                }).setNegativeButton("取消",null).show();
    }
}

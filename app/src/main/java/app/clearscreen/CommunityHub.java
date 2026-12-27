package app.clearscreen;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.view.Gravity;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

/** Community entries are individually previewed. Opening the directory never
 * activates a rule or transmits search terms or installed package names. */
final class CommunityHub {
    static final int FILE_REQUEST=84;
    private static final ExecutorService IO=Executors.newSingleThreadExecutor();
    private final MainActivity a;
    private CommunityCatalog file;
    private Uri opening;
    private String query="";
    private int filter,request;
    private List<CommunityCatalog.Preview> rows=Collections.emptyList();
    private LinearLayout results,controls;
    private TextView info;
    private boolean working, loadingLocal;

    CommunityHub(MainActivity activity){a=activity;}
    static final class Selection {
        final CommunityCatalog file;
        final Uri opening;
        final String query;
        final int filter;
        Selection(CommunityHub hub){
            file=hub.file;opening=hub.opening;query=hub.query;filter=hub.filter;
        }
    }
    void restore(Selection selection){
        file=selection.file;opening=selection.opening;query=selection.query;filter=selection.filter;
    }
    private boolean visible(){return !a.isFinishing()&&!a.isDestroyed()&&a.tab==MainActivity.COMMUNITY_HUB;}
    void show(){
        a.header("","社区规则","先看条件，试过再添加。每条规则都可以单独停用。");
        LinearLayout panel=a.card(a.body);
        panel.setFocusableInTouchMode(true);panel.requestFocus();
        EditText search=new EditText(a);
        search.setHint("搜索应用或广告样式");search.setSingleLine(true);search.setTextSize(16);
        a.styleSearch(search);search.setText(query);panel.addView(search);
        controls=new LinearLayout(a);panel.addView(controls);
        a.space(panel,9);info=a.text("读取本机目录…",13,MainActivity.MUTED);panel.addView(info);
        a.watchSkipSearch(search,()->{query=search.getText().toString();draw();});
        LinearLayout tools=new LinearLayout(a);
        if(a.networkFilterAvailable())tool(tools,"刷新目录",()->load(true,null));
        tool(tools,file==null?"打开文件":"返回内置目录",()->{
            if(file!=null){file=null;query="";filter=0;a.render();}else pickFile();
        });
        tool(tools,"投稿",this::contribute);
        a.body.addView(tools);a.space(a.body,10);
        results=a.column();a.body.addView(results);
        rows=Collections.emptyList();tabs();
        if(!working&&opening!=null)load(false,opening);
        else refreshIfIdle();
    }
    void refreshIfIdle(){
        if(!working&&visible())load(false,null);
    }
    private void tool(LinearLayout host,String title,Runnable use){
        Button b=a.button(title,false,use);
        b.setTextSize(14);b.setPadding(a.dp(4),0,a.dp(4),0);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);
        if(host.getChildCount()!=0)p.setMarginStart(a.dp(6));
        host.addView(b,p);
    }
    private void tabs(){
        controls.removeAllViews();
        String[] names={"全部","已添加","已订阅","有更新"};
        for(int i=0;i<names.length;i++){
            int selected=i;
            Button b=a.button(names[i],filter==i,()->{filter=selected;tabs();draw();});
            b.setTextSize(13);b.setPadding(a.dp(2),0,a.dp(2),0);b.setSelected(i==filter);
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);
            if(i!=0)p.setMarginStart(a.dp(4));controls.addView(b,p);
        }
    }
    private void load(boolean remote,Uri uri){
        // A recreated activity may still be loading its default directory
        // when Android delivers the document the user already selected.
        if(working&&!(loadingLocal&&uri!=null)){a.toast("正在读取目录");return;}
        int ticket=++request;
        loadingLocal=!remote&&uri==null;
        opening=uri;
        working=true;
        info.setText(remote?"正在检查社区更新…":"正在核对条目…");
        CommunityCatalog selected=file;
        IO.execute(()->{
            try{
                CommunityCatalog catalog=uri!=null?CommunityCatalog.readFile(a.getContentResolver().openInputStream(uri),uri.toString())
                        :remote?CommunityCatalog.refresh(a):selected!=null?selected:CommunityCatalog.current(a);
                List<CommunityCatalog.Preview> snapshots=catalog.previews(a);
                a.runOnUiThread(()->{
                    if(ticket!=request)return;
                    working=false;loadingLocal=false;opening=null;
                    if(!visible())return;
                    if(uri!=null||remote){
                        file=uri!=null?catalog:null;
                        query="";filter=0;
                        a.toast(uri!=null?"已打开文件，尚未添加任何规则":"已核对社区目录");
                        a.render();return;
                    }
                    rows=snapshots;
                    a.updateText(info,catalog.origin+" · 第 "+catalog.version+" 版 · 未签名投稿");
                    draw();
                });
            }catch(IOException|SecurityException|IllegalStateException|IllegalArgumentException failure){
                a.runOnUiThread(()->{
                    if(ticket!=request)return;
                    working=false;loadingLocal=false;opening=null;
                    if(!visible())return;
                    info.setText("目录读取失败，已保留本机规则");
                    if(rows.isEmpty())draw();
                });
            }
        });
    }
    private void draw(){
        if(!visible()||results==null)return;
        results.removeAllViews();
        String needle=query.trim().toLowerCase(Locale.ROOT);
        int count=0;
        for(CommunityCatalog.Preview p:rows){
            CommunityCatalog.Item item=p.item;
            boolean update=p.installed&&p.canApply;
            if(filter==1&&!p.installed||filter==2&&!p.subscribed||filter==3&&!update)continue;
            if(!(item.name+" "+item.description+" "+item.pkg+" "+item.author).toLowerCase(Locale.ROOT).contains(needle))continue;
            count++;
            LinearLayout card=a.card(results);
            card.setBackground(a.touchBackground(a.surface(),18,0x19118161));card.setFocusable(true);
            card.setOnClickListener(v->preview(p));
            LinearLayout title=new LinearLayout(a);title.setGravity(Gravity.CENTER_VERTICAL);
            title.addView(a.bold(item.name,17,MainActivity.INK),new LinearLayout.LayoutParams(0,-2,1));
            title.addView(a.bold(update?"可更新":p.installed?p.enabled?"已启用":"已暂停":"查看  ›",13,MainActivity.GREEN));
            card.addView(title);
            a.space(card,7);
            a.paragraph(card,item.description.isEmpty()?item.pkg:item.description);
            a.space(card,7);
            String scope=CustomSkipRule.SPLASH.equals(item.mode)?"开屏":"弹窗";
            card.addView(a.text(scope+"  ·  v"+item.version+(p.subscribed?"  ·  已订阅":"")
                    +(item.author.isEmpty()?"":"  ·  "+item.author),12,MainActivity.MUTED));
        }
        if(count==0&&!working){
            LinearLayout empty=a.card(results);
            a.paragraph(empty,needle.isEmpty()&&filter==3?"已添加的规则暂无更新。":"没有符合条件的规则。可以从目标应用点选按钮。");
            a.linkAction(empty,"去应用里选按钮",()->RulePicker.begin(a,""));
        }
    }
    private void pickFile(){
        if(working){a.toast("正在读取目录");return;}
        try{a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*"),FILE_REQUEST);}
        catch(ActivityNotFoundException|SecurityException e){a.toast("找不到文件选择器");}
    }
    void importFile(Uri uri){if(visible())load(false,uri);}
    private void contribute(){
        new AlertDialog.Builder(a).setTitle("分享一条本地规则")
                .setMessage("在自定义规则中选择「分享这条规则」，核对包名和条件后自行发布。请勿粘贴原始界面、账号或私人信息。")
                .setPositiveButton("选择本地规则",(d,w)->a.openCustomRules())
                .setNegativeButton("取消",null).show();
    }
    private void change(BooleanSupplier use,String done){
        if(working)return;
        working=true;
        IO.execute(()->{
            boolean ok;
            try{ok=use.getAsBoolean();}catch(IllegalArgumentException|IllegalStateException invalid){ok=false;}
            boolean saved=ok;
            a.runOnUiThread(()->{
                working=false;
                if(!visible())return;
                a.toast(saved?done:"目录或本机规则已变化，请重新查看");
                load(false,null);
            });
        });
    }
    private void preview(CommunityCatalog.Preview p){
        CommunityCatalog.Item item=p.item;
        LinearLayout form=a.skipDialogContent();
        a.paragraph(form,p.description);
        if(!item.description.isEmpty())a.paragraph(form,item.description);
        a.space(form,10);
        form.addView(a.bold("将应用的完整条件",14,MainActivity.INK));
        TextView code=a.text(p.json,12,MainActivity.MUTED);
        code.setTextIsSelectable(true);code.setTypeface(Typeface.MONOSPACE);
        a.space(form,6);form.addView(code);
        CheckBox follow=new CheckBox(a);follow.setText("每天检查新版，确认后再更新");follow.setChecked(p.subscribed);
        if(p.canApply&&item.canSubscribe&&!p.installed)form.addView(follow);
        AlertDialog box=new AlertDialog.Builder(a).setTitle(item.name).setView(a.scrollDialogContent(form))
                .setNegativeButton("返回",null).create();
        a.linkAction(form,"先试运行",()->{box.dismiss();a.beginRulePreview(CustomSkipRule.parse(p.json));});
        if(p.canApply)a.action(form,p.installed?"确认更新至 v"+item.version:"确认添加并启用",true,()->{
            box.dismiss();
            boolean subscribe=p.installed?p.subscribed:item.canSubscribe&&follow.isChecked();
            change(()->CommunityCatalog.confirm(a,p,subscribe),"规则已更新");
        });
        if(p.installed){
            a.linkAction(form,p.enabled?"暂停此规则":"重新启用",()->{
                box.dismiss();change(()->CommunityCatalog.setEnabled(a,p,!p.enabled),p.enabled?"已暂停":"已启用");
            });
            if(item.canSubscribe)a.linkAction(form,p.subscribed?"取消订阅更新":"订阅这条规则",()->{
                box.dismiss();change(()->CommunityCatalog.setSubscribed(a,p,!p.subscribed),p.subscribed?"已取消订阅":"已订阅");
            });
            if(p.canRollback)a.linkAction(form,"回到 v"+p.previousVersion,()->{
                box.dismiss();change(()->CommunityCatalog.rollback(a,p),"已恢复上一版");
            });
            a.linkAction(form,"移除这条投稿",()->new AlertDialog.Builder(a).setTitle("移除已安装的版本？")
                    .setMessage("其他规则和本机手写规则都会保留。")
                    .setPositiveButton("移除",(d,w)->{box.dismiss();change(()->CommunityCatalog.remove(a,p),"已移除");})
                    .setNegativeButton("取消",null).show());
        }
        a.linkAction(form,"复制这条规则",()->a.copyDiagnosticText(item.name,item.json));
        if(a.networkFilterAvailable())a.linkAction(form,"查看来源与讨论",()->a.openUpdateLink(item.issueUri()));
        box.show();
    }
}

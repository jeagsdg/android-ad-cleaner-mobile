package app.clearscreen;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Changes apply only after displaying the parsed list and getting confirmation. */
final class DnsSourcePage {
    static final int REQUEST=85;
    private final MainActivity a;
    private static final ExecutorService IO=Executors.newSingleThreadExecutor();
    private String pendingName;
    private DnsSources.Source pendingSource;
    private boolean busy;
    DnsSourcePage(MainActivity screen){a=screen;}

    private interface Load<T>{T read(DnsSources db)throws IOException;}
    private <T> void run(Load<T> loader,Consumer<T> done){
        if(busy){a.toast("上一个来源还在处理中");return;}
        busy=true;
        IO.execute(()->{
            try{
                T data=loader.read(new DnsSources(a));
                a.runOnUiThread(()->{busy=false;if(valid())done.accept(data);});
            }catch(IOException|IllegalArgumentException|IllegalStateException|SecurityException e){
                a.runOnUiThread(()->{
                    busy=false;
                    if(valid())new AlertDialog.Builder(a).setTitle("未能处理来源")
                            .setMessage("请检查文件格式、名称是否重复和网络连接。支持纯域名、Hosts 和整域名过滤规则，单个来源最大 4 MiB。")
                            .setPositiveButton("返回列表",(d,w)->open()).setNegativeButton("关闭",null).show();
                });
            }
        });
    }
    private boolean valid(){return !a.isFinishing()&&!a.isDestroyed()&&a.tab==6;}
    void open(){run(DnsSources::list,this::list);}
    private void list(List<DnsSources.Source> rows){
        LinearLayout page=a.skipDialogContent();
        a.paragraph(page,AdFilterService.sourceStatus());
        a.paragraph(page,"附加来源只在本机过滤 DNS。你的手动放行优先，现有连接可能仍使用旧的解析结果。");
        AlertDialog dialog=new AlertDialog.Builder(a).setTitle("域名来源").setView(a.scrollDialogContent(page))
                .setNegativeButton("完成",null).create();
        a.action(page,"添加域名列表",true,()->{dialog.dismiss();create();});
        if(rows.isEmpty()){
            a.space(page,10);a.paragraph(page,"可从本机文件导入，或手动更新你信任的 HTTPS 地址。");
        }
        for(DnsSources.Source row:rows){
            a.linkAction(page,row.name+" · "+(row.enabled?"已启用":"暂停")+" · v"+row.version,()->{
                dialog.dismiss();details(row);
            });
        }
        dialog.show();
    }
    private void create(){
        LinearLayout page=a.skipDialogContent();
        EditText title=a.skipRuleField(page,"来源名称","例如 个人过滤列表","");
        EditText url=a.skipRuleField(page,"HTTPS 地址","从文件导入时留空","");
        a.paragraph(page,"不会自动联网。仅在点「读取地址」或手动更新时访问来源。");
        AlertDialog dialog=new AlertDialog.Builder(a).setTitle("添加来源").setView(a.scrollDialogContent(page))
                .setPositiveButton("读取地址",null).setNeutralButton("选文件",null).setNegativeButton("取消",null).create();
        dialog.show();
        dialog.getButton(-1).setOnClickListener(v->{
            String name=title.getText().toString().trim(),link=url.getText().toString().trim();
            if(name.isEmpty()){title.setError("请填写名称");return;}
            if(!"https".equalsIgnoreCase(Uri.parse(link).getScheme())){url.setError("请使用 HTTPS 地址");return;}
            dialog.dismiss();a.toast("正在读取列表");
            check(db->db.previewHttps(name,link));
        });
        dialog.getButton(-3).setOnClickListener(v->{
            String name=title.getText().toString().trim();
            if(name.isEmpty()){title.setError("请填写名称");return;}
            dialog.dismiss();chooseFile(name,null);
        });
    }
    private void chooseFile(String name,DnsSources.Source old){
        pendingName=name;pendingSource=old;
        try{a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),REQUEST);}
        catch(ActivityNotFoundException|SecurityException unavailable){pendingName=null;pendingSource=null;a.toast("找不到文件选择器");}
    }
    void importFile(Uri file){
        String name=pendingName;DnsSources.Source prior=pendingSource;pendingName=null;pendingSource=null;
        if(name==null){a.toast("选择已过期，请重新打开列表");return;}
        check(db->prior==null?db.previewFile(name,a.getContentResolver().openInputStream(file))
                :db.previewFile(prior,a.getContentResolver().openInputStream(file)));
    }
    private static final class Info{
        final DnsSources.Preview preview;
        final DomainList list;
        final int before;
        Info(DnsSources.Preview preview,DnsSources db)throws IOException{
            this.preview=preview;
            list=DomainList.parse(preview.raw);
            before=preview.previous==null?0:DomainList.parse(db.raw(preview.previous)).size();
        }
    }
    private void check(Load<DnsSources.Preview> read){
        run(db->new Info(read.read(db),db),info->{
            DnsSources.Preview p=info.preview;
            if(!p.changed){a.toast("内容没有变化");open();return;}
            LinearLayout page=a.skipDialogContent();
            a.paragraph(page,p.url.isEmpty()?"本机文件":"网站 "+Uri.parse(p.url).getHost());
            page.addView(a.bold((p.previous==null?"":info.before+" → ")+info.list.size()+" 条拦截规则",20,MainActivity.GREEN));
            a.space(page,10);
            a.paragraph(page,"其中 "+info.list.subdomains()+" 条包含子域名。另有 "+info.list.exemptions()+" 条仅对本来源有效的例外。");
            a.paragraph(page,"跳过 "+info.list.ignored+" 条无效、受保护或不支持的内容，合并 "+info.list.duplicates+" 条重复。");
            a.paragraph(page,"这份列表可能影响应用加载。若异常，可随时暂停或还原上一版。");
            CheckBox enable=new CheckBox(a);enable.setText("保存后启用");enable.setChecked(p.previous!=null&&p.previous.enabled);page.addView(enable);
            new AlertDialog.Builder(a).setTitle(p.name).setView(a.scrollDialogContent(page))
                    .setPositiveButton("保存",(d,w)->{boolean on=enable.isChecked();save(db->db.confirm(p,on));})
                    .setNegativeButton("取消",null).show();
        });
    }
    private void save(Load<Boolean> change){
        run(change,ok->{a.toast(ok?"已保存":"列表有变化，请重新查看");open();});
    }
    private void details(DnsSources.Source s){
        LinearLayout page=a.skipDialogContent();
        a.paragraph(page,(s.remote?Uri.parse(s.url).getHost():"本机文件")+" · v"+s.version+" · "+Math.max(1,(s.bytes+1023)/1024)+" KB");
        AlertDialog box=new AlertDialog.Builder(a).setTitle(s.name).setView(a.scrollDialogContent(page))
                .setNegativeButton("返回",(d,w)->open()).create();
        a.action(page,s.enabled?"暂停来源":"启用来源",true,()->{
            box.dismiss();save(db->{if(!s.enabled)DomainList.parse(db.raw(s));return db.setEnabled(s,!s.enabled);});
        });
        a.linkAction(page,s.remote?"手动检查更新":"使用新文件更新",()->{
            box.dismiss();if(s.remote){a.toast("正在检查来源");check(db->db.refresh(s));}else chooseFile(s.name,s);
        });
        if(s.canRollback)a.linkAction(page,"恢复到 v"+s.previousVersion,()->{
            box.dismiss();save(db->{DomainList.parse(db.previousRaw(s));return db.rollback(s);});
        });
        a.linkAction(page,"移除来源",()->new AlertDialog.Builder(a).setTitle("移除「"+s.name+"」？")
                .setMessage("同时移除保留的上一版。内置域名和其他来源会保留。")
                .setPositiveButton("移除",(d,w)->{box.dismiss();save(db->db.remove(s));})
                .setNegativeButton("取消",null).show());
        box.show();
    }
}

package app.clearscreen;

import android.app.AlertDialog;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.text.Collator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Select several apps without enabling screen reading until the separate
 * consent step. Filtering the list must not discard previous selections. */
final class VisualAppPicker {
    private final MainActivity a;
    private final RecognitionSettings settings;
    private final boolean shortWindow;
    private final Map<String,Long> selected=new LinkedHashMap<>();
    private final List<String> matches=new ArrayList<>(),ordered=new ArrayList<>();
    private Map<String,String> labels;
    private Map<String,Long> listedInstallations;
    private Set<String> approved;
    private AlertDialog dialog;
    private TextView summary;
    private EditText search;
    private Button next;
    private final BaseAdapter adapter=new BaseAdapter(){
        @Override public int getCount(){return matches.size();}
        @Override public String getItem(int pos){return matches.get(pos);}
        @Override public long getItemId(int pos){return pos;}
        @Override public View getView(int pos,View recycled,ViewGroup parent){
            LinearLayout row=(LinearLayout)recycled;
            if(row==null){
                row=new LinearLayout(a);row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(a.dp(2),a.dp(9),0,a.dp(9));
                LinearLayout text=a.column();
                text.addView(a.bold("",16,MainActivity.INK));
                a.space(text,3);text.addView(a.text("",12,MainActivity.MUTED));
                row.addView(text,new LinearLayout.LayoutParams(0,-2,1));
                CheckBox check=new CheckBox(a);check.setFocusable(false);check.setClickable(false);
                check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(check);
            }
            String pkg=getItem(pos);
            LinearLayout content=(LinearLayout)row.getChildAt(0);
            ((TextView)content.getChildAt(0)).setText(labels.get(pkg));
            ((TextView)content.getChildAt(2)).setText(approved.contains(pkg)?a.getString(R.string.recognition_approved_app,pkg):pkg);
            ((CheckBox)row.getChildAt(1)).setChecked(selected.containsKey(pkg));
            row.setContentDescription(labels.get(pkg)+(selected.containsKey(pkg)?"，已选择":"，未选择"));
            return row;
        }
    };
    VisualAppPicker(MainActivity activity,RecognitionSettings model){
        a=activity;settings=model;
        shortWindow=a.getResources().getConfiguration().screenHeightDp<420;
    }
    void open(){
        if(Build.VERSION.SDK_INT<30){a.toast("此系统支持原生控件识别");return;}
        LinearLayout box=a.column();box.setPadding(a.dp(22),a.dp(10),a.dp(22),0);
        box.setFocusableInTouchMode(true);box.requestFocus();
        android.content.res.Configuration config=a.getResources().getConfiguration();
        boolean large=config.fontScale>=1.4f;
        search=new EditText(a);
        search.setHint(shortWindow?"搜索要增强的应用":large?"搜索应用或包名":"搜索应用名称或包名");
        search.setSingleLine(true);a.styleSearch(search);
        box.addView(search);
        if(!shortWindow)a.space(box,10);
        summary=a.text("正在读取可选应用…",13,MainActivity.MUTED);box.addView(summary);
        a.space(box,6);
        ListView apps=new ListView(a);apps.setAdapter(adapter);
        int height=Math.min(380,Math.round(config.screenHeightDp*(shortWindow?.65f:.46f)));
        box.addView(apps,new LinearLayout.LayoutParams(-1,a.dp(height)));
        AlertDialog.Builder picker=new AlertDialog.Builder(a);
        if(!shortWindow)picker.setTitle(large?"选择增强应用":"哪些应用需要增强？");
        dialog=picker.setView(box)
                .setNegativeButton("取消",null).setPositiveButton("下一步",null).create();
        dialog.show();next=dialog.getButton(AlertDialog.BUTTON_POSITIVE);next.setEnabled(false);
        next.setOnClickListener(v->confirm());
        apps.setOnItemClickListener((parent,view,pos,id)->{
            String pkg=matches.get(pos);
            if(!selected.containsKey(pkg)){
                long stamp=listedInstallations.getOrDefault(pkg,-1L);
                if(stamp<=0||stamp!=settings.installation(pkg)){
                    dialog.dismiss();
                    a.toast("应用已卸载或重新安装，请重新打开列表");
                    return;
                }
                selected.put(pkg,stamp);
            }else selected.remove(pkg);
            refresh();
        });
        a.watchSkipSearch(search,this::refresh);
        CleanerService live=CleanerService.get();
        List<String> recent=live==null?new ArrayList<>():live.recentAdApps();
        new Thread(()->{
            // Bind consent to the installation shown in the list, even if a
            // replacement arrives before the user's first tap.
            Map<String,Long> stamps=new LinkedHashMap<>();
            Map<String,String> installed;
            try{
                installed=a.launcherApps();
            }catch(SecurityException unavailable){
                a.runOnUiThread(()->{
                    if(dialog.isShowing())summary.setText("系统限制读取应用列表。允许读取后，请重新选择。");
                });
                return;
            }
            Set<String> existing=settings.approved();
            // Only query installation dates for launchable apps that can actually be selected.
            for(String pkg:installed.keySet()){
                if(CustomSkipRule.protectedPackage(pkg)||a.store.isSplashExcluded(pkg))continue;
                long stamp=settings.installation(pkg);
                if(stamp>0)stamps.put(pkg,stamp);
            }
            List<String> keys=new ArrayList<>(stamps.keySet());
            Collator order=Collator.getInstance(Locale.SIMPLIFIED_CHINESE);
            keys.sort((left,right)->{
                int l=recent.indexOf(left),r=recent.indexOf(right);
                if(l!=r)return l<0?1:r<0?-1:Integer.compare(l,r);
                return order.compare(installed.get(left),installed.get(right));
            });
            a.runOnUiThread(()->{
                if(a.isFinishing()||a.isDestroyed()||!dialog.isShowing())return;
                labels=installed;listedInstallations=stamps;approved=existing;ordered.addAll(keys);refresh();
            });
        },"visual-apps").start();
    }
    private void refresh(){
        if(labels==null)return;
        String term=search.getText().toString().trim().toLowerCase(Locale.ROOT);
        matches.clear();
        for(String pkg:ordered)if(term.isEmpty()||pkg.toLowerCase(Locale.ROOT).contains(term)
                ||labels.get(pkg).toLowerCase(Locale.ROOT).contains(term))matches.add(pkg);
        summary.setText(matches.isEmpty()?"没有匹配的可选应用":selected.isEmpty()?"可多选，已暂停的应用不会列出":"已选 "+selected.size()+" 个 · 可以继续搜索");
        summary.setVisibility(shortWindow&&!matches.isEmpty()?View.GONE:View.VISIBLE);
        next.setEnabled(!selected.isEmpty());
        next.setText(selected.isEmpty()?"下一步":"下一步（"+selected.size()+"）");
        adapter.notifyDataSetChanged();
    }
    void single(String pkg){
        if(Build.VERSION.SDK_INT<30)return;
        PackageManager pm=a.getPackageManager();
        try{
            PackageInfo info=pm.getPackageInfo(pkg,0);
            String name=info.applicationInfo==null?pkg:String.valueOf(info.applicationInfo.loadLabel(pm));
            labels=java.util.Collections.singletonMap(pkg,name);
            selected.put(pkg,info.firstInstallTime);
        }catch(PackageManager.NameNotFoundException|SecurityException changed){
            a.toast("未找到安装信息，请重新选择");return;
        }
        confirm();
    }
    private void confirm(){
        if(selected.isEmpty())return;
        LinearLayout info=a.skipDialogContent();
        StringBuilder names=new StringBuilder();
        Map<String,Integer> nameCount=new java.util.HashMap<>();
        for(String name:labels.values())nameCount.merge(name,1,Integer::sum);
        for(String pkg:selected.keySet()){
            if(names.length()>0)names.append("、");
            String name=labels.get(pkg);
            names.append(name);
            if(nameCount.getOrDefault(name,0)>1)names.append("（").append(pkg).append("）");
        }
        info.addView(a.bold(names.toString(),16,MainActivity.INK));a.space(info,9);
        a.paragraph(info,"开启增强后，所选应用跟随全局模式。有广告特征时，净屏会在本机短暂读取画面，不保存、不上传。");
        a.space(info,12);
        info.addView(a.bold("还可以允许 · 多选",15,MainActivity.INK));
        CheckBox drawn=option(info,"点击画面里的跳过按钮");
        CheckBox swipe=option(info,"识别画面里的上滑提示");
        a.paragraph(info,"不勾选只辅助识别原生按钮，已有授权会保留。自动操作会核对两帧画面，仍可能误触或错过奖励。");
        if(!a.store.popupEnabled()||!a.store.swipeAdsEnabled())
            a.paragraph(info,"上滑仍受「应用内广告」和「视频上滑」开关控制。");
        if(settings.mode()!=RecognitionSettings.Mode.ENHANCED&&!settings.approved().isEmpty())
            a.paragraph(info,"增强模式会同时恢复此前已授权的应用。");
        new AlertDialog.Builder(a).setTitle(shortWindow?"允许画面识别？":"允许这 "+selected.size()+" 个应用使用画面识别？")
                .setView(a.scrollDialogContent(info))
                .setNegativeButton(dialog!=null?"返回修改":"取消",null)
                .setPositiveButton("确认开启",(d,w)->{
                    int count=settings.grant(selected,drawn.isChecked(),swipe.isChecked());
                    if(dialog!=null)dialog.dismiss();
                    a.render();
                    a.toast(count==0?"安装信息已变化，请重新选择":count==selected.size()?"已为 "+count+" 个应用开启增强识别"
                            :"已开启 "+count+" 个应用，其余应用的安装状态已变化");
                }).show();
    }
    private CheckBox option(LinearLayout info,String label){
        CheckBox box=new CheckBox(a);
        box.setText(label);box.setTextColor(a.tint(MainActivity.INK));box.setTextSize(15);box.setMinHeight(a.dp(48));
        info.addView(box,new LinearLayout.LayoutParams(-1,-2));return box;
    }
}

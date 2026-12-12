package app.clearscreen;

import android.app.AlertDialog;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Per-connection scan workload, in RAM only. Waiting on a remote window does
 * not count as CPU, and CPU measurements never get converted to fake battery %. */
final class ServiceHealth {
    private final long connected=SystemClock.elapsedRealtime();
    private final Cost total=new Cost();
    private final Map<String,Cost> apps=new HashMap<>();
    private static final class Cost{
        long scans,cpu,elapsed;
        void add(long nanos,long duration){
            scans++;cpu+=Math.max(0,nanos);elapsed+=Math.max(0,duration);
        }
        String line(){return scans+" 次检查 · CPU "+Math.round(cpu/1000000d)+" 毫秒";}
    }
    synchronized void record(String pkg,long cpu,long elapsed,boolean details){
        total.add(cpu,elapsed);
        if(details&&!pkg.isEmpty()&&!CustomSkipRule.protectedPackage(pkg))
            apps.computeIfAbsent(pkg,k->new Cost()).add(cpu,elapsed);
        if(!details&&!apps.isEmpty())apps.clear();
    }
    synchronized void clear(){apps.clear();}
    synchronized int recordedPackages(){return apps.size();}
    synchronized String usage(String pkg){
        Cost cost=apps.get(pkg);return cost==null?"":cost.line();
    }
    private synchronized void render(MainActivity a,LinearLayout form){
        long minutes=(SystemClock.elapsedRealtime()-connected)/60000;
        a.paragraph(form,"本次连接已持续 "+(minutes<1?"不到 1 分钟":minutes+" 分钟"));
        form.addView(a.bold(total.line(),16,MainActivity.GREEN));
        if(total.scans>0)a.paragraph(form,"每次扫描平均用时 "+Math.round(total.elapsed/(total.scans*1000000d))+" 毫秒，包含等待其他应用返回控件的时间。");
        if(a.store.keepsSkipDetails()&&!apps.isEmpty()){
            Map<String,String> names=a.launcherApps();
            List<String> ranked=new ArrayList<>(apps.keySet());
            ranked.sort((x,y)->Long.compare(apps.get(y).cpu,apps.get(x).cpu));
            a.space(form,12);form.addView(a.bold("扫描耗时较多的应用",16,MainActivity.INK));
            for(String pkg:ranked.subList(0,Math.min(5,ranked.size())))
                a.paragraph(form,names.getOrDefault(pkg,pkg)+"\n"+apps.get(pkg).line());
        }
    }
    static void open(MainActivity a){
        CleanerService service=CleanerService.get();
        PowerManager pm=a.getSystemService(PowerManager.class);
        Boolean restricted=PermissionAccess.backgroundRestricted(a);
        Boolean battery=PermissionAccess.batteryExempt(a);
        boolean saver=pm!=null&&pm.isPowerSaveMode();
        LinearLayout form=a.skipDialogContent();
        String state=service!=null?"已连接":PermissionAccess.state(a)==PermissionAccess.State.DISCONNECTED
                ?"已授权，等待系统连接":"请检查无障碍授权";
        form.addView(a.bold(state,21,MainActivity.GREEN));
        a.space(form,8);
        a.paragraph(form,"Android "+Build.VERSION.RELEASE+" · "+Build.MANUFACTURER+" "+Build.MODEL);
        long lost=AccessibilityReliability.observedDisconnects(a);
        long wait=AccessibilityReliability.lastRecoveryWaitMillis(a);
        a.paragraph(form,"已记录断连 "+lost+" 次"+(wait<0?"":"，上次重新连接等待 "+wait+" 毫秒"));
        a.space(form,12);
        form.addView(a.bold("后台与耗电",16,MainActivity.INK));
        a.paragraph(form,"省电模式"+(saver?"已开启，检查间隔会加长":"未开启")
                +"\n后台限制"+(restricted==null?"状态未知":restricted?"已开启":"未开启")
                +"\n电池优化"+(battery==null?"状态未知":battery?"已豁免":"由系统管理"));
        if(service!=null)service.health.render(a,form);
        a.paragraph(form,"仅统计净屏执行页面扫描的主线程开销，用于比较检查频率。无法据此推算其他应用的耗电量。应用名称只在开启处理明细时记录，服务结束后清空。");
        AlertDialog dialog=new AlertDialog.Builder(a).setTitle("运行诊断").setView(a.scrollDialogContent(form)).setNegativeButton("完成",null).create();
        if(service==null)a.linkAction(form,"查看授权帮助",()->{dialog.dismiss();a.accessibility();});
        if(AccessibilityRecovery.supported())a.linkAction(form,"查看连接守护",()->{dialog.dismiss();a.openRecoveryPage();});
        a.linkAction(form,"调整检查频率",()->{dialog.dismiss();new RecognitionPage(a).open();});
        String report="净屏 "+a.store.appVersion()+" · Android "+Build.VERSION.RELEASE+"\n机型 "+Build.MANUFACTURER+" "+Build.MODEL
                +"\n"+state+"\n已记录断连 "+lost+" 次\n省电模式 "+(saver?"开":"关")+"\n开屏跳过 "+(a.store.splashEnabled()?"开":"关")
                +"\n使用中广告 "+(a.store.popupEnabled()?"开":"关")+"\n识别方式 "+RecognitionPage.modeName(new RecognitionSettings(a).mode());
        a.linkAction(form,"生成脱敏诊断",()->new AlertDialog.Builder(a).setTitle("核对诊断内容").setMessage(report)
                .setPositiveButton("复制",(box,i)->a.copyDiagnosticText("净屏运行诊断",report)).setNegativeButton("返回",null).show());
        dialog.show();
    }
}

package app.clearscreen;

import android.app.AlertDialog;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.*;
import org.json.*;
import javax.net.ssl.HttpsURLConnection;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** User-initiated, text-only request. Credentials live only for this dialog. */
final class AiRuleDraft {
    static void open(MainActivity a, List<CustomSkipRule> rules) { open(a,rules,""); }
    static void open(MainActivity a, List<CustomSkipRule> rules,String initialPackage) {
        open(a,rules,initialPackage,"");
    }
    static void open(MainActivity a,List<CustomSkipRule> rules,String initialPackage,String suggestion) {
        LinearLayout form = a.skipDialogContent();
        a.paragraph(form,"只发送包名和下方描述。请先核对描述，服务商可能按用量收费。密钥只用于本次请求。");
        EditText pkg = a.skipRuleField(form,"目标应用","应用包名",initialPackage);
        a.linkAction(form,"选择已安装应用",() -> a.chooseSkipRuleApp(pkg));
        EditText note = a.skipRuleField(form,"广告是什么样的？","例如：开屏右上角写着「跳过广告」",suggestion);
        note.setSingleLine(false);note.setMinLines(2);note.setMaxLines(5);
        android.content.SharedPreferences settings=a.getSharedPreferences("ai_rule_service",0);
        EditText api = a.skipRuleField(form,"服务地址","https://…/v1/chat/completions",settings.getString("endpoint",""));
        EditText model = a.skipRuleField(form,"模型名称","服务商提供的模型 ID",settings.getString("model",""));
        EditText key = a.skipRuleField(form,"API Key","仅本次使用","");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setSaveEnabled(false);
        a.linkAction(form,"选择接口预设",()->new AlertDialog.Builder(a).setTitle("选择 AI 服务")
                .setItems(DraftTransport.NAMES,(box,i)->{
                    key.setText("");model.setText("");api.setText(DraftTransport.ENDPOINTS[i]);model.requestFocus();
                }).setNegativeButton("取消",null).show());
        a.watchSkipSearch(api,()->key.setText(""));
        TextView status=a.text("生成后可以检查、修改和试运行。",14,MainActivity.INK); form.addView(status);
        AlertDialog d=new AlertDialog.Builder(a).setTitle("用 AI 起草规则").setView(a.scrollDialogContent(form)).setNegativeButton("取消",null).setPositiveButton("生成草稿",null).create();
        d.show();d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        AtomicReference<Call> active=new AtomicReference<>();
        Runnable stop=()->{
            Call call=active.getAndSet(null);
            if(call!=null)call.cancel();
            key.setText("");
        };
        d.setOnDismissListener(v->stop.run());
        d.getWindow().getDecorView().addOnAttachStateChangeListener(new android.view.View.OnAttachStateChangeListener(){
            @Override public void onViewAttachedToWindow(android.view.View view){}
            @Override public void onViewDetachedFromWindow(android.view.View view){stop.run();}
        });
        d.getButton(-1).setOnClickListener(v -> {
            String app=pkg.getText().toString().trim(), description=note.getText().toString().trim(), endpoint=api.getText().toString().trim(), name=model.getText().toString().trim(), secret=key.getText().toString().trim();
            if (!app.matches("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+") || CustomSkipRule.protectedPackage(app) || description.isEmpty() || name.isEmpty() || secret.isEmpty()) {status.setText("请选择可操作的应用，并填写描述、模型和密钥。");return;}
            URL url;
            try {url=new URL(endpoint); if (!url.getProtocol().equals("https") || url.getHost().isEmpty() || url.getUserInfo()!=null || url.getQuery()!=null || url.getRef()!=null) throw new Exception();}catch(Exception ex){api.setError("请填写完整的 HTTPS 接口地址。");return;}
            key.setText("");
            status.setText(a.getString(R.string.ai_draft_request,url.getHost())); d.getButton(-1).setEnabled(false);
            Call task=new Call();
            active.set(task);
            new Thread(()->{
                try{
                    CustomSkipRule draft=task.execute(url,secret,name,app,description);
                    a.runOnUiThread(()->{
                        if(!active.compareAndSet(task,null)||!d.isShowing()||a.isFinishing()||a.isDestroyed())return;
                        settings.edit().putString("endpoint",endpoint).putString("model",name).apply();
                        d.dismiss();
                        AdvancedRuleEditor.reviewDraft(a,rules,draft);
                    });
                }catch(Exception e){
                    String message=e instanceof ServiceFailure?e.getMessage()
                            :e instanceof InterruptedIOException?"请求已超时。请检查网络再试。"
                            :"未获得有效规则。请核对接口、模型、描述及网络后重试。";
                    a.runOnUiThread(()->{
                        if(!active.compareAndSet(task,null)||!d.isShowing()||a.isFinishing()||a.isDestroyed())return;
                        status.setText(message);d.getButton(-1).setEnabled(true);
                    });
                }
            },"rule-draft").start();
        });
    }
    private static final class ServiceFailure extends IOException { ServiceFailure(int code){super("服务返回 HTTP "+code+"。请检查密钥、模型权限或额度。");}}
    static CustomSkipRule parse(String pkg,String raw,String description) throws Exception {
        if(raw.length()>2048)throw new JSONException("草稿过长");
        JSONObject j=SubscriptionJson.read(raw);
        for(java.util.Iterator<String> keys=j.keys();keys.hasNext();)if(!keys.next().matches("mode|target|context"))
            throw new JSONException("草稿字段不受支持");
        if(!(j.opt("mode") instanceof String)||!(j.opt("target") instanceof String)
                ||j.has("context")&&!(j.opt("context") instanceof String))throw new JSONException("草稿字段类型无效");
        String mode=j.getString("mode"), target=j.getString("target"), context=j.optString("context","");
        if (!(mode.equals("splash")||mode.equals("popup")) || !literal(target,description) || (mode.equals("popup")&&!literal(context,description))) throw new JSONException("unsupported draft");
        return CustomSkipRule.advanced(pkg,"",mode,"="+target,mode.equals("popup")?"="+context:"",false,0,false,1,1,-1,null);
    }
    private static boolean literal(String s,String description){return !s.trim().isEmpty() && s.equals(s.trim()) && !s.matches("(?s).*[&=~+#\\r\\n].*") && description.contains(s);}
    static final class Call {
        private static final ScheduledExecutorService TIMER=Executors.newSingleThreadScheduledExecutor(
                r->new Thread(r,"draft-deadline"));
        private final long maxMillis;
        private final AtomicReference<HttpsURLConnection> current=new AtomicReference<>();
        private volatile boolean stopped;
        Call(){this(45000);}
        Call(long maxMillis){this.maxMillis=maxMillis;}
        void cancel(){
            stopped=true;
            HttpsURLConnection c=current.getAndSet(null);
            if(c!=null)new Thread(c::disconnect,"draft-close").start();
        }
        private void check()throws InterruptedIOException{
            if(stopped||Thread.currentThread().isInterrupted())throw new InterruptedIOException();
        }
        CustomSkipRule execute(URL url,String key,String model,String pkg,String description)throws Exception{
            check();
            ScheduledFuture<?> timer=TIMER.schedule(this::cancel,maxMillis,TimeUnit.MILLISECONDS);
            try{
                HttpsURLConnection c=(HttpsURLConnection)url.openConnection();
                current.set(c);check();
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(10000);c.setReadTimeout(35000);c.setRequestMethod("POST");
                c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");
                DraftTransport.Format protocol=DraftTransport.format(url);
                if(protocol==DraftTransport.Format.MESSAGES){
                    c.setRequestProperty("x-api-key",key);
                    c.setRequestProperty("anthropic-version","2023-06-01");
                }else c.setRequestProperty("Authorization","Bearer "+key);
                byte[] data=DraftTransport.payload(protocol,model,pkg,description).toString().getBytes(StandardCharsets.UTF_8);
                c.setFixedLengthStreamingMode(data.length);
                check();
                try(OutputStream out=c.getOutputStream()){check();out.write(data);}
                check();
                int code=c.getResponseCode();
                if(code!=200)throw new ServiceFailure(code);
                try(InputStream in=c.getInputStream();ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                    byte[] buf=new byte[4096];
                    int n;
                    while((n=in.read(buf))!=-1){
                        check();
                        if(bytes.size()+n>131072)throw new IOException();
                        bytes.write(buf,0,n);
                    }
                    check();
                    String reply=DraftTransport.output(protocol,SubscriptionJson.read(bytes.toString("UTF-8")));
                    return parse(pkg,reply.replaceFirst("^```(?:json)?\\s*","").replaceFirst("\\s*```$",""),description);
                }
            }catch(IOException failure){
                check();
                throw failure;
            }finally{
                timer.cancel(false);
                HttpsURLConnection c=current.getAndSet(null);
                if(c!=null)c.disconnect();
            }
        }
    }
}

package app.clearscreen;

import android.app.AlertDialog;
import android.graphics.Typeface;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Only the user can copy a reviewed record or open the public issues page. */
final class RuleSharing {
    private RuleSharing(){}
    static void contribute(MainActivity screen,CustomSkipRule rule){
        try{
            preview(screen,"分享本地规则",CommunityExchange.contribution(screen.store,rule),true);
        }catch(IllegalArgumentException|IllegalStateException e){
            new AlertDialog.Builder(screen).setTitle("这条规则仅供本机使用")
                    .setMessage(e.getMessage()).setPositiveButton("知道了",null).show();
        }
    }
    static void report(MainActivity screen,RulePacks.CatalogRule rule){
        new AlertDialog.Builder(screen).setTitle("遇到了什么问题？")
                .setItems(new String[]{"广告没有关闭","点到了其他内容"},(dialog,index)->
                        preview(screen,"核对反馈内容",CommunityExchange.feedback(rule,index==1),false))
                .setNegativeButton("取消",null).show();
    }
    private static void preview(MainActivity screen,String title,String data,boolean rule){
        LinearLayout form=screen.skipDialogContent();
        screen.paragraph(form,rule?"只分享下面这条规则或同组步骤。收件人可在自定义规则里粘贴并预览。"
                :"下方只包含公开规则的定位信息。复制后可在项目反馈页补充你实际看到的情况。");
        TextView content=screen.text(data,13,MainActivity.INK);
        content.setTypeface(Typeface.MONOSPACE);content.setTextIsSelectable(true);
        screen.space(form,10);form.addView(content);
        if(screen.networkFilterAvailable())screen.linkAction(form,"复制并打开 GitHub 投稿页",()->{
            screen.copyDiagnosticText(title,data);
            screen.openUpdateLink(CommunityCatalog.issueDraft(rule?"净屏规则投稿":"净屏适配反馈"));
        });
        new AlertDialog.Builder(screen).setTitle(title).setView(screen.scrollDialogContent(form))
                .setPositiveButton("复制内容",(d,w)->screen.copyDiagnosticText(title,data))
                .setNegativeButton("关闭",null).show();
    }
}

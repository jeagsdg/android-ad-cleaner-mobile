package app.clearscreen;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.List;

/** Recognises an ad badge whose dedicated sibling icon opens an exit menu.
 * A conventional “more” button is deliberately not an advertisement identifier. */
final class AdMenuEntry {
    static final String COOLAPK="com.coolapk.market";
    static boolean weiboPage(String host){
        return "com.sina.weibo.feed.DetailWeiboActivity".equals(host)
                ||"com.sina.weibo.feed.SubCommentActiity".equals(host)
                ||"com.sina.weibo.feed.detailrefactor.DetailPageActivity".equals(host);
    }
    private static boolean coolapkPage(String host){
        return (COOLAPK+".view.main.MainActivity").equals(host)
                ||(COOLAPK+".view.base.SimpleAlphaActivity").equals(host)
                ||(COOLAPK+".view.search.SuperSearchResultActivity").equals(host);
    }
    private AdMenuEntry(){}
    static AccessibilityNodeInfo find(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect screen){
        return find(root,nodes,screen,false);
    }
    static AccessibilityNodeInfo find(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect screen,boolean allowDislike){
        if(root==null||nodes.isEmpty())return null;
        AccessibilityNodeInfo only=null;
        Rect dormantReply=null;
        for(AccessibilityNodeInfo icon:nodes){
            if(!TimedAd.onPage(root,icon,screen))continue;
            if(icon.isEditable()){
                Rect r=PlayerAd.bounds(icon);
                if(!allowDislike||!"com.sina.weibo".contentEquals(String.valueOf(root.getPackageName()))
                        ||dormantReply!=null||icon.isPassword()||icon.isFocused()||icon.isAccessibilityFocused()||icon.isFocusable()
                        ||!screen.contains(r)||r.top<screen.top+screen.height()*.88||r.height()>screen.height()*.09
                        ||!SplashSkipper.label(icon.getText()).startsWith("回复@"))return null;
                dormantReply=r;continue;
            }
            if(icon.isPassword()||SplashSkipper.unsafeWindowNode(icon,true)
                    ||CustomSkipRule.sensitiveText(SplashSkipper.label(icon.getText()))
                    ||CustomSkipRule.sensitiveText(SplashSkipper.label(icon.getContentDescription())))return null;
            boolean weibo=allowDislike&&"com.sina.weibo".contentEquals(String.valueOf(root.getPackageName()))&&"iv_close_icon".equals(localId(icon));
            if((!weibo&&!"icon_close".equals(localId(icon))) || icon.getChildCount()!=0 || icon.isClickable()
                    ||!String.valueOf(icon.getClassName()).endsWith("ImageView"))continue;
            AccessibilityNodeInfo button=icon.getParent();
            if(button==null||!button.isClickable()||!button.isEnabled()||button.getChildCount()!=2
                    ||!TimedAd.onPage(root,button,screen)||!SplashSkipper.safeClickTarget(button))continue;
            AccessibilityNodeInfo badge=button.getChild(0),last=button.getChild(1);
            if(weibo&&!"ll_close".equals(localId(button)))continue;
            if(!icon.equals(last)||badge==null||badge.isClickable()||!TimedAd.onPage(root,badge,screen)||!(weibo?"tv_tips":"tv_ad_logo").equals(localId(badge))
                    ||!"广告".equals(SplashSkipper.label(badge.getText())))continue;
            Rect hit=PlayerAd.bounds(button),left=PlayerAd.bounds(badge),right=PlayerAd.bounds(icon);
            if(!screen.contains(hit)||hit.width()<16||hit.height()<12||hit.width()>screen.width()*.32||hit.height()>screen.height()*.12
                    ||left.isEmpty()||right.isEmpty()||!hit.contains(left)||!hit.contains(right)||left.centerX()>=right.centerX())continue;
            if(only!=null&&!only.equals(button))return null;
            only=button;
        }
        if(only!=null&&dormantReply!=null&&PlayerAd.bounds(only).bottom>=dormantReply.top)return null;
        return only;
    }
    static AdSurface.Exit dislike(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect screen,String host){
        if(!"com.sina.weibo".contentEquals(String.valueOf(root.getPackageName()))||!weiboPage(host))return null;
        AccessibilityNodeInfo target=null,why=null;
        for(AccessibilityNodeInfo n:nodes){
            if(!TimedAd.onPage(root,n,screen))continue;
            if(n.isEditable()||n.isPassword()||SplashSkipper.unsafeWindowNode(n,true))return null;
            String label=SplashSkipper.label(n.getText());
            if(label.equals("为何会看到此广告"))why=n;
            if(!label.equals("对此内容不感兴趣")&&!label.equals("不感兴趣"))continue;
            if(!n.isEnabled()||!n.isClickable()||!SplashSkipper.safeClickTarget(n))return null;
            if(target!=null)return null;target=n;
        }
        if(target==null||why==null)return null;
        for(AccessibilityNodeInfo p=target.getParent();p!=null;p=p.getParent()){
            Rect r=PlayerAd.bounds(p);
            if(r.isEmpty()||r.height()>screen.height()*.54)break;
            if(r.contains(PlayerAd.bounds(why)) && UiDriver.walkComplete(p).contains(why))
                return new AdSurface.Exit(target,SplashSkipper.label(target.getText()),"为何会看到此广告");
        }
        return null;
    }
    static AccessibilityNodeInfo coolapkEntry(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,
                                               Rect screen,String host){
        if(!COOLAPK.equals(String.valueOf(root.getPackageName()))||!coolapkPage(host))return null;
        AccessibilityNodeInfo found=null;
        for(AccessibilityNodeInfo icon:nodes){
            if(!TimedAd.onPage(root,icon,screen))continue;
            if(icon.isPassword()||SplashSkipper.unsafeWindowNode(icon,true))return null;
            if(!"close_view".equals(localId(icon))||!"关闭".equals(SplashSkipper.label(icon.getContentDescription()))
                    ||!icon.isClickable()||!icon.isEnabled()||icon.isLongClickable()||icon.getChildCount()!=0
                    ||!"android.widget.ImageView".equals(String.valueOf(icon.getClassName()))
                    ||!SplashSkipper.safeClickTarget(icon))continue;
            AccessibilityNodeInfo row=icon.getParent(),card=row==null?null:row.getParent();
            if(card==null||!"item_view".equals(localId(card))||!TimedAd.onPage(root,card,screen)
                    ||row.getChildCount()>10||!TimedAd.onPage(root,row,screen))continue;
            Rect box=PlayerAd.bounds(icon),line=PlayerAd.bounds(row);
            if(!screen.contains(box)||!line.contains(box)||box.centerX()<line.left+line.width()*.75
                    ||box.width()<12||box.height()<12||box.width()>screen.width()*.16||box.height()>screen.height()*.09)continue;
            for(int i=0;i<row.getChildCount();i++){
                AccessibilityNodeInfo tag=row.getChild(i);
                if(tag==null||!"ad_time_view".equals(localId(tag))||tag.isClickable()
                        ||!"来自广告推荐".equals(SplashSkipper.label(tag.getText()))||!TimedAd.onPage(root,tag,screen)
                        ||!line.contains(PlayerAd.bounds(tag))||PlayerAd.bounds(tag).right>box.left)continue;
                if(found!=null)return null;
                found=icon;
            }
        }
        return found;
    }
    // The complaint rows change order. A reporting option is evidence of an
    // ad menu only. Never click it or infer the action from a row position.
    static AdSurface.Exit coolapkFeedback(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,
                                          Rect screen,String host){
        if(!COOLAPK.equals(String.valueOf(root.getPackageName()))||!coolapkPage(host))return null;
        AccessibilityNodeInfo choice=null,report=null;
        for(AccessibilityNodeInfo n:nodes){
            if(!TimedAd.onPage(root,n,screen))continue;
            if(n.isEditable()||n.isPassword()||n.isCheckable()||SplashSkipper.unsafeWindowNode(n,true))return null;
            String text=SplashSkipper.label(n.getText());
            if("举报广告".equals(text)){
                if(report!=null)return null;
                report=n.getParent();
            }
            if(!"不感兴趣".equals(text))continue;
            AccessibilityNodeInfo row=n.getParent();
            if(choice!=null||n.isClickable()||row==null||!TimedAd.onPage(root,row,screen)||!row.isEnabled()
                    ||!row.isClickable()||row.isLongClickable()||row.getChildCount()!=1||n.getChildCount()!=0
                    ||!SplashSkipper.label(row.getContentDescription()).isEmpty()||!SplashSkipper.label(row.getText()).isEmpty()
                    ||!SplashSkipper.safeClickTarget(row))return null;
            Rect box=PlayerAd.bounds(row);
            if(!box.contains(PlayerAd.bounds(n))||!screen.contains(box)||box.height()>screen.height()*.1
                    ||box.width()<screen.width()*.4)return null;
            choice=row;
        }
        if(choice==null||report==null||!TimedAd.onPage(root,report,screen)
                ||choice.getParent()==null||!choice.getParent().equals(report.getParent())
                ||PlayerAd.bounds(choice).bottom>PlayerAd.bounds(report).top)return null;
        return new AdSurface.Exit(choice,"不感兴趣","举报广告");
    }
    private static String localId(AccessibilityNodeInfo n){
        String id=n.getViewIdResourceName(),prefix=String.valueOf(n.getPackageName())+":id/";
        return id!=null&&id.startsWith(prefix)?id.substring(prefix.length()):"";
    }
}

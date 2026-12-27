package app.clearscreen;

import android.graphics.Rect;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityNodeInfo;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A feed ad is dismissed by advancing one page. Its ad badge, reward and
 * outbound links are evidence only. None of them is a click target. */
final class SwipeAd {
    static final int OPEN = -1, ABSENT = -2;
    private static final String UP = "(?:向?上[滑划劃](?:动|動)?(?:屏幕)?)";
    private static final String WATCH = "(?:观看|觀看|看|播放)(?:短剧|短劇|视频|視頻|影片|内容|內容|正片|剧情|劇情|下一[个集条條](?:短剧|短劇|视频|視頻)?)?";
    private static final String CONTINUE = "(?:继续|繼續)";
    private static final String READY = "(?:已|现在|現在|现已|現已)?(?:可以?|即可)?(?:"
            + UP + "(?:即可|可|以)?(?:" + CONTINUE + WATCH + "|跳[过過](?:此?[广廣]告)?|略[过過](?:此?[广廣]告)?)"
            + "|" + CONTINUE + UP + WATCH + "|" + UP + "(?:看下一集|看下一个视频|看下一条|播放下一集|返回正片)"
            + "|swipeup(?:to)?(?:skip(?:this)?(?:ad)?|continue(?:watching)?|watchthenextvideo))";
    private static final Pattern HINT = Pattern.compile("(?:(?:广告|廣告|剩余|还剩|还需|再等)?(\\d{1,2})(?:秒钟?|s(?:ec)?)(?:[后後](?:即|才|方)?|即可))?"
            + READY + "[。!！›»↑]*");
    private static final Pattern PREFIX = Pattern.compile("(?:剩余|还剩|再等|还需)?[0-9]{1,2}(?:秒钟?|s(?:ec)?)?(?:[后後](?:即|才|方|可)?)?|[后後]|禁止|暂不|无法|不可");
    private static final Pattern OUTBOUND = Pattern.compile(
            "(?:立即|点击|一键|免费|马上|立刻|直接|前往|去|进入|打開|打开|下载|开始|体验|了解|查看|玩|畅玩|预约|抢购|获取|在线){1,3}"
            + "(?:小?游戏|应用|详情|更多|下载|安装|试玩|体验|购买|抢购|商城|视频|广告|app|网页|使用|福利|领取|更多详情|小程序|商品|获取)?"
            + "|(?:play|install|download|shop|learn|try)(?:now|more|game|app)");
    private static final Pattern CONTENT = Pattern.compile("选集|選集|全屏观看|全屏觀看|第\\d+集|观看正片|继续播放正片|退出播放|剧集列表|评论区|剧评");
    private static final Pattern CONFLICT = Pattern.compile("(?:上[滑划劃]|swipeup).*(?:下载|领[取奖]|跳转|进入|购买|详情|打开|安装|看广告|download|shop|learnmore)"
            + "|(?:禁止|暂不|不可|无法|不支持).*(?:上[滑划劃]|swipeup)|.*(?:放弃奖励|失去奖励|领取奖励|解锁剧集|看完广告解锁).*");
    private static final Pattern BLANKS = Pattern.compile("[\\s\\p{Z}\\u200b\\ufeff]+");

    private SwipeAd(){}
    private static String clean(CharSequence s) {
        if(s==null||s.length()>80)return "";
        return BLANKS.matcher(Normalizer.normalize(s,Normalizer.Form.NFKC)).replaceAll("").toLowerCase(Locale.ROOT);
    }
    // Never treat a zero or one still printed in the lock sentence as permission.
    static int seconds(CharSequence text) {
        if(text==null||text.length()<3||text.length()>80)return ABSENT;
        Matcher m=HINT.matcher(clean(text));
        return !m.matches()?ABSENT:m.group(1)==null?OPEN:Integer.parseInt(m.group(1));
    }
    private static boolean maybe(CharSequence t) {
        if(t==null||t.length()>80)return false;
        return TextUtils.indexOf(t,'上')>=0||TextUtils.indexOf(t,"swipe")>=0||TextUtils.indexOf(t,"Swipe")>=0
                ||TextUtils.indexOf(t,"SWIPE")>=0;
    }
    static boolean hasCue(List<AccessibilityNodeInfo> nodes){
        for(AccessibilityNodeInfo n:nodes){
            // Rotation can expose the right text with unusable transient bounds.
            if(maybe(n.getText())||maybe(n.getContentDescription())){
                if(seconds(n.getText())!=ABSENT||seconds(n.getContentDescription())!=ABSENT)return true;
            }
        }
        return false;
    }
    private static boolean same(AccessibilityNodeInfo root,AccessibilityNodeInfo n) {
        return n!=null&&n.isVisibleToUser()&&n.getWindowId()==root.getWindowId()
                &&TextUtils.equals(n.getPackageName(),root.getPackageName());
    }
    private static boolean edge(Rect r,Rect area) {
        return area.contains(r)&&r.height()<=area.height()*.19&&r.width()<area.width()*.90
                &&(r.centerY()<area.top+area.height()*.31||r.centerY()>area.top+area.height()*.68);
    }
    static boolean covers(Rect r,Rect area) {
        return area.contains(r)&&r.width()>=area.width()*.76&&r.height()>=area.height()*.74;
    }
    private static boolean advertises(AccessibilityNodeInfo n,int id) {
        for(AccessibilityNodeInfo.AccessibilityAction a:n.getActionList())if(a.getId()==id)return true;
        return false;
    }
    private static int action(AccessibilityNodeInfo n) {
        if(!n.isEnabled()||n.isClickable()||!n.isScrollable())return 0;
        if(advertises(n,ShortDramaAd.PAGE_DOWN))return ShortDramaAd.PAGE_DOWN;
        if(advertises(n,android.R.id.accessibilityActionScrollDown))return android.R.id.accessibilityActionScrollDown;
        String cls=String.valueOf(n.getClassName());
        if((cls.endsWith("RecyclerView")||cls.endsWith("ViewPager")||cls.endsWith("ViewPager2"))
                &&!advertises(n,android.R.id.accessibilityActionScrollRight)
                &&!advertises(n,android.R.id.accessibilityActionScrollLeft)
                &&advertises(n,AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))return AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
        return 0;
    }
    /** Match split labels only on the same ordered, compact line. The row wins
     * over its trailing ready-looking fragment, e.g. [3s 后] [可继续上滑观看]. */
    private static String row(AccessibilityNodeInfo n,Rect area) {
        if(n==null||n.getChildCount()<2||n.getChildCount()>6||n.isScrollable())return "";
        Rect box=PlayerAd.bounds(n);
        if(!edge(box,area))return "";
        StringBuilder s=new StringBuilder();
        Rect last=null;
        for(int i=0;i<n.getChildCount();i++){
            AccessibilityNodeInfo part=n.getChild(i);
            for(int depth=0;depth<4&&same(n,part)&&part.getChildCount()==1;depth++){
                if(part.isClickable()||part.isEditable()||!TextUtils.isEmpty(part.getText())||!TextUtils.isEmpty(part.getContentDescription()))return "";
                part=part.getChild(0);
            }
            if(!same(n,part)||part.isClickable()||part.getChildCount()!=0||part.isEditable())return "";
            if(TimedAd.tagged(part))continue;
            Rect r=PlayerAd.bounds(part);
            if(!box.contains(r)||last!=null&&(r.left<last.right-3||r.left-last.right>r.height()
                    ||Math.abs(last.centerY()-r.centerY())>Math.min(last.height(),r.height())/3))return "";
            String value=clean(TextUtils.isEmpty(part.getText())?part.getContentDescription():part.getText());
            if(value.isEmpty()||s.length()+value.length()>80)return "";
            s.append(value);last=r;
        }
        return s.toString();
    }
    private static boolean lockedNeighbor(AccessibilityNodeInfo hint,Rect bounds,String text,String description){
        if(!PREFIX.matcher(text).matches()&&!PREFIX.matcher(description).matches())return false;
        Rect r=PlayerAd.bounds(hint);
        return bounds.right<=r.left+3&&r.left-bounds.right<2*Math.max(r.height(),bounds.height())
                &&Math.abs(bounds.centerY()-r.centerY())<=Math.max(r.height(),bounds.height())/2;
    }
    static final class Frame {
        final int window,seconds,action;
        final AccessibilityNodeInfo pager,badge,hint,link;
        final Rect area,marker,button;
        final String offer;
        Frame(Rect area,AccessibilityNodeInfo badge,AccessibilityNodeInfo hint,int seconds,
              AccessibilityNodeInfo link,String offer,AccessibilityNodeInfo pager,int action){
            this.area=area;this.badge=badge;this.hint=hint;this.seconds=seconds;
            this.link=link;this.offer=offer;this.pager=pager;this.action=action;
            window=badge.getWindowId();marker=PlayerAd.bounds(badge);
            button=link==null?new Rect():PlayerAd.bounds(link);
        }
        boolean sameCard(Frame f) {
            return f!=null&&window==f.window&&area.equals(f.area)&&badge.equals(f.badge)
                    &&Rect.intersects(marker,f.marker)&&offer.equals(f.offer)&&java.util.Objects.equals(link,f.link);
        }
        boolean sameExit(Frame f) {
            return sameCard(f)&&seconds==f.seconds&&action==f.action&&java.util.Objects.equals(pager,f.pager)
                    &&java.util.Objects.equals(hint,f.hint)&&button.equals(f.button);
        }
    }

    static Frame inspect(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect screen) {
        return inspect(root,nodes,screen,false);
    }
    static Frame inspect(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect screen,boolean tracking) {
        if(root==null||root.getWindowId()<0||screen.isEmpty()||nodes.isEmpty()||root.getPackageName()==null
                ||CustomSkipRule.protectedPackage(root.getPackageName().toString()))return null;
        Rect area=PlayerAd.bounds(root);
        if(!covers(area,screen))return null;
        AccessibilityNodeInfo hint=null,badge=null,link=null;
        int seconds=ABSENT;
        // The first pass is cheap on ordinary pages. No screenshots, child
        // lookups or broad regular expressions in the common negative case.
        for(AccessibilityNodeInfo n:nodes){
            if(!same(root,n))continue;
            CharSequence t=n.getText(),d=n.getContentDescription();
            if(!maybe(t)&&!maybe(d))continue;
            int a=seconds(t),b=seconds(d);
            if(a!=ABSENT&&b!=ABSENT&&a!=b)return null;
            int value=a!=ABSENT?a:b;
            AccessibilityNodeInfo owner=n;
            if(n.getChildCount()==0){
                AccessibilityNodeInfo parent=n.getParent();
                for(int depth=0;depth<4&&same(root,parent)&&parent.getChildCount()==1
                        &&!parent.isClickable()&&edge(PlayerAd.bounds(parent),area);depth++)parent=parent.getParent();
                String joined=row(parent,area);
                int line=seconds(joined);
                if(line!=ABSENT&&!joined.equals(clean(t))&&!joined.equals(clean(d))){owner=parent;value=line;}
                else if(value==OPEN&&!joined.isEmpty()&&!joined.equals(clean(t))&&!joined.equals(clean(d)))return null;
            }
            if(value==ABSENT)continue;
            if(hint!=null&&!hint.equals(owner)||!edge(PlayerAd.bounds(owner),area)
                    ||n.isEditable()||n.isCheckable()||n.isPassword())return null;
            if(value==OPEN&&!n.isEnabled())return null;
            hint=owner;seconds=value;
        }
        if(hint==null&&!tracking)return null;
        String offer="";
        for(AccessibilityNodeInfo n:nodes){
            if(!n.isVisibleToUser())continue;
            Rect bounds=PlayerAd.bounds(n);
            if(!Rect.intersects(bounds,area))continue;
            if(!same(root,n)||n.isEditable()||n.isPassword()||n.isCheckable()||SplashSkipper.unsafeWindowNode(n,true))return null;
            String a=clean(n.getText()),b=clean(n.getContentDescription());
            if(seconds==OPEN&&lockedNeighbor(hint,bounds,a,b))return null;
            if(hint==null&&edge(bounds,area)&&(a.contains("上滑")||a.contains("上划")||a.contains("swipeup")
                    ||b.contains("上滑")||b.contains("上划")||b.contains("swipeup")))return null;
            if(CONTENT.matcher(a).matches()||CONTENT.matcher(b).matches()
                    ||CONFLICT.matcher(a).find()||CONFLICT.matcher(b).find()
                    ||CustomSkipRule.sensitiveText(SplashSkipper.label(n.getText()))
                    ||CustomSkipRule.sensitiveText(SplashSkipper.label(n.getContentDescription())))return null;
            if(TimedAd.tagged(n)&&edge(bounds,area)&&!n.equals(hint)){
                if(badge!=null&&!badge.equals(n)&&!Rect.intersects(PlayerAd.bounds(badge),bounds))return null;
                badge=n;
            }
            if(bounds.centerY()>=area.top+area.height()*.57&&area.contains(bounds)&&bounds.height()<area.height()*.32){
                String value=OUTBOUND.matcher(a).matches()?a:OUTBOUND.matcher(b).matches()?b:"";
                if(!value.isEmpty()&&n.isEnabled()&&(link==null||bounds.bottom>PlayerAd.bounds(link).bottom)){
                    link=n;offer=value;
                }
            }
        }
        if(badge==null||hint!=null&&Rect.intersects(PlayerAd.bounds(hint),PlayerAd.bounds(badge)))return null;
        AccessibilityNodeInfo pager=null;
        int action=0;
        AccessibilityNodeInfo n=(hint==null?badge:hint).getParent();
        for(int i=0;i<56&&same(root,n);i++,n=n.getParent()){
            // The outer horizontal tab pager in the reviewed Hongguo tree
            // has the same bounds as the inner episode pager.
            if("com.phoenix.read:id/dig".equals(n.getViewIdResourceName()))break;
            int candidate=action(n);
            if(candidate==0)continue;
            Rect r=PlayerAd.bounds(n);
            if(!covers(r,area)||!r.contains(PlayerAd.bounds(badge)))return null;
            if(link!=null&&!r.contains(PlayerAd.bounds(link)))return null;
            pager=n;action=candidate;break;
        }
        if(pager==null&&link==null)return null;
        return new Frame(area,badge,hint,seconds,link,offer,pager,action);
    }
    // The short-video player may expose a blank text surface to the left
    // of its ad label. Never search the video itself or infer an exit from a timer.
    static Rect captionBox(Frame f,List<AccessibilityNodeInfo> nodes){
        if(f==null||f.seconds!=ABSENT||f.marker.centerX()<f.area.centerX()
                ||f.marker.centerY()>f.area.top+f.area.height()*.24)return null;
        Rect best=null;
        for(AccessibilityNodeInfo node:nodes){
            if(!same(f.badge,node)||node.isClickable()||node.isScrollable()||!node.isEnabled()
                    ||node.getChildCount()!=0||node.isLongClickable()||!clean(node.getText()).isEmpty()
                    ||!clean(node.getContentDescription()).isEmpty())continue;
            Rect r=PlayerAd.bounds(node);
            if(r.height()<24||r.width()<r.height()*1.7||r.width()>r.height()*12||r.width()>f.area.width()*.56
                    ||r.height()>f.area.height()*.16||!f.area.contains(r)||r.right>f.marker.left
                    ||f.marker.left-r.right>r.height()*1.65||Math.abs(r.centerY()-f.marker.centerY())>r.height()*.35)continue;
            if(best!=null&&!best.equals(r))return null;
            best=r;
        }
        return best;
    }
    /** Return an unobstructed lane in the middle of the video. A coin, install
     * card or feedback button often overlaps the geometric center in portrait. */
    static Rect lane(Frame frame,List<AccessibilityNodeInfo> nodes,List<Rect> overlays){
        Rect box=frame.area;
        if(frame.link==null)return null;
        int pad=Math.max(4,Math.min(box.width(),box.height())/48);
        int start=Math.min(frame.button.top-2*pad,box.top+(int)(box.height()*.54));
        int end=box.top+(int)(box.height()*.25);
        if(start-end<box.height()*.22)return null;
        paths:for(int percent:new int[]{50,38,62,27,73}){
            int x=box.left+box.width()*percent/100;
            Rect corridor=new Rect(x-pad,end-pad,x+pad,start+pad);
            for(Rect overlay:overlays)if(Rect.intersects(overlay,corridor))continue paths;
            for(AccessibilityNodeInfo n:nodes){
                if(!n.isVisibleToUser()||!n.isClickable()&&!n.isLongClickable())continue;
                Rect b=PlayerAd.bounds(n);
                if(Rect.intersects(b,corridor)&&!covers(b,box))continue paths;
            }
            return new Rect(x-1,end,x+1,start);
        }
        return null;
    }
    /** Track progress, never advance because a local wall clock ran out. Some
     * players remove the countdown instead of replacing it with an instruction. */
    static final class Watch {
        private Frame last;
        private boolean progressed;
        private long began,until,vanishAfter;
        private int initial;
        void clear(){last=null;progressed=false;until=0;vanishAfter=0;}
        boolean active(){return last!=null;}
        boolean observing(long now){return last!=null&&now<until;}
        boolean update(Frame f,long now){
            if(f==null){clear();return false;}
            if(f.seconds==OPEN){clear();return true;}
            if(f.seconds==ABSENT){
                if(last!=null&&last.sameCard(f)&&f.link!=null&&last.seconds<=1&&progressed
                        &&now>=vanishAfter&&now<until)return true;
                if(last==null||!last.sameCard(f)||now>=until)clear();
                return false;
            }
            if(!f.sameCard(last)||f.seconds>last.seconds){
                clear();initial=f.seconds;began=now;
                until=now+1000L*(initial+3);
            }else if(f.seconds<last.seconds){
                progressed=true;
                if(f.seconds<=1)vanishAfter=Math.max(began+(initial-1)*1000L,now+(f.seconds==0?40:450));
            }
            last=f;
            return false;
        }
        long interval(long now){
            long left=until-now;
            return left<4200?125:left<8000?330:650;
        }
    }
    static boolean playback(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes){
        boolean episodes=false,player=false;
        for(AccessibilityNodeInfo n:nodes){
            if(!n.isVisibleToUser())continue;
            if(!same(root,n)||TimedAd.tagged(n)||n.isEditable()||n.isPassword()||n.isCheckable()
                    ||SplashSkipper.unsafeWindowNode(n,true))return false;
            for(CharSequence value:new CharSequence[]{n.getText(),n.getContentDescription()}){
                if(TextUtils.isEmpty(value))continue;
                String text=clean(value);
                if(CustomSkipRule.sensitiveText(value.toString())||seconds(text)!=ABSENT||OUTBOUND.matcher(text).matches()
                        ||CONFLICT.matcher(text).find())return false;
                if(!PlayerAd.bounds(root).contains(PlayerAd.bounds(n)))continue;
                if(text.equals("选集")||text.equals("選集")||text.equals("剧集列表")||text.matches("第[0-9]+集"))episodes=true;
                if(text.equals("全屏观看")||text.equals("全屏觀看")||text.equals("观看正片")||text.equals("退出播放")
                        ||text.equals("继续播放正片")||text.equals("剧评")||text.equals("评论区"))player=true;
            }
        }
        return episodes&&player;
    }
}

package app.clearscreen;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A countdown is evidence to keep observing an advertisement, never a command to click. */
final class TimedAd {
    private TimedAd() { }
    private static final String NUM="([0-9]{1,2})";
    private static final String UNIT="(?:秒(?:钟|鐘)?|s(?:ec(?:ond)?s?)?)";
    private static final String EXIT="(?:跳过|跳過|关闭|關閉|继续(?:上滑)?观看(?:短剧)?|繼續(?:上滑)?觀看(?:短劇)?)";
    private static final Pattern LOCKED=Pattern.compile(
            "(?:(?:广告|廣告)[·:|,]?)?(?:(?:剩余|剩餘|还剩|還剩|倒计时|倒計時|还需|還需|再等|请等待|請等待)[·:|,]?)?"
            +NUM+UNIT+"(?:之?[后後](?:才可|即可|才可以|可以|可|支持|允许|自动|自動|将)?|即可|才可|后方可)"
            +EXIT+"(?:此?(?:广告|廣告))?[>›»〉]*"
            +"|(?:youcan)?(?:skip|close)(?:this)?(?:ads?)?(?:in|after)"+NUM+UNIT);
    private static final Pattern TIMER=Pattern.compile("(?:(?:广告|廣告|倒计时|倒計時|剩余|剩餘|还剩|還剩)[·:|,]?)?"+NUM+UNIT+"(?:[·:|,]?(?:跳过|跳過|关闭|關閉|skip|close))?|(?:跳过|跳過|关闭|關閉|skip|close)(?:广告|廣告|ad)?[·:|,(]?"+NUM+UNIT+"\\)?");
    private static String normalized(CharSequence v){
        return v==null||v.length()>80?"":Normalizer.normalize(v,Normalizer.Form.NFKC)
                .replace(" ","").replace("\u00a0","").toLowerCase(Locale.ROOT).trim();
    }
    static boolean locked(CharSequence v){
        return v!=null&&v.length()>=3&&v.length()<=80&&hasDigit(v)&&LOCKED.matcher(normalized(v)).matches();
    }
    private static boolean hasDigit(CharSequence v){
        for(int i=0;i<v.length();i++)if(Character.isDigit(v.charAt(i)))return true;
        return false;
    }
    static boolean locked(AccessibilityNodeInfo n){return n!=null&&(locked(n.getText())||locked(n.getContentDescription()));}
    static boolean lockedControl(AccessibilityNodeInfo n){
        if(locked(n))return true;
        if(n==null||!n.isClickable()||n.getChildCount()==0||n.getChildCount()>6)return false;
        // A close button can contain an icon AND a locked caption. Check the small
        // button subtree, not its ad panel: an independent true exit must remain usable.
        Rect button=new Rect();n.getBoundsInScreen(button);
        for(int i=0;i<n.getChildCount();i++){
            AccessibilityNodeInfo child=n.getChild(i);
            if(child==null||child.isClickable()||!child.isVisibleToUser()||!inside(n,child,button))continue;
            if(locked(child))return true;
            if(child.getChildCount()==1){
                AccessibilityNodeInfo caption=child.getChild(0);
                if(caption!=null&&!caption.isClickable()&&caption.isVisibleToUser()&&inside(n,caption,button)&&locked(caption))return true;
            }
        }
        return splitSeconds(n,true)>=0;
    }
    /** A caption such as [15] [秒后可] [跳过] can be split across TextViews.
     * Only join passive, ordered fragments on a single small visual line. */
    static int splitSeconds(AccessibilityNodeInfo row,boolean onlyLocked){
        String caption=joinedCaption(row);
        if(caption.isEmpty()||onlyLocked&&!locked(caption))return -1;
        return seconds(caption);
    }
    static String joinedCaption(AccessibilityNodeInfo row){
        int count=row.getChildCount();
        if(count<2||count>5||!row.isVisibleToUser()||row.isScrollable()||row.isEditable())return "";
        Rect box=new Rect();row.getBoundsInScreen(box);
        if(box.isEmpty())return "";
        StringBuilder caption=new StringBuilder();
        Rect previous=null;
        for(int i=0;i<count;i++){
            AccessibilityNodeInfo n=row.getChild(i);
            if(n==null||!n.isVisibleToUser()||n.isClickable()||n.isEditable()||n.isPassword()
                    ||n.isCheckable()||n.getChildCount()!=0||!inside(row,n,box))return "";
            CharSequence value=n.getText();
            if(android.text.TextUtils.isEmpty(value))value=n.getContentDescription();
            if(value==null||value.length()>32)return "";
            Rect part=new Rect();n.getBoundsInScreen(part);
            if(previous!=null&&(part.left<previous.right-2||part.left-previous.right>part.height()
                    ||Math.abs(part.centerY()-previous.centerY())>Math.min(part.height(),previous.height())/3))return "";
            previous=part;
            caption.append(value);
        }
        return caption.toString();
    }
    private static boolean inside(AccessibilityNodeInfo button,AccessibilityNodeInfo part,Rect bounds){
        if(button.getWindowId()!=part.getWindowId()||!android.text.TextUtils.equals(button.getPackageName(),part.getPackageName()))return false;
        Rect r=new Rect();part.getBoundsInScreen(r);return !r.isEmpty()&&bounds.contains(r);
    }
    static int seconds(CharSequence v){
        if(v==null||v.length()<2||v.length()>80||!hasDigit(v))return -1;
        String s=normalized(v);if(s.isEmpty())return -1;
        Matcher m=LOCKED.matcher(s);
        if(!m.matches()){m=TIMER.matcher(s);if(!m.matches())return -1;}
        for(int i=1;i<=m.groupCount();i++)if(m.group(i)!=null)return Integer.parseInt(m.group(i));
        return -1;
    }
    static boolean tagged(AccessibilityNodeInfo n){
        return SplashSkipper.adMarker(SplashSkipper.label(n.getText()))||SplashSkipper.adMarker(SplashSkipper.label(n.getContentDescription()));
    }
    static boolean onPage(AccessibilityNodeInfo root,AccessibilityNodeInfo n,Rect viewport){
        if(!n.isVisibleToUser()||n.getWindowId()!=root.getWindowId()
                ||!android.text.TextUtils.equals(root.getPackageName(),n.getPackageName()))return false;
        Rect r=new Rect();n.getBoundsInScreen(r);return Rect.intersects(viewport,r);
    }
    enum Source { BADGE, SDK_TIMER, EXIT_TIMER }
    static final class Evidence {
        final AccessibilityNodeInfo root,badge; final int seconds;
        final Source source;
        Evidence(AccessibilityNodeInfo r,AccessibilityNodeInfo b,int s){this(r,b,s,Source.BADGE);}
        Evidence(AccessibilityNodeInfo r,AccessibilityNodeInfo b,int s,Source source){
            root=r;badge=b;seconds=s;this.source=source;
        }
        boolean samePage(Evidence other){
            return other!=null&&source==other.source&&root.equals(other.root)&&badge.equals(other.badge);
        }
    }
    /** Evidence at the time a native exit was attempted. Disappearance near expiry is ambiguous. */
    static final class ExitTiming {
        final Evidence frame;
        final long earliestEnd;
        ExitTiming(Evidence frame,AccessibilityNodeInfo target,long now){
            this.frame=frame;
            int seconds=target==null?-1:Math.max(seconds(target.getText()),seconds(target.getContentDescription()));
            if(frame!=null&&frame.seconds>=0)seconds=seconds<0?frame.seconds:Math.min(seconds,frame.seconds);
            earliestEnd=seconds<0?Long.MAX_VALUE:now+Math.max(0,seconds-1)*1000L;
        }
        boolean expired(long now){return now>=earliestEnd;}
        boolean stillPresent(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes){
            if(frame==null||frame.seconds<0||root==null||root.getWindowId()!=frame.root.getWindowId())return false;
            for(AccessibilityNodeInfo n:nodes)if(n.isVisibleToUser()&&n.equals(frame.badge)&&tagged(n))return true;
            return false;
        }
    }
    static Evidence inspect(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect viewport){
        return inspect(root,nodes,viewport,false);
    }
    static Evidence inspect(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect viewport,boolean launch){
        return inspect(root,nodes,viewport,launch,false);
    }
    // An explicit "N seconds until skip ad" label can be the entire disclosure.
    // Only the popup watch uses it, never a generic ad marker for a different control.
    private static boolean exitClock(CharSequence value){
        if(!locked(value))return false;
        String s=normalized(value);
        return s.contains("广告")||s.contains("廣告")||s.contains("ad");
    }
    static Evidence inspect(AccessibilityNodeInfo root,List<AccessibilityNodeInfo> nodes,Rect viewport,
                            boolean launch,boolean watchExit){
        AccessibilityNodeInfo badge=null;int seconds=-1;
        Evidence cue=null;
        boolean sdkHint=false;
        for(AccessibilityNodeInfo n:nodes){
            if(!onPage(root,n,viewport))continue;
            if(n.isPassword()||n.isEditable()||CustomSkipRule.sensitiveText(SplashSkipper.label(n.getText()))||CustomSkipRule.sensitiveText(SplashSkipper.label(n.getContentDescription()))||SplashSkipper.unsafeWindowNode(n,true))return null;
            if(badge==null&&!n.isClickable()&&tagged(n))badge=n;
            if(launch&&badge==null&&!sdkHint)sdkHint=SdkExit.launchHint(n);
            int remaining=Math.max(seconds(n.getText()),seconds(n.getContentDescription()));
            seconds=Math.max(seconds,remaining);
            if(watchExit&&badge==null&&remaining>=0&&n.getChildCount()==0
                    &&(exitClock(n.getText())||exitClock(n.getContentDescription()))){
                Rect box=PlayerAd.bounds(n);
                if(viewport.contains(box)&&box.centerX()>=viewport.centerX()
                        &&box.width()<=viewport.width()*.52&&box.height()<=viewport.height()*.16
                        &&(box.bottom<=viewport.top+viewport.height()*.31||box.top>=viewport.top+viewport.height()*.69)
                        &&standaloneBranch(n,root)){
                    if(cue==null)cue=new Evidence(root,n,remaining,Source.EXIT_TIMER);
                    else {cue=null;watchExit=false;}
                }
            }
        }
        if(badge==null&&cue!=null)return cue;
        if(badge==null&&sdkHint)return SdkExit.launchClock(root,nodes,viewport);
        if(badge!=null&&seconds<0)for(AccessibilityNodeInfo n:nodes){
            if(n.getChildCount()<2||n.getChildCount()>5||!onPage(root,n,viewport))continue;
            Rect line=new Rect();n.getBoundsInScreen(line);
            if(line.height()<=viewport.height()/5&&line.width()<=viewport.width()*3/4)
                seconds=Math.max(seconds,splitSeconds(n,false));
        }
        return badge==null?null:new Evidence(root,badge,seconds);
    }
    /** Only a direct, enabled exit in the corner of a full-page ad, never a host list item. */
    static boolean fullPageExit(AccessibilityNodeInfo root,AccessibilityNodeInfo target,Rect display,Evidence evidence){
        if(evidence==null||evidence.source!=Source.BADGE||!root.equals(evidence.root)||!target.isClickable()||!target.isEnabled()||locked(target)
                ||target.isCheckable()||!onPage(root,target,display)||!SplashSkipper.safeClickTarget(target))return false;
        Rect page=new Rect(),button=new Rect();root.getBoundsInScreen(page);target.getBoundsInScreen(button);
        if(!page.intersect(display)||page.width()<display.width()*.8||page.height()<display.height()*.75
                ||!page.contains(button)||button.width()<12||button.height()<12
                ||button.width()>page.width()*.43||button.height()>page.height()*.17)return false;
        boolean corner=(button.right<=page.left+page.width()*.45||button.left>=page.left+page.width()*.55)
                &&(button.bottom<=page.top+page.height()*.29||button.top>=page.top+page.height()*.71);
        if(!corner)return false;
        return standaloneBranch(target,root)&&standaloneBranch(evidence.badge,root);
    }
    private static boolean standaloneBranch(AccessibilityNodeInfo n,AccessibilityNodeInfo root){
        for(int depth=0;n!=null&&depth<64;n=n.getParent(),depth++){
            String cls=String.valueOf(n.getClassName());
            if(n.isScrollable()||n.getCollectionInfo()!=null||n.getCollectionItemInfo()!=null
                    ||cls.endsWith("RecyclerView")||cls.endsWith("ListView"))return false;
            if(n.equals(root))return true;
        }
        return false;
    }
    /** Scoped polling deadline. A static 15s label must not start a fresh 15s timer each scan. */
    static final class Watch {
        private Evidence page;private long until;
        void clear(){page=null;until=0;}
        boolean matches(Evidence e,long now){return e!=null && e.samePage(page) && now<=until;}
        boolean sameWindow(int id){return page!=null&&page.root.getWindowId()==id;}
        AccessibilityNodeInfo previousExit(AccessibilityNodeInfo root,long now){
            if(page==null||page.source!=Source.EXIT_TIMER||now>until||!root.equals(page.root))return null;
            return page.badge;
        }
        long nextProbe(long now){
            // The watch already includes three seconds of grace. Sample more
            // closely around unlock without extending a static countdown.
            long left=until-now;
            return Math.min(until,now+(left<=4000?145:left<=8000?360:650));
        }
        long observe(Evidence e,long now){
            if(e==null||!e.samePage(page)){clear();if(e!=null&&e.seconds>=0){page=e;until=now+(e.seconds+3L)*1000;}}
            return matches(e,now)?until:0;
        }
    }
}

package app.clearscreen;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import org.junit.Test;import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;import org.robolectric.RuntimeEnvironment;import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=28)
public class MenuConsentTest {
    private static AccessibilityNodeInfo cool(AccessibilityNodeInfo parent,String role,String text,boolean clickable,Rect box){
        return PlayerAdTest.node(parent,AdMenuEntry.COOLAPK,"android.widget."+role,text,clickable,box);
    }
    @Test public void coolapkRequiresIndependentOptInAndAnIdentifiedAdCard(){
        Store store=new Store(RuntimeEnvironment.getApplication());
        assertFalse(store.allowCoolapkFeedback());store.setAllowAdDislike(true);assertFalse(store.allowCoolapkFeedback());
        store.setAllowCoolapkFeedback(true);store.setAllowAdDislike(false);assertTrue(store.allowCoolapkFeedback());
        String host="com.coolapk.market.view.main.MainActivity";
        Rect display=TimedAdTest.VIEW;
        AccessibilityNodeInfo root=cool(null,"FrameLayout","",false,display);
        AccessibilityNodeInfo card=cool(root,"LinearLayout","",true,new Rect(20,570,1050,1900));
        card.setViewIdResourceName(AdMenuEntry.COOLAPK+":id/item_view");
        AccessibilityNodeInfo header=cool(card,"RelativeLayout","",false,new Rect(20,570,1050,800));
        AccessibilityNodeInfo close=cool(header,"ImageView","",true,new Rect(917,595,997,675));
        close.setContentDescription("关闭");close.setViewIdResourceName(AdMenuEntry.COOLAPK+":id/close_view");
        assertNull(AdMenuEntry.coolapkEntry(root,UiDriver.walkComplete(root),display,host));
        AccessibilityNodeInfo badge=cool(header,"TextView","来自广告推荐",false,new Rect(140,690,376,752));
        badge.setViewIdResourceName(AdMenuEntry.COOLAPK+":id/ad_time_view");
        assertEquals(close,AdMenuEntry.coolapkEntry(root,UiDriver.walkComplete(root),display,host));
        assertNull(AdMenuEntry.coolapkEntry(root,UiDriver.walkComplete(root),display,"external.Activity"));
        badge.setText("普通评论");assertNull(AdMenuEntry.coolapkEntry(root,UiDriver.walkComplete(root),display,host));
    }
    @Test public void coolapkFeedbackUsesTextEvenWhenReportAndDislikeSwapPositions(){
        String host="com.coolapk.market.view.search.SuperSearchResultActivity";
        Rect screen=TimedAdTest.VIEW;
        AccessibilityNodeInfo root=cool(null,"FrameLayout","",false,new Rect(56,600,1024,1680));
        AccessibilityNodeInfo first=cool(root,"LinearLayout","",true,new Rect(120,640,950,752));
        AccessibilityNodeInfo one=cool(first,"TextView","不感兴趣",false,new Rect(140,650,940,730));
        AccessibilityNodeInfo next=cool(root,"LinearLayout","",true,new Rect(120,850,950,962));
        AccessibilityNodeInfo two=cool(next,"TextView","无法关闭",false,new Rect(140,860,940,932));
        assertNull(AdMenuEntry.coolapkFeedback(root,UiDriver.walkComplete(root),screen,host));
        AccessibilityNodeInfo report=cool(root,"LinearLayout","",true,new Rect(120,980,950,1300));
        cool(report,"TextView","举报广告",false,new Rect(127,993,932,1060));
        assertEquals(first,AdMenuEntry.coolapkFeedback(root,UiDriver.walkComplete(root),screen,host).button);
        two.setText("不感兴趣");assertNull(AdMenuEntry.coolapkFeedback(root,UiDriver.walkComplete(root),screen,host));
        one.setText("无法关闭");
        assertEquals(next,AdMenuEntry.coolapkFeedback(root,UiDriver.walkComplete(root),screen,host).button);
        two.setText("关闭并举报");assertNull(AdMenuEntry.coolapkFeedback(root,UiDriver.walkComplete(root),screen,host));
    }
    @Test public void hidingWithNegativeFeedbackIsOptionalAndTheCardMustBeAnAd(){
        Store s=new Store(RuntimeEnvironment.getApplication());assertFalse(s.allowAdDislike());
        String app="com.sina.weibo";
        Rect screen=new Rect(0,0,1080,2400),b=new Rect(900,1000,1070,1080);
        AccessibilityNodeInfo root=PlayerAdTest.node(null,app,"android.widget.FrameLayout","",false,screen);
        AccessibilityNodeInfo p=PlayerAdTest.node(root,app,"android.widget.LinearLayout","",true,b);p.setViewIdResourceName(app+":id/ll_close");
        AccessibilityNodeInfo badge=PlayerAdTest.node(p,app,"android.widget.TextView","广告",false,new Rect(905,1005,984,1070));badge.setViewIdResourceName(app+":id/tv_tips");
        AccessibilityNodeInfo icon=PlayerAdTest.node(p,app,"android.widget.ImageView","",false,new Rect(994,1005,1063,1070));icon.setViewIdResourceName(app+":id/iv_close_icon");
        assertNull(AdMenuEntry.find(root,UiDriver.walkComplete(root),screen,s.allowAdDislike()));
        s.setAllowAdDislike(true);assertEquals(p,AdMenuEntry.find(root,UiDriver.walkComplete(root),screen,s.allowAdDislike()));
        badge.setText("更多");assertNull(AdMenuEntry.find(root,UiDriver.walkComplete(root),screen,true));
    }
    @Test public void dismissOnlyTheNamedFeedbackRow(){
        String app="com.sina.weibo",host=app+".feed.DetailWeiboActivity";
        Rect sheet=new Rect(150,450,860,930),screen=new Rect(0,0,1080,2400);
        AccessibilityNodeInfo root=PlayerAdTest.node(null,app,"android.widget.FrameLayout","",false,sheet);
        AccessibilityNodeInfo target=PlayerAdTest.node(root,app,"android.widget.TextView","不感兴趣",true,new Rect(180,475,820,540));
        PlayerAdTest.node(root,app,"android.widget.TextView","举报",true,new Rect(180,580,820,650));
        AccessibilityNodeInfo why=PlayerAdTest.node(root,app,"android.widget.TextView","为何会看到此广告",true,new Rect(180,740,820,880));
        assertEquals(target,AdMenuEntry.dislike(root,UiDriver.walkComplete(root),screen,host).button);
        assertNull(AdMenuEntry.dislike(root,UiDriver.walkComplete(root),screen,app+".Settings"));
        why.setText("更多");assertNull(AdMenuEntry.dislike(root,UiDriver.walkComplete(root),screen,host));
    }
}

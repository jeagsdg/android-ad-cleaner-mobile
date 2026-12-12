package app.clearscreen;

import android.content.Context;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=28)
public class ScenesTest {
    private final Rect screen=TimedAdTest.VIEW;
    @Test public void newMarketingChannelNamesStaySeparateFromCriticalNotifications(){
        Policy policy=new Store(RuntimeEnvironment.getApplication()).policy();
        for(String name:new String[]{"精选福利通知","行銷推播","Special offers","キャンペーン","광고성 알림"}){
            assertTrue(name,policy.classify(name,"channel_1","example.shop","示例商店").candidate);
            assertFalse(policy.criticalNotification(name));
        }
        assertTrue(policy.criticalNotification("订单与精选福利通知"));
    }
    @Test public void onlySystemInsetsCanBeCroppedFromVisualWindow(){
        Rect corner=new Rect(710,150,1050,480);
        assertTrue(VisualAssist.usableFrame(screen,new Rect(0,136,1080,2280),corner));
        assertFalse(VisualAssist.usableFrame(screen,new Rect(100,136,1080,2280),corner));
        assertFalse(VisualAssist.usableFrame(screen,new Rect(0,200,1080,2280),corner));
        assertFalse(VisualAssist.usableFrame(screen,new Rect(0,0,1080,1400),corner));
    }
    private static AccessibilityNodeInfo node(AccessibilityNodeInfo parent,String id,String text,boolean click,Rect b){
        AccessibilityNodeInfo item=TimedAdTest.add(parent,text,click,b);
        item.setViewIdResourceName("example.video:id/"+id);
        return item;
    }
    @Test public void feedAndPlayerRequireSamePanelIndependentEvidenceAndUnlockedNegativeAction(){
        AccessibilityNodeInfo root=node(null,"list","",false,screen);
        AccessibilityNodeInfo card=node(root,"stream_ad_card","",false,new Rect(50,330,1020,1030));
        AccessibilityNodeInfo button=node(card,"action","收起此广告",true,new Rect(730,380,998,500));
        AccessibilityNodeInfo badge=node(root,"ad_tag","广告",false,new Rect(140,345,235,435));
        assertNull(MediaPromotion.find(root,UiDriver.walkComplete(root),screen));
        node(card,"sponsored","赞助内容",false,new Rect(125,350,260,430));
        assertEquals(button,MediaPromotion.find(root,UiDriver.walkComplete(root),screen));
        button.setText("立即购买");assertNull(MediaPromotion.find(root,UiDriver.walkComplete(root),screen));
        button.setText("跳过本段广告");
        assertEquals(button,MediaPromotion.find(root,UiDriver.walkComplete(root),screen));
        node(card,"locked","15秒后可跳过",false,new Rect(730,530,980,620));
        assertNull(MediaPromotion.find(root,UiDriver.walkComplete(root),screen));
    }
    @Test public void reminderOverridesRespectGlobalSwitchAndNeverEndAMode(){
        Context context=RuntimeEnvironment.getApplication();
        QuietPrompts p=new QuietPrompts(context);
        p.set(QuietPrompts.Type.REVIEW,true);
        AccessibilityNodeInfo root=node(null,"main","",false,screen);
        AccessibilityNodeInfo panel=node(root,"dialog","",false,new Rect(100,650,980,1740));
        AccessibilityNodeInfo title=node(panel,"title","为应用评分",false,new Rect(170,720,900,870));
        AccessibilityNodeInfo button=node(panel,"button","暂不评分",true,new Rect(210,1200,775,1310));
        assertEquals(button,p.find(root,UiDriver.walkComplete(root),screen).target);
        p.exclude(QuietPrompts.Type.REVIEW,"example.video",true);
        assertNull(p.find(root,UiDriver.walkComplete(root),screen));
        p.exclude(QuietPrompts.Type.REVIEW,"example.video",false);p.set(QuietPrompts.Type.REVIEW,false);
        assertNull(p.find(root,UiDriver.walkComplete(root),screen));
        p.set(QuietPrompts.Type.EXTERNAL,true);title.setText("摇一摇跳转提示");button.setText("留在当前应用");
        assertEquals(button,p.find(root,UiDriver.walkComplete(root),screen).target);
        button.setText("允许");assertNull(p.find(root,UiDriver.walkComplete(root),screen));
    }
    @Test public void scanAccountingRespectsPrivacy(){
        ServiceHealth state=new ServiceHealth();
        state.record("example.one",12_000_000,79_000_000,false);
        assertEquals(0,state.recordedPackages());
        state.record("example.two",5_000_000,17_000_000,true);
        assertTrue(state.usage("example.two").contains("5 毫秒"));
        state.clear();assertEquals(0,state.recordedPackages());
    }
    @Test public void additionalDomainListsDoNotTurnUrlPatternsIntoAnOverbroadBlock()throws Exception{
        String text="\ufeff# comment\n0.0.0.0 ad.test\n127.0.0.1 ad.test\n:: one.test\n||sponsor.example^\n"
                +"@@||ok.sponsor.example^\n||google.com^\n||wrong.example^$third-party\nhttps://safe.test/x\n"
                +"@@||ordinary.test^\nwww.baidu.com\n";
        DomainList list=DomainList.parse(text);
        assertTrue(list.blocks("ad.test"));assertFalse(list.blocks("sub.ad.test"));
        assertTrue(list.blocks("one.test"));assertTrue(list.blocks("abc.sponsor.example"));
        assertFalse(list.blocks("notsponsor.example"));assertFalse(list.blocks("sub.ok.sponsor.example"));
        assertFalse(list.blocks("www.google.com"));assertFalse(list.blocks("www.baidu.com"));
        assertFalse(list.blocks("wrong.example"));assertFalse(list.blocks("safe.test"));
        assertEquals(1,list.duplicates);
        assertThrows(java.io.IOException.class,()->DomainList.parse("||com^\n@@||a.com^\n"));
        Map<String,String> raw=new LinkedHashMap<>();raw.put("主列表",text);raw.put("补充表","ok.sponsor.example\n");
        DomainList.Collection all=DomainList.Collection.load(raw);
        assertEquals("补充表",all.source("ok.sponsor.example"));
        Context c=RuntimeEnvironment.getApplication();
        FilterStore store=new FilterStore(c);
        DomainRules bundled=new DomainRules("advert.example");
        assertEquals(FilterStore.Match.SOURCE,store.match("ad.test",bundled,all));
        store.allow("ad.test",true);
        assertEquals(FilterStore.Match.NONE,store.match("ad.test",bundled,all));
        assertEquals(FilterStore.Match.BUILTIN,store.match("advert.example",bundled,all));
    }
}

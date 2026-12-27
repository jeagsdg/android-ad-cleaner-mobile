package app.clearscreen;

import android.content.Context;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;
import java.util.Calendar;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=28)
public class OverviewTest {
    @Test public void daysAreLocalAndPrivateHistoryCanBePurgedWithoutChangingTotals(){
        Context app=RuntimeEnvironment.getApplication();
        LocalTrends t=new LocalTrends(app);
        Calendar cal=Calendar.getInstance();
        cal.set(2026,Calendar.JANUARY,1,0,1,0);
        long now=cal.getTimeInMillis();
        cal.add(Calendar.DAY_OF_YEAR,-30);
        t.record(cal.getTimeInMillis(),"popup",9,"older.app");
        cal.add(Calendar.DAY_OF_YEAR,1);
        t.record(cal.getTimeInMillis(),"popup",1,"sample.a");
        cal.add(Calendar.DAY_OF_YEAR,28);
        t.record(cal.getTimeInMillis(),"splash",1,"sample.b");
        t.record(now,"popup",2,"sample.a");
        t.record(now,"savedMs",63000,null);
        assertEquals(2,t.readSpan(now,1).count());
        assertEquals(3,t.readSpan(now,7).count());
        LocalTrends.Span month=t.readSpan(now,30);
        assertEquals(4,month.count());
        assertEquals(Long.valueOf(3),month.apps.get("sample.a"));
        assertEquals("1 分 3 秒",LocalTrends.duration(month.savedMs));
        new Store(app).setKeepSkipDetails(false);
        assertTrue(t.readSpan(now,30).apps.isEmpty());
        assertEquals(4,t.readSpan(now,30).count());
    }
    @Test public void clearingOneCategoryPreservesTheOtherAndExpiredAppIdsArePurgedOnRead(){
        Context app=RuntimeEnvironment.getApplication();
        Store store=new Store(app);
        store.setKeepSkipDetails(true);
        store.recordSplash("example.ad",true);
        store.recordPopup("example.popup",true);
        store.clearAdDetails("splash");
        LocalTrends t=new LocalTrends(app);
        Calendar day=Calendar.getInstance();
        LocalTrends.Span now=t.readSpan(day.getTimeInMillis(),30);
        assertEquals(2,now.count());
        assertFalse(now.apps.containsKey("example.ad"));
        assertEquals(Long.valueOf(1),now.apps.get("example.popup"));
        day.add(Calendar.DAY_OF_YEAR,30);
        assertTrue(t.readSpan(day.getTimeInMillis(),1).apps.isEmpty());
        assertTrue(app.getSharedPreferences("recent-activity-v1",0).getAll().isEmpty());
    }
    @Test public void membershipCouponIsOptionalAndCannotChooseUseOrPurchase(){
        String pkg="com.fcbox.hiveconsumer";
        QuietPrompts q=new QuietPrompts(RuntimeEnvironment.getApplication());
        Rect screen=new Rect(0,0,1280,2772),sheet=new Rect(0,1854,1280,2720);
        AccessibilityNodeInfo root=PlayerAdTest.node(null,pkg,"android.widget.FrameLayout","",false,sheet);
        AccessibilityNodeInfo close=PlayerAdTest.node(root,pkg,"android.widget.ImageView","",true,new Rect(1130,1906,1228,2004));
        close.setViewIdResourceName(pkg+":id/img_close");
        AccessibilityNodeInfo coupon=PlayerAdTest.node(root,pkg,"android.widget.FrameLayout","",false,new Rect(78,2101,1202,2362));
        coupon.setViewIdResourceName(pkg+":id/cl_coupon");
        AccessibilityNodeInfo title=PlayerAdTest.node(coupon,pkg,"android.widget.TextView","会员",false,new Rect(78,2101,196,2160));
        title.setViewIdResourceName(pkg+":id/tv_coupon_type");
        AccessibilityNodeInfo use=PlayerAdTest.node(root,pkg,"android.widget.Button","去使用",true,new Rect(78,2408,1202,2538));
        use.setViewIdResourceName(pkg+":id/btn_use");
        assertNull(q.find(root,UiDriver.walkComplete(root),screen));
        q.set(QuietPrompts.Type.OFFER,true);
        assertEquals(close,q.find(root,UiDriver.walkComplete(root),screen).target);
        title.setText("会员协议");assertNull(q.find(root,UiDriver.walkComplete(root),screen));title.setText("会员");
        use.setText("确认支付");assertNull(q.find(root,UiDriver.walkComplete(root),screen));use.setText("去使用");
        q.exclude(QuietPrompts.Type.OFFER,pkg,true);assertNull(q.find(root,UiDriver.walkComplete(root),screen));
    }
    @Test public void promotionalNoticesNeedConsentAndNeverDismissAgeVerification(){
        QuietPrompts q=new QuietPrompts(RuntimeEnvironment.getApplication());
        Rect screen=new Rect(0,0,1080,2400);
        AccessibilityNodeInfo root=TimedAdTest.add(null,"",false,screen);
        AccessibilityNodeInfo panel=TimedAdTest.add(root,"",false,new Rect(108,600,972,1700));
        AccessibilityNodeInfo title=TimedAdTest.add(panel,"发现新版本",false,new Rect(200,630,880,750));
        AccessibilityNodeInfo exit=TimedAdTest.add(panel,"暂不更新",true,new Rect(320,1410,730,1600));
        assertNull(q.find(root,UiDriver.walkComplete(root),screen));
        q.set(QuietPrompts.Type.VERSION,true);
        assertEquals(exit,q.find(root,UiDriver.walkComplete(root),screen).target);
        title.setText("青少年模式介绍");exit.setText("我知道了");q.set(QuietPrompts.Type.NOTICE,true);
        assertEquals(exit,q.find(root,UiDriver.walkComplete(root),screen).target);
        TimedAdTest.add(panel,"请完成年龄验证",false,new Rect(240,910,800,1060));
        assertNull(q.find(root,UiDriver.walkComplete(root),screen));
    }
    @Test public void offlineUpgradeCanEraseDomainsWithoutResettingDnsTotals(){
        try(ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=c.get();
            FilterStore store=new FilterStore(a);
            store.setKeepDomainDetails(true);
            store.counters(44,12,java.util.Collections.singletonList("ad.example.org"));
            a.showPage(3);
            String erase="清除完整版留下的域名明细";
            if(a.networkFilterAvailable()){
                assertNull(ScreenTest.find(a.body,erase));
                return;
            }
            ScreenTest.clickFeature(a,erase);
            org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
                    .getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            assertTrue(store.recent().isEmpty());assertFalse(store.keepsDomainDetails());
            assertEquals(12,store.blocked());
            assertNull(ScreenTest.find(a.body,erase));
        }
    }
    private View findTab(View v,String name){
        if(name.contentEquals(String.valueOf(v.getContentDescription())))return v;
        if(v instanceof ViewGroup)for(int i=0;i<((ViewGroup)v).getChildCount();i++){
            View target=findTab(((ViewGroup)v).getChildAt(i),name);
            if(target!=null)return target;
        }
        return null;
    }
    @Test @Config(qualifiers="zh-rCN-w360dp-h780dp-night-xhdpi")
    public void darkHomeAndThreeTabsRemainReachable(){
        try(ActivityController<MainActivity> controller=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=controller.get();
            assertTrue(a.dark());assertNotEquals(MainActivity.INK,a.tint(MainActivity.INK));
            String[] labels={"应用","我的","首页"};
            int[] expected={MainActivity.APP_ADS,MainActivity.PROFILE,0};
            for(int i=0;i<labels.length;i++){
                View target=findTab(a.getWindow().getDecorView(),labels[i]);assertNotNull(target);
                target.performClick();assertEquals(expected[i],a.tab);
            }
            a.showPage(MainActivity.TRENDS);assertNotNull(ScreenTest.find(a.body,"处理记录"));
            a.onBackPressed();assertEquals(0,a.tab);
        }
    }
}

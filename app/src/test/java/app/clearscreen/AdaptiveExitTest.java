package app.clearscreen;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static app.clearscreen.TimedAdTest.*;
import static org.junit.Assert.*;

/** Independent target references, including superficially similar pages that must stay put. */
@RunWith(RobolectricTestRunner.class) @Config(sdk=28)
public class AdaptiveExitTest {
    static final Rect MARK=new Rect(50,85,142,150), CTA=new Rect(128,1730,950,1860);
    static AccessibilityNodeInfo layer(AccessibilityNodeInfo root,String name){
        AccessibilityNodeInfo panel=add(root,"",false,VIEW);
        panel.setViewIdResourceName("example.video:id/"+name);
        add(panel,"广告",false,MARK);
        return panel;
    }

    @Test public void splitAcrossAccessibilityLeavesWithTimerOrBidiPunctuation(){
        for(String[] parts:new String[][]{{"跳","过"},{"跳","过","广告"},{"略","過"},{"5s","|","跳","过"},{"Skip","Ad","›"}}){
            AccessibilityNodeInfo root=add(null,"",false,VIEW);
            AccessibilityNodeInfo panel=layer(root,"splash_ad_container");
            AccessibilityNodeInfo row=add(panel,"",true,new Rect(675,90,1055,180));
            int left=682;
            for(String s:parts){add(row,s,false,new Rect(left,95,left+80,174));left+=87;}
            assertEquals(String.join("/",parts),row,SplashSkipper.match(root));
            assertEquals(row,PopupMatch.findGenericAd(root,VIEW).target);
        }
    }
    @Test public void changedBannerNestingAndSdkIdsAcrossHosts(){
        for(String id:List.of("fl_third_splash_container","tt_splash_layout","ksad_splash_root_container","gdt_splash_ad_view","launch_ad_container")){
            for(int depth:new int[]{0,1,4,7}){
                AccessibilityNodeInfo root=add(null,"",false,VIEW);
                AccessibilityNodeInfo panel=layer(root,id);
                add(panel,"查看详情",true,CTA);
                for(int i=0;i<depth;i++)panel=add(panel,"",false,VIEW);
                AccessibilityNodeInfo x=add(panel,"×",true,new Rect(925,88,1025,188));
                assertEquals(id+" "+depth,x,SplashSkipper.match(root));
                assertEquals(x,PopupMatch.findGenericAd(root,VIEW).target);
            }
        }
    }
    @Test public void cainiaoLikeLayoutCanChangeContainersAndStillExposeAnUnambiguousClose(){
        String pkg="com.cainiao.wireless";
        AccessibilityNodeInfo root=add(null,"",false,VIEW);
        root.setPackageName(pkg);
        AccessibilityNodeInfo panel=add(root,"",false,VIEW);
        panel.setPackageName(pkg);
        add(panel,"广告",false,MARK).setPackageName(pkg);
        AccessibilityNodeInfo region=add(panel,"",false,VIEW);
        region.setPackageName(pkg);
        add(panel,"立即下载",true,CTA).setPackageName(pkg);
        AccessibilityNodeInfo button=add(region,"",true,EXIT);
        button.setContentDescription("点击关闭广告");
        button.setPackageName(pkg);
        panel.setViewIdResourceName(pkg+":id/fl_third_splash_container");
        assertEquals(button,SplashSkipper.match(root));
        button.setContentDescription(null);
        button.setViewIdResourceName(pkg+":id/btn_splash_skip");
        assertEquals(button,SplashSkipper.match(root));
        button.setViewIdResourceName(null);
        assertNull(SplashSkipper.match(root));
    }
    @Test public void internationalTimersAndActionLabels(){
        for(String phrase:List.of("点击跳过此广告","跳过 ›","略过 »","跳过广告 〉","跳过｜05秒钟",
                "立即跳过","广告 · 关闭","Skip ad · 5 sec","Skip now","跳过(5s) »","跳過此廣告","点此关闭广告","跳\u200b过广告")){
            AccessibilityNodeInfo root=add(null,"",false,VIEW);
            add(root,"广告",false,MARK);
            AccessibilityNodeInfo button=add(root,phrase,true,EXIT);
            assertEquals(phrase,button,SplashSkipper.match(root));
        }
    }
    @Test public void keepWatchingInternationalAndLockedCountdownVariants(){
        for(String phrase:List.of("广告剩余15秒后可跳过","还需15秒后可关闭广告","再等 15 秒即可跳过",
                "15秒后跳过此广告","15秒后支持跳过","15 秒后可跳过 >","广告 15s 后可跳过","Skip in 15 seconds","You can skip this ad in 15s")){
            assertTrue(phrase,TimedAd.locked(phrase));assertEquals(phrase,15,TimedAd.seconds(phrase));
            AccessibilityNodeInfo root=add(null,"",false,VIEW);
            AccessibilityNodeInfo panel=layer(root,"splash_ad_root");
            AccessibilityNodeInfo button=add(panel,phrase,true,EXIT);
            button.setViewIdResourceName("example.video:id/splash_skip_button");
            button.setContentDescription("跳过");
            assertNull(phrase,SplashSkipper.match(root));assertNull(phrase,PopupMatch.findGenericAd(root,VIEW));
        }
    }
    @Test public void separateCloseNeverClicksUnrelatedControlsOrDisclosures(){
        for(String condition:List.of("outside","delete","choice","pay","reward","more","duplicate","locked","feed","other","missing","empty","icon","label")){
            AccessibilityNodeInfo root=add(null,"",false,VIEW);
            AccessibilityNodeInfo panel=add(root,"",false,VIEW);
            panel.setViewIdResourceName("example.video:id/fl_third_splash_container");
            AccessibilityNodeInfo disclosure=add(panel,"广告",false,MARK);
            AccessibilityNodeInfo x=add(panel,"×",true,new Rect(925,88,1025,188));
            add(panel,"了解详情",true,CTA);
            switch(condition){
                case "outside":x.setBoundsInScreen(new Rect(1000,88,1100,188));break;
                case "delete":x.setViewIdResourceName("example.video:id/delete_item");break;
                case "choice":x.setCheckable(true);break;
                case "pay":add(panel,"同意并支付",true,EXIT);break;
                case "reward":add(panel,"观看广告领取",false,EXIT);break;
                case "more":x.setContentDescription("查看更多");break;
                case "duplicate":add(panel,"关闭",true,new Rect(855,200,955,296));break;
                case "locked":x.setContentDescription("15秒后可跳过");break;
                case "feed":panel.setClassName("androidx.recyclerview.widget.RecyclerView");break;
                case "other":x.setPackageName("other.activity");break;
                case "missing":disclosure.setVisibleToUser(false);break;
                case "empty":panel.setViewIdResourceName(null);break;
                case "icon":x.setText(null);break;
                case "label":x.setText("跳过并下载");break;
            }
            assertNull(condition,SplashSkipper.match(root));assertNull(condition,PopupMatch.findGenericAd(root,VIEW));
        }
    }
    @Test public void searchFeedLabelsAreNotNativeExits(){
        for(String cls:List.of("androidx.recyclerview.widget.RecyclerView","android.widget.ListView")){
            AccessibilityNodeInfo root=add(null,"",false,VIEW);
            add(root,"广告",false,MARK);
            AccessibilityNodeInfo list=add(root,"",false,VIEW);list.setClassName(cls);
            add(list,"跳过广告",true,EXIT);
            assertNull(SplashSkipper.match(root));assertNull(PopupMatch.findGenericAd(root,VIEW));
        }
    }
    @Test public void splitCtaInvalidatesTheWholeButton(){
        for(String suffix:List.of("并下载","到商店","登录","VIP","同意","并领取","进入游戏","支付")){
            AccessibilityNodeInfo root=add(null,"",false,VIEW);
            AccessibilityNodeInfo panel=layer(root,"splash_ad_root");
            AccessibilityNodeInfo row=add(panel,"",true,new Rect(675,90,1055,180));
            add(row,"跳过",false,new Rect(690,95,800,174));
            add(row,suffix,false,new Rect(810,95,1040,174));
            assertNull(suffix,SplashSkipper.match(root));assertNull(suffix,PopupMatch.findGenericAd(root,VIEW));
        }
    }
}

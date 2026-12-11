package app.clearscreen;

import android.view.accessibility.AccessibilityNodeInfo;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class) @Config(sdk=28)
public class RuleFlowTest {
    private static final String GROUP="{id:702,version:1,name:'样例',apps:[{id:'example.video',groups:[{key:3,name:'广告弹窗',"
            +"rules:[{key:10,matches:[\"[text='广告']\",\"[text='关闭广告']\"]},"
            +"{key:11,preKeys:[10],action:'clickNode',matches:[\"[text='推广']\",\"[text='跳过广告']\"]}]}]}]}";
    @Test public void completeDependenciesArePreservedAndPausedAsAGroup()throws Exception{
        CommunityRules.Preview preview=CommunityRules.parse(GROUP);
        assertEquals(preview.omitted.toString(),2,preview.rules.size());
        assertEquals(0,preview.rules.get(0).sequenceIndex);
        assertEquals(1,preview.rules.get(1).sequenceIndex);
        assertTrue(preview.rules.get(1).scope.nodeOnly);
        JSONObject source=CommunityRules.stage(preview,true);
        JSONObject all=new JSONObject().put("local",source);
        assertEquals(2,CommunityRules.active(all,Collections.emptyList()).size());
        source.put("disabled",new JSONArray().put(CommunityRules.key(preview.rules.get(0))));
        assertTrue(CommunityRules.active(all,Collections.emptyList()).isEmpty());
        assertTrue(CommunityRules.parse(GROUP.replace("preKeys:[10]","preKeys:[9]")).rules.isEmpty());
        assertTrue(CommunityRules.parse(GROUP.replace("clickNode","longClick")).rules.isEmpty());
    }
    @Test public void boundedAlternativesHaveWholeLabelSemantics(){
        RuleSelector test=new RuleSelector("gkd:[text~='^(跳过|关闭广告)$']");
        assertTrue(test.matches(RuleWorkbenchTest.node("exit","跳过",true)));
        assertTrue(test.matches(RuleWorkbenchTest.node("exit","关闭广告",true)));
        assertFalse(test.matches(RuleWorkbenchTest.node("link","关闭广告设置",true)));
        assertThrows(IllegalArgumentException.class,()->new RuleSelector("gkd:[text~='^(跳过|.*)$']"));
    }
    @Test public void geometryOnlyOffersSafeVisibleTargetsAndPrefillsARealPrompt(){
        AccessibilityNodeInfo root=TimedAdTest.add(null,"",false,TimedAdTest.VIEW);
        AccessibilityNodeInfo marker=TimedAdTest.add(root,"广告",false,new android.graphics.Rect(20,200,90,240));
        AccessibilityNodeInfo exit=TimedAdTest.add(root,"关闭广告",true,TimedAdTest.EXIT);
        AccessibilityNodeInfo privateText=TimedAdTest.add(root,"我的笔记",false,new android.graphics.Rect(30,800,850,1100));
        RuleSample sample=RuleSample.capture("example.video","example.video.Main",root.getWindowId(),
                Arrays.asList(root,marker,exit,privateText));
        assertNotNull(sample);
        List<RuleSample.Item> choices=RuleCanvas.exits(sample);
        assertEquals(1,choices.size());
        assertEquals("广告",RuleCanvas.draft(sample,choices.get(0)).getString("prompt"));
        assertEquals("关闭广告",RuleCanvas.draft(sample,choices.get(0)).getString("label"));
        assertNull(sample.items.get(3).text);
    }
}

package app.clearscreen;

import java.net.URL;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=28)
public class DraftTransportTest {
    @Test public void providerSpecificBodiesUseNoSecretsOrPageTrees()throws Exception{
        for(DraftTransport.Format f:DraftTransport.Format.values()){
            JSONObject body=DraftTransport.payload(f,"model-id","example.media","开屏有跳过广告");
            assertEquals("model-id",body.getString("model"));assertFalse(body.has("api_key")||body.has("image"));
            if(f==DraftTransport.Format.RESPONSES){
                assertFalse(body.getBoolean("store"));assertTrue(body.getString("input").contains("example.media"));
            }else assertEquals(f==DraftTransport.Format.MESSAGES?1:2,body.getJSONArray("messages").length());
        }
        assertEquals(DraftTransport.Format.MESSAGES,DraftTransport.format(new URL("https://example.org/v1/messages")));
        assertEquals(DraftTransport.Format.RESPONSES,DraftTransport.format(new URL("https://example.org/v1/responses")));
    }
    @Test public void repliesStillRequireVisibleLiteralTargets()throws Exception{
        String reply="{mode:'splash',target:'跳过广告'}";
        JSONObject message=new JSONObject().put("type","text").put("text",reply);
        JSONObject body=new JSONObject().put("content",new JSONArray().put(message));
        assertEquals(reply,DraftTransport.output(DraftTransport.Format.MESSAGES,body));
        message.put("type","output_text");
        body.put("type","message").put("role","assistant");
        JSONObject response=new JSONObject().put("output",new JSONArray().put(body));
        String raw=DraftTransport.output(DraftTransport.Format.RESPONSES,response);
        assertEquals(reply,raw);
        assertThrows(Exception.class,()->AiRuleDraft.parse("example.media",raw,"没有看到退出按钮"));
        message.put("type","tool_call");
        assertThrows(JSONException.class,()->DraftTransport.output(DraftTransport.Format.RESPONSES,response));
    }
}

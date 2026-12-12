package app.clearscreen;

import java.net.URL;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Explicit public API formats. Results are just text until parsed and checked against local examples. */
final class DraftTransport {
    enum Format { CHAT, MESSAGES, RESPONSES }
    static final String[] NAMES={"DeepSeek","OpenAI Responses","Claude Messages","自定义 Chat Completions"};
    static final String[] ENDPOINTS={"https://api.deepseek.com/chat/completions","https://api.openai.com/v1/responses",
            "https://api.anthropic.com/v1/messages",""};
    private static final String INSTRUCTION="输出一个 JSON 对象。mode 取 splash 或 popup，target 逐字摘取用户提供的广告跳过或关闭按钮文字。"
            +"弹窗必须有 context 逐字摘取独立广告提示。没有证据就返回空对象。不要编造文字、生成代码或坐标。";
    private DraftTransport(){}
    static Format format(URL endpoint){
        String path=endpoint.getPath().replaceFirst("/+$","");
        if(path.endsWith("/responses"))return Format.RESPONSES;
        if(path.endsWith("/messages"))return Format.MESSAGES;
        return Format.CHAT;
    }
    static JSONObject payload(Format protocol,String model,String pkg,String description)throws JSONException{
        JSONObject request=new JSONObject().put("model",model);
        String question=pkg+"\n"+description;
        if(protocol==Format.RESPONSES)return request.put("input",question).put("instructions",INSTRUCTION)
                .put("store",false).put("max_output_tokens",1024);
        JSONArray messages=new JSONArray();
        if(protocol==Format.MESSAGES)request.put("system",INSTRUCTION).put("max_tokens",1024);
        else messages.put(new JSONObject().put("role","system").put("content",INSTRUCTION));
        messages.put(new JSONObject().put("role","user").put("content",question));
        return request.put("messages",messages);
    }
    static String output(Format protocol,JSONObject response)throws JSONException{
        if(protocol==Format.CHAT)return response.getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content").trim();
        if(protocol==Format.MESSAGES)return text(response.getJSONArray("content"),"text");
        JSONArray rows=response.getJSONArray("output");
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.getJSONObject(i);
            if("message".equals(row.optString("type"))&&"assistant".equals(row.optString("role")))
                return text(row.getJSONArray("content"),"output_text");
        }
        throw new JSONException("未返回草稿");
    }
    private static String text(JSONArray parts,String type)throws JSONException{
        StringBuilder result=new StringBuilder();
        for(int i=0;i<parts.length();i++){
            JSONObject block=parts.getJSONObject(i);
            if(type.equals(block.optString("type")))result.append(block.getString("text"));
        }
        if(result.length()==0)throw new JSONException("未返回草稿正文");
        return result.toString().trim();
    }
}

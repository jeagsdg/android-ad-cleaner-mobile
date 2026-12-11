package app.clearscreen;

import android.view.accessibility.AccessibilityNodeInfo;
import java.util.regex.*;
import org.json.*;

/** Compiles the supported selector language into the same predicates as the bundled catalog. */
final class RuleSelector {
    private static final Pattern NODE=Pattern.compile("(@)?(\\*|[A-Za-z][A-Za-z0-9_.]*)?");
    private static final Pattern REL=Pattern.compile("(<<|[<>+\\-])(n|[1-9][0-9]*|\\([1-9][0-9]*(?:,[1-9][0-9]*)*\\))?\\s+");
    private static final Pattern TEST=Pattern.compile("\\s*(text\\.length|desc\\.length|childCount|index|depth|name|clickable|visibleToUser|text|desc|id|vid)\\s*(\\^=|\\$=|\\*=|~=|!=|<=|>=|=|<|>)\\s*(?:\"([^\"\\\\]*)\"|'([^'\\\\]*)'|(null|true|false|[0-9]+))\\s*");
    private static final Pattern LITERAL_REGEX=Pattern.compile("\\^?([\\p{L}\\p{N} _:/-]{1,120})\\$?");
    final JSONObject compiled;
    final String expression;
    static boolean structured(String s){return s.startsWith("gkd:");}
    RuleSelector(String expression) {
        this.expression=expression;String s=expression.substring(4).trim(); int at=0,target=-1;
        JSONArray path=new JSONArray(),relations=new JSONArray();
        try {
            while(at<s.length()){
                Matcher m=NODE.matcher(s).region(at,s.length());m.lookingAt();int start=at;at=m.end();
                if(m.group(1)!=null){if(target>=0)throw syntax(at);target=path.length();}
                JSONArray tests=new JSONArray();
                while(at<s.length()&&s.charAt(at)=='['){
                    at++;JSONArray alternatives=new JSONArray(), conjunction=new JSONArray();
                    while(true){Matcher t=TEST.matcher(s).region(at,s.length());if(!t.lookingAt())throw syntax(at);
                        String f=t.group(1),op=t.group(2),v=t.group(5);Object operand;
                        if(op.equals("~=")){
                            // GKD uses full-string regex matches. Compile the literal subset to equality.
                            String regex=t.group(3)!=null?t.group(3):t.group(4);
                            if(!f.matches("text|desc|vid|id|name")||regex==null)throw syntax(at);
                            Matcher literal=LITERAL_REGEX.matcher(regex);
                            if(literal.matches()){
                                op="=";
                                operand=literal.group(1);
                            }else{
                                operand=literalAlternatives(regex,at);
                                op="oneOf";
                            }
                        }else if(f.equals("clickable")||f.equals("visibleToUser")){
                            if(!(op.equals("=")||op.equals("!="))||!("true".equals(v)||"false".equals(v)))throw syntax(at);
                            operand=Boolean.valueOf(v);
                        }else if(f.endsWith(".length")||f.equals("childCount")||f.equals("index")||f.equals("depth")){
                            if(v==null||!v.matches("[0-9]+")||!op.matches("=|!=|<=|>=|<|>"))throw syntax(at);
                            operand=Integer.valueOf(v);
                        }else{
                            if(!op.matches("=|!=|\\^=|\\$=|\\*=")||(v!=null&&!(v.equals("null")&&(op.equals("=")||op.equals("!=")))))throw syntax(at);
                            operand=v!=null?JSONObject.NULL:t.group(3)!=null?t.group(3):t.group(4);
                        }
                        conjunction.put(new JSONArray().put(f).put(op).put(operand));
                        at=t.end();
                        if(s.startsWith("&&",at)){at+=2;continue;}
                        alternatives.put(conjunction);
                        if(s.startsWith("||",at)){at+=2;conjunction=new JSONArray();continue;}
                        if(at>=s.length()||s.charAt(at++)!=']')throw syntax(at);break;
                    }
                    tests.put(alternatives);
                }
                if(at==start || (m.group(2)==null && tests.length()==0))throw syntax(at);
                path.put(new JSONObject().put("class",m.group(2)==null?"*":m.group(2)).put("tests",tests));
                if(at==s.length())break;
                if(!Character.isWhitespace(s.charAt(at)))throw syntax(at);
                while(at<s.length()&&Character.isWhitespace(s.charAt(at)))at++;
                Matcher r=REL.matcher(s).region(at,s.length());String op=">",steps="n";
                if(r.lookingAt()){op=r.group(1);steps=r.group(2)==null?"1":r.group(2);at=r.end();}
                JSONArray slots=new JSONArray();if(!steps.equals("n"))for(String x:steps.replace("(","").replace(")","").split(",")){int n=Integer.parseInt(x);if(n>12)throw syntax(at);slots.put(n);}
                relations.put(new JSONArray().put(op).put(slots));
            }
            if(path.length()==0||path.length()!=relations.length()+1||path.length()>8)throw syntax(at);
            compiled=new JSONObject().put("path",path).put("relations",relations).put("target",target<0?path.length()-1:target);
        }catch(JSONException|NumberFormatException e){throw syntax(at);}
    }
    private static JSONArray literalAlternatives(String regex,int at){
        String choices=regex;
        if(choices.startsWith("^")&&choices.endsWith("$"))choices=choices.substring(1,choices.length()-1);
        if(choices.startsWith("(")&&choices.endsWith(")"))
            choices=choices.substring(choices.startsWith("(?:")?3:1,choices.length()-1);
        String[] terms=choices.split("\\|",-1);
        if(terms.length<2||terms.length>12)throw syntax(at);
        JSONArray values=new JSONArray();
        for(String term:terms){
            if(term.indexOf('^')>=0||term.indexOf('$')>=0||!LITERAL_REGEX.matcher(term).matches())throw syntax(at);
            values.put(term);
        }
        return values;
    }
    boolean targetAtEnd(){return compiled.optInt("target")==compiled.optJSONArray("path").length()-1;}
    boolean matches(AccessibilityNodeInfo node){return SplashRules.targetMatches(String.valueOf(node.getPackageName()),node,compiled,true);}
    private static IllegalArgumentException syntax(int i){return new IllegalArgumentException("选择器第 "+(i+1)+" 个字符附近的条件不支持");}
}

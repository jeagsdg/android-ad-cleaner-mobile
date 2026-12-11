package app.clearscreen;
import java.util.List;
final class AiRuleDraft {
    static void open(MainActivity a,List<CustomSkipRule> rules,String pkg,String note){open(a,rules);}
    static void open(MainActivity a,List<CustomSkipRule> rules,String pkg){open(a,rules);}
    static void open(MainActivity a,List<CustomSkipRule> rules){a.toast("离线版仅支持本地规则");}
}

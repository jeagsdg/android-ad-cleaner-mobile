package app.clearscreen;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Local drafts and public catalog metadata only. No storage, network or dispatch of actions. */
final class CommunityExchange {
    private static final Pattern CODE = Pattern.compile("[A-Za-z_$][A-Za-z0-9_$.]{0,199}");
    private static final Pattern LONG_NUMBER = Pattern.compile("[0-9]{7,}");
    private static final Pattern EXIT = Pattern.compile("skip|dismiss|close|cancel|exit", Pattern.CASE_INSENSITIVE);

    private CommunityExchange() {}

    /** Use the same Store instance that produced the selected local row. Re-open after editing. */
    static String contribution(Store store, CustomSkipRule selected) {
        List<CustomSkipRule> local = store.customSkipRules();
        if (selected == null || selected.fromSubscription || !local.contains(selected))
            throw new IllegalArgumentException("请选择当前列表中的本地规则");
        List<CustomSkipRule> group = new ArrayList<>();
        if (selected.sequenceIndex < 0) group.add(selected);
        else for (CustomSkipRule step : local) {
            if (step.sequenceIndex >= 0 && step.pkg.equals(selected.pkg)) group.add(step);
        }
        return validate(CustomSkipRule.export(group));
    }

    /** A public contribution has a narrower scope than a private backup. Never drop a condition
     * to make it shareable. Return the exact JSON the user will inspect and choose to share. */
    static String validate(String json) {
        if (json == null || json.length() > CustomSkipRule.MAX_JSON_LENGTH)
            throw new IllegalArgumentException("请提供一条净屏规则或一组连续步骤");
        try {
            JSONObject input = SubscriptionJson.read(json);
            List<CustomSkipRule> rules = CustomSkipRule.parse(input.toString());
            if (rules.isEmpty()) throw new IllegalArgumentException("投稿没有规则");
            String pkg = rules.get(0).pkg;
            List<CustomSkipRule> approved = new ArrayList<>();
            for (int i = 0; i < rules.size(); i++) {
                CustomSkipRule r = rules.get(i);
                if (!pkg.equals(r.pkg) || (rules.size() > 1 && r.sequenceIndex < 0))
                    throw new IllegalArgumentException("每次仅分享一条规则或同一应用的一组连续步骤");
                if (r.gesture || r.backsOut() || r.replaceDefaults || r.times > 1)
                    throw new IllegalArgumentException("投稿仅支持观察条件和单次点击关闭控件");
                checkCode(r.pkg);
                if (!r.activity.isEmpty()) checkCode(r.activity);
                if (!r.viewId.isEmpty()) checkId(pkg, r.viewId, r.label.isEmpty());
                if (!r.label.isEmpty()) checkSelector(pkg, r.label, r.times > 0, r.legacy);
                if (!r.context.isEmpty()) checkSelector(pkg, r.context, false, r.legacy);
                if (r.scope != null) checkScope(pkg, r.scope.json());
                // Non-legacy rows cannot carry hidden legacy-only parameters.
                if (!r.legacy && (r.delayMs != 0 || r.searches != 1)) throw unsafe();
                approved.add(r.withPaused(false));
            }
            approved.sort(Comparator.comparingInt(r -> r.sequenceIndex));
            String output = CustomSkipRule.export(approved);
            CustomSkipRule.parse(output);
            return output;
        } catch (JSONException e) {
            throw new IllegalArgumentException("请粘贴完整的净屏规则 JSON");
        }
    }

    private static IllegalArgumentException unsafe() {
        return new IllegalArgumentException("含有无法公开核对的文字或条件。请仅保留广告标识、关闭控件和必要页面范围");
    }

    private static void checkCode(String value) {
        if (!CODE.matcher(value).matches() || LONG_NUMBER.matcher(value).find()
                || CustomSkipRule.sensitiveText(value)) throw unsafe();
    }

    private static void checkId(String pkg, String value, boolean target) {
        if (!value.startsWith(pkg + ":id/")) throw unsafe();
        String id = value.substring(pkg.length() + 4);
        checkCode(id);
        if (target && !EXIT.matcher(id).find()) throw unsafe();
    }

    private static boolean closeText(String value) {
        return SplashSkipper.skipLabel(value) || value.matches("关闭|關閉|[xX×]|(?i:close)");
    }

    private static void checkText(String value, boolean target) {
        if (value.chars().anyMatch(Character::isISOControl)) throw unsafe();
        if (!closeText(value) && (target || RuleSample.adText(value) == null)) throw unsafe();
    }

    private static void checkSelector(String pkg, String expression, boolean target, boolean legacy)
            throws JSONException {
        if (legacy && RuleSelector.structured(expression)) {
            checkStructured(pkg, new RuleSelector(expression).compiled, target);
            return;
        }
        String value = expression;
        if (legacy && value.startsWith("=")) value = value.substring(1);
        if (legacy && value.startsWith(pkg + ":id/")) checkId(pkg, value, target);
        else checkText(value, target);
    }

    private static void checkScope(String pkg, JSONObject scope) throws JSONException {
        for (String key : new String[]{"pages", "excludePages", "require", "any", "exclude", "excludeAll"}) {
            JSONArray conditions = scope.optJSONArray(key);
            if (conditions == null) continue;
            for (int i = 0; i < conditions.length(); i++) {
                String value = conditions.getString(i);
                if (key.equals("pages") || key.equals("excludePages")) checkCode(value);
                else checkStructured(pkg, new RuleSelector("gkd:" + value).compiled, false);
            }
        }
    }

    /** Reuse the client compiler. Every branch of a target condition must identify a close
     * control; text in negative tests and ancestor/sibling nodes must also be safe to share. */
    private static void checkStructured(String pkg, JSONObject selector, boolean target) throws JSONException {
        JSONArray path = selector.getJSONArray("path");
        boolean explicit = false;
        for (int n = 0; n < path.length(); n++) {
            JSONObject node = path.getJSONObject(n);
            if (!"*".equals(node.getString("class"))) checkCode(node.getString("class"));
            JSONArray tests = node.getJSONArray("tests");
            for (int t = 0; t < tests.length(); t++) {
                JSONArray alternatives = tests.getJSONArray(t);
                boolean guaranteed = true;
                for (int a = 0; a < alternatives.length(); a++) {
                    boolean exit = false;
                    JSONArray conjunction = alternatives.getJSONArray(a);
                    for (int c = 0; c < conjunction.length(); c++) {
                        JSONArray test = conjunction.getJSONArray(c);
                        String field = test.getString(0), op = test.getString(1);
                        Object operand = test.get(2);
                        if ("oneOf".equals(op)) {
                            // The compiler represents literal alternatives as a JSON array.
                            // A private alternative in an ancestor or exclusion still leaves the device.
                            JSONArray choices = test.getJSONArray(2);
                            boolean exitsOnly = choices.length() > 0;
                            for (int i = 0; i < choices.length(); i++)
                                exitsOnly &= publicOperand(pkg,field,choices.getString(i));
                            exit |= exitsOnly;
                        } else if (operand instanceof String) {
                            boolean close = publicOperand(pkg,field,(String)operand);
                            exit |= "=".equals(op) && close;
                        } else if (!(operand instanceof Boolean || operand instanceof Number || operand == JSONObject.NULL)) {
                            throw unsafe();
                        }
                    }
                    guaranteed &= exit;
                }
                if (n == selector.getInt("target") && guaranteed) explicit = true;
            }
        }
        if (target && !explicit) throw unsafe();
    }

    private static boolean publicOperand(String pkg, String field, String value) {
        if ("id".equals(field) || "vid".equals(field)) {
            if ("id".equals(field)) checkId(pkg,value,false);
            else checkCode(value);
            return EXIT.matcher(value.substring(value.lastIndexOf('/') + 1)).find();
        }
        if ("name".equals(field)) {
            checkCode(value);
            return false;
        }
        checkText(value,false);
        return closeText(value);
    }

    /** Exact filters. A blank filter selects all rows, including rows without version evidence. */
    static List<RulePacks.CatalogRule> reviewed(RulePacks packs, String pkg, String version) {
        List<RulePacks.CatalogRule> rows = new ArrayList<>();
        for (RulePacks.CatalogRule row : packs.state().rules) {
            if (pkg != null && !pkg.isEmpty() && !pkg.equals(row.packageName)) continue;
            if (version != null && !version.isEmpty() && !version.equals(row.testedAppVersion)) continue;
            rows.add(row);
        }
        return Collections.unmodifiableList(rows);
    }

    static String updateStatus(RulePacks packs, RulePacks.CatalogRule row) {
        synchronized (packs) {
            RulePacks.State state = packs.state();
            if (!state.rules.contains(row)) return "目录已变更，请重新查看";
            String current = state.version == 0 ? "内置目录" : "已验签规则包 " + state.version;
            RulePacks.Preview pending = packs.preview();
            if (pending != null) return current + " · 规则包 " + pending.candidate.version + " 待确认";
            return state.newestVersion > state.version ? current + " · 历史最高版本 " + state.newestVersion : current;
        }
    }

    static String feedback(RulePacks.CatalogRule row, boolean falsePositive) {
        StringBuilder text = new StringBuilder(falsePositive ? "规则误触" : "规则失效");
        text.append("\n应用包名 ").append(row.packageName)
                .append("\n场景 ").append(row.splash ? "开屏" : "应用内")
                .append("\n规则编号 ").append(row.id)
                .append("\n规则来源 ").append(row.verifiedVersion == 0 ? "内置目录" : "签名包 " + row.verifiedVersion);
        if (row.testedAppVersion.matches("[A-Za-z0-9._+ -]{1,60}"))
            text.append("\n已有证据的应用版本 ").append(row.testedAppVersion);
        if (!row.sourceUrl.isEmpty()) text.append("\n公开参考 ").append(row.sourceUrl);
        return text.toString();
    }

    static boolean rollback(RulePacks packs, RulePacks.State expected) {
        synchronized (packs) {
            return expected != null && packs.state() == expected && expected.canRollback && packs.rollback();
        }
    }
}

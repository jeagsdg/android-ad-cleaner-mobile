package app.clearscreen;

import android.content.Context;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/** Packaged in-app ad dismissals evaluated as bounded predicates and native actions. */
final class PopupAdRules {
    private static final Pattern PROTECTED_ACTIVITY = Pattern.compile(
            "checkout|payment|payactivity|wallet|privacy|permission|password|login|logon|sign.?in|"
                    + "authorization|biometric|authenticate|reward", Pattern.CASE_INSENSITIVE);
    private final Map<String, List<Rule>> byPackage = new HashMap<>();

    PopupAdRules(Context context) {
        this(load(context));
    }

    private static JSONArray load(Context context) {
        try {
            return new JSONObject(new Store(context).asset("popup-ad-rules.json")).getJSONArray("rules");
        } catch (JSONException | IllegalStateException e) {
            return new JSONArray();
        }
    }

    PopupAdRules(JSONArray entries) {
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry == null) continue;
            String pkg = entry.optString("package");
            if (!pkg.isEmpty() && !CustomSkipRule.protectedPackage(pkg) && entry.optJSONObject("targetSelector") != null) {
                byPackage.computeIfAbsent(pkg, key -> new ArrayList<>()).add(new Rule(pkg, entry));
            }
        }
    }

    static final class Rule {
        private final String pkg;
        private final JSONObject entry;
        private final JSONObject target;
        private final JSONArray requirements;

        Rule(String pkg, JSONObject entry) {
            this.pkg = pkg;
            this.entry = entry;
            target = entry.optJSONObject("targetSelector");
            requirements = entry.optJSONArray("required");
        }

        boolean activityMatches(String activity) {
            return !protectedActivity(activity) && SplashRules.activityMatches(activity, entry);
        }

        boolean withinTime(long elapsedMs) {
            return elapsedMs < entry.optInt("matchTimeMs", Integer.MAX_VALUE);
        }

        int maxPerVisit() { return entry.optInt("maxPerVisit", 3); }

        boolean pageDown() { return entry.optBoolean("pageDown"); }

        boolean matchesTarget(AccessibilityNodeInfo node) {
            return SplashRules.targetMatches(pkg, node, target, true);
        }

        private boolean isReviewedWeiboVideoCard() {
            JSONArray snapshots = entry.optJSONArray("snapshots");
            return "com.sina.weibo".equals(pkg) && entry.optBoolean("exactActivity")
                    && snapshots != null && snapshots.length() == 1
                    && "https://i.gkd.li/import/13635551".equals(snapshots.optString(0));
        }

        boolean requirementsPresent(List<AccessibilityNodeInfo> nodes) {
            if (requirements == null) return true;
            for (int i = 0; i < requirements.length(); i++) {
                JSONObject selector = requirements.optJSONObject(i);
                if (nodes.stream().noneMatch(node -> SplashRules.targetMatches(pkg, node, selector, true))) return false;
            }
            return true;
        }
    }

    static final class Match {
        final Rule rule;
        final AccessibilityNodeInfo target;
        final AccessibilityNodeInfo anchor;

        Match(Rule rule, AccessibilityNodeInfo target, AccessibilityNodeInfo anchor) {
            this.rule = rule;
            this.target = target;
            this.anchor = anchor;
        }
    }

    boolean hasRules(String pkg, String activity) {
        return hasRules(pkg, activity, 0);
    }
    boolean swipeAllowed(String pkg) {
        // The new recognizer must not bring a disabled Hongguo playback rule back.
        if(!"com.phoenix.read".equals(pkg))return true;
        for(Rule rule:byPackage.getOrDefault(pkg,Collections.emptyList()))if(rule.pageDown())return true;
        return false;
    }
    boolean hasExplicitScope(String pkg,String page) {
        if(page.isEmpty()||protectedActivity(page))return false;
        for(Rule rule:byPackage.getOrDefault(pkg,Collections.emptyList())){
            JSONArray include=rule.entry.optJSONArray("activityIds");
            if(include!=null&&include.length()>0&&rule.activityMatches(page))return true;
        }
        return false;
    }

    boolean hasRules(String pkg, String activity, long elapsedMs) {
        return hasRules(pkg, activity, elapsedMs, rule -> true);
    }

    boolean hasRules(String pkg, String activity, long elapsedMs, Predicate<Rule> available) {
        for (Rule rule : byPackage.getOrDefault(pkg, Collections.emptyList())) {
            if (available.test(rule) && rule.withinTime(elapsedMs) && rule.activityMatches(activity)) return true;
        }
        return false;
    }

    static boolean protectedActivity(String activity) {
        // This is a dedicated full-screen SDK host, not the adjacent account
        // form in the same Java package. The matcher still requires a native exit.
        return activity != null && !"com.wwwscn.yuexingbao.ui.login.CSJSplashActivity".equals(activity)
                && PROTECTED_ACTIVITY.matcher(activity).find();
    }

    Match find(AccessibilityNodeInfo root, String activity, Rect screen) {
        return find(root, activity, screen, 0);
    }

    Match find(AccessibilityNodeInfo root, String activity, Rect screen, long elapsedMs) {
        return find(root, activity, screen, elapsedMs, UiDriver.walkComplete(root));
    }

    Match find(AccessibilityNodeInfo root, String activity, Rect screen, long elapsedMs,
               List<AccessibilityNodeInfo> nodes) {
        return find(root, activity, screen, elapsedMs, nodes, rule -> true);
    }

    Match find(AccessibilityNodeInfo root, String activity, Rect screen, long elapsedMs,
               List<AccessibilityNodeInfo> nodes, Predicate<Rule> available) {
        if (root == null || screen.isEmpty()) return null;
        String pkg = String.valueOf(root.getPackageName());
        if (nodes.isEmpty()) return null;
        Match hit = null;
        for (Rule rule : byPackage.getOrDefault(pkg, Collections.emptyList())) {
            if (!available.test(rule) || !rule.withinTime(elapsedMs) || !rule.activityMatches(activity)) continue;
            Boolean requirementsPresent = null;
            for (AccessibilityNodeInfo node : nodes) {
                if (!node.isEnabled() || TimedAd.lockedControl(node) || !rule.matchesTarget(node)) continue;
                AccessibilityNodeInfo target = rule.pageDown() ? ShortDramaAd.target(root, node, screen, nodes)
                        : clickTarget(root, node, pkg, screen);
                if (target == null || TimedAd.lockedControl(target)) continue;
                if (requirementsPresent == null) requirementsPresent = rule.requirementsPresent(nodes);
                if (!requirementsPresent) break;
                AccessibilityNodeInfo anchor = rule.pageDown() ? node : target;
                if (hit == null) {
                    hit = new Match(rule, target, anchor);
                } else if (hit.target.equals(target)&&hit.anchor.equals(anchor)
                        &&rule.entry.optInt("groupKey")==360&&rule.entry.optBoolean("exactActivity")) {
                    // A checked panel in the exact activity is more specific
                    // than an older unscoped selector for the very same control.
                    hit = new Match(rule, target, anchor);
                } else if (!hit.target.equals(target) || !hit.anchor.equals(anchor)) {
                    if (hit.rule == rule || hit.rule.pageDown() || rule.pageDown()
                            || !independentPanels(hit.target,target,screen)) return null;
                    // Select one panel, then let the normal confirmation read and
                    // arbitrate the remaining page again. Never queue the other click.
                    if (PlayerAd.bounds(target).top < PlayerAd.bounds(hit.target).top)
                        hit = new Match(rule,target,anchor);
                }
            }
        }
        return hit != null && safePage(nodes, hit) ? hit : null;
    }

    static boolean independentPanels(AccessibilityNodeInfo first,AccessibilityNodeInfo second,Rect display) {
        AccessibilityNodeInfo a=first.getParent(),b=second.getParent();
        if(a==null||b==null||a.equals(b)||a.getWindowId()!=b.getWindowId()
                ||!android.text.TextUtils.equals(a.getPackageName(),b.getPackageName()))return false;
        Rect left=PlayerAd.bounds(a),right=PlayerAd.bounds(b);
        return !Rect.intersects(left,right)&&selfContainedPanel(a,first,left,display)
                &&selfContainedPanel(b,second,right,display);
    }

    private static boolean selfContainedPanel(AccessibilityNodeInfo parent,AccessibilityNodeInfo target,Rect rect,Rect screen) {
        if(!parent.isVisibleToUser()||parent.isClickable()||parent.isScrollable()||parent.getCollectionInfo()!=null
                ||parent.getViewIdResourceName()==null||!screen.contains(rect)||rect.width()<screen.width()/3
                ||rect.height()>screen.height()/2||!rect.contains(PlayerAd.bounds(target)))return false;
        List<AccessibilityNodeInfo> group=UiDriver.walkComplete(parent);
        if(group.isEmpty())return false;
        boolean evidence=AdExitEvidence.layer(parent);
        for(AccessibilityNodeInfo n:group){
            if(!n.isVisibleToUser())continue;
            if(n.isEditable()||n.isPassword()||n.isCheckable()||n.getWindowId()!=parent.getWindowId()
                    ||!android.text.TextUtils.equals(n.getPackageName(),parent.getPackageName()))return false;
            if(!target.equals(n)&&TimedAd.tagged(n))evidence=true;
            // Two independent rows on the reviewed Netdisk home page, snapshot 12706544.
            if("com.baidu.netdisk".contentEquals(String.valueOf(n.getPackageName()))
                    &&("com.baidu.netdisk:id/vf_content".equals(n.getViewIdResourceName())
                    ||"com.baidu.netdisk:id/banner_view_pager".equals(n.getViewIdResourceName())))evidence=true;
        }
        return evidence;
    }

    boolean visible(AccessibilityNodeInfo root, String activity, Rule rule) {
        return visible(root, activity, rule, UiDriver.walkComplete(root));
    }

    boolean visible(AccessibilityNodeInfo root, String activity, Rule rule, List<AccessibilityNodeInfo> nodes) {
        if (root == null || !rule.pkg.equals(String.valueOf(root.getPackageName()))
                || !rule.activityMatches(activity)) return false;
        return nodes.isEmpty()
                || (nodes.stream().anyMatch(rule::matchesTarget) && rule.requirementsPresent(nodes));
    }

    private static AccessibilityNodeInfo clickTarget(AccessibilityNodeInfo root, AccessibilityNodeInfo node,
                                                      String pkg, Rect screen) {
        AccessibilityNodeInfo click = SplashSkipper.clickable(node);
        if (click == null || click.equals(root) || click.getWindowId() != root.getWindowId()
                || !pkg.equals(String.valueOf(click.getPackageName())) || !SplashSkipper.safeActionLabel(node)) return null;
        Rect bounds = new Rect();
        click.getBoundsInScreen(bounds);
        if (!screen.contains(bounds) || bounds.width() < 12 || bounds.height() < 12
                || bounds.width() > screen.width() * .45 || bounds.height() > screen.height() * .18) return null;
        if (!click.equals(node)) {
            Rect childBounds = new Rect();
            node.getBoundsInScreen(childBounds);
            if (!click.equals(node.getParent()) || !bounds.contains(childBounds)
                    || childBounds.width() * 2 < bounds.width() || childBounds.height() * 2 < bounds.height()) return null;
        }
        return SplashSkipper.safeClickTarget(click) ? click : null;
    }

    private static boolean safePage(List<AccessibilityNodeInfo> nodes, Match hit) {
        for (AccessibilityNodeInfo node : nodes) {
            if (!node.isVisibleToUser()) continue;
            if (SplashSkipper.unsafeWindowNode(node, false)) return false;
            String text = label(node.getText()), desc = label(node.getContentDescription());
            if("com.qinlin.edoor".equals(hit.rule.pkg)&&NativeAdUnit.separateDoorShortcut(node,hit.target,text,desc))continue;
            if ((CustomSkipRule.sensitiveText(text)||CustomSkipRule.sensitiveText(desc))
                    &&hit.rule.entry.optInt("groupKey")==360&&hit.rule.entry.optBoolean("exactActivity")
                    &&NativeAdUnit.informational(node,hit.target,text,desc))continue;
            if (CustomSkipRule.sensitiveText(text) && !LiveRoomAd.passiveChatNotice(node,hit.target)
                    && !separateAdDisclosure(node,text,hit.target)) return false;
            if (CustomSkipRule.sensitiveText(desc) && !isWeiboNewsDescription(node, desc, hit)) return false;
        }
        return true;
    }

    private static boolean isWeiboNewsDescription(AccessibilityNodeInfo node, String desc, Match hit) {
        if (!hit.rule.isReviewedWeiboVideoCard() || node.getWindowId() != hit.target.getWindowId()
                || !"com.sina.weibo".equals(String.valueOf(node.getPackageName()))
                || !"com.sina.weibo:id/tweet_message".equals(node.getViewIdResourceName())
                || !"android.view.View".equals(String.valueOf(node.getClassName()))
                || node.getChildCount() != 0 || node.isClickable() || node.isLongClickable() || node.isCheckable()
                || node.isEditable() || node.isFocusable() || node.isFocused() || node.isAccessibilityFocused()) {
            return false;
        }
        AccessibilityNodeInfo parent = node.getParent();
        if (parent == null || !"com.sina.weibo:id/weibo_content".equals(parent.getViewIdResourceName())) return false;
        Rect article = new Rect();
        Rect close = new Rect();
        node.getBoundsInScreen(article);
        hit.target.getBoundsInScreen(close);
        if (article.isEmpty() || Rect.intersects(article, close)) return false;

        // The reviewed post mentions Alipay in two app-development statements.
        String remaining = desc.replace("支付宝也将全面启动鸿蒙原生应用开发了", "")
                .replace("支付宝将基于HarmonyOS NEXT版本开发应用", "");
        return !remaining.equals(desc) && !CustomSkipRule.sensitiveText(remaining);
    }

    // Snapshot 13228423 has two distinct advertisements on the same download page.
    // The upper creative's passive legal notice must never be treated as the lower banner's button.
    static boolean separateAdDisclosure(AccessibilityNodeInfo notice,String text,AccessibilityNodeInfo target) {
        String prefix="com.xunlei.downloadprovider:id/";
        if(!"com.xunlei.downloadprovider".contentEquals(String.valueOf(target.getPackageName()))
                ||!android.text.TextUtils.equals(target.getPackageName(),notice.getPackageName())
                ||notice.getWindowId()!=target.getWindowId()
                ||!(prefix+"close_iv").equals(target.getViewIdResourceName())
                ||!(prefix+"stop_ad_app_infos").equals(notice.getViewIdResourceName())
                ||notice.isEditable()||notice.isClickable()||notice.isCheckable()||notice.isFocused()
                ||notice.isAccessibilityFocused()||notice.getChildCount()!=0
                ||!android.text.TextUtils.equals("android.widget.TextView",notice.getClassName()))return false;
        String legal=" | 权限详情 > | 隐私协议 > | 功能介绍 >";
        if(!text.startsWith("应用名称：")||!text.contains(" | 应用版本：")||!text.contains(" | 开发者：")
                ||!text.endsWith(legal)||CustomSkipRule.sensitiveText(text.substring(0,text.length()-legal.length())))return false;
        AccessibilityNodeInfo creative=notice.getParent(),banner=target.getParent();
        if(creative==null||banner==null||creative.getParent()==null||banner.getParent()==null
                ||!(prefix+"ad_container").equals(creative.getParent().getViewIdResourceName())
                ||!(prefix+"play_detail_ad_container").equals(banner.getParent().getViewIdResourceName()))return false;
        Rect upper=new Rect(),lower=new Rect(),button=new Rect(),copy=new Rect();
        creative.getBoundsInScreen(upper);banner.getBoundsInScreen(lower);
        notice.getBoundsInScreen(copy);target.getBoundsInScreen(button);
        return !copy.isEmpty()&&!button.isEmpty()&&upper.contains(copy)&&lower.contains(button)
                &&!Rect.intersects(upper,lower);
    }

    private static String label(CharSequence value) {
        return value == null ? "" : value.toString().trim();
    }
}

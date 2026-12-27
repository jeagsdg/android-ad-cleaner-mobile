package app.clearscreen;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/** Matches a unique close button and prompt inside the same compact panel. */
final class PopupMatch {
    private static final Set<String> AD_MARKERS = new HashSet<>(Arrays.asList(
            "广告", "廣告", "推广", "推廣", "ad", "advertisement", "插屏广告", "插屏廣告"));
    private static final Set<String> AD_ACTIONS = new HashSet<>(Arrays.asList(
            "关闭广告", "關閉廣告", "关闭此广告", "關閉此廣告", "跳过广告", "跳過廣告", "跳过此广告", "跳過此廣告",
            "close ad", "close this ad", "close advertisement", "dismiss ad", "dismiss this ad", "skip ad", "skip this ad"));
    // Local presets for observed application pages. See NOTICE for reference and provenance.
    static final List<CustomSkipRule> APP_PRESETS = Arrays.asList(
            new CustomSkipRule("com.ss.android.ugc.aweme", "com.ss.android.ugc.aweme.main.MainActivity",
                    CustomSkipRule.POPUP, "", "以后再说", "检测到更新"),
            CustomSkipRule.popupPreset("com.netease.cloudmusic", "com.netease.cloudmusic.activity.MainActivity",
                    "com.netease.cloudmusic:id/md_dialog_cm_close_btn", "com.netease.cloudmusic:id/updateVersionTitle"),
            CustomSkipRule.popupPreset("com.netease.cloudmusic",
                    "com.netease.cloudmusic.music.biz.rn.activity.MainProcessLayerReactNativeActivity",
                    "com.netease.cloudmusic:id/md_dialog_cm_close_btn", "com.netease.cloudmusic:id/updateVersionTitle"),
            CustomSkipRule.popupPreset("com.tongcheng.android", "com.tongcheng.android.TongchengMainActivity",
                    "com.tongcheng.android:id/iv_home_ad_close", "com.tongcheng.android:id/home_ad_dialog_pager"),
            CustomSkipRule.popupPreset("com.taobao.idlefish", "com.taobao.idlefish.maincontainer.activity.MainActivity",
                    "com.taobao.idlefish:id/bar_close", "=开启个性化推荐"),
            CustomSkipRule.popupPreset("com.wuba.zhuanzhuan", "",
                    "com.wuba.zhuanzhuan:id/ezz", "=新人礼包"),
            CustomSkipRule.popupPreset("com.wuba.zhuanzhuan", "",
                    "com.wuba.zhuanzhuan:id/ba3", "com.wuba.zhuanzhuan:id/d6f"));

    final CustomSkipRule rule;
    final AccessibilityNodeInfo target;
    final boolean touch;

    private PopupMatch(CustomSkipRule rule, AccessibilityNodeInfo target) {
        this(rule,target,false);
    }
    private PopupMatch(CustomSkipRule rule,AccessibilityNodeInfo target,boolean touch){
        this.rule=rule;this.target=target;this.touch=touch;
    }

    static PopupMatch find(AccessibilityNodeInfo root, Rect screen, List<CustomSkipRule> rules) {
        return find(root, screen, rules, UiDriver.walkComplete(root), null);
    }

    static PopupMatch find(AccessibilityNodeInfo root, Rect screen, List<CustomSkipRule> rules,
                           List<AccessibilityNodeInfo> nodes, Consumer<SkipDiagnostics.Phase> trace) {
        return find(root,screen,rules,nodes,trace,0);
    }

    static PopupMatch find(AccessibilityNodeInfo root, Rect screen, List<CustomSkipRule> rules,
                           List<AccessibilityNodeInfo> nodes, Consumer<SkipDiagnostics.Phase> trace, long elapsed) {
        if (root == null || screen.isEmpty()) return noMatch(trace, SkipDiagnostics.Phase.WINDOW_UNAVAILABLE);
        if (nodes.isEmpty()) return noMatch(trace, SkipDiagnostics.Phase.TREE_UNAVAILABLE);
        if (rules.isEmpty()) return noMatch(trace, SkipDiagnostics.Phase.PAGE_MISMATCH);
        String pkg = String.valueOf(root.getPackageName());
        int window = root.getWindowId();
        if (!safeWindow(root, screen, nodes)) return noMatch(trace, SkipDiagnostics.Phase.GUARDED);
        PopupMatch hit = null;
        boolean candidate = false;
        // Exhaust the best matching priority group, independent of Android's node order.
        if(rules.size()>1) {
            rules=new java.util.ArrayList<>(rules);
            rules.sort((a,b)->RuleScope.compare(a,b,elapsed));
        }
        for (CustomSkipRule rule : rules) {
            if (!pkg.equals(rule.pkg)) continue;
            if (hit!=null && RuleScope.compare(hit.rule,rule,elapsed)<0) break;
            for (AccessibilityNodeInfo node : nodes) {
                if (!node.isVisibleToUser() || !node.isEnabled()) continue;
                if (node.getWindowId() != window || !pkg.equals(String.valueOf(node.getPackageName()))) continue;
                if (TimedAd.lockedControl(node)) continue;
                if (!(rule.backsOut() ? rule.matchesPrompt(node) : rule.matchesButton(node))) continue;
                candidate = true;
                AccessibilityNodeInfo click;
                if (rule.times == 0) {
                    if (!inPopup(root, node, screen, rule)) continue;
                    click = null;
                } else if (rule.backsOut()) {
                    if (!standaloneModal(root, screen) || !safePromptPanel(root, null, rule)) continue;
                    click = null;
                } else {
                    click = SplashSkipper.ruleClickTarget(node, rule);
                    if (click == null || click.getWindowId() != window || TimedAd.lockedControl(click) || (!inPopup(root, click, screen, rule)
                            && (!rule.matchesLegacyTargetResource(node) || !inFloatingAd(root, click, screen, rule)))) continue;
                }
                if (hit != null && (!java.util.Objects.equals(hit.target, click) || !hit.rule.context.equals(rule.context)
                        || hit.rule.delayMs != rule.delayMs || hit.rule.gesture != rule.gesture
                        || hit.rule.sequenceIndex != rule.sequenceIndex || hit.rule.times != rule.times)) {
                    return noMatch(trace, SkipDiagnostics.Phase.AMBIGUOUS);
                }
                hit = new PopupMatch(rule, click);
            }
        }
        if (hit == null) return noMatch(trace, candidate ? SkipDiagnostics.Phase.NO_RULE_MATCH : SkipDiagnostics.Phase.NO_READABLE_TARGET);
        if (trace != null) trace.accept(SkipDiagnostics.Phase.TARGET_FOUND);
        return hit;
    }

    /** A timer that turned into its own explicit ad exit. Recheck at dispatch.
     * No coordinate fallback and no transfer to a different node or a neighbouring VIP offer. */
    static PopupMatch afterCountdown(AccessibilityNodeInfo root,Rect screen,List<AccessibilityNodeInfo> nodes,
                                     AccessibilityNodeInfo before){
        if(before==null||nodes.isEmpty()||CustomSkipRule.protectedPackage(String.valueOf(root.getPackageName())))return null;
        AccessibilityNodeInfo exit=null;
        for(AccessibilityNodeInfo node:nodes){
            if(!TimedAd.onPage(root,node,screen))continue;
            String text=label(node.getText()),desc=label(node.getContentDescription());
            if(SplashSkipper.unsafeWindowNode(node,true)||node.isEditable()||node.isCheckable()
                    ||PlayerAd.blockedText(text)||PlayerAd.blockedText(desc)
                    ||SplashSkipper.rewardAd(text)||SplashSkipper.rewardAd(desc))return null;
            if(!before.equals(node))continue;
            if(!node.isEnabled()||!node.isClickable()||node.isLongClickable()||node.getChildCount()!=0
                    ||!java.util.Objects.equals(node.getViewIdResourceName(),before.getViewIdResourceName())
                    ||!android.text.TextUtils.equals(node.getClassName(),before.getClassName())
                    ||TimedAd.lockedControl(node)||!SplashSkipper.safeClickTarget(node)||AdPanel.inCollection(root,node))return null;
            if(!explicitExit(text,desc))return null;
            Rect old=PlayerAd.bounds(before),now=PlayerAd.bounds(node);
            if(now.width()<12||now.height()<12||!screen.contains(now)||!Rect.intersects(old,now)
                    ||now.width()>screen.width()*.45||now.height()>screen.height()*.16
                    ||Math.abs(now.centerY()-old.centerY())>old.height()/2)return null;
            exit=node;
        }
        return exit==null?null:new PopupMatch(new CustomSkipRule(String.valueOf(root.getPackageName()),"",
                CustomSkipRule.POPUP,"","跳过广告","倒计时后的广告出口"),exit);
    }
    private static boolean explicitExit(String text,String desc){
        String caption=text.isEmpty()?desc:text;
        return SplashSkipper.explicitAd(caption)&&TimedAd.seconds(caption)<0
                &&(text.isEmpty()||desc.isEmpty()||text.equals(desc));
    }

    static PopupMatch findGenericAd(AccessibilityNodeInfo root, Rect screen) {
        return findGenericAd(root, screen, UiDriver.walkComplete(root));
    }

    static PopupMatch findUsingApp(AccessibilityNodeInfo root,String activity,Rect screen,List<AccessibilityNodeInfo> nodes){
        return findUsingApp(root,activity,screen,nodes,root==null?null:TimedAd.inspect(root,nodes,screen));
    }
    static PopupMatch findUsingApp(AccessibilityNodeInfo root,String activity,Rect screen,List<AccessibilityNodeInfo> nodes,TimedAd.Evidence frame){
        if(root==null||("com.tencent.qqlive".contentEquals(String.valueOf(root.getPackageName()))&&PlayerAd.blockedPlayer(nodes)))return null;
        if(BiliAd.owns(root)){
            AccessibilityNodeInfo target=BiliAd.direct(root,activity,nodes,screen);
            if(target!=null)return new PopupMatch(new CustomSkipRule(BiliAd.PKG,"",CustomSkipRule.POPUP,"","关闭广告","哔哩哔哩广告控件"),target);
        }
        AccessibilityNodeInfo paused=PauseAd.find(root,activity,screen,nodes);
        if(paused!=null)return new PopupMatch(new CustomSkipRule(String.valueOf(root.getPackageName()),"",CustomSkipRule.POPUP,"","关闭广告","暂停广告控件"),paused);
        LiveRoomAd.Hit live=LiveRoomAd.find(root,activity,screen,nodes);
        if(live!=null)return new PopupMatch(new CustomSkipRule(String.valueOf(root.getPackageName()),"",CustomSkipRule.POPUP,
                "","关闭广告","直播广告控件"),live.target,live.touch);
        AccessibilityNodeInfo exit=PlayerAd.videoExit(root,activity,screen,nodes);
        if(exit!=null)return new PopupMatch(new CustomSkipRule(String.valueOf(root.getPackageName()),"",CustomSkipRule.POPUP,
                "",label(exit.getText()),"视频广告播放控件"),exit);
        PopupMatch generic=findGenericAd(root,screen,nodes,frame);
        if(generic!=null)return generic;
        String host=String.valueOf(root.getPackageName());
        if(CustomSkipRule.protectedPackage(host)||PopupAdRules.protectedActivity(activity))return null;
        AccessibilityNodeInfo unit=SdkExit.find(root,nodes,screen,activity,false);
        if(unit==null)unit=NativeAdUnit.find(root,nodes,screen,activity);
        if(unit==null)unit=MediaPromotion.find(root,nodes,screen);
        return unit==null?null:new PopupMatch(new CustomSkipRule(host,"",CustomSkipRule.POPUP,"","关闭广告","广告组件"),unit);
    }

    static PopupMatch findGenericAd(AccessibilityNodeInfo root, Rect screen, List<AccessibilityNodeInfo> nodes) {
        return findGenericAd(root,screen,nodes,root==null?null:TimedAd.inspect(root,nodes,screen));
    }
    private static PopupMatch findGenericAd(AccessibilityNodeInfo root, Rect screen, List<AccessibilityNodeInfo> nodes, TimedAd.Evidence frame) {
        if (root == null || screen.isEmpty()) return null;
        String pkg = String.valueOf(root.getPackageName());
        if (CustomSkipRule.protectedPackage(pkg)) return null;
        if (!safeWindow(root, screen, nodes)) return null;
        boolean menuPossible=false;
        Set<String> markers = new java.util.LinkedHashSet<>();
        for (AccessibilityNodeInfo node : nodes) {
            String label = label(node.getText()), description = label(node.getContentDescription());
            if (SplashSkipper.rewardAd(label) || SplashSkipper.rewardAd(description)) return null;
            if (!node.isVisibleToUser()) continue;
            if (node.getWindowId() != root.getWindowId() || !pkg.equals(String.valueOf(node.getPackageName()))) continue;
            menuPossible|=AdSurface.reportText(label)||AdSurface.reportText(description);
            if (AD_MARKERS.contains(label.toLowerCase(Locale.ROOT))) markers.add(label);
            if (AD_MARKERS.contains(description.toLowerCase(Locale.ROOT))) markers.add(description);
        }
        // An ad's own options menu may replace the underlying badge. Pair its two
        // explicit actions locally; only the dismissal is ever returned.
        AdSurface.Exit menu=menuPossible?AdSurface.menuExit(root,nodes,screen):null;
        if(menu!=null)return new PopupMatch(new CustomSkipRule(pkg,"",CustomSkipRule.POPUP,"",menu.action,menu.context),menu.button);
        if (markers.isEmpty()) return null;
        PopupMatch panelHit=null, fullHit=null;
        boolean panelAmbiguous=false,fullAmbiguous=false;
        for (AccessibilityNodeInfo node : nodes) {
            if (!node.isVisibleToUser() || !node.isEnabled() || TimedAd.lockedControl(node)) continue;
            String action=adExit(node.getText());
            if(action.isEmpty())action=adExit(node.getContentDescription());
            if(action.isEmpty() || action.length()>48 || CustomSkipRule.unsafeButton(action))continue;
            boolean explicit=SplashSkipper.explicitAd(action)||AD_ACTIONS.contains(action.toLowerCase(Locale.ROOT));
            for (String marker : markers) {
                CustomSkipRule rule = new CustomSkipRule(pkg, "", CustomSkipRule.POPUP, "", action, marker);
                if (!rule.matchesButton(node)) continue;
                AccessibilityNodeInfo click = SplashSkipper.ruleClickTarget(node, rule);
                if (click == null || click.getWindowId() != root.getWindowId() || TimedAd.lockedControl(click)
                        || AdPanel.inCollection(root,click)) continue;
                boolean full = AdSurface.labelBelongsToButton(node,click) && frame!=null && (explicit || frame.seconds>=0)
                        && TimedAd.fullPageExit(root,click,screen,frame);
                // An exit beside its badge in a compact dialog is stronger evidence than
                // an unrelated corner control behind it. Never combine those two surfaces.
                if(explicit && inPopup(root,click,screen,rule,true)){
                    if(panelHit==null)panelHit=new PopupMatch(rule,click);
                    else if(!panelHit.target.equals(click))panelAmbiguous=true;
                }else if(full){
                    if(fullHit==null)fullHit=new PopupMatch(rule,click);
                    else if(!fullHit.target.equals(click))fullAmbiguous=true;
                }
            }
        }
        if(panelHit!=null)return panelAmbiguous?null:panelHit;
        if(fullAmbiguous||fullHit!=null)return fullAmbiguous?null:fullHit;
        AccessibilityNodeInfo panelExit=AdPanel.find(root,nodes,screen);
        if(panelExit==null)panelExit=AdExitEvidence.panelExit(root,nodes,screen);
        if(panelExit==null)return null;
        return new PopupMatch(new CustomSkipRule(pkg,"",CustomSkipRule.POPUP,"","关闭广告","广告容器"),panelExit);
    }

    private static String adExit(CharSequence raw){
        String s=label(raw);
        return AD_ACTIONS.contains(s.toLowerCase(Locale.ROOT))||SplashSkipper.skipLabel(s)?s:"";
    }

    private static boolean safeWindow(AccessibilityNodeInfo root, Rect screen, List<AccessibilityNodeInfo> nodes) {
        // A dialog can put its message outside the title/button container. On
        // a full page, keep this check local to the matching overlay instead.
        boolean dialog = standaloneModal(root, screen);
        for (AccessibilityNodeInfo node : nodes) {
            if (dialog && sensitive(label(node.getText()), label(node.getContentDescription()))) return false;
            if (node.isVisibleToUser() && SplashSkipper.unsafeWindowNode(node, false)) return false;
        }
        return true;
    }

    private static boolean sensitive(String text, String description) {
        return CustomSkipRule.sensitiveText(text) || CustomSkipRule.sensitiveText(description);
    }

    private static PopupMatch noMatch(Consumer<SkipDiagnostics.Phase> trace, SkipDiagnostics.Phase phase) {
        if (trace != null) trace.accept(phase);
        return null;
    }

    private static String label(CharSequence value) { return value == null ? "" : value.toString().trim(); }

    private static boolean inPopup(AccessibilityNodeInfo root, AccessibilityNodeInfo button, Rect screen, CustomSkipRule rule) {
        return inPopup(root, button, screen, rule, false);
    }

    private static boolean inPopup(AccessibilityNodeInfo root, AccessibilityNodeInfo button, Rect screen,
                                   CustomSkipRule rule, boolean genericAd) {
        AccessibilityNodeInfo panel = button.getParent();
        Rect viewport = new Rect();
        root.getBoundsInScreen(viewport);
        boolean embedded = screen.contains(viewport) && !compact(root, screen) && !viewport.equals(screen);
        for (int depth = 0; depth < 7 && panel != null; depth++, panel = panel.getParent()) {
            if (panel.isScrollable() || panel.getCollectionInfo() != null || panel.getCollectionItemInfo() != null) return false;
            if ((compact(panel, screen) || (embedded && !panel.equals(root) && compact(panel, viewport)))
                    && safePromptPanel(panel, rule.times == 0 ? null : button, rule, genericAd)) {
                if (rule.times == 0) return true;
                Rect bounds = new Rect(), target = new Rect();
                panel.getBoundsInScreen(bounds);
                button.getBoundsInScreen(target);
                return target.width() >= 12 && target.height() >= 12 && bounds.contains(target)
                        && target.height() < bounds.height() * .65;
            }
            if (panel.equals(root)) break;
        }
        return false;
    }

    private static boolean compact(AccessibilityNodeInfo panel, Rect screen) {
        Rect bounds = new Rect();
        panel.getBoundsInScreen(bounds);
        return !screen.isEmpty() && panel.isVisibleToUser() && bounds.width() >= screen.width() * .24
                && bounds.height() >= screen.height() * .08 && bounds.height() <= screen.height() * .65
                && bounds.contains(screen.centerX(), bounds.centerY())
                && bounds.centerY() >= screen.top + screen.height() * .25;
    }

    private static boolean standaloneModal(AccessibilityNodeInfo root, Rect screen) {
        Rect bounds = new Rect();
        root.getBoundsInScreen(bounds);
        return compact(root, screen) && bounds.left > screen.left && bounds.right < screen.right
                && bounds.top > screen.top && bounds.bottom < screen.bottom;
    }

    /** Imported exact ID pairs can also describe a small edge card outside a dialog. */
    private static boolean inFloatingAd(AccessibilityNodeInfo root, AccessibilityNodeInfo button, Rect screen, CustomSkipRule rule) {
        Rect hit = new Rect();
        button.getBoundsInScreen(hit);
        if (hit.width() < 12 || hit.height() < 12 || hit.width() > screen.width() * .25
                || hit.height() > screen.height() * .12 || !screen.contains(hit)) return false;
        AccessibilityNodeInfo panel = button.getParent();
        for (int depth = 0; depth < 4 && panel != null && !panel.equals(root); depth++, panel = panel.getParent()) {
            if (panel.isScrollable() || panel.getCollectionInfo() != null || panel.getCollectionItemInfo() != null) return false;
            Rect bounds = new Rect();
            panel.getBoundsInScreen(bounds);
            if (!panel.isVisibleToUser() || !screen.contains(bounds) || !bounds.contains(hit)
                    || bounds.width() > screen.width() * .70 || bounds.height() > screen.height() * .55
                    || hit.height() >= bounds.height() * .65) continue;
            boolean anchor = false;
            int controls = 0;
            for (AccessibilityNodeInfo node : UiDriver.walkComplete(panel)) {
                String text = label(node.getText()), desc = label(node.getContentDescription());
                if (sensitive(text, desc)) return false;
                if (!node.isVisibleToUser()) continue;
                if (node.isEditable() || node.isCheckable() || SplashSkipper.rewardAd(text) || SplashSkipper.rewardAd(desc)) return false;
                if (node.isEnabled() && node.isClickable() && ++controls > 4) return false;
                if (!node.equals(button) && rule.matchesCardAnchor(node)) anchor = true;
            }
            if (anchor) return true;
        }
        return false;
    }

    private static boolean safePromptPanel(AccessibilityNodeInfo panel, AccessibilityNodeInfo button, CustomSkipRule rule) {
        return safePromptPanel(panel, button, rule, false);
    }

    private static boolean safePromptPanel(AccessibilityNodeInfo panel, AccessibilityNodeInfo button,
                                           CustomSkipRule rule, boolean genericAd) {
        boolean hasPrompt = false;
        int controls = 0;
        for (AccessibilityNodeInfo node : UiDriver.walkComplete(panel)) {
            String text = label(node.getText()), desc = label(node.getContentDescription());
            // The title and button can become visible a frame before the message.
            if (sensitive(text, desc)) return false;
            if (!node.isVisibleToUser()) continue;
            if (node.isEditable() || node.isCheckable() || SplashSkipper.rewardAd(text)
                    || SplashSkipper.rewardAd(desc)) return false;
            if (node.isClickable() && node.isEnabled() && ++controls > 4) return false;
            if (!node.equals(button) && !node.isClickable() && node.getWindowId() == panel.getWindowId()
                    && rule.pkg.equals(String.valueOf(node.getPackageName()))
                    && (rule.matchesPrompt(node) || (genericAd && rule.context.equals(desc)))) hasPrompt = true;
        }
        return hasPrompt;
    }

    static boolean promptVisible(AccessibilityNodeInfo root, CustomSkipRule rule) {
        return promptVisible(UiDriver.walkComplete(root), rule);
    }

    static boolean promptVisible(List<AccessibilityNodeInfo> nodes, CustomSkipRule rule) {
        return nodes.isEmpty() || nodes.stream().anyMatch(node -> node.isVisibleToUser() && rule.matchesPrompt(node));
    }
}

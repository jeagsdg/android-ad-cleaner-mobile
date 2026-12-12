package app.clearscreen;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import java.util.*;

final class FilterStore {
    static final int MAX_USER_HOSTS = 500;
    static final int MAX_RECENT = 30;
    enum Match {
        NONE("未拦截"), BUILTIN("内置规则"), CUSTOM("自定义名单"),
        BOTH("内置规则和自定义名单"), SOURCE("附加域名列表"), LEGACY("旧记录，来源未知");
        final String title;
        Match(String title) { this.title = title; }
    }

    private final SharedPreferences prefs;
    FilterStore(Context context){prefs=context.getSharedPreferences("network-filter",Context.MODE_PRIVATE);}
    boolean enabled(){return AdFilterService.active != null && prefs.getBoolean("enabled",false);}
    void enabled(boolean value){prefs.edit().putBoolean("enabled",value).apply();}
    String message(){
        if (AdFilterService.active == null && prefs.getBoolean("enabled", false))
            return "过滤服务已中断，系统已接管网络，请重新开启";
        return prefs.getString("message","尚未开启");
    }
    void message(String value){prefs.edit().putString("message",value).apply();}
    long blocked(){return prefs.getLong("blocked",0);}
    long queried(){return prefs.getLong("queried",0);}
    boolean keepsDomainDetails(){return prefs.getBoolean("keep-domain-details",!prefs.getString("recent","").isEmpty());}
    void setKeepDomainDetails(boolean enabled){
        SharedPreferences.Editor update=prefs.edit().putBoolean("keep-domain-details",enabled);
        if(!enabled)update.remove("recent").remove("recent-reasons");
        update.apply();
    }

    void counters(long queried,long blocked,Collection<String> recent){
        LinkedHashMap<String, Match> entries = new LinkedHashMap<>();
        for (String host : recent) entries.put(host, Match.LEGACY);
        counters(queried, blocked, entries);
    }

    void counters(long queried, long blocked, Map<String, Match> recent) {
        SharedPreferences.Editor update=prefs.edit().putLong("queried",queried).putLong("blocked",blocked);
        // Update both arrays together. Older versions can still read the domain-only list.
        if (keepsDomainDetails()) {
            update.putString("recent", TextUtils.join("\n", recent.keySet()))
                    .putString("recent-reasons", TextUtils.join("\n", recent.values()));
        } else {
            update.remove("recent").remove("recent-reasons");
        }
        update.apply();
    }

    LinkedHashMap<String, Match> savedHistory() {
        LinkedHashMap<String, Match> entries = new LinkedHashMap<>();
        if (!keepsDomainDetails()) return entries;
        String[] hosts = prefs.getString("recent", "").split("\n");
        String[] reasons = prefs.getString("recent-reasons", "").split("\n");
        for (int i = Math.max(0, hosts.length - MAX_RECENT); i < hosts.length; i++) {
            String host = hosts[i];
            if (!host.equals(DomainRules.normalize(host))) continue;
            Match reason = Match.LEGACY;
            if (hosts.length == reasons.length && !reasons[i].isEmpty()) {
                try { reason = Match.valueOf(reasons[i]); }
                catch (IllegalArgumentException ignored) { /* Older/unknown format. */ }
            }
            entries.put(host, reason == Match.NONE ? Match.LEGACY : reason);
        }
        return entries;
    }

    private Map<String, Match> history() {
        if (!keepsDomainDetails()) return Collections.emptyMap();
        Map<String, Match> live = AdFilterService.recentSnapshot();
        return live != null ? live : savedHistory();
    }

    List<String> recent(){return new ArrayList<>(history().keySet());}
    String recentReason(String host) {
        Match reason = history().get(host);
        return reason == null ? "" : reason.title;
    }

    Match match(String host, DomainRules rules) {
        return match(host,rules,DomainList.Collection.EMPTY);
    }
    Match match(String host, DomainRules rules,DomainList.Collection extra) {
        if (allowsHost(host) || !DomainRules.canBlockHost(host)) return Match.NONE;
        boolean builtin = rules.contains(host);
        if (customHost(host)) return builtin ? Match.BOTH : Match.CUSTOM;
        if(builtin)return Match.BUILTIN;
        return extra.source(host).isEmpty()?Match.NONE:Match.SOURCE;
    }

    boolean restoreHost(String host) {
        String exact = DomainRules.normalize(host);
        if (exact == null) return false;
        allow(exact, true);
        return allowsHost(exact);
    }

    Set<String> allowed(){return new HashSet<>(prefs.getStringSet("allowed",Collections.emptySet()));}
    boolean allowsHost(String host){return prefs.getStringSet("allowed",Collections.emptySet()).contains(host);}
    void allow(String host,boolean value){Set<String> set=allowed();if(value)set.add(host);else set.remove(host);prefs.edit().putStringSet("allowed",set).apply();}
    Set<String> customHosts(){return new HashSet<>(prefs.getStringSet("custom-hosts",Collections.emptySet()));}
    boolean customHost(String host){return prefs.getStringSet("custom-hosts",Collections.emptySet()).contains(host);}
    boolean blockHost(String host,boolean removeAllow){
        if(!DomainRules.canBlockHost(host)||!host.equals(DomainRules.normalize(host)))return false;
        Set<String> hosts=customHosts();
        if(!hosts.contains(host)&&hosts.size()>=MAX_USER_HOSTS)return false;
        hosts.add(host);
        SharedPreferences.Editor update=prefs.edit().putStringSet("custom-hosts",hosts);
        if(removeAllow){Set<String> allow=allowed();allow.remove(host);update.putStringSet("allowed",allow);}
        update.apply();
        return true;
    }
    void removeCustomHost(String host){Set<String> hosts=customHosts();hosts.remove(host);prefs.edit().putStringSet("custom-hosts",hosts).apply();}
    Set<String> bypassedApps(){return new HashSet<>(prefs.getStringSet("bypassed-apps",Collections.emptySet()));}
    void setBypassedApps(Set<String> packages){prefs.edit().putStringSet("bypassed-apps",new HashSet<>(packages)).apply();}
    void clearHistory(){if(!AdFilterService.clearRecent())forgetRecent();}
    void forgetRecent() {
        // Older installations infer the preference from saved history until the toggle is set.
        prefs.edit().putBoolean("keep-domain-details", keepsDomainDetails()).remove("recent")
                .remove("recent-reasons").apply();
    }
}

package app.clearscreen;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.JsonReader;
import android.util.JsonToken;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Public, unsigned contributions. Only an explicit confirm() writes runnable rules.
 * The signed RulePacks feed, user files and this catalog never share a source key.
 */
final class CommunityCatalog {
    static final String ASSET = "community-v1.json";
    static final String PATH = "0-update/" + ASSET;
    static final int LIMIT = 256 * 1024;
    static final long DAY = 86_400_000L;
    private static final String REMOTE = "社区投稿 · ";
    private static final String LOCAL = "本地目录 · ";
    private static final String CACHE = "community-catalog-v1";
    private static final String TRUST = "未签名社区投稿";
    private static java.lang.ref.WeakReference<Context> owner=new java.lang.ref.WeakReference<>(null);
    private static CommunityCatalog bundled, cached;
    private static String cachedHash;
    final int version;
    final String origin;
    final long fetchedAt;
    final List<Item> entries;
    private final Map<String,Item> byId;

    static final class Item {
        final String id, name, author, description, pkg, mode, json, key;
        final int version, issue;
        final boolean canSubscribe;
        private final boolean local;
        private final String digest, firstKey;
        private final int steps;

        private Item(JSONObject row, String localId) throws JSONException {
            fields(row, "id|version|name|author|description|issue|rule");
            id = text(row, "id", 64, true);
            require(id.matches("[A-Za-z0-9][A-Za-z0-9._-]*"), "投稿编号无效");
            version = number(row, "version");
            issue = row.has("issue") ? number(row, "issue") : 0;
            name = text(row, "name", 80, true);
            author = text(row, "author", 60, false);
            description = text(row, "description", 400, false);
            JSONObject document = row.getJSONObject("rule");
            JSONArray rows = document.getJSONArray("rules");
            require(rows.length() <= CustomSkipRule.MAX_SEQUENCE_STEPS, "投稿步骤过多");
            for (int i = 0; i < rows.length(); i++)
                require(!rows.getJSONObject(i).optBoolean("paused"), "投稿不能含有已暂停的步骤");
            json = CommunityExchange.validate(document.toString());
            List<CustomSkipRule> rules = CustomSkipRule.parse(json);
            CustomSkipRule first = rules.get(0);
            firstKey = CommunityRules.key(first);
            steps = rules.size();
            pkg = first.pkg;
            mode = first.mode;
            digest = hash(json);
            local = localId != null;
            key = (local ? LOCAL + localId + " · " : REMOTE) + id;
            canSubscribe = !local && CommunityCatalogTransport.AVAILABLE;
        }

        Uri issueUri() {
            Uri.Builder builder = ReleaseUpdates.repositoryUri().buildUpon().appendPath("issues");
            if (issue > 0) builder.appendPath(Integer.toString(issue));
            return builder.build();
        }

        private boolean same(Item other) {
            return other != null && version == other.version && key.equals(other.key)
                    && digest.equals(other.digest) && issue == other.issue && name.equals(other.name)
                    && author.equals(other.author) && description.equals(other.description);
        }
    }

    private CommunityCatalog(int version, String origin, long fetchedAt, List<Item> rows) {
        this.version = version;
        this.origin = origin;
        this.fetchedAt = fetchedAt;
        this.entries = Collections.unmodifiableList(rows);
        byId = new HashMap<>();
        for (Item item : rows) require(byId.put(item.id, item) == null, "投稿编号重复");
    }

    /** Without a stable document identity, unrelated files cannot replace each other. */
    static CommunityCatalog parse(String json) { return parse(json, null); }

    static CommunityCatalog parse(String json, String fileIdentity) {
        checkSize(json);
        String id = hash(fileIdentity == null || fileIdentity.isEmpty() ? json : fileIdentity).substring(0,24);
        return decode(json, "本地文件", 0, id);
    }

    static CommunityCatalog readFile(InputStream input, String fileIdentity) throws IOException {
        return parse(read(input),fileIdentity);
    }

    private static String read(InputStream input) throws IOException {
        if (input == null) throw new IOException("无法读取目录文件");
        try (InputStream stream = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] block = new byte[8192];
            for (int n; (n = stream.read(block)) != -1;) {
                if (out.size() + n > LIMIT) throw new IOException("社区目录超过 256 KiB");
                out.write(block,0,n);
            }
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(out.toByteArray())).toString();
        }
    }

    private static void checkSize(String raw) {
        require(raw != null && raw.length() <= LIMIT && raw.getBytes(StandardCharsets.UTF_8).length <= LIMIT,
                "请提供不超过 256 KiB 的社区目录");
    }

    private static CommunityCatalog decode(String raw, String origin, long at, String localId) {
        checkSize(raw);
        try (JsonReader reader = new JsonReader(new StringReader(raw))) {
            Object value = readValue(reader,0);
            require(value instanceof JSONObject && reader.peek() == JsonToken.END_DOCUMENT, "需要一份完整的社区目录");
            JSONObject doc = (JSONObject)value;
            fields(doc, "schema|version|entries");
            require(number(doc,"schema") == 1, "目录格式不受支持");
            JSONArray list = doc.getJSONArray("entries");
            require(list.length() <= 256, "投稿目录最多包含 256 项");
            List<Item> rows = new ArrayList<>();
            for (int i = 0; i < list.length(); i++) rows.add(new Item(list.getJSONObject(i),localId));
            return new CommunityCatalog(number(doc,"version"),origin,at,rows);
        } catch (IOException | JSONException | IllegalStateException invalid) {
            throw new IllegalArgumentException("社区目录损坏或缺少必要字段", invalid);
        }
    }

    // Strict JSON for the catalog. The existing JSON5/GKD import path remains independent.
    private static Object readValue(JsonReader in, int depth) throws IOException, JSONException {
        require(depth < 24, "目录层级过深");
        switch (in.peek()) {
            case BEGIN_OBJECT:
                in.beginObject();
                JSONObject object = new JSONObject();
                while (in.hasNext()) {
                    String field = in.nextName();
                    require(!object.has(field), "目录含重复字段");
                    object.put(field,readValue(in,depth+1));
                }
                in.endObject();
                return object;
            case BEGIN_ARRAY:
                in.beginArray();
                JSONArray array = new JSONArray();
                while (in.hasNext()) array.put(readValue(in,depth+1));
                in.endArray();
                return array;
            case NUMBER:
                String number = in.nextString();
                require(number.matches("-?(0|[1-9][0-9]{0,9})"), "目录数值须为整数");
                return Integer.valueOf(number);
            case BOOLEAN: return in.nextBoolean();
            case STRING: return in.nextString();
            default: throw new IllegalArgumentException("目录字段格式无效");
        }
    }

    private static void fields(JSONObject obj, String allowed) {
        for (Iterator<String> it = obj.keys(); it.hasNext();)
            require(it.next().matches(allowed), "社区目录含不支持的字段");
    }

    private static int number(JSONObject obj, String key) {
        require(obj.opt(key) instanceof Integer && obj.optInt(key) > 0, "目录版本或编号无效");
        return obj.optInt(key);
    }

    private static String text(JSONObject obj, String key, int max, boolean required) {
        if (!required && !obj.has(key)) return "";
        require(obj.opt(key) instanceof String, "目录文字格式无效");
        String value = obj.optString(key).trim();
        require((!required || !value.isEmpty()) && value.length() <= max
                && value.chars().noneMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT),
                "目录文字过长或含不可见字符");
        return value;
    }

    private static void require(boolean valid, String reason) {
        if (!valid) throw new IllegalArgumentException(reason);
    }

    private static String hash(String text) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder();
            for (byte b : bytes) out.append(Character.forDigit(b >> 4 & 15,16)).append(Character.forDigit(b & 15,16));
            return out.toString();
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static SharedPreferences cache(Context c) { return c.getSharedPreferences(CACHE,0); }

    /** Never initiates I/O outside the app. A damaged cache falls back to the shipped catalog. */
    static synchronized CommunityCatalog current(Context c) {
        Context app = c.getApplicationContext();
        if (owner.get() != app || bundled == null) {
            owner = new java.lang.ref.WeakReference<>(app);
            bundled = null;
            cached = null;
            cachedHash = null;
            try {
                bundled = decode(read(app.getAssets().open(ASSET)), "内置社区目录",0,null);
            } catch (FileNotFoundException absent) {
                bundled = new CommunityCatalog(0,"内置社区目录",0,Collections.emptyList());
            } catch (IOException | IllegalArgumentException broken) {
                throw new IllegalStateException("无法读取内置社区目录",broken);
            }
        }
        SharedPreferences prefs = cache(c);
        String raw = prefs.getString("raw","");
        if (raw.isEmpty()) return bundled;
        String digest = prefs.getString("hash","");
        if (!hash(raw).equals(digest)) return bundled;
        if (cached != null && digest.equals(cachedHash)) return cached;
        try {
            CommunityCatalog saved = decode(raw,"社区目录缓存",prefs.getLong("fetched",0),null);
            saved.checkAgainst(bundled);
            cached = saved;
            cachedHash = digest;
            return saved;
        } catch (IllegalArgumentException broken) { return bundled; }
    }

    private void checkAgainst(CommunityCatalog old) {
        require(version >= old.version, "社区目录版本过旧");
        if (version == old.version) {
            require(entries.size() == old.entries.size(), "同版目录内容不同");
            for (int i = 0; i < entries.size(); i++)
                require(entries.get(i).same(old.entries.get(i)), "同版目录内容不同");
        }
        for (Item row : entries) {
            Item before = old.byId.get(row.id);
            if (before == null) continue;
            require(before.pkg.equals(row.pkg) && before.mode.equals(row.mode), "投稿适用范围已变化");
            require(row.version > before.version || row.same(before), "投稿版本过旧或同版内容不同");
        }
    }

    static CommunityCatalog refresh(Context c) throws IOException {
        return CommunityCatalogTransport.fetch(c.getApplicationContext());
    }

    /** Invoked after a bounded download. Raw bytes, checksum and time commit together. */
    static synchronized CommunityCatalog accept(Context c, String raw) throws IOException {
        long now = System.currentTimeMillis();
        CommunityCatalog incoming;
        try {
            incoming = decode(raw,"社区目录缓存",now,null);
            incoming.checkAgainst(current(c));
            incoming.checkAgainst(bundled);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("社区目录未通过核对，已保留原目录",invalid);
        }
        String digest = hash(raw);
        SharedPreferences prefs = cache(c);
        String oldRaw = prefs.getString("raw",""), oldHash = prefs.getString("hash","");
        long oldTime = prefs.getLong("fetched",0);
        if (!prefs.edit().putString("raw",raw).putString("hash",digest).putLong("fetched",now).commit()) {
            // SharedPreferences can update its memory image even when the disk write fails.
            prefs.edit().putString("raw",oldRaw).putString("hash",oldHash).putLong("fetched",oldTime).apply();
            throw new IOException("无法保存社区目录");
        }
        cached = incoming;
        cachedHash = digest;
        return incoming;
    }

    static final class Preview {
        final Item item;
        final String key, json, description;
        final int installedVersion, previousVersion;
        final boolean installed, enabled, subscribed, canApply, canRollback;
        private final String before;

        private Preview(Item item, JSONObject saved, List<CustomSkipRule> local) {
            this.item = item;
            key = item.key;
            json = item.json;
            installed = saved != null;
            before = installed ? saved.toString() : "";
            installedVersion = installed ? saved.optInt("version") : 0;
            enabled = installed && saved.optBoolean("enabled");
            subscribed = installed && saved.optBoolean("checkUpdates");
            JSONObject backup = installed ? saved.optJSONObject("previous") : null;
            previousVersion = backup == null ? 0 : backup.optInt("version");
            canRollback = previousVersion > 0 && previousVersion < installedVersion && belongs(backup,item);
            int highest = installed ? Math.max(installedVersion,saved.optInt("catalogMax")) : 0;
            canApply = !installed || belongs(saved,item) && item.version > highest;
            String status;
            if (!installed) status = "安装版本 " + item.version;
            else if (!belongs(saved,item)) status = "投稿来源或范围不符，保留原规则";
            else if (canApply) status = "版本 " + installedVersion + " → " + item.version;
            else if (item.version < installedVersion) status = "本机版本较新，保留现有规则";
            else if (item.version > installedVersion) status = "已回退，等待后续新版本";
            else if (!item.digest.equals(saved.optString("catalogHash"))) status = "同版本内容不同，保留原规则";
            else status = "已安装版本 " + installedVersion;
            StringBuilder summary = new StringBuilder(TRUST).append("\n").append(status)
                    .append("\n").append(item.pkg).append(" · ")
                    .append(CustomSkipRule.SPLASH.equals(item.mode) ? "开屏" : "弹窗");
            if (item.steps > 1) summary.append(" · ").append(item.steps).append(" 步");
            for (CustomSkipRule r : local) {
                if (!item.pkg.equals(r.pkg)) continue;
                if ((r.sequenceIndex >= 0 && item.steps > 1)
                        || CommunityRules.key(r).equals(item.firstKey)) {
                    summary.append("\n本地同类规则优先，暂停选择也会保留。");
                    break;
                }
            }
            description = summary.toString();
        }
    }

    private static boolean belongs(JSONObject row, Item item) {
        return item.key.equals(row.optString("catalogKey")) && item.pkg.equals(row.optString("catalogPackage"))
                && item.mode.equals(row.optString("catalogMode"))
                && hash(row.optString("rules")).equals(row.optString("catalogHash"));
    }

    static Preview preview(Context c, Item item) {
        return new Preview(item, CommunityRules.all(c).optJSONObject(item.key),new Store(c).customSkipRules());
    }

    List<Preview> previews(Context c) {
        JSONObject sources = CommunityRules.all(c);
        List<CustomSkipRule> local = new Store(c).customSkipRules();
        List<Preview> previews = new ArrayList<>();
        for (Item item : entries) previews.add(new Preview(item,sources.optJSONObject(item.key),local));
        return Collections.unmodifiableList(previews);
    }

    List<Item> pending(Context c) {
        List<Item> waiting = new ArrayList<>();
        for (Preview row : previews(c))
            if (row.installed && row.enabled && row.subscribed && row.canApply) waiting.add(row.item);
        return Collections.unmodifiableList(waiting);
    }

    private enum Action { CONFIRM, ENABLE, FOLLOW, RESTORE, REMOVE }

    static boolean confirm(Context c, Preview preview, boolean subscribe) {
        return change(c,preview,Action.CONFIRM,subscribe);
    }
    static boolean setEnabled(Context c, Preview preview, boolean enabled) {
        return change(c,preview,Action.ENABLE,enabled);
    }
    static boolean setSubscribed(Context c, Preview preview, boolean subscribe) {
        return change(c,preview,Action.FOLLOW,subscribe);
    }
    static boolean rollback(Context c, Preview preview) {
        return change(c,preview,Action.RESTORE,false);
    }
    static boolean remove(Context c, Preview preview) {
        return change(c,preview,Action.REMOVE,false);
    }

    private static synchronized boolean change(Context c, Preview p, Action action, boolean value) {
        if (p == null) return false;
        Item item = p.item;
        synchronized (CommunityRules.class) {
            JSONObject sources = CommunityRules.all(c);
            JSONObject row = sources.optJSONObject(p.key);
            if (row == null ? sources.has(p.key) || p.installed : !row.toString().equals(p.before)) return false;
            if (row != null && !belongs(row,item)) return false;
            if (action != Action.CONFIRM && row == null) return false;
            try {
                switch (action) {
                    case CONFIRM:
                        if (!p.canApply || value && !item.canSubscribe && !p.subscribed) return false;
                        if (!item.local && !item.same(current(c).byId.get(item.id))) return false;
                        CommunityRules.Preview parsed = CommunityRules.parse(item.json);
                        parsed.name = item.name;
                        parsed.version = item.version;
                        JSONObject next = CommunityRules.update(row,CommunityRules.stage(parsed,true));
                        if (!next.getString("rules").equals(item.json))
                            throw new IllegalStateException("规则与预览不一致，请重新查看");
                        next.put("catalogKey",item.key).put("catalogPackage",item.pkg)
                                .put("catalogMode",item.mode).put("catalogHash",item.digest)
                                .put("catalogMax",item.version).put("checkUpdates",value);
                        if (row != null) {
                            // Even a metadata-only version can be rolled back. Keep one predecessor.
                            JSONObject prior = new JSONObject(row.toString());
                            prior.remove("previous");
                            next.put("previous",prior);
                            if (disabledStep(row)) next.put("enabled",false);
                        }
                        sources.put(item.key,next);
                        break;
                    case ENABLE: row.put("enabled",value); break;
                    case FOLLOW:
                        if (value && !item.canSubscribe) return false;
                        row.put("checkUpdates",value);
                        break;
                    case RESTORE:
                        if (!p.canRollback) return false;
                        JSONObject restored = CommunityRules.restore(row);
                        if (!belongs(restored,item)) return false;
                        sources.put(item.key,restored);
                        break;
                    case REMOVE: sources.remove(p.key); break;
                }
                CommunityRules.save(c,sources);
                return true;
            } catch (JSONException invalid) { throw new IllegalStateException("投稿记录损坏，未应用",invalid); }
        }
    }

    private static boolean disabledStep(JSONObject saved) {
        java.util.Set<String> disabled = CommunityRules.disabled(saved);
        if (disabled.isEmpty()) return false;
        for (CustomSkipRule r : CustomSkipRule.subscriptionRules(saved.optString("rules")))
            if (disabled.contains(CommunityRules.key(r))) return true;
        return false;
    }

    /** Only opt-in subscriptions cause a public catalog check. No installation on this path. */
    static boolean checkDue(Context c, long now) {
        if (!CommunityCatalogTransport.AVAILABLE) return false;
        JSONObject sources = CommunityRules.all(c);
        for (Iterator<String> it = sources.keys(); it.hasNext();) {
            String key = it.next();
            JSONObject row = sources.optJSONObject(key);
            if (!key.startsWith(REMOTE) || row == null || !key.equals(row.optString("catalogKey"))
                    || !row.optBoolean("enabled") || !row.optBoolean("checkUpdates")) continue;
            SharedPreferences prefs = cache(c);
            long last = Math.max(prefs.getLong("checked",0),prefs.getLong("fetched",0));
            return last <= 0 || now < last || now - last >= DAY;
        }
        return false;
    }

    static boolean checkSubscriptions(Context c) {
        long now = System.currentTimeMillis();
        if (!checkDue(c,now)) return false;
        cache(c).edit().putLong("checked",now).apply();
        try { refresh(c); return true; }
        catch (IOException | IllegalStateException ignored) { return false; }
    }

    /** Only fixed titles are put in the URL. The user chooses whether to paste any preview. */
    static Uri issueDraft(String title) {
        String topic = "社区规则反馈";
        if (title != null) {
            if (title.contains("投稿") || title.contains("分享")) topic = "社区规则投稿";
            else if (title.contains("误触") || title.contains("误点")) topic = "规则误触";
            else if (title.contains("失效") || title.contains("漏跳")) topic = "规则失效";
        }
        return ReleaseUpdates.repositoryUri().buildUpon().appendPath("issues").appendPath("new")
                .appendQueryParameter("title",topic).build();
    }
}

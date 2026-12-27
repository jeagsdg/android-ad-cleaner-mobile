package app.clearscreen;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.SystemClock;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/** Extra user sources only. Text is opaque. Parsing and applying a policy belong to the caller. */
final class DnsSources {
    static final int MAX_BYTES = 4 * 1024 * 1024;
    static final int MAX_TOTAL_BYTES = 12 * 1024 * 1024;
    static final int MAX_STORED_BYTES = 2 * MAX_TOTAL_BYTES;
    private static final int CHUNK = 64 * 1024;
    private static final Object LOCK = new Object();
    private static final AtomicLong REVISION = new AtomicLong();
    private final Context app;

    DnsSources(Context context) { app = context.getApplicationContext(); }

    /** Process-local invalidation only. Load once on service start even if the counter is zero. */
    long revision() { return REVISION.get(); }

    static final class Source {
        final String id, name, url, sha256;
        final boolean enabled, remote, canRollback;
        final int version, previousVersion, bytes;
        final long updatedAt;
        private final String token;
        private final int serial;

        private Source(Cursor row) {
            id = row.getString(0);
            token = row.getString(1);
            name = row.getString(2);
            url = row.isNull(3) ? "" : row.getString(3);
            enabled = row.getInt(4) != 0;
            version = row.getInt(5);
            previousVersion = row.getInt(6);
            serial = row.getInt(7);
            bytes = row.getInt(8);
            sha256 = row.getString(9);
            updatedAt = row.getLong(10);
            remote = !url.isEmpty();
            canRollback = previousVersion > 0;
        }
    }

    static final class Preview {
        final Source previous;
        final String raw, name, url, sha256;
        final int bytes;
        final boolean changed;

        private Preview(Source old, String name, String url, String raw) throws IOException {
            if (raw == null || raw.isEmpty()) throw new IOException("来源文本为空");
            if (raw.length() > MAX_BYTES) throw oversized();
            if (raw.indexOf('\0') >= 0 || !StandardCharsets.UTF_8.newEncoder().canEncode(raw))
                throw new IOException("需要 UTF-8 文本文件");
            byte[] data = raw.getBytes(StandardCharsets.UTF_8);
            if (data.length > MAX_BYTES) throw oversized();
            previous = old;
            this.name = name;
            this.url = url;
            this.raw = raw;
            bytes = data.length;
            sha256 = hash(data);
            changed = old == null || !sha256.equals(old.sha256);
        }
    }

    private static IOException oversized() { return new IOException("单个来源最多 4 MiB"); }

    private static String hash(byte[] data) {
        try {
            StringBuilder out = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(data))
                out.append(Character.forDigit((b >>> 4) & 15,16)).append(Character.forDigit(b & 15,16));
            return out.toString();
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static String decode(byte[] data) throws IOException {
        try { return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString(); }
        catch (CharacterCodingException invalid) { throw new IOException("需要 UTF-8 文本文件"); }
    }

    static String read(InputStream in, long expected, long deadline) throws IOException {
        if (in == null) throw new IOException("无法读取来源");
        if (expected > MAX_BYTES) throw oversized();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] block = new byte[8192];
        for (;;) {
            if (Thread.currentThread().isInterrupted() || SystemClock.elapsedRealtime() >= deadline)
                throw new IOException("来源读取已取消或超时");
            int n = in.read(block,0,Math.min(MAX_BYTES - out.size()+1,block.length));
            if (n == -1) break;
            if (n == 0) throw new IOException("来源读取中断");
            if (out.size()+n > MAX_BYTES) throw oversized();
            out.write(block,0,n);
        }
        if (expected >= 0 && expected != out.size()) throw new IOException("文件未读取完整");
        return decode(out.toByteArray());
    }

    private static String name(String value) throws IOException {
        String label = value == null ? "" : value.trim();
        if (label.isEmpty() || label.length() > 100 || label.chars().anyMatch(
                c -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT))
            throw new IOException("请填写 1 至 100 个字符的来源名称");
        return label;
    }

    static String https(String value) throws IOException {
        if (value != null && value.length() <= 2048) {
            try {
                URI uri = new URI(value.trim());
                if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                        && uri.getRawUserInfo() == null && uri.getRawFragment() == null
                        && uri.getPort() != 0 && uri.getPort() <= 65535 && uri.toASCIIString().length() <= 2048)
                    return uri.toASCIIString();
            } catch (URISyntaxException ignored) { /* Never echo an address or query token. */ }
        }
        throw new IOException("请输入不含账号、密码或片段的 HTTPS 地址");
    }

    private Source find(String label, String address) throws IOException {
        for (Source s : list()) {
            if (s.name.equalsIgnoreCase(label)) {
                if (s.url.equals(address)) return s;
                throw new IOException("来源名称已使用，请换一个名称");
            }
            if (s.remote && s.url.equals(address)) throw new IOException("该地址已添加，请从原来源更新");
        }
        return null;
    }

    Preview previewText(String label, String text) throws IOException {
        label = name(label);
        Source old = find(label,"");
        return new Preview(old,old == null ? label : old.name,"",text);
    }

    Preview previewFile(String label, InputStream in) throws IOException {
        try (InputStream input = in) {
            label = name(label);
            Source old = find(label,"");
            return new Preview(old,old == null ? label : old.name,"",read(input,-1,Long.MAX_VALUE));
        }
    }

    Preview previewFile(Source old, InputStream in) throws IOException {
        try (InputStream input = in) {
            if (old == null || old.remote) throw new IOException("请选择已保存的文件来源");
            return new Preview(old,old.name,"",read(input,-1,Long.MAX_VALUE));
        }
    }

    Preview previewHttps(String label, String url) throws IOException {
        label = name(label);
        String address = https(url);
        Source old = find(label,address);
        return new Preview(old,old == null ? label : old.name,address,DnsSourceTransport.fetch(address));
    }

    Preview refresh(Source old) throws IOException {
        if (old == null || !old.remote) throw new IOException("本地来源需要重新选择文件");
        access(db -> { requireCurrent(db,old); return null; });
        return new Preview(old,old.name,old.url,DnsSourceTransport.fetch(https(old.url)));
    }

    List<Source> list() throws IOException {
        return access(db -> Collections.unmodifiableList(sources(db)));
    }

    String raw(Source row) throws IOException {
        return access(db -> { requireCurrent(db,row); return body(db,row.id,row.version); });
    }

    String previousRaw(Source row) throws IOException {
        if (row == null || !row.canRollback) throw new IOException("没有可恢复的上一版");
        return access(db -> { requireCurrent(db,row); return body(db,row.id,row.previousVersion); });
    }

    /** All texts belong to the same committed revision, in installation order. */
    Map<String,String> enabledTexts() throws IOException {
        return enabledTexts(null);
    }

    /** A damaged source must not prevent another source from being paused or removed. */
    Map<String,String> enabledTexts(List<String> unavailable) throws IOException {
        return access(db -> {
            Map<String,String> texts = new LinkedHashMap<>();
            for (Source row : sources(db)) if (row.enabled) {
                try { texts.put(row.name,body(db,row.id,row.version)); }
                catch (IOException damaged) {
                    if (unavailable == null) throw damaged;
                    unavailable.add(row.name);
                }
            }
            return Collections.unmodifiableMap(texts);
        });
    }

    boolean confirm(Preview preview, boolean enabled) throws IOException {
        if (preview == null) return false;
        if (!preview.changed) return setEnabled(preview.previous,enabled);
        byte[] data = preview.raw.getBytes(StandardCharsets.UTF_8);
        return mutate(db -> {
            Source old = preview.previous;
            if (old != null && !current(db,old)) return false;
            if (old == null) {
                for (Source row : sources(db))
                    if (row.name.equalsIgnoreCase(preview.name) || row.remote && row.url.equals(preview.url)) return false;
            }
            String id = old == null ? token() : old.id;
            int version = old == null ? 1 : old.serial+1;
            if (version <= 0) throw new IOException("来源版本超出范围");
            if (old == null) {
                db.execSQL("INSERT INTO sources VALUES(?,?,?,?,?,?,0,?)",
                        new Object[]{id,token(),preview.name,preview.url.isEmpty()?null:preview.url,enabled?1:0,version,version});
            } else {
                dropVersion(db,id,old.previousVersion);
                db.execSQL("UPDATE sources SET token=?,enabled=?,previous_v=current_v,current_v=?,serial=? WHERE id=?",
                        new Object[]{token(),enabled?1:0,version,version,id});
            }
            db.execSQL("INSERT INTO versions VALUES(?,?,?,?,?)",
                    new Object[]{id,version,data.length,preview.sha256,System.currentTimeMillis()});
            checkBudget(db);
            // Keep each CursorWindow read well below device-specific limits.
            for (int at=0; at<data.length; at+=CHUNK)
                db.execSQL("INSERT INTO parts VALUES(?,?,?,?)",
                        new Object[]{id,version,at/CHUNK,Arrays.copyOfRange(data,at,Math.min(data.length,at+CHUNK))});
            return true;
        });
    }

    boolean setEnabled(Source row, boolean enabled) throws IOException {
        if (row == null) return false;
        if (row.enabled == enabled) return access(db -> current(db,row));
        return mutate(db -> {
            if (!current(db,row)) return false;
            db.execSQL("UPDATE sources SET enabled=?,token=? WHERE id=?",new Object[]{enabled?1:0,token(),row.id});
            return true;
        });
    }

    boolean rollback(Source row) throws IOException {
        if (row == null || !row.canRollback) return false;
        return mutate(db -> {
            if (!current(db,row)) return false;
            body(db,row.id,row.previousVersion); // Verify the fallback before discarding anything.
            db.execSQL("UPDATE sources SET current_v=previous_v,previous_v=0,token=? WHERE id=?",
                    new Object[]{token(),row.id});
            checkBudget(db);
            dropVersion(db,row.id,row.version);
            return true;
        });
    }

    boolean remove(Source row) throws IOException {
        return row != null && mutate(db -> db.delete("sources","id=? AND token=?",new String[]{row.id,row.token}) == 1);
    }

    private static String token() { return UUID.randomUUID().toString(); }

    private static boolean current(SQLiteDatabase db, Source row) {
        if (row == null) return false;
        try (Cursor check = db.rawQuery("SELECT 1 FROM sources WHERE id=? AND token=?",
                new String[]{row.id,row.token})) { return check.moveToFirst(); }
    }

    private static void requireCurrent(SQLiteDatabase db, Source row) throws IOException {
        if (!current(db,row)) throw new IOException("来源已变更，请重新查看");
    }

    private static void dropVersion(SQLiteDatabase db, String id, int version) {
        if (version > 0)
            db.delete("versions","source=? AND version=?",new String[]{id,Integer.toString(version)});
    }

    private static List<Source> sources(SQLiteDatabase db) throws IOException {
        List<Source> rows = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT s.id,s.token,s.name,s.url,s.enabled,s.current_v,s.previous_v,s.serial,"
                + "v.bytes,v.hash,v.imported FROM sources s LEFT JOIN versions v"
                + " ON s.id=v.source AND v.version=s.current_v ORDER BY s.rowid",null)) {
            while (c.moveToNext()) {
                if (c.isNull(8)) throw new IOException("来源版本记录缺失");
                rows.add(new Source(c));
            }
        }
        return rows;
    }

    private static void checkBudget(SQLiteDatabase db) throws IOException {
        try (Cursor c = db.rawQuery("SELECT SUM(CASE WHEN s.current_v=v.version THEN v.bytes ELSE 0 END),SUM(v.bytes)"
                + " FROM sources s JOIN versions v ON v.source=s.id",null)) {
            if (!c.moveToFirst() || c.getLong(0) > MAX_TOTAL_BYTES)
                throw new IOException("当前来源文本合计不能超过 12 MiB");
            if (c.getLong(1) > MAX_STORED_BYTES)
                throw new IOException("含回滚版本的来源文本合计不能超过 24 MiB");
        }
    }

    private static String body(SQLiteDatabase db, String id, int version) throws IOException {
        String[] args = {id,Integer.toString(version)};
        byte[] data;
        String expected;
        try (Cursor c = db.rawQuery("SELECT bytes,hash FROM versions WHERE source=? AND version=?",args)) {
            if (!c.moveToFirst() || c.getLong(0) <= 0 || c.getLong(0) > MAX_BYTES) throw new IOException("来源版本不可读");
            data = new byte[c.getInt(0)];
            expected = c.getString(1);
        }
        int count = 0;
        try (Cursor c = db.rawQuery("SELECT body FROM parts WHERE source=? AND version=? ORDER BY part",args)) {
            while (c.moveToNext()) {
                byte[] block = c.getBlob(0);
                if (block.length > data.length-count) throw new IOException("来源内容长度不符");
                System.arraycopy(block,0,data,count,block.length);
                count+=block.length;
            }
        }
        if (count != data.length || !hash(data).equals(expected)) throw new IOException("来源内容校验失败，未修改已保存版本");
        return decode(data);
    }

    private interface Operation<T> { T run(SQLiteDatabase database) throws IOException; }

    private <T> T access(Operation<T> action) throws IOException {
        synchronized (LOCK) {
            try (Database helper = new Database(app)) { return action.run(helper.getWritableDatabase()); }
            catch (SQLiteException failure) { throw new IOException("无法读写本机来源，请检查设备存储空间"); }
        }
    }

    private boolean mutate(Operation<Boolean> action) throws IOException {
        return access(db -> {
            db.beginTransaction();
            try {
                if (!action.run(db)) return false;
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
            REVISION.incrementAndGet();
            return true;
        });
    }

    private static final class Database extends SQLiteOpenHelper {
        Database(Context app) {
            super(app,new java.io.File(app.getNoBackupFilesDir(),"user-dns-sources-v1.db").getAbsolutePath(),null,1,
                    db -> { throw new SQLiteException("来源文件损坏"); });
        }
        @Override public void onConfigure(SQLiteDatabase db) { db.setForeignKeyConstraintsEnabled(true); }
        @Override public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE sources(id TEXT PRIMARY KEY,token TEXT NOT NULL,name TEXT UNIQUE COLLATE NOCASE,"
                    + "url TEXT UNIQUE,enabled INTEGER,current_v INTEGER,previous_v INTEGER,serial INTEGER)");
            db.execSQL("CREATE TABLE versions(source TEXT REFERENCES sources(id) ON DELETE CASCADE,version INTEGER,"
                    + "bytes INTEGER,hash TEXT,imported INTEGER,PRIMARY KEY(source,version))");
            db.execSQL("CREATE TABLE parts(source TEXT,version INTEGER,part INTEGER,body BLOB NOT NULL,"
                    + "PRIMARY KEY(source,version,part),FOREIGN KEY(source,version) REFERENCES versions(source,version) ON DELETE CASCADE)");
        }
        @Override public void onUpgrade(SQLiteDatabase db,int oldVersion,int newVersion) {
            throw new SQLiteException("未知来源文件版本");
        }
    }
}

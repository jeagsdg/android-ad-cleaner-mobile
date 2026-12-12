package app.clearscreen;

import android.content.Context;
import java.io.IOException;

/** Fixed, anonymous public paths only. No package names, account, device or subscription IDs. */
final class CommunityCatalogTransport {
    static final boolean AVAILABLE = true;
    private CommunityCatalogTransport() {}

    static CommunityCatalog fetch(Context context) throws IOException {
        IOException failure = new IOException("社区目录更新失败，已保留本机目录");
        for (int mirror = 0; mirror < 3; mirror++) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("目录更新已取消");
            try {
                byte[] bytes = mirror == 2
                        ? GithubReleaseFiles.readArchiveEntry(CommunityCatalog.PATH,CommunityCatalog.LIMIT)
                        : GithubReleaseFiles.readDirect(CommunityCatalog.PATH,mirror == 0,CommunityCatalog.LIMIT);
                return CommunityCatalog.accept(context,GithubReleaseFiles.decodeUtf8(bytes));
            } catch (IOException invalid) { failure.addSuppressed(invalid); }
        }
        throw failure;
    }
}

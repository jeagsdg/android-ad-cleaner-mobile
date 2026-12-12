package app.clearscreen;

import android.content.Context;
import java.io.IOException;

final class CommunityCatalogTransport {
    static final boolean AVAILABLE = false;
    private CommunityCatalogTransport() {}

    static CommunityCatalog fetch(Context context) throws IOException {
        throw new IOException("纯离线版请从文件导入社区目录");
    }
}

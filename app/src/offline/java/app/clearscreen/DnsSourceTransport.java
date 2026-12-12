package app.clearscreen;

import java.io.IOException;

final class DnsSourceTransport {
    private DnsSourceTransport() {}

    static String fetch(String address) throws IOException {
        throw new IOException("纯离线版仅支持本地文件");
    }
}

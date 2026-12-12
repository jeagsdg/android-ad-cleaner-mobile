package app.clearscreen;

import android.os.SystemClock;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import javax.net.ssl.HttpsURLConnection;

/** A single explicit request. No polling, redirects to HTTP or automatic retries. */
final class DnsSourceTransport {
    private DnsSourceTransport() {}

    interface Opener { HttpsURLConnection open(URL url) throws IOException; }

    static String fetch(String address) throws IOException {
        return fetch(address, url -> (HttpsURLConnection)url.openConnection());
    }

    static String fetch(String address, Opener opener) throws IOException {
        String next = DnsSources.https(address);
        long deadline = SystemClock.elapsedRealtime()+20_000;
        for (int hop=0; hop<5; hop++) {
            HttpsURLConnection request = null;
            try {
                URL url = new URL(next);
                request = opener.open(url);
                request.setUseCaches(false);
                request.setInstanceFollowRedirects(false);
                request.setRequestProperty("Accept-Encoding","identity");
                request.setConnectTimeout(remaining(deadline,6000));
                request.setReadTimeout(remaining(deadline,8000));
                int status = request.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = request.getHeaderField("Location");
                    if (location == null) throw new IOException("缺少跳转地址");
                    next = DnsSources.https(new URL(url,location).toExternalForm());
                    continue;
                }
                if (status != 200) throw new IOException("来源未返回完整文件");
                String encoding = request.getContentEncoding();
                if (encoding != null && !encoding.equalsIgnoreCase("identity"))
                    throw new IOException("需要未压缩的文本来源");
                long length = request.getContentLengthLong();
                if (length > DnsSources.MAX_BYTES) throw new IOException("来源过大");
                remaining(deadline,8000);
                try (InputStream input = request.getInputStream()) {
                    return DnsSources.read(input,length,deadline);
                }
            } catch (IOException | IllegalArgumentException | SecurityException failure) {
                // Provider exceptions may contain the full URL, including a private query string.
                throw new IOException("无法获取完整的 HTTPS 文本，请检查地址、网络和文件大小（最多 4 MiB）");
            } finally {
                if (request != null) request.disconnect();
            }
        }
        throw new IOException("来源跳转次数过多");
    }

    private static int remaining(long deadline, int cap) throws IOException {
        long ms=deadline-SystemClock.elapsedRealtime();
        if (ms<=0 || Thread.currentThread().isInterrupted()) throw new IOException("读取已取消");
        return (int)Math.min(ms,cap);
    }
}

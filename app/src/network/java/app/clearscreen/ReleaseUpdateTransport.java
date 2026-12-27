package app.clearscreen;

import java.io.IOException;

final class ReleaseUpdateTransport {
    private ReleaseUpdateTransport() { }

    static ReleaseUpdates.Info fetch(int maxBytes, long knownCode, boolean manual) throws IOException {
        IOException firstFailure = null;
        ReleaseUpdates.Info current = null;
        for (ReleaseUpdates.Source source : new ReleaseUpdates.Source[]{ReleaseUpdates.Source.API,
                ReleaseUpdates.Source.RAW, ReleaseUpdates.Source.ARCHIVE}) {
            // A manual check can compare both small feeds without downloading
            // the archive just to confirm an unchanged release.
            if (source == ReleaseUpdates.Source.ARCHIVE && current != null) return current;
            try {
                byte[] data = source == ReleaseUpdates.Source.ARCHIVE
                        ? GithubReleaseFiles.readArchiveEntry(".update.json", maxBytes)
                        : GithubReleaseFiles.readDirect("update.json", source == ReleaseUpdates.Source.API, maxBytes);
                ReleaseUpdates.Info info = ReleaseUpdates.parse(GithubReleaseFiles.decodeUtf8(data), source);
                // A lagging mirror must not hide a known update or its download.
                if (info.versionCode < knownCode) throw new IOException("版本清单尚未同步");
                if (!manual || info.versionCode > knownCode || source != ReleaseUpdates.Source.API) return info;
                current = info;
            } catch (IOException failure) {
                if (firstFailure == null) firstFailure = failure;
                else firstFailure.addSuppressed(failure);
            }
        }
        throw new IOException("无法读取 GitHub 更新文件", firstFailure);
    }
}

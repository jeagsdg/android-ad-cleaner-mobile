package app.clearscreen;

final class SubscriptionFetch {
    static String get(String url) throws java.io.IOException {
        throw new java.io.IOException("离线版仅支持本地导入");
    }
    static String get(String url,java.util.function.BooleanSupplier allowed) throws java.io.IOException {
        return get(url);
    }
}

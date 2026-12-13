package rocks.openmusic.android;

/** JNI bridge to the Rust core library (libopenmusic_native.so). */
final class NativeCore {
    private static final boolean LOADED;

    static {
        boolean ok = false;
        try {
            System.loadLibrary("openmusic_native");
            ok = true;
        } catch (UnsatisfiedLinkError ignored) {
        }
        LOADED = ok;
    }

    static boolean isLoaded() {
        return LOADED;
    }

    static native String coreVersion();

    static native String normalizeText(String input);

    static native String cleanTrackTitle(String input);

    static native int scoreMatch(String queryTitle, String queryArtist,
            String candTitle, String candArtist);

    static String safeVersion() {
        return LOADED ? coreVersion() : "JVM";
    }

    static String safeCleanTitle(String raw) {
        if (raw == null) return "";
        return LOADED ? cleanTrackTitle(raw) : AudiusApi.fallbackCleanTitle(raw);
    }

    static int safeScoreMatch(String qTitle, String qArtist, String cTitle, String cArtist) {
        if (!LOADED) return -1;
        return scoreMatch(qTitle, qArtist, cTitle, cArtist);
    }
}

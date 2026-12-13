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

    static native String parseAudiusTracksJson(String rawJson);

    static native String parseSpotifyDocumentsJson(String joinedDocs);

    static native String loadFavoritesJson(String dir);

    static native boolean isFavorite(String dir, String trackId);

    static native boolean toggleFavorite(String dir, String id, String title, String artist,
            String pageUrl, String artworkUrl, int durationSec, String streamUrl);

    static native String loadHistoryJson(String dir);

    static native void recordHistory(String dir, String id, String title, String artist,
            String pageUrl, String artworkUrl, int durationSec, String streamUrl);

    static native String loadPlaylistsJson(String dir);

    static native void createPlaylist(String dir, String name);

    static native void addTrackToPlaylist(String dir, String playlistName, String id, String title,
            String artist, String pageUrl, String artworkUrl, int durationSec, String streamUrl);

    static native void removeTrackFromPlaylist(String dir, String playlistName, String trackId);

    static native void deletePlaylist(String dir, String playlistName);

    static String safeVersion() {
        return LOADED ? coreVersion() : "JVM";
    }

    static String safeCleanTitle(String raw) {
        if (raw == null) return "";
        return LOADED ? cleanTrackTitle(raw) : AudiusApi.fallbackCleanTitle(raw);
    }

    static int safeScoreMatch(String qTitle, String qArtist, String cTitle, String cArtist) {
        return LOADED ? scoreMatch(qTitle, qArtist, cTitle, cArtist) : -1;
    }
}

package rocks.openmusic.android;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Thin Android wrapper delegating favorites, history, and playlists to Rust NativeCore. */
final class LibraryStore {
    static final class Playlist {
        final String name;
        final List<AudiusApi.Track> tracks;

        Playlist(String name, List<AudiusApi.Track> tracks) {
            this.name = name;
            this.tracks = tracks;
        }
    }

    private static String dir(Context context) {
        return context.getFilesDir().getAbsolutePath();
    }

    static List<AudiusApi.Track> loadFavorites(Context context) {
        try {
            return NativeCore.isLoaded()
                    ? AudiusApi.parseNormalizedList(NativeCore.loadFavoritesJson(dir(context)))
                    : new ArrayList<>();
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    static boolean isFavorite(Context context, String trackId) {
        return NativeCore.isLoaded() && NativeCore.isFavorite(dir(context), trackId);
    }

    static boolean toggleFavorite(Context context, AudiusApi.Track track) {
        if (!NativeCore.isLoaded()) return false;
        return NativeCore.toggleFavorite(dir(context), track.id, track.title, track.artist,
                track.pageUrl, track.artworkUrl, track.durationSec, track.streamUrl);
    }

    static List<AudiusApi.Track> loadHistory(Context context) {
        try {
            return NativeCore.isLoaded()
                    ? AudiusApi.parseNormalizedList(NativeCore.loadHistoryJson(dir(context)))
                    : new ArrayList<>();
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    static void recordHistory(Context context, AudiusApi.Track track) {
        if (!NativeCore.isLoaded()) return;
        NativeCore.recordHistory(dir(context), track.id, track.title, track.artist,
                track.pageUrl, track.artworkUrl, track.durationSec, track.streamUrl);
    }

    static List<Playlist> loadPlaylists(Context context) {
        List<Playlist> out = new ArrayList<>();
        if (!NativeCore.isLoaded()) return out;
        try {
            JSONArray arr = new JSONArray(NativeCore.loadPlaylistsJson(dir(context)));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                List<AudiusApi.Track> tracks = AudiusApi.parseNormalizedList(
                        obj.optJSONArray("tracks").toString());
                out.add(new Playlist(obj.optString("name", "Playlist"), tracks));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    static void createPlaylist(Context context, String name) {
        if (NativeCore.isLoaded()) NativeCore.createPlaylist(dir(context), name);
    }

    static void addTrackToPlaylist(Context context, String playlistName, AudiusApi.Track track) {
        if (!NativeCore.isLoaded()) return;
        NativeCore.addTrackToPlaylist(dir(context), playlistName, track.id, track.title,
                track.artist, track.pageUrl, track.artworkUrl, track.durationSec, track.streamUrl);
    }

    static void removeTrackFromPlaylist(Context context, String playlistName, String trackId) {
        if (NativeCore.isLoaded()) {
            NativeCore.removeTrackFromPlaylist(dir(context), playlistName, trackId);
        }
    }

    static void deletePlaylist(Context context, String playlistName) {
        if (NativeCore.isLoaded()) NativeCore.deletePlaylist(dir(context), playlistName);
    }
}

package rocks.openmusic.android;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Local persistence for favorites, playback history, and user-created playlists. */
final class LibraryStore {
    private static final String FAVORITES_FILE = "favorites.json";
    private static final String HISTORY_FILE = "history.json";
    private static final String PLAYLISTS_FILE = "playlists.json";
    private static final int MAX_HISTORY = 100;

    static final class Playlist {
        final String name;
        final List<AudiusApi.Track> tracks;

        Playlist(String name, List<AudiusApi.Track> tracks) {
            this.name = name;
            this.tracks = tracks;
        }
    }

    static List<AudiusApi.Track> loadFavorites(Context context) {
        return readTrackList(context, FAVORITES_FILE);
    }

    static boolean isFavorite(Context context, String trackId) {
        for (AudiusApi.Track t : loadFavorites(context)) {
            if (t.id.equals(trackId)) return true;
        }
        return false;
    }

    static boolean toggleFavorite(Context context, AudiusApi.Track track) {
        List<AudiusApi.Track> list = loadFavorites(context);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(track.id)) {
                list.remove(i);
                writeTrackList(context, FAVORITES_FILE, list);
                return false;
            }
        }
        list.add(0, track);
        writeTrackList(context, FAVORITES_FILE, list);
        return true;
    }

    static List<AudiusApi.Track> loadHistory(Context context) {
        return readTrackList(context, HISTORY_FILE);
    }

    static void recordHistory(Context context, AudiusApi.Track track) {
        List<AudiusApi.Track> list = loadHistory(context);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(track.id)) {
                list.remove(i);
                break;
            }
        }
        list.add(0, track);
        while (list.size() > MAX_HISTORY) {
            list.remove(list.size() - 1);
        }
        writeTrackList(context, HISTORY_FILE, list);
    }

    static List<Playlist> loadPlaylists(Context context) {
        List<Playlist> playlists = new ArrayList<>();
        String raw = readFile(context, PLAYLISTS_FILE);
        if (raw == null) return playlists;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.getJSONObject(i);
                String name = obj.optString("name", "Playlist");
                JSONArray items = obj.optJSONArray("tracks");
                List<AudiusApi.Track> tracks = new ArrayList<>();
                if (items != null) {
                    for (int j = 0; j < items.length(); j++) {
                        tracks.add(fromJson(items.getJSONObject(j)));
                    }
                }
                playlists.add(new Playlist(name, tracks));
            }
        } catch (Exception ignored) {
        }
        return playlists;
    }

    static void createPlaylist(Context context, String name) {
        String trimmed = name.trim();
        if (trimmed.isEmpty()) return;
        List<Playlist> all = loadPlaylists(context);
        for (Playlist p : all) {
            if (p.name.equalsIgnoreCase(trimmed)) return;
        }
        all.add(new Playlist(trimmed, new ArrayList<>()));
        savePlaylists(context, all);
    }

    static void addTrackToPlaylist(Context context, String playlistName, AudiusApi.Track track) {
        List<Playlist> all = loadPlaylists(context);
        for (Playlist p : all) {
            if (p.name.equals(playlistName)) {
                for (AudiusApi.Track existing : p.tracks) {
                    if (existing.id.equals(track.id)) return;
                }
                p.tracks.add(track);
                savePlaylists(context, all);
                return;
            }
        }
    }

    static void removeTrackFromPlaylist(Context context, String playlistName, String trackId) {
        List<Playlist> all = loadPlaylists(context);
        for (Playlist p : all) {
            if (p.name.equals(playlistName)) {
                for (int i = 0; i < p.tracks.size(); i++) {
                    if (p.tracks.get(i).id.equals(trackId)) {
                        p.tracks.remove(i);
                        savePlaylists(context, all);
                        return;
                    }
                }
            }
        }
    }

    static void deletePlaylist(Context context, String playlistName) {
        List<Playlist> all = loadPlaylists(context);
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).name.equals(playlistName)) {
                all.remove(i);
                savePlaylists(context, all);
                return;
            }
        }
    }

    private static void savePlaylists(Context context, List<Playlist> playlists) {
        JSONArray array = new JSONArray();
        try {
            for (Playlist p : playlists) {
                JSONObject obj = new JSONObject();
                obj.put("name", p.name);
                JSONArray items = new JSONArray();
                for (AudiusApi.Track t : p.tracks) {
                    items.put(toJson(t));
                }
                obj.put("tracks", items);
                array.put(obj);
            }
            writeFile(context, PLAYLISTS_FILE, array.toString());
        } catch (Exception ignored) {
        }
    }

    private static List<AudiusApi.Track> readTrackList(Context context, String file) {
        List<AudiusApi.Track> tracks = new ArrayList<>();
        String raw = readFile(context, file);
        if (raw == null) return tracks;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                tracks.add(fromJson(array.getJSONObject(i)));
            }
        } catch (Exception ignored) {
        }
        return tracks;
    }

    private static void writeTrackList(Context context, String file, List<AudiusApi.Track> tracks) {
        JSONArray array = new JSONArray();
        try {
            for (AudiusApi.Track t : tracks) {
                array.put(toJson(t));
            }
            writeFile(context, file, array.toString());
        } catch (Exception ignored) {
        }
    }

    private static JSONObject toJson(AudiusApi.Track t) throws Exception {
        JSONObject obj = new JSONObject();
        obj.put("id", t.id);
        obj.put("title", t.title);
        obj.put("artist", t.artist);
        obj.put("pageUrl", t.pageUrl);
        obj.put("artworkUrl", t.artworkUrl);
        obj.put("durationSec", t.durationSec);
        obj.put("streamUrl", t.streamUrl);
        return obj;
    }

    private static AudiusApi.Track fromJson(JSONObject obj) {
        return new AudiusApi.Track(
                obj.optString("id"),
                obj.optString("title"),
                obj.optString("artist"),
                obj.optString("pageUrl", "https://audius.co"),
                obj.optString("artworkUrl", ""),
                obj.optInt("durationSec", 0),
                obj.optString("streamUrl", ""));
    }

    private static String readFile(Context context, String file) {
        try (FileInputStream input = context.openFileInput(file)) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int count;
            while ((count = input.read(buf)) != -1) {
                if (output.size() + count > 4_000_000) return null;
                output.write(buf, 0, count);
            }
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static void writeFile(Context context, String file, String content) {
        try (FileOutputStream output = context.openFileOutput(file, Context.MODE_PRIVATE)) {
            output.write(content.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }
}

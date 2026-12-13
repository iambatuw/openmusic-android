package rocks.openmusic.android;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Extracts song names and playlist names from a user-selected Spotify account-data export. */
final class SpotifyExport {
    private static final int MAX_FILE_BYTES = 12_000_000;
    private static final int MAX_TOTAL_BYTES = 48_000_000;
    private static final int MAX_FILES = 500;
    private static final int MAX_TRACKS = 20_000;

    static final class Track {
        final String title;
        final String artist;
        final String playlist;

        Track(String title, String artist, String playlist) {
            this.title = title;
            this.artist = artist;
            this.playlist = playlist;
        }
    }

    static List<Track> read(InputStream input) throws Exception {
        java.io.BufferedInputStream buffered = new java.io.BufferedInputStream(input);
        buffered.mark(4);
        int first = buffered.read();
        int second = buffered.read();
        buffered.reset();
        LinkedHashMap<String, Track> tracks = new LinkedHashMap<>();
        if (first == 'P' && second == 'K') {
            int files = 0;
            int total = 0;
            try (ZipInputStream zip = new ZipInputStream(buffered)) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    if (++files > MAX_FILES) throw new IOException("Export contains too many files");
                    String name = entry.getName();
                    name = name.substring(Math.max(name.lastIndexOf('/'),
                            name.lastIndexOf('\\')) + 1);
                    if (!entry.isDirectory() && (name.equalsIgnoreCase("YourLibrary.json")
                            || name.matches("(?i)Playlist[0-9]*\\.json"))) {
                        byte[] bytes = readLimited(zip, MAX_FILE_BYTES);
                        total += bytes.length;
                        if (total > MAX_TOTAL_BYTES) {
                            throw new IOException("Export is too large");
                        }
                        parse(name, bytes, tracks);
                    }
                    zip.closeEntry();
                }
            }
        } else {
            parse("export.json", readLimited(buffered, MAX_FILE_BYTES), tracks);
        }
        return new ArrayList<>(tracks.values());
    }

    private static byte[] readLimited(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int count;
        while ((count = input.read(chunk)) != -1) {
            if (output.size() + count > limit) throw new IOException("Export file is too large");
            output.write(chunk, 0, count);
        }
        return output.toByteArray();
    }

    private static void parse(String name, byte[] bytes,
            LinkedHashMap<String, Track> tracks) throws Exception {
        JSONObject document = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        JSONArray liked = document.optJSONArray("tracks");
        if (liked != null) {
            for (int index = 0; index < liked.length(); index++) {
                JSONObject item = liked.optJSONObject(index);
                if (item != null) {
                    add(tracks, item.optString("track"), item.optString("artist"), "Liked Songs");
                }
            }
        }
        JSONArray playlists = document.optJSONArray("playlists");
        if (playlists != null) {
            for (int playlistIndex = 0; playlistIndex < playlists.length(); playlistIndex++) {
                JSONObject playlist = playlists.optJSONObject(playlistIndex);
                if (playlist == null) continue;
                String playlistName = playlist.optString("name", "Imported Playlist").trim();
                if (playlistName.isEmpty()) playlistName = "Imported Playlist";
                JSONArray items = playlist.optJSONArray("items");
                if (items == null) continue;
                for (int itemIndex = 0; itemIndex < items.length(); itemIndex++) {
                    JSONObject item = items.optJSONObject(itemIndex);
                    JSONObject song = item == null ? null : item.optJSONObject("track");
                    if (song != null) {
                        add(tracks, song.optString("trackName"),
                                song.optString("artistName"), playlistName);
                    }
                }
            }
        }
        if (liked == null && playlists == null && name.equals("export.json")) {
            throw new IOException("Choose a Spotify account-data ZIP or YourLibrary.json");
        }
    }

    private static void add(LinkedHashMap<String, Track> tracks,
            String title, String artist, String playlist) throws IOException {
        title = title.trim();
        artist = artist.trim();
        if (title.isEmpty() || artist.isEmpty()) return;
        String key = normalize(playlist) + "|" + normalize(title) + "|" + normalize(artist);
        if (!tracks.containsKey(key) && tracks.size() >= MAX_TRACKS) {
            throw new IOException("Too many saved songs");
        }
        tracks.putIfAbsent(key, new Track(title, artist, playlist));
    }

    static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", " ")
                .trim();
    }

    static byte[] serialize(List<Track> tracks) {
        JSONArray data = new JSONArray();
        for (Track track : tracks) {
            JSONObject item = new JSONObject();
            try {
                item.put("title", track.title);
                item.put("artist", track.artist);
                item.put("playlist", track.playlist);
            } catch (Exception ignored) {
            }
            data.put(item);
        }
        return data.toString().getBytes(StandardCharsets.UTF_8);
    }

    static List<Track> deserialize(byte[] bytes) throws Exception {
        JSONArray data = new JSONArray(new String(bytes, StandardCharsets.UTF_8));
        List<Track> tracks = new ArrayList<>();
        for (int index = 0; index < data.length(); index++) {
            JSONObject item = data.getJSONObject(index);
            tracks.add(new Track(
                    item.getString("title"),
                    item.getString("artist"),
                    item.optString("playlist", "Liked Songs")));
        }
        return tracks;
    }
}

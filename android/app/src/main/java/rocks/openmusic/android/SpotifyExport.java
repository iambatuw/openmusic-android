package rocks.openmusic.android;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Extracts ZIP entries and delegates Spotify JSON parsing to Rust NativeCore. */
final class SpotifyExport {
    private static final int MAX_FILE_BYTES = 12_000_000;
    private static final int MAX_TOTAL_BYTES = 48_000_000;
    private static final int MAX_FILES = 500;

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
        List<String> docs = new ArrayList<>();
        if (first == 'P' && second == 'K') {
            int files = 0;
            int total = 0;
            try (ZipInputStream zip = new ZipInputStream(buffered)) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    if (++files > MAX_FILES) throw new IOException("Export contains too many files");
                    String name = entry.getName();
                    name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
                    if (!entry.isDirectory() && (name.equalsIgnoreCase("YourLibrary.json")
                            || name.matches("(?i)Playlist[0-9]*\\.json"))) {
                        byte[] bytes = readLimited(zip, MAX_FILE_BYTES);
                        total += bytes.length;
                        if (total > MAX_TOTAL_BYTES) throw new IOException("Export is too large");
                        docs.add(new String(bytes, StandardCharsets.UTF_8));
                    }
                    zip.closeEntry();
                }
            }
        } else {
            docs.add(new String(readLimited(buffered, MAX_FILE_BYTES), StandardCharsets.UTF_8));
        }
        String joined = String.join("\n---OPENMUSIC_DOC_SEP---\n", docs);
        String parsed = NativeCore.isLoaded()
                ? NativeCore.parseSpotifyDocumentsJson(joined)
                : "[]";
        return deserialize(parsed.getBytes(StandardCharsets.UTF_8));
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

    static String normalize(String value) {
        if (value == null) return "";
        if (NativeCore.isLoaded()) return NativeCore.normalizeText(value);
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

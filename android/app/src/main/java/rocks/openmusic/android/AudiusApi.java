package rocks.openmusic.android;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Read-only access to publicly streamable Audius tracks. */
final class AudiusApi {
    private static final String BASE = "https://api.audius.co/v1/tracks";

    static final class Track {
        final String id;
        final String title;
        final String artist;
        final String pageUrl;

        Track(String id, String title, String artist, String pageUrl) {
            this.id = id;
            this.title = title;
            this.artist = artist;
            this.pageUrl = pageUrl;
        }

        String streamUrl() {
            return BASE + "/" + id + "/stream";
        }
    }

    static List<Track> load(String query) throws Exception {
        String endpoint = query.isEmpty() ? BASE + "/trending?limit=50"
                : BASE + "/search?query=" + URLEncoder.encode(query, "UTF-8") + "&limit=20";
        HttpURLConnection connection = (HttpURLConnection) new URL(endpoint).openConnection();
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(10_000);
        connection.setRequestProperty("Accept", "application/json");
        try {
            int status = connection.getResponseCode();
            if (status != 200) {
                throw new IOException("Audius returned HTTP " + status);
            }
            StringBuilder body = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    connection.getInputStream(), StandardCharsets.UTF_8))) {
                char[] chunk = new char[4096];
                int count;
                while ((count = reader.read(chunk)) != -1) {
                    body.append(chunk, 0, count);
                    if (body.length() > 2_000_000) {
                        throw new IOException("Audius response is too large");
                    }
                }
            }
            JSONArray items = new JSONObject(body.toString()).getJSONArray("data");
            List<Track> tracks = new ArrayList<>();
            for (int index = 0; index < items.length(); index++) {
                JSONObject item = items.getJSONObject(index);
                if (item.optBoolean("is_stream_gated")
                        || !item.optBoolean("is_available", true)) {
                    continue;
                }
                String id = item.optString("id");
                String title = item.optString("title");
                String artist = item.optJSONObject("user") == null ? ""
                        : item.getJSONObject("user").optString("name");
                if (id.isEmpty() || title.isEmpty()) {
                    continue;
                }
                String permalink = item.optString("permalink");
                String pageUrl = permalink.startsWith("/")
                        ? "https://audius.co" + permalink : "https://audius.co";
                tracks.add(new Track(id, title, artist, pageUrl));
            }
            return tracks;
        } finally {
            connection.disconnect();
        }
    }

    static Track findExact(SpotifyExport.Track source) throws Exception {
        String expectedTitle = SpotifyExport.normalize(source.title);
        String expectedArtist = SpotifyExport.normalize(source.artist);
        for (Track candidate : load(source.title + " " + source.artist)) {
            if (SpotifyExport.normalize(candidate.title).equals(expectedTitle)
                    && SpotifyExport.normalize(candidate.artist).equals(expectedArtist)) {
                return candidate;
            }
        }
        return null;
    }
}

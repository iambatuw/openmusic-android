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
        final String artworkUrl;
        final int durationSec;
        final String streamUrl;

        Track(String id, String title, String artist, String pageUrl,
                String artworkUrl, int durationSec) {
            this(id, title, artist, pageUrl, artworkUrl, durationSec, "");
        }

        Track(String id, String title, String artist, String pageUrl,
                String artworkUrl, int durationSec, String streamUrl) {
            this.id = id;
            this.title = title;
            this.artist = artist;
            this.pageUrl = pageUrl;
            this.artworkUrl = artworkUrl;
            this.durationSec = durationSec;
            this.streamUrl = streamUrl == null ? "" : streamUrl;
        }
    }

    static final class MatchResult {
        final Track exact;
        final List<Track> alternatives;

        MatchResult(Track exact, List<Track> alternatives) {
            this.exact = exact;
            this.alternatives = alternatives;
        }
    }

    static List<Track> load(String query) throws Exception {
        String endpoint = query.isEmpty() ? BASE + "/trending?limit=50"
                : BASE + "/search?query=" + URLEncoder.encode(query, "UTF-8") + "&limit=25";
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
                String artworkUrl = "";
                JSONObject artwork = item.optJSONObject("artwork");
                if (artwork != null) {
                    artworkUrl = artwork.optString("480x480", artwork.optString("150x150", ""));
                }
                int durationSec = item.optInt("duration", 0);
                tracks.add(new Track(id, title, artist, pageUrl, artworkUrl, durationSec));
            }
            return tracks;
        } finally {
            connection.disconnect();
        }
    }

    static MatchResult findMatches(SpotifyExport.Track source) throws Exception {
        String cleanTitle = NativeCore.safeCleanTitle(source.title);
        String cleanArtist = source.artist.trim();
        String expectedTitle = SpotifyExport.normalize(cleanTitle);
        String expectedArtist = SpotifyExport.normalize(cleanArtist);

        List<Track> candidates = load(cleanTitle + " " + cleanArtist);
        if (candidates.isEmpty() && !cleanTitle.equals(source.title.trim())) {
            candidates = load(source.title + " " + cleanArtist);
        }
        Track best = null;
        int bestScore = 0;
        for (Track candidate : candidates) {
            int rustScore = NativeCore.safeScoreMatch(
                    source.title, source.artist, candidate.title, candidate.artist);
            if (rustScore >= 90) {
                return new MatchResult(candidate, candidates);
            }
            if (rustScore > bestScore) {
                bestScore = rustScore;
                best = candidate;
            }
            if (rustScore < 0) {
                String cTitle = SpotifyExport.normalize(fallbackCleanTitle(candidate.title));
                String cArtist = SpotifyExport.normalize(candidate.artist);
                if (cTitle.equals(expectedTitle)
                        && (cArtist.equals(expectedArtist) || cArtist.contains(expectedArtist)
                        || expectedArtist.contains(cArtist))) {
                    return new MatchResult(candidate, candidates);
                }
            }
        }
        if (best != null && bestScore >= 85) {
            return new MatchResult(best, candidates);
        }
        return new MatchResult(null, candidates);
    }

    static String fallbackCleanTitle(String raw) {
        if (raw == null) return "";
        return raw
                .replaceAll("(?i)\\s*[(\\[](feat\\.?|ft\\.?|with|remaster(ed)?|official|audio|video|explicit|bonus|deluxe)[^)\\]]*[)\\]]", "")
                .replaceAll("(?i)\\s+-\\s+(remaster(ed)?|live|acoustic|radio edit|single version|album version).*$", "")
                .trim();
    }
}

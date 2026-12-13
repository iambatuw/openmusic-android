package rocks.openmusic.android;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Read-only access to live HTTPS radio stations via Radio Browser. */
final class RadioApi {
    private static final String BASE = "https://de1.api.radio-browser.info/json/stations";

    static List<AudiusApi.Track> loadTurkishStations(String query) throws Exception {
        String endpoint = query == null || query.isEmpty()
                ? BASE + "/bycountrycodeexact/TR?limit=30&order=clickcount&reverse=true&hidebroken=true"
                : BASE + "/search?name=" + URLEncoder.encode(query, "UTF-8")
                + "&limit=25&order=clickcount&reverse=true&hidebroken=true";
        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        conn.setConnectTimeout(8_000);
        conn.setReadTimeout(8_000);
        conn.setRequestProperty("User-Agent", "OpenMusicAndroid/0.2");
        conn.setRequestProperty("Accept", "application/json");
        try {
            if (conn.getResponseCode() != 200) return new ArrayList<>();
            StringBuilder body = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                char[] buf = new char[4096];
                int n;
                while ((n = reader.read(buf)) != -1) {
                    body.append(buf, 0, n);
                    if (body.length() > 1_500_000) break;
                }
            }
            JSONArray items = new JSONArray(body.toString());
            List<AudiusApi.Track> out = new ArrayList<>();
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.getJSONObject(i);
                String url = item.optString("url_resolved", item.optString("url", "")).trim();
                if (!url.startsWith("https://")) continue;
                String name = item.optString("name", "").trim();
                String id = item.optString("stationuuid", "");
                if (name.isEmpty() || id.isEmpty()) continue;
                String tags = item.optString("tags", "Live Radio").trim();
                String country = item.optString("countrycode", "TR");
                String favicon = item.optString("favicon", "");
                if (!favicon.startsWith("https://")) favicon = "";
                String subtitle = country + (tags.isEmpty() ? " • Live Radio" : " • " + tags);
                out.add(new AudiusApi.Track("radio_" + id, name, subtitle,
                        "https://www.radio-browser.info/", favicon, 0, url));
            }
            return out;
        } finally {
            conn.disconnect();
        }
    }
}

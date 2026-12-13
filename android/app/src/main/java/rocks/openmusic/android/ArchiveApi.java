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

/** Read-only access to free audio recordings on Internet Archive. */
final class ArchiveApi {
    static List<AudiusApi.Track> search(String query) throws Exception {
        String q = "(mediatype:audio) AND (" + query + ")";
        String endpoint = "https://archive.org/advancedsearch.php?q="
                + URLEncoder.encode(q, "UTF-8")
                + "&fl[]=identifier&fl[]=title&fl[]=creator&rows=12&page=1&output=json";
        JSONObject doc = getJson(endpoint);
        if (doc == null) return new ArrayList<>();
        JSONObject response = doc.optJSONObject("response");
        JSONArray docs = response == null ? null : response.optJSONArray("docs");
        if (docs == null) return new ArrayList<>();

        List<AudiusApi.Track> tracks = new ArrayList<>();
        for (int i = 0; i < Math.min(docs.length(), 8); i++) {
            JSONObject item = docs.getJSONObject(i);
            String id = item.optString("identifier", "");
            if (id.isEmpty()) continue;
            String itemTitle = item.optString("title", id);
            String creator = item.optString("creator", "Internet Archive");
            JSONObject meta = getJson("https://archive.org/metadata/" + URLEncoder.encode(id, "UTF-8"));
            if (meta == null) continue;
            String server = meta.optString("server", "");
            String dir = meta.optString("dir", "");
            JSONArray files = meta.optJSONArray("files");
            if (server.isEmpty() || dir.isEmpty() || files == null) continue;

            for (int f = 0; f < files.length(); f++) {
                JSONObject file = files.getJSONObject(f);
                String name = file.optString("name", "");
                if (!name.toLowerCase().endsWith(".mp3")) continue;
                String trackTitle = file.optString("title", itemTitle);
                if (trackTitle.isEmpty()) trackTitle = itemTitle;
                String streamUrl = "https://" + server + dir + "/"
                        + URLEncoder.encode(name, "UTF-8").replace("+", "%20");
                int dur = (int) file.optDouble("length", 0);
                tracks.add(new AudiusApi.Track(
                        "ia_" + id + "_" + f,
                        trackTitle,
                        creator + " • Archive",
                        "https://archive.org/details/" + id,
                        "https://archive.org/services/img/" + id,
                        dur,
                        streamUrl));
                break;
            }
        }
        return tracks;
    }

    private static JSONObject getJson(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(6_000);
            conn.setReadTimeout(6_000);
            if (conn.getResponseCode() != 200) return null;
            StringBuilder body = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                char[] buf = new char[4096];
                int n;
                while ((n = reader.read(buf)) != -1) {
                    body.append(buf, 0, n);
                    if (body.length() > 1_000_000) break;
                }
            }
            return new JSONObject(body.toString());
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}

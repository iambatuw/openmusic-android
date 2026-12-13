package rocks.openmusic.android;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Browse and play publicly streamable Audius tracks without an account. */
public final class MainActivity extends Activity {
    private static final int IMPORT_REQUEST = 1;
    private static final String IMPORT_FILE = "imported-songs.json";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final BroadcastReceiver playbackUpdates = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            status.setText(intent.getStringExtra(PlaybackService.EXTRA_MESSAGE));
        }
    };
    private TextView status;
    private LinearLayout results;
    private Button importedButton;
    private EditText importedFilter;
    private List<SpotifyExport.Track> imported = new ArrayList<>();
    private int requestId;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(playbackUpdates, new IntentFilter(PlaybackService.ACTION_STATE),
                    Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(playbackUpdates, new IntentFilter(PlaybackService.ACTION_STATE));
        }

        int margin = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(margin, margin, margin, margin);

        TextView title = new TextView(this);
        title.setText("Open Music");
        title.setTextSize(28);
        content.addView(title);

        TextView description = new TextView(this);
        description.setText("Stream tracks shared on Audius. No account or subscription needed.");
        content.addView(description);

        EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setHint("Search tracks or artists");
        content.addView(search, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout actions = new LinearLayout(this);
        Button searchButton = new Button(this);
        searchButton.setText("Search");
        searchButton.setOnClickListener(view -> loadTracks(search.getText().toString().trim()));
        actions.addView(searchButton, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button trending = new Button(this);
        trending.setText("Trending");
        trending.setOnClickListener(view -> loadTracks(""));
        actions.addView(trending, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        content.addView(actions);

        Button importButton = new Button(this);
        importButton.setText("Import Spotify data ZIP/JSON");
        importButton.setOnClickListener(view -> {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            pick.setType("*/*");
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(pick, IMPORT_REQUEST);
        });
        content.addView(importButton);

        importedFilter = new EditText(this);
        importedFilter.setSingleLine(true);
        importedFilter.setHint("Filter imported songs");
        content.addView(importedFilter);
        importedButton = new Button(this);
        importedButton.setText("My imported songs");
        importedButton.setEnabled(false);
        importedButton.setOnClickListener(view -> showImported(
                importedFilter.getText().toString().trim()));
        content.addView(importedButton);

        status = new TextView(this);
        status.setText("Loading music...");
        content.addView(status);

        LinearLayout playback = new LinearLayout(this);
        Button pause = new Button(this);
        pause.setText("Pause");
        pause.setOnClickListener(view -> sendPlayback(PlaybackService.ACTION_PAUSE));
        playback.addView(pause, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button resume = new Button(this);
        resume.setText("Resume");
        resume.setOnClickListener(view -> sendPlayback(PlaybackService.ACTION_RESUME));
        playback.addView(resume, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        content.addView(playback);

        results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        content.addView(results);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        setContentView(scroll);
        loadTracks("");
        loadSavedImport();
    }

    private void loadTracks(String query) {
        int current = ++requestId;
        status.setText(query.isEmpty() ? "Loading trending tracks..." : "Searching Audius...");
        worker.execute(() -> {
            try {
                List<AudiusApi.Track> tracks = AudiusApi.load(query);
                runOnUiThread(() -> {
                    if (current != requestId || isFinishing()) return;
                    showTracks(tracks);
                    status.setText(tracks.isEmpty() ? "No playable tracks found."
                            : tracks.size() + " tracks from Audius");
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (current == requestId && !isFinishing()) {
                        status.setText("Could not load Audius tracks. Check your connection.");
                    }
                });
            }
        });
    }

    private void showTracks(List<AudiusApi.Track> tracks) {
        results.removeAllViews();
        for (AudiusApi.Track track : tracks) {
            LinearLayout row = new LinearLayout(this);
            Button play = new Button(this);
            play.setText(track.title + "\n" + track.artist);
            play.setAllCaps(false);
            play.setOnClickListener(view -> play(track));
            row.addView(play, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            Button source = new Button(this);
            source.setText("Source");
            source.setOnClickListener(view -> startActivity(new Intent(
                    Intent.ACTION_VIEW, Uri.parse(track.pageUrl))));
            row.addView(source);
            results.addView(row);
        }
    }

    private void showImported(String filter) {
        requestId++;
        results.removeAllViews();
        String normalizedFilter = SpotifyExport.normalize(filter);
        int shown = 0;
        int matching = 0;
        for (SpotifyExport.Track track : imported) {
            if (!normalizedFilter.isEmpty() && !SpotifyExport.normalize(
                    track.title + " " + track.artist).contains(normalizedFilter)) continue;
            matching++;
            if (shown++ >= 40) continue;
            Button song = new Button(this);
            song.setAllCaps(false);
            song.setText(track.title + "\n" + track.artist);
            song.setOnClickListener(view -> findImportedTrack(track));
            results.addView(song);
        }
        status.setText(matching + " of " + imported.size()
                + " saved songs. Tap one to check for an exact Audius match.");
    }

    private void findImportedTrack(SpotifyExport.Track track) {
        status.setText("Looking for " + track.title + " on Audius...");
        worker.execute(() -> {
            try {
                AudiusApi.Track match = AudiusApi.findExact(track);
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    if (match == null) {
                        status.setText("No exact Audius match for " + track.title + ".");
                    } else {
                        play(match);
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (!isFinishing()) status.setText("Audius search is unavailable right now.");
                });
            }
        });
    }

    private void loadSavedImport() {
        worker.execute(() -> {
            try (FileInputStream input = openFileInput(IMPORT_FILE)) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] chunk = new byte[4096];
                int count;
                while ((count = input.read(chunk)) != -1) {
                    if (output.size() + count > 4_000_000) return;
                    output.write(chunk, 0, count);
                }
                List<SpotifyExport.Track> saved = SpotifyExport.deserialize(output.toByteArray());
                runOnUiThread(() -> {
                    imported = saved;
                    importedButton.setEnabled(!saved.isEmpty());
                    importedButton.setText("My imported songs (" + saved.size() + ")");
                });
            } catch (Exception ignored) {
            }
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != IMPORT_REQUEST || resultCode != RESULT_OK
                || data == null || data.getData() == null) return;
        Uri file = data.getData();
        status.setText("Reading saved songs from the selected file...");
        worker.execute(() -> {
            try (InputStream input = getContentResolver().openInputStream(file)) {
                if (input == null) throw new IllegalStateException("Cannot open file");
                List<SpotifyExport.Track> tracks = SpotifyExport.read(input);
                if (tracks.isEmpty()) throw new IllegalStateException("No saved songs found");
                try (FileOutputStream output = openFileOutput(IMPORT_FILE, MODE_PRIVATE)) {
                    output.write(SpotifyExport.serialize(tracks));
                }
                runOnUiThread(() -> {
                    imported = tracks;
                    importedButton.setEnabled(true);
                    importedButton.setText("My imported songs (" + tracks.size() + ")");
                    showImported("");
                });
            } catch (Exception error) {
                runOnUiThread(() -> status.setText("Import failed: " + error.getMessage()));
            }
        });
    }

    private void play(AudiusApi.Track track) {
        Intent intent = new Intent(this, PlaybackService.class);
        intent.setAction(PlaybackService.ACTION_PLAY);
        intent.putExtra(PlaybackService.EXTRA_TRACK_ID, track.id);
        intent.putExtra(PlaybackService.EXTRA_TITLE, track.title);
        intent.putExtra(PlaybackService.EXTRA_ARTIST, track.artist);
        startForegroundService(intent);
        status.setText("Loading " + track.title + "...");
    }

    private void sendPlayback(String action) {
        Intent intent = new Intent(this, PlaybackService.class);
        intent.setAction(action);
        startService(intent);
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(playbackUpdates);
        worker.shutdownNow();
        super.onDestroy();
    }
}

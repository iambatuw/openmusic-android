package rocks.openmusic.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Dark-themed Audius player with queue, library, and Spotify export matching. */
public final class MainActivity extends Activity {
    private static final int IMPORT_REQUEST = 1;
    private static final String IMPORT_FILE = "imported-songs.json";
    private static final int IMPORT_PAGE_SIZE = 100;
    private static final int MAX_QUEUE_SIZE = 150;

    private static final int BG_DARK = Color.parseColor("#121212");
    private static final int BG_SURFACE = Color.parseColor("#1E1E1E");
    private static final int BG_BAR = Color.parseColor("#181818");
    private static final int ACCENT = Color.parseColor("#1ED760");
    private static final int TEXT_PRIMARY = Color.parseColor("#FFFFFF");
    private static final int TEXT_SECONDARY = Color.parseColor("#B3B3B3");

    private enum Tab { DISCOVER, LIBRARY, IMPORT }
    private enum LibrarySection { FAVORITES, HISTORY, PLAYLISTS }

    private final ExecutorService worker = Executors.newFixedThreadPool(2);
    private final Map<String, AudiusApi.Track> matchedCache = new LinkedHashMap<>();

    private Tab currentTab = Tab.DISCOVER;
    private LibrarySection librarySection = LibrarySection.FAVORITES;
    private String selectedPlaylistName = null;
    private String selectedImportPlaylist = "All";
    private int importVisibleLimit = IMPORT_PAGE_SIZE;
    private int requestId = 0;
    private boolean scanningMatches = false;
    private boolean isSeeking = false;

    private List<AudiusApi.Track> discoverTracks = new ArrayList<>();
    private List<SpotifyExport.Track> imported = new ArrayList<>();

    private TextView headerStatus;
    private LinearLayout tabControlsContainer;
    private LinearLayout listContainer;
    private ScrollView mainScroll;

    private ImageView miniArtwork;
    private TextView miniTitle;
    private TextView miniArtist;
    private TextView miniTime;
    private SeekBar miniSeek;
    private Button btnShuffle;
    private Button btnPlayPause;
    private Button btnRepeat;

    private Button navDiscover;
    private Button navLibrary;
    private Button navImport;

    private final BroadcastReceiver playbackUpdates = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String msg = intent.getStringExtra(PlaybackService.EXTRA_MESSAGE);
            if (msg != null) headerStatus.setText(msg);

            String title = intent.getStringExtra(PlaybackService.EXTRA_TITLE);
            String artist = intent.getStringExtra(PlaybackService.EXTRA_ARTIST);
            String artwork = intent.getStringExtra(PlaybackService.EXTRA_ARTWORK);
            boolean playing = intent.getBooleanExtra(PlaybackService.EXTRA_PLAYING, false);
            int posMs = intent.getIntExtra(PlaybackService.EXTRA_POSITION_MS, 0);
            int durMs = intent.getIntExtra(PlaybackService.EXTRA_DURATION_MS, 0);
            boolean shuffle = intent.getBooleanExtra(PlaybackService.EXTRA_SHUFFLE, false);
            int repeat = intent.getIntExtra(PlaybackService.EXTRA_REPEAT, PlaybackService.REPEAT_OFF);

            if (title != null && !title.isEmpty()) miniTitle.setText(title);
            if (artist != null && !artist.isEmpty()) miniArtist.setText(artist);
            if (artwork != null && !artwork.equals(miniArtwork.getTag())) {
                ArtworkLoader.load(miniArtwork, artwork);
            }
            btnPlayPause.setText(playing ? "Pause" : "Play");
            btnShuffle.setTextColor(shuffle ? ACCENT : TEXT_SECONDARY);
            btnRepeat.setText(repeat == PlaybackService.REPEAT_ONE ? "Rep1"
                    : (repeat == PlaybackService.REPEAT_ALL ? "RepAll" : "Rep"));
            btnRepeat.setTextColor(repeat == PlaybackService.REPEAT_OFF ? TEXT_SECONDARY : ACCENT);

            if (!isSeeking) {
                miniSeek.setMax(Math.max(1, durMs));
                miniSeek.setProgress(Math.max(0, Math.min(posMs, Math.max(1, durMs))));
            }
            miniTime.setText(formatMs(posMs) + " / " + formatMs(durMs));
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        IntentFilter filter = new IntentFilter(PlaybackService.ACTION_STATE);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(playbackUpdates, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(playbackUpdates, filter);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG_DARK);

        root.addView(buildHeader());

        tabControlsContainer = new LinearLayout(this);
        tabControlsContainer.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(12);
        tabControlsContainer.setPadding(pad, dp(4), pad, dp(4));
        root.addView(tabControlsContainer);

        mainScroll = new ScrollView(this);
        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listContainer.setPadding(pad, dp(4), pad, dp(12));
        mainScroll.addView(listContainer);
        root.addView(mainScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        root.addView(buildMiniPlayer());
        root.addView(buildBottomNav());

        setContentView(root);
        switchTab(Tab.DISCOVER);
        loadAudiusTracks("");
        loadSavedImport();
        sendPlaybackAction(PlaybackService.ACTION_REQUEST_STATE);
    }

    private View buildHeader() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(BG_BAR);
        header.setPadding(dp(16), dp(14), dp(16), dp(10));

        TextView title = new TextView(this);
        title.setText("Open Music");
        title.setTextColor(TEXT_PRIMARY);
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title);

        headerStatus = new TextView(this);
        headerStatus.setText("Ready • Ad-free Audius streaming");
        headerStatus.setTextColor(TEXT_SECONDARY);
        headerStatus.setTextSize(12);
        headerStatus.setSingleLine(true);
        headerStatus.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(headerStatus);
        return header;
    }

    private View buildMiniPlayer() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(BG_BAR);
        panel.setPadding(dp(12), dp(8), dp(12), dp(8));

        LinearLayout infoRow = new LinearLayout(this);
        infoRow.setOrientation(LinearLayout.HORIZONTAL);
        infoRow.setGravity(Gravity.CENTER_VERTICAL);

        miniArtwork = new ImageView(this);
        miniArtwork.setScaleType(ImageView.ScaleType.CENTER_CROP);
        miniArtwork.setBackgroundColor(BG_SURFACE);
        miniArtwork.setImageResource(android.R.drawable.ic_media_play);
        infoRow.addView(miniArtwork, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setPadding(dp(10), 0, dp(8), 0);

        miniTitle = new TextView(this);
        miniTitle.setText("Not playing");
        miniTitle.setTextColor(TEXT_PRIMARY);
        miniTitle.setTextSize(14);
        miniTitle.setTypeface(Typeface.DEFAULT_BOLD);
        miniTitle.setSingleLine(true);
        miniTitle.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(miniTitle);

        miniArtist = new TextView(this);
        miniArtist.setText("Choose a track");
        miniArtist.setTextColor(TEXT_SECONDARY);
        miniArtist.setTextSize(12);
        miniArtist.setSingleLine(true);
        miniArtist.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(miniArtist);

        infoRow.addView(textCol, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        miniTime = new TextView(this);
        miniTime.setText("0:00 / 0:00");
        miniTime.setTextColor(TEXT_SECONDARY);
        miniTime.setTextSize(11);
        infoRow.addView(miniTime);

        panel.addView(infoRow);

        miniSeek = new SeekBar(this);
        miniSeek.setMax(100);
        miniSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    miniTime.setText(formatMs(progress) + " / " + formatMs(seekBar.getMax()));
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                isSeeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                isSeeking = false;
                Intent intent = new Intent(MainActivity.this, PlaybackService.class);
                intent.setAction(PlaybackService.ACTION_SEEK);
                intent.putExtra(PlaybackService.EXTRA_POSITION_MS, seekBar.getProgress());
                startService(intent);
            }
        });
        panel.addView(miniSeek, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);

        btnShuffle = makeControlButton("Shuf", v -> sendPlaybackAction(PlaybackService.ACTION_TOGGLE_SHUFFLE));
        Button btnPrev = makeControlButton("Prev", v -> sendPlaybackAction(PlaybackService.ACTION_PREV));
        btnPlayPause = makeControlButton("Play", v -> {
            String action = "Pause".contentEquals(btnPlayPause.getText())
                    ? PlaybackService.ACTION_PAUSE : PlaybackService.ACTION_RESUME;
            sendPlaybackAction(action);
        });
        btnPlayPause.setTextColor(ACCENT);
        Button btnNext = makeControlButton("Next", v -> sendPlaybackAction(PlaybackService.ACTION_NEXT));
        btnRepeat = makeControlButton("Rep", v -> sendPlaybackAction(PlaybackService.ACTION_TOGGLE_REPEAT));

        controls.addView(btnShuffle, new LinearLayout.LayoutParams(0, dp(36), 1f));
        controls.addView(btnPrev, new LinearLayout.LayoutParams(0, dp(36), 1f));
        controls.addView(btnPlayPause, new LinearLayout.LayoutParams(0, dp(36), 1.2f));
        controls.addView(btnNext, new LinearLayout.LayoutParams(0, dp(36), 1f));
        controls.addView(btnRepeat, new LinearLayout.LayoutParams(0, dp(36), 1f));
        panel.addView(controls);

        return panel;
    }

    private View buildBottomNav() {
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(Color.parseColor("#0D0D0D"));
        nav.setPadding(0, dp(4), 0, dp(4));

        navDiscover = makeControlButton("Discover", v -> switchTab(Tab.DISCOVER));
        navLibrary = makeControlButton("Library", v -> switchTab(Tab.LIBRARY));
        navImport = makeControlButton("Import", v -> switchTab(Tab.IMPORT));

        nav.addView(navDiscover, new LinearLayout.LayoutParams(0, dp(42), 1f));
        nav.addView(navLibrary, new LinearLayout.LayoutParams(0, dp(42), 1f));
        nav.addView(navImport, new LinearLayout.LayoutParams(0, dp(42), 1f));
        return nav;
    }

    private void switchTab(Tab tab) {
        currentTab = tab;
        navDiscover.setTextColor(tab == Tab.DISCOVER ? ACCENT : TEXT_SECONDARY);
        navLibrary.setTextColor(tab == Tab.LIBRARY ? ACCENT : TEXT_SECONDARY);
        navImport.setTextColor(tab == Tab.IMPORT ? ACCENT : TEXT_SECONDARY);
        renderCurrentTab();
    }

    private void renderCurrentTab() {
        tabControlsContainer.removeAllViews();
        listContainer.removeAllViews();
        if (currentTab == Tab.DISCOVER) {
            renderDiscoverTab();
        } else if (currentTab == Tab.LIBRARY) {
            renderLibraryTab();
        } else {
            renderImportTab();
        }
    }

    private void renderDiscoverTab() {
        EditText searchInput = makeInput("Search Audius tracks or artists...");
        tabControlsContainer.addView(searchInput);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, dp(6), 0, 0);

        Button searchBtn = makePillButton("Search", true,
                v -> loadAudiusTracks(searchInput.getText().toString().trim()));
        Button trendingBtn = makePillButton("Trending (50)", false,
                v -> loadAudiusTracks(""));
        btnRow.addView(searchBtn, new LinearLayout.LayoutParams(0, dp(38), 1f));
        View spacer = new View(this);
        btnRow.addView(spacer, new LinearLayout.LayoutParams(dp(8), 1));
        btnRow.addView(trendingBtn, new LinearLayout.LayoutParams(0, dp(38), 1f));
        tabControlsContainer.addView(btnRow);

        showAudiusTrackList(discoverTracks, null);
    }

    private void renderLibraryTab() {
        LinearLayout subTabs = new LinearLayout(this);
        subTabs.setOrientation(LinearLayout.HORIZONTAL);

        Button favBtn = makePillButton("Favorites", librarySection == LibrarySection.FAVORITES, v -> {
            librarySection = LibrarySection.FAVORITES;
            selectedPlaylistName = null;
            renderCurrentTab();
        });
        Button histBtn = makePillButton("History", librarySection == LibrarySection.HISTORY, v -> {
            librarySection = LibrarySection.HISTORY;
            selectedPlaylistName = null;
            renderCurrentTab();
        });
        Button plBtn = makePillButton("Playlists", librarySection == LibrarySection.PLAYLISTS, v -> {
            librarySection = LibrarySection.PLAYLISTS;
            selectedPlaylistName = null;
            renderCurrentTab();
        });

        subTabs.addView(favBtn, new LinearLayout.LayoutParams(0, dp(36), 1f));
        subTabs.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        subTabs.addView(histBtn, new LinearLayout.LayoutParams(0, dp(36), 1f));
        subTabs.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        subTabs.addView(plBtn, new LinearLayout.LayoutParams(0, dp(36), 1f));
        tabControlsContainer.addView(subTabs);

        if (librarySection == LibrarySection.FAVORITES) {
            List<AudiusApi.Track> favs = LibraryStore.loadFavorites(this);
            if (favs.isEmpty()) {
                addEmptyMessage("No favorites yet. Tap ♡ on any track to save it.");
            } else {
                showAudiusTrackList(favs, null);
            }
        } else if (librarySection == LibrarySection.HISTORY) {
            List<AudiusApi.Track> hist = LibraryStore.loadHistory(this);
            if (hist.isEmpty()) {
                addEmptyMessage("No listening history yet.");
            } else {
                showAudiusTrackList(hist, null);
            }
        } else {
            renderPlaylistsSection();
        }
    }

    private void renderPlaylistsSection() {
        if (selectedPlaylistName != null) {
            List<LibraryStore.Playlist> all = LibraryStore.loadPlaylists(this);
            LibraryStore.Playlist active = null;
            for (LibraryStore.Playlist p : all) {
                if (p.name.equals(selectedPlaylistName)) {
                    active = p;
                    break;
                }
            }
            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setPadding(0, dp(6), 0, 0);
            Button back = makePillButton("← All Playlists", false, v -> {
                selectedPlaylistName = null;
                renderCurrentTab();
            });
            top.addView(back, new LinearLayout.LayoutParams(0, dp(36), 1f));
            if (active != null && !active.tracks.isEmpty()) {
                top.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));
                final List<AudiusApi.Track> list = active.tracks;
                Button playAll = makePillButton("Play All (" + list.size() + ")", true,
                        v -> playQueue(list, 0));
                top.addView(playAll, new LinearLayout.LayoutParams(0, dp(36), 1f));
            }
            tabControlsContainer.addView(top);

            if (active == null || active.tracks.isEmpty()) {
                addEmptyMessage("This playlist is empty. Tap + on any track to add songs.");
            } else {
                showAudiusTrackList(active.tracks, active.name);
            }
            return;
        }

        Button createBtn = makePillButton("+ Create New Playlist", true, v -> promptCreatePlaylist());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(38));
        lp.topMargin = dp(8);
        tabControlsContainer.addView(createBtn, lp);

        List<LibraryStore.Playlist> playlists = LibraryStore.loadPlaylists(this);
        if (playlists.isEmpty()) {
            addEmptyMessage("No playlists yet. Create one above.");
            return;
        }
        for (LibraryStore.Playlist p : playlists) {
            LinearLayout card = makeCardRow();
            TextView info = new TextView(this);
            info.setText(p.name + "\n" + p.tracks.size() + " tracks");
            info.setTextColor(TEXT_PRIMARY);
            info.setTextSize(14);
            info.setOnClickListener(v -> {
                selectedPlaylistName = p.name;
                renderCurrentTab();
            });
            card.addView(info, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button del = makeControlButton("Del", v -> {
                LibraryStore.deletePlaylist(this, p.name);
                renderCurrentTab();
            });
            del.setTextColor(Color.parseColor("#FF6B6B"));
            card.addView(del, new LinearLayout.LayoutParams(dp(54), dp(36)));
            listContainer.addView(card);
        }
    }

    private void renderImportTab() {
        Button pickFile = makePillButton("Import Spotify ZIP / JSON", true, v -> {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            pick.setType("*/*");
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(pick, IMPORT_REQUEST);
        });
        tabControlsContainer.addView(pickFile, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(38)));

        if (imported.isEmpty()) {
            addEmptyMessage("No Spotify export imported yet.\nUse Spotify Account Privacy → Download your data.");
            return;
        }

        Set<String> playlistNames = new LinkedHashSet<>();
        playlistNames.add("All");
        for (SpotifyExport.Track t : imported) {
            playlistNames.add(t.playlist);
        }
        List<String> spinnerItems = new ArrayList<>(playlistNames);
        Spinner playlistSpinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_dropdown_item, spinnerItems);
        playlistSpinner.setAdapter(adapter);
        int selectedIdx = Math.max(0, spinnerItems.indexOf(selectedImportPlaylist));
        playlistSpinner.setSelection(selectedIdx, false);
        playlistSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                String chosen = spinnerItems.get(position);
                if (!chosen.equals(selectedImportPlaylist)) {
                    selectedImportPlaylist = chosen;
                    importVisibleLimit = IMPORT_PAGE_SIZE;
                    renderImportList(getFilterText());
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spLp.topMargin = dp(6);
        tabControlsContainer.addView(playlistSpinner, spLp);

        EditText filterInput = makeInput("Filter imported songs...");
        filterInput.setTag("import_filter");
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fLp.topMargin = dp(6);
        tabControlsContainer.addView(filterInput, fLp);

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setPadding(0, dp(6), 0, 0);

        Button applyFilter = makePillButton("Filter", false, v -> {
            importVisibleLimit = IMPORT_PAGE_SIZE;
            renderImportList(filterInput.getText().toString().trim());
        });
        Button scanBtn = makePillButton(scanningMatches ? "Scanning..." : "Scan 25", false,
                v -> scanVisibleMatches(filterInput.getText().toString().trim()));
        Button playMatchedBtn = makePillButton("Play Matched", true,
                v -> playAllMatched(filterInput.getText().toString().trim()));

        actionRow.addView(applyFilter, new LinearLayout.LayoutParams(0, dp(36), 1f));
        actionRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        actionRow.addView(scanBtn, new LinearLayout.LayoutParams(0, dp(36), 1f));
        actionRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        actionRow.addView(playMatchedBtn, new LinearLayout.LayoutParams(0, dp(36), 1.2f));
        tabControlsContainer.addView(actionRow);

        renderImportList("");
    }

    private String getFilterText() {
        View v = tabControlsContainer.findViewWithTag("import_filter");
        if (v instanceof EditText) {
            return ((EditText) v).getText().toString().trim();
        }
        return "";
    }

    private List<SpotifyExport.Track> getFilteredImports(String filter) {
        String norm = SpotifyExport.normalize(filter);
        List<SpotifyExport.Track> out = new ArrayList<>();
        for (SpotifyExport.Track t : imported) {
            if (!"All".equals(selectedImportPlaylist) && !t.playlist.equals(selectedImportPlaylist)) {
                continue;
            }
            if (!norm.isEmpty() && !SpotifyExport.normalize(t.title + " " + t.artist).contains(norm)) {
                continue;
            }
            out.add(t);
        }
        return out;
    }

    private void renderImportList(String filter) {
        listContainer.removeAllViews();
        List<SpotifyExport.Track> filtered = getFilteredImports(filter);
        int limit = Math.min(importVisibleLimit, filtered.size());
        int matchedCount = 0;
        for (SpotifyExport.Track t : filtered) {
            if (matchedCache.get(cacheKey(t)) != null) matchedCount++;
        }

        TextView summary = new TextView(this);
        summary.setText(filtered.size() + " songs in \"" + selectedImportPlaylist + "\" • "
                + matchedCount + " matched on Audius");
        summary.setTextColor(TEXT_SECONDARY);
        summary.setTextSize(12);
        summary.setPadding(dp(4), dp(4), dp(4), dp(8));
        listContainer.addView(summary);

        for (int i = 0; i < limit; i++) {
            SpotifyExport.Track item = filtered.get(i);
            AudiusApi.Track cached = matchedCache.get(cacheKey(item));

            LinearLayout card = makeCardRow();
            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);

            TextView tView = new TextView(this);
            tView.setText(item.title);
            tView.setTextColor(TEXT_PRIMARY);
            tView.setTextSize(14);
            tView.setTypeface(Typeface.DEFAULT_BOLD);
            textCol.addView(tView);

            TextView aView = new TextView(this);
            aView.setText(item.artist + " • " + item.playlist);
            aView.setTextColor(TEXT_SECONDARY);
            aView.setTextSize(12);
            textCol.addView(aView);

            card.addView(textCol, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView badge = new TextView(this);
            if (cached != null) {
                badge.setText("Playable");
                badge.setTextColor(ACCENT);
            } else {
                badge.setText("Find");
                badge.setTextColor(TEXT_SECONDARY);
            }
            badge.setTextSize(12);
            badge.setPadding(dp(8), 0, dp(4), 0);
            card.addView(badge);

            card.setOnClickListener(v -> {
                if (cached != null) {
                    playSingle(cached);
                } else {
                    findImportedTrack(item);
                }
            });
            listContainer.addView(card);
        }

        if (limit < filtered.size()) {
            Button more = makePillButton("Show more (" + (filtered.size() - limit) + " remaining)",
                    false, v -> {
                        importVisibleLimit += IMPORT_PAGE_SIZE;
                        renderImportList(filter);
                    });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
            lp.topMargin = dp(8);
            listContainer.addView(more, lp);
        }
    }

    private void scanVisibleMatches(String filter) {
        if (scanningMatches) return;
        List<SpotifyExport.Track> filtered = getFilteredImports(filter);
        List<SpotifyExport.Track> toScan = new ArrayList<>();
        for (SpotifyExport.Track t : filtered) {
            if (!matchedCache.containsKey(cacheKey(t))) {
                toScan.add(t);
                if (toScan.size() >= 25) break;
            }
        }
        if (toScan.isEmpty()) {
            headerStatus.setText("Visible songs are already scanned.");
            return;
        }
        scanningMatches = true;
        headerStatus.setText("Scanning " + toScan.size() + " songs on Audius...");
        worker.execute(() -> {
            int found = 0;
            for (int i = 0; i < toScan.size(); i++) {
                SpotifyExport.Track t = toScan.get(i);
                try {
                    AudiusApi.MatchResult res = AudiusApi.findMatches(t);
                    matchedCache.put(cacheKey(t), res.exact);
                    if (res.exact != null) found++;
                } catch (Exception ignored) {
                }
                int idx = i + 1;
                int f = found;
                runOnUiThread(() -> {
                    if (!isFinishing()) {
                        headerStatus.setText("Scanned " + idx + "/" + toScan.size()
                                + " (" + f + " exact matches)");
                    }
                });
            }
            scanningMatches = false;
            runOnUiThread(() -> {
                if (!isFinishing() && currentTab == Tab.IMPORT) {
                    renderImportList(getFilterText());
                }
            });
        });
    }

    private void playAllMatched(String filter) {
        List<SpotifyExport.Track> filtered = getFilteredImports(filter);
        List<AudiusApi.Track> playable = new ArrayList<>();
        for (SpotifyExport.Track t : filtered) {
            AudiusApi.Track match = matchedCache.get(cacheKey(t));
            if (match != null) playable.add(match);
        }
        if (playable.isEmpty()) {
            headerStatus.setText("No matched tracks yet. Tap 'Scan 25' or tap a song first.");
            return;
        }
        playQueue(playable, 0);
    }

    private void showAudiusTrackList(List<AudiusApi.Track> tracks, String removableFromPlaylist) {
        listContainer.removeAllViews();
        if (tracks.isEmpty()) {
            addEmptyMessage("No tracks to display.");
            return;
        }
        for (int i = 0; i < tracks.size(); i++) {
            final int index = i;
            AudiusApi.Track track = tracks.get(i);
            LinearLayout card = makeCardRow();

            ImageView art = new ImageView(this);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.setBackgroundColor(BG_DARK);
            ArtworkLoader.load(art, track.artworkUrl);
            card.addView(art, new LinearLayout.LayoutParams(dp(48), dp(48)));

            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);
            textCol.setPadding(dp(10), 0, dp(6), 0);

            TextView tView = new TextView(this);
            tView.setText(track.title);
            tView.setTextColor(TEXT_PRIMARY);
            tView.setTextSize(14);
            tView.setTypeface(Typeface.DEFAULT_BOLD);
            tView.setSingleLine(true);
            tView.setEllipsize(TextUtils.TruncateAt.END);
            textCol.addView(tView);

            String dur = track.durationSec > 0 ? " • " + formatMs(track.durationSec * 1000) : "";
            TextView aView = new TextView(this);
            aView.setText(track.artist + dur);
            aView.setTextColor(TEXT_SECONDARY);
            aView.setTextSize(12);
            aView.setSingleLine(true);
            aView.setEllipsize(TextUtils.TruncateAt.END);
            textCol.addView(aView);

            card.addView(textCol, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            boolean fav = LibraryStore.isFavorite(this, track.id);
            Button favBtn = makeControlButton(fav ? "♥" : "♡", v -> {
                boolean nowFav = LibraryStore.toggleFavorite(this, track);
                ((Button) v).setText(nowFav ? "♥" : "♡");
                ((Button) v).setTextColor(nowFav ? ACCENT : TEXT_SECONDARY);
                if (currentTab == Tab.LIBRARY && librarySection == LibrarySection.FAVORITES) {
                    renderCurrentTab();
                }
            });
            favBtn.setTextColor(fav ? ACCENT : TEXT_SECONDARY);
            card.addView(favBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));

            if (removableFromPlaylist != null) {
                Button remBtn = makeControlButton("✕", v -> {
                    LibraryStore.removeTrackFromPlaylist(this, removableFromPlaylist, track.id);
                    renderCurrentTab();
                });
                remBtn.setTextColor(Color.parseColor("#FF6B6B"));
                card.addView(remBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));
            } else {
                Button addBtn = makeControlButton("+", v -> promptAddToPlaylist(track));
                card.addView(addBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));
            }

            card.setOnClickListener(v -> playQueue(tracks, index));
            listContainer.addView(card);
        }
    }

    private void loadAudiusTracks(String query) {
        int current = ++requestId;
        headerStatus.setText(query.isEmpty() ? "Loading trending tracks..." : "Searching Audius...");
        worker.execute(() -> {
            try {
                List<AudiusApi.Track> tracks = AudiusApi.load(query);
                runOnUiThread(() -> {
                    if (current != requestId || isFinishing()) return;
                    discoverTracks = tracks;
                    if (currentTab == Tab.DISCOVER) {
                        showAudiusTrackList(discoverTracks, null);
                    }
                    headerStatus.setText(tracks.isEmpty() ? "No playable tracks found."
                            : tracks.size() + " tracks from Audius");
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (current == requestId && !isFinishing()) {
                        headerStatus.setText("Could not load Audius tracks. Check your connection.");
                    }
                });
            }
        });
    }

    private void findImportedTrack(SpotifyExport.Track source) {
        headerStatus.setText("Searching Audius for " + source.title + "...");
        worker.execute(() -> {
            try {
                AudiusApi.MatchResult res = AudiusApi.findMatches(source);
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    if (res.exact != null) {
                        matchedCache.put(cacheKey(source), res.exact);
                        playSingle(res.exact);
                        if (currentTab == Tab.IMPORT) renderImportList(getFilterText());
                    } else if (res.alternatives.isEmpty()) {
                        headerStatus.setText("No Audius match found for " + source.title + ".");
                    } else {
                        showAlternativeDialog(source, res.alternatives);
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (!isFinishing()) headerStatus.setText("Audius search unavailable.");
                });
            }
        });
    }

    private void showAlternativeDialog(SpotifyExport.Track source, List<AudiusApi.Track> options) {
        int count = Math.min(options.size(), 6);
        String[] labels = new String[count];
        for (int i = 0; i < count; i++) {
            AudiusApi.Track t = options.get(i);
            labels[i] = t.title + " — " + t.artist;
        }
        new AlertDialog.Builder(this)
                .setTitle("Closest Audius results for \"" + source.title + "\"")
                .setItems(labels, (dialog, which) -> {
                    AudiusApi.Track chosen = options.get(which);
                    matchedCache.put(cacheKey(source), chosen);
                    playSingle(chosen);
                    if (currentTab == Tab.IMPORT) renderImportList(getFilterText());
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void promptCreatePlaylist() {
        EditText input = new EditText(this);
        input.setHint("Playlist name");
        new AlertDialog.Builder(this)
                .setTitle("New Playlist")
                .setView(input)
                .setPositiveButton("Create", (d, w) -> {
                    LibraryStore.createPlaylist(this, input.getText().toString());
                    renderCurrentTab();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void promptAddToPlaylist(AudiusApi.Track track) {
        List<LibraryStore.Playlist> playlists = LibraryStore.loadPlaylists(this);
        if (playlists.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("No playlists yet")
                    .setMessage("Create a playlist first?")
                    .setPositiveButton("Create", (d, w) -> promptCreatePlaylist())
                    .setNegativeButton("Cancel", null)
                    .show();
            return;
        }
        String[] names = new String[playlists.size()];
        for (int i = 0; i < playlists.size(); i++) names[i] = playlists.get(i).name;
        new AlertDialog.Builder(this)
                .setTitle("Add to playlist")
                .setItems(names, (d, which) -> {
                    LibraryStore.addTrackToPlaylist(this, names[which], track);
                    headerStatus.setText("Added \"" + track.title + "\" to " + names[which]);
                })
                .show();
    }

    private void playSingle(AudiusApi.Track track) {
        LibraryStore.recordHistory(this, track);
        Intent intent = new Intent(this, PlaybackService.class);
        intent.setAction(PlaybackService.ACTION_PLAY);
        intent.putExtra(PlaybackService.EXTRA_TRACK_ID, track.id);
        intent.putExtra(PlaybackService.EXTRA_TITLE, track.title);
        intent.putExtra(PlaybackService.EXTRA_ARTIST, track.artist);
        intent.putExtra(PlaybackService.EXTRA_ARTWORK, track.artworkUrl);
        startForegroundService(intent);
        headerStatus.setText("Loading " + track.title + "...");
    }

    private void playQueue(List<AudiusApi.Track> tracks, int startIndex) {
        if (tracks.isEmpty()) return;
        int offset = Math.max(0, startIndex - MAX_QUEUE_SIZE / 2);
        int end = Math.min(tracks.size(), offset + MAX_QUEUE_SIZE);
        ArrayList<String> ids = new ArrayList<>();
        ArrayList<String> titles = new ArrayList<>();
        ArrayList<String> artists = new ArrayList<>();
        ArrayList<String> artworks = new ArrayList<>();
        for (int i = offset; i < end; i++) {
            AudiusApi.Track t = tracks.get(i);
            ids.add(t.id);
            titles.add(t.title);
            artists.add(t.artist);
            artworks.add(t.artworkUrl);
        }
        int adjustedIndex = Math.max(0, Math.min(startIndex - offset, ids.size() - 1));
        LibraryStore.recordHistory(this, tracks.get(startIndex));

        Intent intent = new Intent(this, PlaybackService.class);
        intent.setAction(PlaybackService.ACTION_PLAY_QUEUE);
        intent.putStringArrayListExtra(PlaybackService.EXTRA_IDS, ids);
        intent.putStringArrayListExtra(PlaybackService.EXTRA_TITLES, titles);
        intent.putStringArrayListExtra(PlaybackService.EXTRA_ARTISTS, artists);
        intent.putStringArrayListExtra(PlaybackService.EXTRA_ARTWORKS, artworks);
        intent.putExtra(PlaybackService.EXTRA_INDEX, adjustedIndex);
        startForegroundService(intent);
        headerStatus.setText("Loading " + tracks.get(startIndex).title + "...");
    }

    private void sendPlaybackAction(String action) {
        Intent intent = new Intent(this, PlaybackService.class);
        intent.setAction(action);
        startService(intent);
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
                    navImport.setText(saved.isEmpty() ? "Import" : "Import (" + saved.size() + ")");
                    if (currentTab == Tab.IMPORT) renderCurrentTab();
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
        headerStatus.setText("Reading Spotify export...");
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
                    selectedImportPlaylist = "All";
                    importVisibleLimit = IMPORT_PAGE_SIZE;
                    navImport.setText("Import (" + tracks.size() + ")");
                    headerStatus.setText("Imported " + tracks.size() + " songs.");
                    switchTab(Tab.IMPORT);
                });
            } catch (Exception error) {
                runOnUiThread(() -> headerStatus.setText("Import failed: " + error.getMessage()));
            }
        });
    }

    private LinearLayout makeCardRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(8), dp(8), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(BG_SURFACE);
        bg.setCornerRadius(dp(10));
        row.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        row.setLayoutParams(lp);
        return row;
    }

    private EditText makeInput(String hint) {
        EditText edit = new EditText(this);
        edit.setSingleLine(true);
        edit.setHint(hint);
        edit.setHintTextColor(TEXT_SECONDARY);
        edit.setTextColor(TEXT_PRIMARY);
        edit.setTextSize(14);
        edit.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(BG_SURFACE);
        bg.setCornerRadius(dp(8));
        edit.setBackground(bg);
        return edit;
    }

    private Button makePillButton(String text, boolean primary, View.OnClickListener listener) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextSize(13);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setTextColor(primary ? Color.BLACK : TEXT_PRIMARY);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(primary ? ACCENT : BG_SURFACE);
        bg.setCornerRadius(dp(18));
        btn.setBackground(bg);
        btn.setOnClickListener(listener);
        return btn;
    }

    private Button makeControlButton(String text, View.OnClickListener listener) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextSize(12);
        btn.setTextColor(TEXT_PRIMARY);
        btn.setBackgroundColor(Color.TRANSPARENT);
        btn.setPadding(0, 0, 0, 0);
        btn.setOnClickListener(listener);
        return btn;
    }

    private void addEmptyMessage(String text) {
        TextView msg = new TextView(this);
        msg.setText(text);
        msg.setTextColor(TEXT_SECONDARY);
        msg.setTextSize(14);
        msg.setPadding(dp(8), dp(24), dp(8), dp(24));
        msg.setGravity(Gravity.CENTER);
        listContainer.addView(msg);
    }

    private static String cacheKey(SpotifyExport.Track t) {
        return SpotifyExport.normalize(t.title) + "|" + SpotifyExport.normalize(t.artist);
    }

    private static String formatMs(int ms) {
        int totalSec = Math.max(0, ms / 1000);
        int min = totalSec / 60;
        int sec = totalSec % 60;
        return String.format(Locale.ROOT, "%d:%02d", min, sec);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(playbackUpdates);
        worker.shutdownNow();
        super.onDestroy();
    }
}

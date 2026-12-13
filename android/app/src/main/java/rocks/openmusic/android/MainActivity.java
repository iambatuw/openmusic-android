package rocks.openmusic.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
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

/** Spotify-inspired dark-themed Audius player with full-screen player and library. */
public final class MainActivity extends Activity {
    private static final int IMPORT_REQUEST = 1;
    private static final String IMPORT_FILE = "imported-songs.json";
    private static final int IMPORT_PAGE_SIZE = 100;
    private static final int MAX_QUEUE_SIZE = 150;

    private static final int ACCENT = Color.parseColor("#1ED760");
    private static final int TEXT_PRIMARY = Color.parseColor("#FFFFFF");
    private static final int TEXT_SECONDARY = Color.parseColor("#B3B3B3");

    private enum Tab { HOME, SEARCH, LIBRARY, IMPORT }
    private enum LibrarySection { FAVORITES, HISTORY, PLAYLISTS }

    private final ExecutorService worker = Executors.newFixedThreadPool(2);
    private final Map<String, AudiusApi.Track> matchedCache = new LinkedHashMap<>();

    private Tab currentTab = Tab.HOME;
    private LibrarySection librarySection = LibrarySection.FAVORITES;
    private String selectedPlaylistName = null;
    private String selectedImportPlaylist = "All";
    private String lastSearchQuery = "";
    private int importVisibleLimit = IMPORT_PAGE_SIZE;
    private int requestId = 0;
    private boolean scanningMatches = false;
    private boolean isSeeking = false;
    private boolean isPlayingNow = false;

    private AudiusApi.Track activeTrack = null;
    private List<AudiusApi.Track> turkishTracks = new ArrayList<>();
    private List<AudiusApi.Track> trendingTracks = new ArrayList<>();
    private List<AudiusApi.Track> searchResults = new ArrayList<>();
    private List<SpotifyExport.Track> imported = new ArrayList<>();

    private TextView headerTitle;
    private TextView headerBadge;
    private LinearLayout tabControls;
    private LinearLayout contentContainer;

    private View miniPlayer;
    private ImageView miniArtwork;
    private TextView miniTitle;
    private TextView miniArtist;
    private ImageButton miniPlayPause;
    private ProgressBar miniProgress;

    private View nowPlayingOverlay;
    private ImageView npArtwork;
    private TextView npTitle;
    private TextView npArtist;
    private ImageButton npFav;
    private SeekBar npSeek;
    private TextView npTimeCurrent;
    private TextView npTimeTotal;
    private ImageButton npShuffle;
    private ImageButton npPlayPause;
    private ImageButton npRepeat;

    private ImageView navHomeIcon, navSearchIcon, navLibraryIcon, navImportIcon;
    private TextView navHomeLabel, navSearchLabel, navLibraryLabel, navImportLabel;

    private final BroadcastReceiver playbackUpdates = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String msg = intent.getStringExtra(PlaybackService.EXTRA_MESSAGE);
            if (msg != null && !msg.isEmpty()) {
                headerBadge.setText(isPlayingNow ? "Playing" : NativeCore.safeVersion() + " • Ad-Free");
            }

            String trackId = intent.getStringExtra(PlaybackService.EXTRA_TRACK_ID);
            String title = intent.getStringExtra(PlaybackService.EXTRA_TITLE);
            String artist = intent.getStringExtra(PlaybackService.EXTRA_ARTIST);
            String artwork = intent.getStringExtra(PlaybackService.EXTRA_ARTWORK);
            isPlayingNow = intent.getBooleanExtra(PlaybackService.EXTRA_PLAYING, false);
            int posMs = intent.getIntExtra(PlaybackService.EXTRA_POSITION_MS, 0);
            int durMs = intent.getIntExtra(PlaybackService.EXTRA_DURATION_MS, 0);
            boolean shuffle = intent.getBooleanExtra(PlaybackService.EXTRA_SHUFFLE, false);
            int repeat = intent.getIntExtra(PlaybackService.EXTRA_REPEAT, PlaybackService.REPEAT_OFF);

            if (trackId != null && !trackId.isEmpty() && title != null) {
                activeTrack = new AudiusApi.Track(
                        trackId, title, artist == null ? "" : artist,
                        "https://audius.co", artwork == null ? "" : artwork, durMs / 1000);
            }

            if (title != null && !title.isEmpty()) {
                miniTitle.setText(title);
                npTitle.setText(title);
            }
            if (artist != null && !artist.isEmpty()) {
                miniArtist.setText(artist);
                npArtist.setText(artist);
            }
            if (artwork != null && !artwork.equals(miniArtwork.getTag())) {
                ArtworkLoader.load(miniArtwork, artwork);
                ArtworkLoader.load(npArtwork, artwork);
            }

            int playRes = isPlayingNow ? R.drawable.ic_pause : R.drawable.ic_play;
            miniPlayPause.setImageResource(playRes);
            npPlayPause.setImageResource(playRes);
            headerBadge.setText(isPlayingNow ? "Playing" : NativeCore.safeVersion() + " • Ad-Free");

            npShuffle.setColorFilter(shuffle ? ACCENT : TEXT_SECONDARY);
            npRepeat.setColorFilter(repeat == PlaybackService.REPEAT_OFF ? TEXT_SECONDARY : ACCENT);
            npRepeat.setAlpha(repeat == PlaybackService.REPEAT_ONE ? 1.0f : 0.85f);

            if (activeTrack != null) {
                boolean fav = LibraryStore.isFavorite(MainActivity.this, activeTrack.id);
                npFav.setImageResource(fav ? R.drawable.ic_heart_filled : R.drawable.ic_heart_outline);
            }

            int safeMax = Math.max(1, durMs);
            int safePos = Math.max(0, Math.min(posMs, safeMax));
            miniProgress.setMax(safeMax);
            miniProgress.setProgress(safePos);
            if (!isSeeking) {
                npSeek.setMax(safeMax);
                npSeek.setProgress(safePos);
                npTimeCurrent.setText(formatMs(posMs));
            }
            npTimeTotal.setText(formatMs(durMs));
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_main);

        IntentFilter filter = new IntentFilter(PlaybackService.ACTION_STATE);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(playbackUpdates, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(playbackUpdates, filter);
        }

        bindViews();
        applySystemInsets();
        setupNavigation();
        setupPlayerControls();

        switchTab(Tab.HOME);
        headerBadge.setText(NativeCore.safeVersion() + " • Ad-Free");
        loadTurkishMusic();
        loadTrending();
        loadSavedImport();
        sendPlaybackAction(PlaybackService.ACTION_REQUEST_STATE);
    }

    private void bindViews() {
        headerTitle = findViewById(R.id.headerTitle);
        headerBadge = findViewById(R.id.headerBadge);
        tabControls = findViewById(R.id.tabControls);
        contentContainer = findViewById(R.id.contentContainer);

        miniPlayer = findViewById(R.id.miniPlayer);
        miniArtwork = findViewById(R.id.miniArtwork);
        miniTitle = findViewById(R.id.miniTitle);
        miniArtist = findViewById(R.id.miniArtist);
        miniPlayPause = findViewById(R.id.miniPlayPause);
        miniProgress = findViewById(R.id.miniProgress);

        nowPlayingOverlay = findViewById(R.id.nowPlayingOverlay);
        npArtwork = findViewById(R.id.npArtwork);
        npTitle = findViewById(R.id.npTitle);
        npArtist = findViewById(R.id.npArtist);
        npFav = findViewById(R.id.npFav);
        npSeek = findViewById(R.id.npSeek);
        npTimeCurrent = findViewById(R.id.npTimeCurrent);
        npTimeTotal = findViewById(R.id.npTimeTotal);
        npShuffle = findViewById(R.id.npShuffle);
        npPlayPause = findViewById(R.id.npPlayPause);
        npRepeat = findViewById(R.id.npRepeat);

        navHomeIcon = findViewById(R.id.navHomeIcon);
        navSearchIcon = findViewById(R.id.navSearchIcon);
        navLibraryIcon = findViewById(R.id.navLibraryIcon);
        navImportIcon = findViewById(R.id.navImportIcon);
        navHomeLabel = findViewById(R.id.navHomeLabel);
        navSearchLabel = findViewById(R.id.navSearchLabel);
        navLibraryLabel = findViewById(R.id.navLibraryLabel);
        navImportLabel = findViewById(R.id.navImportLabel);
    }

    private void applySystemInsets() {
        View mainShell = findViewById(R.id.mainShell);
        View root = findViewById(R.id.rootContainer);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top = insets.getSystemWindowInsetTop();
            int bottom = insets.getSystemWindowInsetBottom();
            mainShell.setPadding(0, top, 0, bottom);
            nowPlayingOverlay.setPadding(dp(20), top + dp(16), dp(20), bottom + dp(16));
            return insets.consumeSystemWindowInsets();
        });
    }

    private void setupNavigation() {
        findViewById(R.id.navHome).setOnClickListener(v -> switchTab(Tab.HOME));
        findViewById(R.id.navSearch).setOnClickListener(v -> switchTab(Tab.SEARCH));
        findViewById(R.id.navLibrary).setOnClickListener(v -> switchTab(Tab.LIBRARY));
        findViewById(R.id.navImport).setOnClickListener(v -> switchTab(Tab.IMPORT));
    }

    private void setupPlayerControls() {
        miniPlayer.setOnClickListener(v -> nowPlayingOverlay.setVisibility(View.VISIBLE));
        findViewById(R.id.npClose).setOnClickListener(v -> nowPlayingOverlay.setVisibility(View.GONE));

        View.OnClickListener togglePlay = v -> sendPlaybackAction(
                isPlayingNow ? PlaybackService.ACTION_PAUSE : PlaybackService.ACTION_RESUME);
        miniPlayPause.setOnClickListener(togglePlay);
        npPlayPause.setOnClickListener(togglePlay);

        findViewById(R.id.miniPrev).setOnClickListener(v -> sendPlaybackAction(PlaybackService.ACTION_PREV));
        findViewById(R.id.miniNext).setOnClickListener(v -> sendPlaybackAction(PlaybackService.ACTION_NEXT));
        findViewById(R.id.npPrev).setOnClickListener(v -> sendPlaybackAction(PlaybackService.ACTION_PREV));
        findViewById(R.id.npNext).setOnClickListener(v -> sendPlaybackAction(PlaybackService.ACTION_NEXT));
        npShuffle.setOnClickListener(v -> sendPlaybackAction(PlaybackService.ACTION_TOGGLE_SHUFFLE));
        npRepeat.setOnClickListener(v -> sendPlaybackAction(PlaybackService.ACTION_TOGGLE_REPEAT));

        npFav.setOnClickListener(v -> {
            if (activeTrack == null) return;
            boolean fav = LibraryStore.toggleFavorite(this, activeTrack);
            npFav.setImageResource(fav ? R.drawable.ic_heart_filled : R.drawable.ic_heart_outline);
            if (currentTab == Tab.HOME || currentTab == Tab.LIBRARY) renderCurrentTab();
        });

        findViewById(R.id.npAddPlaylist).setOnClickListener(v -> {
            if (activeTrack != null) promptAddToPlaylist(activeTrack);
        });

        npSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) npTimeCurrent.setText(formatMs(progress));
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
    }

    private void switchTab(Tab tab) {
        currentTab = tab;
        setNavHighlight(navHomeIcon, navHomeLabel, tab == Tab.HOME);
        setNavHighlight(navSearchIcon, navSearchLabel, tab == Tab.SEARCH);
        setNavHighlight(navLibraryIcon, navLibraryLabel, tab == Tab.LIBRARY);
        setNavHighlight(navImportIcon, navImportLabel, tab == Tab.IMPORT);
        renderCurrentTab();
    }

    private void setNavHighlight(ImageView icon, TextView label, boolean active) {
        int color = active ? TEXT_PRIMARY : TEXT_SECONDARY;
        icon.setColorFilter(active ? ACCENT : TEXT_SECONDARY);
        label.setTextColor(color);
        label.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    }

    private void renderCurrentTab() {
        tabControls.removeAllViews();
        contentContainer.removeAllViews();
        if (currentTab == Tab.HOME) {
            headerTitle.setText("Good evening");
            renderHomeTab();
        } else if (currentTab == Tab.SEARCH) {
            headerTitle.setText("Search");
            renderSearchTab();
        } else if (currentTab == Tab.LIBRARY) {
            headerTitle.setText("Your Library");
            renderLibraryTab();
        } else {
            headerTitle.setText("Spotify Import");
            renderImportTab();
        }
    }

    private void renderHomeTab() {
        // 2x2 Spotify-style quick-access grid
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.addView(makeQuickTile("Liked Songs", "#5038A0", R.drawable.ic_heart_filled, v -> {
            librarySection = LibrarySection.FAVORITES;
            switchTab(Tab.LIBRARY);
        }), new LinearLayout.LayoutParams(0, dp(52), 1f));
        row1.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));
        row1.addView(makeQuickTile("Recent Plays", "#1E6B52", R.drawable.ic_play, v -> {
            librarySection = LibrarySection.HISTORY;
            switchTab(Tab.LIBRARY);
        }), new LinearLayout.LayoutParams(0, dp(52), 1f));
        contentContainer.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        r2Lp.topMargin = dp(8);
        row2.addView(makeQuickTile("Playlists", "#8D3B72", R.drawable.ic_library, v -> {
            librarySection = LibrarySection.PLAYLISTS;
            selectedPlaylistName = null;
            switchTab(Tab.LIBRARY);
        }), new LinearLayout.LayoutParams(0, dp(52), 1f));
        row2.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));
        row2.addView(makeQuickTile("Spotify ZIP", "#1D4E89", R.drawable.ic_import, v -> switchTab(Tab.IMPORT)),
                new LinearLayout.LayoutParams(0, dp(52), 1f));
        contentContainer.addView(row2, r2Lp);

        LayoutInflater inflater = LayoutInflater.from(this);

        if (!turkishTracks.isEmpty()) {
            addSectionHeader("Turkish Music");
            HorizontalScrollView tScroll = new HorizontalScrollView(this);
            tScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout tCarousel = new LinearLayout(this);
            tCarousel.setOrientation(LinearLayout.HORIZONTAL);
            int tCount = Math.min(12, turkishTracks.size());
            for (int i = 0; i < tCount; i++) {
                final int idx = i;
                AudiusApi.Track t = turkishTracks.get(i);
                View card = inflater.inflate(R.layout.item_trending_card, tCarousel, false);
                ArtworkLoader.load(card.findViewById(R.id.cardArtwork), t.artworkUrl);
                ((TextView) card.findViewById(R.id.cardTitle)).setText(t.title);
                ((TextView) card.findViewById(R.id.cardArtist)).setText(t.artist);
                card.setOnClickListener(v -> playQueue(turkishTracks, idx));
                tCarousel.addView(card);
            }
            tScroll.addView(tCarousel);
            contentContainer.addView(tScroll);
        }

        if (trendingTracks.isEmpty()) {
            addSectionHeader("Trending on Audius");
            addEmptyMessage("Loading tracks...");
            return;
        }

        // Horizontal carousel for top trending
        addSectionHeader("Trending Now");
        HorizontalScrollView hScroll = new HorizontalScrollView(this);
        hScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout carousel = new LinearLayout(this);
        carousel.setOrientation(LinearLayout.HORIZONTAL);
        int topCount = Math.min(10, trendingTracks.size());
        for (int i = 0; i < topCount; i++) {
            final int idx = i;
            AudiusApi.Track t = trendingTracks.get(i);
            View card = inflater.inflate(R.layout.item_trending_card, carousel, false);
            ArtworkLoader.load(card.findViewById(R.id.cardArtwork), t.artworkUrl);
            ((TextView) card.findViewById(R.id.cardTitle)).setText(t.title);
            ((TextView) card.findViewById(R.id.cardArtist)).setText(t.artist);
            card.setOnClickListener(v -> playQueue(trendingTracks, idx));
            carousel.addView(card);
        }
        hScroll.addView(carousel);
        contentContainer.addView(hScroll);

        addSectionHeader("Popular Tracks");
        addTrackRows(trendingTracks, null);
    }

    private void renderSearchTab() {
        LinearLayout searchBox = new LinearLayout(this);
        searchBox.setOrientation(LinearLayout.HORIZONTAL);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setBackgroundResource(R.drawable.bg_search_bar);
        searchBox.setPadding(dp(12), dp(4), dp(8), dp(4));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_search);
        icon.setColorFilter(Color.parseColor("#121212"));
        searchBox.addView(icon, new LinearLayout.LayoutParams(dp(20), dp(20)));

        EditText searchInput = new EditText(this);
        searchInput.setSingleLine(true);
        searchInput.setText(lastSearchQuery);
        searchInput.setHint("Artists, songs, or genres");
        searchInput.setHintTextColor(Color.parseColor("#666666"));
        searchInput.setTextColor(Color.parseColor("#121212"));
        searchInput.setTextSize(14);
        searchInput.setBackgroundColor(Color.TRANSPARENT);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setPadding(dp(10), dp(8), dp(8), dp(8));

        Runnable doSearch = () -> {
            String q = searchInput.getText().toString().trim();
            lastSearchQuery = q;
            hideKeyboard(searchInput);
            performSearch(q);
        };

        searchInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || actionId == EditorInfo.IME_ACTION_DONE
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN)) {
                doSearch.run();
                return true;
            }
            return false;
        });

        searchBox.addView(searchInput, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView goBtn = new TextView(this);
        goBtn.setText("Search");
        goBtn.setTextColor(Color.parseColor("#121212"));
        goBtn.setTextSize(13);
        goBtn.setTypeface(Typeface.DEFAULT_BOLD);
        goBtn.setPadding(dp(10), dp(6), dp(8), dp(6));
        goBtn.setOnClickListener(v -> doSearch.run());
        searchBox.addView(goBtn);

        tabControls.addView(searchBox);

        // Quick genre chips
        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.setPadding(0, dp(10), 0, 0);
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        String[] genres = {"Türkçe", "Türkçe Pop", "Türkçe Rap", "Anadolu Rock", "Electronic", "Hip-Hop", "Lo-Fi"};
        for (String g : genres) {
            TextView chip = makeChip(g, g.equalsIgnoreCase(lastSearchQuery), v -> {
                lastSearchQuery = g;
                searchInput.setText(g);
                hideKeyboard(searchInput);
                performSearch(g);
            });
            chips.addView(chip);
        }
        chipScroll.addView(chips);
        tabControls.addView(chipScroll);

        if (searchResults.isEmpty()) {
            addEmptyMessage(lastSearchQuery.isEmpty()
                    ? "Search Audius or tap a genre above."
                    : "No playable tracks found for \"" + lastSearchQuery + "\".");
        } else {
            addTrackRows(searchResults, null);
        }
    }

    private void renderLibraryTab() {
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.addView(makeChip("Favorites", librarySection == LibrarySection.FAVORITES, v -> {
            librarySection = LibrarySection.FAVORITES;
            selectedPlaylistName = null;
            renderCurrentTab();
        }));
        chips.addView(makeChip("History", librarySection == LibrarySection.HISTORY, v -> {
            librarySection = LibrarySection.HISTORY;
            selectedPlaylistName = null;
            renderCurrentTab();
        }));
        chips.addView(makeChip("Playlists", librarySection == LibrarySection.PLAYLISTS, v -> {
            librarySection = LibrarySection.PLAYLISTS;
            selectedPlaylistName = null;
            renderCurrentTab();
        }));
        tabControls.addView(chips);

        if (librarySection == LibrarySection.FAVORITES) {
            List<AudiusApi.Track> favs = LibraryStore.loadFavorites(this);
            if (favs.isEmpty()) {
                addEmptyMessage("No liked songs yet. Tap ♡ on any track.");
            } else {
                addPlayAllBanner(favs, "Liked Songs (" + favs.size() + ")");
                addTrackRows(favs, null);
            }
        } else if (librarySection == LibrarySection.HISTORY) {
            List<AudiusApi.Track> hist = LibraryStore.loadHistory(this);
            if (hist.isEmpty()) {
                addEmptyMessage("Your recently played tracks will appear here.");
            } else {
                addPlayAllBanner(hist, "Recently Played (" + hist.size() + ")");
                addTrackRows(hist, null);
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
            top.setPadding(0, dp(8), 0, 0);
            top.addView(makeChip("← Back", false, v -> {
                selectedPlaylistName = null;
                renderCurrentTab();
            }));
            if (active != null && !active.tracks.isEmpty()) {
                final List<AudiusApi.Track> list = active.tracks;
                top.addView(makeChip("Play All (" + list.size() + ")", true, v -> playQueue(list, 0)));
            }
            tabControls.addView(top);

            addSectionHeader(selectedPlaylistName);
            if (active == null || active.tracks.isEmpty()) {
                addEmptyMessage("This playlist is empty. Tap + on any track to add songs.");
            } else {
                addTrackRows(active.tracks, active.name);
            }
            return;
        }

        TextView createBtn = makePillAction("+ Create Playlist", true, v -> promptCreatePlaylist());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        lp.topMargin = dp(8);
        tabControls.addView(createBtn, lp);

        List<LibraryStore.Playlist> playlists = LibraryStore.loadPlaylists(this);
        if (playlists.isEmpty()) {
            addEmptyMessage("No playlists yet. Create one above.");
            return;
        }
        for (LibraryStore.Playlist p : playlists) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackgroundResource(R.drawable.bg_card);
            card.setPadding(dp(14), dp(12), dp(12), dp(12));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.bottomMargin = dp(8);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(this);
            name.setText(p.name);
            name.setTextColor(TEXT_PRIMARY);
            name.setTextSize(15);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            col.addView(name);

            TextView count = new TextView(this);
            count.setText(p.tracks.size() + " tracks");
            count.setTextColor(TEXT_SECONDARY);
            count.setTextSize(12);
            col.addView(count);

            col.setOnClickListener(v -> {
                selectedPlaylistName = p.name;
                renderCurrentTab();
            });
            card.addView(col, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView del = new TextView(this);
            del.setText("Delete");
            del.setTextColor(Color.parseColor("#FF6B6B"));
            del.setTextSize(12);
            del.setPadding(dp(10), dp(6), dp(4), dp(6));
            del.setOnClickListener(v -> {
                LibraryStore.deletePlaylist(this, p.name);
                renderCurrentTab();
            });
            card.addView(del);
            contentContainer.addView(card, cLp);
        }
    }

    private void renderImportTab() {
        TextView pickFile = makePillAction("Import Spotify ZIP / JSON", true, v -> {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            pick.setType("*/*");
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(pick, IMPORT_REQUEST);
        });
        tabControls.addView(pickFile, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));

        if (imported.isEmpty()) {
            addEmptyMessage("No Spotify export imported yet.\nGo to Spotify Account Privacy → Download your data.");
            return;
        }

        Set<String> playlistNames = new LinkedHashSet<>();
        playlistNames.add("All");
        for (SpotifyExport.Track t : imported) playlistNames.add(t.playlist);
        List<String> spinnerItems = new ArrayList<>(playlistNames);
        Spinner playlistSpinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_dropdown_item, spinnerItems);
        playlistSpinner.setAdapter(adapter);
        playlistSpinner.setSelection(Math.max(0, spinnerItems.indexOf(selectedImportPlaylist)), false);
        playlistSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                String chosen = spinnerItems.get(position);
                if (!chosen.equals(selectedImportPlaylist)) {
                    selectedImportPlaylist = chosen;
                    importVisibleLimit = IMPORT_PAGE_SIZE;
                    renderImportList(getImportFilterText());
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spLp.topMargin = dp(8);
        tabControls.addView(playlistSpinner, spLp);

        EditText filterInput = new EditText(this);
        filterInput.setTag("import_filter");
        filterInput.setSingleLine(true);
        filterInput.setHint("Filter imported songs (press Enter)");
        filterInput.setHintTextColor(TEXT_SECONDARY);
        filterInput.setTextColor(TEXT_PRIMARY);
        filterInput.setTextSize(14);
        filterInput.setBackgroundResource(R.drawable.bg_card);
        filterInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        filterInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        filterInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN)) {
                importVisibleLimit = IMPORT_PAGE_SIZE;
                hideKeyboard(filterInput);
                renderImportList(filterInput.getText().toString().trim());
                return true;
            }
            return false;
        });
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fLp.topMargin = dp(8);
        tabControls.addView(filterInput, fLp);

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setPadding(0, dp(8), 0, 0);

        TextView scanBtn = makePillAction(scanningMatches ? "Scanning..." : "Scan 25", false,
                v -> scanVisibleMatches(filterInput.getText().toString().trim()));
        TextView playMatchedBtn = makePillAction("Play Matched", true,
                v -> playAllMatched(filterInput.getText().toString().trim()));

        actionRow.addView(scanBtn, new LinearLayout.LayoutParams(0, dp(38), 1f));
        actionRow.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));
        actionRow.addView(playMatchedBtn, new LinearLayout.LayoutParams(0, dp(38), 1.2f));
        tabControls.addView(actionRow);

        renderImportList("");
    }

    private String getImportFilterText() {
        View v = tabControls.findViewWithTag("import_filter");
        return v instanceof EditText ? ((EditText) v).getText().toString().trim() : "";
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
        contentContainer.removeAllViews();
        List<SpotifyExport.Track> filtered = getFilteredImports(filter);
        int limit = Math.min(importVisibleLimit, filtered.size());
        int matchedCount = 0;
        for (SpotifyExport.Track t : filtered) {
            if (matchedCache.get(cacheKey(t)) != null) matchedCount++;
        }

        TextView summary = new TextView(this);
        summary.setText(filtered.size() + " songs • " + matchedCount + " matched on Audius");
        summary.setTextColor(TEXT_SECONDARY);
        summary.setTextSize(12);
        summary.setPadding(0, dp(4), 0, dp(8));
        contentContainer.addView(summary);

        for (int i = 0; i < limit; i++) {
            SpotifyExport.Track item = filtered.get(i);
            AudiusApi.Track cached = matchedCache.get(cacheKey(item));

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackgroundResource(R.drawable.bg_card);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(6);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);

            TextView tView = new TextView(this);
            tView.setText(item.title);
            tView.setTextColor(TEXT_PRIMARY);
            tView.setTextSize(14);
            tView.setTypeface(Typeface.DEFAULT_BOLD);
            tView.setMaxLines(1);
            tView.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(tView);

            TextView aView = new TextView(this);
            aView.setText(item.artist + " • " + item.playlist);
            aView.setTextColor(TEXT_SECONDARY);
            aView.setTextSize(12);
            aView.setMaxLines(1);
            aView.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(aView);

            card.addView(col, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView badge = new TextView(this);
            badge.setText(cached != null ? "Play" : "Find");
            badge.setTextColor(cached != null ? ACCENT : TEXT_SECONDARY);
            badge.setTextSize(12);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setPadding(dp(10), 0, 0, 0);
            card.addView(badge);

            card.setOnClickListener(v -> {
                if (cached != null) playSingle(cached);
                else findImportedTrack(item);
            });
            contentContainer.addView(card, lp);
        }

        if (limit < filtered.size()) {
            TextView more = makePillAction("Load more (" + (filtered.size() - limit) + " left)",
                    false, v -> {
                        importVisibleLimit += IMPORT_PAGE_SIZE;
                        renderImportList(filter);
                    });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
            lp.topMargin = dp(8);
            contentContainer.addView(more, lp);
        }
    }

    private void addTrackRows(List<AudiusApi.Track> tracks, String removableFromPlaylist) {
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < tracks.size(); i++) {
            final int index = i;
            AudiusApi.Track track = tracks.get(i);
            View row = inflater.inflate(R.layout.item_track, contentContainer, false);

            ArtworkLoader.load(row.findViewById(R.id.trackArtwork), track.artworkUrl);
            ((TextView) row.findViewById(R.id.trackTitle)).setText(track.title);
            String dur = track.durationSec > 0 ? " • " + formatMs(track.durationSec * 1000) : "";
            ((TextView) row.findViewById(R.id.trackSubtitle)).setText(track.artist + dur);

            ImageButton favBtn = row.findViewById(R.id.trackFav);
            boolean fav = LibraryStore.isFavorite(this, track.id);
            favBtn.setImageResource(fav ? R.drawable.ic_heart_filled : R.drawable.ic_heart_outline);
            favBtn.setOnClickListener(v -> {
                boolean nowFav = LibraryStore.toggleFavorite(this, track);
                favBtn.setImageResource(nowFav ? R.drawable.ic_heart_filled : R.drawable.ic_heart_outline);
                if (currentTab == Tab.LIBRARY && librarySection == LibrarySection.FAVORITES) {
                    renderCurrentTab();
                }
            });

            ImageButton actionBtn = row.findViewById(R.id.trackAction);
            if (removableFromPlaylist != null) {
                actionBtn.setImageResource(android.R.drawable.ic_menu_close_clear_cancel);
                actionBtn.setOnClickListener(v -> {
                    LibraryStore.removeTrackFromPlaylist(this, removableFromPlaylist, track.id);
                    renderCurrentTab();
                });
            } else {
                actionBtn.setImageResource(R.drawable.ic_add);
                actionBtn.setOnClickListener(v -> promptAddToPlaylist(track));
            }

            row.setOnClickListener(v -> playQueue(tracks, index));
            contentContainer.addView(row);
        }
    }

    private void loadTrending() {
        worker.execute(() -> {
            try {
                List<AudiusApi.Track> tracks = AudiusApi.load("");
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    trendingTracks = tracks;
                    if (currentTab == Tab.HOME) renderCurrentTab();
                });
            } catch (Exception ignored) {
                runOnUiThread(() -> {
                    if (!isFinishing() && currentTab == Tab.HOME && trendingTracks.isEmpty()) {
                        contentContainer.removeAllViews();
                        renderHomeTab();
                    }
                });
            }
        });
    }

    private void loadTurkishMusic() {
        worker.execute(() -> {
            List<AudiusApi.Track> combined = new ArrayList<>();
            Set<String> seen = new LinkedHashSet<>();
            for (String q : new String[]{"turkce", "turkish", "turkish pop"}) {
                try {
                    for (AudiusApi.Track t : AudiusApi.load(q)) {
                        if (seen.add(t.id)) combined.add(t);
                    }
                } catch (Exception ignored) {
                }
            }
            runOnUiThread(() -> {
                if (isFinishing()) return;
                turkishTracks = combined;
                if (currentTab == Tab.HOME) renderCurrentTab();
            });
        });
    }

    private void performSearch(String query) {
        if (query.isEmpty()) {
            searchResults.clear();
            if (currentTab == Tab.SEARCH) renderCurrentTab();
            return;
        }
        int current = ++requestId;
        headerBadge.setText("Searching...");
        worker.execute(() -> {
            List<AudiusApi.Track> combined = new ArrayList<>();
            try {
                combined.addAll(AudiusApi.load(query));
            } catch (Exception ignored) {
            }
            try {
                combined.addAll(ArchiveApi.search(query));
            } catch (Exception ignored) {
            }
            runOnUiThread(() -> {
                if (current != requestId || isFinishing()) return;
                searchResults = combined;
                headerBadge.setText(isPlayingNow ? "Playing" : NativeCore.safeVersion() + " • Ad-Free");
                if (currentTab == Tab.SEARCH) renderCurrentTab();
            });
        });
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
        if (toScan.isEmpty()) return;
        scanningMatches = true;
        headerBadge.setText("Scanning...");
        worker.execute(() -> {
            for (SpotifyExport.Track t : toScan) {
                try {
                    AudiusApi.MatchResult res = AudiusApi.findMatches(t);
                    matchedCache.put(cacheKey(t), res.exact);
                } catch (Exception ignored) {
                }
            }
            scanningMatches = false;
            runOnUiThread(() -> {
                if (!isFinishing()) {
                    headerBadge.setText(isPlayingNow ? "Playing" : NativeCore.safeVersion() + " • Ad-Free");
                    if (currentTab == Tab.IMPORT) renderImportList(getImportFilterText());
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
        if (!playable.isEmpty()) playQueue(playable, 0);
    }

    private void findImportedTrack(SpotifyExport.Track source) {
        headerBadge.setText("Matching...");
        worker.execute(() -> {
            try {
                AudiusApi.MatchResult res = AudiusApi.findMatches(source);
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    headerBadge.setText(isPlayingNow ? "Playing" : NativeCore.safeVersion() + " • Ad-Free");
                    if (res.exact != null) {
                        matchedCache.put(cacheKey(source), res.exact);
                        playSingle(res.exact);
                        if (currentTab == Tab.IMPORT) renderImportList(getImportFilterText());
                    } else if (!res.alternatives.isEmpty()) {
                        showAlternativeDialog(source, res.alternatives);
                    }
                });
            } catch (Exception ignored) {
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
                    if (currentTab == Tab.IMPORT) renderImportList(getImportFilterText());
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
                .setItems(names, (d, which) -> LibraryStore.addTrackToPlaylist(this, names[which], track))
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
        intent.putExtra(PlaybackService.EXTRA_STREAM_URL, track.streamUrl);
        startForegroundService(intent);
    }

    private void playQueue(List<AudiusApi.Track> tracks, int startIndex) {
        if (tracks.isEmpty()) return;
        int offset = Math.max(0, startIndex - MAX_QUEUE_SIZE / 2);
        int end = Math.min(tracks.size(), offset + MAX_QUEUE_SIZE);
        ArrayList<String> ids = new ArrayList<>();
        ArrayList<String> titles = new ArrayList<>();
        ArrayList<String> artists = new ArrayList<>();
        ArrayList<String> artworks = new ArrayList<>();
        ArrayList<String> streams = new ArrayList<>();
        for (int i = offset; i < end; i++) {
            AudiusApi.Track t = tracks.get(i);
            ids.add(t.id);
            titles.add(t.title);
            artists.add(t.artist);
            artworks.add(t.artworkUrl);
            streams.add(t.streamUrl);
        }
        int adjustedIndex = Math.max(0, Math.min(startIndex - offset, ids.size() - 1));
        LibraryStore.recordHistory(this, tracks.get(startIndex));

        Intent intent = new Intent(this, PlaybackService.class);
        intent.setAction(PlaybackService.ACTION_PLAY_QUEUE);
        intent.putStringArrayListExtra(PlaybackService.EXTRA_IDS, ids);
        intent.putStringArrayListExtra(PlaybackService.EXTRA_TITLES, titles);
        intent.putStringArrayListExtra(PlaybackService.EXTRA_ARTISTS, artists);
        intent.putStringArrayListExtra(PlaybackService.EXTRA_ARTWORKS, artworks);
        intent.putStringArrayListExtra(PlaybackService.EXTRA_STREAM_URLS, streams);
        intent.putExtra(PlaybackService.EXTRA_INDEX, adjustedIndex);
        startForegroundService(intent);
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
                    switchTab(Tab.IMPORT);
                });
            } catch (Exception ignored) {
            }
        });
    }

    private LinearLayout makeQuickTile(String title, String accentHex, int iconRes, View.OnClickListener listener) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.HORIZONTAL);
        tile.setGravity(Gravity.CENTER_VERTICAL);
        tile.setBackgroundResource(R.drawable.bg_card);
        tile.setOnClickListener(listener);

        ImageView colorBox = new ImageView(this);
        colorBox.setBackgroundColor(Color.parseColor(accentHex));
        colorBox.setImageResource(iconRes);
        colorBox.setColorFilter(Color.WHITE);
        colorBox.setPadding(dp(14), dp(14), dp(14), dp(14));
        tile.addView(colorBox, new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.MATCH_PARENT));

        TextView label = new TextView(this);
        label.setText(title);
        label.setTextColor(TEXT_PRIMARY);
        label.setTextSize(13);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setMaxLines(1);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setPadding(dp(10), 0, dp(8), 0);
        tile.addView(label, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return tile;
    }

    private TextView makeChip(String text, boolean selected, View.OnClickListener listener) {
        TextView chip = new TextView(this);
        chip.setText(text);
        chip.setTextSize(12);
        chip.setTypeface(Typeface.DEFAULT_BOLD);
        chip.setTextColor(selected ? Color.BLACK : TEXT_PRIMARY);
        chip.setBackgroundResource(selected ? R.drawable.bg_pill_green : R.drawable.bg_pill_dark);
        chip.setPadding(dp(14), dp(7), dp(14), dp(7));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        chip.setLayoutParams(lp);
        chip.setOnClickListener(listener);
        return chip;
    }

    private TextView makePillAction(String text, boolean primary, View.OnClickListener listener) {
        TextView btn = new TextView(this);
        btn.setText(text);
        btn.setGravity(Gravity.CENTER);
        btn.setTextSize(13);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setTextColor(primary ? Color.BLACK : TEXT_PRIMARY);
        btn.setBackgroundResource(primary ? R.drawable.bg_pill_green : R.drawable.bg_pill_dark);
        btn.setOnClickListener(listener);
        return btn;
    }

    private void addPlayAllBanner(List<AudiusApi.Track> tracks, String label) {
        TextView btn = makePillAction("Play " + label, true, v -> playQueue(tracks, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        lp.bottomMargin = dp(10);
        contentContainer.addView(btn, lp);
    }

    private void addSectionHeader(String text) {
        TextView header = new TextView(this);
        header.setText(text);
        header.setTextColor(TEXT_PRIMARY);
        header.setTextSize(18);
        header.setTypeface(Typeface.DEFAULT_BOLD);
        header.setPadding(0, dp(16), 0, dp(10));
        contentContainer.addView(header);
    }

    private void addEmptyMessage(String text) {
        TextView msg = new TextView(this);
        msg.setText(text);
        msg.setTextColor(TEXT_SECONDARY);
        msg.setTextSize(14);
        msg.setPadding(dp(8), dp(28), dp(8), dp(28));
        msg.setGravity(Gravity.CENTER);
        contentContainer.addView(msg);
    }

    private void hideKeyboard(View view) {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
    }

    private static String cacheKey(SpotifyExport.Track t) {
        return SpotifyExport.normalize(t.title) + "|" + SpotifyExport.normalize(t.artist);
    }

    private static String formatMs(int ms) {
        int totalSec = Math.max(0, ms / 1000);
        return String.format(Locale.ROOT, "%d:%02d", totalSec / 60, totalSec % 60);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onBackPressed() {
        if (nowPlayingOverlay.getVisibility() == View.VISIBLE) {
            nowPlayingOverlay.setVisibility(View.GONE);
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(playbackUpdates);
        worker.shutdownNow();
        super.onDestroy();
    }
}

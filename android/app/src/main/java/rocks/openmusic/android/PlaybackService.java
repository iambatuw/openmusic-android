package rocks.openmusic.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** Plays Audius streams with queue, seek, shuffle, repeat, and media session support. */
public final class PlaybackService extends Service {
    static final String ACTION_PLAY = "rocks.openmusic.PLAY";
    static final String ACTION_PLAY_QUEUE = "rocks.openmusic.PLAY_QUEUE";
    static final String ACTION_PAUSE = "rocks.openmusic.PAUSE";
    static final String ACTION_RESUME = "rocks.openmusic.RESUME";
    static final String ACTION_NEXT = "rocks.openmusic.NEXT";
    static final String ACTION_PREV = "rocks.openmusic.PREV";
    static final String ACTION_SEEK = "rocks.openmusic.SEEK";
    static final String ACTION_TOGGLE_SHUFFLE = "rocks.openmusic.TOGGLE_SHUFFLE";
    static final String ACTION_TOGGLE_REPEAT = "rocks.openmusic.TOGGLE_REPEAT";
    static final String ACTION_REQUEST_STATE = "rocks.openmusic.REQUEST_STATE";
    static final String ACTION_STATE = "rocks.openmusic.STATE";

    static final String EXTRA_TRACK_ID = "track_id";
    static final String EXTRA_TITLE = "title";
    static final String EXTRA_ARTIST = "artist";
    static final String EXTRA_ARTWORK = "artwork";
    static final String EXTRA_STREAM_URL = "stream_url";
    static final String EXTRA_IDS = "ids";
    static final String EXTRA_TITLES = "titles";
    static final String EXTRA_ARTISTS = "artists";
    static final String EXTRA_ARTWORKS = "artworks";
    static final String EXTRA_STREAM_URLS = "stream_urls";
    static final String EXTRA_INDEX = "index";
    static final String EXTRA_POSITION_MS = "position_ms";
    static final String EXTRA_DURATION_MS = "duration_ms";
    static final String EXTRA_PLAYING = "playing";
    static final String EXTRA_MESSAGE = "message";
    static final String EXTRA_QUEUE_INDEX = "queue_index";
    static final String EXTRA_QUEUE_SIZE = "queue_size";
    static final String EXTRA_SHUFFLE = "shuffle";
    static final String EXTRA_REPEAT = "repeat";

    static final int REPEAT_OFF = 0;
    static final int REPEAT_ALL = 1;
    static final int REPEAT_ONE = 2;

    private static final String CHANNEL_ID = "openmusic_playback";
    private static final int NOTIFICATION_ID = 1;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random random = new Random();
    private final List<QueueEntry> queue = new ArrayList<>();
    private final Runnable progressTicker = new Runnable() {
        @Override
        public void run() {
            if (ready && player != null && player.isPlaying()) {
                broadcastState(currentMessage());
                handler.postDelayed(this, 500);
            }
        }
    };

    private MediaSession mediaSession;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private MediaPlayer player;
    private int queueIndex = -1;
    private boolean shuffle = false;
    private int repeatMode = REPEAT_OFF;
    private String currentId = "";
    private String title = "Open Music";
    private String artist = "Audius";
    private String artworkUrl = "";
    private boolean ready;
    private int playbackState = PlaybackState.STATE_STOPPED;
    private String lastMessage = "Choose a track to play.";

    private static final class QueueEntry {
        final String id;
        final String title;
        final String artist;
        final String artwork;
        final String streamUrl;

        QueueEntry(String id, String title, String artist, String artwork, String streamUrl) {
            this.id = id;
            this.title = title;
            this.artist = artist;
            this.artwork = artwork;
            this.streamUrl = streamUrl;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(
                CHANNEL_ID, "Music playback", NotificationManager.IMPORTANCE_LOW));
        audioManager = getSystemService(AudioManager.class);
        focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setOnAudioFocusChangeListener(change -> {
                    if (change == AudioManager.AUDIOFOCUS_LOSS
                            || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        pausePlayback();
                    }
                }).build();
        mediaSession = new MediaSession(this, "Open Music");
        mediaSession.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { resumePlayback(); }
            @Override public void onPause() { pausePlayback(); }
            @Override public void onSkipToNext() { playNext(true); }
            @Override public void onSkipToPrevious() { playPrevious(); }
            @Override public void onSeekTo(long pos) { seekTo((int) pos); }
        });
        mediaSession.setActive(true);
        updateState(PlaybackState.STATE_STOPPED, "Choose a track to play.");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        String action = intent.getAction();
        if (ACTION_PLAY.equals(action)) {
            String id = intent.getStringExtra(EXTRA_TRACK_ID);
            String stream = nonEmpty(intent.getStringExtra(EXTRA_STREAM_URL), "");
            boolean validId = id != null && id.matches("[A-Za-z0-9]+");
            boolean validStream = stream.startsWith("https://");
            if (!validId && !validStream) {
                updateState(PlaybackState.STATE_ERROR, "Invalid track source.");
                stopSelf();
                return START_NOT_STICKY;
            }
            String t = nonEmpty(intent.getStringExtra(EXTRA_TITLE), "Untitled track");
            String a = nonEmpty(intent.getStringExtra(EXTRA_ARTIST), "Open Music");
            String art = nonEmpty(intent.getStringExtra(EXTRA_ARTWORK), "");
            queue.clear();
            queue.add(new QueueEntry(id == null ? "stream" : id, t, a, art, stream));
            queueIndex = 0;
            playEntry(queue.get(0));
        } else if (ACTION_PLAY_QUEUE.equals(action)) {
            ArrayList<String> ids = intent.getStringArrayListExtra(EXTRA_IDS);
            ArrayList<String> titles = intent.getStringArrayListExtra(EXTRA_TITLES);
            ArrayList<String> artists = intent.getStringArrayListExtra(EXTRA_ARTISTS);
            ArrayList<String> artworks = intent.getStringArrayListExtra(EXTRA_ARTWORKS);
            ArrayList<String> streams = intent.getStringArrayListExtra(EXTRA_STREAM_URLS);
            int index = intent.getIntExtra(EXTRA_INDEX, 0);
            if (ids == null || ids.isEmpty()) {
                updateState(PlaybackState.STATE_ERROR, "Queue is empty.");
                return START_NOT_STICKY;
            }
            queue.clear();
            for (int i = 0; i < ids.size(); i++) {
                String id = ids.get(i);
                String stream = streams != null && i < streams.size() ? nonEmpty(streams.get(i), "") : "";
                boolean validId = id != null && id.matches("[A-Za-z0-9]+");
                boolean validStream = stream.startsWith("https://");
                if (!validId && !validStream) continue;
                String t = titles != null && i < titles.size() ? nonEmpty(titles.get(i), "Untitled track") : "Untitled track";
                String a = artists != null && i < artists.size() ? nonEmpty(artists.get(i), "Open Music") : "Open Music";
                String art = artworks != null && i < artworks.size() ? nonEmpty(artworks.get(i), "") : "";
                queue.add(new QueueEntry(id == null ? "stream_" + i : id, t, a, art, stream));
            }
            if (queue.isEmpty()) {
                updateState(PlaybackState.STATE_ERROR, "No valid tracks in queue.");
                return START_NOT_STICKY;
            }
            queueIndex = Math.max(0, Math.min(index, queue.size() - 1));
            playEntry(queue.get(queueIndex));
        } else if (ACTION_PAUSE.equals(action)) {
            if (player == null) stopSelf(); else pausePlayback();
        } else if (ACTION_RESUME.equals(action)) {
            if (player == null) {
                if (queueIndex >= 0 && queueIndex < queue.size()) {
                    playEntry(queue.get(queueIndex));
                } else {
                    stopSelf();
                }
            } else {
                resumePlayback();
            }
        } else if (ACTION_NEXT.equals(action)) {
            playNext(true);
        } else if (ACTION_PREV.equals(action)) {
            playPrevious();
        } else if (ACTION_SEEK.equals(action)) {
            seekTo(intent.getIntExtra(EXTRA_POSITION_MS, 0));
        } else if (ACTION_TOGGLE_SHUFFLE.equals(action)) {
            shuffle = !shuffle;
            broadcastState(lastMessage);
        } else if (ACTION_TOGGLE_REPEAT.equals(action)) {
            repeatMode = (repeatMode + 1) % 3;
            broadcastState(lastMessage);
        } else if (ACTION_REQUEST_STATE.equals(action)) {
            broadcastState(lastMessage);
        }
        return START_NOT_STICKY;
    }

    private void playEntry(QueueEntry entry) {
        currentId = entry.id;
        title = entry.title;
        artist = entry.artist;
        artworkUrl = entry.artwork;
        startForegroundNotification();
        String sourceUrl = entry.streamUrl != null && entry.streamUrl.startsWith("https://")
                ? entry.streamUrl
                : "https://api.audius.co/v1/tracks/" + entry.id + "/stream";
        playTrack(sourceUrl);
    }

    private void playTrack(String sourceUrl) {
        handler.removeCallbacks(progressTicker);
        releasePlayer();
        ready = false;
        updateState(PlaybackState.STATE_BUFFERING, "Loading " + title + "...");
        MediaPlayer next = new MediaPlayer();
        player = next;
        try {
            next.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            next.setDataSource(sourceUrl);
            next.setOnPreparedListener(prepared -> {
                if (player != prepared) return;
                ready = true;
                resumePlayback();
            });
            next.setOnCompletionListener(completed -> {
                if (player != completed) return;
                handler.removeCallbacks(progressTicker);
                if (repeatMode == REPEAT_ONE && queueIndex >= 0 && queueIndex < queue.size()) {
                    playEntry(queue.get(queueIndex));
                } else {
                    playNext(false);
                }
            });
            next.setOnErrorListener((failed, what, extra) -> {
                if (player == failed) {
                    handler.removeCallbacks(progressTicker);
                    updateState(PlaybackState.STATE_ERROR,
                            "This track could not be played. Try another Audius track.");
                }
                return true;
            });
            next.prepareAsync();
        } catch (Exception error) {
            updateState(PlaybackState.STATE_ERROR,
                    "Could not open this Audius stream. Try another track.");
        }
    }

    private void playNext(boolean userInitiated) {
        if (queue.isEmpty()) return;
        if (shuffle && queue.size() > 1) {
            int nextIndex = queueIndex;
            while (nextIndex == queueIndex) {
                nextIndex = random.nextInt(queue.size());
            }
            queueIndex = nextIndex;
            playEntry(queue.get(queueIndex));
            return;
        }
        if (queueIndex + 1 < queue.size()) {
            queueIndex++;
            playEntry(queue.get(queueIndex));
        } else if (repeatMode == REPEAT_ALL || userInitiated) {
            queueIndex = 0;
            playEntry(queue.get(queueIndex));
        } else {
            updateState(PlaybackState.STATE_STOPPED, "Finished " + title + ".");
            stopSelf();
        }
    }

    private void playPrevious() {
        if (queue.isEmpty()) return;
        if (ready && player != null && player.getCurrentPosition() > 3000) {
            seekTo(0);
            return;
        }
        if (queueIndex > 0) {
            queueIndex--;
        } else if (repeatMode == REPEAT_ALL) {
            queueIndex = queue.size() - 1;
        } else {
            seekTo(0);
            return;
        }
        playEntry(queue.get(queueIndex));
    }

    private void seekTo(int positionMs) {
        if (!ready || player == null) return;
        int duration = Math.max(0, player.getDuration());
        int clamped = Math.max(0, Math.min(positionMs, duration));
        player.seekTo(clamped);
        updateState(playbackState, currentMessage());
    }

    private void resumePlayback() {
        if (!ready || player == null) return;
        if (audioManager.requestAudioFocus(focusRequest)
                != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            updateState(PlaybackState.STATE_PAUSED, "Audio is in use by another app.");
            return;
        }
        try {
            player.start();
            updateState(PlaybackState.STATE_PLAYING, currentMessage());
            handler.removeCallbacks(progressTicker);
            handler.postDelayed(progressTicker, 500);
        } catch (IllegalStateException error) {
            updateState(PlaybackState.STATE_ERROR, "Playback stopped unexpectedly.");
            stopSelf();
        }
    }

    private void pausePlayback() {
        handler.removeCallbacks(progressTicker);
        if (ready && player != null && player.isPlaying()) {
            player.pause();
            updateState(PlaybackState.STATE_PAUSED, "Paused " + title + ".");
        }
        audioManager.abandonAudioFocusRequest(focusRequest);
    }

    private String currentMessage() {
        return "Playing " + title + " — " + artist;
    }

    private void updateState(int state, String message) {
        playbackState = state;
        lastMessage = message;
        long position = ready && player != null ? player.getCurrentPosition() : 0;
        long duration = ready && player != null ? Math.max(0, player.getDuration()) : 0;
        long actions = PlaybackState.ACTION_PLAY
                | PlaybackState.ACTION_PAUSE
                | PlaybackState.ACTION_SKIP_TO_NEXT
                | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                | PlaybackState.ACTION_SEEK_TO;
        mediaSession.setPlaybackState(new PlaybackState.Builder()
                .setActions(actions)
                .setState(state, position, state == PlaybackState.STATE_PLAYING ? 1f : 0f)
                .build());
        mediaSession.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, duration)
                .build());
        broadcastState(message);
        if (player != null) startForegroundNotification();
    }

    private void broadcastState(String message) {
        long position = ready && player != null ? player.getCurrentPosition() : 0;
        long duration = ready && player != null ? Math.max(0, player.getDuration()) : 0;
        Intent update = new Intent(ACTION_STATE);
        update.setPackage(getPackageName());
        update.putExtra(EXTRA_MESSAGE, message);
        update.putExtra(EXTRA_PLAYING, playbackState == PlaybackState.STATE_PLAYING);
        update.putExtra(EXTRA_POSITION_MS, (int) position);
        update.putExtra(EXTRA_DURATION_MS, (int) duration);
        update.putExtra(EXTRA_TRACK_ID, currentId);
        update.putExtra(EXTRA_TITLE, title);
        update.putExtra(EXTRA_ARTIST, artist);
        update.putExtra(EXTRA_ARTWORK, artworkUrl);
        update.putExtra(EXTRA_QUEUE_INDEX, queueIndex);
        update.putExtra(EXTRA_QUEUE_SIZE, queue.size());
        update.putExtra(EXTRA_SHUFFLE, shuffle);
        update.putExtra(EXTRA_REPEAT, repeatMode);
        sendBroadcast(update);
    }

    private void startForegroundNotification() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent launch = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent prevIntent = PendingIntent.getService(this, 2,
                new Intent(this, PlaybackService.class).setAction(ACTION_PREV),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String toggleAction = playbackState == PlaybackState.STATE_PLAYING ? ACTION_PAUSE : ACTION_RESUME;
        PendingIntent toggleIntent = PendingIntent.getService(this, 1,
                new Intent(this, PlaybackService.class).setAction(toggleAction),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent nextIntent = PendingIntent.getService(this, 3,
                new Intent(this, PlaybackService.class).setAction(ACTION_NEXT),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText(artist)
                .setContentIntent(launch)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_media_previous, "Previous", prevIntent).build())
                .addAction(new Notification.Action.Builder(
                        playbackState == PlaybackState.STATE_PLAYING
                                ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        playbackState == PlaybackState.STATE_PLAYING ? "Pause" : "Play",
                        toggleIntent).build())
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_media_next, "Next", nextIntent).build())
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(mediaSession.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2))
                .build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void releasePlayer() {
        ready = false;
        if (player != null) {
            player.release();
            player = null;
        }
    }

    private static String nonEmpty(String value, String fallback) {
        return value == null || value.isEmpty() ? fallback : value;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(progressTicker);
        releasePlayer();
        audioManager.abandonAudioFocusRequest(focusRequest);
        mediaSession.release();
        super.onDestroy();
    }
}

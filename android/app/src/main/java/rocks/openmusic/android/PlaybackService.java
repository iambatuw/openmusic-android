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
import android.media.MediaPlayer;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;

/** Plays Audius streams and owns Android's media session. */
public final class PlaybackService extends Service {
    static final String ACTION_PLAY = "rocks.openmusic.PLAY";
    static final String ACTION_PAUSE = "rocks.openmusic.PAUSE";
    static final String ACTION_RESUME = "rocks.openmusic.RESUME";
    static final String ACTION_STATE = "rocks.openmusic.STATE";
    static final String EXTRA_TRACK_ID = "track_id";
    static final String EXTRA_TITLE = "title";
    static final String EXTRA_ARTIST = "artist";
    static final String EXTRA_MESSAGE = "message";
    private static final String CHANNEL_ID = "openmusic_playback";
    private static final int NOTIFICATION_ID = 1;

    private MediaSession mediaSession;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private MediaPlayer player;
    private String title = "Open Music";
    private String artist = "Audius";
    private boolean ready;
    private int playbackState = PlaybackState.STATE_STOPPED;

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
            if (id == null || !id.matches("[A-Za-z0-9]+")) {
                updateState(PlaybackState.STATE_ERROR, "Invalid Audius track.");
                stopSelf();
                return START_NOT_STICKY;
            }
            title = intent.getStringExtra(EXTRA_TITLE);
            artist = intent.getStringExtra(EXTRA_ARTIST);
            if (title == null || title.isEmpty()) title = "Untitled track";
            if (artist == null || artist.isEmpty()) artist = "Audius";
            startForegroundNotification();
            playTrack(id);
        } else if (ACTION_PAUSE.equals(action)) {
            if (player == null) stopSelf(); else pausePlayback();
        } else if (ACTION_RESUME.equals(action)) {
            if (player == null) stopSelf(); else resumePlayback();
        }
        return START_NOT_STICKY;
    }

    private void playTrack(String id) {
        releasePlayer();
        ready = false;
        updateState(PlaybackState.STATE_BUFFERING, "Loading " + title + "...");
        MediaPlayer next = new MediaPlayer();
        player = next;
        try {
            next.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            next.setDataSource("https://api.audius.co/v1/tracks/" + id + "/stream");
            next.setOnPreparedListener(prepared -> {
                if (player != prepared) return;
                ready = true;
                resumePlayback();
            });
            next.setOnCompletionListener(completed -> {
                if (player != completed) return;
                updateState(PlaybackState.STATE_STOPPED, "Finished " + title + ".");
                stopSelf();
            });
            next.setOnErrorListener((failed, what, extra) -> {
                if (player == failed) {
                    updateState(PlaybackState.STATE_ERROR,
                            "This track could not be played. Try another Audius track.");
                    stopSelf();
                }
                return true;
            });
            next.prepareAsync();
        } catch (Exception error) {
            updateState(PlaybackState.STATE_ERROR,
                    "Could not open this Audius stream. Try another track.");
            stopSelf();
        }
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
            updateState(PlaybackState.STATE_PLAYING, "Playing " + title + " — " + artist);
        } catch (IllegalStateException error) {
            updateState(PlaybackState.STATE_ERROR, "Playback stopped unexpectedly.");
            stopSelf();
        }
    }

    private void pausePlayback() {
        if (ready && player != null && player.isPlaying()) {
            player.pause();
            updateState(PlaybackState.STATE_PAUSED, "Paused " + title + ".");
        }
        audioManager.abandonAudioFocusRequest(focusRequest);
    }

    private void updateState(int state, String message) {
        playbackState = state;
        long position = ready && player != null ? player.getCurrentPosition() : 0;
        mediaSession.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE)
                .setState(state, position, state == PlaybackState.STATE_PLAYING ? 1f : 0f)
                .build());
        mediaSession.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist).build());
        Intent update = new Intent(ACTION_STATE);
        update.setPackage(getPackageName());
        update.putExtra(EXTRA_MESSAGE, message);
        sendBroadcast(update);
        if (player != null) startForegroundNotification();
    }

    private void startForegroundNotification() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent launch = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String action = playbackState == PlaybackState.STATE_PLAYING ? ACTION_PAUSE : ACTION_RESUME;
        Intent control = new Intent(this, PlaybackService.class).setAction(action);
        PendingIntent controlIntent = PendingIntent.getService(this, 1, control,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText(artist)
                .setContentIntent(launch)
                .addAction(new Notification.Action.Builder(
                        playbackState == PlaybackState.STATE_PLAYING
                                ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        playbackState == PlaybackState.STATE_PLAYING ? "Pause" : "Play",
                        controlIntent).build())
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(mediaSession.getSessionToken())
                        .setShowActionsInCompactView(0))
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

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onDestroy() {
        releasePlayer();
        audioManager.abandonAudioFocusRequest(focusRequest);
        mediaSession.release();
        super.onDestroy();
    }
}

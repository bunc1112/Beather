package hr.auto.radio;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.view.KeyEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Plays the stream in the background, tries backup links, reconnects after tunnels, handles car buttons. */
public class RadioService extends Service {
    public static final int IDLE = 0, LOADING = 1, PLAYING = 2, ERROR = 3;
    private static final String CHANNEL = "radio";
    private static final int NOTIF_ID = 1;

    interface Listener {
        void onStateChanged();
    }

    public static volatile Station current;
    public static volatile int state = IDLE;
    public static volatile String error = "";
    public static volatile String nowLink;
    /** Song title from the stream (ICY metadata), "" if none. */
    public static volatile String title = "";
    public static volatile int kbps;
    /** When the sleep timer ends (ms), 0 = off. */
    public static volatile long sleepAt;
    public static final List<Station> playlist = new ArrayList<>();
    public static RadioService instance;
    public static Listener listener;
    private static String forcedLink;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<String> candidates = new ArrayList<>();
    private final StringBuilder errors = new StringBuilder();
    private final Set<String> lookedUp = new HashSet<>();
    private final Set<String> directTried = new HashSet<>();
    /** Links opened straight away without the test connection (falls back to testing if they fail). */
    private final Set<String> optimistic = new HashSet<>();
    private final Set<String> retested = new HashSet<>();
    private AudioManager audio;
    private Object focusRequest; // AudioFocusRequest on API 26+
    private Engine player;
    private Object session; // MediaSession on API 21+
    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifiLock;
    private BroadcastReceiver netReceiver, noisyReceiver;
    private int candIdx, retries, gen, adoptedTag = Integer.MIN_VALUE, proxyTag = Integer.MIN_VALUE;
    private boolean everPlayed, triedLookup, viaProxy, waitingForNet, pausedByFocus, ducked;
    private volatile String pendingLookup;
    private String playingUrl;
    private long lastBytes, lastBytesAt;
    private float fade = 1f;

    // ------------------------------------------------------------------ static API

    public static void play(Context c, Station s, List<Station> list) {
        synchronized (playlist) {
            playlist.clear();
            if (list != null) playlist.addAll(list);
        }
        current = s;
        start(c, "PLAY");
    }

    public static void playLink(Context c, Station s, List<Station> list, String link) {
        forcedLink = link;
        play(c, s, list);
    }

    public static void stop(Context c) {
        if (instance != null) instance.stopPlayback(true);
    }

    static void start(Context c, String action) {
        Intent i = new Intent(c, RadioService.class).setAction(action);
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Exception ignored) {
            // Android 12+ may refuse a background start; the user can press play in the app.
        }
    }

    public static void skip(Context c, int dir) {
        List<Station> list;
        synchronized (playlist) {
            list = new ArrayList<>(playlist);
        }
        if (list.isEmpty() || current == null) return;
        int idx = -1;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).uuid.equals(current.uuid)) {
                idx = i;
                break;
            }
        }
        int n = list.size();
        int next = idx < 0 ? 0 : ((idx + dir) % n + n) % n;
        play(c, list.get(next), list);
    }

    public static boolean isActive() {
        return state == PLAYING || state == LOADING;
    }

    public static void setSleep(Context c, int minutes) {
        sleepAt = minutes <= 0 ? 0 : System.currentTimeMillis() + minutes * 60000L;
        if (instance != null) instance.scheduleSleep();
        if (listener != null) listener.onStateChanged();
    }

    /** Re-applies volume / balance after a settings change. */
    public static void refreshVolume() {
        if (instance != null) instance.applyVolume();
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        Lang.apply(this);
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(ch);
        }
        wake = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "radiohr:play");
        wake.setReferenceCounted(false);
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            if (wm != null) {
                wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL, "radiohr:wifi");
                wifiLock.setReferenceCounted(false);
            }
        } catch (Exception ignored) {
        }
        if (Build.VERSION.SDK_INT >= 21) session = Session21.create(this);
        else {
            try {
                audio.registerMediaButtonEventReceiver(new ComponentName(this, MediaButtonReceiver.class));
            } catch (Exception ignored) {
            }
        }
        StreamProxy.listener = (tag, t) -> main.post(() -> onTitle(tag, t));
        netReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                onNetworkChanged();
            }
        };
        registerReceiver(netReceiver, new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION));
        noisyReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                if (Prefs.get(c).raw().getBoolean("noisy_pause", true) && isActive()) stopPlayback(false);
            }
        };
        registerReceiver(noisyReceiver, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        main.postDelayed(statsTick, 2000);
    }

    @Override
    public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        releasePlayer();
        AudioFx.release();
        abandonFocus();
        try { unregisterReceiver(netReceiver); } catch (Exception ignored) {}
        try { unregisterReceiver(noisyReceiver); } catch (Exception ignored) {}
        if (Build.VERSION.SDK_INT >= 21 && session != null) Session21.release(session);
        if (StreamProxy.listener != null) StreamProxy.listener = null;
        instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            startForeground(NOTIF_ID, buildNotification());
        } catch (Exception ignored) {
        }
        String a = intent == null ? null : intent.getAction();
        if (a == null) return START_NOT_STICKY;
        switch (a) {
            case "PLAY":
                startPlayback();
                break;
            case "STOP":
                stopPlayback(true);
                break;
            case "PAUSE":
                stopPlayback(false);
                break;
            case "TOGGLE":
                if (isActive()) stopPlayback(false);
                else resumeLast();
                break;
            case "RESUME":
                resumeLast();
                break;
            case "NEXT":
                skip(this, 1);
                break;
            case "PREV":
                skip(this, -1);
                break;
            case "BOOT": {
                // give the head unit time to bring up Wi-Fi / mobile data and Bluetooth
                if (current == null) current = new StationRepo(this).last();
                int d = Math.max(0, Prefs.get(this).bootDelay());
                setState(LOADING, getString(R.string.st_starting, d));
                main.postDelayed(this::resumeLast, d * 1000L);
                break;
            }
            default:
                if (!isActive()) stopPlayback(true);
        }
        return START_NOT_STICKY;
    }

    private void resumeLast() {
        StationRepo repo = new StationRepo(this);
        if (current == null) current = repo.last();
        if (current == null) {
            stopPlayback(true);
            return;
        }
        synchronized (playlist) {
            if (playlist.isEmpty()) {
                List<Station> favs = repo.favourites();
                playlist.addAll(favs.isEmpty() ? repo.loadCache(repo.lastTab()) : favs);
            }
        }
        startPlayback();
    }

    // ------------------------------------------------------------------ playback

    private void startPlayback() {
        if (current == null) return;
        releasePlayer();
        main.removeCallbacks(retryRunnable);
        gen++;
        candidates.clear();
        StationRepo repo = new StationRepo(this);
        candidates.addAll(repo.candidates(current));
        candIdx = 0;
        retries = 0;
        triedLookup = false;
        waitingForNet = false;
        pausedByFocus = false;
        lookedUp.clear();
        directTried.clear();
        optimistic.clear();
        retested.clear();
        pendingLookup = null;
        errors.setLength(0);
        title = "";
        fade = 1f;
        requestFocus();
        holdLocks();
        if (forcedLink == null && adoptWarm()) return;
        String quick = forcedLink != null ? forcedLink : repo.quickLink(current);
        forcedLink = null;
        if (quick == null) {
            tryNextLink();
        } else {
            candidates.remove(quick);
            candidates.add(0, quick);
            setState(LOADING, getString(R.string.st_connecting));
            openStream(quick, quick.contains(".m3u8"));
        }
    }

    private boolean adoptWarm() {
        String[] link = new String[1];
        int[] tag = new int[1];
        MediaPlayer mp = WarmPool.take(current, link, tag);
        if (mp == null) return false;
        final int my = gen;
        adoptedTag = tag[0];
        playingUrl = link[0];
        nowLink = link[0];
        everPlayed = true;
        viaProxy = Prefs.get(this).useProxy();
        proxyTag = tag[0];
        retries = 0;
        candidates.remove(link[0]);
        candidates.add(0, link[0]);
        try {
            Engine e = Engine.adopt(this, mp, engineCallback(my, link[0], current, false));
            player = e;
            AudioFx.attach(this, e.sessionId());
            applyVolume();
            e.start();
            new StationRepo(this).markWorking(current, link[0]);
            setState(PLAYING, "");
            return true;
        } catch (Exception e) {
            player = null;
            try {
                mp.release();
            } catch (Exception ignored) {
            }
            return false;
        }
    }

    /** Link as given to the player: through the local relay unless it is HLS or the relay is off. */
    static String playable(Context c, String link, boolean hls, int tag) {
        String clean = link.endsWith("#video") ? link.substring(0, link.length() - 6) : link;
        if (hls || clean.toLowerCase().contains(".m3u8") || !Prefs.get(c).useProxy()) return clean;
        StreamProxy p = StreamProxy.get();
        return p.ok() ? p.wrap(clean, tag) : clean;
    }

    @android.annotation.TargetApi(21)
    private void openStream(final String link, boolean hls) {
        final int my = gen;
        releasePlayer();
        holdLocks();
        playingUrl = link;
        nowLink = link;
        everPlayed = false;
        final boolean video = link.endsWith("#video");
        String uri = directTried.contains(link) ? (video ? link.substring(0, link.length() - 6) : link)
                : playable(this, link, hls, my);
        viaProxy = uri.startsWith("http://127.0.0.1:");
        proxyTag = my;
        final Station s = current;
        try {
            // the direct retry ("relay could not help") keeps the system player, as before
            boolean system = directTried.contains(link) || video;
            player = Engine.open(this, uri, hls, system, engineCallback(my, link, s, video));
            long t = Math.max(8, Prefs.get(this).timeoutSec()) * 1000L;
            main.postDelayed(() -> {
                if (my == gen && !everPlayed && link.equals(playingUrl) && state == LOADING) {
                    onPlayerFailed(my, getString(R.string.err_too_slow));
                }
            }, t);
        } catch (Exception e) {
            onPlayerFailed(my, getString(R.string.err_bad_link));
        }
    }

    private Engine.Callback engineCallback(final int my, final String link, final Station s, final boolean video) {
        return new Engine.Callback() {
            @Override
            public void onReady(Engine e) {
                if (my != gen || e != player) return;
                AudioFx.attach(RadioService.this, e.sessionId());
                applyVolume();
                e.start();
                if (everPlayed) return;
                everPlayed = true;
                retries = 0;
                if (!video) new StationRepo(RadioService.this).markWorking(s, link);
                setState(PLAYING, video ? getString(R.string.st_video) : "");
            }

            @Override
            public void onError(Engine e, String why) {
                if (e == player) onPlayerFailed(my, why);
            }

            @Override
            public void onEnded(Engine e) {
                if (e == player) onPlayerFailed(my, getString(R.string.err_stream_ended));
            }
        };
    }

    private void onPlayerFailed(int my, String why) {
        if (my != gen) return;
        String link = playingUrl;
        boolean played = everPlayed;
        releasePlayer();
        holdWake();
        Prefs p = Prefs.get(this);
        if (!networkUp()) {
            // Tunnel / no signal: wait for the network instead of burning through links.
            waitingForNet = true;
            setState(LOADING, getString(R.string.st_waiting_net));
            main.removeCallbacks(retryRunnable);
            main.postDelayed(retryRunnable, 15000);
            return;
        }
        if (!played && link != null && optimistic.contains(link) && retested.add(link)
                && !why.equals(getString(R.string.err_too_slow))) {
            // Opened without testing and it did not play: test it properly now (playlist, HLS, page, ...).
            tryNextLink();
            return;
        }
        if (played) {
            int max = p.reconnectForever() ? Integer.MAX_VALUE : p.retries();
            if (retries < max) {
                retries++;
                setState(LOADING, getString(R.string.st_reconnecting, retries));
                final String l = link;
                main.postDelayed(() -> {
                    if (my == gen) openStream(l, l.contains(".m3u8"));
                }, Math.min(10000, 1500L * retries));
                return;
            }
        } else if (viaProxy && link != null && !directTried.contains(link)) {
            // The relay could not help: try the same link once directly with the system player.
            directTried.add(link);
            setState(LOADING, getString(R.string.st_connecting));
            openStream(link, link.contains(".m3u8"));
            return;
        }
        errors.append(why).append("; ");
        pendingLookup = link;
        candIdx++;
        retries = 0;
        tryNextLink();
    }

    private final Runnable retryRunnable = () -> {
        if (current == null || state == IDLE) return;
        if (!networkUp()) {
            main.postDelayed(this.retryRunnable2, 15000);
            return;
        }
        reconnectAfterNet();
    };
    private final Runnable retryRunnable2 = () -> retryRunnable.run();

    private void reconnectAfterNet() {
        waitingForNet = false;
        String l = playingUrl;
        if (l == null && !candidates.isEmpty()) l = candidates.get(Math.min(candIdx, candidates.size() - 1));
        if (l == null) {
            startPlayback();
            return;
        }
        setState(LOADING, getString(R.string.st_connecting));
        openStream(l, l.contains(".m3u8"));
    }

    private void onNetworkChanged() {
        if (waitingForNet && networkUp() && current != null) {
            main.removeCallbacks(retryRunnable);
            main.removeCallbacks(retryRunnable2);
            main.postDelayed(this::reconnectAfterNet, 1500);
        }
    }

    @SuppressWarnings("deprecation")
    private boolean networkUp() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm == null ? null : cm.getActiveNetworkInfo();
            return ni == null || ni.isConnected(); // unknown → assume up
        } catch (Exception e) {
            return true;
        }
    }

    private void tryNextLink() {
        final int my = gen;
        final Station s = current;
        int total = candidates.size();
        setState(LOADING, candIdx == 0 ? getString(R.string.st_connecting)
                : getString(R.string.st_backup, candIdx + 1, Math.max(total, candIdx + 1)));
        new Thread(() -> {
            String look = pendingLookup;
            pendingLookup = null;
            if (look != null) addServerLinks(look, candIdx, my);
            while (my == gen) {
                String link;
                synchronized (candidates) {
                    if (candIdx >= candidates.size()) break;
                    link = candidates.get(candIdx);
                }
                final int shown = candIdx + 1;
                main.post(() -> {
                    if (my == gen) setState(LOADING, shown == 1 ? getString(R.string.st_connecting)
                            : getString(R.string.st_backup, shown, candidates.size()));
                });
                if (!optimistic.contains(link) && looksDirect(link)) {
                    // Most links are the audio stream itself: open it at once (one connection, like a
                    // browser) instead of testing it first and then connecting a second time.
                    optimistic.add(link);
                    final String go = link;
                    main.post(() -> {
                        if (my == gen) openStream(go, false);
                    });
                    return;
                }
                StreamResolver.Result r = StreamResolver.probe(link);
                if (my != gen) return;
                synchronized (candidates) {
                    int at = candIdx + 1;
                    for (String m : r.more) if (!candidates.contains(m)) candidates.add(Math.min(at++, candidates.size()), m);
                }
                if (r.playUrl != null) {
                    final String play = link.endsWith("#video") && !r.playUrl.endsWith("#video") ? r.playUrl + "#video" : r.playUrl;
                    final boolean hls = r.hls;
                    main.post(() -> {
                        if (my == gen) openStream(play, hls);
                    });
                    return;
                }
                errors.append(r.error).append("; ");
                addServerLinks(link, candIdx + 1, my);
                candIdx++;
            }
            if (my != gen) return;
            if (!triedLookup && s.isRadioBrowser()) {
                triedLookup = true;
                try {
                    Station fresh = new StationRepo(this).fetchByUuid(s.uuid);
                    if (fresh != null && my == gen) {
                        boolean added = false;
                        synchronized (candidates) {
                            for (String u : fresh.allUrls()) {
                                if (!candidates.contains(u)) {
                                    candidates.add(u);
                                    added = true;
                                }
                            }
                        }
                        if (added) {
                            main.post(() -> {
                                if (my != gen) return;
                                new StationRepo(this).replaceStation(fresh);
                                current = fresh;
                                tryNextLink();
                            });
                            return;
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            main.post(() -> {
                if (my != gen) return;
                if (!networkUp()) {
                    waitingForNet = true;
                    setState(LOADING, getString(R.string.st_waiting_net));
                    main.postDelayed(retryRunnable, 15000);
                    return;
                }
                new StationRepo(this).markFailed(s);
                String first = errors.length() > 0 ? errors.toString().split(";")[0].trim() : "";
                setState(ERROR, getString(R.string.st_none_work, candidates.size()) + (first.length() > 0 ? " (" + first + ")" : ""));
                releasePlayer();
                if (Prefs.get(this).reconnectForever()) {
                    // keep trying every minute, a station may be down only for a moment
                    main.postDelayed(() -> {
                        if (my == gen && state == ERROR) startPlayback();
                    }, 60000);
                }
            });
        }, "probe").start();
    }

    /** A link that is probably the audio itself, not a playlist, HLS or web page. */
    static boolean looksDirect(String link) {
        if (link == null || link.endsWith("#video")) return false;
        String path;
        try {
            path = new java.net.URL(link).getPath().toLowerCase(java.util.Locale.ROOT);
        } catch (Exception e) {
            return false;
        }
        for (String ext : new String[]{".pls", ".m3u", ".m3u8", ".asx", ".xspf", ".html", ".htm", ".json", ".xml", ".php"}) {
            if (path.endsWith(ext)) return false;
        }
        return true;
    }

    private void addServerLinks(String link, int at, int my) {
        String key;
        try {
            java.net.URL u = new java.net.URL(link);
            key = u.getHost() + ":" + u.getPort();
        } catch (Exception e) {
            return;
        }
        if (lookedUp.contains(key)) return;
        lookedUp.add(key);
        List<String> more = StreamResolver.icecastLinks(link);
        if (my != gen) return;
        synchronized (candidates) {
            int i = Math.min(at, candidates.size());
            for (String m : more) if (!candidates.contains(m)) candidates.add(i++, m);
        }
    }

    private void stopPlayback(boolean stopService) {
        gen++;
        main.removeCallbacksAndMessages(null);
        releasePlayer();
        abandonFocus();
        waitingForNet = false;
        title = "";
        kbps = 0;
        if (stopService) sleepAt = 0;
        setState(IDLE, "");
        main.postDelayed(statsTick, 2000);
        if (stopService) {
            stopForeground(true);
            stopSelf();
        } else {
            scheduleSleep();
            if (Build.VERSION.SDK_INT >= 24) StopFg24.detach(this);
            else stopForeground(false);
        }
    }

    @android.annotation.TargetApi(24)
    private static final class StopFg24 {
        static void detach(Service s) {
            s.stopForeground(Service.STOP_FOREGROUND_DETACH);
        }
    }

    private void releasePlayer() {
        if (viaProxy) StreamProxy.get().closeSession(proxyTag);
        if (player != null) {
            Engine p = player;
            player = null;
            p.release();
        }
        if (wake != null && wake.isHeld()) wake.release();
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
    }

    private void holdWake() {
        if (wake != null && !wake.isHeld()) wake.acquire();
    }

    private void holdLocks() {
        holdWake();
        if (wifiLock != null && !wifiLock.isHeld()) {
            try {
                wifiLock.acquire();
            } catch (Exception ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ volume, focus, sleep

    private void applyVolume() {
        if (player == null) return;
        Prefs p = Prefs.get(this);
        float base = p.appVolume() / 100f * fade;
        if (ducked) base *= p.duckLevel() / 100f;
        int b = p.balance();
        float l = base * (b > 0 ? 1f - b / 100f : 1f);
        float r = base * (b < 0 ? 1f + b / 100f : 1f);
        player.setVolume(l, r);
    }

    private final AudioManager.OnAudioFocusChangeListener focus = change -> {
        String mode = Prefs.get(this).focusMode();
        switch (change) {
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                if (mode.equals("ignore")) return;
                if (mode.equals("pause")) pauseForFocus();
                else {
                    ducked = true;
                    applyVolume();
                }
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                // phone call or voice guidance that wants silence
                if (mode.equals("ignore")) return;
                pauseForFocus();
                break;
            case AudioManager.AUDIOFOCUS_LOSS:
                if (mode.equals("ignore")) return;
                if (isActive()) stopPlayback(false);
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                ducked = false;
                applyVolume();
                if (pausedByFocus && Prefs.get(this).resumeAfterLoss() && current != null) {
                    pausedByFocus = false;
                    startPlayback();
                }
                break;
        }
    };

    private void pauseForFocus() {
        if (!isActive()) return;
        stopPlaybackKeepFocus();
        pausedByFocus = true;
    }

    /** Stops sound but keeps the focus request, so we get AUDIOFOCUS_GAIN back after the call. */
    private void stopPlaybackKeepFocus() {
        gen++;
        main.removeCallbacksAndMessages(null);
        releasePlayer();
        setState(IDLE, "");
        main.postDelayed(statsTick, 2000);
        scheduleSleep();
    }

    @SuppressWarnings("deprecation")
    private void requestFocus() {
        ducked = false;
        if (Build.VERSION.SDK_INT >= 26) {
            if (focusRequest == null) focusRequest = Focus26.build(focus);
            Focus26.request(audio, focusRequest);
        } else {
            audio.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        }
    }

    @SuppressWarnings("deprecation")
    private void abandonFocus() {
        if (Build.VERSION.SDK_INT >= 26) {
            if (focusRequest != null) Focus26.abandon(audio, focusRequest);
        } else {
            audio.abandonAudioFocus(focus);
        }
    }

    @android.annotation.TargetApi(26)
    private static final class Focus26 {
        static Object build(AudioManager.OnAudioFocusChangeListener l) {
            return new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setWillPauseWhenDucked(false)
                    .setOnAudioFocusChangeListener(l).build();
        }

        static void request(AudioManager a, Object r) {
            a.requestAudioFocus((AudioFocusRequest) r);
        }

        static void abandon(AudioManager a, Object r) {
            a.abandonAudioFocusRequest((AudioFocusRequest) r);
        }
    }

    private void scheduleSleep() {
        main.removeCallbacks(sleepTick);
        if (sleepAt > 0) main.postDelayed(sleepTick, 1000);
    }

    private final Runnable sleepTick = new Runnable() {
        @Override
        public void run() {
            if (sleepAt <= 0) return;
            long left = sleepAt - System.currentTimeMillis();
            if (left <= 0) {
                sleepAt = 0;
                fade = 1f;
                stopPlayback(true);
                return;
            }
            if (left < 15000) {
                fade = left / 15000f; // fade out over the last 15 s
                applyVolume();
            }
            main.postDelayed(this, 1000);
        }
    };

    private final Runnable statsTick = new Runnable() {
        @Override
        public void run() {
            long now = System.currentTimeMillis();
            long b = StreamProxy.bytes.get();
            if (lastBytesAt > 0 && state == PLAYING && viaProxy) {
                int k = (int) ((b - lastBytes) * 8 / Math.max(1, now - lastBytesAt));
                if (k != kbps) {
                    kbps = k;
                    if (listener != null) listener.onStateChanged();
                }
            } else if (kbps != 0) {
                kbps = 0;
            }
            lastBytes = b;
            lastBytesAt = now;
            if (sleepAt > 0 && listener != null) listener.onStateChanged();
            main.postDelayed(this, 2000);
        }
    };

    // ------------------------------------------------------------------ state, metadata, notification

    private void onTitle(int tag, String t) {
        if (tag != gen && tag != adoptedTag) return;
        if (!Prefs.get(this).showTitle()) t = "";
        if (t.equals(title)) return;
        title = t;
        updateSession();
        notifyNow();
        if (listener != null) listener.onStateChanged();
    }

    private void setState(int st, String msg) {
        state = st;
        error = msg == null ? "" : msg;
        updateSession();
        notifyNow();
        main.post(() -> {
            if (listener != null) listener.onStateChanged();
        });
        Widget.updateAll(this);
    }

    private void notifyNow() {
        try {
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NOTIF_ID, buildNotification());
        } catch (Exception ignored) {
        }
    }

    private void updateSession() {
        if (Build.VERSION.SDK_INT >= 21 && session != null) Session21.update(session, this);
    }

    static String statusText(Context c) {
        switch (state) {
            case PLAYING:
                return title.length() > 0 ? title : c.getString(R.string.st_playing);
            case LOADING:
                return error.length() > 0 ? error : c.getString(R.string.st_connecting);
            case ERROR:
                return error;
            default:
                return c.getString(R.string.st_stopped);
        }
    }

    private PendingIntent action(String a, int code) {
        Intent i = new Intent(this, RadioService.class).setAction(a);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        if (Build.VERSION.SDK_INT >= 26) return PendingIntent.getForegroundService(this, code, i, flags);
        return PendingIntent.getService(this, code, i, flags);
    }

    @SuppressWarnings("deprecation")
    private Notification buildNotification() {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        String name = current == null ? getString(R.string.app_name) : current.name;
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags);
        boolean active = isActive();
        b.setSmallIcon(active ? android.R.drawable.ic_media_play : android.R.drawable.ic_media_pause)
                .setContentTitle(name)
                .setContentText(statusText(this))
                .setContentIntent(open)
                .setOngoing(active)
                .setDeleteIntent(action("STOP", 5))
                .addAction(android.R.drawable.ic_media_previous, getString(R.string.n_prev), action("PREV", 2))
                .addAction(active ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        getString(active ? R.string.n_stop : R.string.n_play), action(active ? "PAUSE" : "RESUME", 3))
                .addAction(android.R.drawable.ic_media_next, getString(R.string.n_next), action("NEXT", 4));
        if (Build.VERSION.SDK_INT >= 17) b.setShowWhen(false);
        if (Build.VERSION.SDK_INT >= 21) {
            Session21.style(b, session);
            b.setVisibility(Notification.VISIBILITY_PUBLIC);
            b.setCategory(Notification.CATEGORY_TRANSPORT);
        } else {
            b.setPriority(Notification.PRIORITY_LOW);
        }
        return b.build();
    }

    /** MediaSession: steering-wheel buttons, Bluetooth (AVRCP) titles, Android Auto-style controls. */
    @android.annotation.TargetApi(21)
    private static final class Session21 {
        static Object create(final RadioService svc) {
            MediaSession s = new MediaSession(svc, "RadioHR");
            s.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
            s.setCallback(new MediaSession.Callback() {
                @Override public void onPlay() { svc.resumeLast(); }
                @Override public void onPause() { svc.stopPlayback(false); }
                @Override public void onStop() { svc.stopPlayback(false); }
                @Override public void onSkipToNext() { skip(svc, 1); }
                @Override public void onSkipToPrevious() { skip(svc, -1); }

                @Override
                public boolean onMediaButtonEvent(Intent i) {
                    KeyEvent k = i.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                    if (k != null && k.getAction() == KeyEvent.ACTION_DOWN
                            && (k.getKeyCode() == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || k.getKeyCode() == KeyEvent.KEYCODE_HEADSETHOOK)) {
                        if (isActive()) svc.stopPlayback(false);
                        else svc.resumeLast();
                        return true;
                    }
                    return super.onMediaButtonEvent(i);
                }
            });
            Intent mb = new Intent(Intent.ACTION_MEDIA_BUTTON).setClass(svc, MediaButtonReceiver.class);
            int flags = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
            s.setMediaButtonReceiver(PendingIntent.getBroadcast(svc, 9, mb, flags));
            s.setActive(true);
            return s;
        }

        static void release(Object o) {
            ((MediaSession) o).release();
        }

        static void update(Object o, Context c) {
            MediaSession s = (MediaSession) o;
            int st = state == PLAYING ? PlaybackState.STATE_PLAYING
                    : state == LOADING ? PlaybackState.STATE_BUFFERING
                    : state == ERROR ? PlaybackState.STATE_ERROR : PlaybackState.STATE_STOPPED;
            long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                    | PlaybackState.ACTION_STOP | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS;
            PlaybackState.Builder pb = new PlaybackState.Builder().setActions(actions).setState(st, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f);
            if (state == ERROR) pb.setErrorMessage(error);
            s.setPlaybackState(pb.build());
            if (current != null) {
                String t = title.length() > 0 ? title : current.name;
                s.setMetadata(new MediaMetadata.Builder()
                        .putString(MediaMetadata.METADATA_KEY_TITLE, t)
                        .putString(MediaMetadata.METADATA_KEY_ARTIST, title.length() > 0 ? current.name : current.subtitle())
                        .putString(MediaMetadata.METADATA_KEY_ALBUM, c.getString(R.string.app_name))
                        .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, t)
                        .build());
            }
        }

        static void style(Notification.Builder b, Object o) {
            Notification.MediaStyle ms = new Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2);
            if (o != null) ms.setMediaSession(((MediaSession) o).getSessionToken());
            b.setStyle(ms);
        }
    }
}

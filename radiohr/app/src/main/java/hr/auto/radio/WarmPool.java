package hr.auto.radio;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * "Quick start for favourites": finds a working link for every favourite in the background (✓) and
 * keeps the first few connected while the app is open (⚡), so switching presets is instant.
 */
final class WarmPool {
    interface Listener {
        void onWarmChanged();
    }

    private static final long HOT_MS = 180000, REFRESH_MS = 60000, MAX_AGE_MS = 80000;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final ExecutorService bg = Executors.newSingleThreadExecutor();
    private static final Map<String, Entry> pool = new HashMap<>();
    private static final Set<String> resolved = new HashSet<>();
    private static List<Station> targets = new ArrayList<>();
    private static Context app;
    private static long hotUntil;
    private static int tags = -1000;
    static Listener listener;

    private static final class Entry {
        MediaPlayer mp;
        String url;
        long since;
        boolean prepared;
        int tag;
    }

    private WarmPool() {}

    static boolean enabled(Context c) {
        return Prefs.get(c).warm();
    }

    static void setEnabled(Context c, boolean on) {
        Prefs.get(c).put("warm", on);
        if (!on) releaseAll();
    }

    static boolean isHot(Station s) {
        Entry e = pool.get(s.uuid);
        return e != null && e.prepared;
    }

    static boolean isResolved(Station s) {
        return resolved.contains(s.uuid);
    }

    static void warmUp(Context c, List<Station> favs) {
        app = c.getApplicationContext();
        targets = new ArrayList<>(favs);
        touch();
        final List<Station> list = new ArrayList<>(favs);
        bg.execute(() -> {
            StationRepo repo = new StationRepo(app);
            for (Station s : list) {
                if (repo.quickLink(s) == null) {
                    for (String l : repo.candidates(s)) {
                        if (l.endsWith("#video")) continue;
                        StreamResolver.Result r = StreamResolver.probe(l);
                        if (r.playUrl != null) {
                            repo.markWorking(s, r.playUrl);
                            break;
                        }
                    }
                }
                if (repo.quickLink(s) != null) resolved.add(s.uuid);
                notifyChanged();
            }
            main.post(WarmPool::refresh);
        });
    }

    static void touch() {
        hotUntil = System.currentTimeMillis() + HOT_MS;
        main.removeCallbacks(tick);
        main.postDelayed(tick, 15000);
    }

    private static final Runnable tick = () -> {
        if (System.currentTimeMillis() > hotUntil) releaseAll();
        else {
            refresh();
            main.postDelayed(WarmPool.tick2, 15000);
        }
    };
    private static final Runnable tick2 = () -> tick.run();

    @SuppressWarnings("deprecation")
    private static boolean onWifi() {
        try {
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm.getActiveNetworkInfo();
            return ni != null && ni.getType() == ConnectivityManager.TYPE_WIFI;
        } catch (Exception e) {
            return false;
        }
    }

    private static void refresh() {
        if (app == null || !enabled(app) || System.currentTimeMillis() > hotUntil) return;
        Prefs p = Prefs.get(app);
        if (p.wifiOnlyWarm() && !onWifi()) {
            releaseAll();
            return;
        }
        int max = p.warmCount();
        StationRepo repo = new StationRepo(app);
        Set<String> keep = new HashSet<>();
        int n = 0;
        for (Station s : targets) {
            if (n >= max) break;
            if (RadioService.current != null && RadioService.current.uuid.equals(s.uuid) && RadioService.state != RadioService.IDLE) continue;
            String link = repo.quickLink(s);
            if (link == null || link.endsWith("#video")) continue;
            keep.add(s.uuid);
            n++;
            Entry e = pool.get(s.uuid);
            long age = e == null ? Long.MAX_VALUE : System.currentTimeMillis() - e.since;
            if (e == null || !e.url.equals(link) || age > REFRESH_MS) {
                if (e != null) release(e);
                prepare(s.uuid, link);
            }
        }
        for (String k : new ArrayList<>(pool.keySet())) if (!keep.contains(k)) release(pool.remove(k));
        notifyChanged();
    }

    @SuppressWarnings("deprecation")
    @android.annotation.TargetApi(21)
    private static void prepare(final String uuid, String link) {
        final Entry e = new Entry();
        e.url = link;
        e.since = System.currentTimeMillis();
        e.tag = tags--;
        try {
            e.mp = new MediaPlayer();
            if (Build.VERSION.SDK_INT >= 21) {
                e.mp.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            } else {
                e.mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
            }
            Map<String, String> h = new HashMap<>();
            h.put("User-Agent", Net.UA);
            e.mp.setDataSource(app, Uri.parse(RadioService.playable(app, link, false, e.tag)), h);
            e.mp.setOnPreparedListener(mp -> {
                e.prepared = true;
                notifyChanged();
            });
            e.mp.setOnErrorListener((mp, w, x) -> {
                if (pool.get(uuid) == e) pool.remove(uuid);
                release(e);
                notifyChanged();
                return true;
            });
            e.mp.prepareAsync();
            pool.put(uuid, e);
        } catch (Exception ex) {
            release(e);
        }
    }

    private static void release(Entry e) {
        if (e == null || e.mp == null) return;
        try {
            e.mp.reset();
        } catch (Exception ignored) {
        }
        try {
            e.mp.release();
        } catch (Exception ignored) {
        }
        e.mp = null;
    }

    static void releaseAll() {
        for (Entry e : pool.values()) release(e);
        pool.clear();
        notifyChanged();
    }

    /** Hands a ready player to the service. */
    static MediaPlayer take(Station s, String[] link, int[] tag) {
        Entry e = pool.get(s.uuid);
        if (e == null || !e.prepared || System.currentTimeMillis() - e.since > MAX_AGE_MS) return null;
        pool.remove(s.uuid);
        e.mp.setOnPreparedListener(null);
        e.mp.setOnErrorListener(null);
        link[0] = e.url;
        tag[0] = e.tag;
        main.post(WarmPool::refresh);
        return e.mp;
    }

    private static void notifyChanged() {
        main.post(() -> {
            if (listener != null) listener.onWarmChanged();
        });
    }
}

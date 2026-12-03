package hr.auto.radio;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;

import java.util.HashMap;
import java.util.Map;

/**
 * One playing stream. Two implementations:
 *  - {@link Exo}: Media3 ExoPlayer (Android 5+). Starts after about half a second of audio, the way
 *    a browser player does, instead of the several seconds the system MediaPlayer buffers first.
 *  - {@link Mp}: the system MediaPlayer, for Android 4.x head units, HLS, video links and as a fallback.
 */
abstract class Engine {
    interface Callback {
        void onReady(Engine e);

        void onError(Engine e, String why);

        void onEnded(Engine e);
    }

    Callback cb;

    abstract void start();

    abstract void setVolume(float left, float right);

    abstract int sessionId();

    abstract void release();

    /** True when ExoPlayer can be used on this device for this link. */
    static boolean canUseExo(Context c, String uri, boolean hls) {
        if (Build.VERSION.SDK_INT < 21 || hls || uri.endsWith("#video")) return false;
        Prefs p = Prefs.get(c);
        // ExoPlayer has one volume for both speakers: keep the system player when balance is used.
        return p.fastEngine() && p.balance() == 0;
    }

    /** Opens {@code uri} with the best engine; {@code system} forces MediaPlayer. */
    static Engine open(Context c, String uri, boolean hls, boolean system, Callback cb) throws Exception {
        Engine e;
        if (!system && canUseExo(c, uri, hls)) e = new Exo(c, uri);
        else e = new Mp(c, uri);
        e.cb = cb;
        return e;
    }

    /** Wraps a MediaPlayer that is already prepared (quick start for favourites). */
    static Engine adopt(Context c, MediaPlayer prepared, Callback cb) {
        Mp m = new Mp(prepared);
        m.cb = cb;
        m.hook(c);
        return m;
    }

    // ------------------------------------------------------------------ system MediaPlayer

    static final class Mp extends Engine {
        private MediaPlayer mp;
        private final String uri;

        Mp(MediaPlayer prepared) {
            mp = prepared;
            uri = null;
        }

        @android.annotation.TargetApi(21)
        Mp(Context c, String uri) throws Exception {
            this.uri = uri;
            mp = new MediaPlayer();
            if (Build.VERSION.SDK_INT >= 21) {
                mp.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            } else {
                legacyStream(mp);
            }
            mp.setWakeMode(c, PowerManager.PARTIAL_WAKE_LOCK);
            Map<String, String> h = new HashMap<>();
            h.put("User-Agent", Net.UA);
            String clean = uri.endsWith("#video") ? uri.substring(0, uri.length() - 6) : uri;
            mp.setDataSource(c, Uri.parse(clean), h);
            hook(c);
            mp.setOnPreparedListener(m -> {
                if (cb != null) cb.onReady(this);
            });
            mp.prepareAsync();
        }

        void hook(Context c) {
            try {
                mp.setWakeMode(c, PowerManager.PARTIAL_WAKE_LOCK);
            } catch (Exception ignored) {
            }
            mp.setOnErrorListener((m, w, x) -> {
                if (cb != null) cb.onError(this, "error " + w + "/" + x);
                return true;
            });
            mp.setOnCompletionListener(m -> {
                if (cb != null) cb.onEnded(this);
            });
        }

        @SuppressWarnings("deprecation")
        private static void legacyStream(MediaPlayer p) {
            p.setAudioStreamType(AudioManager.STREAM_MUSIC);
        }

        @Override
        void start() {
            mp.start();
        }

        @Override
        void setVolume(float l, float r) {
            try {
                mp.setVolume(l, r);
            } catch (Exception ignored) {
            }
        }

        @Override
        int sessionId() {
            return mp.getAudioSessionId();
        }

        @Override
        void release() {
            cb = null;
            MediaPlayer p = mp;
            if (p == null) return;
            mp = null;
            try {
                p.reset();
            } catch (Exception ignored) {
            }
            try {
                p.release();
            } catch (Exception ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ ExoPlayer

    @android.annotation.TargetApi(21)
    static final class Exo extends Engine {
        /** Audio needed before the first sound, and after a stall. A browser uses about the same. */
        private static final int START_MS = 700, REBUFFER_MS = 2500, MIN_MS = 15000, MAX_MS = 40000;

        private androidx.media3.exoplayer.ExoPlayer p;
        private final int session;
        private boolean readyOnce;

        Exo(Context c, String uri) {
            androidx.media3.exoplayer.DefaultLoadControl load = new androidx.media3.exoplayer.DefaultLoadControl.Builder()
                    .setBufferDurationsMs(MIN_MS, MAX_MS, START_MS, REBUFFER_MS)
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build();
            androidx.media3.datasource.DefaultHttpDataSource.Factory http = new androidx.media3.datasource.DefaultHttpDataSource.Factory()
                    .setUserAgent(Net.UA)
                    .setAllowCrossProtocolRedirects(true)
                    .setConnectTimeoutMs(Math.max(8, Prefs.get(c).timeoutSec()) * 1000)
                    .setReadTimeoutMs(Math.max(8, Prefs.get(c).timeoutSec()) * 1000);
            androidx.media3.extractor.DefaultExtractorsFactory ex = new androidx.media3.extractor.DefaultExtractorsFactory()
                    .setConstantBitrateSeekingEnabled(true);
            androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory src =
                    new androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(
                            new androidx.media3.datasource.DefaultDataSource.Factory(c, http), ex);
            p = new androidx.media3.exoplayer.ExoPlayer.Builder(c)
                    .setLoadControl(load)
                    .setMediaSourceFactory(src)
                    .setWakeMode(androidx.media3.common.C.WAKE_MODE_NETWORK)
                    .setHandleAudioBecomingNoisy(false)
                    .setAudioAttributes(new androidx.media3.common.AudioAttributes.Builder()
                            .setUsage(androidx.media3.common.C.USAGE_MEDIA)
                            .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
                    .build();
            session = androidx.media3.common.util.Util.generateAudioSessionIdV21(c);
            p.setAudioSessionId(session);
            p.addListener(new androidx.media3.common.Player.Listener() {
                @Override
                public void onPlaybackStateChanged(int st) {
                    if (cb == null) return;
                    if (st == androidx.media3.common.Player.STATE_READY && !readyOnce) {
                        readyOnce = true;
                        cb.onReady(Exo.this);
                    } else if (st == androidx.media3.common.Player.STATE_ENDED) {
                        cb.onEnded(Exo.this);
                    }
                }

                @Override
                public void onPlayerError(androidx.media3.common.PlaybackException e) {
                    if (cb != null) cb.onError(Exo.this, e.getErrorCodeName());
                }
            });
            p.setMediaItem(androidx.media3.common.MediaItem.fromUri(uri));
            p.setPlayWhenReady(false);
            p.prepare();
        }

        @Override
        void start() {
            if (p != null) p.setPlayWhenReady(true);
        }

        @Override
        void setVolume(float l, float r) {
            if (p != null) p.setVolume(Math.max(l, r));
        }

        @Override
        int sessionId() {
            return session;
        }

        @Override
        void release() {
            cb = null;
            if (p == null) return;
            androidx.media3.exoplayer.ExoPlayer x = p;
            p = null;
            try {
                x.stop();
            } catch (Exception ignored) {
            }
            try {
                x.release();
            } catch (Exception ignored) {
            }
        }
    }
}

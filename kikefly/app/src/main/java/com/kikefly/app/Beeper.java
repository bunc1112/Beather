package com.kikefly.app;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

/**
 * Audio variometer. Climb: short beeps that get higher and faster the stronger the lift.
 * Strong sink: a steady low tone. Runs in the service, so it works with the screen off.
 */
final class Beeper {
    private static final int RATE = 22050, CHUNK = RATE / 50; // 20 ms

    private volatile double vario;
    private volatile boolean on;
    private volatile float volume = 0.7f, climbFrom = 0.2f, sinkFrom = -3f;
    private volatile boolean sinkTone = true;
    private Thread thread;

    void set(double v) { vario = v; }

    void config(boolean enabled, int volPercent, float climbThreshold, float sinkAlarm, boolean sink) {
        volume = Math.max(0, Math.min(100, volPercent)) / 100f;
        climbFrom = climbThreshold;
        sinkFrom = sinkAlarm;
        sinkTone = sink;
        if (enabled) start();
        else stop();
    }

    synchronized void start() {
        if (on) return;
        on = true;
        thread = new Thread(this::loop, "vario-audio");
        thread.start();
    }

    synchronized void stop() {
        on = false;
        thread = null;
    }

    private void loop() {
        AudioTrack t;
        try {
            int min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            t = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(Math.max(min, CHUNK * 4))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            t.play();
        } catch (Exception e) {
            on = false;
            return;
        }
        short[] buf = new short[CHUNK];
        double phase = 0, cyclePos = 0, amp = 0;
        while (on) {
            double v = vario;
            double freq = 0, cycle = 1, duty = 0;
            if (v >= climbFrom) {
                freq = Math.min(1700, 650 + 130 * v);
                cycle = Math.max(0.11, 0.55 - 0.07 * v); // seconds per beep
                duty = 0.5;
            } else if (sinkTone && v <= sinkFrom) {
                freq = Math.max(180, 320 + 25 * (v - sinkFrom));
                cycle = 1;
                duty = 1;
            }
            for (int i = 0; i < CHUNK; i++) {
                cyclePos += 1.0 / RATE;
                if (cyclePos >= cycle) cyclePos -= cycle;
                boolean sound = freq > 0 && cyclePos < cycle * duty;
                // short fade in/out so beeps do not click
                double target = sound ? volume : 0;
                amp += (target - amp) * 0.02;
                if (freq > 0) phase += 2 * Math.PI * freq / RATE;
                if (phase > 2 * Math.PI) phase -= 2 * Math.PI;
                buf[i] = (short) (Math.sin(phase) * amp * 30000);
            }
            t.write(buf, 0, CHUNK);
        }
        try {
            t.stop();
        } catch (Exception ignored) {
        }
        t.release();
    }
}

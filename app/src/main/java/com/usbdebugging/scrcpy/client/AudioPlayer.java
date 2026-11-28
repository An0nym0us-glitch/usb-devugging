package com.usbdebugging.scrcpy.client;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

import java.io.DataInputStream;
import java.io.IOException;

/** Plays the raw 48 kHz stereo PCM audio stream (requires Android 11+ on the target). */
final class AudioPlayer {
    private static final int RAW = 0x00726177;

    private final DataInputStream in;
    private final ScrcpySession.Callback callback;
    private volatile boolean running;
    private Thread thread;
    private AudioTrack track;

    AudioPlayer(DataInputStream in, ScrcpySession.Callback callback) {
        this.in = in;
        this.callback = callback;
    }

    void start() {
        running = true;
        thread = new Thread(this::run, "audio");
        thread.setDaemon(true);
        thread.start();
    }

    private void run() {
        try {
            int codecId = in.readInt();
            if (codecId == 0) {
                callback.onStatus("Audio not available (target needs Android 11+)");
                return;
            }
            if (codecId != RAW) {
                callback.onStatus(String.format("Unsupported audio codec 0x%08x", codecId));
                return;
            }
            int rate = 48000;
            int channels = AudioFormat.CHANNEL_OUT_STEREO;
            int enc = AudioFormat.ENCODING_PCM_16BIT;
            int min = AudioTrack.getMinBufferSize(rate, channels, enc);
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(rate).setChannelMask(channels).setEncoding(enc).build())
                    .setBufferSizeInBytes(Math.max(min, rate * 4 / 10)) // ~100 ms
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            track.play();
            byte[] buf = new byte[0];
            while (running) {
                in.readLong(); // pts + flags
                int size = in.readInt();
                if (size < 0 || size > 4 * 1024 * 1024) throw new IOException("Bad audio packet");
                if (buf.length < size) buf = new byte[size];
                in.readFully(buf, 0, size);
                track.write(buf, 0, size);
            }
        } catch (IOException | RuntimeException ignored) {
        } finally {
            release();
        }
    }

    private synchronized void release() {
        if (track != null) {
            try {
                track.stop();
            } catch (RuntimeException ignored) {
            }
            track.release();
            track = null;
        }
    }

    void stop() {
        running = false;
        release();
    }
}

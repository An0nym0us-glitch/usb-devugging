package com.usbdebugging.scrcpy.client;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Build;
import android.view.Surface;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;

/** Demuxes the scrcpy video socket and decodes it to a Surface with MediaCodec. */
public final class VideoDecoder {
    public interface EndListener {
        void onEnded(String reason);
    }

    private static final long FLAG_SESSION = 1L << 63;
    private static final long FLAG_CONFIG = 1L << 62;
    private static final long FLAG_KEY_FRAME = 1L << 61;
    private static final long PTS_MASK = FLAG_KEY_FRAME - 1;

    private final DataInputStream in;
    private final ScrcpySession.Callback callback;
    private final EndListener endListener;
    private final Object codecLock = new Object();

    private Thread thread;
    private volatile boolean running;
    private String mime;
    private Surface surface;
    private volatile MediaCodec codec;
    private Thread drainThread;
    private volatile int width;
    private volatile int height;
    private byte[] lastConfig;
    private boolean waitKeyFrame = true;
    private boolean firstFrameNotified;

    VideoDecoder(DataInputStream in, ScrcpySession.Callback callback, EndListener endListener) {
        this.in = in;
        this.callback = callback;
        this.endListener = endListener;
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    void start() {
        running = true;
        thread = new Thread(this::run, "video");
        thread.start();
    }

    void setSurface(Surface s) {
        synchronized (codecLock) {
            surface = s;
            releaseCodec();
            waitKeyFrame = true;
        }
    }

    private void run() {
        String reason = "Video stream ended";
        try {
            int codecId = in.readInt();
            if (codecId == 0 || codecId == 1) {
                throw new IOException("Video capture failed on the device");
            }
            switch (codecId) {
                case 0x68323634: mime = MediaFormat.MIMETYPE_VIDEO_AVC; break;
                case 0x68323635: mime = MediaFormat.MIMETYPE_VIDEO_HEVC; break;
                case 0x00617631: mime = "video/av01"; break;
                default: throw new IOException(String.format("Unknown video codec 0x%08x", codecId));
            }
            while (running) {
                long header = in.readLong();
                int third = in.readInt();
                if ((header & FLAG_SESSION) != 0) {
                    int w = (int) header;
                    int h = third;
                    synchronized (codecLock) {
                        width = w;
                        height = h;
                        releaseCodec();
                        waitKeyFrame = true;
                    }
                    callback.onVideoSize(w, h);
                    continue;
                }
                int size = third;
                if (size < 0 || size > 64 * 1024 * 1024) throw new IOException("Bad packet size " + size);
                byte[] data = new byte[size];
                in.readFully(data);
                boolean config = (header & FLAG_CONFIG) != 0;
                boolean key = (header & FLAG_KEY_FRAME) != 0;
                long pts = header & PTS_MASK;
                if (config) {
                    lastConfig = data;
                }
                feed(data, config ? 0 : pts, config, key);
            }
        } catch (java.io.EOFException e) {
            reason = "Video stream closed by the device";
        } catch (IOException e) {
            reason = e.getMessage() != null ? e.getMessage() : reason;
        } catch (RuntimeException e) {
            reason = "Decoder error: " + e;
        }
        synchronized (codecLock) {
            releaseCodec();
        }
        if (running) endListener.onEnded(reason);
    }

    private void feed(byte[] data, long pts, boolean config, boolean key) {
        synchronized (codecLock) {
            if (surface == null || width == 0) return;
            if (codec == null) {
                if (!config && !key) return; // need a key frame to start
                createCodec();
                if (!config && lastConfig != null) {
                    queue(lastConfig, 0, MediaCodec.BUFFER_FLAG_CODEC_CONFIG);
                }
            }
            if (!config && waitKeyFrame) {
                if (!key) return;
                waitKeyFrame = false;
            }
            int flags = config ? MediaCodec.BUFFER_FLAG_CODEC_CONFIG : (key ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
            queue(data, pts, flags);
        }
    }

    private void queue(byte[] data, long pts, int flags) {
        MediaCodec c = codec;
        while (running && c == codec) {
            int idx = c.dequeueInputBuffer(10_000);
            if (idx < 0) continue;
            ByteBuffer buf = c.getInputBuffer(idx);
            buf.clear();
            buf.put(data);
            c.queueInputBuffer(idx, 0, data.length, pts, flags);
            return;
        }
    }

    private void createCodec() {
        try {
            MediaFormat format = MediaFormat.createVideoFormat(mime, width, height);
            if (Build.VERSION.SDK_INT >= 30) {
                format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
            }
            format.setInteger(MediaFormat.KEY_PRIORITY, 0);
            MediaCodec c = MediaCodec.createDecoderByType(mime);
            c.configure(format, surface, null, 0);
            c.start();
            codec = c;
            Thread t = new Thread(() -> drain(c), "video-out");
            drainThread = t;
            t.start();
        } catch (IOException | RuntimeException e) {
            codec = null;
            throw new IllegalStateException("Cannot create " + mime + " decoder: " + e.getMessage(), e);
        }
    }

    private void drain(MediaCodec c) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        try {
            while (running && codec == c) {
                int idx = c.dequeueOutputBuffer(info, 10_000);
                if (idx >= 0) {
                    c.releaseOutputBuffer(idx, true);
                    if (!firstFrameNotified) {
                        firstFrameNotified = true;
                        callback.onFirstFrame();
                    }
                }
            }
        } catch (IllegalStateException ignored) {
            // codec released
        }
    }

    private void releaseCodec() {
        MediaCodec c = codec;
        if (c == null) return;
        codec = null;
        Thread t = drainThread;
        drainThread = null;
        if (t != null) {
            try {
                t.join(500);
            } catch (InterruptedException ignored) {
            }
        }
        try {
            c.stop();
        } catch (RuntimeException ignored) {
        }
        c.release();
    }

    void stop() {
        running = false;
        if (thread != null) thread.interrupt();
        synchronized (codecLock) {
            releaseCodec();
        }
    }
}

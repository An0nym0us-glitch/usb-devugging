package com.usbdebugging.scrcpy.client;

import android.content.Context;
import android.view.Surface;

import com.usbdebugging.scrcpy.adb.AdbConnection;
import com.usbdebugging.scrcpy.adb.AdbStream;
import com.usbdebugging.scrcpy.adb.AdbSync;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Random;

/** Pushes and starts the official scrcpy server on the target, then wires video/audio/control. */
public final class ScrcpySession implements Closeable {
    public static final String SERVER_VERSION = "5.0.1";
    private static final String SERVER_PATH = "/data/local/tmp/scrcpy-server.jar";

    public interface Callback {
        void onStatus(String line);

        void onVideoSize(int width, int height);

        void onFirstFrame();

        void onDisconnected(String reason);
    }

    private final AdbConnection adb;
    private final ScrcpyOptions options;
    private final Callback callback;

    private AdbStream shell;
    private AdbStream videoStream;
    private AdbStream audioStream;
    private AdbStream controlStream;
    private VideoDecoder video;
    private AudioPlayer audio;
    private Controller controller;
    private volatile boolean closed;
    private String deviceName = "";
    private Surface surface;
    private boolean surfaceLost;

    public ScrcpySession(AdbConnection adb, ScrcpyOptions options, Callback callback) {
        this.adb = adb;
        this.options = options;
        this.callback = callback;
    }

    public void start(Context context) throws IOException, InterruptedException {
        callback.onStatus("Pushing scrcpy-server " + SERVER_VERSION + "…");
        try (InputStream in = context.getAssets().open("scrcpy-server.jar")) {
            AdbSync.push(adb, in, SERVER_PATH, 0644);
        }

        int scid = new Random().nextInt() & 0x7fffffff;
        String scidHex = String.format("%08x", scid);
        String cmd = "CLASSPATH=" + SERVER_PATH + " app_process / com.genymobile.scrcpy.Server "
                + SERVER_VERSION + " scid=" + scidHex + " log_level=info tunnel_forward=true"
                + " control=true cleanup=true" + options.toServerArgs();
        callback.onStatus("Starting server…");
        shell = adb.open("shell:" + cmd);
        Thread log = new Thread(this::pumpServerLog, "scrcpy-log");
        log.setDaemon(true);
        log.start();

        String socket = "localabstract:scrcpy_" + scidHex;
        videoStream = openWithRetry(socket);
        DataInputStream vin = new DataInputStream(videoStream.getInputStream());
        vin.readUnsignedByte(); // dummy byte (forward tunnel)
        if (options.audio) {
            audioStream = adb.open(socket);
        }
        controlStream = adb.open(socket);

        byte[] meta = new byte[64];
        vin.readFully(meta);
        int end = 0;
        while (end < meta.length && meta[end] != 0) end++;
        deviceName = new String(meta, 0, end, StandardCharsets.UTF_8);
        callback.onStatus("Connected to " + deviceName);

        controller = new Controller(controlStream);
        controller.start();

        synchronized (this) {
            video = new VideoDecoder(vin, callback, this::onStreamEnded);
            video.setSurface(surface);
            video.start();
        }

        if (audioStream != null) {
            audio = new AudioPlayer(new DataInputStream(audioStream.getInputStream()), callback);
            audio.start();
        }

        if (options.turnScreenOff) {
            controller.setDisplayPower(false);
        }
    }

    private AdbStream openWithRetry(String socket) throws IOException, InterruptedException {
        IOException last = null;
        for (int i = 0; i < 100 && !closed; i++) {
            try {
                return adb.open(socket);
            } catch (IOException e) {
                last = e;
                if (!adb.isAlive() || shell.isClosed()) break;
                Thread.sleep(100);
            }
        }
        throw new IOException("scrcpy server did not start" + (last != null ? ": " + last.getMessage() : ""));
    }

    private void pumpServerLog() {
        byte[] buf = new byte[4096];
        StringBuilder line = new StringBuilder();
        try {
            InputStream in = shell.getInputStream();
            int r;
            while ((r = in.read(buf)) != -1) {
                line.append(new String(buf, 0, r, StandardCharsets.UTF_8));
                int nl;
                while ((nl = line.indexOf("\n")) >= 0) {
                    String l = line.substring(0, nl).trim();
                    line.delete(0, nl + 1);
                    if (!l.isEmpty()) callback.onStatus("[server] " + l);
                }
            }
        } catch (IOException ignored) {
        }
        if (line.length() > 0) callback.onStatus("[server] " + line.toString().trim());
        onStreamEnded("Server stopped");
    }

    private void onStreamEnded(String reason) {
        if (closed) return;
        callback.onDisconnected(reason);
    }

    public String getDeviceName() {
        return deviceName;
    }

    public Controller getController() {
        return controller;
    }

    public VideoDecoder getVideo() {
        return video;
    }

    /** May be called before or after start(). */
    public synchronized void setSurface(Surface s) {
        surface = s;
        if (s == null) {
            surfaceLost = true;
        }
        if (video == null) return;
        video.setSurface(s);
        // After the surface was destroyed (app in background), ask for a new key frame.
        // Only once capture is running: the server crashes on a reset before that.
        if (s != null && surfaceLost && video.getWidth() > 0 && controller != null) {
            surfaceLost = false;
            controller.resetVideo();
        }
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (controller != null) controller.stop();
        if (video != null) video.stop();
        if (audio != null) audio.stop();
        closeQuietly(controlStream);
        closeQuietly(audioStream);
        closeQuietly(videoStream);
        closeQuietly(shell);
    }

    private static void closeQuietly(AdbStream s) {
        if (s != null) s.close();
    }
}

package com.usbdebugging.scrcpy.client;

import android.view.KeyEvent;

import com.usbdebugging.scrcpy.adb.AdbStream;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Serializes scrcpy control messages (input injection etc.) to the control socket. */
public final class Controller {
    private static final int TYPE_INJECT_KEYCODE = 0;
    private static final int TYPE_INJECT_TEXT = 1;
    private static final int TYPE_INJECT_TOUCH_EVENT = 2;
    private static final int TYPE_INJECT_SCROLL_EVENT = 3;
    private static final int TYPE_BACK_OR_SCREEN_ON = 4;
    private static final int TYPE_EXPAND_NOTIFICATION_PANEL = 5;
    private static final int TYPE_EXPAND_SETTINGS_PANEL = 6;
    private static final int TYPE_COLLAPSE_PANELS = 7;
    private static final int TYPE_SET_DISPLAY_POWER = 10;
    private static final int TYPE_ROTATE_DEVICE = 11;
    private static final int TYPE_RESET_VIDEO = 17;

    public static final int ACTION_DOWN = 0;
    public static final int ACTION_UP = 1;
    public static final int ACTION_MOVE = 2;

    private final AdbStream stream;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private Thread receiver;

    Controller(AdbStream stream) {
        this.stream = stream;
    }

    void start() {
        // Device messages (clipboard, uhid output, ack) are not used: just drain them.
        receiver = new Thread(() -> {
            byte[] buf = new byte[4096];
            try {
                InputStream in = stream.getInputStream();
                while (in.read(buf) != -1) {
                    // ignore
                }
            } catch (IOException ignored) {
            }
        }, "control-in");
        receiver.setDaemon(true);
        receiver.start();
    }

    void stop() {
        executor.shutdownNow();
    }

    private void send(byte[] msg) {
        if (executor.isShutdown()) return;
        executor.execute(() -> {
            try {
                stream.write(msg, 0, msg.length);
            } catch (IOException ignored) {
            }
        });
    }

    public void injectTouch(int action, long pointerId, int x, int y, int screenW, int screenH, float pressure) {
        ByteBuffer b = ByteBuffer.allocate(32);
        b.put((byte) TYPE_INJECT_TOUCH_EVENT);
        b.put((byte) action);
        b.putLong(pointerId);
        b.putInt(x);
        b.putInt(y);
        b.putShort((short) screenW);
        b.putShort((short) screenH);
        b.putShort(toU16FixedPoint(pressure));
        b.putInt(0); // action button
        b.putInt(0); // buttons
        send(b.array());
    }

    public void injectScroll(int x, int y, int screenW, int screenH, float hScroll, float vScroll) {
        ByteBuffer b = ByteBuffer.allocate(21);
        b.put((byte) TYPE_INJECT_SCROLL_EVENT);
        b.putInt(x);
        b.putInt(y);
        b.putShort((short) screenW);
        b.putShort((short) screenH);
        b.putShort(toI16FixedPoint(hScroll / 16f));
        b.putShort(toI16FixedPoint(vScroll / 16f));
        b.putInt(0);
        send(b.array());
    }

    public void injectKeycode(int action, int keycode, int repeat, int metaState) {
        ByteBuffer b = ByteBuffer.allocate(14);
        b.put((byte) TYPE_INJECT_KEYCODE);
        b.put((byte) action);
        b.putInt(keycode);
        b.putInt(repeat);
        b.putInt(metaState);
        send(b.array());
    }

    public void pressKey(int keycode) {
        injectKeycode(KeyEvent.ACTION_DOWN, keycode, 0, 0);
        injectKeycode(KeyEvent.ACTION_UP, keycode, 0, 0);
    }

    public void injectText(String text) {
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        if (utf8.length > 300) {
            utf8 = java.util.Arrays.copyOf(utf8, 300);
        }
        ByteBuffer b = ByteBuffer.allocate(5 + utf8.length);
        b.put((byte) TYPE_INJECT_TEXT);
        b.putInt(utf8.length);
        b.put(utf8);
        send(b.array());
    }

    public void backOrScreenOn() {
        send(new byte[]{TYPE_BACK_OR_SCREEN_ON, (byte) KeyEvent.ACTION_DOWN});
        send(new byte[]{TYPE_BACK_OR_SCREEN_ON, (byte) KeyEvent.ACTION_UP});
    }

    public void expandNotificationPanel() {
        send(new byte[]{TYPE_EXPAND_NOTIFICATION_PANEL});
    }

    public void expandSettingsPanel() {
        send(new byte[]{TYPE_EXPAND_SETTINGS_PANEL});
    }

    public void collapsePanels() {
        send(new byte[]{TYPE_COLLAPSE_PANELS});
    }

    public void setDisplayPower(boolean on) {
        send(new byte[]{TYPE_SET_DISPLAY_POWER, (byte) (on ? 1 : 0)});
    }

    public void rotateDevice() {
        send(new byte[]{TYPE_ROTATE_DEVICE});
    }

    void resetVideo() {
        send(new byte[]{TYPE_RESET_VIDEO});
    }

    private static short toU16FixedPoint(float f) {
        if (f >= 1f) return (short) 0xffff;
        if (f <= 0f) return 0;
        return (short) (int) (f * 65536f);
    }

    private static short toI16FixedPoint(float f) {
        if (f >= 1f) return Short.MAX_VALUE;
        if (f <= -1f) return Short.MIN_VALUE;
        return (short) (f * 32768f);
    }
}

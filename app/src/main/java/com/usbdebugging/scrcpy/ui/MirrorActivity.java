package com.usbdebugging.scrcpy.ui;

import android.app.Activity;
import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.usbdebugging.scrcpy.R;
import com.usbdebugging.scrcpy.adb.AdbConnection;
import com.usbdebugging.scrcpy.adb.AdbKey;
import com.usbdebugging.scrcpy.adb.AdbTransport;
import com.usbdebugging.scrcpy.adb.TcpTransport;
import com.usbdebugging.scrcpy.adb.UsbTransport;
import com.usbdebugging.scrcpy.client.Controller;
import com.usbdebugging.scrcpy.client.ScrcpyOptions;
import com.usbdebugging.scrcpy.client.ScrcpySession;

public class MirrorActivity extends Activity implements ScrcpySession.Callback, SurfaceHolder.Callback {
    public static final String EXTRA_USB_DEVICE = "usb_device";
    public static final String EXTRA_TCP_HOST = "tcp_host";

    private static final String KEYBOARD_SENTINEL = "        ";

    private SurfaceView surfaceView;
    private FrameLayout container;
    private TextView status;
    private EditText keyboardSink;
    private final StringBuilder log = new StringBuilder();

    private volatile AdbConnection adb;
    private volatile ScrcpySession session;
    private volatile boolean destroyed;
    private boolean ignoreTextChange;
    private int videoW, videoH;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_mirror);
        container = findViewById(R.id.videoContainer);
        surfaceView = findViewById(R.id.surface);
        status = findViewById(R.id.status);
        keyboardSink = findViewById(R.id.keyboardSink);
        surfaceView.getHolder().addCallback(this);
        surfaceView.setOnTouchListener(this::onTouch);
        surfaceView.setOnGenericMotionListener(this::onGenericMotion);
        container.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) fitSurface();
        });
        buildNavBar();
        setupKeyboardSink();
        hideSystemUi();

        Thread t = new Thread(this::connect, "connect");
        t.setDaemon(true);
        t.start();
    }

    @SuppressWarnings("deprecation")
    private void connect() {
        AdbTransport transport = null;
        try {
            ScrcpyOptions options = ScrcpyOptions.load(getSharedPreferences("settings", MODE_PRIVATE));
            String tcpHost = getIntent().getStringExtra(EXTRA_TCP_HOST);
            if (tcpHost != null) {
                String h = tcpHost;
                int port = 5555;
                int colon = h.lastIndexOf(':');
                if (colon > 0) {
                    port = Integer.parseInt(h.substring(colon + 1));
                    h = h.substring(0, colon);
                }
                onStatus("Connecting to " + h + ":" + port + "…");
                transport = new TcpTransport(h, port);
            } else {
                UsbDevice device = Build.VERSION.SDK_INT >= 33
                        ? getIntent().getParcelableExtra(EXTRA_USB_DEVICE, UsbDevice.class)
                        : getIntent().getParcelableExtra(EXTRA_USB_DEVICE);
                if (device == null) throw new IllegalStateException("No USB device");
                onStatus("Opening USB device…");
                transport = new UsbTransport((UsbManager) getSystemService(Context.USB_SERVICE), device);
            }
            AdbKey key = AdbKey.loadOrCreate(getFilesDir());
            AdbConnection conn = new AdbConnection(transport, key, "scrcpy-mobile@" + Build.MODEL.replace(' ', '_'));
            adb = conn;
            onStatus("ADB handshake over " + transport.describe() + "…");
            conn.connect(() -> onStatus("➜ Accept \"Allow USB debugging\" on the other phone"
                    + " (tick \"Always allow\")"), 120_000);
            if (destroyed) return;
            onStatus("ADB connected: " + conn.getDeviceBanner());

            ScrcpySession s = new ScrcpySession(conn, options, this);
            session = s;
            s.start(this);
            runOnUiThread(() -> {
                SurfaceHolder holder = surfaceView.getHolder();
                if (holder.getSurface() != null && holder.getSurface().isValid()) {
                    s.setSurface(holder.getSurface());
                }
            });
        } catch (Exception e) {
            if (transport != null && adb == null) {
                try {
                    transport.close();
                } catch (Exception ignored) {
                }
            }
            onDisconnected("Error: " + e.getMessage());
        }
    }

    // ---- ScrcpySession.Callback ----

    @Override
    public void onStatus(String line) {
        runOnUiThread(() -> {
            if (log.length() > 4000) log.delete(0, log.length() - 3000);
            log.append(line).append('\n');
            status.setText(log);
        });
    }

    @Override
    public void onVideoSize(int width, int height) {
        runOnUiThread(() -> {
            videoW = width;
            videoH = height;
            fitSurface();
        });
    }

    @Override
    public void onFirstFrame() {
        runOnUiThread(() -> status.setVisibility(View.GONE));
    }

    @Override
    public void onDisconnected(String reason) {
        runOnUiThread(() -> {
            if (destroyed) return;
            status.setVisibility(View.VISIBLE);
            onStatus("Disconnected: " + reason);
        });
    }

    // ---- Surface ----

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        ScrcpySession s = session;
        if (s != null && s.getVideo() != null) s.setSurface(holder.getSurface());
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        ScrcpySession s = session;
        if (s != null) s.setSurface(null);
    }

    private void fitSurface() {
        int cw = container.getWidth(), ch = container.getHeight();
        if (cw == 0 || ch == 0 || videoW == 0 || videoH == 0) return;
        int w = cw, h = (int) ((long) cw * videoH / videoW);
        if (h > ch) {
            h = ch;
            w = (int) ((long) ch * videoW / videoH);
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h, Gravity.CENTER);
        surfaceView.setLayoutParams(lp);
    }

    // ---- Input ----

    private Controller controller() {
        ScrcpySession s = session;
        return s != null ? s.getController() : null;
    }

    private boolean onTouch(View v, MotionEvent e) {
        Controller c = controller();
        if (c == null || videoW == 0) return true;
        int action = e.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                sendPointer(c, v, e, e.getActionIndex(), Controller.ACTION_DOWN);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                sendPointer(c, v, e, e.getActionIndex(), Controller.ACTION_UP);
                break;
            case MotionEvent.ACTION_MOVE:
                for (int i = 0; i < e.getPointerCount(); i++) {
                    sendPointer(c, v, e, i, Controller.ACTION_MOVE);
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                for (int i = 0; i < e.getPointerCount(); i++) {
                    sendPointer(c, v, e, i, Controller.ACTION_UP);
                }
                break;
            default:
                break;
        }
        return true;
    }

    private void sendPointer(Controller c, View v, MotionEvent e, int index, int action) {
        int x = clamp((int) (e.getX(index) * videoW / v.getWidth()), videoW - 1);
        int y = clamp((int) (e.getY(index) * videoH / v.getHeight()), videoH - 1);
        float pressure = action == Controller.ACTION_UP ? 0f : 1f;
        c.injectTouch(action, e.getPointerId(index), x, y, videoW, videoH, pressure);
    }

    private boolean onGenericMotion(View v, MotionEvent e) {
        Controller c = controller();
        if (c == null || videoW == 0) return false;
        if (e.isFromSource(InputDevice.SOURCE_CLASS_POINTER) && e.getActionMasked() == MotionEvent.ACTION_SCROLL) {
            int x = clamp((int) (e.getX() * videoW / v.getWidth()), videoW - 1);
            int y = clamp((int) (e.getY() * videoH / v.getHeight()), videoH - 1);
            c.injectScroll(x, y, videoW, videoH, e.getAxisValue(MotionEvent.AXIS_HSCROLL),
                    e.getAxisValue(MotionEvent.AXIS_VSCROLL));
            return true;
        }
        return false;
    }

    private static int clamp(int v, int max) {
        return Math.max(0, Math.min(v, max));
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        Controller c = controller();
        int code = event.getKeyCode();
        if (c != null && code != KeyEvent.KEYCODE_BACK && code != KeyEvent.KEYCODE_VOLUME_UP
                && code != KeyEvent.KEYCODE_VOLUME_DOWN && event.getDevice() != null
                && !event.getDevice().isVirtual()
                && event.getAction() != KeyEvent.ACTION_MULTIPLE && !keyboardSink.isFocused()) {
            // hardware keyboard: forward raw key events
            c.injectKeycode(event.getAction(), code, event.getRepeatCount(), event.getMetaState());
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        Controller c = controller();
        if (c != null) {
            c.backOrScreenOn();
        } else {
            super.onBackPressed();
        }
    }

    private void setupKeyboardSink() {
        resetSink();
        keyboardSink.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (ignoreTextChange) return;
                Controller c = controller();
                String text = s.toString();
                if (c != null) {
                    if (text.length() < KEYBOARD_SENTINEL.length()) {
                        for (int i = text.length(); i < KEYBOARD_SENTINEL.length(); i++) {
                            c.pressKey(KeyEvent.KEYCODE_DEL);
                        }
                    } else if (text.startsWith(KEYBOARD_SENTINEL) && text.length() > KEYBOARD_SENTINEL.length()) {
                        String added = text.substring(KEYBOARD_SENTINEL.length());
                        for (String part : added.split("\n", -1)) {
                            if (!part.isEmpty()) c.injectText(part);
                        }
                        int nl = added.length() - added.replace("\n", "").length();
                        for (int i = 0; i < nl; i++) c.pressKey(KeyEvent.KEYCODE_ENTER);
                    }
                }
                resetSink();
            }
        });
        keyboardSink.setOnEditorActionListener((v, actionId, event) -> {
            Controller c = controller();
            if (c != null) c.pressKey(KeyEvent.KEYCODE_ENTER);
            return true;
        });
        keyboardSink.setOnKeyListener((v, keyCode, event) -> {
            Controller c = controller();
            if (c == null) return false;
            if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_DEL) {
                // only when the IME sends real key events and the sentinel didn't change
                if (event.getAction() == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_ENTER) {
                    c.pressKey(KeyEvent.KEYCODE_ENTER);
                    return true;
                }
            }
            return false;
        });
    }

    private void resetSink() {
        ignoreTextChange = true;
        keyboardSink.setText(KEYBOARD_SENTINEL);
        keyboardSink.setSelection(KEYBOARD_SENTINEL.length());
        ignoreTextChange = false;
    }

    private void toggleKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (keyboardSink.isFocused()) {
            imm.hideSoftInputFromWindow(keyboardSink.getWindowToken(), 0);
            keyboardSink.clearFocus();
            surfaceView.requestFocus();
        } else {
            keyboardSink.requestFocus();
            resetSink();
            imm.showSoftInput(keyboardSink, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    // ---- Navigation bar ----

    private void buildNavBar() {
        LinearLayout bar = findViewById(R.id.navBar);
        addButton(bar, "◁", () -> withController(Controller::backOrScreenOn));
        addButton(bar, "○", () -> withController(c -> c.pressKey(KeyEvent.KEYCODE_HOME)));
        addButton(bar, "▢", () -> withController(c -> c.pressKey(KeyEvent.KEYCODE_APP_SWITCH)));
        addButton(bar, "🔉", () -> withController(c -> c.pressKey(KeyEvent.KEYCODE_VOLUME_DOWN)));
        addButton(bar, "🔊", () -> withController(c -> c.pressKey(KeyEvent.KEYCODE_VOLUME_UP)));
        addButton(bar, "⏻", () -> withController(c -> c.pressKey(KeyEvent.KEYCODE_POWER)));
        addButton(bar, "⌨", this::toggleKeyboard);
        addButton(bar, "☰", () -> withController(Controller::expandNotificationPanel));
        addButton(bar, "⟳", () -> withController(Controller::rotateDevice));
        addButton(bar, "✕", this::finish);
    }

    private interface ControllerAction {
        void run(Controller c);
    }

    private void withController(ControllerAction a) {
        Controller c = controller();
        if (c != null) a.run(c);
    }

    private void addButton(LinearLayout bar, String label, Runnable r) {
        Button b = new Button(this, null, android.R.attr.borderlessButtonStyle);
        b.setText(label);
        b.setTextColor(0xFFEEEEEE);
        b.setTextSize(18);
        b.setPadding(0, 0, 0, 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setFocusable(false);
        b.setOnClickListener(v -> r.run());
        bar.addView(b, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
    }

    @SuppressWarnings("deprecation")
    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        ScrcpySession s = session;
        AdbConnection a = adb;
        new Thread(() -> {
            if (s != null) s.close();
            if (a != null) a.close();
        }).start();
        super.onDestroy();
    }
}

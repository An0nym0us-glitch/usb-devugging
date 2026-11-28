package com.usbdebugging.scrcpy.ui;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.usbdebugging.scrcpy.R;
import com.usbdebugging.scrcpy.adb.UsbTransport;
import com.usbdebugging.scrcpy.client.ScrcpyOptions;

public class MainActivity extends Activity {
    private static final String ACTION_USB_PERMISSION = "com.usbdebugging.scrcpy.USB_PERMISSION";
    private static final String[] CODECS = {"h264", "h265", "av1"};

    private UsbManager usbManager;
    private SharedPreferences prefs;
    private LinearLayout usbList;
    private EditText host, maxSize, bitRate, maxFps;
    private Spinner codec;
    private CheckBox audio, stayAwake, screenOff, showTouches, powerOffOnClose;

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            UsbDevice device = getDevice(intent);
            if (ACTION_USB_PERMISSION.equals(action)) {
                if (device != null && intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                    launchUsb(device);
                } else {
                    Toast.makeText(MainActivity.this, "USB permission denied", Toast.LENGTH_SHORT).show();
                }
            } else {
                refreshUsb();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        usbManager = (UsbManager) getSystemService(USB_SERVICE);
        prefs = getSharedPreferences("settings", MODE_PRIVATE);

        usbList = findViewById(R.id.usbList);
        host = findViewById(R.id.host);
        maxSize = findViewById(R.id.maxSize);
        bitRate = findViewById(R.id.bitRate);
        maxFps = findViewById(R.id.maxFps);
        codec = findViewById(R.id.codec);
        audio = findViewById(R.id.audio);
        stayAwake = findViewById(R.id.stayAwake);
        screenOff = findViewById(R.id.screenOff);
        showTouches = findViewById(R.id.showTouches);
        powerOffOnClose = findViewById(R.id.powerOffOnClose);

        codec.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, CODECS));
        loadSettings();

        findViewById(R.id.refresh).setOnClickListener(v -> refreshUsb());
        findViewById(R.id.connectTcp).setOnClickListener(v -> launchTcp());

        IntentFilter filter = new IntentFilter(ACTION_USB_PERMISSION);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(usbReceiver, filter);
        }
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        if (intent != null && UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(intent.getAction())) {
            UsbDevice device = getDevice(intent);
            if (device != null && UsbTransport.findAdbInterface(device) != null) {
                connectUsb(device);
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshUsb();
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveSettings();
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(usbReceiver);
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    private static UsbDevice getDevice(Intent intent) {
        if (Build.VERSION.SDK_INT >= 33) {
            return intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice.class);
        }
        return intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
    }

    private void refreshUsb() {
        usbList.removeAllViews();
        if (!getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_USB_HOST)) {
            addInfo("⚠ This phone reports no USB host (OTG) support, so it cannot see other "
                    + "phones over USB. Use the Wi-Fi option instead.");
        }
        java.util.Collection<UsbDevice> devices = usbManager.getDeviceList().values();
        if (devices.isEmpty()) {
            addInfo("No USB device seen at all — this phone is not acting as USB host right now.\n"
                    + "• Use an OTG adapter on THIS phone's side (with a C-to-C cable either phone "
                    + "may become host; try swapping the cable ends or re-plugging).\n"
                    + "• Xiaomi/Redmi, Oppo, Realme, Vivo: turn on Settings → OTG on this phone "
                    + "(it switches itself off after ~10 min).\n"
                    + "• The other phone should start charging when connected correctly.");
            return;
        }
        for (UsbDevice d : devices) {
            String name = describe(d);
            if (UsbTransport.findAdbInterface(d) != null) {
                Button b = new Button(this);
                b.setText("Mirror " + name);
                b.setAllCaps(false);
                b.setOnClickListener(v -> connectUsb(d));
                usbList.addView(b);
            } else {
                StringBuilder itfs = new StringBuilder();
                for (int i = 0; i < d.getInterfaceCount(); i++) {
                    android.hardware.usb.UsbInterface itf = d.getInterface(i);
                    itfs.append(String.format(" %02x/%02x/%02x", itf.getInterfaceClass(),
                            itf.getInterfaceSubclass(), itf.getInterfaceProtocol()));
                }
                addInfo("Found " + name + ", but it has no ADB interface (interfaces:" + itfs + ").\n"
                        + "→ On it, turn on Developer options → USB debugging (toggle it off and on "
                        + "again), and set USB mode to \"File transfer\".");
            }
        }
    }

    private void addInfo(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setPadding(0, 8, 0, 8);
        usbList.addView(t);
    }

    private static String describe(UsbDevice d) {
        String name = null;
        try {
            name = (d.getManufacturerName() != null ? d.getManufacturerName() + " " : "")
                    + (d.getProductName() != null ? d.getProductName() : "");
        } catch (SecurityException ignored) {
            // some Android versions hide names until permission is granted
        }
        if (name == null || name.trim().isEmpty()) name = "USB device";
        return name.trim() + String.format(" (%04x:%04x)", d.getVendorId(), d.getProductId());
    }

    private void connectUsb(UsbDevice device) {
        saveSettings();
        if (usbManager.hasPermission(device)) {
            launchUsb(device);
            return;
        }
        Intent i = new Intent(ACTION_USB_PERMISSION).setPackage(getPackageName());
        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        PendingIntent pi = PendingIntent.getBroadcast(this, 0, i, flags);
        usbManager.requestPermission(device, pi);
    }

    private void launchUsb(UsbDevice device) {
        Intent i = new Intent(this, MirrorActivity.class);
        i.putExtra(MirrorActivity.EXTRA_USB_DEVICE, device);
        startActivity(i);
    }

    private void launchTcp() {
        saveSettings();
        String h = host.getText().toString().trim();
        if (h.isEmpty()) {
            Toast.makeText(this, "Enter the target IP address", Toast.LENGTH_SHORT).show();
            return;
        }
        prefs.edit().putString("host", h).apply();
        Intent i = new Intent(this, MirrorActivity.class);
        i.putExtra(MirrorActivity.EXTRA_TCP_HOST, h);
        startActivity(i);
    }

    private void loadSettings() {
        ScrcpyOptions o = ScrcpyOptions.load(prefs);
        host.setText(prefs.getString("host", ""));
        maxSize.setText(String.valueOf(o.maxSize));
        bitRate.setText(String.valueOf(o.bitRateMbps));
        maxFps.setText(String.valueOf(o.maxFps));
        for (int i = 0; i < CODECS.length; i++) {
            if (CODECS[i].equals(o.videoCodec)) codec.setSelection(i);
        }
        audio.setChecked(o.audio);
        stayAwake.setChecked(o.stayAwake);
        screenOff.setChecked(o.turnScreenOff);
        showTouches.setChecked(o.showTouches);
        powerOffOnClose.setChecked(o.powerOffOnClose);
    }

    private void saveSettings() {
        ScrcpyOptions o = new ScrcpyOptions();
        o.maxSize = parse(maxSize, o.maxSize);
        o.bitRateMbps = Math.max(1, parse(bitRate, o.bitRateMbps));
        o.maxFps = parse(maxFps, o.maxFps);
        o.videoCodec = CODECS[Math.max(0, codec.getSelectedItemPosition())];
        o.audio = audio.isChecked();
        o.stayAwake = stayAwake.isChecked();
        o.turnScreenOff = screenOff.isChecked();
        o.showTouches = showTouches.isChecked();
        o.powerOffOnClose = powerOffOnClose.isChecked();
        o.save(prefs);
    }

    private static int parse(EditText e, int def) {
        try {
            return Math.max(0, Integer.parseInt(e.getText().toString().trim()));
        } catch (NumberFormatException ex) {
            return def;
        }
    }
}

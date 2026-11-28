package com.usbdebugging.scrcpy.client;

import android.content.SharedPreferences;

/** User-facing mirroring settings, mapped to scrcpy server arguments. */
public final class ScrcpyOptions {
    public int maxSize = 1280;
    public int bitRateMbps = 8;
    public int maxFps = 60;
    public String videoCodec = "h264";
    public boolean audio = true;
    public boolean stayAwake = true;
    public boolean turnScreenOff = false;
    public boolean showTouches = false;
    public boolean powerOffOnClose = false;

    public static ScrcpyOptions load(SharedPreferences p) {
        ScrcpyOptions o = new ScrcpyOptions();
        o.maxSize = p.getInt("maxSize", o.maxSize);
        o.bitRateMbps = p.getInt("bitRate", o.bitRateMbps);
        o.maxFps = p.getInt("maxFps", o.maxFps);
        o.videoCodec = p.getString("codec", o.videoCodec);
        o.audio = p.getBoolean("audio", o.audio);
        o.stayAwake = p.getBoolean("stayAwake", o.stayAwake);
        o.turnScreenOff = p.getBoolean("screenOff", o.turnScreenOff);
        o.showTouches = p.getBoolean("showTouches", o.showTouches);
        o.powerOffOnClose = p.getBoolean("powerOffOnClose", o.powerOffOnClose);
        return o;
    }

    public void save(SharedPreferences p) {
        p.edit()
                .putInt("maxSize", maxSize)
                .putInt("bitRate", bitRateMbps)
                .putInt("maxFps", maxFps)
                .putString("codec", videoCodec)
                .putBoolean("audio", audio)
                .putBoolean("stayAwake", stayAwake)
                .putBoolean("screenOff", turnScreenOff)
                .putBoolean("showTouches", showTouches)
                .putBoolean("powerOffOnClose", powerOffOnClose)
                .apply();
    }

    String toServerArgs() {
        StringBuilder sb = new StringBuilder();
        sb.append(" video_codec=").append(videoCodec);
        if (maxSize > 0) sb.append(" max_size=").append(maxSize);
        sb.append(" video_bit_rate=").append(bitRateMbps * 1_000_000);
        if (maxFps > 0) sb.append(" max_fps=").append(maxFps);
        sb.append(" audio=").append(audio);
        if (audio) sb.append(" audio_codec=raw");
        sb.append(" stay_awake=").append(stayAwake);
        sb.append(" show_touches=").append(showTouches);
        sb.append(" power_off_on_close=").append(powerOffOnClose);
        sb.append(" clipboard_autosync=false");
        return sb.toString();
    }
}

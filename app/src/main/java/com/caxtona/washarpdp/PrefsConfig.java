package com.caxtona.washarpdp;

import android.content.Context;
import android.content.SharedPreferences;

public final class PrefsConfig {

    public static final String MODULE_PKG = "com.caxtona.washarpdp";
    public static final String PREFS_NAME = "washarpdp_prefs";

    public static final String KEY_ENABLED = "enabled";
    public static final String KEY_QUALITY = "quality";
    public static final String KEY_SHARPEN = "sharpen";
    public static final String KEY_TARGET_SIZE = "target_size";
    public static final String KEY_FORCE_UPSCALE = "force_upscale";
    public static final String KEY_SEND_TOAST = "send_toast";

    public static final boolean DEFAULT_ENABLED = true;
    public static final int DEFAULT_QUALITY = 98;
    public static final int DEFAULT_SHARPEN = 35;
    public static final int DEFAULT_TARGET_SIZE = 640;
    public static final boolean DEFAULT_FORCE_UPSCALE = false;
    public static final boolean DEFAULT_SEND_TOAST = true;

    public final boolean enabled;
    public final int quality;
    public final int sharpen;
    public final int targetSize;
    public final boolean forceUpscale;
    public final boolean sendToast;
    public final boolean worldReadable;

    public PrefsConfig(
            boolean enabled,
            int quality,
            int sharpen,
            int targetSize,
            boolean forceUpscale,
            boolean sendToast,
            boolean worldReadable
    ) {
        this.enabled = enabled;
        this.quality = quality;
        this.sharpen = sharpen;
        this.targetSize = targetSize;
        this.forceUpscale = forceUpscale;
        this.sendToast = sendToast;
        this.worldReadable = worldReadable;
    }

    public static PrefsConfig defaults() {
        return new PrefsConfig(
                DEFAULT_ENABLED,
                DEFAULT_QUALITY,
                DEFAULT_SHARPEN,
                DEFAULT_TARGET_SIZE,
                DEFAULT_FORCE_UPSCALE,
                DEFAULT_SEND_TOAST,
                false
        );
    }

    @SuppressWarnings("deprecation")
    public static OpenResult openPrefs(Context context) {
        try {
            SharedPreferences sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_WORLD_READABLE);
            return new OpenResult(sp, true);
        } catch (SecurityException ignored) {
            SharedPreferences sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            return new OpenResult(sp, false);
        }
    }

    public static PrefsConfig load(Context context) {
        OpenResult open = openPrefs(context);
        SharedPreferences sp = open.prefs;
        return new PrefsConfig(
                sp.getBoolean(KEY_ENABLED, DEFAULT_ENABLED),
                clamp(sp.getInt(KEY_QUALITY, DEFAULT_QUALITY), 75, 100),
                clamp(sp.getInt(KEY_SHARPEN, DEFAULT_SHARPEN), 0, 100),
                normalizeSize(sp.getInt(KEY_TARGET_SIZE, DEFAULT_TARGET_SIZE)),
                sp.getBoolean(KEY_FORCE_UPSCALE, DEFAULT_FORCE_UPSCALE),
                sp.getBoolean(KEY_SEND_TOAST, DEFAULT_SEND_TOAST),
                open.worldReadable
        );
    }

    public static boolean save(Context context, PrefsConfig cfg) {
        OpenResult open = openPrefs(context);
        open.prefs.edit()
                .putBoolean(KEY_ENABLED, cfg.enabled)
                .putInt(KEY_QUALITY, clamp(cfg.quality, 75, 100))
                .putInt(KEY_SHARPEN, clamp(cfg.sharpen, 0, 100))
                .putInt(KEY_TARGET_SIZE, normalizeSize(cfg.targetSize))
                .putBoolean(KEY_FORCE_UPSCALE, cfg.forceUpscale)
                .putBoolean(KEY_SEND_TOAST, cfg.sendToast)
                .commit();
        return open.worldReadable;
    }

    public static int clamp(int value, int min, int max) {
        if (value < min) {
            return min;
        }
        if (value > max) {
            return max;
        }
        return value;
    }

    public static int normalizeSize(int size) {
        if (size == 720 || size == 1080) {
            return size;
        }
        return 640;
    }

    public static final class OpenResult {
        public final SharedPreferences prefs;
        public final boolean worldReadable;

        OpenResult(SharedPreferences prefs, boolean worldReadable) {
            this.prefs = prefs;
            this.worldReadable = worldReadable;
        }
    }
}

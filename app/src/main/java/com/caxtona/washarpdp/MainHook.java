package com.caxtona.washarpdp;

import android.app.Activity;
import android.app.Application;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class MainHook implements IXposedHookLoadPackage {

    public static final String HOOK_VERSION = "3.0.0";

    private static final String PKG_WA = "com.whatsapp";
    private static final String PKG_WAB = "com.whatsapp.w4b";
    private static final String RECEIVER_CLASS = "com.caxtona.washarpdp.TelemetryReceiver";
    private static final String ACTION_TELEMETRY = "com.caxtona.washarpdp.ACTION_DP_TELEMETRY";
    private static final String EXTRA_JSON = "json";
    private static final String LOG_FILE_NAME = "washarpdp_log.jsonl";
    private static final long MAX_LOG_BYTES = 262144L;
    private static final long CROP_WINDOW_MS = 60000L;
    private static final int MAX_EXTRAS_LEN = 2000;

    private static final String CROP_CLASS = "com.whatsapp.crop.CropImage";
    private static final String[] LOG_ACTIVITY_KEYWORDS = new String[] {
            "cropimage", "profileinfo", "capturephoto"
    };

    private static final Object LOG_LOCK = new Object();
    private static final AtomicBoolean LOADED_EMITTED = new AtomicBoolean(false);
    private static final Map<Bitmap, ScaleMeta> SCALED_MAP =
            Collections.synchronizedMap(new WeakHashMap<Bitmap, ScaleMeta>());
    private static final ThreadLocal<Boolean> IN_HOOK = new ThreadLocal<Boolean>() {
        @Override
        protected Boolean initialValue() {
            return Boolean.FALSE;
        }
    };

    private static volatile WeakReference<Context> appCtxRef = new WeakReference<>(null);
    private static volatile XSharedPreferences sharedPrefs = null;
    private static volatile String targetPkg = "";
    private static volatile String lastActivity = "";
    private static volatile long lastCropActivityMs = 0L;
    private static volatile String lastScaleSig = "";
    private static volatile long lastScaleMs = 0L;

    private static final class ConfigSnapshot {
        final PrefsConfig cfg;
        final String prefsMode;

        ConfigSnapshot(PrefsConfig cfg, String prefsMode) {
            this.cfg = cfg;
            this.prefsMode = prefsMode;
        }
    }

    private static final class ScaleMeta {
        final int origW;
        final int origH;

        ScaleMeta(int origW, int origH) {
            this.origW = origW;
            this.origH = origH;
        }
    }

    private static final class CompressMeta {
        final int origW;
        final int origH;
        final int outW;
        final int outH;
        final String format;
        final int origQuality;
        final int quality;
        final String prefsMode;
        final String caller;
        final String note;
        final CountingOutputStream cos;

        CompressMeta(
                int origW,
                int origH,
                int outW,
                int outH,
                String format,
                int origQuality,
                int quality,
                String prefsMode,
                String caller,
                String note,
                CountingOutputStream cos
        ) {
            this.origW = origW;
            this.origH = origH;
            this.outW = outW;
            this.outH = outH;
            this.format = format;
            this.origQuality = origQuality;
            this.quality = quality;
            this.prefsMode = prefsMode;
            this.caller = caller;
            this.note = note;
            this.cos = cos;
        }
    }

    private static final class CountingOutputStream extends FilterOutputStream {
        private long count = 0L;

        CountingOutputStream(OutputStream out) {
            super(out);
        }

        @Override
        public void write(int b) throws IOException {
            out.write(b);
            count++;
        }

        @Override
        public void write(byte[] b) throws IOException {
            write(b, 0, b.length);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
            count += len;
        }

        long getCount() {
            return count;
        }
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!PKG_WA.equals(lpparam.packageName) && !PKG_WAB.equals(lpparam.packageName)) {
            return;
        }
        if (!lpparam.packageName.equals(lpparam.processName)) {
            return;
        }

        targetPkg = lpparam.packageName;
        LOADED_EMITTED.set(false);
        initPrefs();
        XposedBridge.log("[WaSharpDP v" + HOOK_VERSION + "] loaded in " + targetPkg);

        hookApplicationCreate();
        hookActivityCreate();
        hookActivityResume();
        hookCreateScaledBitmap();
        hookCreateBitmapMatrix();
        hookBitmapCompress();
    }

    private void initPrefs() {
        try {
            sharedPrefs = new XSharedPreferences(PrefsConfig.MODULE_PKG, PrefsConfig.PREFS_NAME);
        } catch (Throwable t) {
            sharedPrefs = null;
            XposedBridge.log("[WaSharpDP] XSharedPreferences init failed: " + t.getMessage());
        }
    }

    private static ConfigSnapshot readConfig() {
        XSharedPreferences sp = sharedPrefs;
        if (sp == null) {
            try {
                sp = new XSharedPreferences(PrefsConfig.MODULE_PKG, PrefsConfig.PREFS_NAME);
                sharedPrefs = sp;
            } catch (Throwable ignored) {
                return new ConfigSnapshot(PrefsConfig.defaults(), "DEFAULT");
            }
        }
        try {
            sp.reload();
            boolean hasKeys = false;
            try {
                hasKeys = !sp.getAll().isEmpty();
            } catch (Throwable ignored) {
                hasKeys = sp.contains(PrefsConfig.KEY_ENABLED);
            }
            PrefsConfig cfg = new PrefsConfig(
                    sp.getBoolean(PrefsConfig.KEY_ENABLED, PrefsConfig.DEFAULT_ENABLED),
                    PrefsConfig.clamp(sp.getInt(PrefsConfig.KEY_QUALITY, PrefsConfig.DEFAULT_QUALITY), 75, 100),
                    PrefsConfig.clamp(sp.getInt(PrefsConfig.KEY_SHARPEN, PrefsConfig.DEFAULT_SHARPEN), 0, 100),
                    PrefsConfig.normalizeSize(sp.getInt(PrefsConfig.KEY_TARGET_SIZE, PrefsConfig.DEFAULT_TARGET_SIZE)),
                    sp.getBoolean(PrefsConfig.KEY_FORCE_UPSCALE, PrefsConfig.DEFAULT_FORCE_UPSCALE),
                    sp.getBoolean(PrefsConfig.KEY_SEND_TOAST, PrefsConfig.DEFAULT_SEND_TOAST),
                    hasKeys
            );
            return new ConfigSnapshot(cfg, hasKeys ? "LIVE" : "DEFAULT");
        } catch (Throwable ignored) {
            return new ConfigSnapshot(PrefsConfig.defaults(), "DEFAULT");
        }
    }

    private static void maybeEmitLoaded(Context ctx) {
        if (ctx != null) {
            appCtxRef = new WeakReference<>(ctx);
        }
        if (ctx == null || !LOADED_EMITTED.compareAndSet(false, true)) {
            return;
        }
        ConfigSnapshot snap = readConfig();
        String note = "Q" + snap.cfg.quality
                + " • S" + snap.cfg.sharpen + "%"
                + " • Probe " + snap.cfg.targetSize + "px"
                + (snap.cfg.enabled ? "" : " (BYPASS OFF)");
        emitEvent(
                "HOOK_LOADED",
                snap.prefsMode,
                "",
                0,
                0,
                0,
                0,
                0,
                0,
                0L,
                0L,
                false,
                snap.cfg.sharpen,
                true,
                "",
                "",
                note
        );
    }

    private void hookApplicationCreate() {
        try {
            XposedHelpers.findAndHookMethod(
                    Application.class,
                    "onCreate",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (Boolean.TRUE.equals(IN_HOOK.get())) {
                                return;
                            }
                            IN_HOOK.set(true);
                            try {
                                Application app = (Application) param.thisObject;
                                if (app != null) {
                                    maybeEmitLoaded(app);
                                }
                            } catch (Throwable ignored) {
                            } finally {
                                IN_HOOK.set(Boolean.FALSE);
                            }
                        }
                    }
            );
        } catch (Throwable t) {
            XposedBridge.log("[WaSharpDP] Application.onCreate hook failed: " + t.getMessage());
        }
    }

    private void hookActivityCreate() {
        try {
            XposedHelpers.findAndHookMethod(
                    Activity.class,
                    "onCreate",
                    Bundle.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (Boolean.TRUE.equals(IN_HOOK.get())) {
                                return;
                            }
                            IN_HOOK.set(true);
                            try {
                                Activity act = (Activity) param.thisObject;
                                if (act == null) {
                                    return;
                                }
                                Context appCtx = act.getApplicationContext();
                                maybeEmitLoaded(appCtx != null ? appCtx : act);

                                String name = act.getClass().getName();
                                if (!isCropActivity(name)) {
                                    return;
                                }
                                lastActivity = name;
                                lastCropActivityMs = System.currentTimeMillis();
                                ConfigSnapshot snap = readConfig();
                                inspectAndMaybePatchCropIntent(act.getIntent(), snap);
                                if (snap.cfg.sendToast) {
                                    showToast("WaSharpDP v" + HOOK_VERSION + " ready (Q"
                                            + snap.cfg.quality + " S" + snap.cfg.sharpen + "%)", Toast.LENGTH_SHORT);
                                }
                            } catch (Throwable t) {
                                emitError("onCreate", t);
                            } finally {
                                IN_HOOK.set(Boolean.FALSE);
                            }
                        }
                    }
            );
        } catch (Throwable t) {
            XposedBridge.log("[WaSharpDP] Activity.onCreate hook failed: " + t.getMessage());
        }
    }

    @SuppressWarnings("deprecation")
    private static void inspectAndMaybePatchCropIntent(Intent intent, ConfigSnapshot snap) {
        if (intent == null) {
            return;
        }
        PrefsConfig cfg = snap.cfg;
        Bundle extras = intent.getExtras();
        StringBuilder dump = new StringBuilder();
        StringBuilder notes = new StringBuilder();

        if (intent.getDataString() != null) {
            dump.append("data=").append(shorten(intent.getDataString(), 120));
        }

        if (extras != null) {
            Set<String> keys = extras.keySet();
            List<String> sortedKeys = new ArrayList<>(keys);
            Collections.sort(sortedKeys);

            for (int i = 0; i < sortedKeys.size(); i++) {
                String key = sortedKeys.get(i);
                Object val;
                try {
                    val = extras.get(key);
                } catch (Throwable ignored) {
                    val = "<unreadable>";
                }
                if (dump.length() > 0) {
                    dump.append(" | ");
                }
                if (dump.length() < MAX_EXTRAS_LEN) {
                    dump.append(key).append('=').append(shorten(String.valueOf(val), 90));
                }

                if (!cfg.enabled || cfg.targetSize <= 640 || val == null) {
                    continue;
                }
                String lk = key.toLowerCase(Locale.US);
                if (lk.contains("aspect")) {
                    continue;
                }
                if (val instanceof Integer) {
                    int iv = (Integer) val;
                    boolean sizeKey = lk.contains("output") || lk.contains("size")
                            || lk.contains("width") || lk.contains("height")
                            || lk.contains("crop") || lk.contains("dim");
                    boolean byteLimitKey = lk.contains("maxfile") || lk.contains("filesize")
                            || lk.contains("maxbytes") || lk.contains("byte");
                    if (sizeKey && iv == 640) {
                        intent.putExtra(key, cfg.targetSize);
                        appendNote(notes, key + ":640->" + cfg.targetSize);
                    } else if (byteLimitKey && iv >= 16384 && iv < 1048576) {
                        intent.putExtra(key, 2097152);
                        appendNote(notes, key + ":" + iv + "->2097152");
                    }
                } else if (val instanceof Long) {
                    long lv = (Long) val;
                    boolean byteLimitKey = lk.contains("maxfile") || lk.contains("filesize")
                            || lk.contains("maxbytes") || lk.contains("byte");
                    if (byteLimitKey && lv >= 16384L && lv < 1048576L) {
                        intent.putExtra(key, 2097152L);
                        appendNote(notes, key + ":" + lv + "->2097152");
                    }
                }
            }
        }

        boolean patched = notes.length() > 0;
        emitEvent(
                "INTENT",
                snap.prefsMode,
                "CROP_EXTRAS",
                0,
                0,
                0,
                0,
                0,
                0,
                0L,
                0L,
                patched,
                0,
                true,
                "",
                dump.toString(),
                patched ? notes.toString() : "no 640 int extras matched"
        );
    }

    private void hookActivityResume() {
        try {
            XposedHelpers.findAndHookMethod(
                    Activity.class,
                    "onResume",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (Boolean.TRUE.equals(IN_HOOK.get())) {
                                return;
                            }
                            IN_HOOK.set(true);
                            try {
                                Activity act = (Activity) param.thisObject;
                                if (act == null) {
                                    return;
                                }
                                Context appCtx = act.getApplicationContext();
                                maybeEmitLoaded(appCtx != null ? appCtx : act);

                                String name = act.getClass().getName();
                                lastActivity = name;
                                if (isCropActivity(name) || isProfileActivity(name)) {
                                    lastCropActivityMs = System.currentTimeMillis();
                                }
                                if (shouldLogActivity(name)) {
                                    emitEvent("ACTIVITY", "", "", 0, 0, 0, 0, 0, 0, 0L, 0L, false, 0, true, "", "", "");
                                }
                            } catch (Throwable ignored) {
                            } finally {
                                IN_HOOK.set(Boolean.FALSE);
                            }
                        }
                    }
            );
        } catch (Throwable t) {
            XposedBridge.log("[WaSharpDP] Activity.onResume hook failed: " + t.getMessage());
        }
    }

    private void hookCreateScaledBitmap() {
        try {
            XposedHelpers.findAndHookMethod(
                    Bitmap.class,
                    "createScaledBitmap",
                    Bitmap.class,
                    int.class,
                    int.class,
                    boolean.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (Boolean.TRUE.equals(IN_HOOK.get())) {
                                return;
                            }
                            IN_HOOK.set(true);
                            try {
                                Bitmap src = (Bitmap) param.args[0];
                                Bitmap res = (Bitmap) param.getResult();
                                if (src != null && res != null) {
                                    recordScale(src, res, "createScaledBitmap");
                                }
                            } catch (Throwable ignored) {
                            } finally {
                                IN_HOOK.set(Boolean.FALSE);
                            }
                        }
                    }
            );
        } catch (Throwable t) {
            XposedBridge.log("[WaSharpDP] createScaledBitmap hook failed: " + t.getMessage());
        }
    }

    private void hookCreateBitmapMatrix() {
        try {
            XposedHelpers.findAndHookMethod(
                    Bitmap.class,
                    "createBitmap",
                    Bitmap.class,
                    int.class,
                    int.class,
                    int.class,
                    int.class,
                    Matrix.class,
                    boolean.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (Boolean.TRUE.equals(IN_HOOK.get())) {
                                return;
                            }
                            IN_HOOK.set(true);
                            try {
                                Bitmap src = (Bitmap) param.args[0];
                                Bitmap res = (Bitmap) param.getResult();
                                if (src != null && res != null && src != res) {
                                    recordScale(src, res, "createBitmapMatrix");
                                }
                            } catch (Throwable ignored) {
                            } finally {
                                IN_HOOK.set(Boolean.FALSE);
                            }
                        }
                    }
            );
        } catch (Throwable t) {
            XposedBridge.log("[WaSharpDP] createBitmap(Matrix) hook failed: " + t.getMessage());
        }
    }

    private void recordScale(Bitmap src, Bitmap res, String op) {
        int outW = res.getWidth();
        int outH = res.getHeight();
        int origW = src.getWidth();
        int origH = src.getHeight();
        if (Math.max(outW, outH) < 240 && Math.max(origW, origH) < 240) {
            return;
        }
        if (!isRecentCrop()) {
            return;
        }
        ScaleMeta prev = SCALED_MAP.get(src);
        int rootW = prev != null ? prev.origW : origW;
        int rootH = prev != null ? prev.origH : origH;
        SCALED_MAP.put(res, new ScaleMeta(rootW, rootH));

        if (origW != outW || origH != outH) {
            long now = System.currentTimeMillis();
            String sig = op + "|" + rootW + "x" + rootH + "->" + outW + "x" + outH;
            if (!sig.equals(lastScaleSig) || (now - lastScaleMs) > 400L) {
                lastScaleSig = sig;
                lastScaleMs = now;
                emitEvent("SCALE", "", op, rootW, rootH, outW, outH, 0, 0, 0L, 0L, false, 0, true, captureCallerFrames(), "", "");
            }
        }
    }

    private void hookBitmapCompress() {
        try {
            XposedHelpers.findAndHookMethod(
                    Bitmap.class,
                    "compress",
                    Bitmap.CompressFormat.class,
                    int.class,
                    OutputStream.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (Boolean.TRUE.equals(IN_HOOK.get())) {
                                return;
                            }
                            IN_HOOK.set(true);
                            Bitmap scaled = null;
                            Bitmap sharpened = null;
                            try {
                                if (!(param.thisObject instanceof Bitmap)) {
                                    return;
                                }
                                Bitmap bmp = (Bitmap) param.thisObject;
                                Bitmap.CompressFormat fmtObj = (Bitmap.CompressFormat) param.args[0];
                                OutputStream origOut = (OutputStream) param.args[2];
                                if (fmtObj == null || origOut == null) {
                                    return;
                                }

                                int inW = bmp.getWidth();
                                int inH = bmp.getHeight();
                                if (Math.max(inW, inH) < 240 || !isRecentCrop()) {
                                    return;
                                }

                                ScaleMeta meta = SCALED_MAP.get(bmp);
                                int origW = meta != null ? meta.origW : inW;
                                int origH = meta != null ? meta.origH : inH;
                                int origQ = (Integer) param.args[1];
                                String caller = captureCallerFrames();
                                ConfigSnapshot snap = readConfig();
                                PrefsConfig cfg = snap.cfg;

                                boolean isSquareJpeg = fmtObj == Bitmap.CompressFormat.JPEG
                                        && Math.abs(inW - inH) <= 8
                                        && inW >= 320
                                        && inW <= 2048;

                                if (!isSquareJpeg) {
                                    CountingOutputStream cos = new CountingOutputStream(origOut);
                                    param.args[2] = cos;
                                    param.setObjectExtra(
                                            "washarpdp_meta",
                                            new CompressMeta(origW, origH, inW, inH, fmtObj.name(), origQ, origQ,
                                                    snap.prefsMode, caller, "observed (not square JPEG 320-2048)", cos)
                                    );
                                    return;
                                }

                                boolean wantUpscale = cfg.enabled
                                        && cfg.forceUpscale
                                        && cfg.targetSize > Math.max(inW, inH);
                                boolean wantSharpen = cfg.enabled && cfg.sharpen > 0;
                                boolean wantQuality = cfg.enabled && origQ != cfg.quality;

                                if (!wantUpscale && !wantSharpen && !wantQuality) {
                                    CountingOutputStream cos = new CountingOutputStream(origOut);
                                    param.args[2] = cos;
                                    param.setObjectExtra(
                                            "washarpdp_meta",
                                            new CompressMeta(origW, origH, inW, inH, fmtObj.name(), origQ, origQ,
                                                    snap.prefsMode, caller, cfg.enabled ? "already matches target" : "bypass off", cos)
                                    );
                                    return;
                                }

                                long origBytes = measureBytes(bmp, fmtObj, origQ);
                                StringBuilder notes = new StringBuilder();
                                Bitmap working = bmp;

                                if (wantUpscale) {
                                    scaled = Bitmap.createScaledBitmap(working, cfg.targetSize, cfg.targetSize, true);
                                    if (scaled != null) {
                                        working = scaled;
                                        appendNote(notes, "upscaled " + inW + "->" + cfg.targetSize);
                                    }
                                }
                                if (wantSharpen) {
                                    sharpened = applyLumaSharpen(working, cfg.sharpen);
                                    if (sharpened != null) {
                                        working = sharpened;
                                        appendNote(notes, "luma-sharpen " + cfg.sharpen + "%");
                                    }
                                }
                                if (wantQuality) {
                                    appendNote(notes, "Q" + origQ + "->Q" + cfg.quality);
                                }

                                CountingOutputStream cos = new CountingOutputStream(origOut);
                                boolean ok = working.compress(fmtObj, cfg.quality, cos);
                                long outBytes = cos.getCount();
                                int outW = working.getWidth();
                                int outH = working.getHeight();

                                param.setResult(Boolean.valueOf(ok));

                                emitEvent(
                                        "COMPRESS",
                                        snap.prefsMode,
                                        fmtObj.name(),
                                        origW,
                                        origH,
                                        outW,
                                        outH,
                                        origQ,
                                        cfg.quality,
                                        origBytes,
                                        outBytes,
                                        true,
                                        wantSharpen ? cfg.sharpen : 0,
                                        ok,
                                        caller,
                                        "",
                                        notes.toString()
                                );

                                if (cfg.sendToast && ok) {
                                    String msg = String.format(
                                            Locale.US,
                                            "WaSharpDP: %dx%d Q%d->Q%d • %.0f->%.0f KB%s",
                                            outW,
                                            outH,
                                            origQ,
                                            cfg.quality,
                                            origBytes / 1024f,
                                            outBytes / 1024f,
                                            wantSharpen ? (" • S" + cfg.sharpen + "%") : ""
                                    );
                                    showToast(msg, Toast.LENGTH_LONG);
                                }
                            } catch (Throwable t) {
                                emitError("compress_override", t);
                            } finally {
                                if (sharpened != null && sharpened != scaled) {
                                    sharpened.recycle();
                                }
                                if (scaled != null) {
                                    scaled.recycle();
                                }
                                IN_HOOK.set(Boolean.FALSE);
                            }
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            Object obj = param.getObjectExtra("washarpdp_meta");
                            if (!(obj instanceof CompressMeta)) {
                                return;
                            }
                            if (Boolean.TRUE.equals(IN_HOOK.get())) {
                                return;
                            }
                            IN_HOOK.set(true);
                            try {
                                CompressMeta m = (CompressMeta) obj;
                                boolean ok = Boolean.TRUE.equals(param.getResult());
                                long bytes = m.cos.getCount();
                                emitEvent(
                                        "COMPRESS",
                                        m.prefsMode,
                                        m.format,
                                        m.origW,
                                        m.origH,
                                        m.outW,
                                        m.outH,
                                        m.origQuality,
                                        m.quality,
                                        bytes,
                                        bytes,
                                        false,
                                        0,
                                        ok,
                                        m.caller,
                                        "",
                                        m.note
                                );
                            } catch (Throwable ignored) {
                            } finally {
                                IN_HOOK.set(Boolean.FALSE);
                            }
                        }
                    }
            );
        } catch (Throwable t) {
            XposedBridge.log("[WaSharpDP] Bitmap.compress hook failed: " + t.getMessage());
        }
    }

    private static long measureBytes(Bitmap bmp, Bitmap.CompressFormat fmt, int quality) {
        if (bmp.getWidth() > 1440 || bmp.getHeight() > 1440) {
            return 0L;
        }
        ByteArrayOutputStream baos = null;
        try {
            baos = new ByteArrayOutputStream(65536);
            boolean ok = bmp.compress(fmt, quality, baos);
            return ok ? baos.size() : 0L;
        } catch (Throwable ignored) {
            return 0L;
        } finally {
            if (baos != null) {
                try {
                    baos.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static Bitmap applyLumaSharpen(Bitmap src, int strengthPercent) {
        if (strengthPercent <= 0) {
            return null;
        }
        int w = src.getWidth();
        int h = src.getHeight();
        if (w < 3 || h < 3 || w > 2048 || h > 2048) {
            return null;
        }
        Bitmap readable = src;
        boolean copiedReadable = false;
        if (Build.VERSION.SDK_INT >= 26 && src.getConfig() == Bitmap.Config.HARDWARE) {
            readable = src.copy(Bitmap.Config.ARGB_8888, false);
            if (readable == null) {
                return null;
            }
            copiedReadable = true;
        }
        try {
            int total = w * h;
            int[] in = new int[total];
            int[] out = new int[total];
            readable.getPixels(in, 0, w, 0, 0, w, h);
            System.arraycopy(in, 0, out, 0, total);

            float k = (strengthPercent / 100f) * 1.15f;
            for (int y = 1; y < h - 1; y++) {
                int row = y * w;
                for (int x = 1; x < w - 1; x++) {
                    int idx = row + x;
                    int c = in[idx];
                    int l = in[idx - 1];
                    int r = in[idx + 1];
                    int u = in[idx - w];
                    int d = in[idx + w];

                    int a = c & 0xFF000000;
                    int cr = (c >> 16) & 0xFF;
                    int cg = (c >> 8) & 0xFF;
                    int cb = c & 0xFF;

                    int avgR = (((l >> 16) & 0xFF) + ((r >> 16) & 0xFF) + ((u >> 16) & 0xFF) + ((d >> 16) & 0xFF)) >> 2;
                    int avgG = (((l >> 8) & 0xFF) + ((r >> 8) & 0xFF) + ((u >> 8) & 0xFF) + ((d >> 8) & 0xFF)) >> 2;
                    int avgB = ((l & 0xFF) + (r & 0xFF) + (u & 0xFF) + (d & 0xFF)) >> 2;

                    int dL = ((cr - avgR) * 77 + (cg - avgG) * 150 + (cb - avgB) * 29) >> 8;
                    int boost = Math.round(dL * k);

                    out[idx] = a | (clampByte(cr + boost) << 16) | (clampByte(cg + boost) << 8) | clampByte(cb + boost);
                }
            }
            Bitmap res = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            res.setPixels(out, 0, w, 0, 0, w, h);
            return res;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (copiedReadable && readable != src) {
                readable.recycle();
            }
        }
    }

    private static int clampByte(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }

    private static boolean isCropActivity(String name) {
        if (name == null) {
            return false;
        }
        return CROP_CLASS.equals(name) || name.toLowerCase(Locale.US).contains("cropimage");
    }

    private static boolean isProfileActivity(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.US);
        return lower.contains("profileinfo") || lower.contains("capturephoto");
    }

    private static boolean shouldLogActivity(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        String lower = name.toLowerCase(Locale.US);
        for (int i = 0; i < LOG_ACTIVITY_KEYWORDS.length; i++) {
            if (lower.contains(LOG_ACTIVITY_KEYWORDS[i])) {
                return true;
            }
        }
        return false;
    }

    private static boolean isRecentCrop() {
        return isCropActivity(lastActivity)
                || (System.currentTimeMillis() - lastCropActivityMs) <= CROP_WINDOW_MS;
    }

    private static String captureCallerFrames() {
        StackTraceElement[] frames = Thread.currentThread().getStackTrace();
        StringBuilder sb = new StringBuilder();
        int kept = 0;
        for (int i = 0; i < frames.length && kept < 10; i++) {
            String cls = frames[i].getClassName();
            if (cls.startsWith("dalvik.system.")
                    || cls.startsWith("java.lang.")
                    || cls.startsWith("android.graphics.")
                    || cls.startsWith("de.robv.android.xposed.")
                    || cls.startsWith("org.matrix.vector.")
                    || cls.startsWith("org.lsposed.")
                    || cls.startsWith("io.github.libxposed.")
                    || cls.startsWith("LSPHooker_")
                    || cls.startsWith(PrefsConfig.MODULE_PKG)) {
                continue;
            }
            if (kept > 0) {
                sb.append(" <- ");
            }
            sb.append(cls).append('.').append(frames[i].getMethodName());
            int line = frames[i].getLineNumber();
            if (line > 0) {
                sb.append(':').append(line);
            }
            kept++;
        }
        return sb.toString();
    }

    private static void showToast(final String message, final int duration) {
        final Context ctx = resolveContext();
        if (ctx == null) {
            return;
        }
        final Looper mainLooper = Looper.getMainLooper();
        if (mainLooper == null) {
            return;
        }
        new Handler(mainLooper).post(new Runnable() {
            @Override
            public void run() {
                try {
                    Toast.makeText(ctx, message, duration).show();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private static Context resolveContext() {
        Context ctx = appCtxRef.get();
        if (ctx != null) {
            return ctx;
        }
        try {
            Class<?> at = XposedHelpers.findClass("android.app.ActivityThread", null);
            Object app = XposedHelpers.callStaticMethod(at, "currentApplication");
            if (app instanceof Context) {
                ctx = (Context) app;
                appCtxRef = new WeakReference<>(ctx);
                return ctx;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void appendNote(StringBuilder sb, String item) {
        if (sb.length() > 0) {
            sb.append(", ");
        }
        sb.append(item);
    }

    private static String shorten(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }

    private static void emitError(String where, Throwable t) {
        String msg = t == null ? "unknown" : (t.getClass().getSimpleName() + ": " + t.getMessage());
        emitEvent("ERROR", "", where, 0, 0, 0, 0, 0, 0, 0L, 0L, false, 0, false, captureCallerFrames(), "", msg);
    }

    private static void emitEvent(
            String event,
            String prefsMode,
            String format,
            int origW,
            int origH,
            int outW,
            int outH,
            int origQuality,
            int quality,
            long origBytes,
            long bytes,
            boolean modified,
            int sharpen,
            boolean success,
            String caller,
            String extras,
            String note
    ) {
        try {
            long ts = System.currentTimeMillis();
            JSONObject obj = new JSONObject();
            obj.put("id", UUID.randomUUID().toString());
            obj.put("ts", ts);
            obj.put("event", event);
            obj.put("pkg", targetPkg);
            obj.put("version", HOOK_VERSION);
            obj.put("prefsMode", prefsMode != null ? prefsMode : "");
            obj.put("activity", lastActivity);
            obj.put("format", format != null ? format : "");
            obj.put("origQuality", origQuality);
            obj.put("quality", quality);
            obj.put("origW", origW);
            obj.put("origH", origH);
            obj.put("outW", outW);
            obj.put("outH", outH);
            obj.put("origBytes", origBytes);
            obj.put("bytes", bytes);
            obj.put("modified", modified);
            obj.put("sharpen", sharpen);
            obj.put("success", success);
            obj.put("thread", Thread.currentThread().getName());
            obj.put("caller", caller != null ? caller : "");
            obj.put("extras", extras != null ? extras : "");
            obj.put("note", note != null ? note : "");
            String json = obj.toString();

            Context ctx = resolveContext();
            if (ctx != null) {
                appendToPrivateJsonl(ctx, json);
                sendLiveBroadcast(ctx, json);
            }

            XposedBridge.log("[WaSharpDP v" + HOOK_VERSION + "] " + event + (modified ? " [MOD]" : "")
                    + " " + origW + "x" + origH + "->" + outW + "x" + outH
                    + " Q" + origQuality + "->Q" + quality
                    + " " + origBytes + "B->" + bytes + "B"
                    + (note != null && !note.isEmpty() ? " (" + note + ")" : ""));
        } catch (Throwable t) {
            XposedBridge.log("[WaSharpDP] emitEvent error: " + t.getMessage());
        }
    }

    private static void appendToPrivateJsonl(Context ctx, String json) {
        synchronized (LOG_LOCK) {
            FileOutputStream fos = null;
            try {
                File dir = ctx.getFilesDir();
                if (dir == null) {
                    return;
                }
                if (!dir.exists()) {
                    dir.mkdirs();
                }
                File logFile = new File(dir, LOG_FILE_NAME);
                boolean append = logFile.exists() && logFile.length() < MAX_LOG_BYTES;
                fos = new FileOutputStream(logFile, append);
                fos.write((json + "\n").getBytes(StandardCharsets.UTF_8));
                fos.flush();
            } catch (Throwable t) {
                XposedBridge.log("[WaSharpDP] JSONL write failed: " + t.getMessage());
            } finally {
                if (fos != null) {
                    try {
                        fos.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        }
    }

    private static void sendLiveBroadcast(Context ctx, String json) {
        try {
            Intent intent = new Intent(ACTION_TELEMETRY);
            intent.setComponent(new ComponentName(PrefsConfig.MODULE_PKG, RECEIVER_CLASS));
            intent.putExtra(EXTRA_JSON, json);
            ctx.sendBroadcast(intent);
        } catch (Throwable ignored) {
        }
    }
}

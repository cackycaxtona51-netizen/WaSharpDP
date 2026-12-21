package com.caxtona.washarpdp;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Matrix;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class MainHook implements IXposedHookLoadPackage {

    private static final String PKG_WA = "com.whatsapp";
    private static final String PKG_WAB = "com.whatsapp.w4b";
    private static final String MODULE_PKG = "com.caxtona.washarpdp";
    private static final String RECEIVER_CLASS = "com.caxtona.washarpdp.TelemetryReceiver";
    private static final String ACTION_TELEMETRY = "com.caxtona.washarpdp.ACTION_DP_TELEMETRY";
    private static final String EXTRA_JSON = "json";
    private static final String LOG_FILE_NAME = "washarpdp_log.jsonl";
    private static final long MAX_LOG_BYTES = 262144L;
    private static final long DP_WINDOW_MS = 45000L;

    private static final String[] KEYWORDS = new String[] {
            "profile", "crop", "avatar", "photo", "picture", "gallery", "mediaview"
    };

    private static final Object LOG_LOCK = new Object();
    private static final Map<Bitmap, ScaleMeta> SCALED_MAP =
            Collections.synchronizedMap(new WeakHashMap<Bitmap, ScaleMeta>());
    private static final ThreadLocal<Boolean> IN_HOOK = new ThreadLocal<Boolean>() {
        @Override
        protected Boolean initialValue() {
            return Boolean.FALSE;
        }
    };

    private static volatile WeakReference<Context> appCtxRef = new WeakReference<>(null);
    private static volatile String targetPkg = "";
    private static volatile String lastActivity = "";
    private static volatile long lastDpActivityMs = 0L;
    private static volatile String lastScaleSig = "";
    private static volatile long lastScaleMs = 0L;

    private static final class ScaleMeta {
        final int origW;
        final int origH;
        final String op;
        final String caller;

        ScaleMeta(int origW, int origH, String op, String caller) {
            this.origW = origW;
            this.origH = origH;
            this.op = op;
            this.caller = caller;
        }
    }

    private static final class CompressMeta {
        final int origW;
        final int origH;
        final int outW;
        final int outH;
        final String format;
        final int quality;
        final String caller;
        final CountingOutputStream cos;

        CompressMeta(int origW, int origH, int outW, int outH, String format, int quality,
                     String caller, CountingOutputStream cos) {
            this.origW = origW;
            this.origH = origH;
            this.outW = outW;
            this.outH = outH;
            this.format = format;
            this.quality = quality;
            this.caller = caller;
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
        XposedBridge.log("[WaSharpDP] Stage 1 hooks loaded in " + targetPkg);

        hookActivityResume();
        hookCreateScaledBitmap();
        hookCreateBitmapMatrix();
        hookBitmapCompress();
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
                                if (appCtx != null) {
                                    appCtxRef = new WeakReference<>(appCtx);
                                }
                                String name = act.getClass().getName();
                                lastActivity = name;
                                if (containsKeyword(name)) {
                                    lastDpActivityMs = System.currentTimeMillis();
                                    emitEvent("ACTIVITY", "", 0, 0, 0, 0, 0, 0L, true, "");
                                }
                            } catch (Throwable ignored) {
                            } finally {
                                IN_HOOK.set(Boolean.FALSE);
                            }
                        }
                    }
            );
        } catch (Throwable t) {
            XposedBridge.log("[WaSharpDP] onResume hook failed: " + t.getMessage());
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
                                if (src == null || res == null) {
                                    return;
                                }
                                recordScale(src, res, "createScaledBitmap");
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
                                if (src == null || res == null || src == res) {
                                    return;
                                }
                                recordScale(src, res, "createBitmapMatrix");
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

        if (Math.max(outW, outH) < 200 && Math.max(origW, origH) < 200) {
            return;
        }

        boolean recentDp = (System.currentTimeMillis() - lastDpActivityMs) <= DP_WINDOW_MS;
        boolean squareCandidate = Math.abs(outW - outH) <= 4 && outW >= 320;
        String caller = "";
        boolean stackMatch = false;

        if (recentDp || squareCandidate) {
            caller = captureCallerFrames();
            stackMatch = containsKeyword(caller);
        }

        ScaleMeta prev = SCALED_MAP.get(src);
        int rootW = prev != null ? prev.origW : origW;
        int rootH = prev != null ? prev.origH : origH;
        SCALED_MAP.put(res, new ScaleMeta(rootW, rootH, op, caller));

        boolean changed = (origW != outW || origH != outH);
        if (changed && Math.max(outW, outH) >= 240 && (recentDp || stackMatch || squareCandidate)) {
            long now = System.currentTimeMillis();
            String sig = op + "|" + rootW + "x" + rootH + "->" + outW + "x" + outH;
            if (!sig.equals(lastScaleSig) || (now - lastScaleMs) > 400L) {
                lastScaleSig = sig;
                lastScaleMs = now;
                emitEvent("SCALE", op, rootW, rootH, outW, outH, 0, 0L, true, caller);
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
                                int outW = bmp.getWidth();
                                int outH = bmp.getHeight();
                                if (Math.max(outW, outH) < 200) {
                                    return;
                                }

                                String fmt = fmtObj.name();
                                int quality = (Integer) param.args[1];
                                long now = System.currentTimeMillis();
                                boolean recentDp = (now - lastDpActivityMs) <= DP_WINDOW_MS;
                                ScaleMeta meta = SCALED_MAP.get(bmp);
                                boolean squareJpeg = "JPEG".equals(fmt) && Math.abs(outW - outH) <= 4 && outW >= 320;
                                String caller = captureCallerFrames();
                                boolean stackMatch = containsKeyword(caller);

                                if (!recentDp && meta == null && !stackMatch && !squareJpeg) {
                                    return;
                                }

                                int origW = meta != null ? meta.origW : outW;
                                int origH = meta != null ? meta.origH : outH;
                                String combinedCaller = caller;
                                if (meta != null && meta.caller != null && !meta.caller.isEmpty() && combinedCaller.isEmpty()) {
                                    combinedCaller = meta.caller;
                                }

                                CountingOutputStream cos = new CountingOutputStream(origOut);
                                param.args[2] = cos;
                                param.setObjectExtra(
                                        "washarpdp_meta",
                                        new CompressMeta(origW, origH, outW, outH, fmt, quality, combinedCaller, cos)
                                );
                            } catch (Throwable ignored) {
                            } finally {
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
                                        m.format,
                                        m.origW,
                                        m.origH,
                                        m.outW,
                                        m.outH,
                                        m.quality,
                                        bytes,
                                        ok,
                                        m.caller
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

    private static boolean containsKeyword(String input) {
        if (input == null || input.isEmpty()) {
            return false;
        }
        String lower = input.toLowerCase(Locale.US);
        for (int i = 0; i < KEYWORDS.length; i++) {
            if (lower.contains(KEYWORDS[i])) {
                return true;
            }
        }
        return false;
    }

    private static String captureCallerFrames() {
        StackTraceElement[] frames = Thread.currentThread().getStackTrace();
        StringBuilder sb = new StringBuilder();
        int kept = 0;
        for (int i = 0; i < frames.length && kept < 6; i++) {
            String cls = frames[i].getClassName();
            if (cls.startsWith("dalvik.system.")
                    || cls.startsWith("java.lang.")
                    || cls.startsWith("android.graphics.")
                    || cls.startsWith("de.robv.android.xposed.")
                    || cls.startsWith(MODULE_PKG)) {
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

    private static void emitEvent(
            String event,
            String format,
            int origW,
            int origH,
            int outW,
            int outH,
            int quality,
            long bytes,
            boolean success,
            String caller
    ) {
        try {
            long ts = System.currentTimeMillis();
            JSONObject obj = new JSONObject();
            obj.put("id", UUID.randomUUID().toString());
            obj.put("ts", ts);
            obj.put("event", event);
            obj.put("pkg", targetPkg);
            obj.put("activity", lastActivity);
            obj.put("format", format != null ? format : "");
            obj.put("quality", quality);
            obj.put("origW", origW);
            obj.put("origH", origH);
            obj.put("outW", outW);
            obj.put("outH", outH);
            obj.put("bytes", bytes);
            obj.put("success", success);
            obj.put("thread", Thread.currentThread().getName());
            obj.put("caller", caller != null ? caller : "");
            String json = obj.toString();

            Context ctx = resolveContext();
            if (ctx != null) {
                appendToPrivateJsonl(ctx, json);
                sendLiveBroadcast(ctx, json);
            }

            XposedBridge.log("[WaSharpDP] " + event + " " + targetPkg
                    + " " + origW + "x" + origH + "->" + outW + "x" + outH
                    + " " + format + " Q" + quality + " " + bytes + "B"
                    + " act=" + lastActivity);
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
            intent.setComponent(new ComponentName(MODULE_PKG, RECEIVER_CLASS));
            intent.putExtra(EXTRA_JSON, json);
            ctx.sendBroadcast(intent);
        } catch (Throwable ignored) {
            // Silently falls back to Root JSONL if Android package visibility blocks delivery.
        }
    }
}

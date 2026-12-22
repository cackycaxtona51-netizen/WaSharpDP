package com.caxtona.washarpdp;

import org.json.JSONObject;

public final class TelemetryEvent {

    private static final int MAX_LINE_LEN = 8192;

    public final String id;
    public final long ts;
    public final String delivery;
    public final String event;
    public final String pkg;
    public final String version;
    public final String prefsMode;
    public final String activity;
    public final String format;
    public final int origQuality;
    public final int quality;
    public final int origW;
    public final int origH;
    public final int outW;
    public final int outH;
    public final long origBytes;
    public final long bytes;
    public final boolean modified;
    public final int sharpen;
    public final boolean success;
    public final String thread;
    public final String caller;
    public final String extras;
    public final String note;
    public final String rawJson;

    private TelemetryEvent(
            String id,
            long ts,
            String delivery,
            String event,
            String pkg,
            String version,
            String prefsMode,
            String activity,
            String format,
            int origQuality,
            int quality,
            int origW,
            int origH,
            int outW,
            int outH,
            long origBytes,
            long bytes,
            boolean modified,
            int sharpen,
            boolean success,
            String thread,
            String caller,
            String extras,
            String note,
            String rawJson
    ) {
        this.id = id;
        this.ts = ts;
        this.delivery = delivery;
        this.event = event;
        this.pkg = pkg;
        this.version = version;
        this.prefsMode = prefsMode;
        this.activity = activity;
        this.format = format;
        this.origQuality = origQuality;
        this.quality = quality;
        this.origW = origW;
        this.origH = origH;
        this.outW = outW;
        this.outH = outH;
        this.origBytes = origBytes;
        this.bytes = bytes;
        this.modified = modified;
        this.sharpen = sharpen;
        this.success = success;
        this.thread = thread;
        this.caller = caller;
        this.extras = extras;
        this.note = note;
        this.rawJson = rawJson;
    }

    public static TelemetryEvent fromJson(String line, String fallbackDelivery) {
        if (line == null) {
            return null;
        }
        String trimmed = line.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_LINE_LEN || !trimmed.startsWith("{")) {
            return null;
        }
        try {
            JSONObject obj = new JSONObject(trimmed);
            String pkg = obj.optString("pkg", "");
            if (!"com.whatsapp".equals(pkg) && !"com.whatsapp.w4b".equals(pkg)) {
                return null;
            }
            String event = obj.optString("event", "");
            if (!"HOOK_LOADED".equals(event)
                    && !"ACTIVITY".equals(event)
                    && !"INTENT".equals(event)
                    && !"SCALE".equals(event)
                    && !"COMPRESS".equals(event)
                    && !"ERROR".equals(event)) {
                return null;
            }
            long ts = obj.optLong("ts", 0L);
            if (ts <= 0L) {
                return null;
            }
            String id = obj.optString("id", "").trim();
            if (id.isEmpty()) {
                id = ts + "|" + event + "|" + pkg + "|" + obj.optLong("bytes", 0L);
            }
            String delivery = obj.optString("delivery", "").trim();
            if (!"LIVE".equals(delivery) && !"ROOT".equals(delivery)) {
                delivery = fallbackDelivery;
            }
            int q = obj.optInt("quality", 0);
            int origQ = obj.optInt("origQuality", q);
            long b = obj.optLong("bytes", 0L);
            long origB = obj.optLong("origBytes", b);

            return new TelemetryEvent(
                    id,
                    ts,
                    delivery,
                    event,
                    pkg,
                    obj.optString("version", ""),
                    obj.optString("prefsMode", ""),
                    obj.optString("activity", ""),
                    obj.optString("format", ""),
                    origQ,
                    q,
                    obj.optInt("origW", 0),
                    obj.optInt("origH", 0),
                    obj.optInt("outW", 0),
                    obj.optInt("outH", 0),
                    origB,
                    b,
                    obj.optBoolean("modified", false),
                    obj.optInt("sharpen", 0),
                    obj.optBoolean("success", true),
                    obj.optString("thread", ""),
                    obj.optString("caller", ""),
                    obj.optString("extras", ""),
                    obj.optString("note", ""),
                    trimmed
            );
        } catch (Throwable ignored) {
            return null;
        }
    }

    public String toPersistedLine() {
        try {
            JSONObject obj = new JSONObject(rawJson);
            obj.put("delivery", delivery);
            return obj.toString();
        } catch (Throwable ignored) {
            return rawJson;
        }
    }
}

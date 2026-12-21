package com.caxtona.washarpdp;

import org.json.JSONObject;

public final class TelemetryEvent {

    private static final int MAX_LINE_LEN = 4096;

    public final String id;
    public final long ts;
    public final String delivery;
    public final String event;
    public final String pkg;
    public final String activity;
    public final String format;
    public final int quality;
    public final int origW;
    public final int origH;
    public final int outW;
    public final int outH;
    public final long bytes;
    public final boolean success;
    public final String thread;
    public final String caller;
    public final String rawJson;

    private TelemetryEvent(
            String id,
            long ts,
            String delivery,
            String event,
            String pkg,
            String activity,
            String format,
            int quality,
            int origW,
            int origH,
            int outW,
            int outH,
            long bytes,
            boolean success,
            String thread,
            String caller,
            String rawJson
    ) {
        this.id = id;
        this.ts = ts;
        this.delivery = delivery;
        this.event = event;
        this.pkg = pkg;
        this.activity = activity;
        this.format = format;
        this.quality = quality;
        this.origW = origW;
        this.origH = origH;
        this.outW = outW;
        this.outH = outH;
        this.bytes = bytes;
        this.success = success;
        this.thread = thread;
        this.caller = caller;
        this.rawJson = rawJson;
    }

    public static TelemetryEvent fromJson(String line, String fallbackDelivery) {
        if (line == null) {
            return null;
        }
        String trimmed = line.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_LINE_LEN) {
            return null;
        }
        try {
            JSONObject obj = new JSONObject(trimmed);
            String pkg = obj.optString("pkg", "");
            if (!"com.whatsapp".equals(pkg) && !"com.whatsapp.w4b".equals(pkg)) {
                return null;
            }
            String event = obj.optString("event", "");
            if (!"ACTIVITY".equals(event) && !"SCALE".equals(event) && !"COMPRESS".equals(event)) {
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

            return new TelemetryEvent(
                    id,
                    ts,
                    delivery,
                    event,
                    pkg,
                    obj.optString("activity", ""),
                    obj.optString("format", ""),
                    obj.optInt("quality", 0),
                    obj.optInt("origW", 0),
                    obj.optInt("origH", 0),
                    obj.optInt("outW", 0),
                    obj.optInt("outH", 0),
                    obj.optLong("bytes", 0L),
                    obj.optBoolean("success", true),
                    obj.optString("thread", ""),
                    obj.optString("caller", ""),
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

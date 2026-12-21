package com.caxtona.washarpdp;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

public final class TelemetryStore {

    public interface Listener {
        void onEventsChanged();
    }

    private static final String FILE_NAME = "events.jsonl";
    private static final int MAX_EVENTS = 100;
    private static final Object LOCK = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private TelemetryStore() {
    }

    public static void addListener(Listener listener) {
        if (listener != null && !LISTENERS.contains(listener)) {
            LISTENERS.add(listener);
        }
    }

    public static void removeListener(Listener listener) {
        if (listener != null) {
            LISTENERS.remove(listener);
        }
    }

    public static List<TelemetryEvent> getEvents(Context context) {
        synchronized (LOCK) {
            List<TelemetryEvent> list = new ArrayList<>(readMapLocked(context).values());
            Collections.sort(list, new Comparator<TelemetryEvent>() {
                @Override
                public int compare(TelemetryEvent a, TelemetryEvent b) {
                    return Long.compare(b.ts, a.ts);
                }
            });
            return list;
        }
    }

    public static boolean addLiveJson(Context context, String rawJson) {
        TelemetryEvent ev = TelemetryEvent.fromJson(rawJson, "LIVE");
        if (ev == null) {
            return false;
        }
        boolean changed;
        synchronized (LOCK) {
            Map<String, TelemetryEvent> map = readMapLocked(context);
            if (map.containsKey(ev.id)) {
                return false;
            }
            map.put(ev.id, ev);
            writeMapLocked(context, map);
            changed = true;
        }
        if (changed) {
            notifyListeners();
        }
        return true;
    }

    public static int mergeRootLines(Context context, List<String> lines) {
        if (lines == null || lines.isEmpty()) {
            return 0;
        }
        int added = 0;
        synchronized (LOCK) {
            Map<String, TelemetryEvent> map = readMapLocked(context);
            for (int i = 0; i < lines.size(); i++) {
                TelemetryEvent ev = TelemetryEvent.fromJson(lines.get(i), "ROOT");
                if (ev != null && !map.containsKey(ev.id)) {
                    map.put(ev.id, ev);
                    added++;
                }
            }
            if (added > 0) {
                writeMapLocked(context, map);
            }
        }
        if (added > 0) {
            notifyListeners();
        }
        return added;
    }

    public static void clearAll(Context context) {
        synchronized (LOCK) {
            File file = new File(context.getFilesDir(), FILE_NAME);
            if (file.exists()) {
                file.delete();
            }
        }
        notifyListeners();
    }

    private static Map<String, TelemetryEvent> readMapLocked(Context context) {
        Map<String, TelemetryEvent> map = new HashMap<>();
        File file = new File(context.getFilesDir(), FILE_NAME);
        if (!file.exists()) {
            return map;
        }
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                TelemetryEvent ev = TelemetryEvent.fromJson(line, "ROOT");
                if (ev != null) {
                    map.put(ev.id, ev);
                }
            }
        } catch (IOException ignored) {
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (IOException ignored) {
                }
            }
        }
        return map;
    }

    private static void writeMapLocked(Context context, Map<String, TelemetryEvent> map) {
        List<TelemetryEvent> list = new ArrayList<>(map.values());
        Collections.sort(list, new Comparator<TelemetryEvent>() {
            @Override
            public int compare(TelemetryEvent a, TelemetryEvent b) {
                return Long.compare(b.ts, a.ts);
            }
        });
        int limit = Math.min(list.size(), MAX_EVENTS);
        File file = new File(context.getFilesDir(), FILE_NAME);
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(file, false);
            for (int i = 0; i < limit; i++) {
                String line = list.get(i).toPersistedLine() + "\n";
                fos.write(line.getBytes(StandardCharsets.UTF_8));
            }
            fos.flush();
        } catch (IOException ignored) {
        } finally {
            if (fos != null) {
                try {
                    fos.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static void notifyListeners() {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                for (Listener l : LISTENERS) {
                    l.onEventsChanged();
                }
            }
        });
    }
}

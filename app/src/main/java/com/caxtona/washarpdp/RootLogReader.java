package com.caxtona.washarpdp;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public final class RootLogReader {

    private static final String PATH_WA = "/data/user/0/com.whatsapp/files/washarpdp_log.jsonl";
    private static final String PATH_WAB = "/data/user/0/com.whatsapp.w4b/files/washarpdp_log.jsonl";
    private static final String META_PREFIX = "__WSD_META__:";
    private static final String OK_MARKER = "__WSD_OK__";

    private RootLogReader() {
    }

    public static final class ReadResult {
        public final boolean rootOk;
        public final List<String> lines;
        public final boolean waExists;
        public final long waBytes;
        public final boolean wabExists;
        public final long wabBytes;
        public final String message;

        public ReadResult(
                boolean rootOk,
                List<String> lines,
                boolean waExists,
                long waBytes,
                boolean wabExists,
                long wabBytes,
                String message
        ) {
            this.rootOk = rootOk;
            this.lines = lines;
            this.waExists = waExists;
            this.waBytes = waBytes;
            this.wabExists = wabExists;
            this.wabBytes = wabBytes;
            this.message = message;
        }
    }

    public static ReadResult readAll() {
        List<String> lines = new ArrayList<>();
        StringBuilder diag = new StringBuilder();
        boolean waExists = false;
        long waBytes = 0L;
        boolean wabExists = false;
        long wabBytes = 0L;
        boolean sawOk = false;

        String cmd = "if [ -f " + PATH_WA + " ]; then "
                + "S=$(wc -c < " + PATH_WA + " 2>/dev/null | tr -d ' \\t\\r\\n'); "
                + "echo \"" + META_PREFIX + "wa:${S:-0}\"; "
                + "cat " + PATH_WA + "; echo; fi; "
                + "if [ -f " + PATH_WAB + " ]; then "
                + "S=$(wc -c < " + PATH_WAB + " 2>/dev/null | tr -d ' \\t\\r\\n'); "
                + "echo \"" + META_PREFIX + "wab:${S:-0}\"; "
                + "cat " + PATH_WAB + "; echo; fi; "
                + "echo \"" + OK_MARKER + "\"";

        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", cmd)
                    .redirectErrorStream(true)
                    .start();
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8)
            );
            String line;
            while ((line = reader.readLine()) != null) {
                String t = line.trim();
                if (t.isEmpty()) {
                    continue;
                }
                if (OK_MARKER.equals(t)) {
                    sawOk = true;
                } else if (t.startsWith(META_PREFIX)) {
                    String rest = t.substring(META_PREFIX.length());
                    int sep = rest.indexOf(':');
                    if (sep > 0) {
                        String who = rest.substring(0, sep);
                        long sz = parseLongSafe(rest.substring(sep + 1));
                        if ("wa".equals(who)) {
                            waExists = true;
                            waBytes = sz;
                        } else if ("wab".equals(who)) {
                            wabExists = true;
                            wabBytes = sz;
                        }
                    }
                } else if (t.startsWith("{")) {
                    lines.add(t);
                } else if (diag.length() < 160) {
                    if (diag.length() > 0) {
                        diag.append(' ');
                    }
                    diag.append(t);
                }
            }
            reader.close();
            int code = process.waitFor();
            if (code != 0 || !sawOk) {
                String err = diag.length() > 0
                        ? diag.toString()
                        : ("exit " + code + " — grant WaSharpDP in Magisk Superuser");
                return new ReadResult(false, lines, false, 0L, false, 0L, err);
            }
            return new ReadResult(true, lines, waExists, waBytes, wabExists, wabBytes, "OK");
        } catch (IOException | InterruptedException e) {
            return new ReadResult(false, lines, false, 0L, false, 0L,
                    e.getClass().getSimpleName() + ": " + e.getMessage());
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }

    public static String clearAll() {
        String cmd = "rm -f " + PATH_WA + " " + PATH_WAB + " && echo \"" + OK_MARKER + "\"";
        StringBuilder out = new StringBuilder();
        boolean sawOk = false;
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", cmd)
                    .redirectErrorStream(true)
                    .start();
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8)
            );
            String line;
            while ((line = reader.readLine()) != null) {
                String t = line.trim();
                if (OK_MARKER.equals(t)) {
                    sawOk = true;
                } else if (!t.isEmpty() && out.length() < 120) {
                    if (out.length() > 0) {
                        out.append(' ');
                    }
                    out.append(t);
                }
            }
            reader.close();
            int code = process.waitFor();
            if (code == 0 && sawOk) {
                return null;
            }
            return out.length() > 0 ? out.toString() : ("exit " + code);
        } catch (IOException | InterruptedException e) {
            return e.getMessage();
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }

    private static long parseLongSafe(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (Throwable ignored) {
            return 0L;
        }
    }
}

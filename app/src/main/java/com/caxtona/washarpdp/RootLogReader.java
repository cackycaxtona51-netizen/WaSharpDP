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

    private RootLogReader() {
    }

    public static final class ReadResult {
        public final boolean rootOk;
        public final List<String> lines;
        public final String message;

        public ReadResult(boolean rootOk, List<String> lines, String message) {
            this.rootOk = rootOk;
            this.lines = lines;
            this.message = message;
        }
    }

    public static ReadResult readAll() {
        List<String> lines = new ArrayList<>();
        String cmd = "for f in " + PATH_WA + " " + PATH_WAB
                + "; do [ -f \"$f\" ] && cat \"$f\"; done; true";
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", cmd).start();
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8)
            );
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.trim().isEmpty()) {
                    lines.add(line);
                }
            }
            reader.close();
            int code = process.waitFor();
            if (code != 0) {
                return new ReadResult(false, lines, "Root access denied (exit " + code + ")");
            }
            return new ReadResult(true, lines, "Root synced");
        } catch (IOException | InterruptedException e) {
            return new ReadResult(false, lines, "Root unavailable: " + e.getMessage());
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }

    public static boolean clearAll() {
        String cmd = "rm -f " + PATH_WA + " " + PATH_WAB;
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", cmd).start();
            int code = process.waitFor();
            return code == 0;
        } catch (IOException | InterruptedException ignored) {
            return false;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }
}

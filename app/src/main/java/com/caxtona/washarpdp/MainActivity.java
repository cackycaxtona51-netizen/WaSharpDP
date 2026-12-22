package com.caxtona.washarpdp;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends Activity implements TelemetryStore.Listener {

    private static final int COL_BG = 0xFF070A0E;
    private static final int COL_CARD = 0xFF0E141B;
    private static final int COL_CARD_INNER = 0xFF090E14;
    private static final int COL_BORDER = 0xFF1F2B38;
    private static final int COL_TEXT = 0xFFF0F5F9;
    private static final int COL_MUTED = 0xFF8A99A8;
    private static final int COL_EMERALD = 0xFF00F5B8;
    private static final int COL_CYAN = 0xFF00D1FF;
    private static final int COL_AMBER = 0xFFFFB84D;
    private static final int COL_DANGER = 0xFFFF5C73;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean syncing = new AtomicBoolean(false);
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm:ss", Locale.US);

    private PrefsConfig config = PrefsConfig.defaults();
    private LinearLayout diagCard;
    private LinearLayout controlsCard;
    private TextView summaryText;
    private LinearLayout eventsContainer;

    private String rootStatusText = "Waiting for first root check...";
    private int rootStatusColor = COL_MUTED;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window window = getWindow();
        if (window != null) {
            window.setStatusBarColor(COL_BG);
            window.setNavigationBarColor(COL_BG);
        }

        config = PrefsConfig.load(getApplicationContext());

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COL_BG);
        root.setFitsSystemWindows(true);
        root.setPadding(dp(16), dp(14), dp(16), dp(10));

        // Header
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("WaSharpDP");
        title.setTextColor(COL_TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        headerRow.addView(title, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ));
        headerRow.addView(makePill("v3.0.0", COL_CYAN, 0xFF07232E));
        root.addView(headerRow);

        summaryText = new TextView(this);
        summaryText.setTextColor(COL_MUTED);
        summaryText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        summaryText.setTypeface(Typeface.MONOSPACE);
        summaryText.setPadding(0, dp(4), 0, dp(10));
        root.addView(summaryText);

        // Action row
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btnRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        btnRowLp.bottomMargin = dp(10);

        TextView syncBtn = makeButton("Sync Root", COL_EMERALD, 0xFF072920);
        syncBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                syncFromRoot(true);
            }
        });
        TextView copyBtn = makeButton("Copy All", COL_CYAN, 0xFF07232E);
        copyBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyAllJson();
            }
        });
        TextView clearBtn = makeButton("Clear", COL_DANGER, 0xFF2B1016);
        clearBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                clearLogs();
            }
        });
        btnRow.addView(syncBtn, weightLp(dp(6)));
        btnRow.addView(copyBtn, weightLp(dp(6)));
        btnRow.addView(clearBtn, weightLp(0));
        root.addView(btnRow, btnRowLp);

        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);

        // Permanent diagnostics card (never overwritten by chip taps)
        diagCard = new LinearLayout(this);
        diagCard.setOrientation(LinearLayout.VERTICAL);
        diagCard.setBackground(roundBox(COL_CARD, COL_BORDER, 16));
        diagCard.setPadding(dp(14), dp(11), dp(14), dp(11));
        LinearLayout.LayoutParams diagLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        diagLp.bottomMargin = dp(10);
        content.addView(diagCard, diagLp);

        // Controls card
        controlsCard = new LinearLayout(this);
        controlsCard.setOrientation(LinearLayout.VERTICAL);
        controlsCard.setBackground(roundBox(COL_CARD, COL_BORDER, 16));
        controlsCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams ctrlLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        ctrlLp.bottomMargin = dp(10);
        content.addView(controlsCard, ctrlLp);

        // Feed
        eventsContainer = new LinearLayout(this);
        eventsContainer.setOrientation(LinearLayout.VERTICAL);
        content.addView(eventsContainer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ));

        scroll.addView(content, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT
        ));
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ));

        setContentView(root);
        renderControls();
        renderAll();
    }

    @Override
    protected void onResume() {
        super.onResume();
        TelemetryStore.addListener(this);
        config = PrefsConfig.load(getApplicationContext());
        renderControls();
        renderAll();
        syncFromRoot(false);
    }

    @Override
    protected void onPause() {
        TelemetryStore.removeListener(this);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onEventsChanged() {
        renderAll();
    }

    private void updateConfig(PrefsConfig next, String toastMsg) {
        boolean world = PrefsConfig.save(getApplicationContext(), next);
        config = new PrefsConfig(
                next.enabled, next.quality, next.sharpen, next.targetSize,
                next.forceUpscale, next.sendToast, world
        );
        renderControls();
        renderDiagnostics(TelemetryStore.getEvents(getApplicationContext()));
        Toast.makeText(this, world ? toastMsg : "Saved locally (enable module in Vector for live prefs)", Toast.LENGTH_SHORT).show();
    }

    private void renderDiagnostics(List<TelemetryEvent> events) {
        diagCard.removeAllViews();

        String latestV3Pkg = "";
        boolean sawV3 = false;
        boolean sawOldOnly = false;
        int liveCount = 0;

        for (int i = 0; i < events.size(); i++) {
            TelemetryEvent ev = events.get(i);
            if ("LIVE".equals(ev.delivery)) {
                liveCount++;
            }
            if (MainHook.HOOK_VERSION.equals(ev.version)) {
                if (!sawV3) {
                    sawV3 = true;
                    latestV3Pkg = "com.whatsapp.w4b".equals(ev.pkg) ? "WAB" : "WA";
                }
            } else {
                sawOldOnly = true;
            }
        }

        String hookVal;
        int hookCol;
        if (sawV3) {
            hookVal = "v3.0.0 ACTIVE (" + latestV3Pkg + ")";
            hookCol = COL_EMERALD;
        } else if (sawOldOnly) {
            hookVal = "OLD LOG ONLY — toggle & force-stop WA";
            hookCol = COL_AMBER;
        } else {
            hookVal = "NOT SEEN — open WhatsApp once";
            hookCol = COL_AMBER;
        }

        diagCard.addView(makeDiagRow("WA HOOK", hookVal, hookCol));
        diagCard.addView(makeDiagRow(
                "PREFS",
                config.worldReadable ? "LIVE (shared to WA)" : "DEFAULT (toggle in Vector)",
                config.worldReadable ? COL_EMERALD : COL_AMBER
        ));
        diagCard.addView(makeDiagRow("ROOT SYNC", rootStatusText, rootStatusColor));
        diagCard.addView(makeDiagRow(
                "LIVE BC",
                liveCount > 0 ? ("ACTIVE (" + liveCount + " received)") : "STANDBY (Root handles sync)",
                liveCount > 0 ? COL_EMERALD : COL_MUTED
        ));
    }

    private View makeDiagRow(String label, String value, int valueColor) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(2), 0, dp(2));

        TextView k = new TextView(this);
        k.setText(label);
        k.setTextColor(COL_MUTED);
        k.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        k.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        row.addView(k, new LinearLayout.LayoutParams(dp(74), LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView v = new TextView(this);
        v.setText(value);
        v.setTextColor(valueColor);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        v.setTypeface(Typeface.MONOSPACE);
        row.addView(v, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    private void renderControls() {
        controlsCard.removeAllViews();

        LinearLayout topToggles = new LinearLayout(this);
        topToggles.setOrientation(LinearLayout.HORIZONTAL);
        topToggles.addView(makeToggleChip(
                config.enabled ? "BYPASS: ON" : "BYPASS: OFF",
                config.enabled,
                COL_EMERALD,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        boolean nextEn = !config.enabled;
                        updateConfig(new PrefsConfig(
                                nextEn, config.quality, config.sharpen,
                                config.targetSize, config.forceUpscale, config.sendToast, config.worldReadable
                        ), nextEn ? "Bypass ON" : "Bypass OFF (observe only)");
                    }
                }
        ), weightLp(dp(6)));

        topToggles.addView(makeToggleChip(
                config.sendToast ? "TOAST: ON" : "TOAST: OFF",
                config.sendToast,
                COL_CYAN,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        boolean nextT = !config.sendToast;
                        updateConfig(new PrefsConfig(
                                config.enabled, config.quality, config.sharpen,
                                config.targetSize, config.forceUpscale, nextT, config.worldReadable
                        ), nextT ? "In-WA Toast ON" : "In-WA Toast OFF");
                    }
                }
        ), weightLp(0));
        controlsCard.addView(topToggles);

        controlsCard.addView(makeLabel("JPEG QUALITY (REPLACES WHATSAPP Q75)"));
        LinearLayout qRow = new LinearLayout(this);
        qRow.setOrientation(LinearLayout.HORIZONTAL);
        final int[] qs = new int[] { 85, 92, 96, 98, 100 };
        for (int i = 0; i < qs.length; i++) {
            final int q = qs[i];
            qRow.addView(makeOptionChip(
                    "Q" + q,
                    config.quality == q,
                    COL_EMERALD,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            updateConfig(new PrefsConfig(
                                    config.enabled, q, config.sharpen,
                                    config.targetSize, config.forceUpscale, config.sendToast, config.worldReadable
                            ), "Quality set to Q" + q);
                        }
                    }
            ), weightLp(i < qs.length - 1 ? dp(5) : 0));
        }
        controlsCard.addView(qRow);

        controlsCard.addView(makeLabel("LUMA MICRO-SHARPEN"));
        LinearLayout sRow = new LinearLayout(this);
        sRow.setOrientation(LinearLayout.HORIZONTAL);
        final int[] ss = new int[] { 0, 20, 35, 55 };
        final String[] sLabels = new String[] { "OFF", "20%", "35%", "55%" };
        for (int i = 0; i < ss.length; i++) {
            final int s = ss[i];
            sRow.addView(makeOptionChip(
                    sLabels[i],
                    config.sharpen == s,
                    COL_CYAN,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            updateConfig(new PrefsConfig(
                                    config.enabled, config.quality, s,
                                    config.targetSize, config.forceUpscale, config.sendToast, config.worldReadable
                            ), "Sharpen " + (s == 0 ? "OFF" : s + "%"));
                        }
                    }
            ), weightLp(i < ss.length - 1 ? dp(5) : 0));
        }
        controlsCard.addView(sRow);

        controlsCard.addView(makeLabel("RESOLUTION PROBE"));
        LinearLayout rRow = new LinearLayout(this);
        rRow.setOrientation(LinearLayout.HORIZONTAL);
        final int[] sizes = new int[] { 640, 720, 1080 };
        final String[] sizeLabels = new String[] { "640 (Native)", "720 Probe", "1080 Probe" };
        for (int i = 0; i < sizes.length; i++) {
            final int sz = sizes[i];
            rRow.addView(makeOptionChip(
                    sizeLabels[i],
                    config.targetSize == sz,
                    COL_AMBER,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            updateConfig(new PrefsConfig(
                                    config.enabled, config.quality, config.sharpen,
                                    sz, config.forceUpscale, config.sendToast, config.worldReadable
                            ), "Probe set to " + sz + "px");
                        }
                    }
            ), weightLp(i < sizes.length - 1 ? dp(5) : 0));
        }
        controlsCard.addView(rRow);

        LinearLayout upRow = new LinearLayout(this);
        upRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams upLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        upLp.topMargin = dp(8);
        upRow.addView(makeToggleChip(
                config.forceUpscale ? "FORCE UPSCALE FALLBACK: ON" : "FORCE UPSCALE FALLBACK: OFF",
                config.forceUpscale,
                COL_AMBER,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        boolean nextUp = !config.forceUpscale;
                        String msg = (nextUp && config.targetSize == 640)
                                ? "ON — switch probe to 720 or 1080 to upscale"
                                : (nextUp ? "Force upscale ON" : "Force upscale OFF");
                        updateConfig(new PrefsConfig(
                                config.enabled, config.quality, config.sharpen,
                                config.targetSize, nextUp, config.sendToast, config.worldReadable
                        ), msg);
                    }
                }
        ), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        controlsCard.addView(upRow, upLp);

        TextView ruleNote = new TextView(this);
        ruleNote.setTextColor(config.enabled ? COL_EMERALD : COL_MUTED);
        ruleNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        ruleNote.setTypeface(Typeface.MONOSPACE);
        ruleNote.setPadding(0, dp(8), 0, 0);
        if (!config.enabled) {
            ruleNote.setText("Next DP: observe only (no override).");
        } else {
            String upNote = (config.forceUpscale && config.targetSize > 640)
                    ? (" • upscale→" + config.targetSize)
                    : (config.targetSize > 640 ? " • intent probe" : "");
            ruleNote.setText("Next DP: Q" + config.quality + " • Sharpen " + config.sharpen + "%" + upNote);
        }
        controlsCard.addView(ruleNote);
    }

    private TextView makeLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(COL_MUTED);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        tv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tv.setPadding(0, dp(10), 0, dp(5));
        return tv;
    }

    private TextView makeOptionChip(String text, boolean active, int accent, View.OnClickListener listener) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTypeface(Typeface.MONOSPACE, active ? Typeface.BOLD : Typeface.NORMAL);
        tv.setTextColor(active ? accent : COL_MUTED);
        tv.setPadding(dp(4), dp(8), dp(4), dp(8));
        tv.setBackground(roundBox(
                active ? ((accent & 0x00FFFFFF) | 0x24000000) : COL_CARD_INNER,
                active ? ((accent & 0x00FFFFFF) | 0x88000000) : COL_BORDER,
                10
        ));
        tv.setOnClickListener(listener);
        return tv;
    }

    private TextView makeToggleChip(String text, boolean active, int accent, View.OnClickListener listener) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tv.setTextColor(active ? accent : COL_MUTED);
        tv.setPadding(dp(8), dp(9), dp(8), dp(9));
        tv.setBackground(roundBox(
                active ? ((accent & 0x00FFFFFF) | 0x24000000) : COL_CARD_INNER,
                active ? ((accent & 0x00FFFFFF) | 0x88000000) : COL_BORDER,
                10
        ));
        tv.setOnClickListener(listener);
        return tv;
    }

    private void syncFromRoot(final boolean userTriggered) {
        if (!syncing.compareAndSet(false, true)) {
            return;
        }
        rootStatusText = "Checking root logs...";
        rootStatusColor = COL_CYAN;
        renderDiagnostics(TelemetryStore.getEvents(getApplicationContext()));

        final Context appCtx = getApplicationContext();
        executor.execute(new Runnable() {
            @Override
            public void run() {
                final RootLogReader.ReadResult res = RootLogReader.readAll();
                final int added = res.rootOk ? TelemetryStore.mergeRootLines(appCtx, res.lines) : 0;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        syncing.set(false);
                        if (!res.rootOk) {
                            rootStatusText = "DENIED: " + res.message;
                            rootStatusColor = COL_DANGER;
                        } else if (!res.waExists && !res.wabExists) {
                            rootStatusText = "OK • no WA log file yet";
                            rootStatusColor = COL_AMBER;
                        } else {
                            StringBuilder sb = new StringBuilder("OK");
                            if (res.waExists) {
                                sb.append(String.format(Locale.US, " • WA %.1f KB", res.waBytes / 1024f));
                            }
                            if (res.wabExists) {
                                sb.append(String.format(Locale.US, " • WAB %.1f KB", res.wabBytes / 1024f));
                            }
                            if (added > 0) {
                                sb.append(" (+" + added + ")");
                            }
                            rootStatusText = sb.toString();
                            rootStatusColor = COL_EMERALD;
                        }
                        renderAll();
                        if (userTriggered) {
                            Toast.makeText(
                                    MainActivity.this,
                                    res.rootOk ? ("Synced: +" + added + " new event(s)") : ("Root failed: " + res.message),
                                    Toast.LENGTH_SHORT
                            ).show();
                        }
                    }
                });
            }
        });
    }

    private void clearLogs() {
        TelemetryStore.clearAll(getApplicationContext());
        rootStatusText = "Clearing root logs...";
        rootStatusColor = COL_MUTED;
        renderAll();
        executor.execute(new Runnable() {
            @Override
            public void run() {
                final String err = RootLogReader.clearAll();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (err == null) {
                            rootStatusText = "OK • logs cleared";
                            rootStatusColor = COL_EMERALD;
                        } else {
                            rootStatusText = "Clear failed: " + err;
                            rootStatusColor = COL_AMBER;
                        }
                        renderAll();
                    }
                });
            }
        });
    }

    private void copyAllJson() {
        List<TelemetryEvent> events = TelemetryStore.getEvents(getApplicationContext());
        if (events.isEmpty()) {
            Toast.makeText(this, "No events to copy yet", Toast.LENGTH_SHORT).show();
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < events.size(); i++) {
            if (i > 0) {
                sb.append('\n');
            }
            sb.append(events.get(i).toPersistedLine());
        }
        copyText("WaSharpDP JSONL", sb.toString());
        Toast.makeText(this, "Copied " + events.size() + " events", Toast.LENGTH_SHORT).show();
    }

    private void copyText(String label, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
        }
    }

    private void renderAll() {
        List<TelemetryEvent> events = TelemetryStore.getEvents(getApplicationContext());
        renderDiagnostics(events);

        int modCount = 0;
        int liveCount = 0;
        for (int i = 0; i < events.size(); i++) {
            if (events.get(i).modified) {
                modCount++;
            }
            if ("LIVE".equals(events.get(i).delivery)) {
                liveCount++;
            }
        }
        summaryText.setText(String.format(
                Locale.US,
                "%d events  •  %d modified  •  %d live",
                events.size(),
                modCount,
                liveCount
        ));

        eventsContainer.removeAllViews();
        if (events.isEmpty()) {
            eventsContainer.addView(buildEmptyCard());
            return;
        }
        for (int i = 0; i < events.size(); i++) {
            View card = buildEventCard(events.get(i));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            );
            lp.bottomMargin = dp(10);
            eventsContainer.addView(card, lp);
        }
    }

    private View buildEmptyCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundBox(COL_CARD, COL_BORDER, 16));
        card.setPadding(dp(16), dp(16), dp(16), dp(16));

        TextView heading = new TextView(this);
        heading.setText("No events yet");
        heading.setTextColor(COL_TEXT);
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(heading);

        TextView steps = new TextView(this);
        steps.setTextColor(COL_MUTED);
        steps.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        steps.setPadding(0, dp(8), 0, 0);
        steps.setText(
                "1. Toggle WaSharpDP OFF -> ON in Vector/LSPosed\n"
                        + "2. Grant WaSharpDP root in Magisk -> Superuser\n"
                        + "3. Force-stop WhatsApp, then open WhatsApp once\n"
                        + "4. Reopen WaSharpDP — WA HOOK should turn v3.0.0 ACTIVE\n"
                        + "5. Upload a profile photo & tap Copy All"
        );
        card.addView(steps);
        return card;
    }

    private View buildEventCard(final TelemetryEvent ev) {
        int cardBorder = "ERROR".equals(ev.event) ? (COL_DANGER & 0xAAFFFFFF)
                : (ev.modified ? (COL_EMERALD & 0x88FFFFFF) : COL_BORDER);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundBox(COL_CARD, cardBorder, 16));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyText("WaSharpDP Event", ev.toPersistedLine());
                Toast.makeText(MainActivity.this, "Event JSON copied", Toast.LENGTH_SHORT).show();
            }
        });

        LinearLayout badges = new LinearLayout(this);
        badges.setOrientation(LinearLayout.HORIZONTAL);
        badges.setGravity(Gravity.CENTER_VERTICAL);

        boolean isLive = "LIVE".equals(ev.delivery);
        badges.addView(makePill(ev.delivery, isLive ? COL_EMERALD : COL_CYAN, isLive ? 0xFF072920 : 0xFF07232E));
        badges.addView(spacer(5));

        int typeColor;
        int typeBg;
        if ("COMPRESS".equals(ev.event) || "HOOK_LOADED".equals(ev.event)) {
            typeColor = COL_EMERALD;
            typeBg = 0xFF0A241E;
        } else if ("ERROR".equals(ev.event)) {
            typeColor = COL_DANGER;
            typeBg = 0xFF2B1016;
        } else if ("INTENT".equals(ev.event) || "SCALE".equals(ev.event)) {
            typeColor = COL_CYAN;
            typeBg = 0xFF0A2029;
        } else {
            typeColor = COL_AMBER;
            typeBg = 0xFF2B200B;
        }
        badges.addView(makePill(ev.event, typeColor, typeBg));

        if (ev.modified) {
            badges.addView(spacer(5));
            badges.addView(makePill("BOOSTED", COL_EMERALD, 0xFF083528));
        }

        badges.addView(spacer(5));
        badges.addView(makePill("com.whatsapp.w4b".equals(ev.pkg) ? "WAB" : "WA", COL_TEXT, 0xFF1A2430));

        TextView timeView = new TextView(this);
        timeView.setText(timeFmt.format(new Date(ev.ts)));
        timeView.setTextColor(COL_MUTED);
        timeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        timeView.setTypeface(Typeface.MONOSPACE);
        timeView.setGravity(Gravity.END);
        badges.addView(timeView, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ));
        card.addView(badges);

        TextView metric = new TextView(this);
        metric.setTextColor(COL_TEXT);
        metric.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        metric.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        metric.setPadding(0, dp(9), 0, dp(6));

        if ("COMPRESS".equals(ev.event)) {
            String dims = (ev.origW == ev.outW && ev.origH == ev.outH)
                    ? ev.outW + "×" + ev.outH
                    : ev.origW + "×" + ev.origH + " → " + ev.outW + "×" + ev.outH;
            String qPart = (ev.origQuality != ev.quality)
                    ? "Q" + ev.origQuality + "→Q" + ev.quality
                    : "Q" + ev.quality;
            String bPart;
            if (ev.origBytes > 0 && ev.bytes != ev.origBytes) {
                long pct = Math.round(((ev.bytes - ev.origBytes) * 100.0) / ev.origBytes);
                bPart = String.format(Locale.US, "%.1f→%.1f KB (%+d%%)",
                        ev.origBytes / 1024f, ev.bytes / 1024f, pct);
            } else {
                bPart = String.format(Locale.US, "%.1f KB", ev.bytes / 1024f);
            }
            metric.setText(dims + "  •  " + ev.format + " " + qPart + "  •  " + bPart + (ev.success ? "" : " [FAIL]"));
        } else if ("HOOK_LOADED".equals(ev.event)) {
            metric.setText("Hook v" + ev.version + " active  •  prefs: " + ev.prefsMode);
        } else if ("INTENT".equals(ev.event)) {
            metric.setText("CropImage Intent Extras" + (ev.modified ? "  •  PATCHED" : ""));
        } else if ("ERROR".equals(ev.event)) {
            metric.setText("Error in " + ev.format);
        } else if ("SCALE".equals(ev.event)) {
            metric.setText(ev.origW + "×" + ev.origH + " → " + ev.outW + "×" + ev.outH + "  •  " + ev.format);
        } else {
            String shortAct = ev.activity;
            int idx = shortAct.lastIndexOf('.');
            if (idx >= 0 && idx < shortAct.length() - 1) {
                shortAct = shortAct.substring(idx + 1);
            }
            metric.setText(shortAct);
        }
        card.addView(metric);

        LinearLayout detailsBox = new LinearLayout(this);
        detailsBox.setOrientation(LinearLayout.VERTICAL);
        detailsBox.setBackground(roundBox(COL_CARD_INNER, COL_BORDER, 10));
        detailsBox.setPadding(dp(10), dp(8), dp(10), dp(8));

        StringBuilder d = new StringBuilder();
        if (!ev.version.isEmpty()) {
            d.append("ver: ").append(ev.version);
            if (!ev.prefsMode.isEmpty()) {
                d.append("  •  prefsMode: ").append(ev.prefsMode);
            }
            d.append('\n');
        }
        d.append("act: ").append(ev.activity.isEmpty() ? "(none)" : ev.activity);
        if (!ev.note.isEmpty()) {
            d.append("\nnote: ").append(ev.note);
        }
        if (!ev.extras.isEmpty()) {
            d.append("\nextras: ").append(ev.extras);
        }
        if (!ev.thread.isEmpty()) {
            d.append("\nthr: ").append(ev.thread);
        }
        if (!ev.caller.isEmpty()) {
            d.append("\ncall: ").append(ev.caller);
        }
        TextView detailText = new TextView(this);
        detailText.setText(d.toString());
        detailText.setTextColor(COL_MUTED);
        detailText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        detailText.setTypeface(Typeface.MONOSPACE);
        detailsBox.addView(detailText);
        card.addView(detailsBox);
        return card;
    }

    private TextView makePill(String text, int textColor, int bgColor) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        tv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tv.setPadding(dp(7), dp(3), dp(7), dp(3));
        tv.setBackground(roundBox(bgColor, (textColor & 0x00FFFFFF) | 0x55000000, 99));
        return tv;
    }

    private TextView makeButton(String text, int textColor, int bgColor) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(10), dp(10), dp(10), dp(10));
        tv.setBackground(roundBox(bgColor, (textColor & 0x00FFFFFF) | 0x66000000, 12));
        return tv;
    }

    private LinearLayout.LayoutParams weightLp(int rightMarginPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        );
        lp.rightMargin = rightMarginPx;
        return lp;
    }

    private View spacer(int widthDp) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(widthDp), 1));
        return v;
    }

    private GradientDrawable roundBox(int fill, int stroke, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(radiusDp));
        gd.setStroke(dp(1), stroke);
        return gd;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()
        ));
    }
}

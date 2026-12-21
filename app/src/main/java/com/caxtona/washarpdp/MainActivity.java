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
    private LinearLayout controlsCard;
    private TextView statusBanner;
    private TextView summaryText;
    private TextView prefsPill;
    private LinearLayout eventsContainer;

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

        prefsPill = makePill(
                config.worldReadable ? "PREFS: LIVE" : "PREFS: DEFAULT",
                config.worldReadable ? COL_EMERALD : COL_AMBER,
                config.worldReadable ? 0xFF072920 : 0xFF2B200B
        );
        headerRow.addView(prefsPill);
        headerRow.addView(spacer(6));
        headerRow.addView(makePill("STAGE 2", COL_CYAN, 0xFF07232E));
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

        // Main scroll area (Controls + Banner + Telemetry feed)
        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);

        controlsCard = new LinearLayout(this);
        controlsCard.setOrientation(LinearLayout.VERTICAL);
        controlsCard.setBackground(roundBox(COL_CARD, COL_BORDER, 16));
        controlsCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams ctrlLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        ctrlLp.bottomMargin = dp(10);
        content.addView(controlsCard, ctrlLp);

        statusBanner = new TextView(this);
        statusBanner.setTextColor(COL_MUTED);
        statusBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        statusBanner.setTypeface(Typeface.MONOSPACE);
        statusBanner.setPadding(dp(12), dp(8), dp(12), dp(8));
        statusBanner.setBackground(roundBox(COL_CARD, COL_BORDER, 12));
        statusBanner.setText("Ready. Changes apply on the very next DP upload.");
        LinearLayout.LayoutParams bannerLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        bannerLp.bottomMargin = dp(10);
        content.addView(statusBanner, bannerLp);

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
        renderEvents();
    }

    @Override
    protected void onResume() {
        super.onResume();
        TelemetryStore.addListener(this);
        config = PrefsConfig.load(getApplicationContext());
        renderControls();
        renderEvents();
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
        renderEvents();
    }

    private void updateConfig(PrefsConfig next) {
        boolean world = PrefsConfig.save(getApplicationContext(), next);
        config = new PrefsConfig(
                next.enabled, next.quality, next.sharpen, next.targetSize,
                next.forceUpscale, next.sendToast, world
        );
        prefsPill.setText(world ? "PREFS: LIVE" : "PREFS: DEFAULT");
        prefsPill.setTextColor(world ? COL_EMERALD : COL_AMBER);
        prefsPill.setBackground(roundBox(
                world ? 0xFF072920 : 0xFF2B200B,
                (world ? COL_EMERALD : COL_AMBER) & 0x55FFFFFF,
                99
        ));
        renderControls();
        if (world) {
            setStatus("Saved live: Q" + config.quality + " • Sharpen " + config.sharpen + "% • Probe " + config.targetSize + "px", COL_EMERALD);
        } else {
            setStatus("Enable WaSharpDP in LSPosed/Vector to activate live prefs (defaults Q98 / S35% active).", COL_AMBER);
        }
    }

    private void renderControls() {
        controlsCard.removeAllViews();

        // Top toggle row
        LinearLayout topToggles = new LinearLayout(this);
        topToggles.setOrientation(LinearLayout.HORIZONTAL);
        topToggles.addView(makeToggleChip(
                config.enabled ? "BYPASS: ON" : "BYPASS: OFF",
                config.enabled,
                COL_EMERALD,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        updateConfig(new PrefsConfig(
                                !config.enabled, config.quality, config.sharpen,
                                config.targetSize, config.forceUpscale, config.sendToast, config.worldReadable
                        ));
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
                        updateConfig(new PrefsConfig(
                                config.enabled, config.quality, config.sharpen,
                                config.targetSize, config.forceUpscale, !config.sendToast, config.worldReadable
                        ));
                    }
                }
        ), weightLp(0));
        controlsCard.addView(topToggles);

        // JPEG Quality row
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
                            ));
                        }
                    }
            ), weightLp(i < qs.length - 1 ? dp(5) : 0));
        }
        controlsCard.addView(qRow);

        // Sharpen row
        controlsCard.addView(makeLabel("LUMA MICRO-SHARPEN (SURVIVES SERVER RE-ENCODE)"));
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
                            ));
                        }
                    }
            ), weightLp(i < ss.length - 1 ? dp(5) : 0));
        }
        controlsCard.addView(sRow);

        // Target Size Probe row
        controlsCard.addView(makeLabel("CROPINTENT RESOLUTION PROBE"));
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
                            ));
                        }
                    }
            ), weightLp(i < sizes.length - 1 ? dp(5) : 0));
        }
        controlsCard.addView(rRow);

        // Upscale fallback toggle (only matters when targetSize > 640 and CropImage didn't resize)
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
                        updateConfig(new PrefsConfig(
                                config.enabled, config.quality, config.sharpen,
                                config.targetSize, !config.forceUpscale, config.sendToast, config.worldReadable
                        ));
                    }
                }
        ), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        controlsCard.addView(upRow, upLp);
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
        if (userTriggered) {
            setStatus("Reading WhatsApp JSONL via root...", COL_CYAN);
        }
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
                            setStatus(res.message + " (Live Broadcast active)", COL_AMBER);
                        } else if (added > 0) {
                            setStatus("Root sync complete: +" + added + " new event(s).", COL_EMERALD);
                            renderEvents();
                        } else if (userTriggered) {
                            setStatus("Root synced: no new events (" + res.lines.size() + " raw lines).", COL_MUTED);
                        }
                    }
                });
            }
        });
    }

    private void clearLogs() {
        TelemetryStore.clearAll(getApplicationContext());
        setStatus("Cleared local history; clearing root logs...", COL_MUTED);
        executor.execute(new Runnable() {
            @Override
            public void run() {
                final boolean ok = RootLogReader.clearAll();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setStatus(ok ? "All local and root JSONL logs cleared."
                                : "Local logs cleared (root clear skipped).", ok ? COL_EMERALD : COL_AMBER);
                        renderEvents();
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

    private void setStatus(String msg, int color) {
        statusBanner.setText(msg);
        statusBanner.setTextColor(color);
    }

    private void renderEvents() {
        List<TelemetryEvent> events = TelemetryStore.getEvents(getApplicationContext());
        int liveCount = 0;
        int modCount = 0;
        for (int i = 0; i < events.size(); i++) {
            TelemetryEvent ev = events.get(i);
            if ("LIVE".equals(ev.delivery)) {
                liveCount++;
            }
            if (ev.modified) {
                modCount++;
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
        heading.setText("No uploads captured yet");
        heading.setTextColor(COL_TEXT);
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(heading);

        TextView steps = new TextView(this);
        steps.setTextColor(COL_MUTED);
        steps.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        steps.setPadding(0, dp(8), 0, 0);
        steps.setText(
                "1. Force-stop WhatsApp after updating WaSharpDP\n"
                        + "2. Upload a crisp square profile photo\n"
                        + "3. Watch the live Toast + MODIFIED card appear here\n"
                        + "4. Tap Copy All to share INTENT extras + caller trace"
        );
        card.addView(steps);
        return card;
    }

    private View buildEventCard(final TelemetryEvent ev) {
        int cardBorder = ev.modified ? (COL_EMERALD & 0x88FFFFFF) : COL_BORDER;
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

        int typeColor = "COMPRESS".equals(ev.event) ? COL_EMERALD
                : ("INTENT".equals(ev.event) || "SCALE".equals(ev.event) ? COL_CYAN : COL_AMBER);
        int typeBg = "COMPRESS".equals(ev.event) ? 0xFF0A241E
                : ("INTENT".equals(ev.event) || "SCALE".equals(ev.event) ? 0xFF0A2029 : 0xFF2B200B);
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
            metric.setText(dims + "  •  " + qPart + "  •  " + bPart + (ev.success ? "" : " [FAIL]"));
        } else if ("INTENT".equals(ev.event)) {
            metric.setText("CropImage Intent Extras" + (ev.modified ? "  •  PATCHED" : ""));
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

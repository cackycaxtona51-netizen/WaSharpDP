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

    private TextView statusBanner;
    private TextView summaryText;
    private LinearLayout eventsContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window window = getWindow();
        if (window != null) {
            window.setStatusBarColor(COL_BG);
            window.setNavigationBarColor(COL_BG);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COL_BG);
        root.setFitsSystemWindows(true);
        root.setPadding(dp(16), dp(14), dp(16), dp(12));

        // Header row
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("WaSharpDP");
        title.setTextColor(COL_TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        );
        headerRow.addView(title, titleLp);

        headerRow.addView(makePill("STAGE 1", COL_CYAN, 0xFF07232E));
        root.addView(headerRow);

        summaryText = new TextView(this);
        summaryText.setTextColor(COL_MUTED);
        summaryText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        summaryText.setTypeface(Typeface.MONOSPACE);
        summaryText.setPadding(0, dp(4), 0, dp(12));
        root.addView(summaryText);

        // Action buttons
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

        // Status banner
        statusBanner = new TextView(this);
        statusBanner.setTextColor(COL_MUTED);
        statusBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        statusBanner.setTypeface(Typeface.MONOSPACE);
        statusBanner.setPadding(dp(12), dp(8), dp(12), dp(8));
        statusBanner.setBackground(roundBox(COL_CARD, COL_BORDER, 12));
        statusBanner.setText("Dual telemetry ready: Live Broadcast + Root JSONL fallback.");
        LinearLayout.LayoutParams bannerLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        bannerLp.bottomMargin = dp(12);
        root.addView(statusBanner, bannerLp);

        // Scrollable event list
        ScrollView scroll = new ScrollView(this);
        eventsContainer = new LinearLayout(this);
        eventsContainer.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(eventsContainer, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT
        ));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        );
        root.addView(scroll, scrollLp);

        setContentView(root);
        renderEvents();
    }

    @Override
    protected void onResume() {
        super.onResume();
        TelemetryStore.addListener(this);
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
                            setStatus(res.message + " (Live Broadcast still active)", COL_AMBER);
                        } else if (added > 0) {
                            setStatus("Root sync complete: +" + added + " new event(s).", COL_EMERALD);
                            renderEvents();
                        } else if (userTriggered) {
                            setStatus("Root synced: no new events found (" + res.lines.size() + " raw lines).", COL_MUTED);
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
                                : "Local logs cleared (root log clear skipped/denied).", ok ? COL_EMERALD : COL_AMBER);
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
        int rootCount = 0;
        for (int i = 0; i < events.size(); i++) {
            if ("LIVE".equals(events.get(i).delivery)) {
                liveCount++;
            } else {
                rootCount++;
            }
        }
        summaryText.setText(String.format(
                Locale.US,
                "%d events  •  %d live  •  %d root",
                events.size(),
                liveCount,
                rootCount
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
        card.setPadding(dp(16), dp(18), dp(16), dp(18));

        TextView heading = new TextView(this);
        heading.setText("Waiting for first profile photo upload...");
        heading.setTextColor(COL_TEXT);
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(heading);

        TextView steps = new TextView(this);
        steps.setTextColor(COL_MUTED);
        steps.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        steps.setPadding(0, dp(10), 0, 0);
        steps.setText(
                "1. Enable WaSharpDP in LSPosed (WhatsApp / WA Business)\n"
                        + "2. Force-stop WhatsApp\n"
                        + "3. Upload a crisp test profile picture\n"
                        + "4. Open this app (or tap Sync Root)\n"
                        + "5. Tap Copy All and paste the JSONL for Stage 2"
        );
        card.addView(steps);
        return card;
    }

    private View buildEventCard(final TelemetryEvent ev) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundBox(COL_CARD, COL_BORDER, 16));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyText("WaSharpDP Event", ev.toPersistedLine());
                Toast.makeText(MainActivity.this, "Event JSON copied", Toast.LENGTH_SHORT).show();
            }
        });

        // Badge row
        LinearLayout badges = new LinearLayout(this);
        badges.setOrientation(LinearLayout.HORIZONTAL);
        badges.setGravity(Gravity.CENTER_VERTICAL);

        boolean isLive = "LIVE".equals(ev.delivery);
        badges.addView(makePill(ev.delivery, isLive ? COL_EMERALD : COL_CYAN, isLive ? 0xFF072920 : 0xFF07232E));
        badges.addView(spacer(6));

        int typeColor = "COMPRESS".equals(ev.event) ? COL_EMERALD
                : ("SCALE".equals(ev.event) ? COL_CYAN : COL_AMBER);
        int typeBg = "COMPRESS".equals(ev.event) ? 0xFF0A241E
                : ("SCALE".equals(ev.event) ? 0xFF0A2029 : 0xFF2B200B);
        badges.addView(makePill(ev.event, typeColor, typeBg));
        badges.addView(spacer(6));

        String pkgLabel = "com.whatsapp.w4b".equals(ev.pkg) ? "WAB" : "WA";
        badges.addView(makePill(pkgLabel, COL_TEXT, 0xFF1A2430));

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

        // Main headline metric
        TextView metric = new TextView(this);
        metric.setTextColor(COL_TEXT);
        metric.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        metric.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        metric.setPadding(0, dp(10), 0, dp(6));

        if ("COMPRESS".equals(ev.event)) {
            String sizeStr = String.format(Locale.US, "%.1f KB", ev.bytes / 1024f);
            String dims = (ev.origW == ev.outW && ev.origH == ev.outH)
                    ? ev.outW + "×" + ev.outH
                    : ev.origW + "×" + ev.origH + " → " + ev.outW + "×" + ev.outH;
            metric.setText(dims + "  •  " + ev.format + " Q" + ev.quality + "  •  " + sizeStr + (ev.success ? "" : "  [FAIL]"));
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

        // Technical details box
        LinearLayout detailsBox = new LinearLayout(this);
        detailsBox.setOrientation(LinearLayout.VERTICAL);
        detailsBox.setBackground(roundBox(COL_CARD_INNER, COL_BORDER, 10));
        detailsBox.setPadding(dp(10), dp(8), dp(10), dp(8));

        StringBuilder d = new StringBuilder();
        d.append("act: ").append(ev.activity.isEmpty() ? "(none)" : ev.activity);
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
        tv.setPadding(dp(8), dp(4), dp(8), dp(4));
        tv.setBackground(roundBox(bgColor, textColor & 0x55FFFFFF, 99));
        return tv;
    }

    private TextView makeButton(String text, int textColor, int bgColor) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(10), dp(11), dp(10), dp(11));
        tv.setBackground(roundBox(bgColor, textColor & 0x66FFFFFF, 12));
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

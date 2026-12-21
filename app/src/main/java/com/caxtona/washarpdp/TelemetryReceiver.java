package com.caxtona.washarpdp;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class TelemetryReceiver extends BroadcastReceiver {

    public static final String ACTION_DP_TELEMETRY = "com.caxtona.washarpdp.ACTION_DP_TELEMETRY";
    public static final String EXTRA_JSON = "json";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        if (!ACTION_DP_TELEMETRY.equals(intent.getAction())) {
            return;
        }
        String json = intent.getStringExtra(EXTRA_JSON);
        if (json != null && !json.isEmpty()) {
            TelemetryStore.addLiveJson(context.getApplicationContext(), json);
        }
    }
}

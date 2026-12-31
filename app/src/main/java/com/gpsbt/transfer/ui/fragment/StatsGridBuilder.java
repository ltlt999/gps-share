package com.gpsbt.transfer.ui.fragment;

import android.view.ViewGroup;
import android.widget.GridLayout;

import com.gpsbt.transfer.R;
import com.gpsbt.transfer.ui.view.StatCardView;

import java.util.LinkedHashMap;
import java.util.Map;

final class StatsGridBuilder {

    static final String KEY_FIX = "fix";
    static final String KEY_SATELLITES = "satellites";
    static final String KEY_LATITUDE = "latitude";
    static final String KEY_LONGITUDE = "longitude";
    static final String KEY_SPEED = "speed";
    static final String KEY_BEARING = "bearing";
    static final String KEY_ALTITUDE = "altitude";
    static final String KEY_SENTENCES = "sentences";
    static final String KEY_RATE = "rate";
    static final String KEY_DEVICE = "device";
    static final String KEY_UPTIME = "uptime";
    static final String KEY_ACCURACY = "accuracy";
    static final String KEY_BYTES = "bytes";
    static final String KEY_SOURCE = "source";
    static final String KEY_LATENCY = "latency";

    private StatsGridBuilder() {
    }

    static void build(GridLayout grid, Map<String, StatCardView> target, boolean receive) {
        target.clear();
        grid.removeAllViews();
        add(grid, target, KEY_FIX, R.string.stat_fix, R.drawable.ic_stat_location,
                R.string.value_no_fix, 1);
        add(grid, target, KEY_SATELLITES, R.string.stat_satellites, R.drawable.ic_nav_satellite,
                R.string.value_unknown, 1);
        add(grid, target, KEY_LATITUDE, R.string.stat_latitude, R.drawable.ic_stat_location,
                R.string.value_unknown, 1);
        add(grid, target, KEY_LONGITUDE, R.string.stat_longitude, R.drawable.ic_stat_location,
                R.string.value_unknown, 1);
        add(grid, target, KEY_SPEED, R.string.stat_speed, R.drawable.ic_stat_speed,
                R.string.value_unknown, 1);
        add(grid, target, KEY_BEARING, R.string.stat_bearing, R.drawable.ic_stat_compass,
                R.string.value_unknown, 1);
        add(grid, target, KEY_ALTITUDE, R.string.stat_altitude, R.drawable.ic_stat_altitude,
                R.string.value_unknown, 1);
        add(grid, target, KEY_ACCURACY, R.string.stat_accuracy, R.drawable.ic_stat_location,
                R.string.value_unknown, 1);
        add(grid, target, KEY_SOURCE, R.string.stat_source, R.drawable.ic_stat_location,
                R.string.value_unknown, 1);
        add(grid, target, KEY_LATENCY, R.string.stat_latency, R.drawable.ic_stat_speed,
                R.string.value_unknown, 1);
        add(grid, target, KEY_SENTENCES,
                receive ? R.string.stat_received : R.string.stat_sentences,
                R.drawable.ic_stat_send, "0", 1);
        add(grid, target, KEY_BYTES,
                receive ? R.string.stat_bytes_received : R.string.stat_bytes,
                R.drawable.ic_stat_send, "0 B", 1);
        add(grid, target, KEY_RATE,
                receive ? R.string.stat_rate_received : R.string.stat_rate,
                R.drawable.ic_stat_speed, "0", 1);
        add(grid, target, KEY_UPTIME, R.string.stat_uptime, R.drawable.ic_stat_uptime,
                R.string.value_unknown, 1);
        StatCardView device = add(grid, target, KEY_DEVICE, R.string.stat_device,
                R.drawable.ic_stat_bluetooth, R.string.value_unknown, 2);
        device.setValueMultiline(true);
    }

    private static StatCardView add(GridLayout grid, Map<String, StatCardView> target,
                                    String key, int titleRes, int iconRes, Object value,
                                    int span) {
        StatCardView card = new StatCardView(grid.getContext());
        card.setTitle(grid.getContext().getString(titleRes));
        card.setIcon(iconRes);
        if (value instanceof Integer) {
            card.setValue(grid.getContext().getString((Integer) value));
        } else {
            card.setValue(String.valueOf(value));
        }
        GridLayout.LayoutParams params = new GridLayout.LayoutParams();
        params.width = 0;
        params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        params.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, span, 1f);
        params.setMargins(6, 6, 6, 6);
        grid.addView(card, params);
        target.put(key, card);
        return card;
    }
}

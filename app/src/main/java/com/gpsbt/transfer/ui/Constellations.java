package com.gpsbt.transfer.ui;

import android.content.Context;

import com.gpsbt.transfer.R;

import java.util.Locale;

public final class Constellations {

    private Constellations() {
    }

    public static int flagResOf(String talker) {
        if (talker == null) {
            return R.drawable.ic_flag_unknown;
        }
        switch (talker.trim().toUpperCase(Locale.US)) {
            case "GP":
                return R.drawable.ic_flag_gp;
            case "BD":
                return R.drawable.ic_flag_bd;
            case "GL":
                return R.drawable.ic_flag_gl;
            case "GA":
                return R.drawable.ic_flag_ga;
            case "GQ":
                return R.drawable.ic_flag_gq;
            case "GI":
                return R.drawable.ic_flag_gi;
            default:
                return R.drawable.ic_flag_unknown;
        }
    }

    public static String nameOf(Context context, String talker) {
        if (talker == null) {
            return context.getString(R.string.constellation_other);
        }
        switch (talker.trim().toUpperCase(Locale.US)) {
            case "GP":
                return context.getString(R.string.constellation_gps);
            case "BD":
                return context.getString(R.string.constellation_beidou);
            case "GL":
                return context.getString(R.string.constellation_glonass);
            case "GA":
                return context.getString(R.string.constellation_galileo);
            case "GQ":
                return context.getString(R.string.constellation_qzss);
            case "GI":
                return context.getString(R.string.constellation_navic);
            default:
                return context.getString(R.string.constellation_other);
        }
    }
}

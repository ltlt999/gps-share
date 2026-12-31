package com.gpsbt.transfer.util;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.content.ContextCompat;

public final class LocationPermission {

    public enum State {
        PRECISE,
        APPROXIMATE,
        DENIED
    }

    private LocationPermission() {
    }

    public static State state(Context context) {
        boolean fine = granted(context, Manifest.permission.ACCESS_FINE_LOCATION);
        if (fine) {
            return State.PRECISE;
        }
        return granted(context, Manifest.permission.ACCESS_COARSE_LOCATION)
                ? State.APPROXIMATE : State.DENIED;
    }

    public static boolean isPrecise(Context context) {
        return state(context) == State.PRECISE;
    }

    public static boolean isUsable(Context context) {
        return isPrecise(context);
    }

    private static boolean granted(Context context, String permission) {
        return ContextCompat.checkSelfPermission(context, permission)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static String[] preciseRequest() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        }
        return new String[]{
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION};
    }
}

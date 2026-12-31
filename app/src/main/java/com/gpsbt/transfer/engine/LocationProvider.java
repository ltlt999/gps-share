package com.gpsbt.transfer.engine;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import android.annotation.SuppressLint;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import com.gpsbt.transfer.nmea.NmeaInput;

import java.util.ArrayList;
import java.util.List;

public final class LocationProvider {

    public interface Callback {
        void onFix(NmeaInput input);

        void onStatus(String message);

        void onSatelliteUpdate(int inView, int used);
    }

    private static final String[] GPS_AND_NETWORK = {
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER
    };
    private static final String[] GPS_ONLY = { LocationManager.GPS_PROVIDER };

    static final long GPS_FALLBACK_AFTER_MS = 10000L;

    private final Context context;
    private final LocationManager locationManager;
    private Callback callback;
    private boolean running;

    private final List<NmeaInput.Sat> satellites = new ArrayList<>();
    private int usedCount;

    private long startedAtMillis;
    private long lastGpsFixAt;
    private boolean fallbackActive;

    public LocationProvider(Context context) {
        this.context = context.getApplicationContext();
        this.locationManager =
                (LocationManager) this.context.getSystemService(Context.LOCATION_SERVICE);
    }

    public static boolean hasPermission(Context context) {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressLint("MissingPermission")
    public void start(boolean allowNetwork, int minTimeMillis, Callback callback) {
        this.callback = callback;
        if (running) {
            return;
        }
        if (locationManager == null) {
            callback.onStatus("系统不支持定位服务");
            return;
        }
        if (!hasPermission(context)) {
            callback.onStatus("缺少定位权限");
            return;
        }
        String[] providers = allowNetwork ? GPS_AND_NETWORK : GPS_ONLY;
        StringBuilder requested = new StringBuilder();
        for (String provider : providers) {
            if (locationManager.getProvider(provider) != null) {
                locationManager.requestLocationUpdates(
                        provider, Math.max(200L, minTimeMillis), 0f, listener, Looper.getMainLooper());
                if (requested.length() > 0) {
                    requested.append(" + ");
                }
                requested.append(provider);
            }
        }
        if (requested.length() == 0) {
            callback.onStatus("设备没有可用的 GPS 定位提供者");
            return;
        }
        startedAtMillis = System.currentTimeMillis();
        lastGpsFixAt = 0;
        fallbackActive = false;
        if (locationManager.getProvider(LocationManager.GPS_PROVIDER) != null) {
            locationManager.registerGnssStatusCallback(
                    gnssCallback, new Handler(Looper.getMainLooper()));
        }
        running = true;
        callback.onStatus("已启动定位：" + requested
                + (allowNetwork ? "（GPS 优先，无定位 10 秒后网络兜底）" : ""));
    }

    public void stop() {
        if (!running) {
            return;
        }
        running = false;
        callback = null;
        if (locationManager == null) {
            return;
        }
        locationManager.removeUpdates(listener);
        locationManager.unregisterGnssStatusCallback(gnssCallback);
    }

    private final LocationListener listener = new LocationListener() {
        @Override
        public void onLocationChanged(@NonNull Location location) {
            Callback current = callback;
            if (current == null) {
                return;
            }
            long now = System.currentTimeMillis();
            if (LocationManager.GPS_PROVIDER.equals(location.getProvider())) {
                lastGpsFixAt = now;
                if (fallbackActive) {
                    fallbackActive = false;
                    current.onStatus("GPS 已恢复，停用网络定位兜底");
                }
                current.onFix(toInput(location, NmeaInput.Source.GPS));
                return;
            }
            if (!shouldEmitNetworkFix(lastGpsFixAt, startedAtMillis, now, GPS_FALLBACK_AFTER_MS)) {
                return;
            }
            if (!fallbackActive) {
                fallbackActive = true;
                current.onStatus("GPS 无定位，已切换网络定位兜底（精度较低，WiFi/基站）");
            }
            current.onFix(toInput(location, NmeaInput.Source.NET));
        }

        @Override
        public void onProviderDisabled(@NonNull String provider) {
            Callback current = callback;
            if (current != null) {
                current.onStatus("定位提供者已关闭：" + provider);
            }
        }
    };

    static boolean shouldEmitNetworkFix(long lastGpsFixAt, long startedAtMillis,
                                        long nowMillis, long fallbackAfterMs) {
        long anchor = lastGpsFixAt != 0 ? lastGpsFixAt : startedAtMillis;
        return nowMillis - anchor > fallbackAfterMs;
    }

    private final GnssStatus.Callback gnssCallback = new GnssStatus.Callback() {
        @Override
        public void onSatelliteStatusChanged(@NonNull GnssStatus status) {
            synchronized (satellites) {
                satellites.clear();
                usedCount = 0;
                for (int i = 0; i < status.getSatelliteCount(); i++) {
                    boolean used = status.usedInFix(i);
                    if (used) {
                        usedCount++;
                    }
                    satellites.add(new NmeaInput.Sat(
                            status.getSvid(i),
                            (int) status.getElevationDegrees(i),
                            (int) status.getAzimuthDegrees(i),
                            (int) status.getCn0DbHz(i),
                            used,
                            talkerOfConstellation(status.getConstellationType(i))));
                }
            }
            Callback current = callback;
            if (current != null) {
                current.onSatelliteUpdate(satellites.size(), usedCount);
            }
        }
    };

    static String talkerOfConstellation(int constellationType) {
        switch (constellationType) {
            case GnssStatus.CONSTELLATION_GLONASS:
                return "GL";
            case GnssStatus.CONSTELLATION_BEIDOU:
                return "BD";
            case GnssStatus.CONSTELLATION_GALILEO:
                return "GA";
            case GnssStatus.CONSTELLATION_QZSS:
                return "GQ";
            case GnssStatus.CONSTELLATION_IRNSS:
                return "GI";
            case GnssStatus.CONSTELLATION_GPS:
            case GnssStatus.CONSTELLATION_SBAS:
                return "GP";
            default:
                return null;
        }
    }

    public static NmeaInput toInput(Location location, NmeaInput.Source source) {
        NmeaInput input = new NmeaInput();
        input.valid = true;
        input.latitude = location.getLatitude();
        input.longitude = location.getLongitude();
        input.altitudeM = location.hasAltitude() ? location.getAltitude() : 0d;
        input.speedMps = location.hasSpeed() ? location.getSpeed() : 0d;
        input.bearingDeg = location.hasBearing() ? location.getBearing() : 0d;
        input.source = source == null ? NmeaInput.Source.NONE : source;
        applyFixMetadata(input,
                location.getTime(),
                location.getElapsedRealtimeNanos(),
                location.hasAccuracy() ? location.getAccuracy() : Float.NaN,
                verticalAccuracy(location),
                speedAccuracy(location),
                bearingAccuracy(location),
                System.currentTimeMillis());
        return input;
    }

    static void applyFixMetadata(NmeaInput input, long fixTimeMillis, long elapsedRealtimeNanos,
                                 float accuracyM, float verticalAccuracyM, float speedAccuracyMps,
                                 float bearingAccuracyDeg, long nowMillis) {
        input.utcMillis = fixTimeMillis > 0L ? fixTimeMillis : nowMillis;
        input.fixElapsedRealtimeNanos = elapsedRealtimeNanos;
        input.accuracyM = accuracyM;
        input.verticalAccuracyM = verticalAccuracyM;
        input.speedAccuracyMps = speedAccuracyMps;
        input.bearingAccuracyDeg = bearingAccuracyDeg;
    }

    static float verticalAccuracy(Location location, int sdkInt) {
        if (sdkInt < Build.VERSION_CODES.O) {
            return Float.NaN;
        }
        return location.hasVerticalAccuracy() ? location.getVerticalAccuracyMeters() : Float.NaN;
    }

    static float verticalAccuracy(Location location) {
        return verticalAccuracy(location, Build.VERSION.SDK_INT);
    }

    static float speedAccuracy(Location location, int sdkInt) {
        if (sdkInt < Build.VERSION_CODES.O) {
            return Float.NaN;
        }
        return location.hasSpeedAccuracy() ? location.getSpeedAccuracyMetersPerSecond() : Float.NaN;
    }

    static float speedAccuracy(Location location) {
        return speedAccuracy(location, Build.VERSION.SDK_INT);
    }

    static float bearingAccuracy(Location location, int sdkInt) {
        if (sdkInt < Build.VERSION_CODES.O) {
            return Float.NaN;
        }
        return location.hasBearingAccuracy() ? location.getBearingAccuracyDegrees() : Float.NaN;
    }

    static float bearingAccuracy(Location location) {
        return bearingAccuracy(location, Build.VERSION.SDK_INT);
    }

    public NmeaInput withSatellites(NmeaInput input) {
        synchronized (satellites) {
            input.clearSats();
            for (NmeaInput.Sat sat : satellites) {
                input.addSat(sat);
            }
            input.satellitesUsed = usedCount;
        }
        return input;
    }

    public int satellitesInView() {
        synchronized (satellites) {
            return satellites.size();
        }
    }
}

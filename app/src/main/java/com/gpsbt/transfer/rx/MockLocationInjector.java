package com.gpsbt.transfer.rx;

import android.content.Context;
import android.location.Criteria;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import com.gpsbt.transfer.nmea.NmeaInput;
import com.gpsbt.transfer.state.LogBus;

public final class MockLocationInjector {

    private static final String TAG = "MockLocationInjector";

    private final Context context;
    private LocationManager manager;
    private boolean installed;

    private final InjectionPolicy policy = new InjectionPolicy();
    private int consecutiveFailures;
    private volatile boolean lastWriteSucceeded = true;

    public interface FailureListener {
        void onInjectionFailed(String message);
    }

    private FailureListener failureListener;

    public void setFailureListener(FailureListener listener) {
        this.failureListener = listener;
    }

    public MockLocationInjector(Context context) {
        this.context = context.getApplicationContext();
    }

    public static void ensureRegistered(Context context) {
        LocationManager manager = (LocationManager)
                context.getApplicationContext().getSystemService(Context.LOCATION_SERVICE);
        if (manager == null) {
            Log.w(TAG, "ensureRegistered: LocationManager 为空（设备无定位服务？）");
            return;
        }
        try {
            manager.addTestProvider(LocationManager.GPS_PROVIDER,
                    false, false, false, false, true, true, true,
                    Criteria.POWER_LOW, Criteria.ACCURACY_FINE);
            manager.setTestProviderEnabled(LocationManager.GPS_PROVIDER, true);
            Log.i(TAG, "ensureRegistered: addTestProvider 成功，本应用已登记为 GPS 模拟提供者");
        } catch (SecurityException e) {
            Log.w(TAG, "ensureRegistered: addTestProvider 抛 SecurityException（" + e.getMessage() +
                    "）——本应用尚未被设为「模拟位置信息应用」，请到开发者选项里选上");
        } catch (IllegalArgumentException e) {
            Log.i(TAG, "ensureRegistered: addTestProvider 重复调用（已登记）");
        }
    }

    public boolean start() {
        manager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        if (manager == null) {
            LogBus.get().log(LogBus.Level.ERROR, "本机没有定位服务");
            return false;
        }
        try {
            manager.addTestProvider(LocationManager.GPS_PROVIDER,
                    false, false, false, false, true, true, true,
                    Criteria.POWER_LOW, Criteria.ACCURACY_FINE);
            manager.setTestProviderEnabled(LocationManager.GPS_PROVIDER, true);
            installed = true;
            LogBus.get().log(LogBus.Level.INFO, "模拟位置已就绪");
            return true;
        } catch (SecurityException e) {
            installed = false;
            LogBus.get().log(LogBus.Level.ERROR,
                    "未获得模拟位置授权：请在开发者选项里把本应用设为「模拟位置信息应用」");
            return false;
        } catch (IllegalArgumentException e) {
            installed = true;
            return true;
        }
    }

    public void stop() {
        policy.reset();
        consecutiveFailures = 0;
        if (!installed || manager == null) {
            return;
        }
        installed = false;
        try {
            manager.setTestProviderEnabled(LocationManager.GPS_PROVIDER, false);
            manager.removeTestProvider(LocationManager.GPS_PROVIDER);
        } catch (SecurityException | IllegalArgumentException ignored) {
        }
    }

    public void resetPolicy() {
        policy.reset();
    }

    public boolean lastWriteSucceeded() {
        return lastWriteSucceeded;
    }

    public InjectionPolicy.Decision inject(NmeaInput input) {
        if (!installed || manager == null || input == null) {
            return InjectionPolicy.Decision.INVALID;
        }
        InjectionPolicy.Decision decision = policy.decide(input);
        if (decision != InjectionPolicy.Decision.INJECT) {
            if (decision == InjectionPolicy.Decision.EXPIRED) {
                LogBus.get().log(LogBus.Level.WARN, "定位已过期，未注入");
            } else if (decision == InjectionPolicy.Decision.OUT_OF_RANGE) {
                LogBus.get().log(LogBus.Level.WARN, "定位数值异常，已丢弃");
            }
            return decision;
        }
        InjectionPolicy.Payload payload = InjectionPolicy.payloadOf(input,
                System.currentTimeMillis(), SystemClock.elapsedRealtimeNanos());

        Location location = new Location(LocationManager.GPS_PROVIDER);
        location.setLatitude(payload.latitude);
        location.setLongitude(payload.longitude);
        location.setAltitude(payload.altitudeM);
        location.setSpeed((float) payload.speedMps);
        location.setBearing((float) payload.bearingDeg);
        if (!Float.isNaN(payload.accuracyM) && payload.accuracyM > 0f) {
            location.setAccuracy(payload.accuracyM);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!Float.isNaN(payload.verticalAccuracyM) && payload.verticalAccuracyM > 0f) {
                location.setVerticalAccuracyMeters(payload.verticalAccuracyM);
            }
            if (!Float.isNaN(payload.speedAccuracyMps) && payload.speedAccuracyMps > 0f) {
                location.setSpeedAccuracyMetersPerSecond(payload.speedAccuracyMps);
            }
            if (!Float.isNaN(payload.bearingAccuracyDeg) && payload.bearingAccuracyDeg > 0f) {
                location.setBearingAccuracyDegrees(payload.bearingAccuracyDeg);
            }
        }
        location.setTime(payload.timeMillis);
        location.setElapsedRealtimeNanos(payload.elapsedRealtimeNanos > 0L
                ? payload.elapsedRealtimeNanos
                : SystemClock.elapsedRealtimeNanos());
        try {
            manager.setTestProviderLocation(LocationManager.GPS_PROVIDER, location);
            consecutiveFailures = 0;
            lastWriteSucceeded = true;
        } catch (SecurityException | IllegalArgumentException e) {
            consecutiveFailures++;
            lastWriteSucceeded = false;
            LogBus.get().log(LogBus.Level.WARN, "注入定位失败：" + e.getMessage());
            if (consecutiveFailures >= 3 && failureListener != null) {
                failureListener.onInjectionFailed(String.valueOf(e.getMessage()));
            }
        }
        return decision;
    }
}

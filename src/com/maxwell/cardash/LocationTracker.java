package com.maxwell.cardash;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/** GPS 定位采集：经纬度 / 海拔 / 速度 / 航向；网络定位仅作首次定位兜底 */
public class LocationTracker implements LocationListener {

    private final Context ctx;
    private final DashState st;
    private LocationManager lm;
    private boolean gpsReg = false;
    private boolean netReg = false;
    private boolean gnssReg = false;
    private GnssStatus.Callback gnssCb;
    private boolean seeded = false;
    private long lastRefresh = 0;

    public LocationTracker(Context c, DashState s) {
        ctx = c.getApplicationContext();
        st = s;
    }

    private boolean permitted() {
        if (Build.VERSION.SDK_INT < 23) return true;
        return ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    /** 每 2 秒调一次：检查权限 / GPS 开关变化，必要时注册监听 */
    public void refresh() {
        long now = System.currentTimeMillis();
        if (now - lastRefresh < 2000L) return;
        lastRefresh = now;
        if (lm == null) lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) {
            st.gpsEnabled = false;
            st.gpsMsg = "无定位服务";
            return;
        }
        boolean gpsEnabled = false;
        try {
            gpsEnabled = lm.isProviderEnabled(LocationManager.GPS_PROVIDER);
        } catch (Throwable ignored) {}
        st.gpsEnabled = gpsEnabled;
        if (!gpsEnabled && (st.gnssTotal != 0 || st.gnssUsed != 0 || st.gnssTs != 0)) {
            st.gnssTotal = 0;
            st.gnssUsed = 0;
            st.gnssBd = 0;
            st.gnssGps = 0;
            st.gnssGlo = 0;
            st.gnssGal = 0;
            st.gnssCn0 = Float.NaN;
            st.gnssTs = 0;
            DashState.notifyChanged();
        }

        if (!permitted()) {
            st.gpsMsg = "未授予定位权限";
            return;
        }
        if (gpsEnabled && !gpsReg) {
            try {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper());
                gpsReg = true;
                Logger.log("gps", "request gps updates");
            } catch (Throwable t) {
                Logger.log("gps", "gps req fail " + t);
            }
        }
        if (gpsEnabled && !gnssReg && Build.VERSION.SDK_INT >= 24) {
            try {
                if (gnssCb == null) gnssCb = new GnssStatus.Callback() {
                    @Override public void onSatelliteStatusChanged(GnssStatus status) {
                        if (status == null) return;
                        int total = status.getSatelliteCount();
                        int used = 0, bd = 0, gps = 0, glo = 0, gal = 0, cn0N = 0;
                        float cn0Sum = 0f;
                        for (int i = 0; i < total; i++) {
                            if (!status.usedInFix(i)) continue;
                            used++;
                            int type = status.getConstellationType(i);
                            if (type == GnssStatus.CONSTELLATION_GPS) gps++;
                            else if (type == GnssStatus.CONSTELLATION_BEIDOU) bd++;
                            else if (type == GnssStatus.CONSTELLATION_GLONASS) glo++;
                            else if (type == GnssStatus.CONSTELLATION_GALILEO) gal++;
                            float c = status.getCn0DbHz(i);
                            if (!Float.isNaN(c) && c > 0f) {
                                cn0Sum += c;
                                cn0N++;
                            }
                        }
                        st.gnssTotal = total;
                        st.gnssUsed = used;
                        st.gnssBd = bd;
                        st.gnssGps = gps;
                        st.gnssGlo = glo;
                        st.gnssGal = gal;
                        st.gnssCn0 = cn0N > 0 ? cn0Sum / cn0N : Float.NaN;
                        st.gnssTs = System.currentTimeMillis();
                        DashState.notifyChanged();
                    }

                    @Override public void onStopped() {
                        st.gnssTotal = 0;
                        st.gnssUsed = 0;
                        st.gnssBd = 0;
                        st.gnssGps = 0;
                        st.gnssGlo = 0;
                        st.gnssGal = 0;
                        st.gnssCn0 = Float.NaN;
                        st.gnssTs = 0;
                        DashState.notifyChanged();
                    }
                };
                lm.registerGnssStatusCallback(gnssCb, new Handler(Looper.getMainLooper()));
                gnssReg = true;
                Logger.log("gps", "register gnss status");
            } catch (Throwable t) {
                Logger.log("gps", "gnss cb fail " + t);
            }
        }
        if (!netReg) {
            try {
                if (lm.getAllProviders().contains(LocationManager.NETWORK_PROVIDER)
                        && lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                    lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 3000L, 0f, this, Looper.getMainLooper());
                    netReg = true;
                }
            } catch (Throwable ignored) {}
        }
        if (!seeded) {
            seeded = true;
            try {
                Location last = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
                if (last == null) last = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
                if (last != null) onLocationChanged(last);
            } catch (Throwable ignored) {}
        }
        if (!gpsEnabled) {
            st.gpsMsg = "GPS 已关闭";
        } else if (st.gpsTs == 0) {
            st.gpsMsg = "定位中…";
        } else if (now - st.gpsTs > 5000L) {
            st.gpsMsg = "信号弱";
        } else {
            st.gpsMsg = "已定位";
        }
    }

    @Override public void onLocationChanged(Location loc) {
        if (loc == null) return;
        boolean isGps = LocationManager.GPS_PROVIDER.equals(loc.getProvider());
        long now = System.currentTimeMillis();
        // 已有新鲜 GPS 定位时忽略网络定位
        if (!isGps && st.gpsHasFix && now - st.gpsTs < 10000L) return;
        st.lat = loc.getLatitude();
        st.lon = loc.getLongitude();
        st.alt = loc.hasAltitude() ? loc.getAltitude() : Double.NaN;
        st.accuracy = loc.hasAccuracy() ? loc.getAccuracy() : -1f;
        st.gpsSpeed = loc.hasSpeed() ? Math.max(0f, loc.getSpeed()) : 0f;
        if (loc.hasBearing()) {
            st.gpsBearing = loc.getBearing();
            st.gpsHasBearing = true;
        } else {
            st.gpsHasBearing = false;
        }
        st.gpsTs = now;
        st.gpsHasFix = true;
        DashState.notifyChanged();
    }

    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}

    @Override public void onProviderEnabled(String provider) {
        if (LocationManager.GPS_PROVIDER.equals(provider)) st.gpsEnabled = true;
    }

    @Override public void onProviderDisabled(String provider) {
        if (LocationManager.GPS_PROVIDER.equals(provider)) st.gpsEnabled = false;
    }

    public void stop() {
        if (lm != null && (gpsReg || netReg)) {
            try {
                lm.removeUpdates(this);
            } catch (Throwable ignored) {}
        }
        if (lm != null && gnssReg && gnssCb != null && Build.VERSION.SDK_INT >= 24) {
            try {
                lm.unregisterGnssStatusCallback(gnssCb);
            } catch (Throwable ignored) {}
        }
        gpsReg = false;
        netReg = false;
        gnssReg = false;
    }
}

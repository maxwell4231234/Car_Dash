package com.maxwell.cardash;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.view.Display;
import android.view.Surface;

/**
 * 电子罗盘：旋转矢量 / 加速度+磁力计 → 方位角（北 0°、东 90°，顺时针）。
 * 很多车机没有磁力计，此时 hasSensor()=false，航向完全依赖 GPS 航向。
 */
public class HeadingTracker implements SensorEventListener {

    private final DashState st;
    private final SensorManager sm;
    private final float[] R = new float[9];
    private final float[] adjR = new float[9];
    private final float[] I = new float[9];
    private final float[] out = new float[3];
    private final float[] accV = new float[3];
    private final float[] magV = new float[3];
    private boolean hasAcc = false;
    private boolean hasMag = false;
    private float smooth = Float.NaN;
    private float reported = Float.NaN;  // 经过死区门限后的上报值，抑制静止抖动
    private int displayRot = Surface.ROTATION_0;

    public HeadingTracker(Context c, DashState s) {
        Context ctx = c.getApplicationContext();
        st = s;
        SensorManager m = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
        sm = m;
        Sensor rotVec = null, accel = null, mag = null;
        if (sm != null) {
            rotVec = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            mag = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
            try {
                DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
                Display d = dm != null ? dm.getDisplay(Display.DEFAULT_DISPLAY) : null;
                displayRot = d != null ? d.getRotation() : Surface.ROTATION_0;
            } catch (Throwable ignored) {}
            if (rotVec != null) {
                sm.registerListener(this, rotVec, SensorManager.SENSOR_DELAY_UI);
            } else if (accel != null && mag != null) {
                sm.registerListener(this, accel, SensorManager.SENSOR_DELAY_UI);
                sm.registerListener(this, mag, SensorManager.SENSOR_DELAY_UI);
            }
        }
        Logger.log("heading", "rotVec=" + (rotVec != null) + " accel=" + (accel != null)
                + " mag=" + (mag != null) + " displayRot=" + displayRot);
    }

    public boolean hasSensor() {
        return !Float.isNaN(st.sensorAz) || !Float.isNaN(smooth);
    }

    @Override public void onSensorChanged(SensorEvent e) {
        float az = Float.NaN;
        int type = e.sensor.getType();
        if (type == Sensor.TYPE_ROTATION_VECTOR) {
            try {
                SensorManager.getRotationMatrixFromVector(R, e.values);
                az = azimuth();
            } catch (Throwable ignored) {}
        } else if (type == Sensor.TYPE_ACCELEROMETER) {
            System.arraycopy(e.values, 0, accV, 0, 3);
            hasAcc = true;
            if (hasMag && SensorManager.getRotationMatrix(R, I, accV, magV)) az = azimuth();
        } else if (type == Sensor.TYPE_MAGNETIC_FIELD) {
            System.arraycopy(e.values, 0, magV, 0, 3);
            hasMag = true;
            if (hasAcc && SensorManager.getRotationMatrix(R, I, accV, magV)) az = azimuth();
        }
        if (Float.isNaN(az)) return;
        if (Float.isNaN(smooth)) {
            smooth = az;
        } else {
            float d = az - smooth;
            while (d > 180f) d -= 360f;
            while (d < -180f) d += 360f;
            smooth = norm(smooth + d * 0.2f);
        }
        // 死区：与上次上报值差 < HEADING_DEADBAND_DEG 时保持原值，慢转时由 smooth 累积到门限再跳
        if (Float.isNaN(reported)) {
            reported = smooth;
        } else {
            float dr = smooth - reported;
            while (dr > 180f) dr -= 360f;
            while (dr < -180f) dr += 360f;
            if (Math.abs(dr) >= Config.HEADING_DEADBAND_DEG) reported = smooth;
        }
        // 只有上报值真正变化才通知重绘（传感器原始频率远高于 1Hz，不能每次事件都唤醒界面）
        float newAz = norm(reported + Config.HEADING_OFFSET_DEG);
        boolean changed = Float.isNaN(st.sensorAz) || Math.abs(newAz - st.sensorAz) > 0.01f;
        st.sensorAz = newAz;
        st.sensorAzTs = System.currentTimeMillis();  // 传感器在线心跳，不能因死区而停更时间戳
        if (changed) DashState.notifyChanged();
    }

    private float azimuth() {
        int rr = displayRot;
        if (rr == Surface.ROTATION_90) {
            SensorManager.remapCoordinateSystem(R, SensorManager.AXIS_Y, SensorManager.AXIS_MINUS_X, adjR);
        } else if (rr == Surface.ROTATION_180) {
            SensorManager.remapCoordinateSystem(R, SensorManager.AXIS_MINUS_X, SensorManager.AXIS_MINUS_Y, adjR);
        } else if (rr == Surface.ROTATION_270) {
            SensorManager.remapCoordinateSystem(R, SensorManager.AXIS_MINUS_Y, SensorManager.AXIS_X, adjR);
        } else {
            System.arraycopy(R, 0, adjR, 0, 9);
        }
        SensorManager.getOrientation(adjR, out);
        return norm((float) Math.toDegrees(out[0]));
    }

    private static float norm(float d) {
        d = d % 360f;
        if (d < 0) d += 360f;
        return d;
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    public void stop() {
        if (sm != null) {
            try {
                sm.unregisterListener(this);
            } catch (Throwable ignored) {}
        }
    }
}

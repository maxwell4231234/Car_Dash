package com.maxwell.cardash;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.SystemClock;

/**
 * 车况总线客户端（接口 A）
 *
 * 结论（见接口文档 2.3 / 2.6）：
 *  - 所有 getter 事务码都拿不到有效数据，唯一有效入口是 code 1 注册回调；
 *  - 回调载荷：code 1=电压float+状态int+水温int，15=车速int，16=转速int，3=心跳int；
 *  - 无参无返回的 code 3/47 实为写操作，禁止调用 —— 这里只发 code 1。
 */
public class CarBus {

    private final Context ctx;
    private final DashState st;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Binder cb = new Cb();

    private IBinder binder;
    private boolean want = false;
    private boolean bound = false;
    private long pendingSince = 0;
    private long connectedAtWall = 0;
    private long lastRegWall = 0;

    public CarBus(Context c, DashState s) {
        ctx = c.getApplicationContext();
        st = s;
    }

    public boolean isBound() {
        return bound;
    }

    public void start() {
        want = true;
        doBind();
        h.postDelayed(guard, 2000);
        Logger.log("bus", "start");
    }

    public void stop() {
        want = false;
        h.removeCallbacks(guard);
        h.removeCallbacks(retry);
        if (bound) {
            try {
                ctx.unbindService(conn);
            } catch (Throwable ignored) {}
        }
        bound = false;
        binder = null;
        pendingSince = 0;
        st.busBound = false;
        st.busOnline = false;
        st.busMsg = "已停止";
    }

    private final Runnable retry = new Runnable() {
        @Override public void run() {
            doBind();
        }
    };

    private void doBind() {
        if (!want || bound) return;
        long nowEl = SystemClock.uptimeMillis();
        if (pendingSince > 0) {
            if (nowEl - pendingSince < 6000L) return;
            // 上一次 bind 悬挂：解绑重来
            try {
                ctx.unbindService(conn);
            } catch (Throwable ignored) {}
            pendingSince = 0;
        }
        try {
            Intent i = new Intent(Config.CAR_ACTION);
            i.setPackage(Config.CAR_PKG);
            boolean ok = ctx.bindService(i, conn, Context.BIND_AUTO_CREATE);
            if (ok) {
                pendingSince = nowEl;
            } else {
                st.busMsg = "未找到车况服务，重试中…";
                h.removeCallbacks(retry);
                h.postDelayed(retry, 3000);
            }
        } catch (Throwable t) {
            st.busMsg = "绑定异常：" + t.getClass().getSimpleName();
            Logger.log("bus", "bind fail " + t);
            h.removeCallbacks(retry);
            h.postDelayed(retry, 3000);
        }
    }

    /** 守护：断绑重连；连上 10 秒无任何包 → 重新注册回调（doc 6.3） */
    private final Runnable guard = new Runnable() {
        @Override public void run() {
            if (!want) return;
            if (!bound) {
                doBind();
            } else {
                long now = System.currentTimeMillis();
                long last = Math.max(connectedAtWall, st.lastPacketTs);
                if (now - last > 10000L && now - lastRegWall > 10000L) {
                    registerCallback();
                    st.busMsg = "已连接 · 等待数据";
                }
            }
            h.postDelayed(this, 2000);
        }
    };

    private final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder b) {
            binder = b;
            bound = true;
            pendingSince = 0;
            long now = System.currentTimeMillis();
            connectedAtWall = now;
            st.busBound = true;
            st.busMsg = "已连接 · 注册回调";
            Logger.log("bus", "connected " + name);
            registerCallback();
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            binder = null;
            bound = false;
            pendingSince = 0;
            st.busBound = false;
            st.busOnline = false;
            st.busMsg = "服务断开，重连中…";
            Logger.log("bus", "disconnected " + name);
            h.removeCallbacks(retry);
            h.postDelayed(retry, 3000);
        }
    };

    private void registerCallback() {
        IBinder b = binder;
        if (b == null) return;
        lastRegWall = System.currentTimeMillis();
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            d.writeInterfaceToken(Config.CAR_TOKEN);
            d.writeStrongBinder(cb);
            b.transact(1, d, r, 0);   // code 1 = 注册回调
            r.readException();
            Logger.log("bus", "register callback ok");
        } catch (Throwable t) {
            st.busMsg = "注册回调失败";
            Logger.log("bus", "register callback fail " + t);
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    /** 回调 Binder：服务主动推送到这里（Binder 线程，只写 volatile 状态，不做 IO） */
    private class Cb extends Binder {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            try {
                data.enforceInterface(Config.CAR_CB_TOKEN);
                switch (code) {
                    case 1: {
                        float v = data.readFloat();
                        int aux = data.readInt();
                        int temp = data.readInt();
                        st.setVolt(v, aux, temp);
                        break;
                    }
                    case 15:
                        st.setCarSpeed(data.readInt());
                        break;
                    case 16:
                        st.setRpm(data.readInt());
                        break;
                    case 3:
                        st.setBeat(data.readInt());
                        break;
                    case 60:
                        data.readInt();   // 语义未知（节气门/油耗候选），只记录不展示
                        st.setBeat(st.heartbeat);
                        break;
                    case 59:
                    case 63:
                    default:
                        // 恒 0，无信息量
                        st.setBeat(st.heartbeat);
                        break;
                }
                st.busOnline = true;
            } catch (Throwable ignored) {
            }
            return true;
        }
    }
}

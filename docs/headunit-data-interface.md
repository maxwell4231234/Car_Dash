# TS10 车机整车数据接口文档

> 目标平台：雪佛兰迈锐宝 2014 2.4 + TS10 后装车机（UMS512 / UIS7862，Android 10，无 root）
> 数据来源：① 车内 CAN 盒 → `com.tw.carinfoservice` Binder 服务　② 铁将军 TPMS USB 接收器（CH340）
> 文档版本：v1.0　·　所有字段均标注**验证等级**，请勿把「推测」当「已确认」使用

---

## 目录

1. [系统架构](#1-系统架构)
2. [接口 A：车况总线（AIDL Binder）](#2-接口-a车况总线aidl-binder)
3. [接口 B：胎压接收器（USB 串口）](#3-接口-b胎压接收器usb-串口)
4. [数据字典（合并视图）](#4-数据字典合并视图)
5. [字段验证等级与缺口清单](#5-字段验证等级与缺口清单)
6. [工程实现建议](#6-工程实现建议)
7. [注意事项与已知坑](#7-注意事项与已知坑)
8. [回归测试用例](#8-回归测试用例)
9. [附录：构建与部署](#9-附录构建与部署)

---

## 1. 系统架构

```
┌────────────────────────────────────────────────────────────────┐
│  车辆                                                            │
│  ┌──────────┐   GMLAN/CAN    ┌─────────────┐                    │
│  │ ECM 等   │───────────────▶│ 睿志诚       │                    │
│  │ 动力总成 │                │ GM-RZ-01-0032│                    │
│  └──────────┘                └──────┬──────┘                    │
└─────────────────────────────────────┼───────────────────────────┘
                                      │ 串口 ttyS2（system:system 660）
                              ┌───────▼────────┐
                              │ com.tw.carinfo │  ← 系统级服务
                              │ service        │     Binder: CarServiceAidl
                              └───────┬────────┘
                                      │ 回调推送（Parcel）
                              ┌───────▼────────┐
                              │  自建 APP      │  ← 免 root，绑服务即可
                              │  (本接口文档)  │
                              └───────▲────────┘
                                      │ USB Host（bulkTransfer）
                              ┌───────┴────────┐
                              │ CH340 接收器    │  1a86:7523 @9600 8N1
                              │ + 4 个胎压传感器│
                              └────────────────┘
```

**关键事实**

| 项 | 值 |
|---|---|
| 车机型号 | UMS512 / UIS7862，TS10.2.2，Android 10，1280×720 横屏 |
| root | **无**（`su: not found`）；`selinux=permissive`；`verifiedbootstate=orange` |
| 车机 USB 口 | **Host（A 口）**，不可与电脑 USB-A 直连（两端皆 Host，物理不通） |
| 调试通道 | WiFi ADB（`adb connect <IP>:5555`） |
| 动力数据通路 | 仅 Binder 回调；`/dev/ttyS2` 对第三方 `Permission denied` |

---

## 2. 接口 A：车况总线（AIDL Binder）

### 2.1 服务定位

| 项 | 值 |
|---|---|
| 宿主包 | `com.tw.carinfoservice`（system uid） |
| 组件 | `com.tw.carinfoservice/.CarService` |
| 绑定 Action | `com.tw.carinfoservice.CarService.Bind` |
| 客户端接口描述符 | `com.tw.carinfoservice.CarServiceAidl` |
| 回调接口描述符 | `com.tw.carinfoservice.CarServiceCallBack` |
| 是否需要 root | **否**，普通 App 可 bind |

### 2.2 绑定

```java
Intent it = new Intent("com.tw.carinfoservice.CarService.Bind")
        .setPackage("com.tw.carinfoservice");
bindService(it, conn, Context.BIND_AUTO_CREATE);

ServiceConnection conn = new ServiceConnection() {
    public void onServiceConnected(ComponentName n, IBinder b) {
        binder = b;          // 之后用 binder.transact(...)
        registerCallback();
    }
    public void onServiceDisconnected(ComponentName n) { binder = null; /* 重试绑定 */ }
};
```

### 2.3 事务码表（客户端 → 服务）

| code | 方法 | 签名 | 用途 | 可用性 |
|---|---|---|---|---|
| **1** | `J` | `(CallBack)V` | **注册回调（唯一有效的数据入口）** | ✅ 必用 |
| 2 | `x` | `(CallBack)V` | 注销回调 | ✅ 可用 |
| 7 | `E` | `()[I` | 取 int 数组 | ⚠️ 实测返回 `[0,0,0]` |
| 9 | `z` | `()F` | 取 float | ⚠️ 实测返回 `-1.0` |
| 18 | `o` | `()[I` | 取 int 数组 | ⚠️ 实测返回 `[0,0]` |
| 19 | `l` | `()I` | 取 int | ⚠️ 实测返回 720（疑似转速快照，不可靠） |
| 21 | `S` | `()[F` | 取 float 数组 | ⚠️ 实测返回 `[-1,0,0]` |
| 23 | `B` | `()F` | 取 float | ⚠️ 实测返回 `-1.0` |
| 37 | `g` | `()[F` | 取 float 数组 | ⚠️ 实测返回 `[-1,-1,-1,-1,0]` |
| **3** | `F` | `()V` | 无参无返回 | 🚫 **禁止调用**，语义未知 |
| **47** | `Q` | `()V` | 无参无返回 | 🚫 **禁止调用**，语义未知 |

> **结论：所有 getter 都拿不到有效数据（服务不维护快照），必须走 code 1 注册回调。**
> 无参无返回的 3 / 47 可能是刷新/复位/写操作，**一律不调**。

### 2.4 注册回调

```java
private static final String TOKEN = "com.tw.carinfoservice.CarServiceAidl";

void registerCallback() {
    Parcel d = Parcel.obtain(), r = Parcel.obtain();
    try {
        d.writeInterfaceToken(TOKEN);
        d.writeStrongBinder(cb);       // cb 是自建的 Binder 子类
        binder.transact(1, d, r, 0);   // code 1 = 注册
        r.readException();
    } finally { d.recycle(); r.recycle(); }
}
```

### 2.5 回调载荷结构

回调 Binder 的 `onTransact(int code, Parcel data, Parcel reply, int flags)`：

```
Parcel 整体长度：普通包 100 字节，code 1 为 108 字节
┌────────────────────────────┬──────────────────────────┐
│ 0 ~ 95：接口描述符字符串    │ 96 ~ end：真载荷          │
│ "com.tw...CallBack" + 填充 │ 小端二进制                │
└────────────────────────────┴──────────────────────────┘
```

**正确取值姿势**

```java
data.enforceInterface("com.tw.carinfoservice.CarServiceCallBack");
int pos = data.dataPosition();                    // 通常 = 96
int i0  = data.readInt();                          // 载荷第 1 个 4 字节
// 需要多个字段时继续 readInt / readFloat
```

> ⚠️ 不要用「`marshall()` 后从偏移 96 硬猜字节数」写生产代码，
> `dataPosition()` 之后**真的只剩 4 字节（code 1 剩 12 字节）**，dump 更长也挖不到东西。

### 2.6 回调事务码 → 字段

| code | 载荷 | 字段 | 单位 | 实测范围 | 验证等级 |
|---|---|---|---|---|---|
| **1** | `float` + `int` + `int` | **① 电池电压　② 固定 1　③ 水温** | V / — / ℃ | 12.5~12.7 V；水温**恒 86** | ✅ 电压已确认<br>⚠️ 水温见 5.1 |
| **15** | `int` | **车速** | km/h | 0~19（蠕行 0→6） | ⚠️ 待确认（见 5.2） |
| **16** | `int` | **转速** | rpm | 680 ~ 2763 | ✅ 已确认（踩油门验证） |
| 3 | `int` | 1 Hz 心跳计数器 | — | 每秒 +1 | ✅ 已确认 |
| 60 | `int` | 未知（节气门/油耗候选） | ? | 37~480，怠速 235~263 | ❌ 未确认（见 5.3） |
| 59 | `int` | 恒 0 | — | 恒 0 | ✅ 恒 0（无信息量） |
| 63 | `int` | 恒 0 | — | 恒 0（近千次采样全 0） | ✅ 恒 0（无信息量） |

**code 1 字节布局（实测）**

```
9a 99 49 41 | 01 00 00 00 | 56 00 00 00
└─ float ─┘  └─ int 1 ──┘  └─ int 86 ─┘
   12.6 V       状态标志       水温 ℃
```

### 2.7 推送时序特征（写 App 必须考虑）

- **服务是「变化才推」，不是定时广播**：车速约 3 次/秒（变化时），转速 1~2 次/秒（变化时），
  心跳计数器固定 1 次/秒。
- **稳定怠速时转速根本不推包**，硬性 3 秒超时会让仪表频繁闪 `--`。
- 电压/水温包大约 **10~20 秒**才来一次（电压在 12.5/12.6 之间跳，所以会触发推送）。
- 停车未启动时，动力相关字段**可能完全不来包**（CAN 上不发）—— 测试必须先着车。

---

## 3. 接口 B：胎压接收器（USB 串口）

### 3.1 设备信息

| 项 | 值 |
|---|---|
| 设备 | 铁将军 T620 配套 USB 接收器（CH340） |
| VID:PID | `1a86:7523` |
| 串口参数 | **9600 8N1**，无流控 |
| 传输 | USB Bulk，`claimInterface(force=true)` |
| 是否需要 root | **否**（`UsbManager` + 用户授权一次） |

### 3.2 初始化序列（实测可用）

```java
conn = usbManager.openDevice(device);
conn.claimInterface(dataInterface, true);     // force=true，会 detach 内核 ch341
UsbEndpoint epIn  = 找 type=BULK, dir=IN
UsbEndpoint epOut = 找 type=BULK, dir=OUT

// 轻量初始化：只做 "串口复位 + 波特率 + 8N1"
controlOut(0xA1, 0, 0);                        // SERIAL_INIT
controlOut(0x9A, divisor(9600), 0x83 | ...);   // 波特率（标准 CH340 分频算法）
controlOut(0x9A, 0x03, LCR_ENABLE_RX|TX|CS8);  // 8N1
```

**不要做的事**

- ❌ 不要拉 DTR/RTS（实测拉低任一线 → 模块 1 秒级疯狂复位）
- ❌ 不要频繁 `close()` + `open()`（每 30 秒几十次复位）
- ❌ 不要用 `force=false` claim 不上的情况反复重试（会加剧复位）

### 3.3 帧格式

模块有 **两种帧长**，字段相同，14 字节版少了一个前缀字节：

```
15 字节： AA A1 41 | 0F | 63 | 00 | ID | 00 | PH PL | 00 | BAT | TMP | ST | CS
14 字节： AA A1 41 | 0E | 63 |      ID | 00 | PH PL | 00 | BAT | TMP | ST | CS
                 ↑帧头    ↑长度 ↑类型  ↑ID                            ↑校验
```

**按帧尾相对偏移解析（唯一稳妥写法）**

| 字段 | 偏移 | 说明 |
|---|---|---|
| `ID` | `f[L-9]` | 1~4 = 四个轮胎，5 = 备用/无传感器 |
| 压力原始值 | `(f[L-7]<<8) \| f[L-6]` | 大端 16 位 |
| 电量 | `f[L-4]` | 百分比 0~100 |
| 温度原始值 | `f[L-3]` | 见 3.4 换算 |
| 状态 | `f[L-2]` | 见 3.5 |
| 校验 | `f[L-1]` | `sum(f[0..L-2]) & 0xFF` |

> `L` = 帧长度 = `f[3]`。

### 3.4 单位换算

| 量 | 公式 | 说明 |
|---|---|---|
| 压力 | `bar = raw / 10000` | 例：`0x5648 = 22088 → 2.2088 bar` |
| 压力 | `psi = bar × 14.5038` | |
| 压力 | `kPa = raw / 100` | |
| 温度 | `℃ = raw − 55` | ⚠️ 也有 `raw − 40` 的惯例，见 5.4 |

### 3.5 状态字节

| 值 | 含义 |
|---|---|
| `0x00` | 正常 |
| `0x40` / `0x60` | **无传感器 / 无需关注**（该通道的压力值是垃圾值，切勿显示） |

### 3.6 头帧（设备上线问候）

```
AA A1 41 08 63 00 05 FC     ← LEN=8，最后一个字节 05 = 通道数
```
收到头帧代表**串口通了**，但**不代表有数据**。

### 3.7 读取行为（关键！）

- 这是**「偶发吐表」设备**：连上先发一个头帧，真正四轮数据表可能 30 秒~几分钟才来一次。
- `bulkTransfer` 返回 **-1** 时通常不是设备坏了，而是端点 stall：
  ```
  controlTransfer(0x02, 0x01, 0x0000, epIn.getAddress(), null, 0, 1000);  // CLEAR_FEATURE(ENDPOINT_HALT)
  ```
  清完继续读。
- **绝对不要在读错误时断开重连**：重连后只会再收到那个头帧，永远等不到数据表（这是本项目最大的坑，
  改掉之后 30 秒就拿到了四轮数据）。
- 建议：读超时 400 ms；每 5 秒温和写一个 `0x00` 探活。

### 3.8 样本帧（回归测试用）

```
头帧：   aa a1 41 08 63 00 05 fc                                    → 5 个通道
ID1：    aa a1 41 0f 63 00 01 00 56 48 00 64 4a 00 4b               → 2.2088 bar / 19℃ / 100% / ST=0x00
ID2：    aa a1 41 0f 63 00 02 00 57 38 00 60 4a 00 39               → 2.2328 bar / 19℃ /  96% / ST=0x00
ID3：    aa a1 41 0f 63 00 03 00 5b 1d 00 64 45 00 22               → 2.3325 bar / 14℃ / 100% / ST=0x00
ID4：    aa a1 41 0f 63 00 04 00 5a fa 00 64 45 00 ff               → 2.3290 bar / 14℃ / 100% / ST=0x00
ID5：    aa a1 41 0f 63 00 05 00 ff 05 00 3c 4b 40 ce               → 无传感器（ST=0x40）
14字节： aa a1 41 0e 63 02 00 57 38 00 60 4a 00 38               → 2.2328 bar /  96% / 19℃
```

---

## 4. 数据字典（合并视图）

| 字段 | 来源 | 类型 | 单位 | 取值 | 更新时机 | 等级 |
|---|---|---|---|---|---|---|
| 车速 | 接口A code 15 | int | km/h | 0~19（观测） | 变化时 ~3 次/秒 | ⚠️ |
| 转速 | 接口A code 16 | int | rpm | 680~2763 | 变化时 1~2 次/秒 | ✅ |
| 电池电压 | 接口A code 1 | float | V | 12.5~12.7 | 10~20 秒 | ✅ |
| 水温 | 接口A code 1 | int | ℃ | **恒 86** | 10~20 秒 | ⚠️ |
| 链路心跳 | 接口A code 3 | int | — | 每秒 +1 | 1 次/秒 | ✅ |
| 胎压 ×4 | 接口B | int→bar | bar | 0~4.5 | 30 秒~数分钟 | ✅ |
| 胎温 ×4 | 接口B | int | ℃ | −20~80 | 同上 | ⚠️（换算待定） |
| 胎压电量 ×4 | 接口B | int | % | 0~100 | 同上 | ✅ |
| 挡位 P/R/N/D | — | — | — | **本车不可得** | — | ❌ 不存在 |
| 节气门/油耗 | 接口A code 60 | int | ? | 37~480 | 变化时 | ❌ |

---

## 5. 字段验证等级与缺口清单

### 5.1 水温恒 86 ℃ ⚠️
4 次独立采集共 **17 个 code 1 包，水温全部是 86**，电压却真在 12.5/12.6 跳。
两种可能：① 盒子给的是"暖机完成"固定值；② 恰好每次都在热机稳态。
**开发建议**：照常显示，但必须显示「更新 N 秒前」，让用户能分辨"稳定"与"卡死"。

### 5.2 车速（code 15）待确认 ⚠️
证据只有：蠕行时 0→1→2→3→4→5→6 然后回落、与转速负相关（r = −0.533）、观测范围 0~19。
**缺失证据**：正常行驶 40~80 km/h 的读数。**必须做的验证**：实车 60 km/h 巡航时读 code 15，应约等于仪表盘车速。

### 5.3 code 60 语义未知 ❌
范围 37~480，与转速相关性仅 0.223，怠速 235~263 缓慢漂移。可能是节气门开度、瞬时油耗、
或某温度。**不要当正式字段用**，只放调试视图。

### 5.4 胎温换算是 −55 还是 −40 ⚠️
`raw − 55` 得到 14~19 ℃（与环境温度吻合）；`raw − 40` 会得到 29~34 ℃（偏高）。
Infineon SP37 系列常用 −55。**验证方法**：用已知温度环境（如清晨 5 ℃）比对。

### 5.5 轮位映射未验证 ⚠️
ID1~ID4 目前按「左前 / 右前 / 左后 / 右后」显示，**未做过放气验证**。
**验证方法**：给某一轮放 0.3 bar，看哪个 ID 掉值。

### 5.6 挡位不存在 ❌
换挡实验（P→R→N→D 逐个停 5 秒，180 秒采集）：全程只出现 code 1/3/15/16/59/60/63，
其中 15/59/63 恒 0，**没有任何新码出现、没有任何值随挡位跳变**。
→ 睿志诚 GM-RZ-01 **不转发挡位**。需要挡位只有两条路：换支持动力总成的 CAN 盒，或加 ELM327 读 OBD。

---

## 6. 工程实现建议

### 6.1 线程模型

```
主线程 ─── onDraw 只读 CarState 缓存（volatile 字段），30 fps postInvalidateDelayed(33)
   ▲
   │ 写缓存（无锁，单写单读）
   ├── Binder 回调线程（服务推送，不能阻塞）→ 解析 → 更新 CarState + 时间戳
   └── TPMS 读取线程（常驻）→ 解析帧 → 更新 CarState.tires[] + 时间戳
```

**不要**在回调里做 IO / 排版 / 日志写盘（会拖慢 Binder 线程），写日志要丢给独立队列。

### 6.2 超时策略（必须分档 + 变暗保留）

| 字段 | 新鲜期 | 保留期 | 表现 |
|---|---|---|---|
| 车速 | 3 s | 30 s | 超新鲜期变暗，超保留期 `--` |
| 转速 | 3 s | 180 s | 同上 |
| 电压/水温 | 3 s | 180 s | 同上 |
| 胎压 | — | 60 min | 超期显示 `--` |

理由：服务「变化才推」，稳定怠速时转速不推包，硬超时会闪 `--`。

### 6.3 断线重连

- Binder：`onServiceDisconnected` → 3 秒后重新 `bindService`；10 秒没收到任何包 → 重新 `transact(1)` 注册回调。
- USB：设备消失 → 1/2/4/8/15/30 秒指数退避重连；**读错误不重连**（见 3.7）。

### 6.4 布局

用 **1280×720 设计坐标系 + `Math.min(w/DW, h/DH)` 等比缩放**，不要用 dp 硬摆，才能适配任意车机分辨率。
纯 `Custom View` 绘制，零第三方依赖（本项目 APK 29 KB）。

---

## 7. 注意事项与已知坑

### 7.1 权限与清单

```xml
<uses-feature android:name="android.hardware.usb.host" android:required="true" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
```

- USB 权限必须 `UsbManager.requestPermission(device, pendingIntent)`，**首次必须有人点「允许」**；
  无人值守时可用 `uiautomator dump` 找按钮 + `input tap` 代劳。
- PendingIntent 在 API 31+ 必须带 `FLAG_IMMUTABLE`（targetSdk 29 时可省略，但建议加上兼容未来）。

### 7.2 USB 独占（最容易踩）

- `claimInterface(force=true)` 是**独占**的，同一个 dongle 两个 App 不能共存。
- 原厂 TPMS App（`mate.steel.com.t620`）**有 BOOT_COMPLETED 自启**，开机就抢设备。
- 让自家 App 独占的两种做法：
  ```bash
  adb shell am force-stop mate.steel.com.t620        # 临时，重启复活
  adb shell pm disable-user --user 0 mate.steel.com.t620   # 永久，pm enable 可恢复
  ```
- `claimInterface(force=true)` 会 **detach 内核 ch341 驱动**，`/dev/ttyUSB0` 不再自动重建，
  必须**物理拔插** USB 才能恢复给系统。

### 7.3 环境与调试

- 开 WiFi ADB：工厂设置 **`123456`** → Engineer Mode → Debug & Log → ADB shell →
  `setprop service.adb.tcp.port 5555`；开发者选项密码 **`7890` + 当前 24 小时时间**；
  USB 调试开关密码 **`john@tw-desktop`**。
- 车机 **USB 口是 Host**，用 A-A 线连电脑两类都是主机，**物理不可能枚举**，只能走 WiFi ADB。
- 车机**无 root**，`/dev/ttyS2`（MCU/CAN 通道）第三方不可读，别浪费时间。

### 7.4 采集与验证

- **一台车机同一时间只能跑一个驱动脚本**：另一个脚本一 `am start` / `force-stop` 就把被测 APP 顶掉，
  截图会变成白屏，看着像崩溃其实是被切走。拿异常截图先查 `mResumedActivity`。
- 纯 Canvas 绘制的界面 **`uiautomator dump` 里一个 text 节点都没有**，验证要让 App 写
  `getExternalFilesDir()` 日志再 `adb pull`，或截图用视觉读。
- 采集脚本一律**写成文件再跑**（`write_file` + `python3 x.py`），别用 heredoc。

### 7.5 测试前提

- **必须着车测试**：熄火状态下 CAN 上不发动力数据，转速/水温全空，容易误判成"拿不到"。
- **认字段必须让车做可辨识动作**：踩油门（认转速）、蠕行（认车速）、换挡（认挡位）、
  放气（认轮位）。静止不动抓 30 秒认不出任何东西。

---

## 8. 回归测试用例

| # | 用例 | 预期 |
|---|---|---|
| 1 | 解析 15 字节样本帧 `…01 00 56 48 00 64 4a 00 4b` | 2.2088 bar / 19℃ / 100% / ST=0x00 |
| 2 | 解析 14 字节样本帧 `…63 02 00 57 38 00 60 4a 00 38` | 2.2328 bar / 19℃ / 96% |
| 3 | 解析 ID5 帧（ST=0x40） | 判定为「无传感器」，**不显示 6.5 bar** |
| 4 | 校验和 | `sum(f[0..L-2]) & 0xFF == f[L-1]` |
| 5 | 解析 code 1 载荷 `9a 99 49 41 01 00 00 00 56 00 00 00` | 12.6 V / 状态 1 / 水温 86 ℃ |
| 6 | 解析 code 16 载荷 | 整数即 rpm |
| 7 | 拔掉 TPMS dongle 60 秒 | 仪表显示 `--`，不崩溃，插回后自动恢复 |
| 8 | 杀掉 `com.tw.carinfoservice` | 3 秒内重连 + 重新注册回调 |
| 9 | 怠速 5 分钟不动 | 转速变暗但**不清空**，水面显示「更新 N 秒前」 |
| 10 | 分辨率改 1024×600 | 布局等比缩放不错位 |

---

## 9. 附录：构建与部署

- **不用 Gradle**：`aapt2 → javac → d8 → zipalign → apksigner` 一条 `./build.sh` 出 APK
- JDK 21（`/home/maxwell/.local/opt/jdk-21`）、build-tools 37.0.0、platform android-36
- `minSdk 21` / `targetSdk 29`（车机是 Android 10，不要盲追高 targetSdk）
- 签名指纹（本机所有自建 APK 共用）：
  - SHA-1 `36275beb04cba8570dde4d403d7379ddc8090d97`
  - SHA-256 `cb32ed91c138a5b7409f7818153a4f7c5e87b4b90f5d1c4a12d5e277b015ab99`
- 输出体积参考：纯 Custom View 仪表盘 + 两路数据源 ≈ **29 KB**

### 参考实现

| 模块 | 路径 |
|---|---|
| 仪表盘（含两路数据） | `/home/maxwell/dashboard/` → `Dashboard.apk` |
| 车况总线探针 | `/home/maxwell/carbus/` → `CarBus.apk` |
| 胎压独立 APP | `/home/maxwell/tpms-app/` → `TpmsTest.apk` |
| 协议分析文档 | `/home/maxwell/tpms/PROTOCOL.md` |
| 技能笔记 | `headunit-vehicle-data`、`usb-serial-protocol-reverse-engineering` |

---

*本文档所有「✅」结论均有车机实拍或日志证据；「⚠️ / ❌」条目请勿直接用于生产逻辑。*

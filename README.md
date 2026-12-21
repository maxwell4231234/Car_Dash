# 雪佛兰仪表（CarDash）`com.maxwell.cardash`

TS10 车机（Android 10，无 root）用全屏行车仪表：经纬度 / 海拔 / 车速 / 方位角 / 行驶时间 / 里程 / 均速 / 最高车速 / 秒级时钟 / 区县天气实况，
支持开机自启、主界面停留 10 分钟自动全屏拉起、日出日落自动日/夜模式（带滞回与手动覆盖）、久停屏保、**每连续驾驶 2 小时弹窗 + 语音提醒**、按需重绘。

- 布局：三列等宽各占 1/3 —— 左「方位角 + 位置」合并卡、中「车速」、右「时间」（上）+「区县天气实况」（下）
- 顶栏：左上角为雪佛兰领结标（由 `408r.jpg` 抠除白底、裁掉四周白边后的透明 PNG：`res/drawable-nodpi/logo_chevy.png`，显示 140px 宽），**日/夜亮度差异处理**：日间全亮 1.0，夜间经 ColorMatrix 压暗至 0.60 防眩光，随昼夜配色 1.5 秒平滑过渡；右侧 4 个状态胶囊；**右上角车型图**（迈锐宝透明 PNG `res/drawable-nodpi/car_malibu.png`，原图灰白背景与车底地面阴影抠除、边缘 1px 收边去白边，显示 156px 宽、右缘贴齐 x=1252、中心 y=56，宽度按末尾胶囊右缘自动避让留 8px）：与领结标同一套昼夜亮度（日间 1.0 全亮、夜间 ColorMatrix 压暗 0.60），随昼夜 1.5 秒平滑过渡
- 应用名与图标：应用名「雪佛兰仪表」（`strings.xml`），启动图标换成同一领结标 —— Android 8+ 自适应图标（`mipmap-anydpi-v26/ic_launcher.xml`：深色渐变底 + `ic_launcher_foreground.png`）+ 传统各密度 PNG（mdpi–xxxhdpi），见 `preview/app-icon.png`
- 版本：`1.0.13`（versionCode 14，**每次重新发布 versionName +0.0.1、versionCode +1**）
- 构建：`./build.sh`（aapt2 → javac → d8 → zipalign → apksigner，无 Gradle）→ `CarDash-<versionName>.apk`（当前 `CarDash-1.0.13.apk`，约 298 KB；输出文件名自动取 `AndroidManifest.xml` 的 `versionName`）
- 签名：与既有自建 APK 同一调试证书（SHA-1 `36275beb…c8090d97`）
- 界面预览：`preview/dashboard-preview.html`（点击切换日/夜；默认含罗盘 3D 前倾 30°、速度读数前倾 30°），截图 `preview/preview-{night,day,offline,satweak,press,wxclear,wxrain,break-night,break-day,break-4h}.png`、`tilt30-{night,day}.png`；对比图 `tilt-30-compare.png`、`compass-night-palettes.png`、`speed-tilt-compare.png`、`speed-over100-compare.png`
- GPS 卡片方案对比页：`preview/gps-card-compare.html`（左 A 卫星仪表舱 / 右 B 分栏网格；当前 APK 采用方案 B），支持 `?mode=day`、`?sat=4/9&cn0=26`、`?offline=1`
- 预览可加参数看叠加态：`?press=0.55&banner=1`（清零进度环+提示条）、`?saver=1`（屏保）、`?ovr=2`（手动夜间胶囊）、`?offline=1`（离线上次位置）、`?wx=off`（无天气数据）、`?code=63&wdir=200&wspd=30`（看雨/风图标）、`?remind=2`（连续驾驶 2 小时提醒弹窗，点击画布可关闭）、`?spd=108`（车速 100+ 区间色）、`?tilt=0` / `?stilt=0`（关闭罗盘 / 速度前倾，`?persp=`/`?spersp=` 调透视）、`?cp=teal|ice|current`（对比夜间罗盘配色；默认香槟琥珀金）
- 兼容：`minSdk 21 / targetSdk 29`，横屏，1280×720 设计坐标等比缩放

---

## 1. 需求 → 实现对照

| 需求 | 实现 | 代码位置 |
|---|---|---|
| 1. 开机自动启动 | `BootReceiver`（BOOT_COMPLETED / QUICKBOOT_POWERON / MY_PACKAGE_REPLACED）拉起常驻前台服务 `DashService`；服务启动约 8 秒后由 `launchDashboard("boot")` 打开全屏仪表盘（`Config.AUTO_SHOW_ON_BOOT`） | `BootReceiver.java`、`DashService.onCreate/doTick` |
| 2. 主界面停留 10 分钟启动 + 全屏 | `HomeWatchService`（无障碍，只读前台窗口包名）或 `UsageStatsManager` 降级，识别系统主界面包名；屏幕点亮且连续停留在主界面 ≥ 10 分钟 → `startActivity(MainActivity)`。Activity 为 `NoActionBar.Fullscreen` + `IMMERSIVE_STICKY` + `KEEP_SCREEN_ON` + `showWhenLocked/turnScreenOn` | `HomeWatchService.java`、`DashService.doTick`、`MainActivity.java` |
| 3. 昼夜模式自动切换 | 按经纬度用 NOAA 简化公式算本地当天日出/日落（无当前定位用上次已知位置，仍无则退回 06:00–18:00）；**2 分钟滞回**防边界抖动；窗口亮度日 0.75 / 夜 0.35 / 屏保 0.06 三档；配色 1.5 秒平滑过渡；**点顶部模式胶囊**可循环 自动 → 手动日间 → 手动夜间（持久化）；每分钟内容平移 1px 防烧屏 | `SunCalc.java`、`DashService.doTick`、`DashView.onDraw`、`MainActivity.onBrightness` |
| 5. 经纬度、海拔、车速、方位角（北 0° 东 90°） | GPS 1 Hz 采集经纬度/海拔/航向/速度；**冷启动无定位时灰显上次位置并标注「上次位置 · 等待定位」**；车速取车辆总线；方位角 = 行驶中 GPS 真北航向（速度 > 2.5 m/s）/ 静止用电子罗盘（1.5° 死区防抖 + 磁偏角修正）；**罗盘 3D 前倾（盘心 226,313，半径 147.6，较原放大 20%）**：盘面几何（盘底、外环、刻度、顶部基准标）绕盘心水平轴做 30° 透视前倾（`Matrix` 单应投影，透视距离 760），向下偏移 7.2px 的侧壁圆柱形成盘沿厚度，下方叠径向柔影（夜黑/日蓝灰）；**已取消罗盘上方「当前方位」大字与粗体**；外圈方位字北/东/南/西 37px（半径 172.5）、盘内度数 0/90/180/270 27px（半径 96，无 °）、中央角度 68.4px 三位整数（无 °；无方向 --），不倾斜仅按投影定位后水平正放；配色「香槟琥珀金」夜间 `#F3C06A→#C98A35`、盘底 `#0B1017`、读数 `#FFF0D2`、指北红 `#FF7A6B`、侧壁 `#8A5A22→#3D260D`；日间深蓝 `#0B4E96→#083C75`、盘底 `#E9F1FA`、读数 `#0E1B2A`、红 `#D1453B`、侧壁 `#0E4D90→#072E58`；外环 3.6 + 内环 1.44，主/中/次刻度分色。**罗盘右上角「GPS 航向」改为卫星信息**「卫星 12/18 · 北斗 6 · GPS 4」（16px 右对齐，超宽缩字号）；**下方 GPS 分栏（顶线 y=500、高 192）**：左上 5 根信号柱 + 「信号 xx dB」21.6px，右上定位状态 21.6px 圆点，横线 y=638（随经纬度行上移同步上移）；海拔标签 21.6 + 数值 40.8 同行占整行（卫星数移至罗盘右上）；底部北纬/东经单行 31.5px 基线 671（上移 10px，无标签内空格） | `LocationTracker.java`、`HeadingTracker.java`、`DashService.doTick`、`DashView.drawCompassPosCard` |
| 6. 行驶时间、行驶距离 | 0.5 s tick 积分：车速 > 2 km/h 累加行驶时间；> 0.5 km/h 累加里程；同时统计**均速、最高车速、今日行程**。本次行程同一开机周期持久化、重启清零；今日行程按本地日期跨重启保留、跨天清零。**在里程信息区域（车速卡分隔线以下）长按 1.2 秒**显示进度环，松手后底部提示「行程已清零」2 秒（本次+今日一起清），其他区域长按不触发 | `DashService.doTick/applyMode/saveTrip`、`DashView.drawPressRing/drawBanner` |
| 7. 当前时间，精确到秒 | 本地时间大号 `HH:mm:ss`：**时 / 分 / 秒三色**（夜间冰蓝 `#8FD8FF` / 紫 `#B9A6FF` / 暖金 `#FFC46B`；日间深蓝 `#0B4E96` / 紫 `#5B45C4` / 棕金 `#B46A00`），冒号次级灰；**字重 400（较粗体笔画瘦约 30%）**；大号时间水平居中（卡片中心 x=1054，超宽等比缩）；数字用 sans-serif + `tnum` 等宽数字（0 为空心，无中间点、无斜线）；日期行分段着色：日期灰、星期紫、农历金（如 `2026-12-19 星期六 · 农历十一月十一`，`Lunar.java` 1900–2100 查表法含闰月；超宽自动缩字号）；右上角 UTC 实时时间 `UTC HH:mm:ss`（24 小时制 00–23，冰蓝/深蓝与「时」同色）；标题主题色 | `DashView.drawClockCard` |
| 附加：区县天气实况 | 时间模块正下方的天气卡，标题为「当前县/区 + 天气实况」（如「福田区 天气实况」，未知仅「天气实况」，县/区名由定位反查并随移动 >20 km 更新）用主题色；天气图标 + 主温度（数字 72px **按冷暖着色**：<0 冰蓝、<10 冷蓝、<20 青、<30 暖金、<35 橙、≥35 红；单位 `°C` 缩为数字 2/3 同基线，超宽整体等比缩小）+ 天气现象（34px 大字，**按类型着色**：晴/晴间多云暖金、多云/阴蓝灰、雨蓝、雪冰青、雷暴紫）+ 体感（标签灰 + 数值按冷暖着色）。分隔线 y=500，**下半部分字号与里程/定位模块一致、无粗体**：最高/最低（前缀 25px 灰 + 主数值 40.8px 暖金/冷蓝，同行左右列 x=884/1060）；四格（湿度蓝 / 风绿 / 云量紫 / 降水概率青）标签 21.6px + 数值 40.8px 同行，风并入方向「风 东北风」+「N 级」，三行基线 568/620/672（行距 52 均匀，整体下移 20px 近底留 20px，超列宽等比缩）。无实况数据时占位全灰。数据来自 **Open-Meteo**（免费免 key、HTTPS、`current` + `daily`），按 GPS 位置 10 分钟刷新 / 移动 >20 km 提前刷 / 失败 60 秒重试；缓存跨重启，冷启动先显示缓存；无定位显示「等待定位」，无网络保留旧值标「数据滞后」 | `WeatherTracker.java`、`DashService.doTick`、`DashView.drawWeatherCard/drawWeatherIcon/drawHintValue/tempTone/condTone` |
| 8. 数据获取参考接口文档 | 只走文档确认有效的路径：Binder code 1 注册回调 + 回调码 1/15/16/3；不调任何 getter、不调 code 3/47 写操作；不断重连逻辑按文档 6.3 实现 | `CarBus.java` |
| 9. 车速采集车辆系统数据 | 车速主源 = 车况总线回调 code 15；新鲜期 3 s 高亮、保留期 30 s 变暗，超期无数据才用 GPS 速度兜底并明确标注「GPS 推算 · 兜底」；**车速大号数字按区间着色（按显示整数判定）：0–50 蓝、51–100 绿、101–125 橙、126 及以上红**；**数字字号基准 140（无数据占位 105），三位数超宽自动缩放**；**车速显示区高度 +50px**（车道 yH=181/yB=480，透视中心 (640,335)，数字/km/h/时龄基线 377/412/441，绕 (640,335) 前倾 30°）；**车速卡上半部带 3D 车道背景**：透视梯形路面、两侧路缘实线（1.2→11px）+ 11 段中央透视虚线，日间 `#F2F6FB→#E2ECF6` 白虚线 / `#BCD0E5` 路缘，夜间 `#121A23→#0A0F15` + `#3E6A85` 虚线 / `#2B4A5E` 路缘；分隔线 y=500（里程信息上移至车速底部，去掉底部清零提示语）；里程模块标签 21.6、主值 40.8、均速/最高与今日行 25px，行基线 526/578/628/672；多色：时长=时间色、里程=紫色、均速/最高数字按车速区间色、标签/单位次级灰；**全局取消粗体（700→500）** | `CarBus.Cb`、`DashService.currentSpeedKmh`、`DashView.drawSpeedCard/drawLaneBg` |

---

## 2. 授权（首次必须做一次，否则自动启动不生效）

仪表盘顶部有 4 个状态胶囊；未完成授权时第 3 个显示 **「自动启动 · 点击授权」**，**单击顶部栏**会按顺序引导：
定位权限 → 悬浮窗（显示在其他应用上层）→ 无障碍服务。

也可以一次用 adb 全部给到（车机 WiFi ADB，端口 5555）：

```bash
adb connect <车机IP>:5555
adb install -r CarDash-1.0.13.apk

# 定位（经纬度/海拔）
adb shell pm grant com.maxwell.cardash android.permission.ACCESS_FINE_LOCATION
adb shell pm grant com.maxwell.cardash android.permission.ACCESS_COARSE_LOCATION
# 悬浮窗：Android 10 后台弹 Activity 必须要有它
adb shell appops set com.maxwell.cardash SYSTEM_ALERT_WINDOW allow
# 无障碍：识别「是否停留在主界面」
adb shell settings put secure enabled_accessibility_services com.maxwell.cardash/com.maxwell.cardash.HomeWatchService
adb shell settings put secure accessibility_enabled 1
# 首次启动
adb shell am start -n com.maxwell.cardash/.MainActivity
```

> 不想开无障碍：执行 `adb shell appops set com.maxwell.cardash android:get_usage_stats allow` 走「使用情况访问」降级轮询（延迟约 2–4 秒，精度略差）。

---

## 3. 使用说明

- **单击顶部状态栏区域**：检查/补齐授权（按 定位 → 悬浮窗 → 无障碍 顺序跳对应设置页）。
- **点顶部第 4 个胶囊（日/夜模式）**：自动 → 手动日间 → 手动夜间 → 自动，选择持久化；手动状态显示「日间模式 · 手动」/「夜间模式 · 手动」。
- **在里程信息区域长按 1.2 秒**（仅车速卡分隔线以下的行程信息区生效，其他区域长按无反应）：居中显示进度环，松手取消；按满后清零本次+今日行程，底部弹出 2 秒「行程已清零」提示条。
- **连续驾驶提醒**：连续行驶（车速 > 2 km/h）每累计满 **2 小时**（2 / 4 / 6… 小时各一次）→ 全屏弹出居中提示框「已连续驾驶 N 小时 · 请注意休息，避免疲劳驾驶」，同时 TTS 语音播报「您已连续驾驶两小时，请注意休息，避免疲劳驾驶。」（无中文语音引擎时用提示音兜底）；**点击屏幕任意位置**即关闭弹窗（不触发清零/授权/退出等其他交互）；仪表盘不在前台时会自动拉起到前台让弹窗可见。停车（≤ 2 km/h）连续满 15 分钟视为休息，连续计时与 2 小时节点清零；等红灯等短暂停车不清零，无车速数据（总线掉线）也不计休息，避免误清零。连续计时与下次提醒节点随本次开机周期持久化，重开车机清零。
- **隐藏退出**：左下角（设计坐标 x<110、y>630）**2.5 秒内连点 5 次**退回桌面；后台服务继续运行，主界面停留 10 分钟或重启车机后会自动恢复全屏。
- 顶部状态胶囊：
  - `车辆总线 · 已连接 / 等待数据 / 未连接`（依据 1 Hz 心跳，5 秒无包算掉线）
  - `GPS · 已定位 / 定位中 / 未开启`
  - `自动启动 · 已就绪 / 点击授权`（= 悬浮窗已授权 且 无障碍或使用情况访问可用）
  - `日间模式 · 日落 hh:mm` / `夜间模式 · 日出 hh:mm` / `日间模式 · 手动` / `夜间模式 · 手动`
- 返回桌面：按车机 Home 键、系统返回键或左下角 5 连点；之后在主界面停留 10 分钟会再次全屏弹出。
- **语音控制测试（1.0.13）**：**点右上角车型图**发起一次识别（首次会请求麦克风权限；识别中再点一次可取消）；识别结果同时显示在底部提示条并用 TTS 播报。支持指令：「日间模式 / 夜间模式 / 自动模式」「清零行程」「回桌面」「现在几点」「今天天气」「当前海拔」，句首可带唤醒词「小6小6 / 小六小六」；未匹配提示「没听懂」。识别使用系统 `SpeechRecognizer`（`zh-CN`，联网时走在线识别，具体取决于车机语音服务），若车机无 `RecognitionService` 会提示「本机没有可用的语音识别服务」，可查日志 tag `voice`。语音指令解析在纯 Java 类 `VoiceRouter.java`，与 Android 解耦便于单测。

**重绘策略**：事件驱动。`DashState` 数据变化（setter / GPS / 罗盘）与 500ms 服务 tick 的派生量变化才 `postInvalidate()`；静止时只对齐下一个整秒重绘（时钟/年龄文本）；仅在车速/航向平滑收敛、日夜配色过渡、长按进度环这几百毫秒内按 30fps 跑，不再常驻 30fps。

数据新鲜度规则（沿用接口文档 6.2）：车速 3 s 内高亮、3–30 s 变暗、>30 s 才判无数据；GPS 修复 >5 s 判信号弱。

---

## 4. 关键常量（`Config.java`）

| 常量 | 默认 | 说明 |
|---|---|---|
| `HOME_IDLE_TRIGGER_MS` | 10 分钟 | 主界面停留触发时长（调试可临时改小再重编） |
| `AUTO_SHOW_ON_BOOT` | true | 开机后是否直接拉起仪表盘 |
| `BOOT_SHOW_DELAY_MS` | 8000 | 开机拉起延迟 |
| `SPEED_FRESH_MS` / `SPEED_KEEP_MS` | 3000 / 30000 | 车速新鲜期 / 保留期 |
| `GPS_SPEED_FALLBACK` | true | 总线车速缺失时用 GPS 速度兜底（界面标注） |
| `MOVING_KMH` / `DIST_MIN_KMH` | 2.0 / 0.5 | 行驶时间 / 里程累计阈值 |
| `HEADING_OFFSET_DEG` | 0 | 电子罗盘角度修正（横竖屏/设备坐标异常时再调） |
| `MAG_DECLINATION_DEG` | -3.0 | 磁偏角修正（电子罗盘磁北 → 真北）；深圳约 -3°，华北约 -6°，按城市调 |
| `HEADING_DEADBAND_DEG` | 1.5 | 电子罗盘死区，静止抖动小于该值不刷新显示 |
| `GPS_HEADING_MIN_MS` | 2.5 | GPS 速度高于此值且有 bearing 才接管航向 |
| `DAY_NIGHT_HYSTERESIS_MS` | 120000 | 日出/日落边界后延迟 2 分钟切换，防边界抖动 |
| `BRIGHTNESS_DAY` / `BRIGHTNESS_NIGHT` / `BRIGHTNESS_SAVER` | 0.75 / 0.35 / 0.06 | 窗口亮度三档（日 / 夜 / 屏保） |
| `CONTINUOUS_DRIVE_REMIND_MS` | 2 小时 | 连续驾驶每满该时长弹窗 + 语音提醒 |
| `REST_RESET_MS` | 15 分钟 | 停车满该时长视为休息，连续驾驶计时清零 |
| `SCREENSAVER_IDLE_MS` | 30 分钟 | 无车速且无触摸多久进入纯时钟屏保 |
| `EXIT_TAP_COUNT` / `EXIT_TAP_WINDOW_MS` | 5 / 2500 | 左下角隐藏退出连点次数与窗口 |
| `WEATHER_REFRESH_MS` / `WEATHER_RETRY_MS` | 600000 / 60000 | 今日实况定时刷新 / 失败重试间隔 |
| `WEATHER_MOVE_KM` | 20 | 位置移动超过该公里数提前刷新（最短 30 秒） |

---

## 5. 数据通路（与接口文档一致）

**车辆总线**（`com.tw.carinfoservice`，免 root bind）：

- `bindService(Intent("com.tw.carinfoservice.CarService.Bind").setPackage("com.tw.carinfoservice"))`
- 连上后 `transact(1, ...)` 注册回调；断线 3 秒重连；连上 10 秒无任何包重新 `transact(1)`
- 回调：code 1 = `float 电压 + int 状态 + int 水温`；code 15 = 车速 int；code 16 = 转速 int；code 3 = 1 Hz 心跳
- 只发 code 1；文档里标 ⚠️/🚫 的 getter（7/9/18/19/21/23/37）和写操作（3/47）一律不调

**GPS**：`LocationManager.GPS_PROVIDER`（1 s）+ `NETWORK_PROVIDER` 兜底；读取 lat/lon/altitude/speed/bearing/accuracy。

**方位角**：GPS speed > 2.5 m/s 且有 bearing → 用 GPS 航向（真北）；否则旋转矢量/加速度+磁力计算方位角（磁北，1.5° 死区，加 `MAG_DECLINATION_DEG` 转真北）。
**没有磁力计的车机静止时无方向** → 显示「--° / 无法获取方向」，行驶后由 GPS 航向接管。

**区县天气实况**（`WeatherTracker.java`）：天气用 `https://api.open-meteo.com/v1/forecast`，携带当前定位（无定位则用上次已知位置，4 位小数）请求 `current`（`temperature_2m, apparent_temperature, relative_humidity_2m, weather_code, cloud_cover, wind_speed_10m, wind_direction_10m, is_day`）与 `daily`（`temperature_2m_max, temperature_2m_min, precipitation_probability_max`），`timezone=auto&forecast_days=1`。县/区名先试系统 `Geocoder`，不可用再走 `https://api-bdc.io/data/reverse-geocode-client?...&localityLanguage=zh`（免费免 key，取 adminLevel 6 / locality），失败 5 分钟后重试且不影响天气；结果缓存 `wx_place`。需要 `INTERNET` 权限（安装即授，普通权限）；车机需能联网（热点/WiFi）。WMO 天气码在 App 内映射为中文现象与 7 种扁平图标（晴/晴间多云/阴云/雾/雨/雪/雷）。

---

## 6. 日志与实车验证

- logcat：`adb logcat -s CarDash`
- 文件：`/sdcard/Android/data/com.maxwell.cardash/files/dash.log`（每 5 秒一行，2 MB 轮转）
  ```bash
  adb pull /sdcard/Android/data/com.maxwell.cardash/files/dash.log
  ```
  字段：`carSpd carAge gpsSpd lat lon alt brg src day ovr fg idle a11y usage ovl tripKm driveS max todayKm todayS bus pkt wx sat cn0`（`wx=温度/天气码`，`sat=参与定位/可见卫星数`，`cn0=参与定位卫星平均信噪比 dB-Hz`）；天气另看 `wx | ok ...` / `wx | fail ...` 行，区县名看 `wx | place=...` / `wx | place fail` 行

实车必做验证（接口文档 7.5：必须着车测）：

1. **开机自启**：`adb reboot`，不碰屏幕，约 8 秒后应自动进入全屏仪表盘；`dash.log` 出现 `launch | boot overlay=true`。
2. **10 分钟规则**：按 Home 回主界面放着，10 分钟后应自动弹出；也可临时把 `HOME_IDLE_TRIGGER_MS` 改成 60000 重编验证。
   `dash.log` 里 `fg=<主界面包名>(a11y) idle=600s` → `launch | home_idle_600s`。
3. **车速（code 15，文档 5.2 待确认项）**：60 km/h 巡航时看界面车速是否≈仪表，再用 `dash.log` 的 `carSpd` 核对。
   若不一致只需改 `CarBus.Cb` 的 `case 15` 解析。
4. **GPS / 卫星**：户外等首次定位，核对经纬度/海拔/`±Nm`；看 GPS 分栏网格里「卫星 参与/可见」是否随信号变化、信号柱与星座计数（北斗/GPS）及「信号 dB」是否合理，`dash.log` 的 `sat=/cn0=` 对齐。行驶看方位角跟导航方向一致；静止时看是「电子罗盘」还是无方向。关掉 GPS 冷启动一次，应显示灰色「上次位置 · 等待定位」而不是全 `--`。
5. **行程**：跑一段路对比仪表里程、均速、最高车速；熄火重启后本次清零但「今日」保留；在里程信息区域长按 1.2 秒应出现进度环，松手取消、按满出提示条并清除本次+今日；在其他区域长按应无反应。
6. **日/夜**：等日落观察是否在日落 2 分钟后才切换且不来回翻；点顶部模式胶囊循环 自动→手动日间→手动夜间，验证亮度变化与重启后保持。
7. **屏保 / 退出**：停车静置 30 分钟进入黑底大时钟，点屏唤醒；左下角快速连点 5 次回到桌面。
8. **今日实况**：车机连热点后启动，等 GPS 定位，观察右侧天气卡标题是否出现当前区县名 + 天气实况，以及温度/现象/体感/高低温/降水概率/湿度/风级/云量，`dash.log` 应有 `wx | place=...` 与 `wx | ok ...`；断网重启应仍显示缓存并标「数据滞后 HH:mm」；再断网清数据应显示「获取中… / --」且不影响其他卡片。
9. **分辨率**：`wm size 1024x600` / `1920x1080` 验证等比缩放不错位。
10. **连续驾驶提醒**：临时把 `CONTINUOUS_DRIVE_REMIND_MS` 改为 2 分钟重编，连续行驶 2 分钟应弹出提示框并听到语音（或兜底提示音）；点屏幕任意位置弹窗消失且不触发清零/模式切换/退出；`dash.log` 出现 `break | remind 1h ...`（测试）与 `tts | speak: ...`、`break | dismissed by tap`、`tick ... contS= brk=`；停车 15 分钟（测试可改 `REST_RESET_MS`）后 `contS` 归零并记录 `break | rest reset`。

---

## 7. 已知限制

- **未在实机运行验证**：本机没有连接车机，模拟器无 KVM 起不来；已完成编译、清单检查和 Chrome 同坐标预览图校验。
- **车速 code 15 本身是 ⚠️ 待确认字段**（文档 5.2 只有蠕行 0~19 的证据），高速正确性需实车比对。
- **背景弹 Activity**：Android 10 需要 `SYSTEM_ALERT_WINDOW`；没给会被系统拦截（日志仍会记录 `launch` 尝试）。
- **10 分钟判定**：必须无障碍或使用情况访问二选一，都没开则永不触发（胶囊提示点击授权）。
- **语音提醒**：使用系统 TTS 中文引擎（`Locale.SIMPLIFIED_CHINESE`，导航播报音频流），若车机没有中文语音包会退化为提示音并记日志；连续驾驶计时依赖车速数据（总线或 GPS 兜底），两路都无数据时计时暂停不误报。
- **磁偏角是固定配置**：电子罗盘已按 `MAG_DECLINATION_DEG`（默认 -3°，华南）修正，跨区域长途需按所在城市改常量；`displayRot` 非 0 时已做坐标重映射，如车机安装方向特殊用 `HEADING_OFFSET_DEG` 修。
- **屏保靠车速 + 触摸判定**：没有 ACC 信号，只能以「连续无车速、无触摸」判断久停；开着怠速长时间无操作也会进屏保，点屏即醒。
- **今日行程长按会一起清**：里程区 长按清零同时清「本次」与「今日」，跨天自动清今日；想保留今日请等 10 分钟/重启自动退出而不是长按。
- **今日实况依赖网络与 Open-Meteo**：车机没网（没开热点）时只能显示上次缓存或 `--`；每次刷新会把当前经纬度（4 位小数）发给 `api.open-meteo.com`（区县反查另发给 `api-bdc.io` 或系统 Geocoder），介意可改 `WeatherTracker.API/GEO_API` 换源或去掉该模块；`daily` 最高/最低为当天预报值。
- 胎压（接口 B）未包含，需求未要求。

---

## 8. 源码结构

```
cardash/
├── AndroidManifest.xml
├── build.sh
├── CarDash-1.0.13.apk          ← 成品（文件名随 versionName）
├── preview/
│   ├── dashboard-preview.html  ← 可交互日/夜预览（支持 press/banner/saver/ovr/offline/wx/code 参数）
│   └── preview-{night,day,offline,manual,press,saver,wxclear,wxrain}.png
└── src/com/maxwell/cardash/
    ├── Config.java            常量与协议地址
    ├── DashState.java         全局 volatile 状态
    ├── DashService.java       前台服务：数据融合 / 行程 / 日夜 / 自动拉起
    ├── CarBus.java            车况总线 Binder 客户端
    ├── LocationTracker.java   GPS 采集
    ├── HeadingTracker.java    电子罗盘
    ├── SunCalc.java           日出日落
    ├── WeatherTracker.java    今日实况天气（Open-Meteo）
    ├── HomeWatchService.java  无障碍：前台包名
    ├── BootReceiver.java      开机自启
    ├── MainActivity.java      全屏宿主 + 授权引导 + 语音测试入口（SpeechRecognizer）
    ├── VoiceRouter.java       语音指令文本解析（纯 Java，可单测）
    ├── DashView.java          纯 Canvas 仪表盘
    └── Logger.java            文件日志
```

# PowerTap · 快捷手势

通用 Android 手势工具 **快捷手势（PowerTap）**：支持双击 / 三击电源键与背部轻敲两下 / 三下，每种手势都可以自由绑定动作（内置支付宝 / 微信快捷码，也支持任意自定义深链 URI 或应用）。有 Root 用 Root，无 Root 可用**无障碍 + Shizuku**，背部轻敲用加速度传感器。无厂商定制依赖。

> Root 模式下无需无障碍服务、不修改系统「双击电源键」设置；停止接管或卸载后，电源键立即恢复系统原生行为。

## UI

设置页 UI 直接复用豆包自定义词库模块「关于 / 自定义词库」卡片的实现（`Ui.java`，移植自该模块 `DictUi.java`）：16dp 圆角卡片、20/14 内边距、16sp 标题 + 13sp 副文(#8A8A8A) + 11sp 提示(#9A9A9F)、#EEF0FF 底 #4D6DF6 字的胶囊按钮、自绘蓝白开关 `JdhSwitch`(46×26dp)、20dp 圆角对话框（19sp 粗体标题、右下灰字取消 + 蓝粗字确定）、深色模式支持。页面由代码直接构建，与豆包模块新增设置项同一套写法。

## 功能

**每个手势各自绑定一个动作**（双击电源键、三击电源键、背部轻敲·两下、背部轻敲·三下；首次启动全部默认「无」，不内置任何应用专属默认值）：

| 选项 | 实际行为 |
| --- | --- |
| 公交 / 门卡（钱包） | 优先小米钱包 Mi Pay（`com.miui.tsmclient`，存在时）；其他机型回退支付宝乘车码；都没有时提示 |
| 相机 | 系统标准 `android.media.action.STILL_IMAGE_CAMERA`（任意相机应用通用） |
| 手电筒 | `CameraManager.setTorchMode()`（Android 6+ 通用；Root/Shizuku 自动授予相机权限，否则首次选择时请求权限） |
| 支付宝付款码 | `alipays://platformapi/startapp?appId=20000056&source=shortcut` |
| 支付宝乘车码 | `alipays://platformapi/startapp?appId=20002047&chInfo=xiaomi_wallet_kjzm&scene=busMetro` |
| 微信付款码 | `com.tencent.mm/.plugin.offline.ui.WalletOfflineCoinPurseUI`（`key_entry_scene=2`） |
| **自定义** | 任意深链 URI（如 `myapp://action`）或应用包名（启动该应用）；默认留空，由你自行填写 |
| 无 | 双击不做任何事 |

**电源键行为**（接管期间）：

- **单击**：模拟系统电源键（亮屏 / 息屏）；从第一次按下开始计时，超过判定间隔没按第二下立即执行单击
- **双击**：执行「双击电源键」动作；若配置了三击动作，会等三击窗口过去再触发双击（未配置三击时立即触发）
- **三击**：执行「三击电源键」动作
- **长按（约 0.55 秒）**：弹出电源菜单（关机 / 重启 / 取消）
- **音量键 + 电源键**：保留系统截屏（守护程序同时旁听音量键，识别到组合键后通过 `KEYCODE_SYSRQ` 触发系统截屏；音量键本身不被抢占）

**背部轻敲**：

- **轻敲两下 / 轻敲三下**：分别执行对应动作；配置了三击动作时两下会等三击窗口过去再触发
- 由本应用内置的加速度传感器检测器实现（非厂商接口，通用 Android）。只在**亮屏**且至少配置了一个轻敲动作时启用加速度传感器；熄屏自动停止以省电
- 判定基于「安静期后的短促冲击 + 连续敲击间隔」，对敲击力度/手机壳/机身有一定敏感性；阈值可能需要按机型微调（见已知限制）

**运行模式**（自动按可用能力选择）：

1. **Root 模式**（推荐，功能最全）：Root 守护程序 EVIOCGRAB 独占电源键 + uinput 快速回放 + 动作 `am start`。
2. **无 Root · 无障碍模式**：开启无障碍服务后监听电源键双击 / 三击（只观察不拦截，单击 / 长按 / 截屏保持系统原生行为；能否收到电源键取决于系统）。动作使用普通 `startActivity` 启动。
3. **无 Root · Shizuku 增强**：Shizuku 正在运行且授权给本应用时，动作改用 Shizuku 的 shell 权限执行 `am start` / `input` / `wm dismiss-keyguard`（与 Root 模式同样的启动路径）。点「Shizuku 授权」会弹出 Shizuku 自己的授权对话框；授权后应用还会**自动通过 Shizuku 开启本应用的无障碍服务**（追加到 `enabled_accessibility_services`，保留其它已开启服务）并自动授予相机权限，无需手动去无障碍设置里找。
4. **背部轻敲**在任何模式下都可用（加速度传感器）。

> 注意：KernelSU / Magisk 等只能在 Root 管理器中授权，本应用不提供「申请 Root」按钮；未授权时会在 Root 管理器里显示本应用，手动允许后重开本应用即可。

其他特性：

- 通用实现：通过 Linux `/dev/input` + `EVIOCGRAB` 独占读取电源键，**不依赖 MIUI / HyperOS 的系统设置**，也不依赖 AccessibilityService 按键过滤（部分系统不会把电源键送到无障碍 Filter）。
- 自动解冻：守护程序用 inotify 监视本应用的 cgroup freezer，系统（如 MIUI / HyperOS 省电冻结）冻结应用时立即写 0 解冻，避免后台状态下按电源键没反应或锁不了屏。
- 快速回放：守护程序额外创建 `/dev/uinput` 虚拟键盘（`powertap-virtual`），单击锁屏 / 亮屏与截屏直接注入 `KEY_POWER` / `KEY_SYSRQ`，不再每次启动 `input` 命令（约 300 ms 的 ART 启动开销），锁屏几乎与判定间隔同步。
- Root 助手负责提权：自动授予通知权限、把应用加入电池优化白名单；动作通过 root `am start` 执行，绕过后台启动限制。
- 前台常驻通知（低优先级，可一键「停用」）；开机自动恢复。
- **保活**：多层守护。① 前台服务（START_STICKY）+ 常驻通知；② 60 秒 AlarmManager 心跳 + 15 分钟 JobScheduler 持久任务，发现服务不在就拉起（Root/Shizuku 下用 shell `am start-foreground-service` 兜底）；③ **Root 看门狗 / Shizuku 看门狗**：脱离应用进程的独立 shell 守护（Root 模式写应用 files 的 `watchdog.sh` 以 root 运行；Shizuku 模式写 `/data/local/tmp/powertap_watchdog.sh` 以 shell 身份运行），每 3 秒检查，进程被系统/厂商杀掉后数秒内用 `am start-foreground-service` 拉起服务；检测到用户手动「强行停止」或卸载/关闭开关会自动退出；无障碍服务被系统重新绑定时也会顺带拉起前台服务；④ Root/Shizuku 自动加电池优化白名单并放开后台运行 / 精确闹钟 appops。界面状态里的「保活」一行点一下可打开本应用系统设置（无 Root 时把省电策略设为「无限制」/允许自启动）。实测 `kill -9` 应用进程后数秒内服务与守护程序自动恢复。
- 界面：Miuix 风格重排，状态卡（Root / 无障碍 / Shizuku / 接管服务，已启用显示绿色）与手势卡片字号、边距统一；四种手势每行点按选择动作（自绘圆角单选弹窗 + 圆角输入框弹窗）；「连击判定间隔」标题右侧显示当前毫秒数；「关于」显示版本并附项目地址链接可点跳转 GitHub；按钮为蓝色胶囊样式；「无 Root」等词已用不换行空格避免断行。
- 目标或依赖应用未安装时会弹出提示。

## 工作原理

1. `native/powertapd.c` 编译为静态可执行文件，放在 APK 的 `jniLibs/arm64-v8a/libpowertapd.so`。
2. 前台服务 `PowerTapService` 通过 `su -c <libpowertapd.so>` 启动守护程序。
3. `powertapd` 扫描 `/dev/input/event*`，只选择 **仅包含** `KEY_POWER / KEY_WAKEUP / KEY_SLEEP / KEY_POWER2` 且无 `EV_ABS`（触摸）、`EV_SW` 等能力的**电源键专用**输入设备并在其上 `EVIOCGRAB`，然后把 `PWR DOWN / PWR UP` 输出到 stdout。音量键所在的输入设备只做只读旁听（不抓取），用于识别「音量键 + 电源键」截屏组合，输出 `CHORD`。音量键、触摸屏等共用设备永远不会被抓取。
4. 服务端状态机区分单击 / 双击 / 长按：
   - 单击 → 守护程序经 `/dev/uinput` 注入 `KEY_POWER`（失败时回退 root `input keyevent 26`）
   - 双击 → 执行所选动作（root `am start` 等，并先唤醒屏幕、尝试 `wm dismiss-keyguard`）
   - 长按 → 启动本应用 `PowerMenuActivity`（showWhenLocked，可显示在锁屏上）
   - 音量键 + 电源键 → 守护程序经 `/dev/uinput` 注入 `KEY_SYSRQ` 触发系统截屏
5. 服务停止 / 应用被杀 / 设备重启时 fd 关闭，`EVIOCGRAB` 自动释放，电源键恢复正常。

> 该实现与 Android 版本无关，从 Android 6.0 到最新的 Android 17 行为一致；唯一要求是 **arm64 + Root（KernelSU / Magisk / APatch 等）**。

## 使用

1. 安装 APK（见 Release）。
2. 有 Root：在 KernelSU / Magisk 的超级用户列表中手动为本应用开启权限（应用不会也不能主动申请），然后重新打开本应用，状态会显示「Root：已授权」。
3. 无 Root：如果安装了正在运行的 Shizuku，点「Shizuku 授权」允许一次 —— 应用会自动用 Shizuku 开启本应用的无障碍服务并授予所需权限；没有 Shizuku 时点「开启无障碍服务」去系统无障碍设置里手动打开。
4. 状态栏显示运行模式（Root 接管 / 无障碍模式 / Shizuku 增强）后，双击电源键即可。
4. 在动作列表中切换选项，或选择「自定义」填入深链 / 包名；「测试当前动作」可不按电源键直接验证。

### 自定义动作示例

1. 在动作列表选择「自定义」。
2. 在输入框填写目标应用提供的深链 URI（例如某应用文档里的 `myapp://action`），或直接填应用包名以启动该应用。
3. 点「测试当前动作」确认能拉起后，以后任意界面双击电源键即可触发。

## 权限说明

| 权限 / 能力 | 用途 | 获取方式 |
| --- | --- | --- |
| Root（`su`，可选） | 独占电源键、执行动作、唤醒屏幕 | 用户在 Root 管理器手动授权 |
| 无障碍服务（可选） | 无 Root 时监听电源键双击 / 三击 | 用户在系统无障碍设置手动开启 |
| Shizuku（可选） | 无 Root 时以 shell 权限执行动作 | Shizuku 运行中时在应用内点「Shizuku 授权」 |
| `CAMERA` | 切换手电筒（不打开相机预览） | 选择手电筒动作时系统弹窗 / Root 或 Shizuku 自动授予 |
| `POST_NOTIFICATIONS` | 前台服务通知 | Android 13+ 系统弹窗（有 Root 时自动授予） |
| `RECEIVE_BOOT_COMPLETED` | 开机自动启动接管 | 安装时 |

内置 Shizuku API / Provider（dev.rikka.shizuku，MIT License）用于 Shizuku 对接；不使用 `SYSTEM_ALERT_WINDOW`。

## 构建

### 方式 A：`build.sh`（无需 Gradle，已验证）

需要 JDK 17+、Android SDK（platform `android-36`、build-tools `36.1.0`）。

```bash
# 使用自己的签名（可选；不传 KEYSTORE 时会生成一个 debug 签名）
KEYSTORE=/path/to/keystore.p12 KS_PASS=android KEY_ALIAS=alias KEY_PASS=android ./build.sh

# 或直接构建 debug 签名的 APK
./build.sh
```

可选环境变量：`ANDROID_HOME`、`BUILD_TOOLS`、`ANDROID_JAR`、`AAPT2`、`APK_NAME`。

### 方式 B：Gradle（标准 Android Studio 工程）

仓库自带 `settings.gradle` / `app/build.gradle`（AGP 8.9.3、compileSdk 36、Java 17），可直接用 Android Studio 打开或 `./gradlew :app:assembleRelease`。Release 构建默认不签名（如需可自行添加 signingConfig）；也可以使用 `build.sh` 的签名产物。

### 重新编译 native 守护程序

```bash
# 任意 aarch64 交叉工具链（示例为 Debian 的 gcc-aarch64-linux-gnu）
aarch64-linux-gnu-gcc -static -O2 -o app/src/main/jniLibs/arm64-v8a/libpowertapd.so native/powertapd.c
```

## 兼容性与已知限制

- **仅 arm64（arm64-v8a）**：APK 内只有 64 位守护程序（当前 Android 手机基本都是 arm64）。
- **仅抓取「电源键专用」输入设备**：如果某机型的电源键与音量键等在同一个 `/dev/input` 设备里，本应用不会抓取（避免抢走音量键），此时双击检测不可用——欢迎反馈机型。
- **安全锁屏**：设置 PIN / 图案 / 密码时，多数第三方应用界面在锁屏上无法直接显示（Android 限制），触发后会等待用户解锁。
  - 若锁屏为「滑动」等非安全锁屏，应用会通过 `wm dismiss-keyguard` 自动解锁再展示目标。
- **微信付款码**：通过微信的组件 intent 直接拉起，微信版本更新可能导致组件变化失效。
- **公交 / 门卡（钱包）**：小米钱包 Mi Pay 的入口是厂商接口（仅小米设备存在时使用）；非小米设备会自动回退到支付宝乘车码，否则提示未找到钱包应用。
- **相机 / 手电筒**：均为 Android 标准接口（STILL_IMAGE_CAMERA / CameraManager），不依赖 MIUI；相机在安全锁屏上能否直接显示取决于各机型相机应用。
- Root 授权只能在 Root 管理器中进行（KernelSU 等不支持应用内申请）；授权后重新打开应用即可识别。
- **无 Root 无障碍模式限制**：部分系统（实测 HyperOS 4 / Android 17）不会把电源键事件分发给无障碍按键过滤器，此时无障碍模式无法监听双击 / 三击（仍可用背部轻敲；若本机装有 Shizuku，动作能力仍可增强）。即使能收到电源键，无障碍模式也是只观察不拦截：锁屏状态下动作界面能否显示取决于目标应用与锁屏安全性。
- **Shizuku 模式**：需要 Shizuku 正在运行并授权本应用；不修改系统，重启失活后需重新启动 Shizuku；Shizuku 仅提供 adb shell 级权限，无法读取 `/dev/input` 独占电源键（所以电源键监听仍靠无障碍）。Shizuku 授权后应用会自动：开启本应用无障碍服务、授予相机/通知权限、加入电池优化白名单、放开后台运行与精确闹钟 appops。
- **保活限制**：手动「强行停止」应用后，系统会清除闹钟/任务，Root 看门狗也会主动退出（实测 force-stop 后不会复活）；部分厂商在从多任务划掉后也可能阻止自动重启，无 Root 时请在系统应用设置里允许自启动、省电策略设为「无限制」；卸载后看门狗检测到包不存在会自动退出。无 Root/Shizuku 时精确闹钟可能不可用，心跳退化为非精确（省电模式下可能延长到数分钟）。
- 长按电源菜单为本应用自带的简化菜单（关机 / 重启）；不包含紧急 SOS / 高级重启等厂商自定义功能。
- 「音量键 + 电源键」截屏：电源键被本应用接管，所以由本应用识别组合键后触发系统截屏（`KEYCODE_SYSRQ`）。只有音量键刚刚按下（≤250 ms）再按电源键才会识别为截屏；长时间按住音量键再按电源键仍按普通电源键处理（正常息屏）。音量键仍由系统原生处理，按下瞬间可能出现音量面板/音量微调。
- 「背部轻敲」为加速度传感器启发式检测：需要较清脆的敲击；戴厚壳/桌面放置/行走中可能识别不到或误触发。若识别不灵敏可在 logcat 查看 `PowerTap: btap impulse peak=...` 的冲击峰值反馈调整阈值（当前 `TAP_PEAK = 5.5 m/s²`）。
- 三击电源键说明：配置「三击电源键」动作后，双击动作会多等一个判定间隔以确认没有第三下。

## 参考与致谢

- 支付宝 / 微信快捷码的深链与组件名参考了公开的 `ShortCutActionsUtils` 实现。
- Shizuku API / Provider 版权归 RikkaApps（MIT License）。
- 图标由本仓库自行绘制。

## License

[GPL-3.0](LICENSE)

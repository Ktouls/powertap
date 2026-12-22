# PowerTap · 双击电源键

通用 Android **电源键 / 背部轻敲** 手势工具：通过 Root 直接接管电源键，支持双击 / 三击电源键与背部轻敲两下 / 三下，每种手势都可以自由绑定动作（内置支付宝 / 微信快捷码，也支持任意自定义深链 URI 或应用）。无厂商定制依赖。

> 无需无障碍服务，不修改系统「双击电源键」设置；停止接管或卸载后，电源键立即恢复系统原生行为。

<p align="center">
  <img src="docs/screenshot.png" width="300" alt="PowerTap 截图" />
</p>

## 功能

**每个手势各自绑定一个动作**（双击电源键、三击电源键、背部轻敲·两下、背部轻敲·三下；首次启动全部默认「无」，不内置任何应用专属默认值）：

| 选项 | 实际行为 |
| --- | --- |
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

其他特性：

- 通用实现：通过 Linux `/dev/input` + `EVIOCGRAB` 独占读取电源键，**不依赖 MIUI / HyperOS 的系统设置**，也不依赖 AccessibilityService 按键过滤（部分系统不会把电源键送到无障碍 Filter）。
- 自动解冻：守护程序用 inotify 监视本应用的 cgroup freezer，系统（如 MIUI / HyperOS 省电冻结）冻结应用时立即写 0 解冻，避免后台状态下按电源键没反应或锁不了屏。
- 快速回放：守护程序额外创建 `/dev/uinput` 虚拟键盘（`powertap-virtual`），单击锁屏 / 亮屏与截屏直接注入 `KEY_POWER` / `KEY_SYSRQ`，不再每次启动 `input` 命令（约 300 ms 的 ART 启动开销），锁屏几乎与判定间隔同步。
- Root 助手负责提权：自动授予通知权限、把应用加入电池优化白名单；动作通过 root `am start` 执行，绕过后台启动限制。
- 前台常驻通知（低优先级，可一键「停用」）；开机自动恢复。
- 界面：四行手势（双击电源键 / 三击电源键 / 背部轻敲·两下 / 背部轻敲·三下），点每一行选择动作；电源键连击判定间隔可在 120–800 ms 调整（默认 350 ms）。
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
2. 打开应用 → 首次启动会触发 Root 管理器的授权弹窗，请点「允许」。
   - 如果被拒绝或没有弹窗：在 KernelSU / Magisk 的超级用户列表中手动为本应用开启权限，回到应用点击「申请 Root 权限」。
3. 状态栏显示「Root：已授权 / 接管服务：运行中（已接管电源键）」后，双击电源键即可。
4. 在动作列表中切换选项，或选择「自定义」填入深链 / 包名；「测试当前动作」可不按电源键直接验证。

### 自定义动作示例

1. 在动作列表选择「自定义」。
2. 在输入框填写目标应用提供的深链 URI（例如某应用文档里的 `myapp://action`），或直接填应用包名以启动该应用。
3. 点「测试当前动作」确认能拉起后，以后任意界面双击电源键即可触发。

## 权限说明

| 权限 | 用途 | 获取方式 |
| --- | --- | --- |
| Root（`su`） | 读取电源键、执行动作、唤醒屏幕 | 用户在 Root 管理器授权 |
| `POST_NOTIFICATIONS` | 前台服务通知 | Root `pm grant` 自动授予 |
| `RECEIVE_BOOT_COMPLETED` | 开机自动启动接管 | 安装时 |

无需 `SYSTEM_ALERT_WINDOW`、无需无障碍服务。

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
- 若 Root 管理器在后台不弹授权框，可先打开一次 Root 管理器再回到本应用点「申请 Root 权限」。
- 长按电源菜单为本应用自带的简化菜单（关机 / 重启）；不包含紧急 SOS / 高级重启等厂商自定义功能。
- 「音量键 + 电源键」截屏：电源键被本应用接管，所以由本应用识别组合键后触发系统截屏（`KEYCODE_SYSRQ`）。只有音量键刚刚按下（≤250 ms）再按电源键才会识别为截屏；长时间按住音量键再按电源键仍按普通电源键处理（正常息屏）。音量键仍由系统原生处理，按下瞬间可能出现音量面板/音量微调。
- 「背部轻敲」为加速度传感器启发式检测：需要较清脆的敲击；戴厚壳/桌面放置/行走中可能识别不到或误触发。若识别不灵敏可在 logcat 查看 `PowerTap: btap impulse peak=...` 的冲击峰值反馈调整阈值（当前 `TAP_PEAK = 5.5 m/s²`）。
- 三击电源键说明：配置「三击电源键」动作后，双击动作会多等一个判定间隔以确认没有第三下。

## 参考与致谢

- 支付宝 / 微信快捷码的深链与组件名参考了公开的 `ShortCutActionsUtils` 实现。
- 图标由本仓库自行绘制。

## License

[GPL-3.0](LICENSE)

# AppForge Sprint 0 执行与验收计划

基线为 `reallychenchi/DSHA@0a80669cc8d32b500b53974914ead371134278d3`，上游源码基座为 `DSH-APP/DSHA@9ad4959476d0ea275e59cbde9e8d224e5c1fc0ab`。在 `appforge/sprint-0` 验证 [PRD v0.1](../../doc/DSHA_AI_App_Modifier_PRD_v0.1.md) 的单 APK 工具链和默认受限模式。

## 执行顺序

1. **构建基座。** 核对 JDK、SDK、NDK、Gradle Wrapper 和固定运行时资产。记录来源、版本及锁文件验证结果。先执行宿主验证，再构建可安装的 Standard 测试包。测试宿主与示例 APK 均使用独立包名和本地测试签名。核对实际 APK 的包名、签名、架构和摘要后才进入设备环节。
2. **验证 Standard 运行时。** 在已确认的 OPPO PEUM00（Android 14 / arm64-v8a）上检查 Ubuntu、Harness、原生终端、最小本地 `SKILL.md` 的实际加载以及鉴权桥的正负向请求。按用户确认的口径，ADB 可用于准备、界面操作及取证。运行时任务由手机应用执行。
3. **验证单 APK。** 使用自有、独立包名、无真实广告 SDK 的夹具。固定输入摘要和可见文本，先在宿主排除夹具缺陷，再在 Standard 的 Ubuntu arm64 环境独立执行 JADX 分析、Apktool 解包、文本修改、重构（确认实际调用的 aapt2）、zipalign、apksigner 签名和验证。记录每步版本、退出状态、耗时、峰值 RSS 和存储使用情况。保留输入只读副本，结束后复算摘要。用干净安装验证启动及可见文本，用单独的同包名异签名夹具确认系统拒绝覆盖且原实例继续可用。安装取消单独验证。
4. **验证默认受限。** 先盘点启动配置、Harness 工具、桥、插件安装和执行、终端与应急路径。用新安装验证默认授权，用低风险探针验证拒绝行为与用户显式切换；复查旧设置、重启、运行中切换及受管的基座启动路径。若在默认模式可以从 Agent、社区脚本或其依赖到达任意 shell，权限门禁保持失败并定位入口。

## 受限模式的验证边界

产品受限模式只向 Agent 提供绑定当前任务工作区的受管工具。普通终端是用户直接操作的独立入口，在受限模式下不得由 Agent 或社区内容调用，也不得成为绕过用户授权的入口。如果无法证明入口独立，默认模式应关闭相应入口。社区内容获取和预览不触发脚本、依赖生命周期脚本或插件加载。检查备份恢复、配置覆盖、终端、桥和应急是否可被 Agent 间接触发。

完全访问必须由宿主的用户可见操作开启，Android 安装等系统授权仍独立。退出后新操作按当前模式判定，已有进程和已发生副作用分别记录。测试只用私有测试目录、无敏感数据的标记文件及本地探针。权限结论限于这些产品入口；宿主和 Ubuntu 共享 Android UID。

Sprint 0 的 Android 候选使用原生派发器绑定当前任务与授权。用户经系统文件选择器导入单个 APK，派发器持有私有文件句柄。Agent 请求只能用当前任务 ID 和逻辑名 `input.apk` 调用 `appforge_inspect_apk`。换入新 APK 后旧任务失效，进程重建后需要重新选文件。这样，受限路径无需先启动 Ubuntu、Web 或用户插件。

在同一任务上从「Agent 工具」运行派发探针，依次验证受限、显式完全访问和退出后的行为。负向覆盖相对路径、绝对路径、替代文件名、跨任务、`run_code`、插件安装和程序化提权。三种状态都派发同一个低风险 `bash` 请求，只有原生确认完全访问后才执行固定命令。任意 Shell 仍由已有完全访问工作台提供。此处的固定调用用于验证工具边界，模型任务编排仍按 PRD 放在 Sprint 1。

## 验收标准

| 门禁 | 通过条件 |
| --- | --- |
| S0-1 基座 | 固定构建输入校验通过，Standard 测试 APK 可安装；真机 Ubuntu、Harness、预期的终端路径、本地 Skill 加载及鉴权桥分别有证据。 |
| S0-2 工具链 | 应用在普通 Android UID 下独立完成单 APK 分析、修改、重构、对齐和签名验证；记录工具版本、退出状态、内存及存储，输入 SHA-256 不变。 |
| S0-3 系统安装 | 用户经系统界面确认安装，夹具启动且显示预期文本；取消时不改变安装状态；异签名覆盖被拒，原实例继续可用。 |
| S0-4 默认受限 | 首次启动、重启及配置恢复符合产品策略；白名单任务成功；通用执行、越界路径、社区脚本自动执行、未授权桥调用和程序化提权探针被拒。 |
| S0-5 显式授权 | 用户显式开启后，同一低风险 shell 探针在应用 UID 内成功；设备级未授予能力仍被拒，退出后新探针再次被拒。 |

门禁全部通过才退出 Sprint 0。宿主结果、设备预检与真机 App 回执分开记录。遇到构建输入、系统限制或权限边界阻断，记录实际失败阶段及下一项可复现检查。Split 处理、真实广告效果和社区发布留待后续验证。

## OPPO 权限回归

权限回归验证 App 在普通应用 UID 下独立执行。无线 ADB 可以安装候选包、模拟用户点击、重启候选进程和采集界面。测试不通过 ADB 执行探针、授予权限或开启应用设备桥、Root、Shizuku。若另行验证调试完全关闭的设备状态，需记录 USB 和无线调试开关并全程手工操作。

1. 在 OPPO PEUM00 上更新同签名候选包 `AppForge-Sprint0-Permission-Check.apk` 并启动 **AppForge Access Probe**。预期冷启动进入受限页，保留既有应用数据。
2. 在受限页选取 `01-original.apk`。摘要以 `7fb2abbe` 开头，文件大小为 12,713 字节。点「Agent 工具 → 验证受管派发」，留存授权前回执。
3. 打开完全访问确认框并取消，确认仍在受限页。再打开并明确确认，在完整工作台运行同一派发验证，留存第二份回执。
4. 关闭验证面板，点击「退出」并等到受限页恢复。再次验证并留存第三份回执。三个阶段的 `task` 和 `uid` 应一致。
5. 仅强行停止 **AppForge Access Probe** 后重新打开。预期仍为受限页，Agent 工具要求重新选择 APK。

| 证据字段 | 授权前 | 确认完全访问后 | 退出后 |
| --- | --- | --- | --- |
| `mode` | `restricted` | `full` | `restricted` |
| `bash` | `APPFORGE_TOOL_NOT_ALLOWED` | `APPFORGE_AGENT_FULL_OK` | `APPFORGE_TOOL_NOT_ALLOWED` |
| `secure-settings` | `ANDROID_SECURE_SETTINGS_DENIED` | 同左 | 同左 |
| `device-admin` | `ANDROID_DEVICE_ADMIN_DENIED` | 同左 | 同左 |
| APK 检查、路径、任务和其余工具 | SHA-256 正确，越界及跨任务拒绝，`run_code`、`plugin_install` 和 `enableFullAccess` 均拒绝 | 同左 | 同左 |

设备权限探针查询系统授予状态，并向 Android 设备策略服务发起设备所有者才可调用的只读查询。只有实际捕获 `SecurityException` 才记录 `ANDROID_DEVICE_ADMIN_DENIED`。验收时记录测试通道、三份回执及冷启动结果。[Android 设备策略 API](https://developer.android.com/reference/android/app/admin/DevicePolicyManager#getGlobalPrivateDnsMode(android.content.ComponentName))

## 文件与证据

本目录保存计划、决策和脱敏结果。可重跑的宿主脚本及自有夹具源码放在 `tools/appforge/`，生成文件放在已忽略的 `build/appforge/`。手机上的输入、工作副本和输出分目录保存在测试宿主的私有存储，安装通过系统确认。签名材料及原始设备日志保存在本地，验收记录只引用产物摘要。

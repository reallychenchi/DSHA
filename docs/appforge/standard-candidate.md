# AppForge Standard 独立候选

在仓库根目录运行 `bash build.sh :app:assembleStandardAppforge`。未签名产物在 `app/build/outputs/apk/standard/appforge/`。沿用 [DSHA 构建环境](../../BUILD.md) 和锁定运行时输入。AppForge 候选适用于 Android 11+ arm64，包名为 `dsh.android.client.appforge`，应用名为 AppForge，禁用调试。候选包独立签名，签名前用 SDK build-tools 的 `zipalign -f -P 16 4` 对齐，签名后核对签名、对齐、包名和 SHA-256。

AppForge 运行资产来自 `app/src/appforge/assets/`，旧 Debug 验证入口也读取这一目录。普通 DSHA Standard 和 Low Release 仍使用 DSHA 应用身份与原签名校验。AppForge 的更新页只提供包内运行组件、回退和更新记录，AppForge 不查询 DSHA APK 更新源，也不接收其候选包。

## 构建和真机证据

- AppForge 与普通 Standard Release 构建均通过各自的 fatal Lint 检查。普通 Standard Release 以未签名模式核对，包名仍为 `dsh.android.client`、AppForge 功能开关为关闭、APK 不包含本轮移出的七项 AppForge 运行资产。原 DSHA 包内仍有历史的本地 Skill 探针，其 AppForge 入口保持关闭。签名任务图仍要求历史证书校验。AppForge APK 含 DSHA 包内的 Ubuntu 与 DSH 离线资产，以及七项 AppForge 运行资产，未包含 Debug instrumentation 声明。
- 普通 Standard Debug 定向测试共 68 项，其中 6 项 AppForge 专用测试按开关跳过，其余通过。显式开启 AppForge 后定向测试 39 项全部通过。移位后的 Harness 模型测试 6 项、GitHub Skill 导入测试 3 项通过。
- OPPO `3bf35552` 首次安装本地 QA 签名的 `AppForge-Standard-QA.apk`，设备和宿主 SHA-256 均为 `19b1651dae08b0961b7c9a1c995e69eb7452d2eeb5fb0479fc36fc86e8de6e08`。签名验证与 16 KiB 对齐检查通过。Android 拒绝 `run-as`，确认已安装 APK 禁用调试。候选使用本机测试证书，后续公开签名与发布单独验收。
- 新安装首次进入受限模式。经系统文件选择器读取自有 APK，核对原始 SHA-256。在受限及监督模式，白名单检查成功，越界、跨任务和通用执行请求被拒绝。监督模式只在确认固定探针后返回成功。应用 UID 为 `10389`，安全设置和设备管理员能力均被拒绝。
- 首次部署包内 Ubuntu 和 DSH 后，完全访问工作台已就绪。固定 UID 探针直接执行，普通未受管命令仍由该探针入口拒绝。两个 Android 设备权限探针在完全访问下也被拒绝。退出完全访问后回到受限模式。
- 新应用包名没有继承 OPPO 对调试候选的「读取应用列表」授权。Harness 应用列表入口显示系统权限提示，随后只看到「没有可见的其他应用」。改走系统文件选择器后成功进入 Harness 分析。Guest 报 `ENOENT /root/.appforge-toolchain/jre/bin/java`。首装内置 Ubuntu、Node 与 DSH 没有部署 APK 改造工具，旧调试候选使用的是提前部署的工具。此次分析未完成，未生成签名产物，也未请求安装。

- 同签名覆盖 `AppForge-Standard-QA-v2.apk` 后，设备和宿主 SHA-256 均为 `18f439c0124f40377e81163e10083a883e04e00be02dd345ac4b07886b870cd8`。v2 修正设置页可见说明，确认保留「包内运行组件与回退」并隐藏 DSHA APK 更新控件。退出后设备回到受限模式。旧调试候选、原广告夹具和已安装共存版的摘要保持一致。证据位于本地 `build/appforge/standard-appforge/`。

## 后续验收

- 将已验证的 Linux arm64 工具按版本和归档摘要固定，接入 AppForge 自己的离线部署与运行时校验。干净安装完成后应能直接分析和重构自有 APK。
- 在 OPPO 的 AppForge 页面点「已安装应用 → 应用权限设置 → 权限管理 → 读取应用列表 → 允许」。返回 AppForge，确认应用列表出现自有广告夹具。ColorOS 若直接弹出「AppForge 需要读取应用列表」，可从弹窗授权。
- 在保留原版与现有共存版的前提下，使用干净的自有目标包名，复跑 E01 的应用列表、审批、签名、系统安装和双包冷启动。补齐 PRD 的无调试环境证据。当前真机由 ADB 驱动界面及取证。

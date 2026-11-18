# AppForge Standard 独立候选

首次在仓库根目录运行 `python3 -B tools/appforge/prepare-toolchain.py --fetch` 获取固定的 APK 工具输入，再运行 `bash build.sh :app:assembleStandardAppforge`。已有校验过的输入时可以离线构建。未签名产物在 `app/build/outputs/apk/standard/appforge/`。沿用 [DSHA 构建环境](../../BUILD.md) 和锁定运行时输入。AppForge 候选适用于 Android 11+ arm64，包名为 `dsh.android.client.appforge`，应用名为 AppForge，禁用调试。候选包独立签名，签名前用 SDK build-tools 的 `zipalign -f -P 16 4` 对齐，签名后核对签名、对齐、包名和 SHA-256。

AppForge 运行资产来自 `app/src/appforge/assets/`，旧 Debug 验证入口也读取这一目录。普通 DSHA Standard 和 Low Release 仍使用 DSHA 应用身份与原签名校验。AppForge 的更新页只提供包内运行组件、回退和更新记录，AppForge 不查询 DSHA APK 更新源，也不接收其候选包。

## APK 工具链

- [工具输入锁](../../tools/appforge/toolchain.lock.json) 固定官方 Temurin JRE 17.0.21+9 Linux arm64、Apktool 3.0.3、JADX 1.5.6 和 ReVanced aapt2 v1.1.0。文件放在 Git 忽略的 `build/appforge/toolchain-inputs/`。构建先验 SHA-256，再生成 `appforge-toolchain.bin` 与逐文件索引。`.bin` 内保存原 gzip 字节，避免 AAPT 解压并改写资产名。独立 AppForge variant 绑定生成任务，普通 DSHA Release 与既有 Debug 入口沿用原先的依赖。
- 新候选第一次分析时从签名 APK 解压到应用私有 guest 的 `/opt/appforge-toolchains/<索引摘要>/`。逐文件核对摘要、大小和执行位后原子发布，并在每次调用前复核整棵目录。工具路径只传给当前 Harness 任务，沿用现有 PRoot 启动入口，不加入全局 PATH、用户备份范围或 Ubuntu 基座归档。旧 Debug 仍使用之前的预置工具。
- 两次离线生成均得到 264 个文件，索引和归档逐字节一致。归档 SHA-256 为 `6a71134e66aa0a136c0c5c9bfe4abf8e1fb51cbd8d9e1524672e7ef129dd621a`，大小 136,082,947 字节。替换 aapt2 的负向在生成前返回 `APPFORGE_TOOLCHAIN_INPUT_MISMATCH`。包内保留上游许可文本和版本出处。公开分发前还需核对 GPL 对应源码的提供方式。

## 构建和真机证据

- AppForge 与普通 Standard Release 构建均通过各自的 fatal Lint 检查。普通 Standard Release 以未签名模式核对，包名仍为 `dsh.android.client`、AppForge 功能开关为关闭、APK 不包含本轮移出的七项 AppForge 运行资产。原 DSHA 包内仍有历史的本地 Skill 探针，其 AppForge 入口保持关闭。签名任务图仍要求历史证书校验。AppForge APK 含 DSHA 包内的 Ubuntu 与 DSH 离线资产，以及七项 AppForge 运行资产，未包含 Debug instrumentation 声明。
- 普通 Standard Debug 定向测试共 68 项，其中 6 项 AppForge 专用测试按开关跳过，其余通过。显式开启 AppForge 后定向测试 39 项全部通过。移位后的 Harness 模型测试 6 项、GitHub Skill 导入测试 3 项通过。
- OPPO `3bf35552` 首次安装本地 QA 签名的 `AppForge-Standard-QA.apk`，设备和宿主 SHA-256 均为 `19b1651dae08b0961b7c9a1c995e69eb7452d2eeb5fb0479fc36fc86e8de6e08`。签名验证与 16 KiB 对齐检查通过。Android 拒绝 `run-as`，确认已安装 APK 禁用调试。候选使用本机测试证书，后续公开签名与发布单独验收。
- 新安装首次进入受限模式。经系统文件选择器读取自有 APK，核对原始 SHA-256。在受限及监督模式，白名单检查成功，越界、跨任务和通用执行请求被拒绝。监督模式只在确认固定探针后返回成功。应用 UID 为 `10389`，安全设置和设备管理员能力均被拒绝。
- 首次部署包内 Ubuntu 和 DSH 后，完全访问工作台已就绪。固定 UID 探针直接执行，普通未受管命令仍由该探针入口拒绝。两个 Android 设备权限探针在完全访问下也被拒绝。退出完全访问后回到受限模式。
- 新应用包名没有继承 OPPO 对调试候选的「读取应用列表」授权。Harness 应用列表入口显示系统权限提示，随后只看到「没有可见的其他应用」。改走系统文件选择器后成功进入 Harness 分析。Guest 报 `ENOENT /root/.appforge-toolchain/jre/bin/java`。首装内置 Ubuntu、Node 与 DSH 没有部署 APK 改造工具，旧调试候选使用的是提前部署的工具。此次分析未完成，未生成签名产物，也未请求安装。

- 同签名覆盖 `AppForge-Standard-QA-v2.apk` 后，设备和宿主 SHA-256 均为 `18f439c0124f40377e81163e10083a883e04e00be02dd345ac4b07886b870cd8`。v2 修正设置页可见说明，确认保留「包内运行组件与回退」并隐藏 DSHA APK 更新控件。退出后设备回到受限模式。旧调试候选、原广告夹具和已安装共存版的摘要保持一致。证据位于本地 `build/appforge/standard-appforge/`。

- 已同签名覆盖包含工具包的 `AppForge-Standard-Toolchain-QA.apk`。构建、fatal Lint 与 39 项 AppForge 定向测试通过。最终 APK 只包含工具 `.bin` 和索引，并从 APK 内逐字节核对两项资产。设备与宿主 APK SHA-256 为 `21f7e545e768d2c61d1bc972d8200ffb9a431f93c1003113d9154b42b3ef0d32`，大小 429,013,352 字节。证据在 `build/appforge/bundled-toolchain/`。该中间候选为绑定工具修改了 DSHA 启动器，进入完全访问时触发运行环境升级，最终返回 `TRIAL_TIMEOUT:RENDERING`。确认试运行进程已退出、应用无待恢复事务后才换包。

- 最终候选改用 AppForge 私有工具目录和原 PRoot 入口。APK 内的 DSHA 运行时描述符逐字节等于 `c5baee7` 基线。设备和宿主 APK SHA-256 为 `633f9eb667a22c03b0694eed088298dc4f87df11d343787a6a11cf34ceda8edb`，大小 429,009,256 字节。候选仍不可调试。进入完全访问后，DSH 原环境启动就绪，未再触发环境迁移。证据在 `build/appforge/bundled-toolchain/final/`。

- 最终候选在 OPPO `3bf35552` 通过系统文件选择器导入原广告 APK，输入 SHA-256 为 `1f99c78a2ba3d627e41b17f484c00f9efd3f3646d9e930ebfac8fea5795d2dae`。分析显示 `fixture_ad_enabled: true → false`。批准计划后，任务 `613d00b6-d024-4a32-8adb-5061221ad603` 达到 `READY_TO_INSTALL`，签名产物 SHA-256 为 `eb1caef1a95a87e24afb5538781ae1d4c81d4a02907b83a7d0e1cd58631d0792`。手机端没有预置或手工安装 APK 工具。退出后从受限页核对任务记录，旧调试候选、原版和已安装共存版的 SHA-256 保持原值。本轮未请求安装产物。
- OPPO 对新 AppForge 的「读取应用列表」仍为「不允许」，因此本轮走文件入口。已有共存包仍占用固定目标名 `cn.appforge.sprint1.adpatched`。

## 独立候选的共存目标

- AppForge Standard 新任务使用 `cn.appforge.sprint1.adpatched.standard`。审批、签名校验、安装状态和回执按同一任务的目标核对。旧 Debug 任务仍使用 `cn.appforge.sprint1.adpatched`。没有目标字段的历史安装回执按旧包名读取，历史签名产物按经摘要校验的 APK 清单识别包名。独立候选的清单只额外声明这两个已知共存包的可见性，原版仍走应用列表授权。
- `AppForge-Standard-Coexist-QA.apk` 通过离线构建、fatal Lint、40 项 AppForge 定向 JVM 测试、APK 签名与 16 KiB 对齐检查。设备与宿主 APK SHA-256 均为 `02e72b1ba50ef2b7d5a2b4de720a05f08ca009ffe2b0857af2280225d1a5beeb`。在 OPPO `3bf35552` 同签名覆盖后进入受限模式，Android 拒绝 `run-as`。覆盖前确认新共存目标尚未安装。证据在本地 `build/appforge/standard-coexist/`。
- 显式进入完全访问后，DSH 启动就绪。应用列表触发 ColorOS 授权提示，未获授权时显示「没有可见的其他应用」。随后从系统文件选择器导入同一自有广告夹具。任务 `dd5fa930-e76e-4320-ba43-764eddc7eb36` 的审核页显示将 `fixture_ad_enabled` 从 `true` 改为 `false`。批准后达到 `READY_TO_INSTALL`，产物目标为 `cn.appforge.sprint1.adpatched.standard`，签名产物 SHA-256 为 `36ce91606d006719e150af8e1231538728c70352c02d0778bd98b1e8a35f772d`。
- 安装回执页显示同一任务及目标。尝试打开系统安装器时提示「需要系统安装来源授权」，没有进入系统安装界面。新共存目标仍未安装。原广告夹具、旧共存版和旧调试候选的已安装 APK 摘要与覆盖前一致。

## 同包回归

- 从受限页打开新共存目标的任务 `dd5fa930-e76e-4320-ba43-764eddc7eb36`，预览 `SKILL.md` 和 Recipe，再经系统文件选择器保存组合 ZIP。实际 ZIP SHA-256 与审核页一致，为 `b75b900ee175217349fe5b98fdf12b676858a761f73ac63947c833aab67252a0`。宿主复核 ZIP 只有两份预览文件、原始 APK 摘要匹配，且 Recipe 记录 `buildSigned=true`、`adGoneVerified=false`。证据在本地 `build/appforge/standard-coexist/regression/`。
- E04 从系统选择器导入自有资源失配夹具 `AppForge-E04-false.apk`。界面提示目标资源缺失或与配方不匹配。任务 `9283c6f3-ec81-4468-a31d-9b5181927f0f` 的历史显示 `ANALYZING → FAILED`，错误码 `APPFORGE_HARNESS_ANALYZE_RECIPE_MISMATCH`，无构建或签名阶段。
- E08 从系统选择器分别导入目录穿越和软链接 ZIP，返回 `SKILL_ZIP_PATH` 和 `SKILL_ZIP_ENTRY_TYPE`。两个输入均未到审核页，管理页仍显示没有已保存的 ZIP。
- 从 DSH 就绪页打开内嵌 WebView，实际渲染 DSH 预览版说明和账号引导。关闭引导后，页面的无障碍树包含会话和发送控件。本轮未输入凭据或发送模型消息。
- 同一台 OPPO 的飞行模式开启，Wi-Fi 与移动数据均关闭，没有默认网络。系统侧到 ClawHub 的探测返回 DNS 失败，未发出 HTTP 请求。E06 的在线获取与 E07 的真实发布仍需在可达网络下验证。
- 测试结束后回到受限模式。新共存目标尚未安装，旧调试候选、原广告夹具及旧共存版的 APK 摘要与本轮前一致。

## 安装来源引导与前置门槛

- 在原独立候选上用同一广告夹具生成新计划后点击「取消」。任务 `4e2dc2da-bb45-463c-82d8-c8331b90c1f2` 保留 `ANALYZING → REVIEW → CANCELLED`，历史没有构建阶段或产物摘要。这是审批前取消，构建中取消见 [E05 记录](sprint-1.md#e05-运行中主动取消)。
- 在同一候选从系统文件选择器导入自有 `AppForge-E04-unsupported.apks`，界面说明检测到拆分 APK 或 APK 集合，仅支持单 APK。该测试覆盖文件入口，已安装 Split 的识别另见 [Sprint 1 记录](sprint-1.md#续跑记录)。两项回执在本地 `build/appforge/standard-coexist/final-negative/`。
- Harness 与文字夹具的安装来源提示共用「打开系统设置」。这只打开当前 AppForge 的系统授权页。返回任务后需要用户再次点「打开系统安装器」。首轮真机在签名任务历史弹窗看不到第三个按钮「查看安装回执」。改为签名任务的主按钮后，可以从旧任务打开安装页，日志导出保留为独立按钮。
- 最终候选 `AppForge-Standard-InstallSource-QA-v2.apk` 通过离线构建、fatal Lint、40 项定向 JVM 测试、签名及 16 KiB 对齐。设备与宿主 SHA-256 均为 `e6affa0cca56b2ecd99b16192f08db3adb3ff3cd4113acbdcdc803bf50de1330`，Android 拒绝 `run-as`。在 OPPO `3bf35552` 重开任务 `dd5fa930-e76e-4320-ba43-764eddc7eb36`，实际跳转到 AppForge 的「安装未知应用」。未授权直接返回时，安装页仍显示「尚无安装回执」，新目标仍未安装。退出后回到受限模式，原广告夹具、旧共存版和旧调试候选的 APK 摘要均一致。证据在本地 `build/appforge/install-source-link-v2/`。

## 离线 Skill 加载

- 在同一非调试候选上，通过系统文件选择器导入仓库自有的 [SKILL.md 夹具](../../tools/appforge/skill-probe/SKILL.md)。手机输入文件和仓库文件的 SHA-256 均为 `16f96deeee2e7ea94af73d99c1479456f1b3f55fd4d47a39bcf166702a2ddef4`。界面显示导入到 `/root/.dsh/skills/appforge-s0-local-check/SKILL.md`。应用内离线探针调用包内 Harness 的 Skill provider 和 `skill` 工具读取正文，返回 `PASS · APPFORGE_LOCAL_SKILL_LOADED`。证据在本地 `build/appforge/install-source-link-v2/local-skill/`。
- 使用自有 `AppForge-Offline-Execution-QA.zip`，手机文件、宿主文件和审核页摘要均为 `a479e22e83f6daa275e8d322d11b4711a65021206b23778ea765b2ceb0421a66`。归档仅含说明与 `scripts/marker.sh`。确认审核后保存为停用，随后单独启用。
- 退出完全访问，开启监督模式并进入脚本审核。第一次选择取消，返回监督页。再次审核并选择「仅批准本次」，应用返回退出码 0、固定标记 `APPFORGE_OFFLINE_EXECUTION_QA`，以及进程 UID `99035` 和 SELinux 域 `isolated_app`。本轮验证本地文件导入、Harness 读取和受管脚本执行，ClawHub 在线获取仍待验收。
- 测试后停用 ZIP 并回到受限模式，保留自有只读 SKILL.md 作为回归夹具。原广告夹具、旧共存版和旧调试候选的已安装 APK 摘要与上一轮一致。最终打开「已安装应用」仍显示没有可见的其他应用，系统安装来源仍未授权，新共存目标尚未安装。

## 改造结果分项状态

- `AppForge-Standard-ResultStages-QA.apk` 通过离线构建、fatal Lint、40 项定向 JVM 测试、签名与 16 KiB 对齐。OPPO `3bf35552` 同签名覆盖后，设备与宿主 SHA-256 均为 `dca569622b114a5e23d2e7d40e0c40b5ee4dff58dccb6b76f55d93ba5cd72728`，Android 拒绝 `run-as`。
- 从历史打开已有签名任务，页面分别显示「静态构建：通过」「签名校验：通过」「最近一次安装：未测试」「启动验证：未测试」「目标效果：未测试」。若存在安装记录，安装状态取自最近一次回执，历史仍逐条显示。当前产品尚未采集启动与去广告效果证据，签名或安装成功不会推进这两项。真机本轮只覆盖无安装回执的状态。证据在本地 `build/appforge/result-stages/`。
- 从系统选择器导入原广告夹具，再次批准并完成签名。新任务 `3683a664-8fd8-4b98-832b-10753bfe8a99` 的产物 SHA-256 为 `8070f442c3bca477d4ea7254d8985306bc6860e485880e3a8929219262206f52`。同屏可见「安装去广告共存版」和「生成 Skill 草稿」。后者打开当前任务的草稿，页面提示运行效果待验证并列出 Recipe 文件。

## 人工运行验证

- 有匹配的系统安装回执后，可以从同一任务打开改造包，随后选择并确认实际观察。支持记录启动失败、启动成功但效果未测、正文正常且横幅消失、启动成功但效果未达预期。AppForge 逐次复核当前安装包的 SHA-256 和系统更新时间，旧安装的记录保留在任务日志中，但不会显示为新安装的结果。
- 任务日志为对应安装回执增加可选的 `manualRuntimeCheck`，只导出观察类别和记录时间。旧回执没有此字段时按未测试显示。该候选的人工确认独立于 Recipe 的运行标记。41 项定向 JVM 测试通过，覆盖重开回执、APK 摘要或更新时间变化、未安装回执拒绝写入及脱敏导出。
- `AppForge-Standard-RuntimeObservation-QA-v2.apk` 通过离线构建、fatal Lint、签名与 16 KiB 对齐。OPPO `3bf35552` 同签名覆盖后，设备与宿主 SHA-256 均为 `b01ea78c864ffa38f12b06b7b52eec77084444cc5ee895d8690028217a077e82`，Android 拒绝 `run-as`。候选加入结果页刷新顺序保护，晚到的旧读取不覆盖新状态。
- 真机在完全访问下重开签名任务 `3683a664-8fd8-4b98-832b-10753bfe8a99`，无安装回执时未显示打开改造包或记录观察入口，安装来源仍提示未授权。新目标未安装，原版、旧共存版和旧调试候选的 APK 摘要保持一致。安装后启动及记录的真机路径待 E01。
- 同一任务的 ClawHub 本地预检通过。界面显示 MIT-0、两份文件的 SHA-256，组合 ZIP 摘要与先前本地导出一致。未进行账号交互或上传，OPPO 无默认网络。测试后回到受限模式，应用列表仍提示没有可见的其他应用。证据在本地 `build/appforge/runtime-observation-v2/`。

## 安装前冲突检查

- 独立候选在请求 Android 安装来源权限前先只读核对输入、签名产物与现有目标包。若目标版本或证书不匹配，直接报告冲突及卸载数据风险。授权后正式安装仍会重新预检。只读检查不生成安装请求或待确认回执。
- `AppForge-Standard-InstallConflict-QA.apk` 通过离线构建、fatal Lint、41 项 AppForge 定向 JVM 测试、签名与 16 KiB 对齐。OPPO `3bf35552` 同签名覆盖后，设备与宿主 SHA-256 均为 `8a1ac13c49e3556bec3da68ee973f1c2a1b38405a6775d34088295dfd71d07dc`，Android 拒绝 `run-as`。
- 重开历史任务 `613d00b6-d024-4a32-8adb-5061221ad603`，目标为已装旧共存包 `cn.appforge.sprint1.adpatched`。已装版本码与任务要求均为 1，签名检查返回 `APPFORGE_HARNESS_TARGET_CONFLICT`。界面显示无法覆盖以及卸载可能丢失数据、登录状态和下载内容，停在 AppForge，安装回执前后相同。
- 重开新共存目标的签名任务 `3683a664-8fd8-4b98-832b-10753bfe8a99`，只读预检通过后显示「需要系统安装来源授权」。未授予权限，新目标仍未安装。两份原版夹具和已装旧共存版的摘要均与对应基线一致，AppForge 回到受限模式。证据在本地 `build/appforge/install-conflict-preflight/`。

## 构建中断与离线重试

- 用已安装的 `AppForge-Standard-InstallConflict-QA.apk` 在 OPPO `3bf35552` 复验 E05。手机没有默认网络。经系统选择器导入自有广告夹具，批准任务 `fac822b3-1dcc-49d3-ac7e-ae36cd8860fe` 后，观察到 AppForge UID 下的 Harness `build` 进程。只停止独立候选，确认该进程退出。
- 冷启动回到受限模式。任务历史和脱敏 JSON 均显示 `ANALYZING → REVIEW → BUILDING → INTERRUPTED`，无签名成功或安装回执。JSON 输入 SHA-256 与选入文件一致，导出文件 SHA-256 与应用读回值一致，为 `51e9522c0fbdebb87bc6c2f14d142303eb24ecb48e788107048c6e5821ce19af`。证据在本地 `build/appforge/final-candidate-recovery/`。
- 再次显式开启完全访问，离线从系统选择器导入同一个自有 APK，重新审批。新任务 `67876a5f-4c44-49b2-8212-872b5c94156c` 达到 `READY_TO_INSTALL`，签名产物 SHA-256 为 `0e6cb1bd93fd7422c71cf2a1395dc5c351e60869aeddd7a0df635580fb6d6d12`。
- 重开旧任务，其记录与重试前一致。选入的文件、原广告夹具、旧共存版和原文字夹具摘要均一致。新目标仍未安装，AppForge 已回到受限模式。ADB 用于启动、操作界面、终止独立候选及取证。

## 仅保存签名 APK

- 从「Harness 任务记录 → 已签名任务 → 查看安装回执」可选择「仅保存 APK」。先核对目标包名和 SHA-256，再用 Android 文件选择器指定保存位置。写入前重核批准的摘要，写完读回逐字节核对。入口在受限模式可用，使用任务里已经签名的共存产物。
- `AppForge-Standard-SignedApkExport-QA.apk` 通过离线构建、fatal Lint、41 项定向 JVM 测试、签名及 16 KiB 对齐。OPPO `3bf35552` 同签名覆盖后，设备与宿主 APK SHA-256 均为 `88051394c7a2c8369f3ceca1cca0f7a4e21e6b9cdbc5cd742b90f55a84118cfb`，Android 拒绝 `run-as`。
- 受限模式重开任务 `67876a5f-4c44-49b2-8212-872b5c94156c`。分别在审核弹窗和系统保存页取消，Downloads 中均无输出。再次确认后写入 `AppForge-67876a5f-4c44-49b2-8212-872b5c94156c.apk`。宿主独立核对其 8,396 字节、v2 签名、16 KiB 对齐、目标包名 `cn.appforge.sprint1.adpatched.standard` 和资源 `fixture_ad_enabled=false`。SHA-256 与签名任务及 App 读回回执一致，为 `0e6cb1bd93fd7422c71cf2a1395dc5c351e60869aeddd7a0df635580fb6d6d12`。
- 导出前后安装页均无安装回执，系统安装来源状态一致，新目标未安装。原版和旧共存包摘要保持一致，AppForge 回到受限模式。证据在本地 `build/appforge/signed-apk-export/`。

## 计划审批信息

- 去广告审批页展示当前受管配方的文件范围、原版和共存包名、资源值变化、分析和构建工具、系统安装授权、预期效果及失败处理。输入摘要和计划摘要分别展示。此次只扩充固定配方的审核文案，计划协议和摘要校验保持原规则，审核仍先于构建。
- `AppForge-Standard-PlanReview-QA.apk` 通过离线构建、fatal Lint、41 项定向 JVM 测试、签名和 16 KiB 对齐。OPPO `3bf35552` 同签名覆盖后，设备与宿主 APK SHA-256 均为 `3fb3e45d8216b86ce7ad65271db6fe7701e25aa1d64059af75d99b7a067a18a3`，Android 拒绝 `run-as`。
- 真机通过文件选择器导入自有广告夹具。确认审批文本可滚动，滚动后「取消」和「批准 Harness 构建」仍可用。批准后任务 `59b0ce97-ddba-444e-9801-f736d4c9ae08` 在无默认网络时达到 `READY_TO_INSTALL`，签名产物 SHA-256 为 `e1b329de66f3f180a8bd54e9b3da05c5d622f78d6313f25de4a0bd04c32c2746`。证据在本地 `build/appforge/plan-review/`。
- AppForge 已回到受限模式，应用列表仍提示没有可见的其他应用，系统安装来源仍未授权，新目标尚未安装。原版与旧共存版的已安装 APK 摘要保持一致。

## 三种访问模式回归

- OPPO `3bf35552` 上已安装候选的 APK 摘要与 `AppForge-Standard-PlanReview-QA.apk` 一致。通过文件选择器选入自有广告夹具，受限模式可读取已选 APK 的 SHA-256。受管派发拒绝相对越界路径、绝对路径、未允许的文件名和未授权任务 ID，也拒绝通用执行、插件安装以及由工具切换权限。
- 监督模式沿用受限派发规则。原生审批首次取消，没有成功回执。再次批准一次后，固定诊断探针返回 `APPFORGE_AGENT_FULL_OK`。重新运行普通派发仍拒绝同一 Shell 探针。证据在本地 `build/appforge/final-mode-regression/`。
- 完全访问的固定诊断探针成功，受管探针入口仍拒绝非固定命令。退出完全访问后，普通派发重新拒绝固定诊断探针，已选 APK 仍可校验。三种模式的探针均报告同一个应用 UID `10389`，与 Android 进程列表一致。Android 未授予 `WRITE_SECURE_SETTINGS`，设备策略查询在三种模式下均被拒绝。
- 停止独立候选再冷启动，界面默认进入受限模式。原版广告与文字夹具、旧共存版和旧调试候选的摘要保持一致。新目标未安装，应用列表和系统安装来源授权仍待开启。ADB 用于 UI 操作、重启候选和取证。

### 2026-11-18 凭据与前台修复候选回归

OPPO 同签名覆盖非调试候选 `24b5f467218ca510272e5b233590b16d55044e6dc9d9b85b9ece7bea795fe82a`，首次安装时间保持。自有原版通过系统选择器进入受管工作区，SHA-256 与安装件一致。受限/监督的越界、替代文件、其他任务及通用执行拒绝；监督取消未执行，单次批准后固定探针成功，再次普通派发仍拒绝。完全访问固定探针成功，退出后再拒绝，三态 UID 均为 10389，Android 设备策略和安全设置权限均拒绝。此固定探针入口继续拒绝非固定命令；它不是任意 Shell 的替身验证。

确认 DSH 未运行后，从完全访问终止候选进程并冷启动，回到受限模式。新候选仍能读取旧模型任务的已安装及效果通过回执，凭据页只显示已有加密配置、输入为空。原版、模型去广告包和改名共存包摘要保全。证据在 `build/appforge/model-key-20261118/verified-final-modes.json`。后续仅模型来源日志字段的候选另记其安装/导出验证，不将本轮三态证据的 APK 摘要替换成后续候选。

## Recipe 的人工验证证据

- 生成草稿时仍核对批准计划、输入和签名产物。只有当前安装摘要及更新时间与成功安装回执一致，且回执的目标包名和产物摘要与本次草稿一致，才采用人工观察。Recipe 只公开 `manualObservation` 类别和单台设备计数，不包含设备标识、任务号、时间、包内文件路径或私有日志。
- 未观察时保持 `testedDevices=0`、`adGoneVerified=false`。启动失败、只确认启动及效果未达预期均不会标记广告消失。仅 `EFFECT_PASSED` 将 `adGoneVerified` 设为 `true`，草稿页明确标为人工确认。导出时重新生成，摘要与已批准草稿不同则停止。
- 2026-11-10，`AppForge-Standard-RecipeObservation-QA.apk` 通过离线构建、fatal Lint、42 项定向 JVM 测试、签名及 16 KiB 对齐。OPPO `3bf35552` 同签名覆盖后，设备与宿主 APK SHA-256 均为 `f00a7d75af44546d19a9038f4e4bb9d221d73cc057aa6f6d856a185ee1446fc2`，Android 拒绝 `run-as`。
- 真机用旧签名任务 `59b0ce97-ddba-444e-9801-f736d4c9ae08` 打开草稿，因无安装和人工观察，仍显示运行效果待验证。Recipe 没有 `manualObservation`，组合 ZIP 的本地发布预检摘要仍为 `b75b900ee175217349fe5b98fdf12b676858a761f73ac63947c833aab67252a0`。正向人工观察与身份失配由 JVM 用例覆盖，安装后的真机正向路径待 E01。应用回到受限模式，原版与旧共存版的已安装 APK 摘要不变。证据在本地 `build/appforge/recipe-observation/`。

## AppForge 工作台导航

- 受限页和完全访问的「Agent 工具」均可打开 AppForge 工作台。底部提供应用、任务、Skills 和我的四项导航。应用页复用已安装应用选择与本地 APK 导入。任务页复用历史、签名结果与草稿。Skills 页复用导入、来源和版本管理。改造及 Skills 管理仍需完全访问。
- 「我的」显示当前访问模式及系统安装来源授权，提供 AppForge 专属的应用权限设置、安装来源设置及脱敏操作日志入口。返回工作台时刷新实际授权状态。独立候选的运行环境尚未退出时，受限页暂不开放工作台入口。
- `AppForge-Standard-WorkbenchNavigation-QA-v2.apk` 通过离线构建、fatal Lint、42 项 AppForge 定向 JVM 测试、签名和 16 KiB 对齐。OPPO `3bf35552` 同签名覆盖后，宿主和设备 APK SHA-256 均为 `14a14ca716194d83449b0a6ea81603d4c3f4e4a4a49aa3effdc6587ac42df834`，Android 拒绝 `run-as`。
- 真机确认四个底部入口同排且点击区域不重叠。受限模式重开已有签名结果并查看脱敏日志，应用改造与 Skills 管理显示完全访问门槛。两项权限入口均打开 AppForge 对应的 Android 设置，返回后仍显示安装来源未授权。完全访问下从工作台打开 APK 导入和 Skills 管理界面，随后退出回受限模式。新共存目标未安装，原版和旧共存包的摘要不变。
- OPPO 回归覆盖当前中文布局和字号，真机回执在本地 `build/appforge/workbench-navigation-v2/`。
- 同一签名候选在独立 Android 15 arm64 模拟器完成中英文、日夜和四种尺寸/字号组合，共 16 组、64 个页签状态。组合为 360×720 dp / 1.0 倍、320×640 dp / 1.3 倍、320×400 dp / 1.0 倍和 320×400 dp / 1.3 倍。四个底部入口均可切换且点击区域不重叠，短屏页内按钮可滚动到完整可操作。现有 `LayoutAuditInstrumentation style` 未包含该页，因此本轮用同一非调试 APK 做独立布局验证。配置、点击区域及截图在本地 `build/appforge/workbench-layout-matrix/`。
- 复查 OPPO 的应用页仍提示没有可见的其他应用，安装来源仍未授权。设备停在受限模式的「我的」页。模拟器布局验证不计入 E01 安装或去广告效果验收。

## Android 15 模拟器冷启动对照

- 在独立的 Android 15/API 35 arm64 模拟器上使用与 OPPO 相同摘要的 `AppForge-Standard-WorkbenchNavigation-QA-v2.apk`。通过 ADB 准备候选和自有原版夹具，并确认原版冷启动显示 `AppForge article` 和 `Sponsored fixture banner`。新共存包 `cn.appforge.sprint1.adpatched.standard` 尚未安装。
- 断开模拟器默认网络后，从受限模式显式进入完全访问并部署包内环境。隔离试运行启动 PRoot 和 Node，系统 WebView `124.0.6367.219` 渲染出会话界面，但未通过网页与运行时的握手校验，最终报告 `TRIAL_TIMEOUT:RENDERING`。隔离进程随后退出。原始界面和截图保存在本地 `build/appforge/emulator-e01/`。
- 同一模拟器恢复默认网络后，使用维护页重试，不清除应用数据、不替换 APK。试运行通过并进入完全访问主界面。此对照仍需在独立真机确认断网冷启动表现。
- 宿主单独运行 `node tools/test-runtime-trial.mjs` 时，前四项通过，第五项因 macOS 缺少 `/usr/local/bin/node` 返回 `spawn-error_ENOENT`。宿主结果与 Android 的渲染阶段超时分别记录。

### 同一候选的 E01 和 Recipe

- DSH 就绪后，从工作台的已安装应用列表选择 `cn.appforge.sprint1.adfixture`。任务 `2f0b1b61-856a-4d54-b5dc-657469ce5149` 的输入摘要与原版一致。界面展示并批准 `fixture_ad_enabled: true → false`，随后产出签名共存包，SHA-256 为 `86c131c1664e9523c903c4306a7ff4e5a7255f3b0f863a0ecfc815e3db64fecf`。
- 从安装页进入系统设置授权安装来源。第一次在 Android 系统安装器取消，目标仍未安装。第二次交给 `com.google.android.packageinstaller` 完成首次安装，同任务回执确认系统 APK 与签名产物摘要一致。将设备 APK 拉回，独立核对签名、16 KiB 对齐、广告资源值为 `false` 及 DEX 与原版字节一致。
- 原版冷启动仍显示正文及横幅，从同一任务打开的共存包显示正文且无横幅。原版已安装 APK 的摘要保持不变。保存该次观察后，启动和效果都显示「人工确认通过」，对应 Recipe 草稿显示 `manualObservation=EFFECT_PASSED` 和 `adGoneVerified=true`。
- 通过 Android 系统保存选择器导出任务 JSON 和组合 ZIP，宿主分别复核导出摘要。JSON 包含四个构建阶段、取消与安装两条回执及成功安装后的 `EFFECT_PASSED`。ZIP 仅含 `SKILL.md` 和 `recipes/owned-fixture-ad-off.json`，Recipe 记录 `testedDevices=1` 且不含任务 ID。JSON SHA-256 为 `b21c38ef7c375fc57793789560ea58b853013a18d37a06a413a226d43b684fc3`，ZIP SHA-256 为 `34241c7091a7a63fc457f59e6871fd38480ebdaec9995861963de0ad7a1dc71d`。AppForge 最后回到受限模式。
- ADB 用于模拟器准备、界面操作和取证。OPPO 的同候选真机复验和 PRD 无调试验收仍待进行。

### 无默认网络的首启回归

- 锁定的浏览器客户端从 `navigator.onLine` 决定是否启动连接。隔离试运行只需要本机回环，因此在试运行的 HTTP 回环文档允许客户端发起连接。仍须通过真实 `remote.mux` 的就绪消息、隔离目录身份和回执核对。试运行页之外沿用原网络状态。
- `AppForge-Standard-OfflineTrial-QA.apk` 的宿主与设备 SHA-256 均为 `4ca36ef7cb5f5c21adb08094fd9ed38fca40f3a611f2cd84a642622d2abcb1aa`。包内试运行脚本和受管描述符与源码一致。离线构建、fatal Lint、24 项 AppForge JVM 测试、签名和 16 KiB 对齐均通过。单独执行试运行脚本的七个浏览器模拟用例均通过，旧脚本在新增的断网回环用例中失败。
- 在全新的 Android 15/API 35 arm64 模拟器上，关闭 Wi-Fi 和蜂窝数据后首次安装该候选。Android 拒绝 `run-as`。从默认受限模式显式开启完全访问并安装包内环境，隔离试运行通过，随后进入完全访问主界面。部署期间持续记录 `Active default network: none`。证据在本地 `build/appforge/offline-trial/`。
- DSH 就绪后继续断网执行任务 `b2550129-e6bf-4900-967a-839476de11c0`，从应用列表选入原版，审批、构建和签名。系统安装器取消后目标仍未安装，重新打开后首次安装成功。签名产物和系统安装 APK 的 SHA-256 均为 `24ee285c07d4e9ae4e2ac4759c5a60b2a6d5aa3ef01ac0a853df50e8b697a773`。拉回安装包再次核对签名、对齐、资源值及 DEX。原版摘要不变，仍显示正文和横幅；共存版保留正文且无横幅，结果页显示两项人工确认通过。
- 通过系统选择器导出并复核同一任务的 JSON 和组合 ZIP。JSON 保留四个构建阶段、取消与安装回执以及 `EFFECT_PASSED`，SHA-256 为 `81f1b568f5b665f0a8006bb7756002cd5f8cfb7b47c0ff8e4900161bb231c5ca`。Recipe 保留效果结论及单台测试计数，组合 ZIP 摘要与联网对照相同。ADB 用于模拟器操作和取证，修复候选待 OPPO 真机复验。

### Skill 日志和已安装 Split 回归

- 旧候选曾在公开 Skill 的 RTF 文档负向用例中显示 `SKILL_FRONTMATTER`，但原生操作日志的导出只纳入 `SKILL_ZIP_`、`SKILL_REGISTRY_` 和 `SKILL_GITHUB_` 等前缀，漏掉独立的文档校验码。将文档校验固定错误码和 `SKILL_BUSY` 纳入相同的脱敏导出与清理规则，仍仅导出时间和错误码。JVM 负控确认未知 `SKILL_OTHER` 留在原日志且不进入导出。
- `AppForge-Standard-SkillLog-QA.apk` 通过离线构建、fatal Lint、24 项定向 JVM 测试、签名和 16 KiB 对齐。Android 15 模拟器同签名覆盖后，设备及宿主 SHA-256 均为 `b6b33c9d18b07abbe798da883b2f734c2bdafb80985fd658fd78a7620b99e548`，Android 拒绝 `run-as`。旧版导出的七条记录均在新版导出中保留。新版补回历史 `SKILL_FRONTMATTER`，该条只有 `localTime` 和 `code`。两份 JSON 经系统选择器保存并通过摘要读回核对，证据保存在本地 `build/appforge/registry-lifecycle/`。
- 在该模拟器准备自有 `cn.appforge.sprint1.splitfixture`。系统报告一个 base APK 和两个 Split，AppForge 已安装应用列表显示 `Split (2)`。点选后提示单 APK 流程不支持，三个系统安装路径保持一致。自有广告原版 APK 的 SHA-256 在候选覆盖前后保持不变。

### 系统安装回调中断回归

- `AppForge-Standard-SkillLog-QA.apk` 在 Android 15 arm64 模拟器从应用列表选择自有广告原版，创建并审批新任务 `ccd8292e-6017-4c72-851d-93f85812ac04`。签名共存包 SHA-256 为 `31ac5e83f3bd9f71dd6bdf9aa651491e62ac1811f714a7bb0cdd57446e4a2d78`。两次都从 AppForge 打开同一系统安装器，在系统确认界面终止 AppForge，确认其进程退出。
- 首次关闭系统安装器，冷启动 AppForge 后从受限模式打开原任务，回执仍待确认。主动核对显示无法确认。原有共存 APK 的摘要、首次安装时间和最后更新时间均保持原值。
- 第二次在 AppForge 进程已退出时，于仍在前台的 Android 安装器确认同签名更新。系统 APK 摘要匹配新产物且最后更新时间推进。冷启动 AppForge 后，原任务仍待确认；主动核对后显示「已从系统核对，安装包摘要一致」。两次核对均未重开安装器。自有广告原版摘要保持不变。
- 同一任务经系统选择器导出的脱敏 JSON，SHA-256 为 `7cad1fa8c2135462edebac13dcba9d424d0ed15598f19b52d0c5b98ca35d2faa`。回执依次为 `UNCONFIRMED` 和 `INSTALLED`，均无系统回调码。系统更新未改变共存包的首次安装时间。候选为非调试包，本次通过用户界面和导出核对回执。证据在本地 `build/appforge/installer-reconcile/`。

## Android 11 WebView 91 冷启动

- 使用 Android 11/API 30 arm64 Google APIs 模拟器，系统 WebView 为 `91.0.4472.114`，可见内存约 5.8 GiB，启动前可用空间约 11 GiB。安装非调试候选 `AppForge-Standard-TaskLogSignature-QA.apk`，设备 APK SHA-256 与宿主均为 `80a846324388f11ce4d426bf2e07b278f48c1dcab39388aa62ff5d740c18d622`。关闭模拟器 Wi-Fi 和移动数据后，全程采样均无默认网络。
- 从默认受限模式显式启用完全访问并安装内置环境。Ubuntu 和 Node 解包后，WebView 在前端入口 `index-CN7NIWNw.js` 报 `Uncaught SyntaxError: Unexpected token '{'`，界面最终返回 `TRIAL_TIMEOUT:RENDERING`。这次未到达应用选择或签名阶段。原始冷启动记录、脱敏的浏览器错误和超时截图位于本地 `build/appforge/android11-e01/`。
- 将锁定入口的两个类静态初始化块改写为等价的静态私有字段初始化。首次修复候选（SHA-256 `c7977bdd7b744c7b5dfe918c88ee24997e8ecbf47652e0e9d066a1480db5d906`）通过脚本解析，WebView 进入 Harness 插件加载后因缺少 `Object.hasOwn` 报 `TRIAL_RENDERER_FAILED`。随后在原有离线兼容脚本中通过已锁定的 core-js 补齐该接口。保留两轮失败证据。
- 加入 `Object.hasOwn` 的候选（SHA-256 `7dae4b25790963edbdb03fc30fa02bbaed3950c1e032a227fa7e60c972137529`）继续进入会话视图初始化，复现 `next.at is not a function`。采集浏览器错误和渲染等待现场后结束该轮模拟器。兼容入口随后补齐会话和设置代码实际使用的数组 `at`、`findLast`、`toSorted` 及 `structuredClone`，未替换系统 WebView。
- 第三个候选（SHA-256 `ab352d7b9649f4a59eab2d4dce222a68bb6b74e6ef3a245e1c3c53650bfa3027`）在引导页遭遇模拟器系统 watchdog 重启，确认已安装 APK 摘要后继续。WebView 发出「网页已就绪」，但回环连接持续重试，浏览器日志同时记录 `signal?.throwIfAborted is not a function`。在现有取消兼容逻辑中补齐该方法及首次取消原因，保留已有原生实现。
- 第四个候选（SHA-256 `5ce83f62c74d12baf1a4cb130f313815a384cf3fd27d83fff1fc283262f01d38`）在新建的同配置模拟器断网完成内置环境首次安装。WebView 91 通过渲染和回环握手，主界面显示「DSH is ready to open」及 `READY`。随后从已安装应用列表选择自有原版，分析入口在 `AppForgeHarnessHistory.write` 调用 Android API 34 才提供的 `Stream.toList()`，Android 11 返回 `NoSuchMethodError`。原版仍保留。统一更换 AppForge 的五处调用，公开列表维持只读语义。
- 第五个候选已保存任务阶段并运行 Harness，读取结果时又触发 API 33 才提供的 `String.lines()`。在 AppForge 任务、Skill 和监督入口换用 API 30 已提供的方法，保留原来的换行、Unicode 空白、只读返回值和流复制语义。
- `AppForge-Standard-Android11CompatV6-QA.apk` 通过构建、Lint Vital、60 项定向 JVM 测试、签名及 16 KiB 对齐。兼容脚本的 13 项测试和实际新版 Chromium Tooltip 回归通过。非调试 APK 与模拟器安装摘要均为 `8ef52c65e0ae838ff742d3fb532c26fb85acd70ee1fd71ecc8e61e99fc878f90`。此包为 556,362,256 字节，基线为 429,058,408 字节。正式运行时变化后，APK 单独携带锁定的旧应急归档。
- 第六个候选以同签名覆盖复用第四个候选已通过试运行的运行时，两者的运行时身份一致。Android 11 上从默认受限模式重新授权并启动 DSH，从应用列表选择原版，批准任务 `32203162-74d5-4ac4-81e6-f1a2c5db615f` 后完成改造和签名。系统来源授权后回到受限模式，重新显式进入完全访问并重开同一任务。首次取消后目标未安装，第二次通过 `com.google.android.packageinstaller` 首次安装，系统 APK 和签名产物的 SHA-256 均为 `8132aca8c4031c4e02a17ae8f1a0f8a96d54b1c5a7f671ca0d8e695c7d10bab7`。
- 原版冷启动显示正文和广告横幅，共存版冷启动保留正文并隐藏横幅，结果页记录两项人工确认通过。独立复核安装 APK 的签名、对齐和广告资源值，确认广告资源为 `false`，DEX 与原版一致。原版 APK 摘要保持原值。首启、选包和安装各阶段的采样均无默认网络，ADB 用于模拟器操作与取证。证据位于本地 `build/appforge/android11-e01/compat-v6/`。
- 退出到受限模式，通过 Android 文件选择器导出同一任务的 JSON 并读回校验。报告包含 `CANCELLED`、`INSTALLED` 和 `EFFECT_PASSED`，报告中的签名证书及 APK 摘要与系统安装 APK 独立校验一致。报告 SHA-256 为 `3cb59c58fca57ac59343e254f2872626744c647f40dc67c2c8e7176556084bab`。
- 两份正式运行时归档均为 15,645 个条目，逐条比较文件摘要、类型、权限位和链接目标，仅前端入口字节有变化。独立应急归档的锁和原始字节保持一致。macOS 用 npm 锁文件重建 Linux arm64 输入时，离线缓存漏装 12 个可选依赖，联网补齐后移除临时安装树中的 `@emnapi/runtime` 与 `@img/sharp-wasm32`，再生成同成员归档。

## 公开下载核验候选的 OPPO 预检

- 在 OPPO `3bf35552` 通过 ADB 同签名覆盖 `AppForge-Standard-PublicArchive-QA.apk`。设备和宿主 APK SHA-256 均为 `300ec68ba10c8e4a101725c237ca53db768336aaabab5f516091e5c091e06cb8`。原版 `cn.appforge.sprint1.adfixture` 覆盖前后均为 `1f99c78a2ba3d627e41b17f484c00f9efd3f3646d9e930ebfac8fea5795d2dae`。新共存目标在覆盖前未安装。
- Android 拒绝从 ADB 直接启动非导出的工作台。随后从公开启动入口冷启动，新候选进入默认受限模式。点「已安装应用」显示「没有可见的其他应用」，权限设置显示 AppForge 的「读取应用列表」为「不允许」，安装来源 AppOp 为 `default`。设备停在「读取应用列表权限」页，等待用户授权。证据位于本地 `build/appforge/public-archive-verification/oppo-e01-preflight/`。

## Split 快照候选的 OPPO 预检

- 在 OPPO `3bf35552` 同签名覆盖 `AppForge-Standard-SplitSnapshot-QA.apk`，设备与宿主 SHA-256 均为 `b7161698248c2eab98e11ad1f59372291ee3fc397b3de2a55fbf5f4b1931e6bb`。系统拒绝 `run-as`，公开启动入口冷启动进入默认受限模式。
- 自有广告原版和旧共存版的已安装 APK 摘要在覆盖前后均一致。E01 使用的新目标 `cn.appforge.sprint1.adpatched.standard` 尚未安装。设备没有默认网络，系统仍未授予 AppForge 读取应用列表和请求安装的权限。当前停在「读取应用列表权限」供用户确认。证据位于本地 `build/appforge/split-snapshot/oppo-e01-preflight/`。

### OPPO E01 从应用列表到签名

- ColorOS 的 AppForge 应用列表权限已选「允许」。保持同一非调试候选 `b7161698248c2eab98e11ad1f59372291ee3fc397b3de2a55fbf5f4b1931e6bb`，完成包内运行时维护并启动 DSH。通过「工作台 → 应用 → Harness APK 改造」从已安装列表选中 `cn.appforge.sprint1.adfixture`。
- 任务 `c75f899b-e212-4bf7-bbcc-b339a2b5ce61` 的输入摘要为 `1f99c78a2ba3d627e41b17f484c00f9efd3f3646d9e930ebfac8fea5795d2dae`。审核 `fixture_ad_enabled: true → false` 和新共存包名后，批准计划 `75578b6c26747f5ef1dd5a2425adfde1f01648c3c5bffda913ff49cdc30fae88`。任务到达 `READY_TO_INSTALL`，AppForge 报告构建和签名校验通过。签名产物 SHA-256 为 `a81af61cf00aa2288d6bc3b5572fb34fbdd16fba5934202c4b73ea14fc891cb3`。
- 原版和旧共存版 APK 摘要保持不变，新目标尚未安装。安装回执显示「尚无安装回执」，打开系统安装器时要求授予安装来源权限。手机已停在 AppForge 的「安装未知应用」页，等待用户开启。此前步骤由 ADB 驱动。证据位于本地 `build/appforge/split-snapshot/oppo-e01/`。
- 从同一任务选择「仅保存 APK」，通过系统文件选择器保存并读回。导出文件 SHA-256 与签名产物一致。宿主独立核对了共存包名、v2 签名、与原版不同的证书及 16 KiB 对齐。夹具原版的 `fixture_ad_enabled` 为 `true`，导出包为 `false`，两者的 `classes.dex` 摘要一致。新目标仍未安装，任务仍无安装回执。完成核对后返回 AppForge 的系统安装来源页。

### OPPO E01 系统安装取消

- 2026-11-10 复查 AppForge 的安装来源已授权，保留同一候选、任务 `c75f899b-e212-4bf7-bbcc-b339a2b5ce61` 与签名产物 `a81af61cf00aa2288d6bc3b5572fb34fbdd16fba5934202c4b73ea14fc891cb3`。从任务打开 ColorOS 系统安装器，在「安装信息收集提醒」选择「取消安装」。AppForge 显示「已取消安装」，目标包仍不存在，原版与旧共存版摘要分别与安装前及既有证据一致。
- 再次打开同一产物，停在 ColorOS 的「安装信息收集提醒」，由用户处理隐私确认。首次安装、双包效果和安装成功回执待完成。ADB 仅用于 UI 操作及取证。脱敏证据位于本地 `build/appforge/split-snapshot/oppo-e01/device-install/`。

### OPPO E01 同一产物首次安装

- 2026-11-10 17:55:02，OPPO 的 Package Manager 记录 `com.android.packageinstaller` 首次安装 `cn.appforge.sprint1.adpatched.standard`，版本码为 1，首次安装时间与最后更新时间一致。系统 APK SHA-256 为 `a81af61cf00aa2288d6bc3b5572fb34fbdd16fba5934202c4b73ea14fc891cb3`，与任务 `c75f899b-e212-4bf7-bbcc-b339a2b5ce61` 的签名产物一致。AppForge 候选、广告原版和旧共存版的 APK 摘要均与安装前一致。
- 随后回到同一任务，AppForge 显示「已安装，摘要一致」，同时保留此前取消回执。从结果页打开共存版时，ColorOS 显示了额外的跨应用启动确认，之后目标 `FixtureActivity` 正常显示。分别冷启动两版，均显示 `AppForge article`，只有原版显示 `Sponsored fixture banner`。保存观察后，同一回执显示「启动验证：人工确认通过」「目标效果：人工确认通过」。从任务历史重开回执后，两项验证结果仍显示通过。原版、旧共存版和新共存版的 APK 摘要与效果验证前一致。
- 通过系统文件选择器导出同一任务 JSON。AppForge 预览、App 读回和宿主计算的 SHA-256 均为 `2a455003c824be6098e1fee5c65deca2ecbdd3ed9eec7082deaba8f50b09524f`。报告包含 `ANALYZING → REVIEW → BUILDING → READY_TO_INSTALL`，审核摘要与批准计划一致。`CANCELLED` 和 `INSTALLED` 两条回执均对应原签名产物，安装成功记录的 `manualRuntimeCheck.result` 为 `EFFECT_PASSED`。同一候选的 Sprint 1 应用列表、审批、改造、签名、安装及效果链路通过。ADB 用于 UI 操作和取证，关闭调试后的正式 E01 另验。证据位于本地 `build/appforge/split-snapshot/oppo-e01/device-install/`。

## 后续验收

- 在 OPPO 的 AppForge 页面点「已安装应用 → 应用权限设置 → 权限管理 → 读取应用列表 → 允许」。返回 AppForge，确认应用列表出现自有广告夹具。ColorOS 若直接弹出「AppForge 需要读取应用列表」，可从弹窗授权。
- 在 OPPO 系统设置搜索「安装未知应用」，为 AppForge 开启「允许来自此来源的应用」。也可从 Harness 安装页点「打开系统安装器 → 打开系统设置」直达。每次实际安装仍由系统安装器单独确认。
- 在保留原版与旧共存版的前提下，使用新目标复跑 E01 的应用列表、审批、签名、系统安装和双包冷启动。补齐 PRD 的无调试环境证据。当前真机由 ADB 驱动界面及取证。
- 安装通过后，从同一任务打开改造包。分别观察原版和改造版的 `AppForge article`，对照 `Sponsored fixture banner` 是否只在原版出现。返回结果页点「记录人工验证」，选择实际观察并保存。从任务历史重开验证状态，并导出任务日志核对回执绑定。

### E01 无调试验收步骤

2026-11-17 验前已读取 OPPO `3bf35552`：Android 14 / API 34、arm64-v8a，系统为 user 构建且未发现 `su`。手机上仍是非调试候选 `b5ac1118ea878ae0b04cfff01c63a1760507296455c086321cc1fd21e719b1e1`。原版及三个共存包均保留。去广告共存版已存在，因此这轮走**同签名更新**；首次安装的证据单独保留在[本机历史记录](#oppo-e01-同一产物首次安装)。

1. 在 OPPO 上确认 AppForge 独立候选已安装，系统里有 `AppForge Ad Fixture` 原版。保留原版和共存版。若新共存目标已安装，保留该包及本地签名身份，记录这次验收将走同签名更新。按上面的步骤为 AppForge 授权读取应用列表和请求安装。正式跑验收时关闭 USB 调试及无线调试，使用手机界面操作。
2. 打开 AppForge，从受限页显式进入完全访问，在「启动」页等待「DSH 已就绪」。点「Agent 工具 → Harness APK 改造」，也可经「Agent 工具 → AppForge 工作台 → 应用」打开同一操作。从已安装应用列表选择 `cn.appforge.sprint1.adfixture`，点「分析广告夹具」。
3. 审核页确认 `fixture_ad_enabled: true → false`、原版包名以及新共存包名 `cn.appforge.sprint1.adpatched.standard`，记录任务 ID 和计划摘要，再点「批准 Harness 构建」。签名完成后记录签名产物摘要，点「安装去广告共存版 → 打开系统安装器」。已存在同签名共存版时，确认系统提示更新该共存版后再继续。若 AppForge 报告签名冲突或系统要求卸载，停止本次安装并记录提示。
4. 回到同一任务，确认回执显示「已安装，摘要一致」。从结果页打开改造包，按上面的正文和横幅标准对照原版。保存实际观察，从任务历史导出该任务的 JSON。保持调试关闭直至保存完成；可以截图记录调试开关、安装回执与双包画面，不需要手输任务 ID 或摘要。
5. 验收结束后才重新连接 ADB 取证。用新导出的 JSON 核对任务 ID 与验收时段，确认 `input.origin=installed`、审批摘要等于 `REVIEW` 阶段摘要，且 `READY_TO_INSTALL`、同一次 `INSTALLED` 回执和系统安装件的摘要一致。再核对该回执的 `EFFECT_PASSED`、共存包更新时间变化以及原版摘要未变。重新连接后的取证与调试关闭期间的人工操作分别记录。

### OPPO E01 无调试正式回归

- 2026-11-17，用户按上述步骤关闭 USB 和无线调试后，从应用列表手工完成分析、审批、改造、签名、系统安装和双包观察。用户确认原版有横幅、共存版没有。回报后宿主确认 OPPO 当时不在 ADB 列表；随后按用户要求重新打开 USB 调试取证，无线调试保持关闭。
- 任务 `cbeab817-9787-4345-abf2-665330ad6c19` 的分析、审批、构建与签名发生在北京时间 21:59:15–21:59:33。系统于 21:59:58 通过 `com.android.packageinstaller` 更新 `cn.appforge.sprint1.adpatched.standard`，首次安装时间未变。设备 APK 和 `INSTALLED` 回执均匹配任务签名产物 `fdd16bea6668ecab8ab26e6c46b5d126a9b8230cad8eb7c2d2ca30c20a2111dd`。原版仍为 `1f99c78a2ba3d627e41b17f484c00f9efd3f3646d9e930ebfac8fea5795d2dae`，其他两个共存包与候选摘要未变。
- 重连后走 App 自带的脱敏日志导出入口。预览与读回 JSON 的 SHA-256 均为 `18002729a344d1c22c1005e1ed0b3b9a3821e2d98a8e2e2b346428b6ba4bac18`，其中输入来自已安装列表、批准摘要匹配审核阶段，系统更新记录匹配签名产物。该份导出尚无已保存的人工观察字段，用户回报单独记录。宿主还检查了两份 APK 的签名、共存包 16 KiB 对齐、相同 DEX，以及广告资源 `true → false`。本轮证据位于 `build/appforge/oppo-e01-no-debug-20261117/`。
- 重连后独立冷启动两包，均显示 `AppForge article`，仅原版显示 `Sponsored fixture banner`。在同一安装回执保存这次观察后，UI 显示启动和效果均通过。再次导出的 JSON SHA-256 为 `4b19a549cc733b777cbb5cb030e3a50b21c486974dfa99df2f869f9ccda28e98`。两次导出逐字段对照，第二份只多出同一次安装的 `manualRuntimeCheck: EFFECT_PASSED`；安装决定、原件与审核记录未变。关闭调试期间的人工执行和重连后的记录分别留证。

### 当前分支的宿主预检

- 2026-11-17 按 `bcec5da` 构建 Standard AppForge，实际代码为 `0a847d0`。首轮离线配置缺少固定依赖 `org.jetbrains:annotations:23.0.0` 的缓存；允许解析原依赖后，构建和 Lint Vital 通过。25 个测试类的 109 项 AppForge、Skills 和原生权限定向 JVM 测试全部通过，零跳过。
- 宿主检查确认 APK 包名为 `dsh.android.client.appforge`，versionCode 190，minSdk 30，arm64-v8a，未声明调试。对齐后的未签名 APK 通过 SDK 16 KiB 对齐检查。构建、摘要和对齐产物位于 `build/appforge/mvp-head-preflight-20261117/`，未签名、未安装到 OPPO，不作为真机证据。
- 固定 GitHub 目录链接改动 `54ec4c8` 的独立候选 `AppForge-Standard-GitHubPinnedLink-QA.apk` 通过离线构建、Lint Vital 和 25 类共 111 项定向 JVM 测试，零失败、零跳过。APK 通过签名和 16 KiB 对齐检查，沿用 OPPO 候选的本机 QA 证书，SHA-256 为 `b6158d6210b2619476a8db56ac0efcfc9208f4592269a7216380be337976aa1c`。

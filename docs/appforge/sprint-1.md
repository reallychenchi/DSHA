# AppForge Sprint 1 执行计划

依据 [PRD v0.1](../../doc/DSHA_AI_App_Modifier_PRD_v0.1.md) 的 F01–F05 和 Sprint 1。目标是在 Android 上从可见应用清单选取自有示例应用，完成提取、分析、审批、改造、签名验证及系统确认安装。失败和取消时保留原应用和只读输入。

## 实施与验收

1. **应用清单与提取。** 原生入口读取 Android 可见应用，显示包名、版本和单包或 Split 标记。用户选择后，将单包复制到私有任务目录。记录版本、证书和 SHA-256，二次校验后提交 `EXTRACTED`。Split 组合显式识别，先阻止进入单包改造。验收使用已安装自有夹具，比较安装 APK 和私有副本的摘要，并验证复制失败不会留下可执行任务。
2. **任务与确定性改造。** 将任务元数据、批准计划和日志持久化，按 PRD 记录状态。封装固定工具链，先实现夹具的资源文字替换，审批只绑定用户看到的计划。所有修改在工作副本执行。验收包括成功、取消、计划不匹配和工具失败。
3. **签名与结果。** 使用本地改造签名身份，验证 APK、对齐、签名、版本及摘要后才进入 `READY_TO_INSTALL`。结果页展示签名冲突和数据风险。系统确认取消、拒绝和成功分别留回执，由独立测试包验收，用户原应用不被自动卸载。
4. **Harness 与首个 Skill。** 通过受管任务接口接入模型编排和 `apk-ad-removal`，工作区、工具和高风险动作继续由宿主校验。以自有广告夹具完成原版和改造版对照；资源替换夹具验证流水线，广告效果另用独立夹具验收。

**退出条件。** OPPO `3bf35552` 已用非调试候选从已安装应用列表选择自有广告原版，同一任务完成审批、Harness 改造、签名、系统安装和效果对照。取消时目标未安装，安装和效果验证后原版摘要保持一致。回执和脱敏任务日志可复核。PRD 第 11 节要求的关闭调试复测仍需单独完成。[真机证据](standard-candidate.md#oppo-e01-同一产物首次安装)

## 存放与边界

Android 实现放在 `app/src/main/java/com/deepseekharness/app/appforge/`。第一段使用应用私有的 `no_backup/appforge/tasks/<任务 ID>/`，内含 `input/base.apk` 和任务元数据。成功校验后才原子发布任务目录。测试夹具及脱敏结果分别沿用 `tools/appforge/`、`docs/appforge/`，设备回执及构建产物放在 Git 忽略的 `build/appforge/`。

## 续跑记录

- 2026-11-08，完成方案拆分。第一个里程碑从安装应用的只读单 APK 提取开始。后续增加任务数据库、审批和改造执行。
- 2026-11-08，首段实现应用清单、Split 检测、源 APK 双重摘要校验、只读副本和 `EXTRACTED` 元数据。初版在 OPPO 仅能枚举自身，系统权限页显示「读取应用列表」未允许。空清单现在可直接打开候选应用的系统权限设置，授权由用户决定。该厂商限制与已有 Android `QUERY_ALL_PACKAGES` 声明分别记录。
- 2026-11-08，首段候选 `AppForge-Sprint1-Extraction-v2.apk` 的 SHA-256 为 `138954c145e45d0566ae825801b45898d397e9cd1af9e34c317b440feb8d58df`。同签名、对齐与受管运行时身份校验通过，10 项定向 JVM 测试通过。
- Android 15 arm64 模拟器从系统应用清单选取 `cn.appforge.sprint0.closeout`，取消时没有创建任务，确认后提交 `EXTRACTED`。副本权限为 `0400`，副本与已安装 APK 的 SHA-256 一致，应用进程重启后复核副本摘要仍一致。
- OPPO PEUM00（Android 14）经用户允许「读取应用列表」后，以上流程在真机复验通过。安装 APK 和 8,593 字节的私有副本 SHA-256 均为 `77de674c025be4a1525f7d1ce560069412cfd7ad88960f35a3877d2a8e9ae198`，记录的证书摘要与独立 apksigner 核验一致，进程重启后副本仍可验证。无线 ADB 用于安装候选、操作 UI 和取证。回执位于本地 `build/appforge/sprint1-extraction-device/`。
- OPPO 补测已安装 Split 应用。系统报告 base APK 加两个拆分，应用清单显示 `Split (2)`。选择后提示单 APK 流程不支持，任务目录未变化。既有单 APK 副本复核摘要一致，文件权限仍为 `0400`。脱敏回执为 `build/appforge/sprint1-extraction-device/split-rejection.json`。
- 已完成首段。下一段接入任务数据库与状态迁移，从同一只读输入生成工作副本，并执行经过用户批准的资源文字替换。
- 2026-11-09，新增第二段。私有 SQLite 记录计划摘要、一次审核凭证、状态和历史事件，沿用已有 `EXTRACTED` 输入。补丁仅接受已核验自有夹具的 APK 摘要，替换资源表中的固定文字，输出未签名工作 APK 并停在 `PATCHED`。这一段使用原生 ZIP 与固定资源表操作，无需启动 Ubuntu。通用工具链、对齐和签名在下一段接入。
- 2026-11-09，`AppForge-Sprint1-ResourcePatch.apk` 已在指定 OPPO PEUM00（USB ADB `3bf35552`）同签名覆盖安装，设备摘要与构建摘要 `5396859e3036a60a7fed745af3377273ce8035c6d2e7ce258419506b1aa8ae3c` 一致。12 项定向测试通过。
- 同一现有任务先取消，SQLite 记录 `CANCELLED`，未创建工作目录。重新审核产生新凭证，批准后记录 `APPROVED → PATCHING → PATCHED`。冷启动重开任务，历史、产物和摘要保持一致。宿主 `aapt2` 独立确认 `string/fixture_message` 为 `AppForge fixture patched`，DEX 和 AndroidManifest 字节相同。只读输入与原已安装 APK 的 SHA-256 一致。工作产物按预期未签名。回执位于本地 `build/appforge/sprint1-patch-device/`。
- 已完成第二段。下一段接入 APK 对齐、独立本地签名及安装前校验，单独记录签名冲突和系统安装回执。
- 第三段复用锁定版本的 apksig，对齐并签署已批准的工作产物，签名密钥留在 Android Keystore。签名前为共存产物修改固定夹具的 Manifest 和资源包标识，保留批准后的文字和 DEX。签名后复核包名、版本、签名、对齐和工作产物载荷，通过才展示 `READY_TO_INSTALL`。签名目录原子发布，安装只通过系统确认处理独立包名。
- 指定 OPPO PEUM00（USB ADB `3bf35552`）已安装 `AppForge-Sprint1-Install.apk`，设备摘要为 `2a1fde97192a1f3d54b591c5da71a53d5c1867055322e8b13cf71415877a93f2`。13 项定向测试通过。App 端与宿主分别核验两份产物对齐和 v2 签名，两份都保留修改后的文字。同包名产物证书与原版不同，App 预检拦截，Android Package Manager 的隔离负向用例返回 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`，原版摘要一致。
- 先从系统「文件」完成取消及共存安装。候选应用的安装来源授权开启后，仅重置刚生成的无数据共存夹具，从 App 重新测试。系统取消后 App 收到 `INSTALL_RESULT_CANCELLED`，共存包仍未安装，一次性缓存已清空。
- 从 App 再次打开系统安装器并完成确认，系统显示「安装完成」，返回 App 显示「改造版已安装」，安装缓存已清空。共存版 `cn.appforge.sprint1.modified` 的安装摘要 `390fa557b22befe50352c131b5c34d40d2dc676b94af05a73b59daaf17e51686` 与签名产物一致，冷启动显示 `AppForge fixture patched`。原版 `cn.appforge.sprint0.closeout` 始终保留，摘要仍为 `77de674c025be4a1525f7d1ce560069412cfd7ad88960f35a3877d2a8e9ae198`，复核启动显示 `AppForge fixture rebuilt`。回执位于本地 `build/appforge/sprint1-install-device/`。
- 固定自有夹具的原生改造到安装链路已通过。后续接入通用工具链、Harness 任务编排及首个 `apk-ad-removal` Skill。

## Harness 与首个 Skill 真机验收

- 从 [自有广告夹具源码](../../tools/appforge/ad-fixture/) 构建原版。启动 DSHA 至「DSH 已就绪」后，从完全访问会话打开「Agent 工具 → Harness APK 改造」。这个入口选择已安装的固定夹具，将只读 APK 复制到独立工作区。AppForge 使用 Harness 文件系统 Skill Provider 加载 `apk-ad-removal`，经 ToolRuntime 调用 JADX、Apktool、aapt2。分析阶段只提供读工具，尝试派发构建工具会被拒绝。Android 展示计划和摘要，批准后才启用构建工具，按同一输入重新解包，由 Android Keystore 完成签名。
- 本地确定性配方将 `fixture_ad_enabled` 从 `true` 改为 `false`，以 `cn.appforge.sprint1.adpatched` 共存。Debug 测试候选需预先准备 Sprint 0 已验证的 Linux arm64 工具。候选 Ubuntu 的 `/root/.appforge-toolchain` 包含 Temurin JRE 17.0.21+9（`jre/`）、JADX 1.5.6（`lib/jadx.jar`）、Apktool 3.0.3（`lib/apktool.jar`）和 ReVanced aapt2 v1.1.0（`bin/aapt2`）。工具独立于 APK，由运行器校验锁定摘要。DSH 未运行时，App 提示先从「启动」页启动。这条路径使用固定配方，无需模型账号或网络。
- 2026-11-09，在 OPPO PEUM00（Android 14、USB ADB `3bf35552`）验证 `AppForge-Sprint1-Harness-v2.apk`。实际安装摘要 `1dfc65a041c4688e4a9ab5d7e8538bf997276a9250918832f7f5bdb633c4eb7a` 与构建产物一致。13 项定向 JVM 测试通过，既有 Harness 受限工具回归 14 次派发通过。
- 真机取消审批后记录 `CANCELLED`，无改造输出。新任务经原生界面批准后记录 `APPROVED`，重建、对齐、本地签名并进入 `READY_TO_INSTALL`。宿主独立检查包名、v2 签名、对齐和资源值，改造前后的 `classes.dex` 字节一致。
- 从 App 打开系统安装器，确认安装完成。共存版安装 APK 摘要 `efe11b51762a1df5d5fd40229fa80d3d8a2c787d15ba14bf18c351afd249ad77` 与签名产物一致。两版分别冷启动，都显示 `AppForge article`。原版仍显示 `Sponsored fixture banner`，共存版不再显示该横幅。原版 `cn.appforge.sprint1.adfixture` 保留，APK 摘要仍为 `1f99c78a2ba3d627e41b17f484c00f9efd3f3646d9e930ebfac8fea5795d2dae`。回执位于本地 `build/appforge/sprint1-harness-device/`。

## 同签名共存更新

- 2026-11-09，OPPO PEUM00（`3bf35552`）安装 `AppForge-Sprint1-CoexistUpdate.apk`，SHA-256 为 `56466b29b5cc4233b524749902231921545c8b196472f183bca1759fa6eebfe2`。13 项定向 JVM 测试通过。App 安装前重新核验签名产物和原版摘要。共存包名已存在时，只允许同签名、同版本交给系统安装器。
- 从应用列表选中原版，第一次取消审批，无改造输出。第二次批准后进入 `READY_TO_INSTALL`。宿主独立校验了对齐、v2 签名、目标包名、资源布尔值和 DEX 字节一致性。
- ColorOS 依次显示「已安装相同版本」「重新安装」「安装完成」。更新后的 APK SHA-256 为 `61e747a6117b2bbd6f5ac87cdf842136e2e7079dbcc23f6f316bc57d87290d60`，与该任务的签名产物一致。两版分别冷启动，文章均显示，横幅仅原版显示。原版摘要保持 `1f99c78a2ba3d627e41b17f484c00f9efd3f3646d9e930ebfac8fea5795d2dae`。两包首次安装时间保持一致。回执位于本地 `build/appforge/sprint1-coexist-update-device/`。
- 这轮是已有共存包的同版本更新。干净目标安装见上一候选的记录，同一候选的干净目标安装、资源失配和中断恢复仍待补齐。

## Harness 任务记录与中断恢复

执行弹窗跟随当前任务的宿主步骤，显示准备原包副本、Harness 分析、计划核验、审批核验、重建，以及对齐和签名。提示说明接下来会做什么，未显示预计用时。后台结果仍以任务记录为准。用户请求取消后，步骤刷新停止，弹窗显示停止或提交状态。

- Android 15 arm64 模拟器在无默认网络时安装非调试候选 `AppForge-Standard-HarnessProgress-QA.apk`，设备和宿主 SHA-256 均为 `4ec8e78f074667f0de5304152c138dc8f04d33d9c7a62668d74afe716d8b87cc`。首轮自动化等待内置运行环境更新时超时，随后继续观察同一更新，完成后启动 DSH 并从工作台选取自有广告夹具。实际观察到 Harness 分析和按批准计划重建两条进度，任务 `1942002e-9afa-4302-95de-a042f820535f` 达到 `READY_TO_INSTALL`，产物 SHA-256 为 `7b6db5dd922298563178f621e3a6a8aa76739837613364d67b898f76a2d2c034`。原版和已装共存版摘要不变。离线构建、Lint Vital、签名和 16 KiB 对齐通过，87 项定向 JVM 测试通过、6 项跳过。本地证据在 `build/appforge/harness-progress/`。
- 同一候选重开分析，点「取消运行」后收到「任务已取消」，再次核对原版和共存版摘要均不变。该轮进度回归止于签名及取消，安装和效果沿用独立 E01 验收记录。

- 「受限模式 → Harness 任务记录」读取新任务的本地阶段记录，显示输入摘要、Skill、时间、错误码与签名产物摘要。旧签名任务仍可从草稿入口打开。历史页仅显示引入阶段记录后的 Harness 任务。
- 分析和构建在实际执行前先落盘。进程终止后，打开历史页会将未结束的分析、待审批计划或构建标为 `INTERRUPTED`，原输入与审批页计划摘要继续保留。当前进程的审批仍可操作，已绑定计划摘要的取消决定保持为 `CANCELLED`。审批前中断只提供任务日志，不提供重建资料。重新执行需要从应用列表分析并重新批准。
- Android 15 arm64 离线模拟器使用非调试候选 `AppForge-Standard-ReviewRecovery-QA.apk`，宿主与设备 SHA-256 均为 `7224325f7506224147b68d268ff7d47a4ddeb1b8ceb421ee17ee63298f174d4e`。从应用列表对同一自有夹具依次创建三个独立任务。第一条经批准后正常签名，第二条从审批页明确取消，第三条到达审批页时终止 App 进程。冷启动回到受限模式，历史分别显示已签名、已取消、已中断。第三条任务 `5a29d77f-d1ed-4e46-809f-7806d5592b6d` 的导出阶段为 `ANALYZING → REVIEW → INTERRUPTED`，保留输入和计划摘要，无已批准计划、产物或安装尝试。导出 JSON 与预览一致，SHA-256 为 `bb7d96147da694f46bc2b81f487d97dc3d7acd47dc7c861bf0d80491e7520b9e`。原版和共存版 APK 摘要保持一致。99 项定向测试、构建、Lint Vital、签名及 16 KiB 对齐通过。证据在 `build/appforge/review-recovery/`。
- 初次 OPPO 构建的 JVM 测试通过，但原生文件系统拒绝 Android 私有目录的别名。修正使用系统私有根目录的真实路径，任务子目录仍逐级校验。首次失败回执保存在本地 `build/appforge/sprint1-harness-history/v1-error.txt`。
- OPPO `3bf35552` 同签名安装 `AppForge-Sprint1-HarnessHistory-v2.apk`，设备与候选 SHA-256 均为 `957c93f8827654dcf2b70cf681c12a5da35a471166602056ed1a355d7fa5ee8e`。53 项定向 JVM 测试通过。
- 从应用列表选中自有广告夹具并批准改造。观察到 `BUILDING` 后终止候选进程，保留原审批记录。冷启动打开受限模式中的任务记录，显示 `ANALYZING → REVIEW → BUILDING → INTERRUPTED`。未生成签名回执，输入快照与原版 APK 的 SHA-256 均保持原值。回执位于本地 `build/appforge/sprint1-harness-history/`。
- 从同一入口重新分析，生成新任务 ID。明确批准后完成构建和签名，阶段记录进入 `READY_TO_INSTALL`，产物摘要为 `e365365dccbd82f5f3018896c41d30132332d5803c3d29d292324250682d5103`。测试结束时设备回到受限模式。本轮仅验证构建终止及重新审批，运行中主动取消、断网、安装回执仍待验收。

## Harness 安装回执

- 已签名任务从结果页或任务历史进入安装回执页。完全访问下，由用户显式打开 Android 安装器，原版与签名产物仍在交接前复核。每次尝试分别保存，回执记录交接前和返回后的共存包摘要、系统结果码及时间。确认为安装成功要求实际安装包与该任务的签名产物摘要一致。
- 用户从受限模式查看历史回执。App 重建后接收已有请求的回调；缺少回调的尝试保留为待确认，禁止自动重放。取消与成功可在同一任务内分别查阅。已完成请求的临时 APK 与 URI 授权会回收。
- OPPO `3bf35552` 上，`AppForge-Sprint1-HarnessInstallReceipt-v2.apk` 安装摘要为 `4c4f3e865550d9e892ae6356b23285862c90096e67b67ff3084a3388daf7c7dc`。从已有签名任务打开系统安装器，先取消，再确认同版本更新。取消后共存 APK 摘要保持原值；确认后与该任务的签名产物 `e365365dccbd82f5f3018896c41d30132332d5803c3d29d292324250682d5103` 一致。ColorOS 两次均返回结果码 `0`。两个独立回执在冷启动后均可查看，对应临时 APK 已清理。两包分别冷启动，文章均可见，广告横幅仅原版可见。原版 APK 摘要保持不变。
- 最终候选 `AppForge-Sprint1-HarnessInstallReceipt-v3.apk` 在 OPPO 上的摘要为 `10cc118558c13f24677592c565a2ffa54bafd6d0a93041b9d4dab5729d70a374`。55 项定向 JVM 测试通过。重复安装同一份 APK，取消和确认后摘要均保持一致，系统仍都返回 `0`。取消时系统最后更新时间保持原值，确认后推进，回执据此分别记录为取消与安装成功。四次回执的临时 APK 均已清理，原版摘要仍一致，App 回到受限模式。证据位于本地 `build/appforge/sprint1-harness-install/`。本轮使用已签名任务和已有共存包，干净目标首次安装、安装器回调中断后的主动核对仍待补齐。

### F05 系统安装失败回执

- 系统安装器明确返回失败时，结果页分别显示 Activity 返回码、安装器提供的具体状态码及中英文原因。存储不足、签名不兼容等已识别状态有对应说明。安装器省略具体状态时，界面只显示可确认的信息。脱敏任务日志仅附加数值状态码。旧回执照常读取，取消、回调丢失及实际安装包摘要的判定规则保持原有语义。[Android 14 安装器实现](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android14-release/packages/PackageInstaller/src/com/android/packageinstaller/InstallFailed.java)
- 2026-11-10 离线构建 Standard AppForge 候选成功。定向 JVM 回归 53 项通过、6 项跳过，安装回执及任务日志的 11 项均通过，覆盖失败码保存与读回、缺少具体状态、取消及实际安装结果的区分，以及日志导出。构建与测试证据位于本地 `build/appforge/installer-status/`。ColorOS 实际返回的失败状态与界面展示仍待设备验证。OPPO 已签名的 E01 任务仍使用当前安装的候选。
- 2026-11-17，为 ColorOS 的**集合安装拒绝回执**准备了独立无代码夹具 `cn.appforge.sprint1.splitfailureqa`。基础包和 `alpha` 均已签名，targetSdk 22；宿主用当前 AppForge 实现按 API 34 核对了结构、签名及成员身份。Android 14 的最低安装目标版本为 23，因此该夹具用于观察系统拒绝及原包保全，不改变系统限制。归档 SHA-256 为 `eebd3cd3487f943767d2698c2355b724786d773e52c62dc0f695e929de6d0b3f`，见 `build/appforge/oppo-e05-system-rejection-preflight-20261117/`。尚未提交设备，集合回调也不代表单 APK 的 Activity 回调。[Android 14 最低安装目标版本](https://developer.android.com/about/versions/14/behavior-changes-all#minimum-target-api-level)

### F05 签名身份备份与恢复验证

- 现有签名别名 `appforge.sprint1.local-apk-signing` 由 Android Keystore 直接生成。系统私钥不可导出。可备份身份须在导入 Keystore 之前准备加密备份。既有签名别名继续服务历史包与更新。[Android Keystore](https://developer.android.com/privacy-and-security/keystore)
- 在独立 Android 15/API 35 arm64 模拟器，隔离探针读取加密 PKCS#12 自有夹具，使用 `KeyProtection` 导入，签出 v2 APK。删除探针导入别名后，将同一加密包中的身份重新导入并签出第二版。宿主复核两包的签名证书 SHA-256 相同，导入后 Keystore 私钥不可导出，探针另外生成的原生 Keystore 证书保持一致。
- Package Manager 拒绝了同包名、异签名的第二版，已安装版本及摘要保持原值。用重新导入身份签出的第二版覆盖第一版成功，UID 和首次安装时间一致。APK 安装由 ADB 驱动；覆盖实验使用独立测试包 `cn.appforge.signerfixture`。初次无代码夹具因缺少 `android:hasCode="false"` 被系统拒绝，修正声明后复跑。探针与临时密钥已清理，脱敏回执位于本地 `build/appforge/signer-portability/`。
- 产品入口位于「AppForge 工作台 → 我的 → 本地签名身份」。完全访问下，首次签名前可选择创建可备份身份或恢复 `.dshasigner`。创建使用 RSA 2048 和自签名证书，复用 PBKDF2-HMAC-SHA256 与 AES-256-GCM 加密实现。恢复校验归档类型、证书与私钥配对、已安装改造包证书，然后导入 Android Keystore。已存在的设备专用签名保持原证书。用户未选择可备份身份时，首次签名沿用原有设备专用签名流程。
- 加密备份先写入私有免备份目录。Keystore 导入中断时可从本机加密文件继续恢复，签名入口阻止自动生成新身份。用户通过系统文件选择器显式保存加密副本，保存前绑定摘要并读回核对。Skill、日志和发布归档不包含签名密钥。备份密码需要用户自行保管。
- Standard 离线构建通过，JVM 回归 60 项通过、6 项跳过。独立 Android 11/API 30 arm64 模拟器对同一非调试候选执行 AppForge 实际实现的仪器测试，覆盖创建、Android 内容提供者保存与读回、本机待恢复拦截签名、继续恢复、错误密码、外部恢复、同证书签名和保护设备专用证书。仪器测试通过，使用临时自有夹具和生成的身份，证据在本地 `build/appforge/portable-signer/`。签名设置页和系统文件选择器的交互、跨真机恢复仍待验收。
- 随后在同一 Android 11 arm64 模拟器及同一非调试候选上复跑实际签名界面。候选 SHA-256 为 `e8b2a974bd7e4a75ddedb0bd823b3e3042df17bc96d12227dd9cb566634f6a35`。打开并取消恢复选择器后身份仍为空。创建身份后，通过系统文件选择器保存加密备份，预览、设备文件和读回摘要一致。试验密码与加密测试文件未纳入取证。恢复选择器的正向交互和跨真机恢复仍待验收。
- 用界面生成的身份执行去广告任务 `3f0b5aaa-15b0-410a-b86a-78ed9bd13c4a`。从安装来源设置返回后进入受限模式，重新开启完全访问并从历史继续同一任务。系统安装器取消后共存包仍未安装，再次确认后安装成功。安装件 SHA-256 为 `96014e17a6f790efb0ae1e40647d4d0bdaeb014fe3527a9f7160dbdcd4d2e27e`，与签名产物一致，证书摘要与签名设置页一致。两版均能显示正文，仅原版显示广告横幅。原版摘要与 DEX 对照均通过，效果已写回该任务。ADB 用于模拟器操作与取证。
- 界面验收发现密码弹窗的独立窗口未设置防截图标志。已在弹窗显示前补齐，修复候选的 Standard 构建和 JVM 回归通过，修复候选的窗口状态仍待设备复验。[Android FLAG_SECURE](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#FLAG_SECURE)

### F05 双真机验收的独立输入（2026-11-19）

用户已授权在 OPPO `3bf35552` 和 Pad 5 `3aad7953` 创建、切换并清理本轮临时用户；设备独占时间仍待确认。只使用新用户与新包名，不替换主用户的签名或应用。只读查询时两台仅有用户 0，拟用新包名在各用户的含未安装记录清单中均未出现，实际安装前仍须复查。

`tools/appforge/build-reader-fixture.sh` 默认仍生成原 Reader 命名空间；可选参数只接受 `org.appforge.signerprobe.<name>`。`tools/appforge/prepare-signer-fixture.py --package org.appforge.signerprobe.r20261119a` 复用该构建，生成单独的原始 APK、两个文件的离线 Skill ZIP 及摘要证明，不调用 ADB、不读取 AppForge 密钥。构建原 APK 的临时测试私钥由原构建器删除，与将在手机上新建并备份的 AppForge 签名身份不是同一件事。每次重新构建会得到新的测试证书/输入摘要，真机轮必须冻结并使用同一份 APK 和 ZIP。

本轮冻结输入在本地 `build/appforge/signer-fixture.sjnm4qmw/`：

- 原包 `org.appforge.signerprobe.r20261119a`，版本 7，标签 AppForge Signer Fixture；APK SHA-256 `c0db8c8c98f91a37966822e48536979eb389892d00201ce2ff5b2936a816048b`，原证书 `1a40f7653f8e3dcab55999694a6c812c60481e5850699e49cc1ef5aaccd50951`。
- 共存目标 `org.appforge.signerprobe.r20261119a.appforge`。Recipe 仅将该命名空间的 `ReaderActivity.showSponsoredCard()Z` 从 true 改为 false，精确绑定原包、版本、原证书及 APK 摘要。验证字段明确是未做手机测试。
- `AppForge-Signer-Portability.zip` SHA-256 `d277f7599595b21700ee7b37c6a1512f5f634974856b9b7aedcb36a3dd896e82`；只有 `SKILL.md` 与 `recipes/appforge-signer-portability.json`，没有 APK、脚本、私钥或模型凭据。

默认与新命名空间的真实构建均通过，4 个非法参数在工具调用前被拒绝。原始 Reader 源文件与已冻结的 `e4d7c2f2…` APK 保持不变，两份新签名输入的 ZIP 对齐检查通过，自己的输出树未留下私钥文件。使用生产 `SkillZip.inspect`/`AppForgeRecipe.parse` 及实际 APK 验签、二进制 Manifest 读取，归档和精确匹配通过，错包名/版本/证书/摘要均拒绝。

另以锁定 Apktool 3.0.3/JADX 1.5.6、生产扫描器、Recipe 解析器和补丁器实际重建新夹具。重新解码/扫描只发现广告布尔方法变为 false，正文开关、文字和 assets 保留，共存 Manifest 仍指向源类。产物只保留为宿主未签名验证件，不用于手机安装。首次宿主适配器将 CLI 行尾换行计入审批摘要而被正确拒绝；按生产同样的规范字节去掉行尾后，在新目录重跑通过，未放宽审批校验。宿主使用本机 JDK/SDK AAPT2，不外推 Android arm64 工具、Keystore、系统安装或运行效果通过。完整证据在 `build/appforge/signer-portable-preflight-20261119/`。

真机执行顺序：

1. 确认独占并记录主用户的现有包、证书、UID、首次安装时间和当前用户列表；只操作本轮创建回执中的新用户 ID，不能把 0 或已有用户当测试用户。
2. 在 OPPO 新用户显式开启完全访问，再进入「我的 → 本地签名身份」确认身份为空并创建可备份身份。密码仅保存在测试进程内存和安全输入框，核对防截图窗口；如看到已有设备专用身份立即停止，不能删除旧身份。
3. 系统选择器保存加密备份并读回核对。只传输这份新测试身份的加密归档至 Pad 新用户；先以错误密码确认拒绝且身份仍空，再以正确密码恢复，核对两端证书相同及冷启动保持。
4. 两端导入、审核、显式启用同一 ZIP，实际 Harness 加载后为新源夹具单独审批、构建/签名。可返回默认受限执行；系统安装仍单独确认。核对两端产物证书与新可备份身份相同，原包保全，正文保留且仅原版有广告卡片。
5. 记录同任务的工具/签名、安装及人工效果，正常退出并切回原用户，只清理本轮新建用户。复查主用户原签名与应用状态；密码、加密签名归档和私钥不进入共享证据。

尚未创建/切换用户或安装本轮输入，上述真机步骤未验收。公开发布仍延期。准备中发现通用目标未进入恢复前冲突检查，软件修复已通过 68 项相关回归和相应构建检查。最新 QA `5ff2c301…` 尚未部署；只读目标检查与真实 Keystore/系统安装仍需真机分别验证。修复与回归单独记录在[执行计划](mvp-exec-plan.md#f05-通用共存包的恢复前兼容检查2026-11-19基线-a6b55ce9)。

## E01 同一候选的干净目标首次安装

- 2026-11-09，OPPO PEUM00（`3bf35552`，Android 14、arm64）使用上述 v3 候选。从受限模式进入 App，启动 DSHA，从已安装应用列表选中 `cn.appforge.sprint1.adfixture`。对任务 `d42e08d2-3a7a-4ff9-8700-0ba847711f93` 审批 `fixture_ad_enabled: true → false`。阶段记录依次为 `ANALYZING → REVIEW → BUILDING → READY_TO_INSTALL`，输入摘要与已安装原版一致。
- 签名产物包名为 `cn.appforge.sprint1.adpatched`，SHA-256 为 `e98e2f6fc9f1b441727a1db7736114dc468de3ed026f89e2ec23603fb8f177cf`。独立工具确认对齐、签名和包名，资源值从 `true` 变为 `false`，DEX 摘要一致。
- 为取得干净目标，仅备份和重置此前生成的共存夹具，先验证系统包清单及安装路径均无该包。第一次在系统安装器取消，目标仍未安装。第二次通过 ColorOS 首次安装确认，系统记录安装器为 `com.android.packageinstaller`，首次安装和最后更新时间均为本次，两个回执均记录交接前目标未安装。设备安装包的 SHA-256 与该任务签名产物一致。
- 两包分别冷启动，均显示 `AppForge article`，仅原版显示 `Sponsored fixture banner`。原版一直保留，前后 SHA-256 均为 `1f99c78a2ba3d627e41b17f484c00f9efd3f3646d9e930ebfac8fea5795d2dae`。App 回到受限模式，仍可从任务历史打开两条回执。ADB 用于夹具准备、操作 Android 界面和取证，产品使用普通应用 UID，由系统安装器执行安装。证据位于本地 `build/appforge/sprint1-e01/`。

## E04 资源失配

- 受管配方仅接受一个默认为 `true`、且无其他配置覆盖的目标布尔值。分析和构建均核对条件。失配时 Harness 返回固定阶段回执，Android 只接受完整非零退出中的单条匹配回执，分别显示分析停止或构建停止。其他命令失败保留既有错误处理。
- OPPO `3bf35552` 安装候选 `AppForge-Sprint1-ResourceMismatch.apk`，安装摘要为 `f8021ac18e8e54d9acf845f11ba61335a2719797cc9f17d847101b54de4e63fe`。59 项定向 JVM 测试通过，包含阶段匹配与重复回执拦截。直接启动 PRoot 的前置探针因缺少原生授权上下文被拒绝，失败记录保留。
- 通过 App 自带终端，在原生授权环境下调用候选包内的同一执行器。三份自有副本分别含默认值 `false`、缺少目标资源、夜间配置覆盖。分析均以退出码 `1` 和 `APPFORGE_HARNESS_RECIPE_MISMATCH analyze` 停止，工作区无计划或改造 APK。另以测试计划调用构建，默认值 `false` 的副本返回 `APPFORGE_HARNESS_RECIPE_MISMATCH build`，无改造 APK。各副本输入摘要不变。证据位于本地 `build/appforge/sprint1-e04/`。
- 负向副本只作为隔离工作区输入。用同一候选从应用列表重跑正常夹具，审批后达到 `READY_TO_INSTALL`。原版和已安装共存版摘要保持一致，App 回到受限模式，临时 UI 探针已移除。Android 阶段错误映射已有单元验证，负向任务界面仍待同入口验收。

## E05 安装器回调中断后的核对

- 冷启动可从受限模式打开原任务的待确认回执。用户关闭系统安装器后，选择「核对待确认安装」，再确认读取系统状态。系统 APK 摘要必须匹配该任务的签名产物，更新时间须在交接之后，且安装状态较交接前发生变化，才记录为已核对。其余情况保留为「安装结果无法确认」，无系统回调码。核对完成后清理该请求的临时 APK。发起新安装仍需显式操作。
- OPPO `3bf35552` 同签名安装 `AppForge-Sprint1-InstallRecovery.apk`，设备与候选 SHA-256 均为 `4ed744b6767dd61bdb501bca77fe4198bb62a884830a5f1ecc1d9d9ed6eda356`。60 项定向 JVM 测试通过。
- 对已签名任务 `eb487837-ab7f-43fd-a5a2-d7add561312b` 测试两次。首次在系统安装确认前终止候选，冷启动后原 `PENDING` 回执字节一致。主动核对得到 `UNCONFIRMED`，共存 APK 摘要和更新时间保持原值。第二次明确确认系统更新，在 ColorOS 已显示安装完成且 APK 摘要与产物一致后、系统回调前终止候选。冷启动后原 `PENDING` 回执仍未变化。主动核对得到 `INSTALLED`，显示从系统核对，未写入虚构的系统返回码。
- 两次均从受限模式执行核对，过程中没有重开安装器，对应临时 APK 均已清理。原版一直保留，摘要一致。设备回到受限模式。证据位于本地 `build/appforge/sprint1-install-recovery/`。

## E05 运行中主动取消

- Android 在分析和构建期间显示「取消运行」。请求绑定当前任务，只中断该任务正在等待的 PRoot 进程。Android 等待原有终止逻辑完成后写入 `CANCELLED`。进入签名和结果提交后，按钮提示正在收尾。重新改造需创建并审批新任务。
- OPPO `3bf35552` 同签名安装 `AppForge-Sprint1-RunningCancel.apk`，设备与候选 SHA-256 均为 `34b1c631a37bec1f896806b2bb2c13ba83314a1edcec8a230996df5aa73ec091`。62 项定向 JVM 测试通过。离线构建缺少既有依赖元数据，联网重试成功，未变更依赖版本。
- 从应用列表选择原版并批准任务 `d5b6e343-79f1-423a-b586-1bd1f6caadda`。界面显示「正在构建 APK」且本次 guest Node 进程仍在运行时点击取消。界面显示「任务已取消」后，进程清单已无该构建命令，任务无签名输出目录，记录为 `ANALYZING → REVIEW → BUILDING → CANCELLED`。
- 冷启动后受限模式仍可查看取消记录。输入副本、已安装原版和已有共存包摘要均与操作前一致。真机证据覆盖构建期间主动取消，分析阶段的取消入口复用同一机制。证据位于本地 `build/appforge/sprint1-running-cancel/`。

## E05 分析中断网与 F11 离线历史

- 2026-11-09，在 OPPO `3bf35552` 上验证 `AppForge-Sprint1-LocalApk-v2.apk`，设备 APK SHA-256 为 `7213a1991602c611cc9ead4b3e743178a384f8ed1cc07607afaee6819bbdad1b`。通过 ColorOS 的应用流量设置只禁用候选 App 的移动数据和 WLAN。测试探针以候选 UID `10332` 请求同一公开 HTTPS 端点，隔离前和恢复后均返回 HTTP 200，隔离期间返回 `UnknownHostException`。同一设备的 ADB shell 仍返回 HTTP 200。
- 冷启动断网候选，在受限模式打开 Harness 任务记录，能看到已有签名任务。显式开启完全访问后，本机 DSH 仍达到就绪。另起一次联网分析，观察到任务的 PRoot guest Node 进程后关闭候选的两个联网开关。切换前后观察到同一进程，设备记录时间位于该任务的 `ANALYZING` 和 `REVIEW` 之间。
- 任务 `b96c10dd-872f-478b-ac4b-65b8859ba4ab` 断网后继续展示计划。显式批准后达到 `READY_TO_INSTALL`，顺序为 `ANALYZING → REVIEW → BUILDING → READY_TO_INSTALL`。签名产物 SHA-256 为 `fe96bcf1b5989a01952b18917c8cfb48b9ee1c7b8d18a2095f0b61325457577f`，宿主独立通过 apksigner 和 zipalign 校验。输入快照与原版摘要一致，已安装原版和共存包前后摘要均一致。该任务停在签名阶段，退出后回到受限模式。
- 本次验证覆盖本地确定性配方。原联网设置已恢复，回执位于本地 `build/appforge/sprint1-offline/`。

## F04 重建阶段错误

- 审批后，Harness 先检查设备能否执行包内 AAPT2，再重新解包、重建并校验新 APK 的包身份与资源。这四处的失败分别报告稳定的错误码。APK 只有通过重建产物校验后才进入签名。失败记录可从任务历史和脱敏日志查询；此前已创建的任务继续使用其随任务保存的 runner。
- APK 重建失败时保留输入和既有审批记录。DeepSeek 任务可在用户先选定的次数内重新规划，适用范围见后文。
- 2026-11-10，Standard AppForge 离线构建通过。JVM 回归 56 项通过、6 项跳过。进程输出用例覆盖四类错误、未知及重复状态、错误阶段和成功退出。OPPO `3bf35552` 通过 ADB 临时运行了摘要与包内锁定输入相同的 arm64 `aapt2 version`，返回 2.19，临时副本已清理。该验证覆盖工具启动；App 内的新失败回调和界面仍待复验。证据位于本地 `build/appforge/harness-build-status/`。[AAPT2 文档](https://developer.android.com/tools/aapt2)
- 启动重建前，将已核验计划和批准回执写入任务目录。用户可从失败任务导出经过摘要和审批核验的改动摘要，与输入、失败阶段及错误码放在同一份脱敏 JSON。缺少批准回执的计划不作为已批准导出，失配显示 `APPFORGE_LOG_PLAN_UNVERIFIED`。安装仍要求签名完成和摘要匹配。Standard AppForge 离线构建通过，JVM 回归 57 项通过、6 项跳过，证据位于本地 `build/appforge/failed-build-approval/`。失败任务的系统文件选择器导出仍待真机复验。
- 对带有可复核审批的失败或中断夹具任务，在「任务记录 → 导出日志或重建资料 → 审核重建资料 ZIP」可导出 `original.apk` 和含批准改动摘要及失败原因的 `task-log.json`。界面展示输入与 ZIP 摘要，确认后进入系统文件选择器。写入前重算并比对获批 ZIP 摘要，写入后读回逐字节比对。导出的原始 APK 供授权环境重建。临时解包目录、改造产物与签名材料均不打包。普通 JSON 日志保持单独入口。
- 重建资料候选的 Standard 离线构建通过。JVM 回归 57 项通过、6 项跳过，任务日志 6 项全部通过，覆盖 ZIP 内容及重复生成的摘要一致、原始 APK 摘要失配和审批证据失配。构建和测试记录位于本地 `build/appforge/rebuild-export/`。真机系统文件选择器保存及读回仍待验证。
- 2026-11-10 在断网 Android 15 arm64 模拟器使用非调试候选 `46ec622674c414575cabfd2fa61c752f900db4e50ca7faa6da494072f7a982a2`。从已安装应用列表选中自有原版，任务 `f02ab20d-0104-4101-a2f0-24f42343648a` 进入计划审核。仅在隔离模拟器中占用临时 `rebuilt.apk` 输出路径，批准前恢复普通 ADB shell。原版、输入快照和计划字节保持原值。批准后 Apktool 返回 `APPFORGE_HARNESS_BUILD_REBUILD_FAILED`，任务记录 `ANALYZING → REVIEW → BUILDING → FAILED`，未生成签名包，目标未安装。
- 从受限模式经 Android 系统文件选择器保存 JSON 与重建 ZIP。计划摘要 `75578b6c26747f5ef1dd5a2425adfde1f01648c3c5bffda913ff49cdc30fae88` 与审核阶段及归档一致。预览、App 读回和宿主核对的 JSON 摘要均为 `9270471068073f5aeb0ee43034cf88dfab64bb2513539a40f7ff6929a8405d5a`，ZIP 摘要均为 `8d792f3c53658877f45553942d62355a08b5e0ec4eb5c94608d79295ce452521`。ZIP 仅含 `original.apk` 和 `task-log.json`，分别与原始输入和独立导出的脱敏 JSON 逐字节一致。证据位于本地 `build/appforge/post-approval-failure/`。

## F04 自有夹具名称替换

- 从「AppForge 工作台 → 应用 → 修改自有夹具名称」选择广告夹具。审核把 `AppForge Ad Fixture` 改为 `AppForge Renamed Fixture` 的固定计划，以及独立共存包名 `cn.appforge.sprint1.labelpatched`。任务沿用 Harness 的输入校验、审批、重建、签名、安装回执与脱敏日志。该计划在安装后核对应用名称、正文和广告横幅。Skill 草稿生成仍覆盖去广告任务。
- 宿主从自有夹具解包，用实际名称修改模块处理清单后重建。验证应用名和包名、广告开关仍为 `true`、DEX 与原版逐字节一致、原版摘要一致。使用临时 QA 证书的宿主 APK 通过 16 KiB 对齐和 v2 签名检查。证据在本地 `build/appforge/fixture-label/`。
- Standard AppForge 离线候选构建通过。JVM 回归 58 项通过、6 项跳过，覆盖改名与去广告的审批类型、共存包名和日志分离。
- 独立 Android 15/API 35 arm64 模拟器以非调试候选 `AppForge-Standard-Label-QA.apk` 从受限模式完成无默认网络首启。候选 APK 与安装件 SHA-256 均为 `a6bbe31d4f7819c2cf1a7acdfc4f6dcf9338a65a9defbe237b8d4b0b6fe456da`。从工作台应用列表选择自有原版，批准任务 `40450685-9f7d-444a-92e7-7aa41a2a3249` 的改名计划。签名产物摘要为 `6f1079a2774eeb1fdb44305e6ddc87ff8b9160eb47313e0bd5fe5017918864e3`。第一次从系统安装器取消，目标包未安装。第二次确认后，系统安装件、拉取件和任务签名产物摘要一致。宿主复核安装件的 v2 签名、对齐、标签、广告开关和 DEX。
- 系统启动器同时显示 `AppForge Ad Fixture` 和 `AppForge Renamed Fixture`。两版打开后都显示正文和广告横幅，原版 APK 摘要保持一致，同一任务的回执记录启动与效果通过。ADB 用于模拟器准备、界面操作及取证。截图、回执和摘要位于本地 `build/appforge/fixture-label/emulator-qa/`。OPPO 真机仍需复验。
- 2026-11-13，继续使用已授权 OPPO `3bf35552`，未卸载原版。系统安装器先显示 ColorOS 开发者身份风险确认，再要求设备解锁确认。完成两步系统确认后，`cn.appforge.sprint1.labelpatched` 成功登记，版本 `1.0`、versionCode `1`，并与原版 `cn.appforge.sprint1.adfixture` 共存。安装后的 `base.apk` SHA-256 为 `4520de8636ee850ba95f88057568f813f5e495696836c76fb11640acb9903465`，与该任务生成包一致；原版安装件仍为 `1f99c78a2ba3d627e41b17f484c00f9efd3f3646d9e930ebfac8fea5795d2dae`。
- 通过无线 ADB 启动共存包，实际前台为 `cn.appforge.sprint1.labelpatched/cn.appforge.sprint1.adfixture.FixtureActivity`。`uiautomator` 和截图均显示标题 `AppForge Renamed Fixture`，正文 `AppForge article` 仍存在，原版未被替换。此次补齐了 Sprint 1 F04 在 OPPO 上从系统安装确认到改造后文字显示的真机闭环。安装器风险确认和解锁确认是 ColorOS 系统交互，不能由 AppForge 自身回执替代。

## F03 自有夹具的模型规划

- 2026-11-18，OPPO `3bf35552` 在非调试候选 `449467358e89ce6e9215380d23bc1fbd6eed8509d2149185213d7e83c7b4c65a` 上使用用户授权配置的真实 DeepSeek 测试凭据。凭据经原生 Keystore 保存，未硬编码。需求为隐藏自有横幅并保持正文。原生审批显示计划来自 DeepSeek，任务 `7bdb4881-6013-417e-8587-16a206263d7f`，计划摘要 `26cbb4511879cf61d2f8176ddd5457cdd4a058c7dac60f86905239e4b03f62e0`。只修改广告开关及共存包名，余量 1 次未消耗。
- 经明确审批，Harness 重建、对齐、本地签名和校验成功。用户完成 ColorOS 系统设备身份确认后，已安装件与签名产物均为 `034b6c6b35e34edc1eda302f5ac01284a9529585d67d6c4f20fe935d261e9e0a`，证书 `4a46e26bead0f5c5d0801059b8f3f3d0ad97f73c0ed0a3cdb9392ea746227c7a` 与原本机改造身份一致。原版摘要仍为 `1f99c78a2ba3d627e41b17f484c00f9efd3f3646d9e930ebfac8fea5795d2dae`，两版 DEX 相同，改造包广告资源为 false。两包冷启动显示正文，横幅只在原版显示。同一安装回执 `e446e1ae-219c-4408-bda4-032f988cf288` 为 `INSTALLED`、效果 `EFFECT_PASSED`。通过系统文件选择器导出且读回的 JSON 摘要 `345bc111d10589b179f81d445059380695d436042da3fcecc1b0e6117c3813ca`，输入、审批、签名产物、安装件及效果归属一致。首次模型不完整和后续认证失败记录均保留；这轮是已有共存包更新，未卸载原版。证据在 `build/appforge/model-key-20261118/`。
- 首份 JSON 只记录四个聚合阶段，并省略原批准计划的 `planner`。随后补齐模型来源：仅在审批文件摘要和原审核事件一致、且来源为受支持的 DeepSeek 计划时导出 `planner: deepseek`；未知来源显示计划证据未核验，不透传任意值或模型原文。无该字段的旧本地计划保持原导出内容。任务日志、历史及草稿相关 18 项测试通过，Standard AppForge 构建、Vital Lint、签名和 16 KiB 对齐通过。
- 非调试日志候选 `d57a1e1c2207e6a8e735fbf91b17d21b3fcbfa2dc70a595c522a8ff4e5ebd1ad` 在正常受限状态同签名更新 OPPO，安装摘要一致且冷启动受限。重新从同一历史任务经系统选择器保存独立 JSON，新摘要 `d38e339a0681cb0b81b0f3dcc81fdd54919e6635a8c5b4e6da1ac526ed09c0b1` 与原生读回一致，独立比较只增加了已批准的 `planner: deepseek`，所有原有审批、安装和效果字段未变，原报告保留。未再次调用模型。PRD F03 的细分阶段持久化仍需补齐，不能把正向闭环扩写为全部任务记录要求已完成。

- AppForge 工作台的「用 DeepSeek 生成 APK 计划」入口从已安装列表选择自有广告夹具。原生界面在提交前说明发送范围，用户主动确认后才读取已配置的 DeepSeek API Key。Harness 先本地核对 APK、资源值和夹具代码，再发送需求、资源名、当前值和预期效果。模型会话只发送一次请求，无工具可用；APK、反编译文件和任务路径不进入模型请求。
- 模型回复只接受对 `fixture_ad_enabled` 的 `true → false` 结构化操作，或明确不支持。校验后的操作与本机 APK 摘要、源包、目标包和 Skill 绑定，计划带 `planner=deepseek`。原生审核绑定计划摘要，构建继续校验计划的精确内容。失败不推进到审批，原有离线预设保持独立。
- 宿主用当前锁定的 Harness 运行时和回环服务复验 11 项用例，包含既有监督模型工具的六项回归，以及模型计划正向、不支持、额外命令字段、错误资源、试图调用工具五项。测试核对请求内容、单次请求和工具为空。36 项 Android 定向 JVM 测试、Lint Vital、离线构建、签名和 16 KiB 对齐通过。真实 DeepSeek 服务和模型正向 Android 联测仍待授权与联网。无自动重新规划。
- 非调试候选 `AppForge-Standard-ModelPlan-QA.apk` 的宿主和 Android 15 arm64 模拟器安装摘要均为 `982b84bbd8062d6433e46bb4cc4a58dd7491bae8364e69eba2899188404f7796`。模拟器无默认网络，先打开数据范围提示并取消，再从同一入口选自有夹具、输入需求并确认。无密钥时界面提示检查配置，任务 `ddc78aa0-7127-4cd9-8de1-f63d05c4eaf8` 的历史为 `ANALYZING → FAILED`，错误码 `APPFORGE_MODEL_KEY_REQUIRED`。未进入审批，原版 APK 摘要保持一致。初次构建因新增共享启动入口触发运行时证明门禁，复用既有入口后通过。证据位于本地 `build/appforge/model-plan/`。
- 同一断网候选从原有「Harness APK 改造」入口选择同一夹具，生成离线确定性计划并取消。审核页显示 `fixture_ad_enabled: true → false`，取消后原版摘要仍一致。

### 计划校验失败后的限次重新规划

- 发送确认页允许为本次任务选择 0、1、2 次额外规划，默认 1 次。只有模型回复不符合受管计划格式时才重新请求，沿用同一次总超时。重新发送原需求与允许的资源事实，加固定格式说明。上一次的模型回复不进入新请求。
- 明确不支持、工具调用尝试、传输失败和用户取消均停止。规划适配器禁用额外传输重试。符合要求的计划仍由 Android 绑定原包摘要并单独审批。构建、签名和安装失败保持原有处理。
- 锁定 Harness 回环测试共 17 项通过。分别核对 0、1、2 次重规划上限、错误后恢复、耗尽、取消、HTTP 503 和非法上限。HTTP 503 只产生初始请求，取消后不重发，重规划请求不回传上一次的模型内容。36 项 AppForge 定向 JVM 测试通过。
- 最终非调试候选 `AppForge-Standard-ModelReplans-QA.apk` 通过离线构建、Lint Vital、签名和 16 KiB 对齐，安装与宿主摘要均为 `6830d99ddc136b7177ea395907d4fd1c0f44f9609db6a0a004b32464ef738e1c`。断网 Android 15 模拟器复验发送说明、默认 1 次、切换 0 和 2 次并取消。首版在 320×480 dp、1.3 倍字体时说明占满内容区，改为说明与输入同区滚动后，最终候选可滚动到输入框和上限、选 2 次并看到发送按钮。未发真实模型请求。证据位于本地 `build/appforge/model-replans/`。

### 构建失败后的限次重新规划

- 用户发送前选择 0、1 或 2 次重新规划。模型回复格式修正和受管 `APPFORGE_HARNESS_BUILD_REBUILD_FAILED` 共用这一个预算。环境不可用、产物校验失败、签名失败、传输失败和取消均按原错误结束。
- 重建失败后先保留失败任务，再比对重新提取的 APK 与此前输入摘要。匹配才向 DeepSeek 发起剩余预算内的新请求。请求仍限于原需求、已核验资源事实和固定重建错误码。任务 ID、APK、反编译文件和工具原始输出留在本机。
- 模型仍只能选择夹具支持的确定性操作，重新规划可能得到相同改动。新计划使用独立任务和审批摘要。需要再批准才运行重建。获批计划的脱敏导出核对上一任务的失败阶段、错误码和同一输入摘要。
- Standard 离线候选构建成功。JVM 回归 62 项通过、6 项跳过，覆盖共享预算和脱敏日志关联。当前锁定 Harness 回环测试 19 项全部通过，覆盖固定重建码请求、拒绝其他错误文本、预算消耗和取消。构建和 JVM 回执位于本地 `build/appforge/rebuild-replan/`。
- 2026-11-10 的 Android 回环前测发现，规划任务误用了需要单次监督身份的同意客户端。任务加载本地 Skill 时返回 `DSHA_NATIVE_CONSENT_UNAVAILABLE: SDK_UNAVAILABLE`，回环端点未收到请求。修复后，规划任务通过与本地分析一致的 proot 入口使用标准 Launcher 同意客户端，仅额外传入当前规划请求及本机模型凭据所需的环境值。监督命令仍绑定原来的独立单次同意客户端。重新生成运行时描述符，Standard 离线构建与 Lint Vital 通过，AppForge、Launcher 和描述符相关 JVM 测试 75 项通过、6 项跳过。前测和构建记录位于本地 `build/appforge/replan-current/`。
- 修复后在 Android 15 arm64 模拟器使用非调试回环候选，设备与宿主 SHA-256 均为 `47b8fd1d63d3b973038d14449426569fdbae43b67bc00080565a10e6d31089c8`。宿主逐个比对 APK 成员，只替换 Harness 模型地址。模拟器无默认网络，回环端点使用测试凭据。首次初始化出现无响应提示，选择等待并在初始化后冷启动 App 才继续。未验收真实 DeepSeek 服务和 OPPO 的同一修复候选。
- 从应用列表选择自有原版，首次计划剩余 1 次。批准任务 `52deeeef-9da3-4e9a-88e6-c0a5bae6be30` 后，临时输出路径故障触发重建失败。回环端点仅收到两次规划请求，均无工具，第二次包含固定失败码，未观察到 APK、私有路径或文件摘要。新任务 `d271ec9f-062b-406d-9355-c10516dda99b` 引用首次任务，剩余 0 次，停在新的审批页。再次明确批准后签名成功，产物 SHA-256 为 `3bfa4841eb99621b9f707abe67812be991646c1e15147a738802acc98bbbb77a`。宿主验证目标包名、签名、16 KiB 对齐、广告资源为 `false` 及 DEX 与原版一致。两个任务的输入均与原版摘要相同，首次任务无签名产物，新目标未安装。

## F11 模型不可达后的会话恢复

- 在同一 OPPO 和同一 `AppForge-Sprint1-LocalApk-v2.apk` 上，通过候选的简易终端启动包内 DSH Web。测试使用独立的 `HOME`、`DSH_HOME` 和空工作区，使用测试凭据，将 DeepSeek Messages 请求指向设备回环上的自有端点。通过 ADB 转发在桌面浏览器操作该 DSH Web 页面。设备 Chrome 切到前台时，候选回环服务出现超时，因此本轮让候选保持前台。
- 端点无监听时发送测试消息。页面保留用户输入和当前会话，显示「已重试模型请求（5/5）」「本轮运行失败 DeepSeek Messages transport failed」及错误码 `TRANSPORT`，输入框可继续使用。
- 启动回环端点后，在同一会话主动重发同一测试消息。模拟端点记录该次流式 `POST /v1/messages`，页面显示「已完成」和模拟回复，首轮失败仍在会话内。此用例覆盖真机 DSH 运行时及其 Web 前端的连接失败和重新发送。最终候选的内嵌 WebView 和真实远程模型服务仍需回归。
- 测试后停止两项回环服务、移除临时转发和自有 UI 探针。候选、已安装原版和共存包的 SHA-256 均与测试前一致。设备回到受限模式。脱敏回执位于本地 `build/appforge/sprint1-model-error/`。

## F02 已安装 Split APK 只读快照

- 从「已安装应用」选择 Split 应用后，可以确认将基础 APK 与拆分文件保存到本机私有任务目录。拆分名与源 APK 按 Android 提供的顺序对应。每个文件都独立核对大小和 SHA-256，复查安装身份后才一次性发布只读快照。任务记录保留基础 APK 的既有字段，并新增拆分名、私有相对路径、大小与摘要。[Android 拆分路径契约](https://developer.android.com/reference/android/content/pm/ApplicationInfo#splitSourceDirs)
- Harness 改造及该入口的系统安装只处理单 APK。独立的集合安装入口见下文。
- 非调试候选 `AppForge-Standard-SplitSnapshot-QA.apk` 的设备与宿主 SHA-256 均为 `b7161698248c2eab98e11ad1f59372291ee3fc397b3de2a55fbf5f4b1931e6bb`。35 项 AppForge 定向 JVM 测试、Lint Vital、离线构建、签名和 16 KiB 对齐通过。测试覆盖缺少拆分文件与安装身份变化时不发布半份快照。
- 在断网 Android 15 arm64 模拟器，从受限模式取消过一次只读提取，再确认生成任务 `f186635d-78a9-401e-ba70-25fca40bae62`。基础 APK、`alpha` 和 `beta` 三份副本均为 `0400`，文件大小和 SHA-256 与回执、已安装 APK 及宿主夹具一致。单 APK 提取回归得到原版摘要。私有文件核对只在模拟器副本使用临时 root ADB，操作界面和生成快照时使用普通应用身份。
- 模拟器完成包内运行时更新后，从「AppForge 工作台 → 应用 → Harness APK 改造」选择同一 Split，界面明确拒绝进入单 APK 流程。证据位于本地 `build/appforge/split-snapshot/`。OPPO 仍待应用列表和安装来源授权。

### 快照的原生库 ABI 记录

- 单 APK 提取、文件导入及已安装 Split 只读快照，在通过文件摘要校验后读取 APK 的 ZIP 目录，记录标准 `lib/<abi>/lib*.so` 路径中的 ABI 标识。集合保存去重后的总清单及各拆分清单。新快照未发现标准路径时保存空清单，旧快照缺少字段时，脱敏日志继续省略该字段。路径记录用于说明归档内容，实际库加载和设备兼容性仍需运行验证。[Android 原生库路径](https://developer.android.com/ndk/guides/abis#native-code-in-app-packages)
- 37 项定向 JVM 测试通过，覆盖单 APK、拆分集合的 ABI 合并与归属、非标准路径忽略、无库的空记录和脱敏日志。日志只接受合法 ABI 标识，拒绝路径字符串。
- 非调试候选 `AppForge-Standard-AbiMetadata-QA.apk` 通过离线构建、Lint Vital、签名与 16 KiB 对齐。宿主和 Android 15 arm64 模拟器安装摘要均为 `ecca3f67cb6190a062ef121a8a2aaa5f781f3610e46f49359ad02a49d5aea5f3`。在断网受限模式从已安装列表提取自有双 ABI 夹具和原广告夹具。分别读回 `["arm64-v8a","x86_64"]` 与 `[]`，前者与 `aapt2` 独立结果一致，两个快照摘要均与安装件一致，广告原版摘要不变。临时 root ADB 仅用于从模拟器副本读取私有回执。证据位于本地 `build/appforge/abi-metadata/`。

### 本地 APK 集合目录

- 从系统文件选择器导入时，依据归档目录区分独立 APK 和 APK 集合。集合显示 APK 条目数和是否发现 `toc.pb`。目录条目重复、存在越界路径或超出归档上限时直接拒绝。首版只读取目录，后来加入下方的成员身份预检。[Android APK set 说明](https://developer.android.com/tools/bundletool#generate_apks)
- 独立 APK 继续进入现有签名及清单校验，即使其中包含作为资源保存的 APK。已安装 Split 的只读快照入口继续按实际安装件提取。
- 2026-11-10，Standard AppForge 离线构建通过。JVM 回归 55 项通过、6 项跳过，APK 存储相关 8 项全部通过。用模拟系统文档读取验证了 APK 集合目录、原件保全和暂存清理，另覆盖独立 APK 的嵌套资源、越界路径和目录条目超限。构建日志及 XML 位于本地 `build/appforge/document-apk-set/`，新提示尚待真机文件选择器复验。

### APK 集合成员身份预检

- 本地导入对归档内已选组合逐个暂存并核对 CRC、二进制清单、Android 版本要求及 APK 签名。要求有唯一基础包和至少一个拆分包，各成员包名、版本、证书一致。校验 feature 依赖与配置包目标，拒绝缺失依赖和环。可从界面查包名、版本、拆分名和证书摘要。取消或结束后清理暂存，集合不进入单 APK 改造任务。
- `toc.pb` 仍只报告存在状态。预检不执行设备选片，遇到声明了当前不支持的拆分类型或多个基础包时直接报告。[Android 拆分依赖实现](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android14-release/core/java/android/content/pm/split/SplitDependencyLoader.java)
- 宿主使用实际自有签名 APK 验证 10 个集合，包含完整集合、feature 依赖和配置拆分正向样本，以及缺基础包、重复、未签名、异签名、缺依赖、SDK 不兼容和不支持的选片声明。原始夹具摘要一致，未残留成员暂存文件。Standard 候选离线构建通过，JVM 回归 65 项通过、6 项跳过。证据在本地 `build/appforge/apk-set-identity/`。真机文件选择器与集合提示待验。

### 已配好 APK 集合的系统安装

- 完全访问模式下，从 Harness 的「安装已配好的 APK 集合」进入系统文件选择器。App 显示包名、版本、拆分名、证书和归档摘要。授予安装来源权限并批准后，App 按获批归档摘要重新读取和验签，将全部成员写入同一个 Android 安装会话。用户另行打开系统安装器确认。[Android 安装会话](https://developer.android.com/reference/android/content/pm/PackageInstaller.Session) · [Android 用户确认参数](https://developer.android.com/reference/android/content/pm/PackageInstaller.SessionParams#setRequireUserAction(int))
- 该入口仅用于首次安装。写入前、提交前和打开系统安装器前均查询同包名应用。系统会话使用 Android 的全量安装模式。如果外部安装恰好与最后一次检查并发，应在系统更新提示中取消。会话按 Android 回执显示取消或失败，成功后核对已安装基础包和全部拆分包摘要。系统确认界面尚未打开且进程重启丢失确认入口时，可以结束待确认会话再重试。
- AppForge 操作日志记录集合提交、等待确认、主动结束、Android 回调和恢复核对结果。同一待确认回调重复到达时不重复写入事件。Android 成功回调记为系统报告，安装页另行比较设备上全部 APK 的摘要。导出只保留固定事件码和时间，不包含包名、会话标识、文件位置或成员摘要。
- Android 15 arm64 离线模拟器使用非调试候选 `AppForge-Standard-ApkSetOperationLog-QA.apk`，宿主和设备 SHA-256 均为 `d700fe306423cd23055038e702a9a1168f2485ec3129a15f38b5d490558668aa`。通过正常工作台选取自有集合，主动结束和系统取消后均无目标包。再次提交由系统安装器成功安装，状态码 0，宿主独立核对基础包与 `alpha`、`beta` 三个已安装 APK 的摘要均与归档一致。同包名再次提交被拦截，三份安装件和已有的广告原版、共存包均保持原摘要。
- 上述操作新增十条集合事件，日志预览与系统文件选择器保存的 JSON 内容一致，文件 SHA-256 为 `aeccc16b22b214afe2efb344cd7fdd0d0e3e706a5359250523cde4c7ac912740`。导出未包含测试包名、会话回调 URI、归档或成员摘要。定向 JVM 测试 97 项通过，候选通过离线构建、Lint Vital、签名与 16 KiB 对齐。证据在 `build/appforge/apk-set-operation-log/`。本次使用 Android 模拟器，OPPO 首次安装仍待确认。
- 2026-11-10 在 Android 15 arm64 模拟器验证自有 `cn.appforge.sprint1.splitfixture`，包含基础包和 `alpha`、`beta`。非调试测试候选的宿主及设备摘要均为 `46ec622674c414575cabfd2fa61c752f900db4e50ca7faa6da494072f7a982a2`。测试 runner 直接打开集合安装页，随后通过系统文件选择器预览、授予来源权限并批准。第一次在 Android 安装器取消，收到状态码 3，设备上无目标包。重新批准并安装后收到状态码 0，AppForge 与宿主独立校验的三个已安装 APK 摘要均与归档一致。再次提交同一包名收到 `APPFORGE_APKSET_TARGET_PRESENT`，安装件摘要保持一致。定向 JVM 回归 67 项通过、6 项跳过，Standard AppForge 离线构建与 Lint Vital 通过。运行记录位于本地 `build/appforge/apk-set-session/android35/`。
- Android 11/API 30 arm64 模拟器用同一构建的独立 QA 签名候选复验，宿主及设备 APK 摘要均为 `987835af9cb924ea32047cca724015a422ac443651e821c15288e2939e482c9d`。系统选择器中触控未选中测试文件，经 Tab 聚焦、Enter 选中后进入预览。系统设置授予安装来源权限后原测试进程退出，重新打开集合安装页并再次选择文件。随后通过 Android 安装器取消和首次安装，分别收到状态码 3 和 0，取消后无目标包，安装后三个 APK 摘要均与归档一致。再次提交同包名集合被拦截，安装件摘要不变。记录位于本地 `build/appforge/apk-set-session/android30/`。OPPO 的集合安装仍待复验。
- 在同一 Android 11 测试候选上补测确认前进程中断。提交后未打开系统安装器，强制停止 AppForge。Package Manager 仍记录同一活动会话，目标包仍不存在。重开集合安装页后，待确认回执仍在，系统安装按钮不可用，「结束待确认安装」仍可操作。确认结束后，系统活动会话消失，目标包仍不存在。重新选包并批准后，系统安装成功，基础包和两个拆分包的设备 SHA-256 与原归档一致。日志和系统会话记录位于同目录的 `recovery-*` 文件。

#### OPPO E02 集合安装

- 2026-11-10，OPPO `3bf35552` 上此前的 E01 候选早于集合安装功能。使用相同的本机 QA 证书覆盖 AppForge，首次安装时间不变，公开入口重开后进入默认受限模式。新的非调试候选设备和宿主 SHA-256 均为 `e9856a9811d9464d14063d83828b878747d8d56bf292246e9265e29c6d11a958`。
- 从正常工作台进入「应用 → 导入本地 APK → 安装已配好的 APK 集合」。在 Android 文件选择器选取自有 `AppForge-E02-owned-set.apks`，预览确认包名 `cn.appforge.sprint1.splitfixture`、版本码 1、`alpha` 和 `beta`。归档 SHA-256 为 `b25f672c63ffdba3d583dcf015b5fab1d0b81cd53dfd1b9e26f79c893d74ffbe`。提交后在 ColorOS 提醒页点「取消安装」，AppForge 收到状态码 3。系统查询确认目标仍不存在，原广告夹具和两个共存包的 APK 摘要均保持不变。本地证据位于 `build/appforge/split-snapshot/oppo-e02/`。
- 已更正两处提示，区分只读提取、单 APK 改造和独立的集合安装。文案修订候选设备和宿主 SHA-256 均为 `6f26a7481ba2138390d572688ab13942fba75c82017c98b90b6d65a7619d5c04`，同签名覆盖后 App UID 保持一致。启动 DSH 后从单 APK 改造的文件入口选择同一集合，OPPO 显示三个成员、`alpha` 和 `beta`，明确提示改造需要独立 APK，并指出集合安装入口。离线构建、Lint Vital、签名和 16 KiB 对齐通过。定向 JVM 测试 85 项通过、6 项跳过。
- 文案修订候选重开集合安装入口时保留状态码 3 的取消记录。已重新提交同一归档并停在 ColorOS 的「个人信息收集提醒」。请阅读提示后自行决定是否勾选「已知悉风险」，再选择「继续安装」。如果后续要求确认，核对目标为自有 Split 夹具，选择「安装」。预期返回 AppForge 后显示「已安装，基础包和拆分包摘要一致」及系统状态码 0。随后复验成员摘要、同包名拒绝和只读提取。
- 2026-11-10 20:52 复查，上述 ColorOS 页已退出，同一候选的集合安装页显示「安装已取消」和系统状态码 3。系统清单仍无自有 Split 目标包。重新读取原版和两个共存包的 APK，三个摘要均与该轮安装前基线一致。再次尝试可从当前集合安装页重新选择 `AppForge-E02-owned-set.apks`，然后审核、提交和打开系统安装器。取消状态只证明此次安装未完成。证据在 `build/appforge/apk-low-space/oppo-*`。
- 2026-11-17，OPPO 改用 USB ADB。非调试候选 `b6158d6210b2619476a8db56ac0efcfc9208f4592269a7216380be337976aa1c` 经「导入本地 APK → 安装已配好的 APK 集合」预览并提交相同自有归档。ColorOS 下载页搜索未返回该文件，从系统选择器「OPPO Find N → Download」直接选取成功。预览回显同一集合摘要和 `alpha, beta`。目标初始未安装；系统状态为待确认，安装器停在「信息收集风险」页。接下来核对系统成功回执、全部三份安装件摘要及只读提取。验前证据在 `build/appforge/oppo-e02-usb-20261117/`。
- 只读提取成功页现在按拆分名称列出每份经过校验的副本字节数及 SHA-256，并允许选中文字。单 APK 结果页及私有快照写入、校验、权限均保持原行为。验前用自有归档内各成员的 Manifest 绑定 `base`、`alpha`、`beta` 与长度、摘要，见 `build/appforge/oppo-e02-usb-20261117/members-by-manifest.json`。待安装完成后，依成员名比较归档、系统安装件和只读提取回执，不能用无序摘要集合替代逐成员核对。
- 非调试候选 `AppForge-Standard-SplitDigests-QA.apk` 的 SHA-256 为 `3425e4bb6136a4c46897886ccef72d150a0d24f29d6468ec5ceedc3a8a5634a6`，通过离线构建、Lint Vital、签名及 16 KiB 对齐，25 类 112 项定向 JVM 测试全部通过。构建证据在 `build/appforge/oppo-e02-split-digests-20261117/`。OPPO 仍保留原待确认会话，新候选未覆盖，回执页面待真机复验。
- 2026-11-18，用户回报已安装。USB 核查发现 `cn.appforge.sprint1.splitfixture` 仅安装基础包，基础包摘要与原归档一致，`splits=[base]`，缺少 `alpha` 和 `beta`。AppForge 收到状态码 3 并显示「未能核对设备上的完整安装结果」，未误报集合成功。原会话的系统历史显示三份写入通道、`mFinalStatus=-115`、`User rejected permissions` 和 `mSessionApplied=false`；基础包的首次安装时间是 09:07:06，来源为系统安装器。不能据此确认三成员集合曾完整安装，也不能判定拆分丢失的具体原因。广告原版与三个共存包摘要均未变。只读诊断在 `build/appforge/oppo-e02-result-20261118/`，不卸载已安装基础包。
- 为避免覆盖已安装测试包，另建 `cn.appforge.sprint1.splitfixture2` / versionCode 1 / base、alpha、beta。三份 Manifest 身份、签名与 API 34 下的生产预检均通过，新归档 SHA-256 为 `c031db675cdfb3bc5bb8302c29a577ef82dadae0d652bd9203a226fad53d3d61`。保留旧结果后正常退出完全访问，同签名安装上述 SplitDigests 候选。冷启动仍为受限，显式授权后从系统选择器重新导入新归档。新流程与预期成员摘要见 `build/appforge/oppo-e02-fresh-20261118/`。
- 新会话在用户按当前页面继续并返回后复现同一问题：`splitfixture2` 只有基础包，系统会话有三份写入通道，却以 `-115 / User rejected permissions` 结束，AppForge 回执为状态码 3 和完整结果无法核对。旧测试包、广告原版及三个共存包仍在，摘要未变。此次固定 ROM 为 `PEUM00_14.0.0.2701(CN01)`，应用详情安装组件版本 5.27.0 / 52703。两次结果均不计为 Split 安装成功。
- USB 日志确认系统的 `CONFIRM_INSTALL` 从 `InstallStart` 转发至 `HostCompatibleActivity` 和 `PackageParsingV2Activity`。仅针对该交接读取本机安装器 APK：服务中 `getFilePathFromSession` 返回 `resolvedBaseCodePath`，而 `installApp` 可用单一路径创建新的安装会话。这与实际基础包单独安装现象一致，但仅凭这几处反编译还不能证明完整分支选择。所查类的工具状态分别保留；`InstallCoordinator` 有一处反编译错误，不视为完整源码。未修改安装器或系统设置，不绕过系统确认。私有分析证据在 `build/appforge/oppo-installer-analysis-20261118/`。
- 在已授权的 Xiaomi Pad 5 / Android 13/API 33 上独立复验：全新候选和自有原版摘要与 OPPO 一致，包内环境初始维护和启动均经普通界面完成；用户单独授予安装来源权限。相同集合经系统选择器审核并提交三份成员后，MIUI 安装器取消原会话，目标未安装。日志明确返回 `blocked session install because sdk version too low`。只读反编译该机安装器的 `InstallStart` 确认，其 `CONFIRM_INSTALL` 路径在 `SDK_INT <= 34` 时直接结束会话。未改系统安装器、未关闭保护，未用 ADB 安装替代系统安装验收。结果保存在 `build/appforge/pad5-recipient-20261118/`。这是该机当前安装器版本的限制，不能泛化为 Android 13 全部设备不支持。

## F01 已安装应用搜索

- 已安装应用提取和 Harness 改造共用筛选入口，支持按应用名或包名做不区分大小写的子串搜索。清空查询恢复原有顺序，无匹配时显示独立提示。选中项来自当前筛选结果，Split 仍在进入提取或改造前拦截。
- 继续使用系统返回的可见应用清单。ColorOS 的「读取应用列表」权限由用户在系统界面授权。
- 非调试候选 `AppForge-Standard-AppSearch-QA.apk` 通过离线构建、32 项 AppForge 定向 JVM 测试、Lint Vital、签名和 16 KiB 对齐。设备与宿主 SHA-256 均为 `83ce36e21227baa0fab6f12dd380e3ab8bec7b10402f7248ce13fffe537b2be1`。
- 在断网 Android 15 arm64 模拟器，以约 480×853 dp 及 320×480 dp、1.3 倍字体复跑。两组均验证名称大小写、包名、无结果、清空、Split 拒绝，以及单 APK 提取回执与原版摘要一致。短屏通过键盘的搜索键收起键盘后查看结果。初版候选有一次启动超时，短屏布局也曾在键盘展开时压缩输入和列表，现场及最终复测均保存在本地 `build/appforge/installed-app-search/`。新候选的 OPPO E01 待系统授权。

## F11 脱敏任务日志导出

任务和操作日志的 JSON 审核页可以查看正文。正文来自同一份脱敏快照，长报告分页展示。返回时保留原摘要。系统保存前仍重新读取报告并校验摘要，写入后逐字节读回核对。

- Android 15 arm64 模拟器离线同签名覆盖 `AppForge-Standard-LogBodyReview-QA.apk`，设备和宿主 SHA-256 均为 `eb96b1b52ab06b435a303c1a3b3d092cc016b325a2f773834f9aae7ef72b8153`。从默认受限模式打开已签名任务 `1942002e-9afa-4302-95de-a042f820535f`，查看脱敏 JSON，返回审核后摘要不变。首次取消系统选择器，未创建文件。再次审核并保存后，宿主独立比较屏幕上的正文和导出文件逐字节一致，SHA-256 为 `9480f12d4d87a4dda9867d339b63df1ea4a86ef7f1718f72e32e50878ebfd17d`。其中包含四个阶段、获批资源改动、原包及签名产物摘要，无安装回执或私有路径。
- 同一候选在受限模式打开操作日志正文，使用系统返回键回到同一审核，五条操作记录的正文与审核摘要一致。原版和已装共存版摘要均不变。离线构建、Lint Vital、签名与 16 KiB 对齐通过。87 项定向 JVM 测试通过、6 项跳过。这两个 Android 样本均为单页。本地证据在 `build/appforge/log-body-review/`。
- 独立 Android 15 arm64 模拟器用同一候选和 480 条合成操作记录复验多页审核。默认受限模式可前后翻页，末页不显示下一页，返回审核后摘要不变。系统选择器导出的 32,194 字节与两页正文拼接结果逐字节一致，SHA-256 为 `289d659a6f990674ffc27914366dd40c5c14afe60108b46cde4c6330578071e4`。宿主核对 480 条记录的顺序与数量，验证前后均无默认网络。本地证据在 `build/appforge/log-multipage/`。
- 同一模拟器在 320×480 dp、1.3 倍字体下复现旧弹窗隐藏「查看 JSON 正文」。新候选 `AppForge-Standard-LogReviewLayout-QA.apk` 使用现有滚动卡片与固定页脚，设备和宿主 SHA-256 均为 `00ec04c54e6168fb7574c91e1be3a01372dc741b7b27cb3b30afa82a2df10087`。在原尺寸和字号下从受限模式重新翻页、返回并通过系统选择器导出，文件与两页正文及修复前的基线逐字节一致。离线构建、Lint Vital、签名和 16 KiB 对齐通过，87 项定向 JVM 测试通过、6 项跳过。
- 现有 `LayoutAuditInstrumentation style` 未包含日志审核。使用同一非调试候选在 320×480 dp、1.3 倍字体下直接复验中英文及日夜四种组合。四组均可打开正文、翻至末页、返回上一页与审核，确认导出和分页操作在屏内且按钮不重叠。中文测试工具首次未持久化语言偏好，改为同步保存后复跑，候选未变。失败截图、修复后截图、配置和边界坐标位于 `build/appforge/log-multipage/`。

- 「Harness 任务记录 → 导出任务日志」按允许字段重建 JSON。包含任务 ID、Skill 名、输入摘要、完整的已记录阶段和该任务的安装回执。阶段包含时间、错误码和可用摘要。导出不复制原始诊断、命令输出、缓存名称或私有路径。Android 系统文件选择器返回后重新生成报告，摘要仍与确认值一致才写入，随后读回校验。
- 已签名任务的 `approvedPlan` 记录配方、源包、目标包、资源值变化和审批摘要。只有归档计划同时匹配任务输入、Skill、审核阶段摘要及本机批准记录时才导出这些字段。无归档的历史任务省略此节。归档存在但不可读或失配时仅记录 `APPFORGE_LOG_PLAN_UNVERIFIED`，阶段与安装回执仍可导出。
- 33 项定向 JVM 测试、Lint Vital、离线构建、签名和 16 KiB 对齐通过。非调试候选 `AppForge-Standard-ApprovedPlanLog-QA.apk` 的安装与宿主摘要均为 `dc7579d438fc3a4e0523b5c3066e15dbe3e8749b0828f7844e9272206c58cba7`。在断网 Android 15 arm64 模拟器副本中，从受限模式通过系统文件选择器重新导出已有 Recipe 任务 `59a11021-3174-4724-b25b-98ddc477c14e`。报告 SHA-256 为 `0959a0dd97eae1c0d7b79c8efe06c1b5c239562964c213108524fd9ed029b5bb`。资源改动与此前 REVIEW 摘要及归档批准记录一致，原有阶段、安装和 `EFFECT_PASSED` 回执均保留，两份已安装夹具 APK 摘要不变。
- 首轮导出因按原始路径读取而将计划标为未核验。仅在模拟器副本中临时读取自有任务归档以定位差异，随后恢复普通 ADB shell。最终候选沿用任务存储的规范路径并复测通过。证据位于本地 `build/appforge/approved-plan-log/`。
- OPPO `3bf35552` 同签名安装 `AppForge-Sprint1-TaskLog.apk`，设备与候选 SHA-256 均为 `f9e16b8b8a4dc14b0724f3d43cc3e75d608dbc1174cda014163f160c9d8d799f`。64 项定向 JVM 测试通过，包括额外私密字段排除和错误安装回执绑定拒绝。
- 在受限模式打开失败任务 `72df769b-2031-4a71-b99d-1fe2e0efe4b9`。取消系统保存后未创建文件。再次确认后保存，报告保留两个阶段和失败码，SHA-256 为 `d860266b6cbfd07b899f54443b8dae63ff2dcb756d0184d8b0e349d3d796fd17`。
- 已签名任务 `d42e08d2-3a7a-4ff9-8700-0ba847711f93` 的报告包含四个阶段及取消、安装成功两条回执，SHA-256 为 `cb1cf5bf48ede6f5749a8263e040333b8369e6e1551b03ed7859f7759b2661e0`。两份文件均经 App 读回核对，宿主独立复核摘要与内部记录。证据位于本地 `build/appforge/sprint1-log-export/`。
- 任务阶段和安装回执同时用于产物与安装状态核对，继续保留。AppForge 当前操作诊断另有独立清理入口。
- 导出从与任务 ID、输入摘要匹配的快照补充 `input.packageName`、`versionCode`、`signerSha256` 和显式记录的 `origin`。旧快照缺少来源时省略该字段，路径和自由格式版本名不导出。`durationToNextMs` 记录相邻已保存事件的时钟间隔，包含审批等待。末条记录、恢复中断时补记的事件区间和时钟倒退的区间省略该字段。现有时间戳与回执字段保留。
- 非调试候选 `AppForge-Standard-TaskLogSource-QA.apk`（SHA-256 `eb517f01d0204a603d22e62014e130965dd129aaa2ae3c534c5c73dcb281149e`）通过构建、Lint Vital、签名、对齐和 28 项 AppForge 定向 JVM 测试。Android 15 模拟器同签名覆盖后，从受限模式通过系统文件选择器导出旧任务 `ccd8292e-6017-4c72-851d-93f85812ac04`。读回与独立校验的报告摘要均为 `8ac1270b912b816539dab0f1b52563adec16085110aa6ca24e6c17614bfd5b2a`，三个阶段间隔为 5765、4250、3085 毫秒，保留两条历史安装回执和效果观察。自有原包证书摘要经 `apksigner` 独立核对，已安装原包摘要保持一致。证据位于本地 `build/appforge/task-log-provenance/`。
- 同一候选在无默认网络时从应用列表选择已安装原包，审批任务 `c699585d-fe63-4a33-86a6-9491c1469ab1` 后完成改造和签名校验，进入 `READY_TO_INSTALL`。此回归止于签名产物生成。
- 新任务创建时记录 `skillVersion`，内置 Skill 使用 `skill-md-sha256:` 加随包文档摘要，导入 Skill 使用 `zip-sha256:` 加选定归档摘要。审批后重建前核对该版本及实际 Skill 内容。任务详情和脱敏 JSON 使用同一条持久记录，后续切换 Skill 不会改写历史。旧任务保留未知版本，导出仍沿用 schema 1。
- 非调试候选 `AppForge-Standard-TaskLogSkillVersion-QA.apk`（SHA-256 `2b1487d0cb16b60bb22f6509aa9a94f8c32f21192abee2aa3a5dff5d224c8c1a`）通过构建、Lint Vital、签名、16 KiB 对齐和 29 项 AppForge 定向 JVM 测试。Android 15 模拟器同签名覆盖后，从应用列表选取原夹具，在无默认网络时完成内置 Skill 的审批、改造和签名，任务 `c3067976-99d9-4174-b6b3-cfba23a159f4` 进入 `READY_TO_INSTALL`。
- 受限模式下，新任务详情及导出报告的内置 Skill 版本均与从候选 APK 独立读取的 `SKILL.md` SHA-256 一致。报告经 Android 系统选择器保存和读回校验，SHA-256 为 `7d9247c6d0c7ba24304de334bb3587c0cad71d7510d653178115f5166a14f4af`。旧任务 `ccd8292e-6017-4c72-851d-93f85812ac04` 的新导出与上一轮逐字节一致。
- 同一候选经系统选择器导入自有 Recipe ZIP，审核、启用并验证 Harness 加载。从应用列表选择精确匹配的 Recipe，批准后任务 `a69d7526-be04-4592-b766-70e6466d816f` 进入 `READY_TO_INSTALL`。返回受限模式后，详情及导出记录的 ZIP SHA-256 均为 `34241c7091a7a63fc457f59e6871fd38480ebdaec9995861963de0ad7a1dc71d`，与归档独立摘要一致。导出报告摘要为 `690a9f0422fe77595a4f015aa9f286537215500f7a868de415ec8fb205be2610`。两项新任务均验至签名，原版 APK 摘要不变。证据位于本地 `build/appforge/task-log-skill-version/`。
- 新的签名任务在提交 `READY_TO_INSTALL` 时一并持久化经签名校验的目标包名和证书摘要。导出 `output` 包含目标包名、APK SHA-256 和签名证书 SHA-256，可与独立导出的签名 APK 核对。报告省略私有产物路径，旧任务继续保留既有 APK 摘要和安装回执。
- 非调试候选 `AppForge-Standard-TaskLogSignature-QA.apk`（SHA-256 `80a846324388f11ce4d426bf2e07b278f48c1dcab39388aa62ff5d740c18d622`）通过构建、Lint Vital、签名、16 KiB 对齐和 29 项 AppForge 定向 JVM 测试。Android 15 模拟器在无默认网络时从应用列表选择原版，审批、改造及签名后，从受限模式分别导出任务 `25c0cb8f-a58a-41f9-acd7-abc3d9a82669` 的报告与签名 APK。报告摘要为 `4fdba9db8bd289e086d5ae6c62b14a834eab651dfb577c6ffe40a2caa9a65e4d`。独立读取 APK 的包名、文件摘要和 `apksigner` 证书摘要均与报告一致。上一轮任务的重新导出逐字节一致，原版 APK 摘要保持原值。证据位于本地 `build/appforge/task-log-signature/`。
- 2026-11-10 在断网 Android 15 arm64 模拟器用当前非调试候选（SHA-256 `46ec622674c414575cabfd2fa61c752f900db4e50ca7faa6da494072f7a982a2`）从系统选择器导入自有 E04 资源失配夹具。任务 `7a74535a-6875-4f94-85b7-a94565b5e498` 停在 `ANALYZING → FAILED`，错误码 `APPFORGE_HARNESS_ANALYZE_RECIPE_MISMATCH`。回到受限模式后，取消保存未产生文件。重新批准并保存后，导出预览、App 读回和宿主计算的 SHA-256 均为 `93bb17f08e0e21bcccb92af8e62154839593ad9cc0506b607db157df5e08c223`。
- 宿主逐项校验报告字段、输入 APK 与证书摘要、包身份、ABI 空清单、Skill 正文摘要和阶段间隔。报告只含两条阶段记录、零安装回执，省略产物、审批计划、原始工具输出与私有路径。此任务从未获批，申请导出重建资料返回 `APPFORGE_RECOVERY_UNAVAILABLE`，未创建 ZIP。已安装原版的前后摘要一致，共存目标仍未安装。证据位于本地 `build/appforge/failed-log-current/`。审批后重建失败的导出见 [F04 重建阶段错误](#f04-重建阶段错误)。

## F11 脱敏操作日志导出和清理

- 受限及监督模式可打开「AppForge 操作日志」。导出按允许字段重建 JSON，仅包含本地时间、事件代码和已知的模式或操作类型，使用系统文件选择器并核对预览与写入摘要。
- 清理须单独确认，仅移除当前诊断记录中的 AppForge 和 Skill 管理事件，保留其他 DSHA 诊断、任务阶段和安装回执。保留的历史恢复副本与其他宿主或 guest 日志来源不在本次范围内。
- OPPO `3bf35552` 同签名安装 `AppForge-Sprint1-OperationLog.apk`，设备与候选 SHA-256 均为 `b568f01321e4fba3a3c2daa5a134bbb6dfdab8fe34d4fa926e6110db4a3a1a59`。72 项定向 JVM 测试通过。
- 真机使用自有诊断夹具。导出的三条记录通过读回校验，未包含夹具私有字段。取消清理后文件摘要不变，确认后仅删除三条 AppForge 记录。既有任务文件、原版和共存包的摘要均保持一致。候选原有诊断文件已恢复并核对摘要，设备回到受限模式。证据位于本地 `build/appforge/sprint1-operation-log/`。

## F10 监督模式首段

- 受限页可显式开启监督模式。监督模式不开放完整工作台、终端或普通 Shell 派发。审批展示固定命令、应用 UID 范围和当前任务。批准绑定当前原生请求，启动尝试前消费。取消、替换、退出或进程重启均使待审批请求失效。诊断日志只记模式与操作种类。
- OPPO `3bf35552` 安装 `AppForge-Sprint1-Supervised.apk`，设备与候选 SHA-256 均为 `b9ebd3cbd7ec5f6e29c46488045b2cf40998b6a22c46607685606995ee13dbe1`。43 项定向 JVM 测试通过，包含伪造请求、重复消费、取消和请求替换。签名与旧候选一致，通过 16 KiB 对齐检查。
- 通过 Android 文件选择器选中自有广告夹具。监督模式下启动主工作台会回到监督页。原生普通派发仍拒绝 Shell、越界路径和其他任务，Android 设备所有者能力和安全设置权限仍被拒绝。取消审批未产生执行记录。批准一次返回 `APPFORGE_AGENT_FULL_OK`，第二次申请重新弹出审批并取消，执行记录只增加一次。
- 显式退出后，普通 Shell 派发仍被拒绝。再次开启监督模式并终止候选进程，冷启动恢复受限模式。已安装原版和共存包前后 SHA-256 均一致。回执在本地 `build/appforge/sprint1-supervised/`。
- 同一候选显式开启完全访问后，运行时更新经过 `proot` 健康检查并返回主工作台。原有固定诊断命令在完全访问下可直接执行，探针入口仍拒绝其他命令。退出后再次显示受限模式。
- 固定诊断命令沿用此审批入口。已启用 Skill 的脚本执行见下一节。

## F10 监督模式运行已启用 Skill 脚本

- 「Agent 工具 → 审核并运行 Skill 脚本」只列出已启用的受管 ZIP Skill。支持 Android 11+ 的 `scripts/**/*.sh`，脚本为可完整预览的 UTF-8，限 16 KiB。审核页显示完整脚本、Skill 目标、归档和脚本摘要，以及执行范围。批准时重新核对启用版本和完整投影，继续使用审核时的脚本字节。
- 每次运行绑定一个非导出的 Android 隔离服务，只传入批准的脚本。运行用系统 Shell，不继承应用环境，不传宿主文件或 APK。执行最长 10 秒，输出有界，诊断日志不保存脚本原文和输出。完成或取消后等待该隔离实例断开；回收未确认时维持退出门禁。[Android 隔离服务](https://developer.android.com/guide/topics/manifest/service-element)
- OPPO `3bf35552` 安装 `AppForge-Sprint1-SupervisedScript.apk`，设备和候选 SHA-256 为 `375c3706598862d7d028c1da6647a9d5cd3013e35ba1f7e1c46dee98acfc32b9`。56 项定向 JVM 测试通过。自有 ZIP SHA-256 为 `4c840568fe51955ba655328cc996d474a3251ade294b3ebf252f2ca5b23a8324`，由手机 ZIP 审核流程导入并显式启用。
- 取消审批没有新增执行授权记录。重新打开并批准后，脚本以 UID `99024` 执行，退出码为 0。读取宿主私有文件被拒，访问设备回环套接字也被拒，同一端点对 ADB shell 返回 HTTP 200。脚本另起会话的子进程随隔离实例退出。另一条审批打开后修改自有投影中的脚本，批准时返回 `SKILL_ZIP_PROJECTION_CHANGED`，未新增执行授权记录，测试投影随后恢复为原字节。
- 对长脚本分别测试主动取消、执行超时和终止宿主进程。主动取消和超时分别返回 `APPFORGE_SCRIPT_CANCELLED` 和 `APPFORGE_SCRIPT_TIMEOUT`。三次均先观察到运行中的隔离实例及另起会话的子进程，操作后两者均退出。宿主冷启动回到受限模式，已安装原版和共存 APK 摘要保持一致。移除临时回环转发，保留已启用的自有测试 Skill 供后续回归。回执位于本地 `build/appforge/sprint1-supervised-script/`。
- 当前 Skill 入口用于已启用 ZIP Skill 的 Android Shell 脚本。其他解释器和工作区文件传递仍待接入。

## F10 Harness 扩展命令审批

- 「监督模式 → Agent 工具 → Harness 扩展命令」将用户输入交给已初始化的包内 Harness。受管入口仅注册 `appforge_shell`，不启动普通 Web 工作台或载入用户插件。请求绑定任务 ID、工具名、命令和摘要。原生界面显示完整命令、目标和隔离范围，并在执行前重新比对。
- 打包版 ToolRuntime 仍使用现有 DSHA 原生同意门禁。首轮真机拒绝了缺少原生同意的调用，独立宿主原始运行时的通过结果未覆盖该门禁。修正版沿用独立应急实例的做法，为每个任务注入专用的本机同意查询客户端和一次性身份。查询端口只允许当前任务持凭据读取身份，全局允许始终为关闭，批准动作只在 Android 界面完成。
- OPPO `3bf35552` 安装 `AppForge-Sprint1-HarnessCommand-v4.apk`，设备和候选 SHA-256 为 `0c61e41d33ad942c917d0b0cc94505e5a2fd06b281a78f30fcd53d221dc3f3b6`。62 项定向 JVM 测试通过。新增测试覆盖有效凭据、错误凭据、非查询方法和路径、撤销后的查询，以及全局允许保持关闭。
- 第一次提交自有测试命令 `id` 后选择拒绝，ToolRuntime 收到 `APPFORGE_COMMAND_DENIED`，无新增执行授权。第二次重新审批后返回退出码 0，输出为独立 UID `99028`、SELinux 域 `isolated_app`。回执由同一 ToolRuntime 调用返回，Android 核对命令、决定摘要与结果状态。
- 审批页打开后，将自有测试请求中的 `id` 改为 `pwd`，批准时返回 `APPFORGE_COMMAND_BINDING`，无新增执行授权。另一次批准 `false` 后，Harness 收到退出码 1。退出监督模式后，App 回到受限模式，未发现此次 ToolRuntime 或隔离 Shell 进程，临时任务目录为空，原版与共存版 APK 摘要均保持一致。回执位于本地 `build/appforge/sprint1-harness-command/`。
- 此入口验证用户输入经受管 ToolRuntime 发起请求。工作区参数传递和宿主被强杀后的临时任务清理仍待补齐。

## F10 监督模式的模型命令

- 「Agent 工具 → 监督模型请求」使用已配置的 DeepSeek API Key，通过内置 Harness AgentLoop 发起一个独立回合。发送前说明提示词发往 DeepSeek。会话只注册 `appforge_shell`，允许一次命令请求和一次携带结果的模型后续请求。模型会话在内存中运行。
- 请求沿用任务 ID、命令摘要、原生同意查询和一次性审批，确认后复核命令字节，再交给原有隔离 Shell。审批页显示目标、范围以及退出码和脱敏输出的发送范围。拒绝只回传工具错误，不执行 Shell。普通模型回复直接显示。
- Android Standard Debug 候选构建成功，39 项 AppForge 定向 JVM 测试通过。使用当前受管 Harness 和自有回环模型的 6 项宿主测试通过，覆盖批准、拒绝、普通回复、重复工具请求、原生同意不可用和取消。测试核对工具结果带原始模型调用 ID 返回同一回合。
- OPPO `3bf35552` 安装候选 `AppForge-Sprint1-ModelCommand.apk`，设备 SHA-256 为 `f20a5450368b18d0fe6bc9baa6c39cf4c134e7a9744725b244266fd97a5a4984`。缺少 Key 时提示配置，手输命令拒绝后无新增授权，批准 `id` 后返回退出码 0 及 Android 隔离 UID。
- 同机另测回环夹具 `9d58936135dfdd5c0df85240d6a5ebbb2df4af7c17aad6672be0633cb67e2d40`。夹具构建仅替换模型端点和凭据来源，使用 ADB reverse 与自有服务，不使用真实账号。拒绝时模型收到绑定到原调用的错误，未执行 Shell。批准后仅执行一次，隔离 UID `99031` 的结果返回同一调用，模型后续回复显示在手机。纯文本回复未新增授权。测试后恢复原候选并比对摘要，删除临时转发和自有输入探针，设备回到受限模式。原版及共存包前后 SHA-256 一致。证据位于本地 `build/appforge/sprint1-model-command/`。
- 当前入口每次创建独立回合，跨回合历史、真实 DeepSeek 服务和工作区文件传递仍待验证。

## F02 本地 APK 与 E04 Android 界面

- 完全访问下，从「Agent 工具 → 导入本地 APK」调用 Android 系统文件选择器。导入流限制为 8 MiB，校验归档路径和解包规模，拒绝 APK 集合与要求拆分包的 APK。单 APK 核对签名，记录包名、版本、SDK 范围、证书和 SHA-256 后发布只读输入快照。
- 来源为 `document` 的任务以该只读副本为准。已安装来源和旧任务仍复核已安装原包摘要。受管配方的分析、审批、签名和系统安装门禁与应用列表入口共用。
- OPPO `3bf35552` 安装 `AppForge-Sprint1-LocalApk-v2.apk`，设备和候选 SHA-256 均为 `7213a1991602c611cc9ead4b3e743178a384f8ed1cc07607afaee6819bbdad1b`。62 项定向 JVM 测试通过。
- 通过系统文件选择器导入签名有效、资源值为 `false` 的自有夹具。Android 显示「分析已停止。目标广告资源缺失或与配方不匹配。」任务 `72df769b-2031-4a71-b99d-1fe2e0efe4b9` 持久化 `ANALYZING → FAILED`，错误码为 `APPFORGE_HARNESS_ANALYZE_RECIPE_MISMATCH`，无签名输出。选择 APK 集合时，界面提示仅支持单 APK。
- 通过同一文件入口导入原版逐字节副本，经审批后任务 `1db002d4-75c9-4c13-a24b-ff8e22b7d44d` 达到 `READY_TO_INSTALL`，签名产物 SHA-256 为 `20ece2dce31a0d6210308b171012e6e8da34e2fbb7834c5c1d960ce8cda947dc`。两次单 APK 快照的摘要均与所选文件相同，权限为 `0400`。本轮完成至签名，已安装原版和共存包前后摘要一致，App 回到受限模式。证据位于本地 `build/appforge/sprint1-saf-import/`。

### 当前候选安装器限制与确认前中断（2026-11-18）

OPPO 的 target22 负向夹具最终被 ColorOS 另装为基础包，原集合会话中止；该假设不能用于证明明确失败码，未卸载该自有夹具。新候选已按实际安装器前端、版本及 API 拦截已证实不兼容的 ColorOS/MIUI 组合，保留只读预览及单 APK 流程。两台主 QA 验证有效输入下的禁用按钮；OPPO 另验证 FULL 后端直接调用拒绝及 8 组布局，Pad 独立审计安装被系统拒绝。当前 QA 的确认前中断及受限主动核对为 UNCONFIRMED 已通过，日志导出绑定原任务和实际安装件。详见[完整边界与摘要](apk-set-installer-compatibility.md)。


## 最终候选安装完成后丢回调复验（2026-11-23）

PGZ / Android 15 / QA e92cc7fb… 的 Reader 任务 31465384… 第三次系统安装 806bd024… 已验证：系统安装完成而源 QA 尚未收回调时仅停止 QA，真正冷启动后 PENDING 字节保持，从受限模式主动核对为 INSTALLED，系统结果码为空，暂存 APK 由产品清理。原版和其他包保持，只共存包重装更新时间推进；重新运行两版并保存本次效果通过，旧两次尝试不变。完整 JSON 2ce54c05… 的审核、SAF 保存、应用读回和独立核对一致；二次冷启动回执仍保持。Root 仅只读固定自有回执/缓存状态作旁证，输出全程正常产品/系统 UI 安装。[完整范围与原件](mvp-exec-plan.md#2026-11-23-安装完成后丢回调的受限恢复验收)。

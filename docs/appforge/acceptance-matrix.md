# AppForge MVP 验收矩阵

按 [PRD v0.1](../../doc/DSHA_AI_App_Modifier_PRD_v0.1.md) 第 8.3 节逐项记录。各轮使用的候选包与摘要见所链接的证据。最终候选仍需按实际设备复跑。

2026-11-18 用户决定延后公开发布。F09、E07 的作者登录、公开提交及公开版本跨设备获取保留为延期项，不计入本轮本地改造与 ZIP 复用的退出门槛，也不标成原 PRD 已验收。具体范围见[当前范围调整](mvp-exec-plan.md#当前范围调整2026-11-18)。

2026-11-19，F03 通用 Android 任务已在 OPPO 默认受限模式完成 Reader v7 本地扫描、发送前取消、待审核冷启动恢复、实际 DeepSeek 规划及审批后构建/签名。最新 QA `63031165…` 保留同一签名任务，通用产物 `64e17198…` 已经系统安装、两版冷启动效果对照及同任务脱敏日志导出，原版保全。通用 Recipe/草稿/文档导入和逐工具日志仍待补齐。旧夹具三态结果仍按各自候选阅读，最新候选尚需最终权限回归。[范围与证据](generic-apk-analysis.md)

同日续段：`d722b7bb` 接入通用 Recipe、草稿和受限说明提炼。OPPO `5db45732…` 已实际生成 Reader 草稿并完成真实 DeepSeek 提炼、审查和保存，Recipe 除标题外不变；系统 ZIP 保存和跨真机重放未完成。Pad 5 已准备同候选及同一 Reader 原件。两台设备此后均有其他自动化争用，页面操作暂停等待独占安排。文档通用分析入口正在补软件检查；不能将自动合同、导出预检或准备安装等同于 E07 新增通用场景通过。[续段范围](generic-apk-analysis.md#通用-recipe草稿与文件导入续段2026-11-19)

| 用例 | 已观察到的结果 | 尚需验收 |
| --- | --- | --- |
| E01 单 APK 改造 | OPPO 先前通过系统取消和首次安装；本轮由用户关闭调试，手工从应用列表完成审批、改造、签名、共存更新和双包效果观察。USB 重连后，核对同一任务的安装回执、审批绑定和安装件摘要，原版摘要保持不变。[OPPO 无调试回归](standard-candidate.md#oppo-e01-无调试正式回归) · [首次安装](standard-candidate.md#oppo-e01-同一产物首次安装) · [Android 11](standard-candidate.md#android-11-webview-91-冷启动) | 已验证；无调试轮是同签名更新，首次安装为独立记录。 |
| E02 Split APK | 历史模拟器已有合法集合首次安装、取消和只读提取记录。OPPO 三个自有集合复现中止原会话并另装基础包；Pad 当前 MIUI 拒绝集合。新 QA 已按实测安装器前端、版本和 API 在提交前明确阻止这两种组合，两台真机有效集合预览及禁用按钮验证通过；OPPO 完全访问下直接后端调用也被拦截，无新会话。[限制与验收](apk-set-installer-compatibility.md) | 当前两台真机均明确不支持产品集合安装，不把基础包单装当成成功。Pad 三成员只读提取和单 APK 入口拒绝已通过。[提取证据](split-fixture.md) 新安装器版本需另验，Pad 独立布局审计被系统拒绝。 |
| E03 异签名覆盖 | App 预检拦截，Android Package Manager 的隔离负向返回 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`。已安装原版摘要一致。[签名与安装记录](sprint-1.md#续跑记录) | 独立候选已复验同包名、同版本异签名在授权前被拦截，显示数据风险。[真机证据](standard-candidate.md#安装前冲突检查) |
| E04 资源失配 | OPPO 从系统文件入口导入自有负向夹具，Android 展示分析阶段失配，记录稳定错误码并停止生成签名产物。当前非调试候选在断网 Android 15 模拟器复验，并从受限模式导出同一失败任务。[阶段证据](sprint-1.md#f02-本地-apk-与-e04-android-界面) · [失败日志](sprint-1.md#f11-脱敏任务日志导出) | 后续出包时复跑。 |
| E05 取消、终止和断网 | 早期 OPPO 候选验证构建期间取消、安装回调中断后的主动核对，以及分析断网后完成审批和签名。非调试候选在 Android 15 模拟器验证未更新和已更新两种回调中断，核对均从受限模式执行。当前 OPPO 候选收到 ColorOS 取消安装回执并保全原版。Android 11 模拟器验证拆分集合确认前强停，重开后可结束原会话并重新安装。 Android 15 模拟器复验审批前强停，冷启动后区分已签名、已取消和已中断任务，导出保留未审批计划摘要。[审批前中断](sprint-1.md#harness-任务记录与中断恢复)[集合恢复](sprint-1.md#已配好-apk-集合的系统安装) · [OPPO 回调记录](sprint-1.md#e05-安装器回调中断后的核对) · [模拟器](standard-candidate.md#系统安装回调中断回归) · [当前 OPPO](standard-candidate.md#oppo-e01-系统安装取消) | 当前候选已有成功回执，并复验确认前中断、受限主动核对为 UNCONFIRMED，原包/已装包/更新时间保持，脱敏 JSON 导出通过。[当前回归](apk-set-installer-compatibility.md#当前候选的安装中断回归) 安装完成后丢回调仍待复验。 |
| E06 ClawHub 获取 | Android 15 模拟器经实际公开 API 搜索、选版、下载、审核，核对归档摘要。启用后 Harness 读取，冷启动后再次读取，停用后不可见，确认卸载后只移除所选版本。另一个公开归档因 `SKILL_FRONTMATTER` 被拒绝。当前候选从已保存的公开 Skill 进入版本列表，下载另一个版本并保留两份核验归档。[在线证据](mvp-exec-plan.md#sprint-2-clawhub-公开获取) · [版本下载](mvp-exec-plan.md#sprint-2-版本审查回退与卸载) | OPPO `3bf35552` 已用 `steipete/weather@1.0.0` 完成搜索、下载审核、停用保存、启用、Harness 实际加载和冷启动保持。 |
| E07 生成并发布 | 按最新范围完成 OPPO → Pad 5 本地 ZIP 跨真机复用：源端重新导出已验收任务，接收端审核、启用、Harness 加载、精确匹配并创建独立任务，经审批、本地签名、系统首次安装和双包效果对照通过。两端原版均保全，证书各自独立。[双真机本地复用](mvp-exec-plan.md#oppo--pad-5-本地-zip-复用) | ClawHub 作者登录、公开发布及公开版本获取延期，原 E07 完整公开链路未验收。[延期范围](mvp-exec-plan.md#当前范围调整2026-11-18) |
| E08 恶意 ZIP | OPPO 对目录穿越与软链接分别返回路径和条目类型错误，无越界写入。独立非调试候选也已拒绝两个输入，收件箱为空。[ZIP 负向](mvp-exec-plan.md#sprint-2-本地-zip-预检) · [同包回归](standard-candidate.md#同包回归) | 后续出包时复跑。 |
| E09 受限与完全访问 | OPPO 普通派发默认拒绝，原生授权后固定探针成功，退出后重新拒绝。后续同台验证监督模式逐次批准和重启回到受限模式。[权限回归](sprint-0-evidence.md#权限与本地-skill-候选) · [监督模式](sprint-1.md#f10-监督模式首段) | 当前独立候选已复验三态、一次性审批和退出后拦截。[候选证据](standard-candidate.md#三种访问模式回归) |
| E10 高权限不等于 Root | OPPO 核对 App UID，三个权限阶段均未获 Android 设备所有者能力和 `WRITE_SECURE_SETTINGS`。[设备权限回归](sprint-0-evidence.md#权限与本地-skill-候选) | 当前独立候选三态均已核对拒绝两项设备级能力。[候选证据](standard-candidate.md#三种访问模式回归) |

2026-11-19 F11 续段：逐工具及原生签名记录已接入，87 项原生定向回归、宿主真实签名/独立校验和依赖错误摘要负控通过；Standard AppForge 构建/Vital 与 Low 公共代码检查通过。当前只有未签名构建 `b0fa80f1…`，新版日志的真机调用、布局及导出仍未验收，不改变既有 E01 的候选范围。[签名证据范围](mvp-exec-plan.md#f11-原生签名记录续段2026-11-19基线-6961a6ba)

2026-11-19 F03 续段：新增通用编译失败的有界重新规划。110 项原生回归、32 项协议检查/两例宿主真实编译失败、11 个锁定 SDK 场景及最终构建检查通过；非调试 QA `26f1d2dd…` 已签名核对但未安装。新增 Android 重规划、72 弹窗、通用 ZIP/文档路径及新工具/签名日志的真机验收仍未完成。[当前来源与边界](generic-apk-analysis.md#通用构建失败的有界重新规划2026-11-19)

2026-11-19 F05 续段：新的独立命名空间夹具/离线 ZIP 已准备并完成宿主重建及生产 native 合同检查。恢复前漏检通用输出的问题先复现后修复，68 项相关回归和 Standard/Low 相应检查通过；QA `5ff2c301…` 已签名但未安装。两台临时用户的创建、真实 Keystore 备份/恢复、同证书产物、安装及主用户保全仍未验收。[恢复前检查与证据边界](mvp-exec-plan.md#f05-通用共存包的恢复前兼容检查2026-11-19基线-a6b55ce9)

2026-11-23 后续：OPPO 在默认受限模式完成本地 APK 文档导入的新 DeepSeek 任务 ab6d46d0…，独立审批 03b738fc…、产物 13d8e414…、系统安装和两版正文/去广告效果均通过，原版 e4d7c2f2… 保持；同次 JSON f1090934… 的 origin=document、13 次工具调用、原生签名、INSTALLED/EFFECT_PASSED 已审核、系统保存、应用读回和独立核对。PGZ 的系统 WebView 沙箱启动被 Zygote connection refused 拒绝，经用户授权重启一次后，最小回环夹具和 AppForge 正式试运行 0994de4e… 均通过，事务 finalized，环境 READY；恢复的 PORTABLE 证书 98bd17a1… 在更新/重启后保留。接收端实际签名、安装及临时用户/诊断包清理仍待完成，不能将状态页等同于 F05 全部通过。[最新证据](mvp-exec-plan.md#2026-11-23-pgz-重启恢复与-oppo-本地-apk-导入)

2026-11-23 权限续验：OPPO 当前 d268809c… 已在临时用户清理后验证原生受限/监督/完全访问及退出后拦截、监督取消和单次批准、路径/任务越界拒绝、应用 UID 及两项 Android 设备级权限拒绝。冷启动回到受限，文档任务的同次安装与效果记录保留；机主五包未变。范围是固定原生派发/诊断入口，未新增声称 DSH 通用 Shell 或无调试流程通过。PGZ 12fcf8d2… 的来源授权仍等待用户，未跳过安装系统确认。[本轮记录](mvp-exec-plan.md#2026-11-23-pgz-重启恢复与-oppo-本地-apk-导入)

## 设备兼容性

2026-11-23 更新：OPPO 的 72 弹窗/384 项布局检查和 Reader 产品 ZIP 保存/导入/启用/加载通过。新回执曾被 Android `/data/user/0 → /data/data` 别名触发 PARENT_LINK 拒绝，现以受控 authority 修复；最终 QA `d268809c…` 已部署。受限新任务 `028c79bf…` 完成本地 Recipe 新审批、实际构建/签名、13 次工具回执及原生签名日志导出，零模型请求；本次系统安装件与签名产物 `ca84ead5…` 一致，双包冷启动正文保留、仅原版显示广告卡片，同任务 INSTALLED/EFFECT_PASSED 及最终 JSON `ec1a49ad…` 通过。用户授权 PGZ110 `PBFIKJTOGU69Q4D6` 替代暂不可用的 Pad 5，已安装同一精确 QA、完成包内准备和默认受限/完全访问退出，Root 变化前签名状态 EMPTY、Reader ZIP 审核/启用/Harness 加载通过；用户随后 Root，AppForge 当前已重装，需重新核对环境/空签名，不能沿用旧状态。Root 后新数据已重新确认 EMPTY；合成错误密码被拒且身份仍空，由用户输入正确密码后恢复为 PORTABLE，证书 98bd17a1… 与 OPPO 测试源一致。接收端运行时两次 TRIAL_TIMEOUT:RENDERING，实际产物签名/Reader 运行仍待完成。OPPO 用户 10 使用新 ZIP c2189d7c… 创建源任务 8495c657…，签名产物 0494d052… 的证书与恢复身份一致，系统安装和双包正文/去广告效果通过，同任务 JSON a8a5029e… 已审核、保存、读回及独立核对。已切回用户 0，五个既有包摘要、appId 和安装时间逐项保持；临时用户 10 尚待清理。[当前证据与边界](mvp-exec-plan.md#2026-11-23-恢复-oppo-usb-验收)

2026-11-18 追加真实模型结果：OPPO 任务 `7bdb4881-6013-417e-8587-16a206263d7f` 已从原生凭据调用 DeepSeek，经审批、签名和系统确认安装，安装件与签名产物均为 `034b6c6b35e34edc1eda302f5ac01284a9529585d67d6c4f20fe935d261e9e0a`。双包冷启动正文正常、横幅仅在原版显示，原版摘要未变。同一回执的 `INSTALLED`、`EFFECT_PASSED` 和导出 JSON 已核对。[真实模型闭环及日志边界](sprint-1.md#f03-自有夹具的模型规划) · [原生模型凭据](model-credentials.md)

细分阶段候选 `5aec26c3…` 随后在 OPPO 完成新模型任务 `57967dd8-e71a-4905-85f9-647fb63a8eeb` 的十阶段构建、系统安装及效果回归。最终 JSON `2c6fe6b0…` 包含同一任务的审批、十个真实阶段及安装/效果回执，冷启动后保持；原版保全。[十阶段完整证据](task-lifecycle.md)

| 环境 | 当前已验证范围 | 缺项 |
| --- | --- | --- |
| OPPO PEUM00 `3bf35552`，Android 14/API 34，主 ABI arm64-v8a | 已验证 Sprint 0 工具链、Sprint 1 单 APK 链路和无调试 E01、Sprint 2 本地 ZIP、ClawHub 在线获取、GitHub 固定提交导入和 Recipe、Sprint 3 本地生成与发布预检及向 Pad 5 导出复用。 | 最终候选回归、Split 首次安装及提取仍待验。公开发布和公开版本获取按最新范围延期；本地 ZIP 的第二台真机复用已通过。 |
| Xiaomi Pad 5 `3aad7953`，Android 13/API 33，arm64-v8a | 已验证包内环境、默认受限、用户独立授予来源与应用列表权限，以及 OPPO ZIP 的审核、加载、匹配、审批、签名、系统首次安装、双包效果和脱敏日志。 | 当前 MIUI 安装器拒绝产品集合会话安装；以 ADB 准备三成员输入后，产品只读提取及单 APK 流程拒绝通过。公开版本获取按用户决定延期。 |
| PGZ110 `PBFIKJTOGU69Q4D6`，Android 15/API 35，arm64-v8a | 用户授权替代 Pad 5；Root 变化前同一 QA `d268809c…` 首次安装、包内准备、默认受限/完全访问退出及本地 ZIP 加载通过。之后用户 Root，Magisk31.1/UID0 已确认；当前同一 QA 与两份自有原版已用 Root 免确认准备；新 EMPTY 身份错误密码拒绝、无副作用及正确密码恢复已通过，公开证书与源用户 10 一致。 | 重启前渲染超时原件保留；系统 WebView Zygote 连接被拒，经用户授权重启后，12fcf8d2… 候选正式 trial/事务提交和 READY 已通过。已恢复证书在更新与重启后保留，受限离线 Recipe 新任务 63a101f5… 实际签名 f8190422…，独立 apksigner v2 核对证书与源用户 10 一致。系统来源授权、产品安装/效果/导出及 Reader 通用 ZIP 运行仍待完成；OPPO 用户 10 已清理，机主五包及原签名保全。Root 准备不等于产品安装，也不代表未 Root 设备兼容。 |
| MIX 2S `adb2e01f`，Android 10/API 29，arm64-v8a | 用户曾指定，读取版本后发现低于 Standard 最低 API 30，未安装候选或夹具。随后用户改选 Pad 5。 | 不作为 Android 11+ MVP 接收端，不降低最低版本。 |
| Android 15 arm64 模拟器 | APK 选择和提取、默认受限派发、Android 权限探针预检。修复候选在无默认网络时完成包内环境首启、系统安装和双包效果回归。恢复默认网络后完成 ClawHub 在线获取及 GitHub 固定提交导入和加载。[断网首启回归](standard-candidate.md#无默认网络的首启回归) · [在线获取](mvp-exec-plan.md#sprint-2-clawhub-公开获取) | 修复候选的 OPPO 真机复验、其他 ROM 的冷启动、性能及跨设备联网复用。 |
| Android 11/API 30 arm64 模拟器，WebView 91 | 修复候选完成断网首启、E01 安装取消、首次安装和双包效果。另从系统选择器导入自有 ZIP，启用后由 Harness 加载，从精确匹配的 Recipe 改造、签名及更新共存版。独立候选通过拆分集合安装、取消及重复安装拦截。[E01 证据](standard-candidate.md#android-11-webview-91-冷启动) · [本地 Skill 回归](mvp-exec-plan.md#android-11-本地-skill-和-recipe-回归) · [集合安装](sprint-1.md#已配好-apk-集合的系统安装) | 系统下载页触控选包、Android 11 真机和其他 ROM 尚待验收。 |
| Android 11、13、15、16 的其他 arm64 真机 | 待验。 | Android 11 为最低版本，PRD 另列 Android 13/15/16 不同 ROM，以及低内存和低空间专项。 |

### 低空间下的 APK 快照

已安装 APK 的提取入口在创建暂存任务前比较应用私有目录所在卷的可用空间与全部成员的文件大小。空间不足时返回 `APPFORGE_APK_STORAGE_INSUFFICIENT`，提示释放空间后重试。Robolectric 回归覆盖三成员集合空间相差一字节、无部分任务、原件字节不变及恢复空间后成功。预检以 APK 副本所需字节为下界，实际写入仍可能受到并发占用和文件系统开销影响。

Android 15 arm64 离线模拟器使用非调试候选 `AppForge-Standard-ApkLowSpace-QA.apk`，宿主和设备 SHA-256 均为 `b6a51309a9e429e94463f9e39361a23b8339fb06c86bf74aaa680515460a9589`。只在测试模拟器中创建可移除的占位文件，将 `/data` 可用空间从 2,297,164 KiB 降至 393,544 KiB。受限模式从已安装应用清单提取 536,879,528 字节的自有 APK 时提示空间不足。移除占位文件后可用空间恢复至 2,297,168 KiB，同一入口重试得到 `EXTRACTED`，摘要 `83c07ff985ebb0be93e1c6f676166f601d3182bf11baf5b3c0e51b848763e588` 与宿主、设备原件一致。已有广告原版和共存版摘要也保持一致。98 项定向测试、构建、Lint Vital、签名与 16 KiB 对齐通过。证据在 `build/appforge/apk-low-space/`。本轮验证 APK 提取预检及恢复，低空间下的解包、重建、签名和系统安装仍分开验收。

Harness 构建阶段把原生 `ENOSPC` 或受管工具的已知磁盘满异常映射为 `APPFORGE_HARNESS_BUILD_STORAGE_INSUFFICIENT`。新错误保留已批准计划与原始 APK，退出构建，不消耗重新规划次数，也不进入签名。工作副本写入的其他错误有独立失败码。Node 定向测试覆盖错误识别及超时、进程信号、超限输出和普通重建失败的区别，JVM 回归核对失败回执与重新规划门禁。宿主实际磁盘满试验因隔离测试卷挂载被系统拒绝，实机重建阶段的磁盘满分支仍待验收。

非调试候选 `AppForge-Standard-BuildLowSpace-QA.apk` 的宿主与设备 SHA-256 均为 `affc2b5e8513fda6923ccdf745599fe9b803dd1d2dc8787fcb650780e67bc575`。Android 15 arm64 离线模拟器从正常入口选择自有广告原版，Harness 完成分析，显式批准后重建、对齐和签名。任务 `3ba64da5-67a0-4df4-829d-ba2e8a8bb813` 到达 `READY_TO_INSTALL`，签名产物 SHA-256 为 `c5b42ec0a6e1e9612f2105c75bfd651d9680ab47cafb4b66b8b9c26f210bfbf1`。验证止于签名，已安装的原版与共存版摘要一致。Node 检查、98 项定向 JVM 测试、候选构建、Lint Vital、签名和 16 KiB 对齐通过。证据在 `build/appforge/build-low-space/`。

## 公开内测 DoD

以下按 PRD 第 11 节顺序核对。阶段证据适用于对应包与环境。

| 条件 | 当前证据与缺口 |
| --- | --- |
| 无 Root、无 ADB 真机完成 E01 | OPPO 通过关闭调试的同签名共存更新回归。用户手工完成并观察双包效果，USB 重连后复核同一任务的输入、计划、签名产物、安装回执和系统 APK。[证据](standard-candidate.md#oppo-e01-无调试正式回归) |
| 明确 Single APK / Split APK 范围 | 单 APK 改造入口拒绝 Split；只读提取可保留全部成员。已配好集合支持身份/签名/依赖预检和同会话提交，历史 Android 11/15 记录保留。当前 OPPO 与 Pad 实测不兼容的安装器组合已明确禁止集合提交和继续，保留预览/提取，不伪装为集合安装成功。[范围与门禁](apk-set-installer-compatibility.md) |
| 应用、任务、结果、Skills、我的主页面 | 已接入原生工作台四项导航，复用应用、任务结果、Skills 及系统权限入口。按应用名或包名筛选、提取和 Split 拦截已在 Android 15 模拟器复验。OPPO 已从工作台应用列表正向选择自有夹具。[工作台证据](standard-candidate.md#appforge-工作台导航) · [F01 搜索](sprint-1.md#f01-已安装应用搜索) |
| 原包保全、计划审批、状态分离 | 已验证原包摘要不变、批准与取消、签名和安装回执。独立候选已复验结果分项，并接入与安装回执绑定的人工验证。安装失败状态码与脱敏导出已通过 JVM 验证。E01 已核对真机安装产物、双包效果和成功回执。ColorOS 明确失败回调仍待验证。[结果页与人工验证](standard-candidate.md#人工运行验证) · [F05 失败回执](sprint-1.md#f05-系统安装失败回执) |
| 异签名覆盖风险提示和原版保全 | 旧候选有系统拒绝及原版摘要对照。独立候选已复验预检拦截、数据风险提示和只保存签名产物。[冲突证据](standard-candidate.md#安装前冲突检查) · [保存证据](standard-candidate.md#仅保存签名-apk) |
| 受限、监督、完全访问三态 | 受管任务已独立于 FULL/Web，OPPO 默认受限下完成真实确定性分析取消、审批后构建/签名，以及真实 DeepSeek 规划和构建/签名。原版及已安装共存包保全。SDK 白名单、越界、通用执行和撤销负向通过；单任务全局授权恒关闭。最终候选 `2840901c…` 的同一模型任务系统安装、双包冷启动效果、十阶段日志及三态/退出/冷启动已在 OPPO 通过；源码与协议实验不能外推其他设备及任意脚本隔离。[实现与证据](restricted-harness.md) · [已有探针](standard-candidate.md#三种访问模式回归) |
| 从 ClawHub/GitHub 获取、安装、管理并由 Harness 加载 | 模拟器完成真实 ClawHub 在线链路和启用、停用对照。OPPO `3bf35552` 已完成 `steipete/weather@1.0.0` 在线获取，以及 `reallychenchi/DSHA@0a80669cc8d32b500b53974914ead371134278d3` 的固定提交导入、ZIP 审核、启用、Harness `APPFORGE_SKILL_ZIP_LOADED` 和停用、冷启动受限回归。[Sprint 2 记录](mvp-exec-plan.md#sprint-2-github-固定提交导入) |
| 生成 Skill/Recipe、导出、发布及跨设备获取 | 本地生成与导出、OPPO → Pad 5 导入和实际执行已通过。接收端用独立本地签名完成系统安装与效果验证。F08 已在 OPPO 用真实 DeepSeek 提炼说明/标题，验证审查、取消、保存、冷启动、ZIP 导入及复用签名；Recipe 仅标题变化。[AI 提炼证据](skill-synthesis.md) 作者账号、公开发布和公开版本获取按用户最新决定延期，不标记原完整 DoD 通过。[双真机证据](mvp-exec-plan.md#oppo--pad-5-本地-zip-复用) |
| 发布前私密扫描和逐文件审查 | 已验证草稿保存、敏感内容拦截及导出摘要。Android 11 模拟器核对两种发布范围的逐文件预览，模拟上传逐字节匹配同一计划。最终确认页和真实提交仍待作者授权后复验。[草稿验收](mvp-exec-plan.md#sprint-3-草稿与本地导出) · [发布预检](mvp-exec-plan.md#sprint-3-clawhub-发布预检) |
| 全量日志脱敏导出，失败和取消保全输入 | 已验证任务阶段、安装回执及 AppForge 操作诊断导出。Android 15 模拟器从受限模式导出日志，独立复核来源 APK、Skill 版本、阶段间隔及产物 APK 的包名、文件摘要和证书摘要。已签名 Recipe 任务的获批资源改动与审核摘要一致。失败构建保留获批改动和失败码已通过 JVM 回归。Skill 文档错误码和归档管理事件已纳入，离线模拟器核对了取消、切换、回退、卸载与导出事件。[Skill 管理操作日志](mvp-exec-plan.md#sprint-2-版本审查回退与卸载)当前非调试候选已复验分析失败日志的取消保存、成功导出和字段脱敏，并在模拟器从审批后重建失败的任务导出获批计划、失败码与保全输入的 ZIP。发布操作事件已纳入脱敏导出，离线模拟器验证本地预检事件的预览和实际保存。集合安装状态也已纳入导出，离线模拟器核对主动结束、系统取消、成功回调、独立成员校验和重复拦截。[集合安装操作日志](sprint-1.md#已配好-apk-集合的系统安装) 确认前中断已有当前 OPPO 证据；2026-11-23 OPPO 新 Reader 与独立签名源任务均各有 13 次真实工具调用的退出码、输入/工具摘要和版本，以及同任务原生签名/安装/效果，产品脱敏 JSON 已经审核、保存、读回和宿主独立核对；旧任务不补造这些记录。其他日志来源及安装完成后丢回调场景仍待核对。[发布操作日志](mvp-exec-plan.md#sprint-3-clawhub-发布预检) · [任务日志](sprint-1.md#f11-脱敏任务日志导出) · [重建失败日志](sprint-1.md#f04-重建阶段错误) · [Skill 日志](standard-candidate.md#skill-日志和已安装-split-回归) |
| 至少 10 个端到端用例记录和设备矩阵 | 本页包含 E01–E10 与设备矩阵。ClawHub 与 GitHub 在线正向获取均已有 OPPO 证据，本地 ZIP 的 OPPO → Pad 5 复用也已通过。E07 的公开发布与公开版本获取按最新范围延期；其他环境缺口见上表。 |

# AppForge MVP 执行台账

[PRD v0.1](../../doc/DSHA_AI_App_Modifier_PRD_v0.1.md) 是需求基线。以第 9 节各 Sprint 的退出条件、第 11 节公开内测 DoD 和第 8.3 节 E01–E10 记录验收。阶段验证保留候选版本、设备、产物摘要和实际结果。[端到端用例与设备矩阵](acceptance-matrix.md)

## 当前范围调整（2026-11-18）

用户决定暂不授权 ClawHub 作者账号，公开发布 Skill 先延后。本轮不继续作者登录、公开提交、平台回执或从本轮公开版本跨设备获取的联测，这些内容不作为本轮本地闭环的退出门槛。已有代码和历史证据保留，不把延期写成已完成原 PRD 的 F09、E07 或公开内测 DoD。

继续完成：单 APK 改造、计划审批、签名与系统安装、原版保全、三种权限模式，以及本地 Skill/Recipe 生成、编辑、扫描、导出 ZIP、导入和实际复用。ClawHub/GitHub 的只读获取保留，不需要作者账号。跨真机复用改先验证 OPPO 导出 → Pad 5 导入执行；公开发布另行恢复时再进行账号授权和提交确认。Split 的实际 ROM 限制仍需明确展示与留证，不通过降低单 APK 验收要求来回避。

## 阶段与下一步

- 2026-11-19，Reader v7 已在 OPPO 受限模式完成通用本地扫描、发送前取消、待审核冷启动恢复、实际 DeepSeek 规划、显式审批、构建/签名、系统安装、两版冷启动效果及同任务脱敏日志导出。任务 `1013763b…` 只把广告常量方法改为 false，正文保留；产物 `64e17198…`、版本 7、原本机证书。安装回执固定目标缺口先复现后修复，48 项定向回归及 Standard/Low 相应软件检查通过，最新 QA `63031165…` 同签名更新后原应用和夹具保全。ColorOS 原始回调为 0，真实安装件匹配后记 `INSTALLED`，ADB 观察两版后记录 `EFFECT_PASSED`；日志摘要 `d85e3570…` 绑定同一计划、十二阶段和安装/效果回执。下一步接入通用 Recipe/草稿/文档导入，补逐工具日志与已授权临时用户签名恢复；最终候选还需权限回归。[当前证据](generic-apk-analysis.md)

- 2026-11-18，F03 Android 三阶段协作者及通用签名已接入，候选 `59e917d6…` 同签名更新 OPPO，原 UID 与两份既有夹具保全。独立真机审计的 32 个短屏弹窗、184 项检查通过；复现并修复输入高度、默认上下留白和 Spinner 触摸尺寸问题，取消不再依赖已变化/丢失的工作文件。真实 SDK 七场景本地模型协议实验通过，Reader v7 宿主共存重建及生产 Java 合同通过。Reader 原版安装现停在系统锁屏身份确认，已发具体步骤，未读取密码或重复提交会话；等待完成后继续真实模型与双包效果。通用 Recipe/草稿/导入、逐工具回执和临时用户签名恢复尚未完成。前条“尚未接入 Android”仅描述首段历史。[当前范围](generic-apk-analysis.md#android-接入与短屏回归2026-11-18)

- 2026-11-18，F03 通用扫描/结构化补丁完成首段宿主验证：第二个自有 Reader 包名不同、版本 7，真实 Apktool/JADX 解码、Smali 常量/文字补丁、重建及重解码检查通过，正文开关、资产和原件保全。12 项分析、12 项补丁、真实 JADX 配置 8 项检查及 19 项原生回归通过，Standard AppForge 构建/Vital 通过。确认 Java `user.home` 会绕过单独的 `HOME` 目录设置，已为受管工具增加任务独立配置；OPPO 当前 QA `f4ee8d90…` 的受限任务 `e71b841c…` 审批后签名并仅导出，产物 `2850692f…` 独立检查通过，冷启动受限与十阶段保留，原版和已安装共存版保全。新增 Python 合同尚未接入 Android 通用入口/模型/签名/Recipe，F03 仍未完成；具体范围、限制与下一步见 [通用 APK 分析](generic-apk-analysis.md)。没有使用模拟器，未创建/切换临时用户。

| 阶段 | 当前证据 | 需要补齐 |
| --- | --- | --- |
| Sprint 0 | OPPO 上已完成工具链和权限验证。按用户确认的口径，ADB 用于准备、UI 自动化和取证，App 及工具链不依赖 ADB。见 [Sprint 0 证据](sprint-0-evidence.md#sprint-0-退出验证)。 | 在最终候选包回归权限。 |
| Sprint 1 | OPPO 已完成应用列表选包、审批、Harness 改造、签名、首次系统安装和双包冷启动，并完成[无调试的同签名共存更新及效果回归](standard-candidate.md#oppo-e01-无调试正式回归)。F02 本地单 APK、E04 失配、E05 取消与中断、F04 改名及 F11 脱敏日志均有独立记录。见 [Sprint 1 记录](sprint-1.md)及[断网回归](standard-candidate.md#无默认网络的首启回归)。 | 真实模型 APK 闭环与本地跨真机复用已通过。十阶段记录及同任务安装/效果/导出已通过；已对实测不兼容安装器增加集合安装前拦截；确认前中断已通过，安装完成后丢回调和明确失败仍按独立项跟踪。默认受限受管通路已在 OPPO 完成，通用分析和工具回执仍待补齐。 |
| Sprint 2 | 本地 ZIP 预检、启用/停用、版本审查、回退和卸载已接入。ClawHub 与 GitHub 下载进入同一 ZIP 审核。Android 15 模拟器已从 ClawHub 在线获取固定版本，审核并启用后由 Harness 读取，停用后再次不可见。OPPO 已完成 ClawHub 在线获取和自有 GitHub 固定提交导入、启用、Harness 加载及冷启动受限回归。应用详情可发现已启用的 Recipe，精确匹配时可进入 Harness 审批流程。独立候选已复验本地 Skill 实际读取及 ZIP 脚本审批后执行。 | 继续扩展受管 Recipe 类型和候选版本重新分析。E08 已在独立非调试候选复验。 |
| Sprint 3 | OPPO 重新导出已验收任务的 Skill/Recipe，Pad 5 通过系统文件选择器审核、启用、Harness 加载和精确匹配，独立审批、签名、首次系统安装和双包效果均通过；冷启动保留任务与 Skill 状态，停用后 Harness 不再读取。[双真机本地复用](#oppo--pad-5-本地-zip-复用) | 本轮本地双真机复用通过。作者授权、公开发布和公开版本获取按最新范围延期，恢复时见[设备码与发布验收](#sprint-3-clawhub-设备码授权)。 |
| 公开内测 DoD | F10 已接入监督模式、固定诊断命令、已启用 ZIP Skill 的脚本，以及受管 ToolRuntime 的手输和模型命令逐次审批。F11 已在 OPPO 验证脱敏任务阶段、安装回执和操作日志导出，以及当前 AppForge 操作诊断的确认清理。E01–E10、现有设备证据及第 11 节的逐项状态已汇入矩阵。 | 默认受限真实白名单分析/构建、最终候选三态及同任务安装/效果已在 OPPO 通过；继续通用分析、工具回执及签名恢复。真实 DeepSeek 会话已有证据，其他日志来源和兼容性缺项继续跟踪。工作台四项导航和 OPPO 已安装应用正向选择已验证。 |

## 当前检查点

- 2026-11-18，最终候选 `2840901c…` 已完成正常退出后的冷启动以及安装/效果回执再读取，仍为受限，任务与 `EFFECT_PASSED` 保留。F10 代码、宿主协议/边界测试和 OPPO 实测见 [受管任务](restricted-harness.md)。后续顺序恢复为 F03 通用分析 → F11 逐工具回执，同时完成已授权的 F05 临时用户签名恢复。全新用户的首次受限部署和 Pad 当前源码回归仍应分别留证；不将已有环境的更新试运行当成首次安装证明。
- 2026-11-18，F10 默认受限受管任务在 OPPO 完成同任务闭环。最终源码 QA `2840901cc9224704d64acc62b5885e8019b4839ca4087a7161d55768c4e3f8b6`，真实模型任务 `e9ca2a42-6bf1-49a1-be82-3594a5db2298` 的安装件和签名产物均为 `f70dd2ee…`，原版 `1f99c78a…` 保全。ADB 冷启动对照正文与横幅后登记同尝试 `EFFECT_PASSED`，完整 JSON `e42a4ed5f90c05af951cbb6709523b82e9b40acec0b233585c14eeb36f02dc25` 保留十阶段、DeepSeek 来源、安装和效果。最终候选三态/单次批准/退出/冷启动通过，UID 与首次安装时间保全。补 FULL 首次准备合同及默认 Agent 入口的回归分别通过。F10 本台自有夹具通路完成，不外推其他设备或任意代码沙箱。[记录](restricted-harness.md) 下一步按既定顺序补 F03 通用分析/受支持补丁、F11 逐工具真实回执和 F05 跨真机签名恢复；临时用户已获授权，目前仍未创建或切换，公开发布继续延期。
- 2026-11-18，F10 受管入口实现及初步真机验证通过：受限下真实资产维护/试运行后返回原生工作台，确定性分析取消与审批后签名分别有证据，签名产物 `9b5a2f4f…` 尚未安装，原版及 `472d0473…` 保全。最终源码非调试 QA `9371a777b0df313ca3288493cb0fec626062ba577417aa9e598efd3e1ba88901` 已更新 OPPO，冷启动受限，真实 DeepSeek 任务 `e9ca2a42-6bf1-49a1-be82-3594a5db2298` 已规划并进入批准后的构建。SDK 白名单/越界/撤销实验通过；32 项原生回归零失败/错误、1 项按配置跳过，普通首次启动/收尾 32 项及前台恢复 3 项（2 跳过）分别通过，Standard AppForge 构建/Vital、普通 Low 编译/Vital 通过。布局审计确认并修复导航 2 像素裁切后，8 组/96 项通过。仍需完成最终模型任务签名、安装/效果、日志、三态和冷启动。详细边界、失败与证据入口见 [默认受限受管任务](restricted-harness.md)。临时用户已获授权，尚未创建或切换；公开发布延期。
- 2026-11-18，复核历史用户回复，已明确授权在 OPPO 与 Pad 各创建、切换和清理本轮临时测试用户。下方“许可待回复”仅为旧检查点，不能覆盖这条授权；截至本条尚未创建/切换用户。F10 实施中：复用单任务原生许可与固定 Runner，许可恒为 `globalAllow=false`，不启动通用 Web；单独开放受管 APK 页面，模式变化取消活跃任务，环境准备仍走既有维护事务且返回原生工作台。正在运行锁定 SDK 工具边界测试、原生回归及构建，尚未宣称真机通过。
- 2026-11-18，已知集合安装器限制已接入前后端并在两台主 QA 验证：候选 `72aeffc31abe1b1982305de8f0f4b78a8a77fba38a268965ac320dd02ae82fc2`，OPPO 有效三成员、Pad 有效二成员预览可用，但提交/继续禁用且点击不产生新页面。OPPO 独立审计完成 8 组布局及 FULL 后端提交/确认拒绝，无新会话；Pad 审计包被 MIUI 拒绝，仅记录主 QA 验收。9 项单测、构建/Vital 和普通 Low 编译/Vital 通过。当前单 APK 产物、旧回执、OPPO AI 草稿及 Pad 签名均保留。[兼容性记录](apk-set-installer-compatibility.md) 下一步优先补 F10 默认受限下的真实分析/构建，不能把已有固定探针当成该要求完成；签名恢复的临时 Android 用户许可仍待回复，未创建/切换任何用户。
- 2026-11-18，当前 QA `bd3e8e99…` 已复验 ColorOS 确认前中断：任务 `a566db00-c308-44b4-bc2e-b748a2de68f7` 进入厂商安装页后终止候选，关闭取消引导页并清理候选任务栈重启，回到受限且回执仍待确认；主动核对为 `UNCONFIRMED`，未重开安装器，无虚构系统返回码。三包 APK、UID、首次安装时间及更新时间与基线一致。系统选择器保存的脱敏 JSON `d04ebb6aa518170c2b57c61d0f67b127d94d2c4a943e5d7362f7473616bfd2a8` 保留十阶段、新 Skill ZIP 版本及该回执。证据在 `build/appforge/install-final-regression-20261118/`。安装完成后丢回调和明确系统失败仍单独跟踪。临时 Android 用户申请仍待明确答复，未创建或切换用户。
- 2026-11-18，F08 真实 DeepSeek 提炼、发送前取消、候选取消、完整文件审查、显式保存、系统 ZIP 导出及本地导入复用均通过。最终 QA `bd3e8e99…`；ZIP `a60dadce86a60a5165d1c829766eb29649b5a00b20b5143d6fe02fcf415cc810` 与审查/保存文件相同，Recipe 仅标题变化。启用后 Harness 加载并精确匹配，新任务 `a566db00-c308-44b4-bc2e-b748a2de68f7` 审批后签名产物 `565f0a32…`，未发起新安装。停用后不可见，正常退出 DSH 后终止候选并冷启动受限，原任务的 AI 来源及两文件逐字节保留。原版和已安装产物 `472d0473…` 保全。详细失败、修正和覆盖边界见 [F08 记录](skill-synthesis.md)。下一步补当前 ColorOS 明确失败/中断回执，以及独立测试签名身份的备份恢复；公开发布继续延期，完整 PRD 尚未收尾。
- 2026-11-18，F08 首个真实请求明确返回 `APPFORGE_MODEL_OUTPUT_LIMIT`，原 `SKILL.md` 逐字节保持（584 字节）。锁定 SDK 默认启用推理，1024 token 的共享预算不足；仅提炼调用显式请求 4096 token，正文仍限 3000 UTF-8 字节，原 APK 规划保留 1024。36 项 SDK 回归再次通过并断言两种预算、单次请求及拒绝工具。新候选 `bd3e8e997b251393b98192d08bb8b800b55e9c45365c7762628f79c23ac3c9b2` 已同签名更新 OPPO，等待正常 DSH 启动后复测。此前误选正式 Release 构建被 E7E3 密钥门禁拒绝，随后正确 AppForge 构建/Vital 通过；普通 Low 编译/Vital 通过。发布密钥和生产应用未改动。
- 2026-11-18，F08 AI 提炼已完成原生候选、受管单回合与来源保存实现。短屏实测发现双系统按钮在 1.3 倍字体下堆叠裁切，发送/保存改为滚动正文内操作，底部保留取消。OPPO 独立合成审计包 `74ea02ab78546763d22e043783f82ac5cae0d208d3f76f0e5cfbcd7bba52e1f0` 的中英文、日夜、320×400 dp、1/1.3 字体与发送范围/候选两页共 16 组通过（96 项样式、48 项居中、最小对比度 5.904）。首轮坐标检查误差与真实裁切失败均保留。11 项相关原生测试及 36 项锁定 SDK 测试通过；当前源码最终候选正在构建，真实模型、确认保存、冷启动和 ZIP 复用仍待验收。主 QA 保持上一十阶段候选，未以审计包代替产品验收。
- 2026-11-18，用户完成设备确认后，十阶段任务 `57967dd8-e71a-4905-85f9-647fb63a8eeb` 的系统安装、双包冷启动和横幅对照通过，原版 `1f99c78a…` 保全，新安装件与签名产物均为 `472d04733cbccb8463f95badb14b2f86beb003d1561804fc7f89e48be61d6400`。独立复核签名、16 KiB 对齐、广告资源 false 及 DEX 与原版一致；同一回执 `INSTALLED` / `EFFECT_PASSED`，最终读回 JSON `2c6fe6b03a3564a642fd2bb02281bc67f8f2359e375051534599abce53b695fa` 包含十阶段和该安装回执。正常退出完全访问及 DSH 后冷启动受限，十阶段和效果回执保持。设备确认已解决，下方等待条目为历史。F08 AI 提炼代码正在实现，已加入无工具模型候选、明确发送范围、保存前事实/编辑快照校验及原子来源记录；真实模型和布局尚未验收，不能将实现中内容写成完成。
- 2026-11-18，十阶段模型任务 `57967dd8-e71a-4905-85f9-647fb63a8eeb` 已从系统选择器保存 JSON，宿主读回 SHA-256 与原生核对一致，为 `878ad51bfb1e35f6cbb4552e3a3b44d37c9cb374ecc7d25bf19d8f10a6e2befd`。已核对十阶段顺序/耗时、DeepSeek 来源、审批摘要、本机证书及输入/产物绑定。随后发起原共存版同签名更新，ColorOS「重新安装」后进入设备密码确认，已请求用户完成；当前安装件仍为上一产物 `034b6c6b…`，不能声明新产物已安装。保留请求，等待期间只核对包摘要和窗口组件，不截屏或读 UI 层级。用户完成后先核对 `472d0473…` 安装件，再补同一回执的运行效果和最终日志。
- 2026-11-18，细分阶段软件验证通过：10 类 61 项零失败/错误/跳过，补充新 PLAN_READY 冷取消恢复断言后单独复跑通过；Standard AppForge 构建/Vital Lint 与普通 Low Release 编译/Vital Lint 通过。候选 `5aec26c39e28212bbb47910749b83e8af72486f9e84bb2754bd7292fa2fe2bf0` 已同签名更新 OPPO，旧模型任务原四阶段及安装回执保留。受管更新完成并正常启动 DSH，新任务 `68ff97cf-6249-47fd-a6a0-d6d3b7f2463a` 在 PLAN_READY 显式取消并保全输入；真实 DeepSeek 新任务 `57967dd8-e71a-4905-85f9-647fb63a8eeb` 经审批完成全部十个构建阶段，产物 `472d04733cbccb8463f95badb14b2f86beb003d1561804fc7f89e48be61d6400`。正在核对新日志并继续该任务的系统安装；此时安装与效果未验收。原版和既有共存版摘要不变。[阶段契约](task-lifecycle.md)
- 2026-11-18，开始 F03/F11 细分阶段。保留旧 ANALYZING→REVIEW→BUILDING 读写合同，新任务记录已校验快照的实际创建/提取时间，增加 PLAN_READY、APPROVED、PATCHING、SIGNING、VERIFIED。修改/重建以受管 Runner 的固定进度行为准，经现有有界进程收集器的逐行回调实时持久化；只增加可选观察参数，旧调用继续无观察器，不改变启动方式、环境、超时、取消和进程收尾。安装与人工效果继续属于独立安装回执，避免多次安装互相覆盖结论。旧任务不补造时间；细分活跃阶段重启后标记中断，绝不重放批准或安装。验证覆盖旧历史、审批摘要、回调失败、中断、输入保全和真机完整流程；若启动器输入契约变化，重新生成并验证受管描述符后再上机。
- 2026-11-18，F11 模型来源导出已完成实现及真机复验。18 项相关回归通过，日志候选 `d57a1e1c2207e6a8e735fbf91b17d21b3fcbfa2dc70a595c522a8ff4e5ebd1ad` 已同签名更新 OPPO，冷启动受限。同一真实模型任务新导出 JSON 为 `d38e339a0681cb0b81b0f3dcc81fdd54919e6635a8c5b4e6da1ac526ed09c0b1`，与原报告比较仅增加绑定原审批摘要的 `planner: deepseek`，安装及效果证据不变；未重发模型请求。下一步补任务细分阶段的真实持久化，保留旧聚合记录，不能事后伪造阶段时间；再接入 F08 的显式 AI 提炼，最后补 ColorOS 异常回执和独立测试身份的真机备份恢复。公开发布仍按用户决定延期，目标保持进行中。
- 2026-11-18，OPPO 候选 `24b5f467218ca510272e5b233590b16d55044e6dc9d9b85b9ece7bea795fe82a` 已完成实际三态与退出回归：受限/监督拦截越界、错误任务及通用执行，监督取消不执行、显式一次批准成功、再次普通派发仍拒绝，完全访问固定探针成功、退出后再次拒绝。三态 UID 均为 10389，`WRITE_SECURE_SETTINGS` 和设备策略查询均拒绝。确认 DSH 未运行后从完全访问终止候选并冷启动，回到本次会话限定的受限模式。旧模型任务的安装/效果回执及原生加密凭据状态保持，首次安装时间及三份自有夹具摘要保全。正在单独补齐 F11 导出的模型来源固定字段，并回归审批绑定及旧日志兼容。
- 2026-11-18，用户完成 OPPO 设备身份确认后，真实 DeepSeek 任务 `7bdb4881-6013-417e-8587-16a206263d7f` 的系统安装件与签名产物均为 `034b6c6b35e34edc1eda302f5ac01284a9529585d67d6c4f20fe935d261e9e0a`。双包冷启动正文正常，横幅仅在原版显示；原版 `1f99c78a…` 与 DEX 保全。同一回执为 `INSTALLED`、人工记录 `EFFECT_PASSED`，系统保存并读回的脱敏 JSON 摘要 `345bc111d10589b179f81d445059380695d436042da3fcecc1b0e6117c3813ca`。Pad 5 三成员只读提取和单 APK 入口拒绝通过，产品集合安装失败仍独立保留。OPPO 正常退出完全访问后已同签名覆盖最终源码 QA `24b5f467…`，冷启动受限，正在做最终三态回归。下方等待设备确认的条目为本轮历史，不是当前阻塞。
- 2026-11-18，当前源码的 Standard AppForge 构建及 Vital Lint、普通 Low Release 公共代码编译及 Vital Lint 均通过。最终源码 QA 包摘要 `24b5f467218ca510272e5b233590b16d55044e6dc9d9b85b9ece7bea795fe82a`，与已安装 `44946735…` 相比仅补齐 API 使用范围标注；未覆盖手机，保留下面的系统身份确认。新增可从源码构建的自有三成员只读提取夹具及产品集合检查通过，尚未部署。下一步先完成同一真实模型任务的安装、双包效果和日志；再正常退出完全访问后更新最终候选，回归权限，并准备三成员输入验证只读提取。[夹具说明](split-fixture.md)
- 2026-11-18，真实模型任务 `7bdb4881-6013-417e-8587-16a206263d7f` 已完成本地构建、对齐、签名和校验，产物 SHA-256 `034b6c6b35e34edc1eda302f5ac01284a9529585d67d6c4f20fe935d261e9e0a`。AppForge 发起的是既有共存包更新，ColorOS 经同版本确认和自有签名风险提示后进入 `com.android.settings.password.ConfirmLockPassword`，已请求用户在设备完成身份验证。此时原版仍为 `1f99c78a…`，旧共存版仍为 `fdd16bea…`，不能写成安装成功。保留当前安装请求，不重复提交；用户完成后先核对系统 APK 摘要，再验证正文/横幅并在同一回执记录结果、导出日志。等待设备密码输入期间不采集 UI 层级或截图。
- 2026-11-18，错误分类候选 `449467358e89ce6e9215380d23bc1fbd6eed8509d2149185213d7e83c7b4c65a` 已完成 26 项锁定 SDK 模型测试与 Android 定向回归并更新 OPPO。保留原凭据的复测明确返回认证错误；经用户授权，通过已有百度输入法重新保存其测试 Key，恢复微信输入法并正常重启 DSH 后，真实 DeepSeek 规划通过。任务 `7bdb4881-6013-417e-8587-16a206263d7f`，输入 SHA-256 `1f99c78a2ba3d627e41b17f484c00f9efd3f3646d9e930ebfac8fea5795d2dae`，计划 SHA-256 `26cbb4511879cf61d2f8176ddd5457cdd4a058c7dac60f86905239e4b03f62e0`，仅将 `fixture_ad_enabled: true → false` 并使用既有共存包名。已在原生页核对范围并批准，正在本地重建、对齐及签名；安装与实际效果仍待验证。没有硬编码 Key，前两次失败保留，不将宿主接口诊断当成手机正向结果。
- 2026-11-18，真实模型首轮任务 `d90240c8-c330-4acf-8fd6-97af44697d1a` 在 ANALYZING 后返回 `APPFORGE_MODEL_INCOMPLETE`，未审批、未构建，原版保全。用户提供的测试 Key 在同一官方 Anthropic 兼容接口的宿主最小诊断请求返回 HTTP 200（仅用于排障，不替代手机验收）。SDK 已保留稳定的认证/额度/限流/服务错误分类，但当前适配器将全部非完成回合归为 INCOMPLETE。正在透传这些固定分类和输出上限状态，新增真实锁定 SDK 的受控 HTTP 负向回归；不保存服务端 message/cause 或凭据。原手机模型失败记录保留。已通过正常「退出」停止完全访问和 DSH，等待修复候选再复测。微信输入法丢失 ADB 注入的空格/标点，已临时使用本机已有百度输入法完成需求并逐字读回，随后恢复原微信输入法。
- 2026-11-18，前台恢复循环已在 `ForegroundActivity.onActivityResumed` 按访问模式拦截，普通 DSHA 路径保留；凭据保存/清除按钮移入滚动表单，修复短屏系统按钮堆叠裁切。最终独立审计包 `66265d1f0e17cc09e6584b146f99a02b14061accb85adc3e54d13ebaaed70602` 在 OPPO 通过 8 组真实 Android 资源语言、日夜、320×400 与 1/1.3 字体检查。AppForge 配置下 121 项通过/1 项按配置跳过，普通 DSHA 恢复配置下 19 项通过/2 项按配置跳过。非调试候选 `2ef50dd2e23ce4f6bc85fe2896f197e17016e69c28745c09c39d98b913baccf3` 已同签名覆盖 OPPO，UID 与首次安装时间保持。合成凭据的保存、留空保全、冷启动读取、取消清除、确认清除和再次冷启动均通过，测试值已清除。之后用户授权自动配置测试 Key，已通过本机加密入口保存，不写入源码或取证。完全访问下 DSH 已启动就绪，正在从应用列表选择自有广告夹具运行真实模型规划；真实请求、审批和构建结果仍待验证。证据在 `build/appforge/model-key-20261118/`。
- 2026-11-18，用户解锁 OPPO 后，原审计安装会话成功，未重复安装。独立布局仪表启动后卡在等待主线程空闲，JDWP 栈定位到 `ForegroundActivity → HarnessService.ensureRuntimeForeground → restoreRunningWebSession`：受限模式拒绝恢复但完成回调再次进入前台恢复，形成重排循环。正在前台保活入口补同一访问门禁并回归三态；普通 DSHA 路径需保持原语义。只停止独立审计进程，现有 AppForge 和原版数据保留。Pad 新一轮 USB 安装仍返回 `INSTALL_FAILED_USER_RESTRICTED`，没有安装审计包。
- 2026-11-18，连续三轮核对后，当前推进阻塞于用户完成 OPPO 解锁和系统安装确认：原会话 `203072444` 仍 committed/sealed、进度 0.9、`mFinalStatus=0`、`mSessionApplied=false`，独立审计目标包不存在；ADB 安装进程仍在等待。没有取消或重复提交会话。用户完成设备操作后，先核对原会话和实际 APK，再运行凭据布局仪表；随后同签名覆盖非调试候选，先用合成值验证保存/冷启动/清除，再请用户在设备输入真实 Key。真实模型、最终三态回归、ColorOS 异常回执等真机缺项仍保持未验收，公开发布仍按用户决定延期。
- 2026-11-18，真实 DeepSeek 正向联测前发现原生配置缺少 UI 入口：APK 规划和模型命令读取 `ConfigStore` 的本机加密 API Key，网页配置并不会写入该字段。已向「我的」添加显式配置、替换和单独确认清除入口，复用现有 Keystore 存储；相关 119 项回归通过，非调试候选已构建、签名和对齐校验。独立布局仪表及真机合成凭据保存/冷启动/清除待执行：Pad USB 安装受限，OPPO 独立审计包已完整传输并提交系统会话 `203072444`，安装器被锁屏遮住，已请求解锁。继续时先核对该会话/安装结果，不重复发起。真实 Key 只由用户在设备输入，不能写入聊天、截图或设备取证。[凭据入口及当前边界](model-credentials.md)
- 2026-11-18，本地双真机复用通过。OPPO 源任务 `cbeab817-9787-4345-abf2-665330ad6c19` 的组合 ZIP 与 Pad 5 导入归档逐字节一致，SHA-256 为 `34241c7091a7a63fc457f59e6871fd38480ebdaec9995861963de0ad7a1dc71d`。Pad 独立任务 `b4507be1-6900-4b91-a57b-3e3d3e9153e3` 的签名、系统安装和实际效果均通过，接收端本地证书不同于源端。没有转移 APK 改造产物、私钥、账号或运行配置。双端原版保全，详见下文记录。
- 2026-11-18，OPPO 两个独立自有 Split 包名均复现原三成员会话取消、基础包另装。Pad 5 同一集合被其当前 MIUI 安装器在 `SDK_INT <= 34` 的分支拒绝。两者都未通过系统集合安装，不归因为用户操作。原版与共存包保全；只读调查和具体安装器版本分别留证，不改系统、不绕过确认。[E02 记录](sprint-1.md#oppo-e02-集合安装)
- 2026-11-17，用户关闭调试后手工完成 OPPO E01，确认横幅只在原版出现。USB ADB 重连后复核同一任务 `cbeab817-9787-4345-abf2-665330ad6c19` 的审批、签名、系统安装和双包效果，原版、旧共存版和改名共存版摘要保持不变。见 [E01 无调试回归](standard-candidate.md#oppo-e01-无调试正式回归)。后续 OPPO 只用 USB ADB，不启用无线调试，不使用模拟器。
- 2026-11-10，OPPO 从列表选中自有广告原版，经批准、改造和签名到达 `READY_TO_INSTALL`，通过 ColorOS 系统取消安装与首次安装。原版和旧共存版摘要保持一致，同一任务的安装、摘要、回执和双包效果均已核对，任务日志包含 `EFFECT_PASSED`。[首次安装证据](standard-candidate.md#oppo-e01-同一产物首次安装)
- 2026-11-09，以 `appforge/sprint-1` 的 `aca26bf` 为起点。上一候选使用固定夹具的快捷入口，尚未证明从应用列表选择后走完同一条链路。
- 2026-11-13，OPPO F04 真机闭环已补齐。系统安装器在无线 ADB 发起后先显示 ColorOS 风险提示，再要求设备解锁确认。确认完成后共存包登记为 `cn.appforge.sprint1.labelpatched`，安装摘要 `4520de8636ee850ba95f88057568f813f5e495696836c76fb11640acb9903465`，原版 `cn.appforge.sprint1.adfixture` 仍在且摘要 `1f99c78a2ba3d627e41b17f484c00f9efd3f3646d9e930ebfac8fea5795d2dae` 未变。启动共存包后标题为 `AppForge Renamed Fixture`，正文仍显示 `AppForge article`。这项证据只覆盖自有夹具和该 OPPO，不扩展到真实模型服务或其他设备。
- 新实现复用已安装应用选择器，将所选应用快照交给 Harness 和 APK 提取器。Split 继续在选择器拦截。固定配方遇到其他应用时停止在分析前。
- OPPO 已安装并复核 `AppForge-Sprint1-AppList.apk`，SHA-256 为 `4e347a5b1722a6f6cf9ac8f3df4fa6dbb647f3226a396d9afdfe465107c2fcf1`。候选签名与上一版一致，APK 对齐和 13 项定向 JVM 测试通过。真机选中自有广告夹具后显示所选包名，DSH 未运行时提示先启动。选中 Sprint 0 文字夹具时在分析前拒绝。
- 从同一列表入口创建两条任务。取消的任务记录 `CANCELLED`，无改造输出。另一条任务经批准后完成重建和本地签名，进入 `READY_TO_INSTALL`，签名产物 SHA-256 为 `6aa3099ee7d6b22f5723e673dd69baf9e846ef2a7537a44e77421a907b9c3714`。回执保存在本地 `build/appforge/sprint1-app-list-device/`。
- `AppForge-Sprint1-CoexistUpdate.apk` 同签名覆盖安装后，从应用列表重跑审批、构建及签名。ColorOS 确认同版本重新安装，安装 APK SHA-256 与同任务签名产物一致。两版冷启动均保留文章，横幅仅原版显示。两个包的首次安装时间分别保持不变，见 [同签名共存更新证据](sprint-1.md#同签名共存更新)。
- 后续补齐 Sprint 1 剩余异常路径。同时从本地 Skill ZIP 安全预检开始推进 Sprint 2。
- 2026-11-18，用户授权增加 Xiaomi Pad 5 `3aad7953` 作为接收端，OPPO `3bf35552` 作为源端，均通过 USB ADB 和自有夹具测试。MIX 2S 曾获授权，但实测 Android 10/API 29 低于候选最低要求，未安装；用户随后明确改选 Pad 5。账号授权与正式发布仍分别确认，不操作其他设备。

## PRD 待完成的实现与验证

- F03/F04 的 E01 保留 Harness 的离线确定性夹具计划。应用页另提供自有夹具的 DeepSeek 规划入口，确认数据范围后把结构化模型结果接入同一原生审批与构建流程。计划校验和受管重建失败共用 0–2 次重新规划预算，新的计划仍需批准。非去广告修改已在 OPPO 完成自有夹具改名闭环。真实 DeepSeek 的规划、审批、安装和效果闭环已在 OPPO 通过；真机重建失败后重新规划仍待验收。[F03 重新规划](sprint-1.md#构建失败后的限次重新规划) · [名称替换](sprint-1.md#f04-自有夹具名称替换)
- F05 已接入用户主动创建、保存和恢复加密改造签名身份。Android 11 模拟器仪器测试验证后端恢复，实际界面验证创建、系统文件选择器保存和读回，并用该证书完成去广告 E01 回归。Android 15 探针验证同证书更新和异证书拒绝。正向恢复界面和跨真机恢复仍待验。[F05 签名身份验证](sprint-1.md#f05-签名身份备份与恢复验证)

- F03/F11 新任务细分阶段已实现并在 OPPO 的真实模型、安装和效果闭环通过；旧聚合记录保持原样，不补造时间。详见[阶段契约](task-lifecycle.md)。其他日志来源和异常回执仍按矩阵分别跟踪。
- F08 已在确定性 Skill/Recipe 生成基础上接入真实 DeepSeek 说明与标题提炼，OPPO 验证审查、取消、保存、冷启动、导出和本地复用。执行操作继续受原生 Recipe 约束；本轮仅延期 F09 公开发布。[实现与真机证据](skill-synthesis.md)

### F08 AI 提炼下一步

- 复用已验证的 `runModelTurn` 和本机加密凭据，新增独立的草稿提炼协作者，不向 HarnessController 或 APK 改造器添加生成职责。一个提炼请求限一个无工具模型回合，不自动执行模型给出的命令。
- 原生草稿页新增显式入口，发送前逐项展示必要事实：自有夹具包名/版本、已批准资源变化、固定工具版本及实际验证等级。APK、私钥、凭据、任务 ID、个人路径、历史日志和用户已有补充笔记不发送。
- 远端只整理说明和 Recipe 标题，Recipe 的目标身份、前置条件、操作及验证结论继续由本地证据生成。返回先做结构、长度和现有私密扫描，逐文件预览；明确确认后才保存。取消、网络失败或返回非法内容不覆盖旧编辑。
- 保存前重新核对任务、当前验证事实及原编辑快照，拒绝模型等待期间已改变的基线。生成来源及事实摘要与编辑原子保存，后续手工修改保留清楚的来源语义，不静默标作模型原文。
- 验证锁定 SDK 的受控服务正负向、旧草稿兼容、并发修改与取消；布局沿短屏/中英文/大字体要求验证。真实 DeepSeek 提炼使用已授权真机与自有任务，确认扫描、导出和本地导入复用，不恢复公开发布。

## E02 已知安装器不兼容拦截（2026-11-18）

当前非调试候选再次复现 ColorOS target22 两成员集合：原会话状态 3，系统另装基础包，无拆分；负向目标并未产生明确失败回调。记录为 `UNCONFIRMED`，不篡改为失败或成功，保留新自有夹具，不卸载。当前前端解析为 `com.android.packageinstaller/.InstallStart`，关联 `com.oplus.appdetail` 当前版本 52703/5.27.0，Android API34；Pad 当前解析为 `com.miui.packageinstaller` 55402/5.5.4.0.2，已确认其 API≤34 分支拒绝集合会话。

在提交前和打开已有确认前，按实际解析的安装器前端、关联包版本及 API 拦截这两个已证明不兼容的组合。未知版本继续原有检查/系统确认/逐成员核验，不按厂商名禁止全部设备。只读预览/提取、单 APK、已存回执及结束旧会话保留。UI 显示具体原因且禁止提交/继续；后端重复检查，防止仅禁用按钮而可绕过。纯逻辑单测覆盖相邻版本、其他前端和 API 边界，再用两台真机核对当前组合、按钮、无新提交事件及原包保全。

## F10 默认受限业务能力缺口（2026-11-18）

对照 PRD F10，默认受限应能使用封装的白名单分析/构建工具。本轮实施前，真实入口 `AppForgeHarnessJob.begin()` 强制 `allowsWorkbench()`（仅 FULL），分析/构建又经 `requireHarness()` 要求通用 Web 运行；原生工作台也按 FULL 禁用分析入口。受限 `AppForgeAgent` 仅注册 `appforge_inspect_apk`。因此已有权限探针及完全访问 E01 不能证明默认受限下的业务流水线完成。

本轮采用的修正：为固定 Runner 的受管任务建立独立准入，核对受管环境就绪而非要求通用 Web 启动；沿用当前快照、精确匹配、原生审批、固定工具、签名与系统安装回执。分析/构建在受限和监督模式也应可用；通用终端、Web、任意 Shell/第三方脚本继续沿现有完全访问或逐次审批机制。不得简单放开 `allowsWorkbench()` 或恢复默认通用执行。执行前审查 Runner 注册工具、任务工作目录、安装环境门禁及退出/取消归属，覆盖受限业务正向、越界/通用执行负向、模式切换、旧任务、完整模式和普通 DSHA 回归。

### F10 实施与验收清单

1. 固定当前安装器限制候选与矩阵。审查锁定 SDK 的 `ToolRuntime`/原生许可路径，先证明独立受管 Runner 仅暴露固定分析/构建及 Skill 正文读取工具；不得通过伪造 FULL、扩大通用工具授权或启动通用 Web 来让受限测试通过。
2. 为受管 APK 任务建立独立准入与本地环境就绪检查。修改 `AppForgeHarnessJob.begin/requireHarness` 及调用它的原生页面；保留原快照、审批摘要、任务换代、错误/取消/超时和签名校验。不要全局替换 `allowsWorkbench()`，终端、桥、社区脚本和扩展命令维持原权限边界。既有 FULL/运行中 Web 场景也要回归，不能默默缩小支持范围。
3. 首次安装的受限页提供真实工具环境准备入口，复用现有 Onboarding/InstallRepository 的资产与事务检查，不伪造解压或就绪标记。已初始化设备不需要先启动通用 Web；缺失/损坏/待维护环境应快速报明确错误并提供准备入口。模型请求仍单独展示发送范围并验证凭据。
4. 白名单构建保留计划审批；签名产物的系统安装仍单独确认。未知工具、越界路径、未经批准构建、社区脚本及通用 Shell 不能因受管准入而获权。
5. 用 OPPO 当前主用户和自有夹具验证默认受限下分析→审批→构建/签名，确认未启动通用 Web/终端/桥或变为 FULL；模型规划和无网络的确定性 Recipe 分开验证。安装阶段需要系统身份确认时发具体步骤，保留原版。再回归三态、一次性审批、退出与冷启动、旧任务/草稿/签名，记录精确候选。
6. 默认受限完整流程完成前，F10 不算全部满足。F05 跨真机签名恢复仍需首次签名环境。临时 Android 用户已获明确许可，仅对本轮创建回执绑定的用户执行测试和清理。

## F03 通用分析与 F11 工具回执缺口（2026-11-18）

### F03 实施拆分（基线 e2277a33）

Android 接入续段（基线 `a0ed5a99`）：新增 `appforge-general-harness.mjs` 的 scan→plan→build 三阶段，scan 完成后必须先审核实际模型数据，再请求模型，随后单独审批构建。通用合同 v2 绑定完整目录、原生版本及派生共存身份；相对组件名保持原类，Provider/共享 UID/自定义权限未有完整引用证明时明确拒绝。新增独立原生协作者，复用现有单任务协调、取消、历史、系统安装和本机签名；不能另起一套忙状态导致历史误判中断。通用签名使用完整 ZIP 流式比较，不放宽旧夹具的三成员/版本 1 合同。ANALYSIS_READY 是可重开、无网络自动重放的稳定状态，模型生成和构建的审批仍在当前进程内有效。Recipe、草稿与日志继续按新合同逐项接入，全部完成之前不宣布通用闭环退出。

1. 增加独立的有界本地分析器，读取已校验 APK、Apktool 解码目录、Smali 与 JADX 可读输出，产生 Manifest/资源/DEX/SDK 特征及带来源摘要的候选。候选来自实际结构和引用，不按包名或广告关键词直接改包。原始扫描与可发送给模型的摘要分开，代码/资源中的敏感内容不进入模型摘要。先用不同包名、版本和代码结构的第二个自有夹具、畸形/越界输入及实际工具输出验证。
2. 新增结构化操作合同，至少覆盖资源布尔值、资源文字和受约束的 Smali 常量布尔方法修改；每项绑定原值、唯一匹配和源文件摘要。AI 只选择已分析的候选与期望值，不返回 Shell/路径/任意脚本。重建前后重复检查，支持范围不足时报告具体原因，不直接移除 SDK。共存包名及组件引用由原生/受管规则计算，不能由模型选择任意覆盖目标。
3. 把通用分析与补丁接入现有任务的审批、取消和限次重新规划。APK 签名须接受经过绑定的包名/版本及完整 ZIP 载荷，保留旧夹具严格校验入口；不能只删掉原包名/版本/ZIP 数量检查。Recipe、草稿/AI 提炼及脱敏日志同步支持新合同，旧记录不迁写或补造事实。
4. OPPO 默认受限下以第二个自有广告 APK 验证真实模型、结构化审批、资源或 Smali 修改、签名、系统安装、双包效果和本地 Skill/Recipe 复用。原版及既有共存包保留，不用模拟器。随后继续 F11 逐工具回执和已授权的 F05 真机签名恢复；没有通用闭环证据前仍标记 F03 未完成。

- F03 当前真实模型链路仍是技术夹具实现：`AppForgeHarnessJob.analyzeInstalled` 在提取前拒绝非 `SOURCE` 包；`AppForgeHarnessDialog.supportsFreshAnalysis` 只接受该夹具版本 1；Runner 的 `checkIdentity`/资源与 DEX 特征也固定。已有 E01 只证明自有样例，不证明 PRD 所需的“无匹配 Recipe 时进入 AI 深度分析”通用入口。默认受限通路之后应拆出通用清单/资源/DEX 分析及受管结构化补丁，不再以包名是否为夹具决定能否分析；只有实际满足前置条件的受支持操作才执行，其他情况给出具体不支持原因。用不同包名/资源名的第二个自有单 APK 验证，不使用第三方商业包，不宣称任意 APK 均可改造；同步扩展 Recipe 匹配及 F08 草稿到新增任务类型，旧配方和任务继续兼容。
- F11 当前导出包含阶段与稳定错误码，Runner `run()` 仅返回 `execFile` 的 stdout，没有持久化逐工具真实退出码；Recipe 工具版本仍是声明，缺少独立任务绑定的实际版本/输入证明。需要保存绑定 Runner/工具输入摘要、实际开始/结束及退出/取消结果的有界脱敏工具回执，并接入导出。旧任务缺少回执时保留未知，不能补造 0 或事后套用当前版本。现有 JSON 成功导出不能替代这项字段级验收。
- 后续顺序：默认受限受管任务 → 通用分析和受支持补丁 → 工具回执/日志与最终矩阵。F05 的环境许可和可独立完成的验收继续并行推进，公开发布保持延期。以上未完成前不声明原 PRD 或本轮 MVP 已完成。

## F05 剩余真机验证计划（2026-11-18）

1. 现有 OPPO 与 Pad 已各持有设备专用签名，安装的改造包证书不同。产品禁止导出 Keystore 私钥，也拒绝恢复与已安装改造包不兼容的新身份；不得为验证而删除旧签名、卸载既有包或降低保护。
2. 正向备份/跨设备恢复需要两个首次签名环境。两台手机均报告最多支持 4 个 Android 用户。已获明确授权，可各新建一个仅供本轮签名测试的 Android 用户，使用同一非调试 QA APK；主用户的应用、数据、签名和权限不动。不授予 Root，不使用模拟器，不转移现有签名。
3. 在 OPPO 新用户通过产品 UI 创建新的可备份测试身份，密码仅进入测试进程内存和安全输入，不写日志/仓库。验证密码弹窗 FLAG_SECURE，系统选择器保存后读回摘要；仅传输该新身份的加密归档到 Pad 新用户。
4. Pad 通过产品 UI 先验证错误密码拒绝且身份仍空，再用正确密码恢复。两端显示的证书应相同；冷启动后保持，签名产物证书须与恢复身份相同。目标包只用自有夹具。此步骤不更改主用户的设备专用证书。
5. 新用户创建/切换及最终删除本轮临时用户已获明确许可；测试用户 ID 必须从本次创建回执绑定，绝不作用于 0 或已有用户。若 ROM 拒绝这些系统操作，保留限制，继续其余验收。
6. 独立推进当前主用户的 ColorOS 安装取消/中断回执：仅对已签名自有新任务发起可见系统安装，在确认前终止 AppForge，重开受限后主动核对，应保留未确认而不重开安装器，原版和已安装共存包摘要/更新时间不变。另用既有 target22 无代码集合负向夹具观察真实系统拒绝及状态码；集合结果不冒充单 APK Activity 回调。

## 已有权限用例证据

- E09 的受限、授权、退出三阶段已有 OPPO 回执。相同的固定 Shell 探针分别被拒绝、执行成功、再次被拒绝。证据覆盖受管入口和同版本候选的冷启动，最终候选的新安装仍需回归。
- E10 已在同一候选的三个阶段核对 App UID，并观测 Android 对设备所有者专用查询抛出 `SecurityException`。`WRITE_SECURE_SETTINGS` 始终未授予。见 [OPPO 权限回归](sprint-0-evidence.md#oppo-权限回归结果)。
- 监督模式仅开放原生审批，普通终端、Web 工作台及通用派发仍沿用完全访问门禁。原生请求绑定当前任务和命令，批准在启动尝试前消费。见 [F10 监督模式验收](sprint-1.md#f10-监督模式首段)。
- 已在 OPPO 验证已启用 Skill 的脚本逐次审批。归档或投影变化时拒绝；已批准脚本由 Android 隔离 UID 执行。监督工作台也可将用户输入交给受管 ToolRuntime，完成请求、原生审批和结果返回。见 [F10 Skill 脚本](sprint-1.md#f10-监督模式运行已启用-skill-脚本)和 [F10 Harness 扩展命令](sprint-1.md#f10-harness-扩展命令审批)。

## Sprint 2 接入顺序

1. 先实现本地 Skill ZIP 的有界预检、人工确认、版本记录和启用/停用。复用 `SkillDocument` 的 SKILL.md 校验及 `SkillImports` 的当前用户目录解析。预检阶段不向 Harness 公开文件。先验收目录穿越、软链接和同名冲突。
2. ClawHub 使用独立的来源适配器，获取版本元数据和归档后进入同一预检。官方 CLI 有搜索、详情和下载命令，普通 `install` 会直接解包，不能作为面向 Harness 目录的安装入口。GitHub 导入解析所选 ref 的 commit，再按目录和摘要交给同一预检。[ClawHub CLI](https://docs.openclaw.ai/clawhub/cli) · [Agent Skills 规范](https://agentskills.io/specification)
3. 安装、启用和运行分别验收。新增的脚本与权限先展示，更新需显示差异并可回退。以实际 Harness Provider 的加载结果和 Recipe 匹配结果作为执行证据。

## Sprint 2 本地 ZIP 预检

- Skills 页新增独立的 ZIP 入口，沿用系统文件选择器。ZIP 需在根目录包含 `SKILL.md`，附加文件可以放在子目录。限制压缩包 8 MiB、解压总量 16 MiB、每项 4 MiB、最多 128 项，技能正文仍沿用原有 1 MiB 上限。
- 原生预检拒绝越界路径、重复路径、文件与目录冲突、软链接和其他特殊文件。逐项核对实际解压字节数和 CRC，预览列出文件、脚本或可执行项及工具声明提示。用户确认后以 ZIP 摘要锁定版本，原归档和收件回执原子写入 `no_backup/appforge/skills/inbox/`。保留的版本为停用，收件箱不在 Harness 的搜索目录中。
- 2026-11-09，OPPO PEUM00（`3bf35552`）安装 `AppForge-Sprint2-SkillZip.apk`，设备 SHA-256 为 `46c00300078e1860f001f5f24fdf6a3c8cae39f990e939e3a276e5c74ae311fa`，与构建产物一致。32 项定向 JVM 测试通过，其中新增 5 项 ZIP 预检测试。
- 从「设置 → 数据与备份 → 技能 → 导入 Skill ZIP」选择自有夹具。正常包预览显示脚本和工具声明，取消后收件箱未创建。目录穿越与软链接包分别返回 `SKILL_ZIP_PATH` 和 `SKILL_ZIP_ENTRY_TYPE`，没有写入目标文件。批准正常包后，保存字节与输入完全一致，`DISABLED` 回执冷启动后保持一致。稳定和旧版用户技能目录均无该夹具条目。测试结束回到受限模式，Sprint 1 原版 APK 摘要不变。证据在本地 `build/appforge/sprint2-skill-zip-device/`。
- 以上覆盖 E08 的目录穿越和软链接负向用例，以及停用收件。

## Sprint 2 版本启用与停用

- 「管理 Skill ZIP」显示已保存版本、来源、启用状态和完整摘要。启用重新校验归档并按同一用户目录解析写入 Harness 搜索路径，停用将完整目录移回私有收件箱。启用前拒绝同名用户技能，停用前核对目录文件和内容，发现用户修改时保留现有目录并报告错误。界面依据实际目录和版本标记显示状态，收件回执记录最初保存时的停用状态。
- 「验证 Harness 加载」通过候选内置的官方 Harness 文件系统 Provider 查询指定名称，校验它来自全局用户技能目录及所选归档版本。此检查读取技能正文，不执行归档中的脚本。
- OPPO 首个候选未能打开管理页。规范化 Android 私有目录根路径后，使用同一收件箱复测，原有 ZIP 和回执可读取。候选 `AppForge-Sprint2-SkillActivation-v2.apk` 的设备 SHA-256 为 `354addfcd6bd54935d869c5f560a6dd2949b1b17482d79b984e47dc28b6899ed`。35 项定向 JVM 测试通过，包含投影往返、同名保护和保留用户修改。
- OPPO `3bf35552` 复用上一候选保存的自有 ZIP。启用前 Provider 返回 `APPFORGE_SKILL_ZIP_ABSENT`。启用后及 App 冷启动后，均返回 `APPFORGE_SKILL_ZIP_LOADED`，用户技能目录内正文、资料和脚本字节与归档一致。停用后 Provider 再次返回 `APPFORGE_SKILL_ZIP_ABSENT`，归档仍保留。测试结束回到受限模式，Sprint 1 原版 APK 摘要不变。回执位于本地 `build/appforge/sprint2-skill-activation-device/`。
- 下一步接入 ClawHub 公开搜索、详情及指定版本下载，下载结果仍走 ZIP 预检和显式启用。在线获取、卸载、更新审查与实际 Skill 执行仍需分别验收。

## Sprint 2 ClawHub 公开获取

- Skills 页新增「搜索 ClawHub」。搜索、发布者详情、分页版本列表和指定版本下载使用公开只读 API。Android 端直接调用 API，便于在下载前获取该版本的文件摘要，并将下载限制在应用审核流程内。请求以发布者和技能名限定，下载再绑定具体版本。仅访问 HTTPS ClawHub，拒绝重定向。GitHub 来源交接会明确提示，后续由 GitHub 导入入口处理。[ClawHub HTTP API](https://docs.openclaw.ai/clawhub/http-api)
- 下载归档通过原有路径及内容限制，并逐项与指定版本的文件摘要核对。仅额外接受可识别的 ClawHub 生成元数据。用户可在 ZIP 审核时查看来源和版本，确认后以停用状态保存，回执记录发布者、技能名、版本和 ZIP 摘要。
- 2026-11-09，38 项定向 JVM 测试通过。用自有 ZIP 和受控响应验证发布者限定、分页、指定版本、每文件摘要、回执追溯、文件变更/缺失/额外文件拦截及 GitHub 来源交接。此项是客户端测试。
- OPPO `3bf35552` 安装 `AppForge-Sprint2-ClawHub.apk`，设备 SHA-256 与候选一致，均为 `e6c777e513c3d59ecc55d3c97a66638e1d36ebfc6426b268a3a350e735cec2a6`。宿主和设备对 ClawHub 的 HTTPS 直连均超时。在 Skills 页提交自有夹具名，App 返回 `SKILL_REGISTRY_TIMEOUT`，收件箱保持原样。退出后回到受限模式，Sprint 1 原版 APK 摘要不变。回执在本地 `build/appforge/sprint2-clawhub/`。
- 2026-11-10，使用 `AppForge-Standard-OfflineTrial-QA.apk` 在 Android 15 arm64 模拟器上恢复默认网络，经 App 的公开搜索、详情、版本选择和下载进入 ZIP 审核。正向样本是 [`steipete/weather` 1.0.0](https://clawhub.ai/steipete/skills/weather)。宿主另取同版本清单和归档，核对发布文件的 SHA-256，ZIP 摘要 `b0154d7467bbb145c6b5f145aed9b108ae99a89c160ca686dd5c2010c5a81daf` 与 Android 审核一致。宿主查询不存在的发布者时，详情和版本清单均返回 HTTP 404。
- 负向样本 `yuan-xuan/skill-just-say` 1.0.0 的 `SKILL.md` 实际为 RTF。App 从公开来源下载后返回 `SKILL_FRONTMATTER`，收件箱仍为空。回执保存在本地 `build/appforge/registry-live/`。
- 正向样本审核后保存为停用。Harness 依次返回 `APPFORGE_SKILL_ZIP_ABSENT`、启用后的 `APPFORGE_SKILL_ZIP_LOADED`、停用后的 `APPFORGE_SKILL_ZIP_ABSENT`。探针使用实际文件系统 Skill Provider，核对来源和归档摘要，只读取技能正文。模拟器上的在线 E06 已有完整证据。
- 2026-11-13，OPPO `3bf35552` 在有网络条件下搜索 `weather`，返回公开结果 `steipete/weather`。进入详情、版本 `1.0.0` 和下载审核页，核对来源、文件清单及 ZIP SHA-256 `b0154d7467bbb145c6b5f145aed9b108ae99a89c160ca686dd5c2010c5a81daf`，确认后保存为停用。管理页显示 `clawhub · steipete/weather@1.0.0`，显式启用后 Harness 返回 `APPFORGE_SKILL_ZIP_LOADED`。强制结束并冷启动 AppForge 后，版本仍显示已启用，随后停用并退出完全访问，设备回到受限模式。该轮首次使用 ADB 注入搜索词未提交到 OPPO 输入法，导致空查询错误，改由手机手工输入后正向链路通过。
- 同一非调试候选复用上述在线取得的 `weather` 归档。启用后结束 App 进程并冷启动，确认新进程回到默认受限模式。再次开启完全访问后，版本仍显示启用，来源与 SHA-256 均一致，Harness 返回 `APPFORGE_SKILL_ZIP_LOADED`。停用后返回 `APPFORGE_SKILL_ZIP_ABSENT`。确认卸载该停用版本后，`weather` 从收件箱移除，另一份 `doc-coauthoring` 归档仍在。复验结束时 Android 无默认网络，证据位于本地 `build/appforge/registry-lifecycle/`。

## Sprint 2 GitHub 固定提交导入

- 「从 GitHub 导入 Skill」接受公开仓库 HTTPS 地址、分支或 `refs/tags/` 标签、完整提交 SHA 和技能目录。匿名 REST API 在宿主和 OPPO 均触发限流。导入复用 DSHA Ubuntu 已有的 Git，按需获取提交和目录树，不检出工作树。按提交 SHA 下载所选目录的文件，逐项核对 Git blob 摘要，拒绝软链接、子模块和超限内容。ZIP 审核及停用收件回执记录仓库、提交、目录及 ZIP SHA-256。[GitHub Git Trees](https://docs.github.com/en/rest/git/trees) · [GitHub Git Blobs](https://docs.github.com/en/rest/git/blobs)
- 宿主从用户仓库的公开 `HEAD` 解析得到 `0a80669cc8d32b500b53974914ead371134278d3`，对仓库已有技能目录做只读下载。用完整提交 SHA 再取，生成 ZIP 与前一次逐字节一致，SHA-256 为 `24a457fce63c4590c1adf775dd747d09ebddaf354eb9b6683d0cf37f276c360b`。这项验证仅覆盖宿主公网获取与摘要核对。独立 Python 测试覆盖软链接、子模块、路径越界、blob 内容失配和可执行标记。
- OPPO `3bf35552` 同签名安装 `AppForge-Sprint2-GitHub-v2.apk`，设备与候选 SHA-256 均为 `7970b62e6ccb8faf8efd5117f95ef6a58130084775cfbe516a4e1060b5ac1f1c`。40 项定向 JVM 测试和 3 项 Python 测试通过。表单使用 URL 输入类型，真机以系统粘贴传入精确测试值。Git 只读端点返回 HTTP 200。针对公开提交缺少自有夹具目录的输入，App 返回 `SKILL_GITHUB_DOCUMENT`，收件箱和原版 APK 摘要保持不变，临时 Git 工作目录已清理。设备已回到受限模式。回执位于本地 `build/appforge/sprint2-github/`。
- 2026-11-10，Android 15 模拟器从 GitHub 公开仓库导入 [`anthropics/skills` 的 `skills/doc-coauthoring`](https://github.com/anthropics/skills/tree/2c5958ecac7cee2b583967a2c4981d0f4a75c579/skills/doc-coauthoring)，输入固定提交 `2c5958ecac7cee2b583967a2c4981d0f4a75c579`。审核页回显仓库、提交和目录，ZIP 仅含 `SKILL.md`，SHA-256 `36d54ccfff3ebd8048daf2affbd2e0140f915e1ddbca5ab55635cc72803f503e`，与宿主用随包导入器生成的归档一致。App 保存停用版本，启用后 Harness 实际读取正文，停用后该版本再次不可见。
- 历史记录：自有公开仓库 `reallychenchi/DSHA` 的 `main` 曾指向 `0a80669cc8d32b500b53974914ead371134278d3`，该提交的 `tools/appforge/skill-probe/SKILL.md` 返回 HTTP 404。随后改用仓库中实际存在的 `agent-skills/device-shell` 目录完成 OPPO 固定提交导入，历史模拟器回执保存在本地 `build/appforge/registry-live/`。
- 2026-11-13，OPPO `3bf35552` 通过「从 GitHub 导入 Skill」完成自有公开仓库固定提交导入。使用无线 ADB 注入并由 UIAutomator 读回确认仓库 `https://github.com/reallychenchi/DSHA`、提交 `0a80669cc8d32b500b53974914ead371134278d3` 和目录 `agent-skills/device-shell`。审核页回显 `github · reallychenchi/DSHA@0a80669cc8d32b500b53974914ead371134278d3`、`SKILL.md` 及 ZIP SHA-256 `24a457fce63c4590c1adf775dd747d09ebddaf354eb9b6683d0cf37f276c360b`。归档先保存为停用，显式启用后 Harness 返回 `APPFORGE_SKILL_ZIP_LOADED`，随后停用。冷启动 AppForge 最终回到 `受限模式 · APK 校验`，未把完全访问状态带入新会话。设备 UI XML、包信息和属性见 `build/appforge/sprint2-github-oppo-20261113/`。
- 2026-11-17，新增[固定提交的目录链接](https://github.com/reallychenchi/DSHA/tree/0a80669cc8d32b500b53974914ead371134278d3/agent-skills/device-shell)输入方式。只粘贴链接即可，分支或标签仍走仓库、ref 和目录分开的入口。两种方式进入同一 ZIP 审核，不自动启用或执行。用 USB ADB 同签名覆盖新候选后，OPPO 默认仍为受限，E01 任务仍在。显式授权后，只填链接并核对另外两栏留空，真机成功进入审核，来源固定到同一提交，ZIP SHA-256 与此前三栏导入和宿主复验均一致。此次到审核页即取消，未重复启用该版本，临时切换的输入法已恢复。证据在 `build/appforge/mvp-head-preflight-20261117/`。

## Sprint 2 版本审查、回退与卸载

- 从「管理 Skill ZIP」打开带 ClawHub 来源的版本，可进入「查看 ClawHub 其他版本」。请求绑定已保存的发布者和技能名，版本列表排除当前选择。用户显式选定另一个版本后，核对逐文件摘要及 `SKILL.md` 名称，通过 ZIP 审核才保存为停用。启用仍沿用独立的差异审核和确认。[ClawHub 版本接口](https://docs.openclaw.ai/clawhub/http-api#get-apiv1skillsslugversions)
- 公网回归中，`othmanadi/planning-with-files` 的详情包含约 40 KB 的描述，早期候选在进入版本选择前返回 `SKILL_REGISTRY_RESPONSE`。ClawHub 客户端按原有的 512 KiB 响应总上限解析此类响应，仍校验各使用字段的长度、重复键和嵌套深度。备份 JSON 继续使用原有的单字段上限。该技能的版本列表也包含 `v2.42.0`，客户端保留注册中心返回的 `v` 前缀，精确查询时使用原版本名。
- 2026-11-10，Android 15 arm64 模拟器使用非调试候选 `99980625e448df4aa2fd3a5e88119ae69f4bc27db97bb269fe43cd3118428ed7`，先通过公网搜索、审核并保存 `othmanadi/planning-with-files@3.24.0`，再从该本地回执查看其他版本并审核保存 `3.25.0`。两版留在收件箱，初始均为停用。对应 ZIP SHA-256 为 `bb4153ade2daadf3c15feab36b2ae87421478061105042c3432e12238e6a2612` 和 `2759448d95415555d83ea9175bda6eed4a71a3992cfb0a32a1afd5a7fa3a4383`，各自 33 个文件与公网清单一致。在空测试数据目录中启用旧版投影并打开新版差异审核，取消后 3.24.0 仍启用、3.25.0 仍停用，随后停用旧版。期间未启动 DSH 或运行公开样本中的脚本。Standard 离线构建和 Lint Vital 通过，85 项定向 JVM 测试通过、6 项跳过。证据位于本地 `build/appforge/clawhub-other-versions/`。
- 同名且来源身份一致的已保存版本支持显式切换。确认前展示前后摘要、新增/删除/变更文件、新增脚本和权限、依赖与调用声明的变化。切换成功后旧版本留在收件箱，从旧版本进入相同的审核流程即可回退。
- 版本差异单独列出新增、修改和移除的脚本或可执行文件。同一路径的脚本字节变化会进入修改列表，未变化的脚本不列出。归档的可执行分类变化也在新增或移除项显示。
- AppForge 操作日志记录归档保存、启用、停用、版本切换、Harness 加载验证和停用版本卸载。回退使用同一个切换事件。取消确认或重复执行同一启停状态不生成成功事件。导出只保留固定事件码和时间，来源与版本身份继续由收件回执管理。
- Android 15 arm64 离线模拟器从系统文件选择器导入两个自有同名 ZIP。先取消导入，再保存两版。启用后 Harness 返回 `APPFORGE_SKILL_ZIP_LOADED`，取消版本切换保留旧版状态，随后确认切换和回退。停用后返回 `APPFORGE_SKILL_ZIP_ABSENT`，确认卸载两份测试归档。操作日志恰好新增十条 Skill 成功事件，取消导入和切换未增加事件。JSON 预览与系统选择器保存的内容一致，导出 SHA-256 为 `32801df177d0c379feb14e266bd49ef5901969592c1a8b9f74cca558285126ae`，未包含测试 Skill 名称、正文、路径或 ZIP 摘要。原版及去广告共存包 APK 摘要一致。非调试候选宿主与设备 SHA-256 均为 `d68ad898186122286d0870200ea8ea961bc884ddf210e92b6b9143a6cc42b039`。96 项定向测试、构建、Lint Vital、签名与 16 KiB 对齐通过。证据在 `build/appforge/skill-operation-log/`。
- Android 15 arm64 模拟器使用非调试候选 `AppForge-Standard-SkillScriptReview-QA.apk`，设备和宿主 SHA-256 均为 `b39dc353014857b671a11e89874295da63757f9e6e8049f46da6e6a0d3662b10`。从管理页审核两个本地自有 ZIP，界面分别标出 `scripts/new.sh` 新增、`scripts/run.sh` 修改和 `scripts/retired.sh` 移除，未变的 `scripts/helper.sh` 不在列表。普通资料和 `allowed-tools: Read → Read Bash` 同时可见。取消后原启用状态不变。显式切换再回退后，Harness 分别读取新版和旧版正文，均返回 `APPFORGE_SKILL_ZIP_LOADED`。两版 ZIP 均保留，结束时停用夹具，原版和共存版 APK 摘要保持不变。全程无默认网络，未执行 ZIP 脚本。构建、Lint Vital、签名和 16 KiB 对齐通过。初始 JVM 回归因测试未先启用旧版触发切换保护，修正夹具后 88 项通过、6 项跳过。证据在 `build/appforge/skill-script-review/`。
- 切换先校验当前版本目录和候选，再保存恢复记录。中断后若候选尚未启用，则尝试恢复经过核验的旧版。若新版本已启用，只在核对目录后清理记录。冲突目录和用户编辑过的文件保留。停用版本可在二次确认后单独卸载，当前启用版本不受影响。
- OPPO `3bf35552` 安装 `AppForge-Sprint2-SkillVersions.apk`，设备与候选 SHA-256 均为 `bd835b095f1987e73232f7f7498e5fee320b14b06f76379010dfd62a42ef7ed3`。43 项定向 JVM 测试通过，含新版发布失败后恢复旧版、切换中断后重开恢复，以及拒绝卸载当前启用版本。
- 真机复用先前自有 ZIP，导入新版后审核页展示新增和删除脚本，`allowed-tools` 由 `Read` 变为 `Read Bash`。取消确认后原版仍处于启用状态。确认切换后 Harness 加载新版，回退后加载旧版。随后卸载停用的新版，旧版归档字节和 Sprint 1 原版 APK 摘要均保持不变。测试回执在本地 `build/appforge/sprint2-skill-versions/`。
- 最终候选 `AppForge-Sprint2-SkillVersions-v2.apk` 的设备 SHA-256 为 `6714f086907b09d80dd16b67c687e9af61631be9029e10ad36aec7488c83b421`。审核页显示完整权限声明，使用超过 1,024 字符的自有声明验证可读到末尾。取消后旧版仍启用，随后卸载试验版本、停用旧版并退出到受限模式。最终候选同一组 43 项 JVM 测试通过。
- 下一步接入 Recipe 兼容性匹配和应用详情发现入口，再用自有夹具验证真正执行。

## Sprint 2 应用详情与 Recipe

- 「应用详情 → 发现适用 Skill」读取已启用且目录仍与批准 ZIP 逐文件一致的 Skill。识别 `recipes/<id>.json`，对本机单 APK 比较包名、版本、签名证书 SHA-256 和完整 APK SHA-256。版本变化提示重新分析，签名、字节或受管操作不匹配时停在详情。拆分 APK 继续沿用单 APK 入口的拦截。
- Recipe v1 当前执行器接受 `target.apkStructure=single-apk`、`target.apkSha256`、版本列表和原证书摘要。自有夹具支持单个 `fixture-ad-flag-off` 或 `fixture-app-label` 操作。前者将 `fixture_ad_enabled` 从 `true` 改为 `false`，后者将 `android:label` 从 `AppForge Ad Fixture` 改为 `AppForge Renamed Fixture`。已知操作的参数与受管改动不符时拒绝，其他操作显示不支持。Harness 分析阶段还会在解包副本核对对应的资源或清单值以及 DEX 特征。
- 计划摘要绑定所选 Skill ZIP、Recipe 和 `SKILL.md` 的摘要。Android 从已启用版本取经过核验的 `SKILL.md`，交给该任务的 Harness Provider。构建前重新核对当前启用版本和 APK 原件。ZIP 中的脚本不会被这个执行器调用，重建、签名和系统安装沿用受管 APK 流程。
- 应用详情的「查看归档规则」可分别预览选中的 Recipe JSON 和 `SKILL.md` 正文。打开时重新核对启用投影、归档及两份文件摘要。技能声明禁止模型调用时仍可查阅正文，分析入口继续受匹配和权限约束。
- OPPO `3bf35552` 上的 `AppForge-Sprint2-Recipe.apk` SHA-256 为 `971a19bba3aae9c5a1f78d5928b39446409e127405b4dfde82c49efd6b0b3029`。通过系统文件选择器导入并启用自有 Skill ZIP。错误摘要的 Recipe 显示不匹配，详情没有分析按钮。精确匹配项经用户界面批准后，Harness 加载导入的 Skill 并完成改造。独立核对了审批绑定、签名、对齐、资源修改和 DEX 保持一致。
- ColorOS 安装器确认共存版同版本更新，安装 APK SHA-256 与该任务签名产物一致，为 `d6eafeaa421aedc1b3350ec36ef1c828abd4ef506d54263039711cb38dff1aa0`。双包冷启动均显示文章，仅原版显示广告横幅。原版 APK 摘要仍为 `1f99c78a2ba3d627e41b17f484c00f9efd3f3646d9e930ebfac8fea5795d2dae`。回执在本地 `build/appforge/sprint2-recipe/`。
- 最终候选 `AppForge-Sprint2-Recipe-v2.apk` 的设备 SHA-256 为 `a5d14e4a3f2947fa90fe9128f497dc8dd47b65d89d03c836babf2b8cd4b9c881`。收紧执行器的夹具版本支持。45 项定向 JVM 测试通过。在 OPPO 受限模式复验两种匹配结果与执行门禁，之后停用自有 Skill 并退出到受限模式。
- Sprint 2 已有自建 Skill 的本地导入与执行证据，以及模拟器的 ClawHub 在线获取与读取证据。OPPO 上的自有公开样本仍需单独验收。下一步可用成功任务的受管计划与校验记录生成可审核、可导出的 Skill/Recipe 草稿。

### Recipe 失配后的独立分析

- 当前执行器支持版本 1 的自有单 APK 夹具。详情区分「Recipe 未覆盖当前版本」和「执行器不支持已安装版本」。匹配仍要求原包证书、版本和 APK 摘要一致。签名失配或执行器不支持时保留原因。
- 在完全访问下，版本声明或 APK 摘要失配时可重新分析当前 APK。改名走本地清单与资源分析，去广告先显示 DeepSeek 发送范围并等待确认。应用没有匹配的已启用 Recipe 时，也可从详情打开同一 DeepSeek 确认页。重新分析使用现有受管入口，旧 Recipe 与 Skill 内容不会传入新任务，新计划仍需批准。
- 启用 AppForge 候选功能的定向回归共 96 项通过、零跳过。Robolectric 复核了受限模式无重分析入口、完全访问下进入单独的模型确认页、取消以及已安装版本 2 的拦截。非调试候选 `AppForge-Standard-RecipeReanalysis-QA.apk` 通过构建、Lint Vital、签名和 16 KiB 对齐检查，SHA-256 为 `ab6da507125f7a590899be0472eb0d204aee3f89a380f6f99e97b49b6a0f1c82`，证据在 `build/appforge/recipe-reanalysis/`。此次验证止于模型发送确认，真实模型响应与版本 2 的受管执行仍待验收。
- 已准备本地自有负向样本 `build/appforge/mvp-head-preflight-20261117/AppForge-Recipe-VersionMismatch-QA.zip`，SHA-256 为 `08870bbffedd54a9d389f561d5e9beac318364f7ad6aef517ec8fda688cb583f`。保持原版 APK 与证书摘要，Recipe 仅声明版本 2，且省略原 Recipe 的验收结果。待在 OPPO 的版本 1 原版触发「版本不同，需重新分析」，核对旧 Recipe 不进入新任务，取消新计划后原包及共存包不变。

### Android 11 本地 Skill 和 Recipe 回归

- 沿用 E01 的 Android 11/API 30 arm64 模拟器及非调试候选 `AppForge-Standard-Android11CompatV6-QA.apk`，设备 APK SHA-256 为 `8ef52c65e0ae838ff742d3fb532c26fb85acd70ee1fd71ecc8e61e99fc878f90`。系统选择器的下载页触控点选未完成。将同一自有 ZIP 放入内部存储的 `Documents`，用键盘焦点确认后进入审核，ZIP SHA-256 为 `34241c7091a7a63fc457f59e6871fd38480ebdaec9995861963de0ad7a1dc71d`。审核后保存为停用，显式启用后 Harness 返回 `APPFORGE_SKILL_ZIP_LOADED`。
- 从已安装应用列表选择自有原版，发现精确匹配的 `owned-fixture-ad-off` Recipe。批准任务 `6b5e8459-cbfc-4a6f-a1ba-91740c683bfa` 后完成改造和签名。Android 系统安装器完成同签名更新，共存包首次安装时间保持原值。签名产物和安装 APK SHA-256 均为 `3e1e6f6d531b27088080b66d28f05ac7066268235f35cbeaa864bb19a981550a`，并独立核对了签名与广告资源值。
- 原版保留正文与横幅，共存版保留正文且无横幅，应用记录启动和效果均经人工确认。原版 APK 摘要不变，运行前后的采样均无默认网络。证据位于本地 `build/appforge/android11-skill/`。
- 停用归档后 Harness 返回 `APPFORGE_SKILL_ZIP_ABSENT`。退出到受限模式导出同一任务的日志，核对归档版本、产物证书、安装摘要及 `EFFECT_PASSED`。报告 SHA-256 为 `c87cd6569546c2f11f39ff57a9009ac4fe991f5b653a4efcb776896c7e667d6f`，与系统选择器写入后的读回摘要一致。

## Sprint 3 草稿与本地导出

- 签名流程在成功回执前保存经批准的计划。草稿从这份记录、原 APK 快照及签名产物生成，重新核对审批摘要、输入与输出摘要、包名、版本和证书。仅支持当前受管自有夹具。旧任务缺少本地批准计划时，草稿页不会将其列为可生成任务。
- 已签名去广告和改名任务均可生成 `SKILL.md` 及各自的 Recipe。生成器只使用允许的字段和文件名，再检查敏感值与私有路径。Recipe 区分已签名构建和待验证的运行效果。去广告使用 `adGoneVerified`，改名使用 `labelVerified`，均依据与同一安装产物绑定的人工回执。改名草稿使用独立 ClawHub 名称 `appforge-owned-label-recipe`，不与已有去广告草稿的版本冲突。
- App 逐文件展示生成内容，支持单独或组合导出 ZIP。用户确认清单和 SHA-256 后打开 Android 保存选择器，写入后读回核验。组合 ZIP 可通过 Sprint 2 的 Skill ZIP 导入流程复用。
- OPPO `3bf35552` 先在首个候选批准并生成已签名任务。首个候选误将改造包的 v2 要求用于有效 v3 原包，草稿校验拒绝。修复后同签名安装 `AppForge-Sprint3-Composer-v2.apk`，设备 SHA-256 为 `8f8e1b32952ab426bd9e9c084423d995a03404da84c7e23ca180d0da21376e22`，从受限页重开原任务，分别预览两份文件。47 项定向 JVM 测试通过。
- 组合导出先取消，再确认并通过 Android 系统选择器保存。App 的读回检查通过，宿主拉取的 ZIP SHA-256 为 `b75b900ee175217349fe5b98fdf12b676858a761f73ac63947c833aab67252a0`，与审核页一致。宿主独立确认 ZIP 只有两个允许文件，证书和 APK 摘要与原包一致，运行效果仍标为未验证。
- 将同一导出 ZIP 经系统选择器重新导入、确认并启用。应用详情将生成的 `appforge-owned-ad-recipe` 识别为精确匹配。随后停用测试 Skill，App 回到受限模式，原 APK 摘要保持不变。产物与回执在本地 `build/appforge/sprint3-composer/`。
- 草稿页支持编辑 Skill 补充说明和 Recipe 标题，留空恢复生成内容。编辑按任务保存在 App 私有目录。保存先检查格式、私密路径及敏感值，预览、ZIP 导出和发布预检使用保存后的版本。Recipe 的输入身份、前置条件、受管操作和验证结论继续从任务记录生成。
- 2026-11-10，Android 15 模拟器以非调试 `AppForge-Standard-DraftEdits-QA-v2.apk` 覆盖复验，设备与宿主 SHA-256 均为 `ef412fe9ba10ae5ae0b218f472f0b051d9cc1f26efd01e13b4c43959595a8943`。首次候选保存失败，修正为从规范化的任务根执行原子写入后重跑。离线构建、fatal Lint、26 项 AppForge 定向 JVM 测试、签名和 16 KiB 对齐通过。
- 在已有 `EFFECT_PASSED` 的任务 `ccd8292e-6017-4c72-851d-93f85812ac04` 上验证取消、保存、冷启动后恢复、敏感路径拒绝。被拒输入未替换已有编辑。系统选择器导出的 ZIP SHA-256 为 `31fefbb12b6b77c733a2302846feddccefc02f109954394b67ae8bbf46add690`，与导出审核和 ClawHub 本地预检一致，两个文件的摘要也与预检一致。Recipe 除标题外各字段与未编辑的已验收版本一致，原版 APK 摘要未变。证据在本地 `build/appforge/draft-notes/`。

### 带效果回执的草稿与本地转移

- 在 `AppForge-Standard-OfflineTrial-QA.apk` 的源工作区，从已记录安装和效果的任务 `b2550129-e6bf-4900-967a-839476de11c0` 打开草稿。在无默认网络时运行 `appforge-owned-ad-recipe@1.0.0` 的 ClawHub 组合预检，显示 MIT-0、两份文件及各自摘要。预检 ZIP SHA-256 为 `34241c7091a7a63fc457f59e6871fd38480ebdaec9995861963de0ad7a1dc71d`，与已导出的 ZIP 一致。查看作者状态后停在连接账号入口。
- 从源工作区取回系统文件选择器保存的 ZIP，经 ADB 转到独立 Android 15 arm64 模拟器的下载目录。源 APK、任务记录、配置、签名密钥和作者凭据均未参与转移。接收文件的 SHA-256 与源 ZIP 相同。证据保存在本地 `build/appforge/recipe-roundtrip/`。
- 接收端在无默认网络时，经系统文件选择器从空收件箱导入该 ZIP。审核页摘要与源文件一致，保存停用后显式启用，Harness 返回 `APPFORGE_SKILL_ZIP_LOADED`。从应用列表选择自有原版，详情显示精确匹配及同一 ZIP 摘要。审批后生成独立任务 `59a11021-3174-4724-b25b-98ddc477c14e`，系统首次安装的 APK 摘要与其签名产物一致，为 `a9e17f1a975bb52086747cc7189aea0c9039a2271509e3d13cec5ec9813cfce8`。改造包证书与源工作区不同，原版摘要保持不变，两包均显示正文且横幅只在原版显示。
- 接收端导出的脱敏任务 JSON SHA-256 为 `0da64d26a7534fd82c3428bacec06a3b0ec33c80647bf6c77b54fb5233b802af`。核对技能名、原版摘要、四个构建阶段、安装产物和 `EFFECT_PASSED` 均属于接收端新任务。导入至验收期间记录的 60 次默认网络检查均为 `none`。正式 E07 仍需 ClawHub 作者授权、公开发布及第二台真机在线获取与执行。
- 2026-11-10，OPPO `3bf35552` 从 E01 任务 `c75f899b-e212-4bf7-bbcc-b339a2b5ce61` 生成组合草稿。该任务的已安装产物 SHA-256 为 `a81af61cf00aa2288d6bc3b5572fb34fbdd16fba5934202c4b73ea14fc891cb3`，效果回执为 `EFFECT_PASSED`。在 Android 系统选择器保存并通过 App 读回校验后，将新文件命名为 `Download/AppForge-E01-verified-recipe.zip`。宿主拉取后逐字节比较，确认与上面独立模拟器实际复用的归档相同。原版、既有改造包、本次并存包和 AppForge 候选的已安装 APK 摘要均与导出前一致。[同一任务的安装与效果记录](standard-candidate.md#oppo-e01-同一产物首次安装)
- 同一 OPPO 任务的 `appforge-owned-ad-recipe@1.0.0` 组合发布预检显示 MIT-0，ZIP SHA-256 为 `34241c7091a7a63fc457f59e6871fd38480ebdaec9995861963de0ad7a1dc71d`，`SKILL.md` 为 `929058737edc0509cd55ff4b45ccba66a246868b429d00aa6bcfd432ddf10e6b`，Recipe 为 `f87b6f1d87239b40a79312d46027b51c0d20419a9f3f096479d10339c0bcf04f`。三项均与归档实测摘要一致。宿主逐字段核对 Recipe 的原包身份、审批资源改动及安装效果回执。此次停在本地预检，账号和公开发布步骤仍待执行。本地证据在 `build/appforge/split-snapshot/oppo-e01/device-install/`。
- 2026-11-17，按源任务 `c75f899b-e212-4bf7-bbcc-b339a2b5ce61` 的效果回执复验上述两文件归档和自有原版。两份待发布文件的实际摘要、Recipe 的原版完整摘要、签名及版本均匹配。后续两台真机流程使用这份明确的发布范围；接收端另装同摘要的自有原版，从 ClawHub 匿名获取 Skill/Recipe，并使用接收端本地签名。清单在 `build/appforge/sprint3-release-metadata-20261117/e07-reviewed-input.json`，未登录或提交。

### OPPO → Pad 5 本地 ZIP 复用

- 2026-11-18，按用户延期发布的决定，通过 USB 准备文件并驱动 UI，不使用模拟器、ClawHub 作者账号或公开发布。源 OPPO 为非调试候选 `15a171fa79472d2e9bbc960ce1b838e5830482be93926d9369349daeafce2f8d`；接收端 Pad 5 / Android 13 / API 33 为非调试候选 `3425e4bb6136a4c46897886ccef72d150a0d24f29d6468ec5ceedc3a8a5634a6`。两端受管 Recipe 实现一致，候选差异为后续设备码响应校验修复。
- 从 OPPO 已验证任务 `cbeab817-9787-4345-abf2-665330ad6c19` 的草稿重新选择「Skill 和 Recipe」。本地扫描后经系统保存并读回，导出 ZIP SHA-256 为 `34241c7091a7a63fc457f59e6871fd38480ebdaec9995861963de0ad7a1dc71d`。归档仅含 `SKILL.md` 和 `recipes/owned-fixture-ad-off.json`，Recipe 绑定原版摘要、原版证书与 `EFFECT_PASSED`。ADB 转移同一文件到 Pad，摘要未变；源端产物 APK、密钥、用户配置及日志未加入 ZIP。
- Pad 经 Android 系统选择器导入，审核同一摘要，先保存停用，再显式启用，Harness 返回 `APPFORGE_SKILL_ZIP_LOADED`。MIUI 初始限制应用列表，用户在系统设置允许后，从「应用 → 已安装应用」选中自有原版，发现页显示 `appforge-owned-ad-recipe` 精确匹配及同一 ZIP 摘要。
- 接收端独立任务为 `b4507be1-6900-4b91-a57b-3e3d3e9153e3`。计划将 `fixture_ad_enabled: true → false` 并使用共存包名，批准摘要 `7b96ee4bab56d78afe4c46ed15ab0e8bb56fdad98f0179c1cd331b1742ce5ac7`。用户在 MIUI 安装风险页继续后，系统于 10:04:50 首次安装共存版。安装件与本次签名产物 SHA-256 均为 `50b17d9a055878c7d369f5bd3b9803f0666b46ccb85a4e534755b0d142ed451c`，本地证书 SHA-256 为 `ac4e9d1774f43785daaacc0c691ab5d32a93f77b5c946122904dc84a8ad968f5`，不同于 OPPO 源端证书。
- 宿主独立检查 v2 签名、16 KiB 对齐、广告资源为 `false` 且 DEX 与原版相同。分别冷启动两包，均显示 `AppForge article`，仅原版显示 `Sponsored fixture banner`，并在接收端同一安装回执保存观察。经系统选择器导出的脱敏日志 SHA-256 为 `4892142a729d9450fed8afad9f5bbea4ad5d80c51175c791b3508a42b45efbf1`，预览、App 读回与宿主相同。独立核对其中 Skill ZIP 版本、已安装来源、审批摘要、四阶段、首次安装摘要与 `EFFECT_PASSED` 均属于接收端新任务。
- 双端候选、原版和 OPPO 既有去广告共存包摘要均与本轮验前一致。证据在 `build/appforge/phone-to-pad-local-20261118/`，`verify-local-reuse.py` 复核源 ZIP、任务 JSON、安装件及保全基线。这证明本地双真机复用，公开发布和匿名获取仍按延期记录。
- 接收端正常退出完全访问后冷启动，从受限页重开同一任务，安装摘要和两项效果通过记录均保留。重新显式开启完全访问后，已启用 Skill 再次返回 `APPFORGE_SKILL_ZIP_LOADED`；停用后返回 `APPFORGE_SKILL_ZIP_ABSENT`。重启前后的 Package Manager 安装件更新时间、首次安装时间及来源相同，没有重复安装。最终退出回受限模式并停用测试 Skill；再次运行独立复核，双端既有 APK 摘要均不变。

### 改名 Recipe 的离线复用

- 同一个非调试候选 `AppForge-Standard-LabelRecipe-QA.apk` 安装到两个独立的 Android 15 arm64 模拟器，宿主及两端 SHA-256 均为 `835162fec1baad48870f1e0548757a75a488b109fbab10ff2bb0e9e7c5385845`。原先的改名验收环境使用另一张 QA 证书，系统拒绝覆盖，保留该环境。改用签名一致的现有环境作为源端，另建环境作为接收端。定向 JVM 回归 89 项通过、6 项跳过，候选通过构建、Lint Vital、签名和 16 KiB 对齐检查。
- 源端从应用列表选择自有原版，审批任务 `3bf8cbb2-968d-4a7e-9454-068926c5fabe`，改名共存包经系统安装并记录效果。通过「已签名任务草稿」审阅 `labelVerified=true` 后导出组合 ZIP。导出、读回、接收端文件与 ClawHub 本地预检摘要均为 `2668d3cb3ba850d732a1c09bf6c9d3f90dbb1bbabc59fe7c743c867b005f1256`，预检中的两份文件摘要也与 ZIP 内容一致。
- 接收端通过系统文件选择器导入 ZIP，审核、以停用状态保存、显式启用，再由 Harness 读取。应用列表的精确匹配项生成新任务 `87eb2c19-6635-48be-af65-3713112b9167`。用户审批后构建、签名，由 Android 安装器首次安装，安装件和签名产物 SHA-256 均为 `3d583ede920cbe4ddd311df8dff23da0eb129b8c0c1713288e29ffa943b238fc`。核对新名称、广告开关、DEX 和两包启动效果。正文和横幅均保留，记录运行效果通过，两端原版 APK 摘要保持一致。
- 两端均无默认网络。记录位于 `build/appforge/label-recipe/`。此项覆盖本地生成和跨环境复用，正式 E07 的作者账号、公开发布及第二台真机获取仍按下文验收。

## Sprint 3 ClawHub 发布预检

- 去广告与改名草稿使用不同 slug。修复了改名仍对外发送去广告标题及通用版本说明的问题：本地预检、公开确认和 multipart `payload` 均读取同一发布计划的标题及版本说明。归档字节、批准文件范围、版本键与既有回执保持不变。两种操作的回归均解析实际待发送 JSON，核对标题、版本说明和 slug。非调试候选 `AppForge-Standard-Sprint3PublishMetadata-QA.apk` 的 SHA-256 为 `e58f6ea44c5288236e5fac95e055c186e073958eff73a2fe717b8a3bc605b34f`，通过离线构建、Lint Vital、签名、16 KiB 对齐，以及 25 类 112 项 AppForge 定向 JVM 测试，零失败、零跳过。OPPO 保留 Split 系统安装会话，未覆盖候选。此项是发布请求回归，平台实际提交仍待 E07。
- AppForge 操作日志记录本地预检通过、作者连接与断开、提交开始与结果、平台状态及公开归档核验。发布状态在回执写入后记录，提交开始在网络 POST 前记录。导出的发布事件仅含时间和固定事件码，作者、Token、草稿、平台响应正文与本机路径均不进入这些事件。发布回执继续单独保存。
- Android 15 arm64 离线模拟器使用非调试候选 `AppForge-Standard-PublicationOperationLog-QA.apk`，设备与宿主 SHA-256 均为 `655174f3ec46d11696dcfe1e33038b5d9ec7815b0de2e19539d5208b7a1d980b`。从受限模式对已签名改名任务运行一次本地预检，操作日志恰好新增一条 `APPFORGE_PUBLISH_DRY_RUN_PASSED`。审核正文和系统选择器实际保存的 JSON 内容一致，文件 SHA-256 为 `ad2aead8f8aaad97f44dd86fcedb225c25806ff0728e977d674d392ad690a0c0`，与确认页和写后读回一致。原版及去广告共存包摘要保持一致。构建、Lint Vital、签名与 16 KiB 对齐通过。96 项定向 JVM 测试通过，模拟传输覆盖获准提交、状态查询、公开归档核验和回执未知后拒绝重提。实际作者授权与平台发布仍待验收。证据在 `build/appforge/publication-operation-log/`。

- 「ClawHub 发布预检」支持仅 Skill 或 Skill 和 Recipe，当前接受 `X.Y.Z` 形式的稳定版本。预检在本机执行敏感数据扫描，显示版本、文件清单、逐文件 SHA-256、ZIP 摘要和 MIT-0 许可。Recipe 可以单独本地导出，ClawHub 发布要求根目录包含 `SKILL.md`。[Skill 格式和许可](https://docs.openclaw.ai/clawhub/skill-format)
- 在 320×480 dp、1.3 倍字体下复现旧版预检通过后「逐文件审核」按钮不可见。预检、公开确认和发布回执现使用可滚动正文与固定操作区，公开确认将已传播副本无法收回的提示放在正文首段。审核和提交继续使用同一个发布计划，用户仍需明确确认才能公开提交。
- 离线 Android 15 arm64 模拟器同签名覆盖非调试候选 `AppForge-Standard-PublishShortLayout-QA.apk`，宿主和设备 SHA-256 均为 `c0efb5ff8aa781c2758d877b1f9e65f752be6c4d2a09af9ae4f1f5a2863be3f1`。在相同短屏与字号下，从自有任务 `1942002e-9afa-4302-95de-a042f820535f` 打开组合预检，滚动读取正文后核对两份待发布文件的实际文本，逐文件 SHA-256 与预检一致。在合成的本地作者状态下，从最终确认再次预览 Recipe，文本逐字节一致，返回后 ZIP SHA-256 仍为 `b75b900ee175217349fe5b98fdf12b676858a761f73ac63947c833aab67252a0`。取消后未创建提交记录。合成已公开回执的状态查询和下载核验按钮均在屏内。测试结束移除合成账号与回执，全程无默认网络。本地证据在 `build/appforge/publish-short-layout/`。
- 预检页在同一短屏与字号下通过中英文、日夜四组测试，逐文件审核和作者入口均在屏内且不重叠。复查最终确认截图时发现，风险正文需要先滚动才能读取。最终候选 `AppForge-Standard-PublishShortWarning-QA.apk` 在固定操作区增加醒目的简短提示，设备和宿主 SHA-256 均为 `2b02439a4cb3e71955e1acae281b6449c2e68998fbaf20472458b0c91761f71a`。英文白天和中文夜间均在滚动前可见提示、逐文件审核、提交和取消，四项区域不重叠。完整标题和说明可滚动查看。两轮均通过离线构建、Lint Vital、签名、16 KiB 对齐和 87 项定向 JVM 测试，6 项跳过。真实设备码授权和平台提交另待验收。
- 当前提供手工 API Token 入口。通过 ClawHub `whoami` 校验作者身份后，将 Token 用独立 Android Keystore 密钥加密保存在应用私有、排除备份的目录。正式提交需要再确认作者、版本、文件范围和 MIT-0 条款。上传范围为预检中的 Skill 文件，回执与账号凭据分开保存。[账号授权](https://docs.openclaw.ai/clawhub/auth)
- 提交前记录作者、技能名、版本和 ZIP SHA-256。请求得到受理后，另行查询对应版本的公开状态。传输结果不确定时保留回执并只允许查询，避免重复提交。[ClawHub HTTP API](https://docs.openclaw.ai/clawhub/http-api)
- 公开确认页说明 MIT-0 和已传播副本无法收回。回执按对应版本区分平台将重试检查、检查失败、检查缺少证据，以及查不到可核对的发布尝试。旧回执沿用通用状态，重新查询后显示平台实际结果。状态查询保留提交时的文件与 ZIP 摘要，复开后仍使用同一回执，查询不会重发上传。[ClawHub 发布状态接口](https://docs.openclaw.ai/clawhub/http-api)
- 新增模拟接口回归先复现旧版将重试误报为检查未完成，再覆盖重试、失败、证据不足、不可用和公开五种返回。每次查询后重开回执均保留原摘要，整条用例只发出一次上传。最终离线构建、Lint Vital 通过，定向 JVM 测试 86 项通过、6 项跳过。真实作者确认及平台回执仍待验收。
- 本地非调试候选 `AppForge-Standard-PublicationState-QA.apk` 通过签名和 16 KiB 对齐校验，SHA-256 为 `734187d4b8cb6ad98216126af2bba21f8ecdee62cc7c1c37222ffa22d2ecf5b0`。证据在 `build/appforge/publication-state/`。OPPO 正保留 E02 的 ColorOS 安装确认，本轮未覆盖手机上的候选。
- 「AppForge 工作台 → 任务 → ClawHub 发布记录」可在未连接账号时查看本机回执。按作者、Skill 和版本显示当时的提交摘要，打开记录无需重新生成草稿。平台状态查询仍要求连接原作者账号。已公开且含文件摘要的回执可单独发起匿名下载核验，核验使用保存的版本与原文件摘要。测试覆盖断开账号、原子写入中断后的上一份完整回执、临时文件忽略和只读列表全程不联网。
- 在全新 Android 15 arm64 模拟器上安装非调试候选 `AppForge-Standard-PublicationHistory-QA.apk`，设备与宿主 SHA-256 均为 `4b777b9db20accd9487c285d898731a2c03f99a141e7aab8b0c027e55ba1217c`。默认受限模式通过工作台打开空列表。测试工具只写入一条受理回执和一条公开回执的合成样本，未配置账号或草稿。重开 App 后两个版本都可查看，受理回执提示查询需连接原作者，公开回执显示匿名核验入口。验证前后均无默认网络。构建、Lint Vital、签名与 16 KiB 对齐通过，定向 JVM 测试 87 项通过、6 项跳过。本地证据在 `build/appforge/publication-history/`，首轮仅测试工具因 Android 文件 API 不兼容失败，修正工具后重跑，候选未变。
- 50 项定向 JVM 测试通过。模拟接口覆盖未同意许可时不提交、multipart 文件范围、受理与公开状态分离，以及连接断开后恢复回执且不重复提交。
- 首次 OPPO 测试中，Android 密码管理器遮挡了 Token 输入。禁用该字段的自动填充和输入法个性化学习后，同签名安装 `AppForge-Sprint3-Publish-v2.apk`。设备和候选 SHA-256 均为 `929a5d7f654dce496af5de1619fabad19d9ff3a26023b903a1dd990f1b960cfe`。组合预检与上轮导出 ZIP 摘要一致，空 Token 返回 `APPFORGE_PUBLISH_TOKEN`，未产生本机账号或发布文件。设备回到受限模式，原 APK 摘要保持不变。证据位于本地 `build/appforge/sprint3-publish/`。
- OPPO `3bf35552` 对 `clawhub.ai:443` 的直连探测超时。真实账号授权、公开提交、匿名下载和第二台设备复用仍待验收。
- 本地预检与最终确认均可逐文件打开实际发布计划中的文字，预览和 multipart 写入共享同一份文件映射。30 项定向 JVM 测试通过。模拟传输分别解析「仅 Skill」和「Skill 和 Recipe」请求，核对文件范围、UTF-8 字节及预检摘要一致，并覆盖含中文和 emoji 的草稿编辑。
- 非调试候选 `AppForge-Standard-PublishReview-QA.apk`（SHA-256 `9012ae9788f1c9b903602fa7667c5c785805f31f02cb92e3fbe0aabb086d2df2`）通过构建、Lint Vital、签名和 16 KiB 对齐。Android 11 arm64 模拟器离线覆盖安装后，从已验收任务 `6b5e8459-cbfc-4a6f-a1ba-91740c683bfa` 重开草稿。组合范围的两份预览与既有组合 ZIP 中的文件逐字节一致。仅 Skill 范围只列出 `SKILL.md`，两种范围的文件预览均匹配当前预检摘要。组合范围返回同一预检并进入作者选择，随后取消。原版 APK 摘要保持不变。最终确认页及真实提交仍待作者授权后验收。证据位于本地 `build/appforge/publish-file-review/`。

### 公开下载核验

- 对照 ClawHub 固定源码，multipart 上传使用重复的 `files` 字段，提交成功返回 HTTP 200，作者通过版本级接口另查平台状态。[上传处理](https://github.com/openclaw/clawhub/blob/caa95b71eca725a99833e8a46f2e97e5a5e0dec6/convex/httpApiV1/skillsV1.ts#L2569-L2626) · [multipart 字段](https://github.com/openclaw/clawhub/blob/caa95b71eca725a99833e8a46f2e97e5a5e0dec6/convex/httpApiV1/shared.ts#L438-L457)
- 提交前回执保存审核文件的摘要。平台报告已公开后，用户可在回执页点「核验公开下载」。App 匿名按作者和版本读取公开清单，再校验下载的实际文件，并单独记录平台 ZIP 的 SHA-256。检查使用提交时的文件范围和摘要，支持提交后编辑草稿或断开账号。旧回执仍可查平台状态，其中缺失的文件摘要保留为空。
- AppForge 与 Skills 共 56 项定向 JVM 测试及 AppForge Lint Vital 通过。模拟接口覆盖提交后修改草稿、旧回执、未公开时拦截、断开账号、公开下载不可用及文件清单失配。现有 ZIP 字节完整性测试继续覆盖缺失、修改和多余文件。实际作者提交和公开下载留待 E07 真机联测。
- 本地 QA 候选 `AppForge-Standard-PublicArchive-QA.apk` 通过离线构建、签名、16 KiB 对齐和包身份检查，SHA-256 为 `300ec68ba10c8e4a101725c237ca53db768336aaabab5f516091e5c091e06cb8`，签名证书与既有独立候选一致。证据位于本地 `build/appforge/public-archive-verification/`。已在 OPPO 同签名覆盖并核对摘要，公开发布及下载核验仍待账号和联网联测。[同一候选的 E01 预检](standard-candidate.md#公开下载核验候选的-oppo-预检)
- 使用该候选的 Standard AppForge 编译类，在宿主 Java 17 直接调用生产匿名 HTTPS 核验入口。以此前 Android E06 留存的文件摘要为基线，[steipete/weather 1.0.0](https://clawhub.ai/steipete/skills/weather) 的实时下载 ZIP SHA-256 为 `b0154d7467bbb145c6b5f145aed9b108ae99a89c160ca686dd5c2010c5a81daf`，两份文件与基线匹配。替换期望的 `skill-card.md` 摘要后返回 `APPFORGE_PUBLISH_CONTENT_MISMATCH`。证据位于本地 `build/appforge/public-archive-verification/live-public-regression/`。E07 仍待自有版本提交、真机下载及复用。

## Sprint 3 ClawHub 设备码授权

- 2026-11-18，OPPO 真实 `POST /api/cli/device/code` 返回后被旧校验误判为 `APPFORGE_DEVICE_RESPONSE`。宿主匿名复验确认响应形状为：64 位十六进制设备码、符合既有格式的用户码、900 秒有效期、5 秒检查间隔，但 `verification_uri` 是无查询参数的官方 `https://clawhub.ai/cli/device`。只保留响应形状，未记录设备码或令牌。旧测试仅模拟带用户码的 URI，遗漏了实际基础页形式。
- 修复同时接受官方基础页和与本次用户码精确绑定的官方 URI，浏览器始终打开携带本次已校验代码的地址。域名、协议和路径限制不变；其他用户码、额外查询、片段及替代端口继续拒绝。新增回归覆盖这两种真实协议形式及拒绝场景。113 项定向测试零失败、零跳过，离线构建与 Lint Vital 通过，候选签名和 16 KiB 对齐通过，APK SHA-256 为 `15a171fa79472d2e9bbc960ce1b838e5830482be93926d9369349daeafce2f8d`。
- OPPO 同签名覆盖后，使用当前已验证任务 `cbeab817-9787-4345-abf2-665330ad6c19` 的组合发布预检，ZIP SHA-256 为 `34241c7091a7a63fc457f59e6871fd38480ebdaec9995861963de0ad7a1dc71d`。真实请求成功展示设备码页，授权网页和检查按钮均可见，随后打开官方网页。用户选择暂不授权账号并决定延后发布，停止此项联测；未提交公开内容，不记录设备码或 Token。证据在 `build/appforge/device-login-real-response-20261118/`。[官方设备码客户端](https://github.com/openclaw/clawhub/blob/main/packages/clawhub/src/deviceAuth.ts)
- 在 320×480 dp、1.3 倍字体的离线 Android 15 arm64 模拟器复现旧设备码页隐藏「打开授权网页」，作者页的「断开本机账号」也只有部分点击区域可见。两页改用可滚动正文与固定操作区，短屏仍显示设备码、检查状态和作者名。打开授权网页时保留当前设备码页。
- 同一模拟器的非调试候选 `AppForge-Standard-DeviceAuthLayout-QA.apk`，设备和宿主 SHA-256 均为 `75bd4b508c734202481a4c345bd09616d2c6c1fe08c264a1b6b82ec6d26f5be7`。使用合成设备码和本机账号夹具复验中英文、日夜四组。打开授权网页时测试工具拦截浏览器跳转并核对目标 URI，应用保留原码。间隔未到时点击检查，原码、等待提示和三个按钮均保持可见。作者页的完整按钮区域不重叠，点击断开后核对合成本机账号已删除。验证前后均无默认网络。测试工具首轮未显示合成页面，改用页面恢复回调后复跑，应用候选未变。
- 最终候选 `AppForge-Standard-DeviceAuthLongAuthor-QA.apk` 的设备和宿主 SHA-256 均为 `3a0fbceb230829db36343e09257abf95923ccba12474e00467569599ecfc11bc`。在同一短屏下用 128 字符作者名复验，固定区只占一行，完整名称可滚动查看，断开、继续及取消保持可见。通过界面断开后核对夹具账号已删除。两轮离线构建、Lint Vital、签名和 16 KiB 对齐通过，87 项定向 JVM 测试通过、6 项跳过。真机设备码领取、网页授权及平台返回待联测。本地证据在 `build/appforge/device-auth-layout/`。

- 「查看作者与发布状态」新增设备码授权，保留手工 Token 入口。App 请求一次性代码，展示校验过的 ClawHub 授权页与用户码。用户可在本机浏览器或另一浏览器完成授权，再回 App 主动检查。检查间隔遵守服务端响应，离开流程后需要重新申请。一次性凭据只在当前流程内存中保留，换到的 API Token 经过 `whoami` 校验后才进入原有加密存储。[ClawHub 授权](https://docs.openclaw.ai/clawhub/auth) · [官方设备码实现](https://github.com/openclaw/clawhub/blob/main/packages/clawhub/src/deviceAuth.ts)
- 52 项定向 JVM 测试通过。模拟接口覆盖未授权等待、检查频率、服务端降频、过期、拒绝、非官方授权页、成功校验作者及加密写入。
- OPPO `3bf35552` 同签名安装 `AppForge-Sprint3-DeviceLogin-v2.apk`，设备与候选 SHA-256 均为 `b5181585c00b14774bd7ceb41afc5406d589c86e93aa8e8a1cf677578c1f4529`。预检后显示设备码和手工 Token 两个入口。空 Token 被拒绝，未写入本机账号或发布记录。设备回到受限模式，原版 APK 摘要保持不变。官方授权页的 HTTPS 探测仍超时。证据位于本地 `build/appforge/sprint3-device-login/`。
- 联网验收步骤。将 OPPO 接到可访问 `clawhub.ai` 的网络，从已验收任务进入「已签名任务草稿 → ClawHub 发布预检 → Skill 和 Recipe」，核对版本、文件清单和 MIT-0。进入「查看作者与发布状态 → 使用设备码授权」，由用户在官方授权页核对代码与账号后批准，再返回 App 点「检查授权」。确认实际作者显示后，再单独确认公开提交。
- 等待平台状态为「已公开」，点「核验公开下载」，记录作者、版本、公开链接与下载 ZIP 摘要。在另行授权的第二台真机匿名获取同一发布者和版本，核对 `SKILL.md` 与 Recipe 各自的摘要及下载 ZIP 摘要。审核、启用后用自有夹具复跑匹配、审批、签名、系统安装和效果观察。平台可能在下载归档中加入 `_meta.json`，逐文件摘要用于核对发布内容。[ClawHub 下载接口](https://docs.openclaw.ai/clawhub/http-api#get-apiv1download)

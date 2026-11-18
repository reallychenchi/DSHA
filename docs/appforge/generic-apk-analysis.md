# F03 通用分析和结构化补丁

本轮从 `e2277a33` 继续补 F03。新增分析器和补丁执行器已经通过宿主真实工具验证，尚未接入 Android 任务页。原生入口、模型规划、签名、Recipe 和草稿仍使用旧夹具合同，因此不能将本页写成 F03 或整个 MVP 验收完成。公开 Skill 发布继续延期。

## 分析输出与支持范围

`appforge_apk_analysis.py` 只读已校验 APK、Apktool 解码树和 JADX 可读输出。原 APK 在分析前后核对 SHA-256。文件描述符、规范路径与目录实体重复检查，拒绝链接和非普通文件；这不是限制同 Android UID 任意代码的内核沙箱。

- 本地报告保存 Manifest、组件、权限、资源、Smali、DEX 类描述符和来源摘要。DEX 读取器检查受支持版本的头、摘要和相关表边界，不是完整 Dalvik 校验器。未知版本明确标为不支持；SDK 类名前缀和 JADX 同名引用均只是线索，不授权删除代码，也不证明广告行为。
- 候选包含资源布尔值、普通文字，以及只有常量赋值和 `return` 的无参数布尔方法。资源引用、Android 转义/引号/占位符、复杂 XML、重复定义、含调用/分支/注解的方法均不进入可执行候选。首版不改任意 Smali，也不按广告关键词删 SDK。
- 原 APK 最大 64 MiB；单 DEX 最大 32 MiB、DEX 合计最大 64 MiB；每棵读取树累计 64 MiB；目录节点最多 12,000；单 XML 2 MiB、单源文件 512 KiB；候选最多 20,000；本地报告最大 16 MiB。引用摘要合计 1 MiB，达到上限显式标记。发送模型的独立白名单摘要最多 64 候选、64 KiB，敏感或超预算的省略项有计数。
- 原始报告不直接上传。模型摘要去掉文件路径和行号，过滤已识别的凭据、私有路径和网络地址；仅保留候选身份、原值和有限代码摘录。接入模型时仍需让用户审查实际发送范围，不能把启发式过滤当作绝对脱敏证明。
- Apktool 3 将版本移到 `apktool.yml`，解码 Manifest 的 `versionCode` 可能为空。Android 集成须使用已校验的 APK 原生快照/AAPT 结果，不能在缺失时猜成版本 1。

## 审批和补丁合同

`appforge_apk_patch.py bind` 只接受 `candidateId` 与 `after`。路径、原值、源文件/方法摘要由本地分析报告填入合同，模型不能提交命令、脚本或自行填写前置条件。合同绑定报告、原 APK、原包名和每个候选；最多 8 项不同修改，拒绝空改动和错误类型。

分析报告绑定完整解码树的文件清单、大小和摘要，扫描前后重复核对。`apply` 首先核对审批摘要、原 APK、完整清单、Manifest 和所有选中候选。校验通过后才创建新的工作副本；源解码树和 APK 不写入。资源只替换目标元素内容，Smali 只替换已核验常量，不重写整个方法。逐文件复制仍核对获批清单，结束后复核目标值、完整输出清单及源前置条件，返回逐文件前后摘要和 `PATCH_VERIFIED`。输出目录已存在或位于源目录内时拒绝。失败副本没有完成回执，集成方不得继续重建。

这份合同尚未包含共存包身份。后续必须正确处理相对组件名、版本、权限及 Provider 引用，并把支持不了的结构明确拦截；不能简单替换包名后视为可安装。通用签名也需核对完整 ZIP 载荷，保留旧夹具入口的严格校验。

## 独立任务工具配置

实际锁定 JADX 类实验确认：仅设置子进程 `HOME`，Java 仍可能按 `user.home` 使用旧用户配置；`getEnabledPluginPaths()` 会发现旧配置中的外部插件。测试只放置不执行的自有标记文件，没有加载外部代码。

`appforge-tool-profile.mjs` 为分析和构建各创建全新任务目录，显式设置 `user.home`、`java.io.tmpdir`、XDG 和 JADX 配置/缓存。工具每次执行前核对目录实体，拒绝已存在、链接或替换目录，不继承模型凭据和 `JAVA_TOOL_OPTIONS`。内置 JADX 解析插件保留，旧用户插件文件不移动或删除。Android 新任务复制并使用该模块；旧已签名产物、日志和配方不迁写。原生审批本来就在生成计划的进程内有效，更新后不恢复旧进程的待批准任务。

## 2026-11-18 宿主验证

第二个自有夹具为 `org.appforge.samples.reader`，版本 7、相对 Activity 名，含独立正文布尔开关、广告常量方法和额外资产文件。广告通过 `showSponsoredCard()` 控制，`reader_content_visible` 控制正文，避免把任意布尔值改成 false 就算去广告。

真实 Apktool 3.0.3 / JADX 1.5.6 已完成解码、可读分析、结构化补丁、重建、对齐，以及产物再次解码/JADX/扫描。独立检查广告方法返回 false、标题变化、正文开关 true、正文文字与资产保全，源树和原 APK 保持不变。补丁只改两个文件，其余 12 个文件逐字节保留。产物未签名、未安装，不计作 Android 或系统安装验收。

原件 SHA-256 为 `e4d7c2f222ebf30ad5dbb9988dc4028ca7a9af0562e4aa4d3a8b8f780cbc4b26`。首次宿主流水线在本地 `build/appforge/reader-patch-Wrs63t/`，后续最终源码回执入口为 `build/appforge/generic-analysis-20261118/reader-inventory-final.txt`。原始输出和逐工具实际退出回执只在本地构建目录保存，尚未接入产品 F11 日志导出。

12 项分析测试、12 项补丁测试通过；真实 JADX 工具配置验证通过 8 项检查；锁定 SDK 和原生许可客户端的既有边界实验通过。19 项定向原生回归零失败、零错误、零跳过，覆盖取消、旧历史、安装和缺少环境。Standard AppForge 构建与 Lint Vital 通过。当前物理机回归单独记录，宿主通过不替代它。

补丁自查新增回归先复现了一个缺口：只核对选中候选时，审批后修改未选中资产仍可进入工作副本。现已补完整目录摘要、逐文件复制核对及输出清单验证，回归先失败后通过，最终真实重建也按新合同复跑。首次失败见本会话工具回执，未将它计作通过；最终本地回归为 `analysis-inventory-final.txt`、`patch-inventory-final.txt`，真实流水线入口为 `reader-inventory-final.txt`。这些补丁合同尚未在 Android 执行；下面 OPPO 验证的是未再改动的 JS 工具配置和原生旧夹具链路。

## OPPO 既有受管流程回归

通过 USB 同签名更新非调试 QA `AppForge-Tool-Profile-QA.apk`，SHA-256 为 `f4ee8d90ec14de7db739e835f3f90e648ef8f142e04eb3e84bf15bf40a711d9d`。这是独立 QA 身份 `dsh.android.client.appforge`，证书 `7a84f942…`，不是生产 E7E3。UID 10389、首次安装时间 `2026-11-09 21:17:03` 保持不变。

OPPO `3bf35552` 冷启动受限，经 Agent 工具选择自有原版后，任务 `e71b841c-2c1e-489f-aa7a-75ba513d7046` 实际完成 JADX/Apktool/AAPT 分析、显式审批、构建、对齐和本地签名。此次是确定性夹具回归，没有新模型调用。计划摘要 `75578b6c…`，输入 `1f99c78a…`，产物 SHA-256 为 `2850692f81fbb3794c9c7280cb89452b2a54c2ca653e2530343227b668d8f6b4`。

仅经系统保存选择器导出签名 APK，App 读回摘要与 USB 取回文件一致。宿主独立验证签名/对齐、广告资源 false、DEX 与原版一致。产物证书仍为原本机身份 `4a46e26b…`。没有为这个任务发起系统安装，未把已有共存版效果记到本次任务。原版 `1f99c78a…` 和已安装共存版 `f70dd2ee…` 的完整 APK、UID、首次安装与更新时间保持原值。原输入法也已恢复。

构建后终止已闲置的 QA 并冷启动，仍为受限；从历史重开同一任务，十阶段与签名产物保留。该证据证明工具独立配置改动没有破坏此台设备的既有受管流程，不代表新增 Python 分析/补丁已在 Android 集成。记录在本地 `build/appforge/generic-analysis-20261118/`。

冷启动后从同一任务审核并保存脱敏 JSON，App 与宿主摘要均为 `bd74eb9741763824fc537247045de785552c19f6d52f6c11532885434efb85e1`。独立核对十阶段、审批摘要、输入和签名产物，安装回执为空；不把旧任务安装/效果或宿主工具回执填入本次记录。F11 逐工具产品导出仍未完成。

复跑命令（JDK 17 与 Android SDK 按本机环境设置，不使用模拟器）：

```sh
python3 -B tools/appforge/test-apk-analysis.py
python3 -B tools/appforge/test-apk-patch.py
node tools/appforge/test-tool-profile.mjs
bash tools/appforge/build-reader-fixture.sh
node tools/appforge/verify-reader-patch.mjs /absolute/path/to/owned-reader/original.apk
```

后续依次接入 Android 通用快照/任务审批、模型实际发送审核、通用身份与签名、Recipe/草稿/日志；在 OPPO 默认受限下完成新的同任务闭环及原版保全，再更新 F03 状态。F05 已获授权的临时用户签名恢复仍另行推进。

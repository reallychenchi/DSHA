# 系统明确安装失败的真机回归

F05 要求实际安装失败时显示系统状态码和原因。成功、用户取消、丢回调后的主动核对，以及模拟失败码的 JVM 测试，均不能单独证明真实 ROM 的失败回调。

## 低 targetSdk 独立夹具（2026-11-24）

Android 官方说明 Android15 普通安装会限制 targetSdk<24，并提供仅用于测试输入的单次 ADB 参数。[官方说明](https://developer.android.com/about/versions/15/behavior-changes-all#minimum-target-api-level) 该说明不是当前 ROM 的验收结果；此前 OPPO 的 target22 Split 基础包曾被系统允许安装，不能记为拒绝。

新增自有 Reader 命名空间 `org.appforge.samples.installrejection`，min21/target22、版本7、标签 AppForge Install Rejection Fixture；不修改其他夹具参数或产品安装策略。

```sh
JAVA_HOME=<JDK17> ANDROID_HOME=<SDK> bash tools/appforge/build-reader-fixture.sh org.appforge.samples.installrejection
```

本轮原版为 `build/appforge/reader-fixture.0086jw/original.apk`，SHA-256 `312422063dffcad09ce8c3b3145bd4027ac4d36bd0a67ed1355bd51b6f7bbdf4`，源证书 `e94e7ec65959edff92daded78cc21d787007c4e6289d66a950cf60c1e5fe35ce`。临时源私钥退出时删除。构建脚本语法检查和实际构建通过，无 D8 缺平台库警告。

本地 Skill ZIP `ef7240143e982202e66fa04ae3d1152082d2f6987a3c8cd3f305b3e88dd72611` 仅含 SKILL.md 和结构化 Recipe，精确绑定上述包名、版本、证书和 APK 摘要；只将 `ReaderActivity.showSponsoredCard()Z` true→false，安装包改为共存身份，SDK 声明不改。验证字段全部为未测试，不复制既有任务的效果。生产 Node Recipe 校验通过；输入证明、逐文件摘要和批准页保存在本地 `build/appforge/resume-device-20261123/install-rejection-*`。

## PGZ 当前结果

PGZ / Android15 的普通 `adb install` 在用户完成系统图形验证后返回 Success，原版31242206…实际安装；**没有使用**低 targetSdk 绕过参数、Root 或全局策略修改。此结果不能推导产品安装器同样成功，也不是失败分支通过。

同一 e482 独立 QA 经产品系统选择器审核 ZIP，先保存停用、再显式启用，Harness 实际返回 APPFORGE_SKILL_ZIP_LOADED。退出完全访问后在受限模式从已安装应用精确匹配 Recipe，任务 `8b5f2120-5013-4a6a-8358-47f0bc96a66b` 的新审批摘要 `e6285c7ada1c57b9b007b321d94abd08aea258b79c41a68622189dc98acc0343`，无模型请求。

实际构建/本机签名成功，产品导出产物 `308e88e0094d21dac694cf431bfd4c27a46cc414347a24d76e2d0f493861f586`、12,761字节，独立验签V1/V2通过、证书98bd17a1…保持，AAPT2确认min21/target22，对齐检查通过。沿产品「打开系统安装器」，来源AppForge、标签和版本已核对。图形验证完成后系统明确「安装完成」，实际安装件摘要与上述产物相同，产品回执 INSTALLED；原版和此前五个包逐项保全。完整产品日志 `e8a0162cd7e404dfa892102149ca5fddbeb89b8a930ab00a6a8b8ca3b4f22141`（19,250字节）两页审核、SAF保存、应用读回及宿主字节核对通过，13次实际工具调用及原生签名保留。未验证此包运行效果。该结果是当前PGZ允许低target的反例，不是安装失败通过；未使用ADB/Root安装输出，也不归因于未经核实的ROM或Root配置。汇总install-rejection-pgz-device-proof.json。

## 缺少必需共享库的文件输入（2026-11-24）

为避免只依赖 ROM 的低 targetSdk 安装限制，增加独立自有命名空间 `org.appforge.samples.missinglibrary`，普通 min30/target34、版本7，仅增加 `uses-library`，声明 `org.appforge.qa.requiredlibrary.r20261124` 为 required=true。Android PackageManager 要求设备具备这种必需共享库才允许安装。[官方契约](https://developer.android.com/guide/topics/manifest/uses-library-element) 本轮只读 `pm list libraries` 确认 OPPO 没有该名称；不添加/删除设备库或修改系统配置，不用 ADB 安装源包。

```sh
JAVA_HOME=<JDK17> ANDROID_HOME=<SDK> bash tools/appforge/build-reader-fixture.sh org.appforge.samples.missinglibrary
```

原文件 `build/appforge/reader-fixture.ioeRdK/original.apk`，SHA-256 `8c65f1b661ca156d2fb69f6427a06da9b66651283fc67b7aa8c6067542eabfd0`，源证书 `06835f8abbae6a4520caf22eb5ba0fd0cab8eff889b36770a000397598421ccc`。源码模板/临时源私钥规则与原构建器一致；APK 验签、包身份、SDK 和实际二进制 Manifest 的 required=true 已独立核对。首次核验工具误用旧 xmltree 的十六进制布尔显示，修正为 SDK37 的 `=true` 后通过，原 APK 未变。普通 Reader 和 Legacy 控制构建的 min30/21、target34、不带额外共享库及完整验签均通过，不改变原场景。

OPPO e482 默认受限，经系统文件选择器导入此未安装原文件。本地扫描后审核实际模型输入162d6807…，真实 DeepSeek 任务 `6f87ffb8-50b6-40a2-a536-c230b36b35a5` 仅修改 showSponsoredCard()Z true→false，新审批 `866281580d2e0a37fb5b858cc084ff3ae65d252a8692344fe61c05a92bc5dcd3` 后进入构建。此时尚未验证系统失败回调；PGZ 的原图形验证请求继续保留，不取消、不重放。工具与输入证明见本地 missing-library-* 文件。

### 已确认缺陷：系统失败被记为取消

同任务实际产物 `c8196b998ae0b9529b4a4c95754725f2955a5cfcfb20d72c4bdbdc14c58d0013`、8,466字节，从产品导出后独立验签/对齐通过，证书4a46e26b…保持，二进制 Manifest 仍包含 required=true 的同名库。用户完成系统身份验证后，ColorOS 明确显示「安装失败／共享库丢失」；ADB 读取同一系统完成页也确认这些文字。点系统「完成」返回后，产品却显示「已取消安装」。两包均未安装，七个原有应用的APK摘要和安装metadata逐项保持，源文件8c65f1b6…未变。

唯一安装尝试 `a9cba940-af81-4db7-9152-903f05e1921c` 在完整产品 JSON 中保存为 CANCELLED、systemResult="0"、无 installerStatus。两页审核、SAF 保存、应用读回和宿主字节核对均为 `acee79ffd8dab93c1dc2e3ec3daf42c3bcb40ad41ebb23681783bc5ac9907c13`（19,247字节），13次工具调用及原生签名保留。该原件不重写成失败。汇总 missing-library-before-device-proof.json，系统/产品文字分别留证。

确认的触发条件是 ACTION_INSTALL_PACKAGE 返回结果0、已安装状态不变时，`AppForgeHarnessInstall.outcome` 直接判断为 CANCELLED。`AppForgeHarnessInstallActivity.installerStatus` 原先也仅在 RESULT_FIRST_USER 时读取标准错误字段。目前还不能判断 ColorOS 是否在结果0的数据中附带了负数错误码；**不能**从保存的空字段推断系统一定没返回错误码。

下一步增加最小诊断 APPFORGE_INSTALL_RETURN：仅记录 result 整数、hasData/hasStatus 布尔和标准安装状态整数，不遍历其他 extras、不记录 URI/包内容。安装结果分类保持原语义，已有7项安装回执回归零失败/错误/跳过，Standard候选/Vital、Low公共代码编译/Vital顺序通过（2分21秒，单worker/768MiB），尚待打包部署。随后复用同一已签名任务/产物进行独立新安装尝试；先确认实际返回，再修复失败/取消区分和验证正常取消/成功/丢回调旧场景，不能以诊断候选冒充已修复。

诊断候选已部署 OPPO：源码71e0bcee，独立非调试QA `67f36934533f98e3ab59f5f5d95dccbde276b976d457493b78b52e7a84617c78`、556,744,761字节、同7a测试证书/code190。验签和对齐通过，17项AppForge资产/工具归档/runtime675和5项原生签名源码身份与e482逐项相同，仅安装回调整数诊断变化。更新后UID/首次安装时间保持，其余六个夹具APK及metadata保持；冷启动受限。复用原任务、原签名产物发起第二次独立系统安装，未重发模型或重签名，现停在系统ConfirmLockPassword，步骤已发本人；当前未观察到 APPFORGE_INSTALL_RETURN，不能推断实际标准状态字段是否存在。保留原失败误记取消的回执和原件JSON，等待第二次诊断，见install-return-diag-device-checkpoint.json。PGZ仍为e482，未同步此诊断候选。

## ColorOS 回调无错误数据，先验证单 APK 会话

用户完成第二次诊断请求，恢复时实时读取当前 App PID 的 APPFORGE_INSTALL_RETURN，实际为 `result=0;hasData=false;hasStatus=false;status=0`。最后的 status=0 是诊断默认值，不是安装成功码。这表明当前 Intent 回调没有可用于区分失败/取消的数据，不能只放宽错误码读取条件或凭包未安装猜测失败。稍后再次取日志时环形缓冲已不保留该记录；`missing-library-callback-observation.json` 明确保存首次实时工具观察的转录，不伪称后取的原始 logcat 文件。

第二次独立尝试 `f070ab4a-6e67-40d6-b025-a3ec6b15d02c` 仍为 CANCELLED/systemResult=0。完整产品日志两页审核、独立文件名SAF保存、应用读回/宿主逐字节匹配为 `a1e88b724d529dfcd9b7783cde7e3dd3e6804de04792f485d617ab34641de71e`（19,556字节）。与第一版相比只新增本次尝试，原审批、工具、签名及第一尝试逐字段不变；原文件不覆盖。

拟验证 [PackageInstaller.Session.commit](https://developer.android.com/reference/android/content/pm/PackageInstaller.Session#commit(android.content.IntentSender)) 的结构化状态，并可选读取 [AOSP LEGACY_STATUS 整数字段](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/java/android/content/pm/PackageInstaller.java)。没有依赖这一内部可选字段才能接收公开 EXTRA_STATUS。需要确认该 ROM 单 APK 会话能返回失败、取消及成功，不能由 Split 不兼容或宿主单测推断。

本轮仅增加 appforge 构建中的 QA 探针：Activity 和接收器均不导出，入口仅在QA安装页出现；只接受当前已批准/签名、安装前校验通过的自有 MissingLibrary、Reader、LegacyReader 三种目标。使用 App UID、不请求INSTALL_PACKAGES，不用Root/ADB安装输出；强制系统确认，固定base.apk流式摘要核对并fsync、关闭写流后才commit。回调绑定系统会话ID、随机URI、目标；确认按钮再次核对原任务，只在前台主动打开系统提供的确认Intent，不后台自动弹出。不改生产安装结果分类，也不写原任务安装回执。

探针状态仅保存在私有独立测试文件；每次只能有一个活动会话，可显式结束本轮会话。它是环境协议实验，尚非正式后端，不承诺跨进程恢复确认Intent或作为MVP新入口。**在最终候选冻结前移除QA按钮和专用组件，并清理/确认本轮会话已终止。** 若单APK会话通过，再按原任务/尝试/产物绑定接入正式后端，保留旧回执与恢复读取，回归取消、成功、失败及安装后丢回调；不静默缩小原有安装支持范围。

自查修正了探针初稿在写流关闭前commit的问题；首个构建不是部署输入。冻结修订后 Standard Appforge/Vital通过（49秒），Low公共代码编译通过（11秒），Low编译产物中无探针类。受控目标文件/模型不重发、不重签名，待打包和同签名部署后在OPPO验证单APK实际回调。

单APK探针已部署：源码5a8c7e9b、QA e8495d19d196ba047cf05c6cd79fd9305081d39049daf49700e7c5edae31f255、556,748,857字节，同7a测试证书、非调试。两专用组件在实际Manifest中均exported=false，资产/运行时/签名实现不变；UID/首次安装及六夹具保全。从原任务明确提交同c819产物，会话581385198在UID10389下收到status=-1（PENDING_USER_ACTION），绑定session/token匹配；私有JSON已从UI取证，回调URI只保存SHA而不导出正文。主动打开系统确认后，目前停在ColorOS密码验证页，预期共享库丢失，但尚无终态。已发本人步骤；单独观察进程过滤此会话整数回调，防环形日志覆盖，30分钟超时不推断请求终止。正式安装路径及两条原错误回执均未改写，尚未修复F05。

## 会话实验终态与如实显示未确认结果的修订

用户完成操作后，同一会话581385198的私有状态页实际返回 **status=3 / legacyStatus=-115**（会话中止），session/产物/回调标识摘要与待确认原件一致；它不是缺共享库的具体失败码，不能作为已区分取消/失败的证明。该会话已不在系统Active install sessions中，仍在历史中；观察进程按所有权停止（KeyboardInterrupt退出130为人为结束观察，不是安装失败）。两个MissingLibrary包均未安装，七个已有包摘要和metadata逐项保全。汇总 single-session-missing-library-device-proof.json。探针未写入正式两次安装记录，产品再次审核原任务仍为a1e88b72…。

因此本轮不将Intent盲目替换为会话，也不把-115解释成共享库丢失。已经修订的具体行为是：**新的Intent结果0，若没有本次安装完成的产物证据，记为UNCONFIRMED，不能断言用户取消。** 已安装摘要和变化证据仍可确认INSTALLED；标准RESULT_FIRST_USER失败和可用错误码仍保留。旧CANCELLED回执及其JSON不迁移、不回填，界面改称「原回执记录为取消」；新未确认结果说明系统返回信息不足、不能可靠区分取消或失败。

原始真机事实对应的新回归先在旧代码中失败（8例仅新例失败）；修订后安装回执8、任务日志14、签名兼容9，共31项零失败/错误/跳过，覆盖旧回执读回、成功摘要核验、已安装后丢回调核对和明确失败码保留。Standard构建/Vital、Low公共代码编译/Vital通过。随后只校正提示文字，避免把「本次安装未确认完成」说成「该产物当前不存在」，再次候选/Vital和Low相应检查通过（1分21秒），逻辑未再次变化。

会话581385198已终止，QA按钮、专用Activity/Receiver及源集Manifest声明均从修订源码移除，私有测试状态文件作为本轮证据保留，不再有执行入口。最终打包后也已核对实际DEX和Manifest中没有专用组件，观察进程已停止；不再等待本人完成该会话。

## 最终候选的取消、成功和旧记录回归

源码 **2ef3b6b8**，独立非调试 QA **5b9a2724d956a9add2f9bd7e6ca9b3978185c64929801b07088833914581031a**（556,748,857字节、7a84测试证书、code190/min30/target37）已同签名更新 OPPO 与 PGZ。17项 AppForge 资产、工具归档、runtime675和五项原生签名源码身份均保持；APK摘要、实际DEX/Manifest已复核。它不是E7E3正式发布包。

OPPO 从原 MissingLibrary 任务 `6f87ffb8…` 复用同一已签名产物 c8196b99…，在系统安装风险页明确取消。本次尝试 **08018734-707c-4387-bed0-37ba647bb367** 保存 **UNCONFIRMED/systemResult=0**，无 installerStatus、无效果记录，两个MissingLibrary目标包均未安装。界面说明「系统返回信息不足，无法可靠区分取消或失败；也未能确认本次安装已完成。请查看系统安装器提示」。原两次CANCELLED回执原样保留，显示为「原回执记录为取消」。完整产品日志 **27ebfae817638200ac230ad5211d3289d582cefb355db8e79e73d8ee542f36c0**、19,867字节，经两页预览、SAF独立文件保存、应用读回和宿主逐字节核对；相比 a1e88b72… 只追加第三次尝试，原审批/工具/签名及两个旧回执不变。七个已装包全部字节和metadata不变。

成功路径使用原 Legacy 任务 `e0f45ac3…`，复用 V1+V2 产物 **0444190a…**，不调用模型或重新签名。用户完成同版本重新安装后，新尝试 **325c7521-b2df-4e57-9700-af8a92fdd511** 为 **INSTALLED**，systemResult仍为0，before/observed均为同一产物摘要，但目标更新时间确实推进。两版分别冷启动，正文/标题都在，广告只在原版；本次单独保存 EFFECT_PASSED。完整产品日志 **c555b8b22b626193fd9ab44d06dd588b4866213b84d09be5d3807352feeaa8b4**、19,914字节，产品全文预览、保存读回及宿主字节相同。相比旧2065007f…只增加本次尝试，第一次成功/效果及计划、工具、签名均未改写。仅Legacy共存版更新时间变化，原版和其余包保全。

OPPO冷启动受限，新未确认、成功和效果回执均保留，无重复安装。PGZ同候选冷启动受限、六个既有夹具逐项保持；原任务31465384…完整日志仍为 **2ce54c05…**，原取消/成功/丢回调恢复三次回执保持。丢回调恢复的实际执行属于此前e92候选，本次验证它在新候选正确读回，没有将旧执行写成重新实测。新文案在OPPO当前屏幕可读，不外推重新完成全布局矩阵。完整本地汇总 `build/appforge/resume-device-20261123/ambiguous-install-device-proof.json`。

## 用户接受的 ColorOS 限制与仍然保留的缺项

2026-11-24 用户明确选择「**接受当前 ColorOS 的明确限制，详细失败信息以系统安装器为准**」。因此本轮不再为这台ROM缺失的详细回调继续阻塞本地改造验收；应用只展示已有整数码和未确认说明。新候选真实测试的是主动取消→未确认与成功→已安装；真实共享库失败发生于此前诊断候选，回调无数据已经证实，不能把它写成新候选实际获取了共享库失败码。

这项修订修正误报，**不宣称原PRD中详细失败码和可理解原因已在ColorOS应用内完整实现/验收**，也不将会话中止-115改称缺库错误。其他系统如实际提供标准失败码，仍按原规则保留，已有对应软件回归。用户最新决定删除Android 16检查项，已同步移除PRD/矩阵中的验收要求；公开发布继续延期。当前不需要重复手机密码操作、重签或卸载原版。

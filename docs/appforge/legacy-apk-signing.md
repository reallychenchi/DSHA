# 保留旧最低版本 APK 的签名兼容性

AppForge 宿主仍最低 Android 11；这不表示输入 APK 必须声明 minSdk30。通用改造应保留输入声明的版本范围，并对输出签名完整验证。

## 问题与修订

原签名固定禁用 V1，而验签从 APK 声明最低版本检查。自有 minSdk21/23 输入的 V2-only 签名本身有效，但整个声明范围验证失败，报缺少 META-INF/MANIFEST.MF。min24/30 对照可通过。先抽出相同标志运行四例原生签名回归，21/23失败、24/30通过；不是凭配置猜测。

现在由纯 Java AppForgeApkSigning 读取真实二进制 Manifest：minSdk<24 生成 V1+V2，其他输入仍只V2；不提高输入最低版本，也不缩窄验签范围。Android Keystore 身份、别名、备份恢复和安装前证书校验保持原机制，apksig9.1.1依赖及摘要不变。

V1 的三份签名元数据必须来自当前已验签结果的真实 V1 signer：Manifest、SF 和签名块。通用载荷比较只排除这些精确条目；默认严格比较不排除任何文件。普通 META-INF JSON、服务声明、其他名字的 SF 和普通资产均继续逐字节检查，所有路径与重复条目仍先校验。4096个载荷条目的上限不会因新添签名元数据减少。

新签名操作回执另外记录协作者的源码摘要 apkSigningSourceSha256。旧回执仍按原六字段依赖身份读取，不回填新增字段、不重跑签名。签名成功、安装成功和效果验证仍独立。

## 软件验证

六类37项定向回归通过，零失败/错误/跳过，含真实 RSA 签名、21/23/24/30 的整个声明范围验签、签名元数据以外的篡改拒绝、默认严格比较、4096边界、未通过密码学验签的结果拒绝、身份保护及新旧回执读取。原先两失败和修订后结果分别保留于 build/appforge/resume-device-20261123/legacy-native-before.* 与 legacy-final-native-tests.*。

微型测试资源位于 app/src/test/resources/appforge/：自有无代码 Manifest 模板及用 Android Build Tools37/aapt2、android-34/android.jar 编译的21/23/24/30 Base64数据。它们只测试签名范围，不是手机运行证明，不含 APK 或私钥；修改模板后替换 MINIMUM_SDK 并重新编译各例，核对最小版本与文件摘要再更新数据。

## 真机夹具与当前边界

    JAVA_HOME=<JDK17> ANDROID_HOME=<SDK> bash tools/appforge/build-reader-fixture.sh org.appforge.samples.legacyreader

该独立命名空间复制项目自有 Reader，声明 min21/target34，编译时 D8 明确使用 Android平台库。原有 Reader/signatureprobe 参数保持；临时测试私钥在退出时删除。首个缺 --lib 的警告原件保留，最终生成无该警告。当前原版 build/appforge/reader-fixture.v6Dn5n/original.apk，12,783字节，SHA-256 d3417f6a2407c53c8c6562178f58a6256e5c03fdcfb492639739d681e08cf8c3，公共证书 b65b0ba9229f486816a09fd8b074339853940d59939b72f5239bfc48cabf7db1，V1/V2均通过。

源码 fd7652fb 的37项测试及Standard构建/Vital、Low公共代码编译/Vital已通过。QA e4823347… 已部署PGZ；默认受限下原min30 Reader的新离线任务19a634d9…实际构建/签名、外部独立验签V2-only/证书98bd17a1…及对齐通过，新依赖摘要记录和完整日志导出ab046c9a…通过。旧任务导出摘要2ce54c05…逐字节保持，未回填字段；当前已安装包不变，未发起新输出安装。OPPO原版Legacy夹具的系统安装请求等待本人完成锁屏验证，尚未部署新QA，仍待该机min21实际通用改造、签名、系统安装与双包效果。手机使用旧最低版本 APK，不代表新增 Android21设备兼容承诺。[执行台账](mvp-exec-plan.md#2026-11-23-退出审计新发现旧最低版本-apk-签名不完整)

## OPPO min21 实际改造与安装通过（2026-11-24）

用户完成原版安装验证后，确认已安装原版仍为 d3417f6a…，其余五包 APK、appId、首次/更新时间均保持。随后同签名更新 QA e4823347…，QA 的 UID/首次安装时间保持；冷启动为受限。通过「已安装应用」选择 Legacy 原版，进入通用分析；审核实际模型发送内容后请求真实 DeepSeek，新任务 **e0f45ac3-7218-491b-9e01-82eb6ade4c83** 的计划只修改 `showSponsoredCard()Z` true→false，正文、标题和 SDK 版本保留，使用共存身份。独立批准摘要 **507c5444a9ed49dee4fd41620a1c441fed5825bf6f74a0d3919d614347ade9cf**，未用已有 Recipe 代替模型。

实际受管构建及原生签名成功，产物 **0444190acd46129c3d880c8456d6ff163bc380bc740cbd3f66a5bbc4e48e0bd1**、12,761 字节。通过产品「仅保存 APK」和系统选择器导出，宿主独立验签 V1=true/V2=true/V3=false、单证书为原本机 **4a46e26bead0f5c5d0801059b8f3f3d0ad97f73c0ed0a3cdb9392ea746227c7a**；zipalign 16 KiB 选项检查通过，AAPT2 确认仍 min21/target34、版本7，组件类仍为原类，包身份为 `.appforge`。

沿产品打开系统安装器，用户完成锁屏身份验证，系统首次安装共存包，实际安装件摘要与产物一致。原版和之前所有包逐项保全。分别冷启动两版，正文和标题均保留，只有原版显示 Sponsored reader card；截图已查看。同一安装尝试 **d1febcfb-e08f-4243-b727-53eb6e54f60f** 记录 INSTALLED 和 EFFECT_PASSED。ColorOS 返回 systemResult=0，结果依据已安装摘要及更新时间核对，不将其写成 RESULT_OK。

完整脱敏任务 JSON 两页审核、SAF 保存、应用读回和宿主字节核对均为 **2065007f81af332d35587fcdc689223a0dd5ac8807efb9708e29bf2f46c3a3e6**（19,382 字节），含13次实际工具调用、原生签名新协作者源码摘要、同次安装和效果。冷启动仍受限，回执保持，无重复安装。证据汇总 `build/appforge/resume-device-20261123/legacy-oppo-device-proof.json`，原始任务 JSON、公开签名产物及双包截图仅存本地。

此项是真机上的旧最低声明 APK 流水线验证；USB 用于准备、控制和取证，没有 Root 或模拟器，不新增无调试或 Android21设备兼容结论。首轮输入自动化曾未清除默认需求，精确核对失败后未提交；最终审核的是完整默认需求加本轮指令，实际发送摘要21d860ed…与产品展示一致，不记为模型失败。

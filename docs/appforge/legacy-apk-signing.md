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

当前修订未部署。还需 Standard/Low 必要构建检查，以及 OPPO 默认受限的真实通用改造、签名产物独立验签、正常系统安装与双包效果。手机使用旧最低版本 APK，不代表新增 Android21设备兼容承诺。[执行台账](mvp-exec-plan.md#2026-11-23-退出审计新发现旧最低版本-apk-签名不完整)

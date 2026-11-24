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

实际构建/本机签名成功，产品导出产物 `308e88e0094d21dac694cf431bfd4c27a46cc414347a24d76e2d0f493861f586`、12,761字节，独立验签V1/V2通过、证书98bd17a1…保持，AAPT2确认min21/target22，对齐检查通过。沿产品「打开系统安装器」，来源AppForge、标签和版本已核对；当前等待用户完成系统图形验证及实际安装结果，尚无失败回调或效果结论。输出绝不通过ADB/Root安装，不因预期拒绝而修改实际记录。

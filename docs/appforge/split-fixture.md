# 三成员只读提取夹具

`tools/appforge/build-split-fixture.sh` 构建自有、无界面的 `cn.appforge.sprint1.splitinventoryqa`，包含同一版本、同一临时证书的 `base.apk`、`alpha.apk` 和 `beta.apk`。两个拆分均为 feature split。它用于验证已安装 Split 应用的完整只读提取，以及单 APK 改造入口的拒绝行为。

```sh
JAVA_HOME=/opt/homebrew/opt/openjdk@17 \
ANDROID_SDK_ROOT=/Users/chenchi/Library/Android/sdk \
bash tools/appforge/build-split-fixture.sh
```

输入为仓库内三份 manifest，工具为 SDK Build Tools 37.0.0 和 Android 37.0 平台；异地平台目录可通过 `APPFORGE_FIXTURE_PLATFORM` 指定。构建输出在忽略目录 `build/appforge/split-inventory-fixture.*/`，包括三个签名 APK、APKS、签名/对齐检查及 `expected.json`。证书每次新建，临时私钥在退出时删除；重新构建的字节和证书不同。脚本不操作设备。

2026-11-18 的宿主构建和产品 `AppForgeApkSetInspector` 检查通过，集合识别为版本 1、同证书及 `alpha`/`beta` 两个拆分，临时提取文件已清理。设备部署和只读提取仍未执行。

后续使用 USB ADB 仅准备已授权的自有测试输入：先确认新包名未安装，再提交三个 APK 的同一安装会话；不覆盖或卸载旧夹具。系统包管理器实际报告三个路径后，才通过 AppForge 的已安装应用列表保存只读副本，逐项核对名称、大小和摘要。再确认它不能进入单 APK 改造流程。ADB 准备输入不能作为产品系统安装器集合安装通过的证据；两台 ROM 的既有失败仍保留在 [E02 记录](sprint-1.md#oppo-e02-集合安装)。

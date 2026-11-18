# 三成员只读提取夹具

`tools/appforge/build-split-fixture.sh` 构建自有、无界面的 `cn.appforge.sprint1.splitinventoryqa`，包含同一版本、同一临时证书的 `base.apk`、`alpha.apk` 和 `beta.apk`。两个拆分均为 feature split。它用于验证已安装 Split 应用的完整只读提取，以及单 APK 改造入口的拒绝行为。

```sh
JAVA_HOME=/opt/homebrew/opt/openjdk@17 \
ANDROID_SDK_ROOT=/Users/chenchi/Library/Android/sdk \
bash tools/appforge/build-split-fixture.sh
```

输入为仓库内三份 manifest，工具为 SDK Build Tools 37.0.0 和 Android 37.0 平台；异地平台目录可通过 `APPFORGE_FIXTURE_PLATFORM` 指定。构建输出在忽略目录 `build/appforge/split-inventory-fixture.*/`，包括三个签名 APK、APKS、签名/对齐检查及 `expected.json`。证书每次新建，临时私钥在退出时删除；重新构建的字节和证书不同。脚本不操作设备。

2026-11-18 的宿主构建和产品 `AppForgeApkSetInspector` 检查通过，集合识别为版本 1、同证书及 `alpha`/`beta` 两个拆分，临时提取文件已清理。

随后在已授权 Pad 5 `3aad7953` 通过 USB ADB 准备输入，安装返回成功，系统实际报告基础包和两个拆分。AppForge 非调试候选 `3425e4bb6136a4c46897886ccef72d150a0d24f29d6468ec5ceedc3a8a5634a6` 在受限模式从应用清单选中夹具，确认只读提取后任务 `162395e2-eead-4531-982f-2e7507a739e7` 为 `EXTRACTED`。三项各 8,536 字节，回执、系统安装件和宿主输入摘要一致：base `26521111e8d4dc7fd1599841e41c0fc2091ce955b00971409daf1c966bf11a88`，alpha `dc0503b038f31efcff363804a8c937f73b5f3f68e0833d4e7bd58f9c7e5175f1`，beta `b6d832c5762e9b3b613c1e0e34ba59b7777d75c0a7b11b7885bacf6e0b969bb3`。

临时开启完全访问、从 Harness 单 APK 入口选择同一应用，明确提示「此应用包含拆分 APK，当前单 APK 流程不处理这类应用」，没有创建改造任务。退出后冷启动回到受限模式，原广告夹具及其共存版摘要保持既有基线。旧「改造任务」列表只展示文字夹具的可改造任务，未提供本次 Split 快照的冷启动浏览，不能据此声称这项浏览能力已验收。设备未使用 Root 或私有目录读取。证据在忽略目录 `build/appforge/pad-split-inventory-20261118/`。

后续使用 USB ADB 仅准备已授权的自有测试输入：先确认新包名未安装，再提交三个 APK 的同一安装会话；不覆盖或卸载旧夹具。系统包管理器实际报告三个路径后，才通过 AppForge 的已安装应用列表保存只读副本，逐项核对名称、大小和摘要。再确认它不能进入单 APK 改造流程。ADB 准备输入不能作为产品系统安装器集合安装通过的证据；两台 ROM 的既有失败仍保留在 [E02 记录](sprint-1.md#oppo-e02-集合安装)。

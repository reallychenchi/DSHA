# 已知 APK 集合安装器限制

## 本轮问题与处理

OPPO 的三个自有集合均复现：ColorOS 中止原集合会话，另外安装基础包，拆分成员缺失。最后一次使用 target22 的无代码夹具，系统仍允许基础包安装，故未得到预想的明确失败回调。AppForge 保留 `UNCONFIRMED`，没有误报完整集合安装成功；这也说明不能仅凭 AOSP 最低目标版本规则预测该 ROM 的实际安装结果。

Pad 5 的 MIUI 安装器则直接拒绝集合会话，其当前实现对 API≤34 有明确拒绝分支。记录与只读调查见 [E02 设备证据](sprint-1.md#oppo-e02-集合安装)。

最终非调试 QA 为 `72aeffc31abe1b1982305de8f0f4b78a8a77fba38a268965ac320dd02ae82fc2`（`dsh.android.client.appforge`，code190、min30，独立 QA 证书 `7a84f942…`），已在两台设备安装并核对摘要。

本轮在提交、提交前再次核对和打开已有确认前增加同一后端检查；UI 展示原因并禁用提交/继续。范围限定如下，不按品牌名禁止所有设备：

| 前端解析与关联安装器 | Android | 拦截条件 |
| --- | --- | --- |
| `com.android.packageinstaller` 或 `com.oplus.appdetail` 前端 | API34 | 关联 `com.oplus.appdetail` 当前版本码 52703（5.27.0） |
| `com.miui.packageinstaller` 前端 | API30–34 | 当前版本码 55402（5.5.4.0.2-20260720P） |

当前版本由 PackageManager 读取，不能误取被更新包遮盖的出厂版本 50260/52152。相邻版本、其他前端和其他 API 保留原会话及逐成员核验流程；不据此承诺未知组合兼容。集合查看、只读提取、旧回执和结束旧会话保留，单 APK 安装不经过这条限制。

## 软件与真机验证

- 非调试 QA：`72aeffc31abe1b1982305de8f0f4b78a8a77fba38a268965ac320dd02ae82fc2`，`dsh.android.client.appforge` / code190 / min30，QA 证书 `7a84f942…`。Standard AppForge 构建、Vital Lint、签名及 16 KiB 对齐通过；普通 Low Release 公共代码编译与 Vital Lint 通过。
- 3 类 9 项定向 JVM 测试零失败/错误/跳过。覆盖相邻版本、其他前端、API 边界和既有集合回执校验，不把仅安装厂商包当成当前前端命中。
- OPPO `3bf35552` 的真实集合页，中英文、日夜、320×400 dp、1/1.3 倍字体 8 组通过，40 项样式检查。独立审计包 `98c1a9a9c9fff3213680435738dce50f26f5045218e3f9949afc81f8190d738b` 在完全访问下直接调用真实后端提交与取确认，均收到 `APPFORGE_APKSET_INSTALLER_UNSUPPORTED`，会话数量不变。首轮审计因资源读取后的配置注入退出，改用仅调试子类在 attach 时注入后复跑通过；生产页仅开放继承用于该上下文，审计类及入口不进入非调试 APK。
- OPPO 主 QA 在完全访问下预览未安装的三成员 `cn.appforge.sprint1.splitinventoryqa`，归档 `64ec99d8ad4ec360511639426cb40c8df9824948ef35624076181c380f35bd4c`。预览有效，提交/继续均禁用，实际点击禁用按钮后页面和旧回执不变。
- Pad 5 `3aad7953` 主 QA 更新后完成正常受管运行时更新，未启动正式 DSH。完全访问下预览未安装的自有两成员 `cn.appforge.sprint1.splitfailureqa`，归档 `eebd3cd3487f943767d2698c2355b724786d773e52c62dc0f695e929de6d0b3f`。页面说明实际 MIUI 限制，提交/继续均禁用；点击后页面和旧回执不变。独立审计包安装被 MIUI 返回 `INSTALL_FAILED_USER_RESTRICTED`，未修改系统设置，不声明 Pad 短屏矩阵或后端直接调用通过。

功能候选 `b04f9a30…` 完成有效集合预览及禁用按钮验证；最终候选仅把提取说明明确为“已安装应用”，再次通过 9 项测试、Standard 构建/Vital、Low 编译/Vital、两机实际提示与退出受限检查。最终独立审计 SHA-256 为 `60888498fc19001a7fe1d559ae52fbbb8674e2d54a7a0899dce888bd8a5c03f6`，8 组字体、实际语言、实际日夜状态及 FULL 后端拒绝复验通过，结果为 `audit-theme-assert.txt`。

两台均使用 USB 和自有夹具，不使用模拟器。私有证据在 `build/appforge/apk-set-installer-guard-20261118/`，不提交截图、系统日志或密钥。

## 当前候选的安装中断回归

修正前 QA `bd3e8e99…` 上，任务 `a566db00-c308-44b4-bc2e-b748a2de68f7` 的签名产物为 `565f0a32…`。ColorOS 确认前终止 AppForge，系统页关闭后重新启动受限：回执仍为待确认；用户触发原生核对后为 `UNCONFIRMED`，系统实际安装件仍为 `472d0473…`，无虚构返回码或安装器重放。三包摘要、UID、首次安装和更新时间与基线一致。

系统选择器导出并读回的 JSON 为 `d04ebb6aa518170c2b57c61d0f67b127d94d2c4a943e5d7362f7473616bfd2a8`，含十阶段、所用 Skill ZIP 和该中断回执，敏感字段扫描通过。证据在 `build/appforge/install-final-regression-20261118/`。

这证明确认前中断的主动核对，不代替安装完成后丢回调或明确失败状态的真机证明。target22 负向假设未成立的记录保留；新装的无代码基础包保留，原广告夹具及既有改造包未卸载或替换。

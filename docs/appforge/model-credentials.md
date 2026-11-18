# AppForge 原生模型凭据

## 配置范围

工作台「我的 → DeepSeek 模型凭据」为 APK 模型规划和模型命令提供本机配置入口。二者使用 `ConfigStore.readApiKey()`；网页内的独立模型设置不会自动同步到这里。此字段也由 DSH 原生启动读取，替换或清除会影响后续使用该原生配置的请求。

输入框不回填旧值，不参与视图状态保存、自动填充和输入法个性化学习。凭据弹窗使用 `FLAG_SECURE`。保存复用现有 `ConfigStore.saveApiKey()`：先通过 Android Keystore 加密并读回核对，再提交密文；准备失败保留旧记录。保存本身不发起网络请求，不启动运行时，也不提升访问模式。

取消、空白及非法输入不会清除旧记录。清除使用独立按钮和第二次确认。读取失败显示原有凭据错误状态，不伪装成未配置。保存失败显示 `APPFORGE_MODEL_CREDENTIAL_SAVE_FAILED`，不会把输入值放入错误文案或日志。已启动会话不因配置修改而自动重启。

## 用户操作

1. 在手机或平板进入「AppForge 工作台 → 我的 → DeepSeek 模型凭据」。受限模式也可配置。
2. 在设备上输入自己的 DeepSeek API Key，点击「保存」。短屏下可滚动到输入框及保存/清除操作。不要通过聊天传递 Key。
3. 预期显示保存成功；再次打开显示「已保存」且输入框为空。
4. 显式开启完全访问后，从已安装应用选择自有夹具，进入模型规划，核对发送范围并确认。配置成功不能代替真实模型响应、计划审批、构建和安装验收。
5. 如需移除，重新打开凭据页，点「清除」并确认。预期再次打开显示尚未配置。

## 当前验证（2026-11-18）

- 首次 OPPO 审计安装会话 `203072444` 在用户解锁后完成，沿用原会话。Pad 5 的三轮 USB 安装均返回 `INSTALL_FAILED_USER_RESTRICTED`，未完成审计安装；本节真机结论仅适用于 OPPO。
- 审计暴露受限模式主线程循环：所有前台 Activity 都调用 Web 恢复，而受限拒绝后的完成回调再次请求恢复。修复放在 `ForegroundActivity.onActivityResumed` 的工作台访问门禁；保留虚拟屏前台登记和普通 DSHA/完全访问路径，不改变冻结的运行时资产及描述符。真实初版审计因无法等到空闲被主动终止，后续修复候选可完成同一仪表。
- 320×400 初版表单的三个系统按钮被纵向堆叠，按钮区不滚动，取消与清除发生裁切。保存和清除移入同一滚动内容，系统取消独立保留；清除仍有第二次确认。最终独立审计 APK SHA-256 `66265d1f0e17cc09e6584b146f99a02b14061accb85adc3e54d13ebaaed70602` 通过 8 组真实 Android 资源语言中英文、日夜、短屏与 1/1.3 字体检查：48 项文字检查、24 项居中检查，最低对比度 5.476。输入、保存和清除均可滚动到完整可见，取消始终可见。场景只使用合成状态，不读取或保存用户凭据。
- AppForge 特性开启时，相关 27 类 122 项中 121 通过、1 项普通 DSHA 路径按配置跳过；特性关闭时，前台与旧恢复 3 类 21 项中 19 通过、2 项 AppForge 路径按配置跳过，均零失败/错误。新增凭据 UI 的 6 项与生命周期门禁的 3 个配置用例分别覆盖原记录保全、失败、销毁后回调及三种入口语义。UI 替身存储测试不替代真实磁盘故障联测。
- 已安装非调试候选 `AppForge-ModelCredential-Foreground-QA.apk`，包名 `dsh.android.client.appforge`，code190、minSdk30、arm64；SHA-256 `2ef50dd2e23ce4f6bc85fe2896f197e17016e69c28745c09c39d98b913baccf3`。APK 签名、16 KiB 对齐通过，沿用 QA 证书 `7a84f94245da4ec27d5b6bd6821db13d2a7917379fbdbcd271097bb93d3536fc`。OPPO 安装件摘要一致，应用 ID 10389 与首次安装时间不变，冷启动进入受限模式。
- 同一非调试候选在 OPPO 从「尚未配置」开始，通过真实 UI 保存合成值、留空保存保留、终止 App 后冷启动读取、取消清除保留、确认清除及再次冷启动未配置。原版与既有共存夹具摘要全部不变。测试结束已清除合成值。
- 随后按用户授权自动保存其测试 Key，使用隐藏输入传递到手机并由现有 Keystore 保存，不写入源码、脚本文件、命令日志或凭据输入期间的 UI 取证。宿主同一官方接口的最小请求返回 HTTP 200，仅作为排障。手机首轮任务 `d90240c8-c330-4acf-8fd6-97af44697d1a` 在分析阶段返回 `APPFORGE_MODEL_INCOMPLETE`，未批准或修改 APK；错误分类候选明确显示认证错误。重新保存测试 Key 并恢复原输入法后，真实模型任务 `7bdb4881-6013-417e-8587-16a206263d7f` 进入原生审批并完成构建、签名，产物 `034b6c6b35e34edc1eda302f5ac01284a9529585d67d6c4f20fe935d261e9e0a`。用户随后完成设备身份验证，安装件与产物一致，原版保全，双包正文及横幅对照通过，同一任务的安装、运行和效果回执及导出 JSON 已核对。[真实模型记录](sprint-1.md#f03-自有夹具的模型规划)
- 首次测试编译、异步断言及 API 35 单行文本截断的测试输入问题均保留失败原件。扩展旧 DSHA 恢复测试曾在 AppForge 开启配置下失败，纠正到普通 DSHA 配置后通过；API 34 框架下载完成并核验缓存后使用显式离线目录。初版审计失败与最终通过分开留存，不称一次连续全绿。

本地证据：`build/appforge/model-key-20261118/`，早期日志位于 `build/appforge/model-key-*.log`。这些设备与构建现场不提交 Git。

## 模型失败分类

模型适配器读取锁定 SDK 的 `turn/end`，仅透传固定分类：认证/权限、额度、限流、服务错误、无效请求、上下文、超时和网络。输出 token 上限有独立状态，未完成的其他回合保留 `APPFORGE_MODEL_INCOMPLETE`。不把服务端错误原文或嵌套 cause 写入异常、任务或日志；认证或网络失败不作为格式修复重新规划，仍停止当前任务。

锁定 SDK 的本地 HTTP 服务回归验证 401、403、402、429、503、400 分类和不带敏感错误原文，以及输出上限、正常规划、计划失配、限次修复、取消和工具回合，共 26 项通过。原版资源校验和审批边界保持。此项为受控服务测试，不替代真实 DeepSeek。

错误分类候选 `AppForge-ModelErrors-QA.apk` 的 SHA-256 为 `449467358e89ce6e9215380d23bc1fbd6eed8509d2149185213d7e83c7b4c65a`，同一 QA 签名、非调试、16 KiB 对齐。AppForge 定向 121 通过/1 按配置跳过，OPPO 已在正常退出完全访问和 DSH 后同签名更新，冷启动仍受限。该候选已观察到真实认证失败，以及重新保存凭据后的真实规划和签名正向结果，失败记录保留。

最后补齐 API 30 使用范围标注后，当前源码重新通过 Standard AppForge 构建和 Vital Lint，普通 Low Release 的公共代码编译及 Vital Lint 也通过；Low 未做设备运行验收。最终源码 QA 包 `AppForge-ModelCredentials-Final-QA.apk` 的 SHA-256 为 `24b5f467218ca510272e5b233590b16d55044e6dc9d9b85b9ece7bea795fe82a`，签名及 16 KiB 对齐核验通过。真实模型任务在 `44946735…` 上完成后，正常退出完全访问和 DSH，再同签名更新此最终包；OPPO 安装件摘要一致，冷启动回到受限模式，三态、退出与仅本次会话的冷启动回归均通过，旧任务回执和加密配置保持。[权限回归](standard-candidate.md#2026-11-18-凭据与前台修复候选回归)

随后仅补充日志来源的非调试候选 `d57a1e1c2207e6a8e735fbf91b17d21b3fcbfa2dc70a595c522a8ff4e5ebd1ad` 已在 OPPO 更新并从受限模式导出原任务的 `planner: deepseek`。新旧报告独立比较仅增加审批摘要绑定的已知来源；原模型请求、安装与效果回执不重放。18 项相关回归及 Standard AppForge 构建、Vital Lint 通过。此后续改动不涉及权限或凭据存储，三态证据继续绑定上面的 `24b5f467…`，不替换其 APK 摘要。

## 布局审计复现

独立包构建使用本地 Gradle init script，给 debug build type 设置 `applicationIdSuffix = '.appforge.layoutaudit'`；启用 `-PappforgeSprint0=true` 后执行 `:app:assembleStandardDebug`。确认 APK 身份后，仅在已授权的真机安装。然后运行：

```sh
adb -s 3bf35552 shell am instrument -w \
  -e mode style -e scene appforge-model-key \
  dsh.android.client.appforge.layoutaudit/com.deepseekharness.app.ui.LayoutAuditInstrumentation
```

合成状态截图写入独立审计包缓存 `layout-audit-model-key/`。不得把此场景用于读取真实凭据，不能在实际 Key 输入期间截屏或保存 UI 层级。

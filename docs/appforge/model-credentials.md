# AppForge 原生模型凭据

## 配置范围

工作台「我的 → DeepSeek 模型凭据」为 APK 模型规划和模型命令提供本机配置入口。二者使用 `ConfigStore.readApiKey()`；网页内的独立模型设置不会自动同步到这里。此字段也由 DSH 原生启动读取，替换或清除会影响后续使用该原生配置的请求。

输入框不回填旧值，不参与视图状态保存、自动填充和输入法个性化学习。凭据弹窗使用 `FLAG_SECURE`。保存复用现有 `ConfigStore.saveApiKey()`：先通过 Android Keystore 加密并读回核对，再提交密文；准备失败保留旧记录。保存本身不发起网络请求，不启动运行时，也不提升访问模式。

取消、空白及非法输入不会清除旧记录。清除使用独立按钮和第二次确认。读取失败显示原有凭据错误状态，不伪装成未配置。保存失败显示 `APPFORGE_MODEL_CREDENTIAL_SAVE_FAILED`，不会把输入值放入错误文案或日志。已启动会话不因配置修改而自动重启。

## 用户操作

1. 在手机或平板进入「AppForge 工作台 → 我的 → DeepSeek 模型凭据」。受限模式也可配置。
2. 在设备上输入自己的 DeepSeek API Key，点击「保存」。不要通过聊天传递 Key。
3. 预期显示保存成功；再次打开显示「已保存」且输入框为空。
4. 显式开启完全访问后，从已安装应用选择自有夹具，进入模型规划，核对发送范围并确认。配置成功不能代替真实模型响应、计划审批、构建和安装验收。
5. 如需移除，重新打开凭据页，点「清除」并确认。预期再次打开显示尚未配置。

## 当前验证（2026-11-18）

- 新增 6 项 Robolectric 回归：输入保护、空白/非法值保全原记录、显式保存且保持受限、不可读记录的独立清除确认、存储失败显示错误且不重试或清除、Activity 销毁后的异步完成。与相关 AppForge/Skills 回归合计 26 类 119 项，零失败、错误和跳过。这些 UI 测试使用替身存储，不把它当成真实磁盘提交故障或 Keystore 联测。
- 已构建非调试 AppForge 候选，并增加 `LayoutAuditInstrumentation` 的独立凭据表单场景。布局审计只使用合成状态，不读取或保存用户凭据；覆盖中英文、日夜、320×400 短屏及 1/1.3 字体，检查触摸、居中、裁切、对比度和输入区滚动。该场景强制独立包名 `.appforge.layoutaudit`，无需运行时初始化。
- 非调试候选 `AppForge-ModelCredential-QA.apk`，包名 `dsh.android.client.appforge`，code190、minSdk30、arm64；SHA-256 `41e2ee348e79c54618c862e6a87e3e2afdac45de39718794e2bacb30e07e30d0`。APK 签名和 16 KiB 对齐检查通过，使用既有 QA 证书 `7a84f94245da4ec27d5b6bd6821db13d2a7917379fbdbcd271097bb93d3536fc`，不是 DSHA 正式发布证书。候选尚未覆盖设备上的 AppForge。
- Pad 5 的审计包 USB 安装两次返回 `INSTALL_FAILED_USER_RESTRICTED`，后续转由已授权 OPPO 尝试。OPPO 的独立审计 APK 为 425,563,793 字节（与上方非调试候选不同），已完整传输；系统会话 `203072444` 为 committed/sealed、进度 0.9，系统安装器已打开但锁屏仍在，目标包尚未登记。已请求用户解锁并完成当前系统确认，沿用原会话，不因观察超时另起安装。尚未执行布局仪表、真实 Keystore 保存/冷启动/清除或真实模型正向请求；不能将构建及 Robolectric 结果写成真机通过。
- 首次测试编译的 Robolectric 重载问题、后续异步断言和 API 35 单行编辑器截断造成的测试输入问题均已修正，最终按上述完整选择重跑通过；不是一次连续全绿。原始日志和最终日志分别保留。

本地证据：`build/appforge/model-key-20261118/`，早期日志位于 `build/appforge/model-key-*.log`。这些设备与构建现场不提交 Git。

## 布局审计复现

独立包构建使用本地 Gradle init script，给 debug build type 设置 `applicationIdSuffix = '.appforge.layoutaudit'`；启用 `-PappforgeSprint0=true` 后执行 `:app:assembleStandardDebug`。确认 APK 身份后，仅在已授权的真机安装。然后运行：

```sh
adb -s 3bf35552 shell am instrument -w \
  -e mode style -e scene appforge-model-key \
  dsh.android.client.appforge.layoutaudit/com.deepseekharness.app.ui.LayoutAuditInstrumentation
```

合成状态截图写入独立审计包缓存 `layout-audit-model-key/`。不得把此场景用于读取真实凭据，不能在实际 Key 输入期间截屏或保存 UI 层级。

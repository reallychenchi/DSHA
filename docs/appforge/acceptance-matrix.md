# AppForge MVP 验收矩阵

按 [PRD v0.1](../../doc/DSHA_AI_App_Modifier_PRD_v0.1.md) 第 8.3 节逐项记录。各轮使用的候选包与摘要见所链接的证据。最终候选仍需按实际设备复跑。

| 用例 | 已观察到的结果 | 尚需验收 |
| --- | --- | --- |
| E01 单 APK 改造 | OPPO 同一候选从应用列表选包，审批、改造、签名、经系统首次安装，并分别冷启动两个包验证横幅和正文。[完整链路](sprint-1.md#e01-同一候选的干净目标首次安装) | 独立非调试候选已在 OPPO 从文件入口自动准备工具并完成分析、审批和签名。已为独立候选签出新共存包，系统安装来源未授权时按预期提示。仍需应用列表授权、安装来源授权、首次系统安装和无调试环境验收。[候选证据](standard-candidate.md) |
| E02 Split APK | OPPO 识别 base 加两个拆分，并在单 APK 提取入口显示不支持。[Split 记录](sprint-1.md#续跑记录) | 独立候选已复验本地 APK 集合的拒绝提示，已安装 Split 待在应用列表复验。[候选证据](standard-candidate.md#安装来源引导与前置门槛) |
| E03 异签名覆盖 | App 预检拦截，Android Package Manager 的隔离负向返回 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`。已安装原版摘要一致。[签名与安装记录](sprint-1.md#续跑记录) | 正式候选复验提示和安装前拦截。 |
| E04 资源失配 | OPPO 从系统文件入口导入自有负向夹具，Android 展示分析阶段失配，记录稳定错误码并停止生成签名产物。独立非调试候选已复验。[阶段证据](sprint-1.md#f02-本地-apk-与-e04-android-界面) · [同包回归](standard-candidate.md#同包回归) | 后续出包时复跑。 |
| E05 取消、终止和断网 | 构建期间取消，安装回调中断后主动核对，分析期间断开候选网络后完成本地审批和签名。已安装两个包保持一致。[取消](sprint-1.md#e05-运行中主动取消) · [回调中断](sprint-1.md#e05-安装器回调中断后的核对) · [断网](sprint-1.md#e05-分析中断网与-f11-离线历史) | 独立候选已复验审批前取消，其余中断场景待复验。[候选证据](standard-candidate.md#安装来源引导与前置门槛) |
| E06 ClawHub 获取 | 手机 UI 记录公开搜索超时，收件箱未变化。另有本地 ZIP 启用后由 Harness 实际加载的证据。[在线负向](mvp-exec-plan.md#sprint-2-clawhub-公开获取) · [本地加载](mvp-exec-plan.md#sprint-2-版本启用与停用) | 可达网络下真实 ClawHub 获取、安装并加载。 |
| E07 生成并发布 | 已签名任务生成、逐文件审查、ZIP 导出和本机重新导入匹配均已验证。手机可打开发布预检和设备码入口。[本地导出](mvp-exec-plan.md#sprint-3-草稿与本地导出) · [设备码入口](mvp-exec-plan.md#sprint-3-clawhub-设备码授权) | 作者授权、公开发布及第二台已授权设备获取和执行。 |
| E08 恶意 ZIP | OPPO 对目录穿越与软链接分别返回路径和条目类型错误，无越界写入。独立非调试候选也已拒绝两个输入，收件箱为空。[ZIP 负向](mvp-exec-plan.md#sprint-2-本地-zip-预检) · [同包回归](standard-candidate.md#同包回归) | 后续出包时复跑。 |
| E09 受限与完全访问 | OPPO 普通派发默认拒绝，原生授权后固定探针成功，退出后重新拒绝。后续同台验证监督模式逐次批准和重启回到受限模式。[权限回归](sprint-0-evidence.md#权限与本地-skill-候选) · [监督模式](sprint-1.md#f10-监督模式首段) | 独立非调试候选的新安装已覆盖三态固定探针，完整最终候选仍需复验。[候选证据](standard-candidate.md) |
| E10 高权限不等于 Root | OPPO 核对 App UID，三个权限阶段均未获 Android 设备所有者能力和 `WRITE_SECURE_SETTINGS`。[设备权限回归](sprint-0-evidence.md#权限与本地-skill-候选) | 独立非调试候选三态均已核对拒绝设备级权限。[候选证据](standard-candidate.md) |

## 设备兼容性

| 环境 | 当前已验证范围 | 缺项 |
| --- | --- | --- |
| OPPO PEUM00 `3bf35552`，Android 14/API 34，主 ABI arm64-v8a | 2026-11-09 读取设备属性确认身份。Sprint 0 工具链、Sprint 1 单 APK 链路、Sprint 2 本地 ZIP 和 Recipe、Sprint 3 本地生成与发布预检均有阶段证据。 | 正式候选整机回归、无调试环境 E01、ClawHub 实际在线获取和发布。 |
| Android 15 arm64 模拟器 | APK 选择和提取、默认受限派发与 Android 权限探针预检。[模拟器记录](sprint-0-evidence.md#权限与本地-skill-候选) · [提取记录](sprint-1.md#续跑记录) | 真机安装、性能和联网复用仍需对应真机证据。 |
| Android 11、13、15、16 的其他 arm64 真机 | 待验。 | Android 11 为最低版本，PRD 另列 Android 13/15/16 不同 ROM，以及低内存和低空间专项。 |

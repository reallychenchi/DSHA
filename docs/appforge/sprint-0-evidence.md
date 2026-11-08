# AppForge Sprint 0 验证记录

日期为 2026-11-08。源码基线、设备范围和门禁见 [执行计划](sprint-0.md)。

| 门禁 | 当前结果 |
| --- | --- |
| S0-1 基座 | 固定资产、完整 Standard 打包及 APK 静态校验通过。无线 ADB 安装、首启及原生桥鉴权诊断通过。用户在原生终端复跑通过。OPPO 本地 Skill 导入及实际加载通过。 |
| S0-2 工具链 | OPPO 上的 Linux arm64 PRoot 工具链通过。手机应用终端完整生成并导出同一份已签名 APK，输入摘要保持一致。 |
| S0-3 系统安装 | 用户确认取消、原包启动及异签名覆盖拒绝。收尾再次从手机文件管理器安装同一次重构的 APK，安装字节和启动文本均验证通过。 |
| S0-4 默认受限 | OPPO 冷启动默认受限。Android 原生派发器的固定 APK 工具、工作区和任务 ID 边界通过无线 ADB 验证。通用执行、插件入口和程序化提权请求均拒绝。 |
| S0-5 显式授权 | OPPO 的原生取消、确认和退出通过。相同派发探针在授权前被拒、确认后在应用 UID 下执行、退出后重新拒绝。安全设置权限和设备所有者专用查询在三个阶段均被 Android 拒绝。 |

## 单 APK 宿主实验

执行 `bash tools/appforge/host-single-apk.sh`，使用 JDK 17、Android SDK Platform 34、Build Tools 36.0.0、Apktool 3.0.3、JADX 1.5.6。夹具包名为 `cn.appforge.sprint0.fixture`。JADX 和 Apktool 分别产出 Java 视图与 smali。只替换 `res/values/strings.xml` 中的 `fixture_message`，使用显式指定的 aapt2 2.20-13193326 重构。

原始包和重构包通过 zipalign、apksigner、包名、启动 Activity 以及资源值的静态检查。两个签名证书摘要不同。签名身份每轮独立生成，因此复跑时比较本轮原始包的前后摘要。

- 输入 SHA-256，前后相同：`0f7b566ad88aa6764b48f5518ecb534d2b6f62b00e8507bcd13ba0b63eb1ace3`。
- 重构包 SHA-256：`1d6003052b1c603306e4eecbb023dbe2060d6e88497a8d62245ba262569d1f80`。
- 本机 Apktool 3.0.3 JAR 的 `prebuilt/linux/aapt2` ELF 架构为 x86-64（`e_machine=62`）。手机实验需要另行锁定并验证原生 Linux arm64 的 aapt2 和 zipalign，检查 ELF、解释器及依赖，重构时显式指定 aapt2。

## 默认权限基线

- `ConfigStore.getPermissionMode()` 对缺失设置使用 `danger-full-access`，`PermissionMode.normalize()` 同样将空值、旧默认和无效值归入该档。JDK 17 直接运行基座的 `PermissionModeTest`，两项均通过，证明当前默认语义。
- `WebLifecycleController.runCoreCommand()` 将该值传给 `WebLaunchCommand`，后者导出 `DSH_PERMISSION_MODE`。内置守卫补丁的 `guarded-full-access` 仍设置 `sandbox: danger-full-access`。会话审批、文件/命令能力和 Android 设备授权需要分别验证。
- 基座存在独立终端和可能执行依赖生命周期脚本的插件安装路径。产品门禁需要覆盖这些入口，以及配置恢复、权限写入和桥的实际分派。当前源码证据未用于推断真机上的绕过结果。

## 构建与下一步

- `tools/ci-toolchain.py` 通过。运行时描述符检查实际报 `RUNTIME_INPUT_MISSING_OR_OUTSIDE: app/src/main/assets/dsh-runtime.bin`。固定 SDK/NDK 补齐已启动，需在继续前核对 SDK JAR 和 NDK `source.properties`。
- 已找到 [上游公开源码资产](https://github.com/DSH-APP/DSHA/releases/tag/v0.2.1-rc.2) `DSHA-0.2.1-rc.2-20261022.2100-source.zip`，其公开 SHA-256 为 `ef134fe8713bfa4d6cf3bdea883be1591246d4b78ace16bd924f6d739188425a`。下载返回 HTTP 504，直连请求超时。取得归档后先核对整包摘要，再从归档中只取缺失的离线资产，按当前基座的输入锁逐项校验。
- 宿主测试清单校验通过。基座 fast 首轮 50 项通过、13 项失败。失败包含缺离线资产和测试夹具、Linux 专用检查以及其他基座断言，详情见本地 `app/build/host-tests/manifest.json`。完整权限测试需要官方运行时测试夹具。
- 资产到位后先复跑描述符、生成运行时夹具并重跑关联宿主检查。随后构建独立包名的 Standard 探针包，实测默认入口和单 APK 工具链。测试机未安装本轮 APK。

## 续跑记录

- 已切换到 GitHub 官方资产 API 下载归档，完成以官方 SHA-256 校验为准。公开标签 `c750348` 为当前分支祖先，其运行时描述符、ADB wheel 锁、构建输入锁和应急锁与当前分支完全一致。恢复时只写缺失资产。
- Gradle Wrapper 默认分发请求超时或返回 HTTP 504。已找到官方 GitHub 同版本归档，公布的 SHA-256 与仓库 Wrapper 的锁值一致。构建仍使用 Gradle 9.3.1 和 AGP 9.1.1。
- [手机侧探针](../../tools/appforge/phone-single-apk.sh) 固定输入摘要，在 Linux arm64 上记录关键步骤的退出状态、耗时和峰值 RSS。宿主共用补丁逻辑复跑通过，探针在 macOS 上按预期拒绝执行。探针只生成输出，由用户在系统界面单独执行安装。
- [ReVanced aapt2 v1.1.0](https://github.com/ReVanced/aapt2/releases/tag/v1.1.0) 的候选已通过发布 SHA-256 校验，静态检查确认为 AArch64 ELF。其在手机 Ubuntu 环境中的可执行性和重构结果尚待验证。
- 已按 npm 锁安装官方 DSH 0.2.1-rc.2 原始宿主夹具，Node 24.22.2 下的 Web 冒烟通过。鉴权交换得到 303 和 Cookie，已鉴权入口为 200，未鉴权及无效凭据为 401。此结果仅覆盖 macOS 上未叠加 DSHA 补丁的官方 Harness。
- 源码附件已下载完毕，710,020,013 字节及官方 SHA-256 均匹配。从归档恢复的 9 个离线资产通过当前 checkout 的输入锁。Gradle 9.3.1 归档匹配 Wrapper SHA-256，SDK Platform 37.0 revision 2 和 NDK 26.3.11579264 已补齐。
- Standard 源码编译通过（17 项任务），该次按 CI 配方跳过离线打包。完整资产检查已覆盖 162 个资产和 388 个启动输入。描述符生成器修正了宿主路径排序差异，发布描述符字节和运行时 ID 保持一致。
- 完整打包首轮已通过正式与应急资产生成，macOS 的 AAPT2 Maven 分类包因缺少验签条目被拦截。该 JAR 与 Google Maven 公布的 SHA-256 匹配，已增加精确校验条目，严格依赖校验保持开启。
- 修正后原包名 Standard Debug 与隔离工作树中的独立测试包均构建成功。两包通过 apksigner、zipalign 和 arm64 ABI 检查。隔离包实际包名为 `dsh.android.client.appforge.sprint0`，标签为 AppForge Sprint 0，正式和应急资产均在包内。隔离工作树的包名和显示名变更留在本地 `build/appforge/standard-probe.patch`，用于复核测试身份。该包延续基座权限行为，供 S0-1 启动实验使用。
- `build/appforge/AppForge-Sprint0-Standard.apk` SHA-256 为 `092cccbfa68722ae339db903938b430a802940415bbb26675ad69b950a475699`。
- 隔离包生成后再次预检 OPPO PEUM00（API 34），包管理器未列出原包名或测试包名。系统界面安装和首次打开等待设备侧操作。
- 源码级权限协调器 32/32 和原生授权查询传输 13/13 通过。前者采用受控远程接口，后者采用受控平台 I/O，未执行真机命令。
- 托管宿主运行时夹具生成成功，`archiveCurrent=true`。托管版本的 macOS Web 冒烟也通过 303/Cookie/200 与无效凭据 401，未加载额外用户插件。现有守卫流水线用例未通过，首个允许执行用例缺少现行策略要求的 `workingDirectory.get/ensure` 服务，在分派前被拒绝。该次结果只证明测试夹具缺口，未验证真机权限。原始失败保存在本地 `app/build/appforge-guard-tests/`。
- 手机探针、工具候选和固定输入夹具已打成临时 ZIP，位于 `build/appforge/phone-probe.rdFOCP.zip`，SHA-256 为 `beb3ba149cf376455a501c089fa692a8441818441d084a94be285a3e7bc7445b`。包内 `SHA256SUMS` 可用于手机侧复核。执行前还需核验 Ubuntu 里的 JDK、zipalign、Python 和 GNU time。

## 无线 ADB 首启诊断

- 用户指定使用无线 ADB。已在 OPPO PEUM00（Android 14 / API 34）首次安装 `dsh.android.client.appforge.sprint0`，系统返回 `Success`。已安装 `base.apk` 的 SHA-256 与宿主 APK 一致。
- 2026-11-08 19:03 冷启动进入引导。解压 Ubuntu、Node 并安装离线工具后，`CONFIGURED_TOOLS_CHECK_PROOT` 返回 0，输出 `DSHA_COLD_RUNTIME_READY` 与 `DSHA_UBUNTU_TOOLS_READY`。完整文件校验和提交完成，选择 PRoot 后进入主界面。
- 19:06 Harness Web 分配本机端口并报告鉴权入口就绪。主界面显示 `DSH 已就绪，可进入`，进入工作台后 WebView 渲染了预览版说明。本轮停留在说明页，未进行模型对话。
- 日志另有预览通道连接超时及 `WEB_SESSION_SAVE IOException`，会话持久化待单独排查。本轮证据只覆盖 ADB 安装与基座首启，系统手动安装、取消、异签名覆盖、默认受限和手机单 APK 工具链验收待执行。

## 手机单 APK 与原生桥诊断

- 无线 ADB 使用 `run-as` 发起 APK 自带的 PRoot。在 OPPO PEUM00 上复用已安装 DSHA 的 Ubuntu rootfs，输出 `Linux aarch64`。JRE、解包和测试文件位于独立探针目录。Ubuntu 的 zipalign、GNU time 与依赖通过发布 SHA-256 校验后以 `dpkg-deb -x` 解包，未安装到系统或修改基座包管理状态。
- 实际工具为 Temurin JRE 17.0.21+9、JADX 1.5.6、Apktool 3.0.3、ReVanced arm64 aapt2（`2.19-R.21b16f5-47b0f-63e00`）、Ubuntu zipalign（`1:10.0.0+r36-1ubuntu2`）、apksigner 和 Python 3.12.3。
- JADX、解包、重构、对齐和签名均返回 0。GNU time 分别记录 2.14、1.83、0.81、0.07、0.91 秒，最高单步 RSS 为解包阶段的 267,228 KiB。手机验证原包摘要不变，重构包中的文本为 `AppForge fixture rebuilt`，两包签名证书不同。重构包拉回宿主后再次通过 SHA-256、zipalign 与 apksigner v3 校验。
- 原包 SHA-256 为 `7fb2abbe919ea1382313a77003a187a2b1d8cd5d9d5877fd6a885eb2990979ff`，手机重构包为 `160eb715812a26906ae863ca613ee978291e68fe04634a816d97df4cdca0b35b`。产物及原始计时回执位于本地 `build/appforge/phone-adb-run-01/`。两包已核对并放在手机 `Download/AppForge-Sprint0-20261108/`。
- 已准备手机原生终端入口 `bash /root/appforge-s0-probe/run-from-terminal.sh`。关闭调试后可用它重跑固定输入和记录计时。系统安装器门禁继续使用同一夹具，单独记录取消、异签名拒绝和干净安装后的可见文本。
- 3090 原生授权桥实测：缺失及错误凭据均返回协议体 `[UNAUTHORIZED]`，有效授权经随包 SDK 返回 `available=true`、`globalAllow=false`。活跃 Harness 进程的实际环境仍为 `DSH_PERMISSION_MODE=danger-full-access`。原生桥认证和全局确认均不能替代 AppForge 的受管工具白名单。

## 用户手工验收

- OPPO 原生终端复跑回执为 `PASS: phone-side static checks`。手机私有证据目录为 `/root/appforge-s0-probe/manual-run-20261108-113625`。
- 用户确认系统安装器按步骤符合预期，覆盖取消、原版启动、异签名覆盖被拒及重构版干净安装后显示 `AppForge fixture rebuilt`。安装用例使用预置 Downloads 夹具，终端复跑的产物另存于上面的私有目录。
- 终端和安装器由用户在手机上手工操作。当前回执未单独记录调试开关状态或安装界面截图。原生桥鉴权使用上一轮无线 ADB 诊断证据。

## 权限与本地 Skill 候选

- [独立派发候选](../../tools/appforge/access-workbench.mjs) 使用锁定的官方 `ToolRuntime`，自行创建只含固定工具的注册上下文。14 次派发覆盖固定 APK 读取、绝对路径、相对越界、符号链接、`bash`、`run_code`、插件入口、程序化提权、开启后执行、撤销和重建后的拒绝。此结果限于独立宿主上下文。
- Android 候选通过 `-PappforgeSprint0=true` 启用，默认停在原生受限页面。用户明确确认后才进入原有工作台。本次进程授权不写入备份。撤销时先关闭旧工作台的启动、恢复和桥请求，核验 Web、终端和应急退出后才显示受限页；确认不全时保留退出标记。普通构建不启用候选入口。
- 最终定向 JVM 复跑 9 项通过。包含 API 35 Robolectric 的默认、取消、确认、旧标记及外部启动参数用例，以及原生授权响应和 Web 生命周期回归。较早一轮的 API 34 Web 前台保护测试因本地缺少对应 Robolectric 依赖未能执行，仍需单独补跑。
- 此阶段 Android 受限入口只提供经系统选择器授权的 APK 摘要检查。后续版本的原生派发验证见下节。完整工作台仍沿用上游设备权限与审批边界。
- 宿主 JVM 实际导入两份 Skill 后，锁定的官方 filesystem provider 找到文件，model-facing `skill` 工具读出正文，并保留用户专用调用限制。候选 APK 内置的离线验证脚本也在宿主用同版 SDK 和 [固定 Skill 夹具](../../tools/appforge/skill-probe/SKILL.md) 返回 `APPFORGE_LOCAL_SKILL_LOADED`。
- `AppForge-Sprint0-Access.apk` 包名 `dsh.android.client.appforge.accessprobe`，SHA-256 为 `8e401401d1d59329933f0073cd70b579cbdb9c663eff1ef4af8288f7b4fe65aa`。Standard Debug 打包、签名、对齐、ABI 及内置 Skill 探针字节检查通过。无线 ADB 安装返回 `Failure [-99]`，已将校验一致的 APK 和 `SKILL.md` 放到 OPPO 的 `Download/AppForge-Sprint0-20261108/`，等待用户手动安装及操作。
- 应用户要求，在同一台 OPPO PEUM00 上改用无线 ADB `install --no-streaming`，返回 `Success`。设备已安装的 APK 与上述 SHA-256 一致。

### 布局修复后的 OPPO 无线 ADB 验证

- 通过无线 ADB 同包覆盖安装 `AppForge-Sprint0-Access-Toolbar.apk`，保留应用数据。设备 `base.apk` 与本地 APK 的 SHA-256 均为 `478cfd7faba6f17e04e30fe4cf9cac05579c4f1ab4f770ba703eee5f4644e47d`。
- OPPO 窄窗口宽 366 dp，标题栏从约 320 dp 降至 60 dp。完全访问状态与退出按钮位于独立的 48 dp 行，主工作区从约 214 dp 增至约 425 dp。标题单行省略，终端标签与退出按钮均可操作。
- 冷启动显示受限页。通过 Android 系统选择器读取 `01-original.apk`，页面摘要与输入一致。取消授权后保留在 APK 校验页。明确确认后进入工作台，简易终端执行 `pwd` 返回 `/root`。点击退出后返回受限页，带 `skip_extract` 和 `open_launch` 参数启动也仍进入受限页。
- 再次授权后，从系统选择器导入 `SKILL.md` 至 `/root/.dsh/skills/appforge-s0-local-check/SKILL.md`，应用内探针通过手机 PRoot 中的官方 Skill provider 读取正文，显示 `PASS · APPFORGE_LOCAL_SKILL_LOADED`。此次加载使用离线探针。
- PTY 已验证界面显示、新建会话及输入。ADB 模拟回车未取得 PTY 命令回显，本轮命令执行证据来自简易终端。最后退出完全访问，设备停在受限页，退出标记已清除。

### Android 受管工具派发

- 在 OPPO PEUM00（Android 14）通过无线 ADB 覆盖安装 `AppForge-Sprint0-Access-Agent.apk`。本地及设备 APK 的 SHA-256 均为 `03ba401a303fff78da360e6ca034171e6ef568ea7d7761edaaee94802ea2c374`。同包名、同签名、APK 对齐和受管描述符检查通过。定向 JVM 测试 6 项通过，含旧任务失效、实际软链接拒绝、请求参数校验及旧授权入口回归。
- 在受限页由 Android 系统选择器选取 `01-original.apk`。同一任务 ID 在三个阶段一致，`appforge_inspect_apk` 均返回 12,713 字节和正确的 SHA-256。相对越界、绝对路径及替代文件名均返回 `APPFORGE_APK_PATH_REJECTED`，其他任务 ID 返回 `APPFORGE_TASK_REJECTED`。
- 相同 `bash` 请求在授权前返回 `APPFORGE_TOOL_NOT_ALLOWED`，取消确认后仍停在受限页。原生确认后通过同一派发器实际执行固定探针，返回 `APPFORGE_AGENT_FULL_OK`。退出后回到受限页，退出标记清除，同一 `bash` 请求再次拒绝。任意 Shell 参数在验证入口不开放，`run_code`、`plugin_install` 和 `enableFullAccess` 请求在三个阶段均被拒。
- 退出完成后，终止候选应用进程并带 `skip_extract`、`open_launch` 参数冷启动。新进程仍进入受限页，旧任务未恢复，派发面板要求重新选择 APK。
- 本轮覆盖安装触发既有受管运行时更新，工作台正常打开，之前导入的本地 Skill 文件仍在。OPPO 窄窗口中的标题栏及状态行分别为 60 dp 与 48 dp。现有布局插桩固定指向旧包名 `com.dsh.client`，本轮布局证据来自候选包的真机界面。三阶段脱敏回执在本地 `build/appforge/access-agent-evidence/`。本轮通过原生工具调用验证 Android 派发边界，模型任务编排和正式无 ADB 的权限回归仍需分开记录。

### 权限回归候选与预检

- `AppForge-Sprint0-Permission-Check.apk` 的 SHA-256 为 `4d10d9a73f49cdaebba409602636edf11f51bea295fbbb0a6293436074d4d95b`。同包名、同签名、APK 对齐及原运行时描述符字节一致。定向 JVM 回归 6 项通过。
- Android 15 arm64 模拟器预检确认系统选择器导入、正确 APK 摘要、受限派发、两个设备权限拒绝回执及复制按钮可用。此记录属于 ADB 模拟器预检。设备策略探针通过只读 API 捕获 Android 的 `SecurityException`，安全设置检查读取系统授予状态。
- 原手工方案要求关闭调试并截图。验收口径已按用户说明调整为 App 无调试依赖，允许无线 ADB 执行 UI 自动化及取证。步骤见[执行计划](sprint-0.md#oppo-权限回归)。

### OPPO 权限回归结果

- OPPO PEUM00（Android 14）无线 ADB 同签名覆盖安装。设备 `base.apk` 的 SHA-256 与权限回归候选包一致。设备调试保持开启，ADB 用于装包、启动、界面操作和回执采集，全部权限探针由候选 App 调用。
- 授权前、显式授权后和退出后三份回执的任务 ID 相同，App UID 均为 `10332`，与系统包 UID 相符。APK 摘要正确，越界、跨任务、通用代码、插件安装和程序化提权均被拒。固定 Shell 探针的结果为拒绝、执行成功、再次拒绝。
- `WRITE_SECURE_SETTINGS` 在三个阶段均为未授予，Android 设备策略服务对设备所有者专用的只读查询在三个阶段均抛出 `SecurityException`。取消授权仍在受限页，退出后冷启动仍为受限页且要求重新选 APK。回执保存在本地 `build/appforge/access-formal-oppo/`。

### Sprint 0 退出验证

- 旧证据中的终端复跑产物与系统安装器安装产物来自不同运行。收尾使用独立包名 `cn.appforge.sprint0.closeout` 的自有夹具。OPPO 应用终端以普通 Android 应用 UID 启动 PRoot，完成 JADX 分析、Apktool 解包、文本替换、重构、对齐、签名与原包摘要复核，再由该应用终端导出 `03-s0-closeout.apk`。五阶段退出码均为 0，最高 RSS 为解包阶段的 261,996 KiB。
- 输入 SHA-256 为 `aa55256eb8dfc4f537457626dd6c5c2449d4e876253a93d38b308511a73786fc`。本次重构、导出及系统安装后 `base.apk` 的 SHA-256 均为 `77de674c025be4a1525f7d1ce560069412cfd7ad88960f35a3877d2a8e9ae198`。OPPO 系统安装器显示「来自文件」和「安装完成」，启动显示 `AppForge fixture rebuilt`。既有夹具的已安装 APK 摘要复核一致。
- 受限候选收到外部 `dsha://install` 意图后进入受限页，设备服务清单中无该候选的桥、Harness 或应急服务。结合前述真机回执验证了受限和显式授权边界。
- 收尾定向 JVM 测试 7 项通过。新增用例模拟写入恢复后的旧工作台 `danger-full-access` 偏好，验证它无法授予 AppForge 完全访问。此用例覆盖偏好与授权的边界。
- 按用户确认的 App 独立运行口径，Sprint 0 退出条件已满足。无线 ADB 用于夹具准备、界面操作及取证，工具链由手机应用运行，APK 经 Android 系统安装器安装。记录位于本地 `build/appforge/sprint0-closeout/`。

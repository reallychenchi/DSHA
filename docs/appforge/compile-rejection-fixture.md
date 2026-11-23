# 用自有 APK 验证编译失败后的有限重新规划

此夹具只测试失败处理，不承诺模型能修复输入中的任意问题。不要把负向包安装到手机，也不要覆盖已有 Reader 或改写受管工具。

## 控制包与负向包

构建器从仓库自有 Reader 源码复制出独立包 org.appforge.samples.replanprobe，保留正文开关和广告常量方法，另加没有代码引用的 plurals/compile_rejection_probe。

控制包的数量键为 one/other。负向包在签名前只把编译表中的 other 键改成 one，因此解包后出现两个 quantity="one"。DEX、Manifest、资产和其余资源不变。字段布局依据 [AOSP Android 15 ResourceTypes.h](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android-15.0.0_r1/libs/androidfw/include/androidfw/ResourceTypes.h)；辅助程序只接受本夹具的包名、成员和表结构，显式解析 UTF-8/UTF-16 字符串池，并限制大小、拒绝覆盖。

两包使用同一个临时测试证书签署。构建器退出时清理测试私钥；它不是用户或产品的签名身份。输入身份、唯一资源变更、构建源码和公共证书摘要存于生成目录的 fixture-proof.json。APK、密钥、设备数据及本机诊断不提交 Git。

## 构建与宿主预检

需要已有 JDK 17、Android SDK 34/Build Tools 37、项目已准备的锁定 Apktool/JADX；脚本不下载依赖，不使用模拟器。

    bash tools/appforge/build-compile-rejection-fixture.sh
    node tools/appforge/verify-compile-rejection.mjs <上一步生成的目录>

设置 JAVA_HOME、ANDROID_HOME 后执行。构建器打印负向 APK 路径；预检使用同目录的控制包和 fixture-proof.json。

预检必须实际完成：

- 控制包经 Apktool 解包、重建成功。
- 负向包经 Apktool/JADX 和产品分析器扫描，广告方法与标题仍是支持的候选。
- 通过产品补丁器修改广告常量和标题，并核对规范审批摘要；故障 plurals 保持不变。
- 真实重建退出 1，AAPT2 报 duplicate quantity 'one'，产品分类器识别 APPFORGE_GENERAL_BUILD_REBUILD_FAILED。
- 两份签名输入逐字节保持不变。

preflight.json 的 PASS 只表示上述宿主对照成立，负向构建本身仍失败；它不代表 Android 编排、模型重新规划或安装通过。

## 2026-11-23 当前证据

当前生成目录为 build/appforge/compile-rejection-fixture.Sx7lOy/：

| 对象 | SHA-256 |
| --- | --- |
| 控制 APK，12,783 字节 | e3ec777d6bddf0afb136b6319323b489180381b63cd150cbcb986edd91fa7b55 |
| 负向 APK，12,783 字节 | 07b02d3363b136c2d958139a909b5411f86e43f19e4a6c48260dbbfdc920658b |
| 仅用于此夹具的公共证书 | 64f2bfff49cfb58edcd844a200e15471262e902eccfe124986fc584ea2ad037a |

build/appforge/compile-rejection-check.OfSfuf/preflight.json 已通过初次宿主对照。发送前预览发现长类路径被隐私检测误判，故该结果不能证明模型可见广告方法。修订后的 build/appforge/compile-rejection-check.ePvBQY/preflight.json 再次完成真实控制/负向编译，并明确核对 modelCanSeeBothSelectedCandidates=true；14 项扫描、12 项补丁回归以及既有 Reader 实际分析/修改/重编译也通过。原件和未使用的故障资源保持不变。构建器首次因类型名池使用 UTF-16 而停止，补齐显式格式解析后通过；宿主验证首次把 CLI 结尾换行纳入审批摘要而被产品拒绝，按原有规范摘要修正验证器后才完成。产品审批规则和工具未改。最终大小/防覆盖修订从同一控制原件生成的负向未签名包，与已签名夹具的输入逐字节相同，见 resume-device-20261123/compile-helper-current-source-check/proof.json。

手机阶段：只将负向包导入 OPPO 本地分析，设置最多一次重新规划，审核实际发送摘要与新计划。必须保留父任务失败、子任务关系、原件、真实非零工具回执和每份新计划的独立审批；预算耗尽或模型不支持时明确停止，不签名安装，也不把换标题声称为修复了复数资源。当前进展与最终结果以 [执行台账](mvp-exec-plan.md) 为准。


Android 阶段已于 2026-11-23 在 OPPO 默认受限完成：父编译真实失败、新子计划单独审批后再次真实失败，预算归零停止；两份产品日志、原包与五个已安装包保全及冷启动记录均已核对。[完整验收](mvp-exec-plan.md#2026-11-23-真实编译失败的有界重新规划验收)。这不表示故障资源已修复，也未安装负向夹具。

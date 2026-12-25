# Changelog

## 2026-12-25 — v0.2.1

- **重新构建以复核 VirusTotal 告警（功能同 v0.2.0）**：仅把 `versionCode` 2→3、`versionName` 0.2.0→0.2.1，重新执行测试、`:app:assembleRelease`、zipalign 与 apksigner；除 `AndroidManifest.xml` 和签名文件外，APK 内其余 908 个条目与 v0.2.0 完全一致（两个 DEX 相同）。
  - 原因：v0.2.0 的 APK（SHA-256 `787be0b6d7edbe3be673c1bc1ef1a78371a01cc74e3c142d0a5cf54442854d94`）在 VirusTotal 被 2 家报毒：Google `Detected`、Ikarus `Trojan-SMS.AndroidOS.FakeInst`（两者 method 均为 `blacklist`；统计 2 malicious、65 undetected、7 type-unsupported）。需要重新构建并扫描，确认告警是否与具体构建哈希相关。
  - 结果：v0.2.1 APK（14,470,595 字节，SHA-256 `66a76c2901f9cf9b343850f403c5d62ead30e118d467896d2f0e9d2c206a58a0`）在 VirusTotal 仍是同样的 2 家命中（页面 2 / 66；统计 2 malicious、64 undetected、1 timeout、7 type-unsupported，共 74 个引擎条目），说明与哈希/版本号无关。本地核对：清单只声明 `INTERNET` 与自签名权限，无短信/电话/无障碍/设备管理员权限，无 native `.so`，DEX 无短信、动态加载、命令执行调用，唯一外部业务地址为 DeepSeek API，判断为疑似静态引擎误报；没有厂商复核结论，不能保证绝对安全。
  - 影响：v0.2.1 与 v0.2.0 功能一致，仅版本号变化；`README.md` 的当前版本/下载文件名/已知限制更新为 v0.2.1，并新增「病毒扫描」小节和 `assets/virustotal-0.2.1.png` 报告截图。发布 v0.2.1 Release（tag `v0.2.1`，资产 `YunChong-Reader-0.2.1.apk` + `SHA256SUMS.txt`）。cangku.moe 稿件 230604 已从 v0.1.0 更新到 v0.2.1 并补充扫描结果，重新提交审核。
  - 验证：使用仓库 Gradle Wrapper 8.9 重跑 `:core:test :app:testDebugUnitTest`（20 个 core 测试类 128 项 + 1 个 app 测试类 8 项，共 136 项，0 失败/错误/跳过）；`:app:assembleRelease` 成功（含 `lintVitalRelease`）；`zipalign -c -p 4` 通过；`apksigner verify` v2+v3 签名有效，证书 SHA-256 `5cefdf6a75c46f5145a033ef42675a3971a92e5f61bab040b95fb5a105b3716c` 与 v0.2.0 相同；`aapt2 dump badging` 为 versionCode 3 / versionName 0.2.1 / minSdk 24 / targetSdk 35。

## 2026-12-23 — v0.2.0

- **长按选字：复制、直接搜索、全选、分享**：阅读页长按正文约 450ms，按系统词边界选中落点所在的词，显示选区高亮、两端手柄和触感反馈；按住不松手拖动可向两侧扩选，松手后拖手柄可按字扩选（支持跨行）。浮动工具条提供**复制**（写系统剪贴板并提示字数）、**搜索**（选区折叠空白后填入全文搜索并立即执行；选区比邻近窗口长时会放大窗口，上限 200 字）、**全选**和**分享**（系统分享面板）。点选区外、按返回键、翻页或打开底栏都会收起选区；选区存在时点翻页区只收选区、不会误翻页；配色随日 / 夜主题，工具条会自动避开屏幕边缘。
  - 为什么：`SurfaceView` 没有系统选字，之前无法复制句子或直接搜索。
  - 影响：新增长按手势；普通点击翻页、滑动翻页、边缘调节亮度 / 字号、下拉书签不受影响。
  - 验证：新增 `SelectionQueryTest`（4 项）。真机验证了选词、长按拖动、手柄跨行扩选、复制后粘贴核对、搜索预填、全选、点选区外 / 返回 / 翻页保护、夜间配色和系统分享面板。
- **「提醒」式删除确认 + 记住「删除源文件」**：书架多选删除改为「提醒」弹窗：标题「提醒」、正文「是否确认删除《书名》？」（多本为「选中的 N 本书」）、可勾选的「删除源文件」+ 说明小字、按钮「否 / 是」。勾选状态保存在 `SharedPreferences("shelf")` 的 `delete_source_file`，只在点「是」确认时写入，下次沿用；没有可删源文件的书会禁用勾选并提示，不覆盖已有记忆。
  - 为什么：旧版用「仅删除记录 / 同时删除原文件」的单选、每次默认重置，要重新选；旧源目录只持久化了读权限，勾了也可能删不掉源文件。
  - 修复旧版源目录只持久化读权限导致 `DocumentsContract.deleteDocument` 报 `SecurityException`、外部原文件删不掉：新选源目录直接持久化读写授权；删除前若发现旧目录只有读授权，会弹「需要重新授权」并用系统文件夹选择器重新选一次该目录，拿到读写授权后自动继续删除（`SourceDirDao.updateTreeUri` 写回可能不同的 URI 编码）。一个源目录授权一次后，后续删除直接成功。
  - 验证：真机上重新授权后原文件被真正删除，提示「外部原文件已删 1 个」；重启后复选框记住上次选择，下次删除不再要求重新授权并直接成功。
- **源目录增量扫描与导入**：
  - 为什么：大量 TXT 的导入 / 重扫以前只有一条 Toast，看不到进度；每次预览按书名 + 大小比对也容易把同名同大小但不同位置的书误判。
  - 新增扫描 / 导入进度弹窗：枚举时显示正在查看的文件夹，处理时显示「正在导入 / 更新 n / total」和《当前书名》，可取消；「发现源目录更新」与结果弹窗列出新增 / 变化书名名单。
  - 新增纯 Kotlin `ScanPlanner` 与源文件指纹（大小 + 修改时间）：没变的书不重读，只复制新增的书、只刷新大小或修改时间变化的书；源目录里消失的书只计「缺失」，不自动删书架。新选文件夹的预览、确认导入、重新扫描共用同一套进度 UI。
  - 判重改为按 SAF 位置：目录导入按「源目录 + 相对路径」，单文件导入按文档 URI（`book.sourceUri`）；对重复的「导入文件」和目录扫描给出「已在书架」提示。Room 3 → 5 自动迁移，新增 `book.sourceSize`、`book.sourceLastModified`、`book.sourceUri`，保留已有书架与阅读进度。
  - 「立即增量添加」复用刚体检的枚举结果（5 分钟内有效），不再二次全量枚举，也不再弹「正在扫描文件夹」；有新增 / 更新时结果只显示这次处理的书名，不再显示「发现 N 本 · 未变 N 本」。手动「重新扫描」仍会完整枚举比对。
  - 验证：新增 `ScanPlannerTest` 11 项；真机验证了扫描进度、取消、指纹更新、新增 / 变化名单、路径判重和 Room 迁移；实测点「立即增量添加」后直接显示「扫描完成 · 新增 1 本」。
- **文本工具新增「智能格式化」**：`NovelFormatter` 可统一段首缩进（2 个全角空格 / 1 个 / 不缩进）、清理行首尾空白、折叠空行、统一换行；章节标题（优先本书目录规则）与 `***`、`——`、`……` 等分隔线不缩进，可选先合并硬换行。先显示改动行数 / 段数 / 清理字符数及最多 4 组前后样例，再「应用到全文」写入修复缓存（可清除；写回文件仍走「写回本书文件」）。只改排版空白，不改正文文字和标点，重复执行幂等。
  - 为什么：不少 TXT 的段落缩进不统一（没缩进、四个空格或 Tab），手动逐段整理不现实。
  - 验证：新增 `NovelFormatterTest` 12 项；真机预览 / 应用 / 缓存清理已覆盖。
- **界面修复**：阅读页右上角「详情 / 文本」按钮底色改为与底栏一致（日 / 夜分别取底栏色），修复原来在正文和背景图上几乎看不清的问题。
- **验证**：`./gradlew :core:test :app:testDebugUnitTest --rerun-tasks --no-daemon` 全部通过（20 个 core 测试类 128 项 + 1 个 app 测试类 8 项，共 136 项，0 失败 / 0 错误 / 0 跳过）；`:app:assembleRelease` 通过（含 `lintVitalRelease`）。发布包 `YunChong-Reader-0.2.0.apk`：versionName 0.2.0 / versionCode 2 / minSdk 24 / targetSdk 35，`allowBackup=false`，与 v0.1.0 相同的开发签名证书（SHA-256 `5cefdf6a75c46f5145a033ef42675a3971a92e5f61bab040b95fb5a105b3716c`，v2+v3 签名有效），`zipalign -c -p 4` 通过；大小 14,470,595 B，SHA-256 `787be0b6d7edbe3be673c1bc1ef1a78371a01cc74e3c142d0a5cf54442854d94`。

## 2026-12-19 — v0.1.0 首个公开预览版

- **公开仓库整理**：重写 `README.md` 为公开项目介绍（功能、下载安装、从源码构建、已知限制、隐私与许可）；新增 `THIRD_PARTY_NOTICES.md` 和内嵌字体的 `OFL.txt`；公开历史从干净快照开始，不包含旧版 APK、反编译产物或内部开发笔记。
  - 为什么：旧 README 是逆向工程阶段的自用说明，含本地路径与不适用于公开仓库的约定。
  - 影响：公开分支只保留 `reader/` 源码、README、CHANGELOG 和第三方声明。
- **可复现构建**：在 `reader/` 加入 Gradle 8.9 Wrapper（`gradlew`、`gradlew.bat`、`gradle-wrapper.jar`），并在 `gradle-wrapper.properties` 固定 `distributionSha256Sum`；移除 `gradle.properties` 中写死的本机 `java.io.tmpdir` 路径；新增 `.gitattributes` 统一换行与二进制属性。
  - 为什么：让任何人拿到仓库后都能用固定版本的 Gradle 构建。
- **导入格式与当前能力对齐**：`BookImporter` 仅扫描/导入 `.txt`，移除未实现的 EPUB 导入入口和 `FORMAT_EPUB` 常量；相关界面提示改为「TXT 文件」；更新书籍实体的格式注释。
  - 为什么：v0.1.0 的阅读引擎只解析 TXT，此前导入 EPUB 后无法正常阅读。
  - 影响：不影响已有 TXT 书籍；文件夹预览不再列出 EPUB。
- **隐私加固**：`AndroidManifest.xml` 将 `android:allowBackup` 改为 `false`。
  - 为什么：应用私有 SharedPreferences 中可能保存用户自己的 DeepSeek API Key，避免随系统备份离开设备。
- **验证**：使用仓库内 Gradle Wrapper 8.9 重跑 `:core:test`（17 个测试类、102 项）与 `:app:testDebugUnitTest`（1 个测试类、8 项），共 110 项全部通过、0 失败；`:app:assembleRelease` 通过（含 `lintVitalRelease`）。`app-release-unsigned.apk` 经 `zipalign -p 4`、`apksigner sign` 后生成开发签名的 `YunChong-Reader-0.1.0.apk`（14,409,043 字节，versionName 0.1.0 / versionCode 1 / minSdk 24 / targetSdk 35，v2+v3 签名有效）；`aapt2 dump xmltree` 确认 `allowBackup=false`；SHA-256 为 `e9dd524d7f1f7c890d72c4030bee6b10a81f57fe852c47489c1e9d7f6037543e`，并写入 `dist/SHA256SUMS.txt`。

## 2026-12-08 — 2026-12-16 内部开发阶段（摘要）

- 从零搭建 `reader/` Android 工程：`core` 纯 Kotlin 文本引擎与 `app` 界面层。
- 完成 TXT 书架导入、Room 持久化、预分页与自定义阅读视图。
- 完成多关键字/邻近全文搜索、目录自动识别与规则模板、书签、阅读进度。
- 完成排版/外观设置、日/夜模式、自定义背景、内置及导入字体。
- 完成错误断行修复、编码探测/切换、简繁转换与写回保护。
- 完成目录规则多选与 AI 推断、目录自动定位、文本工具与多轮交互打磨；内部阶段共 102 项核心测试。

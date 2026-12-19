# Changelog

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

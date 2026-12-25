# 云虫阅读 · YunChong Reader

一个本地优先的 Android TXT 小说阅读器，使用 Kotlin 编写。

**当前版本：v0.2.1** · 最低 Android 7.0（API 24） · targetSdk 35

> 本项目是一个独立的第三方实现：参考早期「云虫爱看」的阅读体验，在 Kotlin 中重新实现。与「云虫爱看」原开发方无关，本仓库不包含官方 APK 或反编译产物。

## 功能

- **书架与导入**
  - 通过系统文件选择器（SAF）导入单个 TXT，或批量导入整个文件夹。
  - 导入前预览，自动去重：源目录按「目录 + 相对路径」判断，单文件按 SAF 文档位置判断（都不再看书名）；重复的「导入文件」也会提示已在书架。首次导入、确认导入和重新扫描都会显示进度、当前查看的文件夹或正在处理的《书名》，可随时取消。
  - 已授权的源目录按「文件大小 + 修改时间」指纹做增量扫描：没变的书不重读，新增的才复制，源文件变了才刷新副本。打开书架或源目录页会自动检查更新，有新书时列出书名名单、「立即增量添加」；再次选中已登记的文件夹也直接走增量同步。点「立即增量添加」会复用刚体检的枚举结果，不再二次全量扫描；只有手动「重新扫描」才重新枚举整棵目录树。
  - 可在列表和网格视图间切换。
  - 可按子文件夹生成分组、搜索和排序；长按进入多选，支持批量移除或删除。删除前弹「提醒」确认框，可勾选「删除源文件」同时删除外部 TXT 原文件（不可恢复）；勾选状态会被记住，下次沿用。只有旧版遗留读授权的源目录，会先引导重新选择该文件夹授权一次再删除。
- **阅读与排版**
  - 按章节切分、预先分页，使用自定义 `SurfaceView` 绘制正文，自动保存阅读进度。
  - 可调字号、行距、段间距、左右边距、上下页衔接、翻页滑动距离和翻页动画。
  - 点按分区翻页、左右滑动翻页；边缘上下拖动调节亮度或字号。
  - 顶部仅保留时间与电量；呼出进度条后显示百分比、书签状态和日夜切换。
  - 日间/夜间模式，支持自定义背景图、背景不透明度、模糊和文字遮罩。
  - 内置「霞鹜文楷 Lite」字体，也支持从本地文件导入字体。
- **目录与全文搜索**
  - 自动识别章节；支持多选预置目录规则、自定义行首正则，以及独立的 AI 推断面板。
  - 打开目录时自动定位到当前章节。
  - 多关键字全文搜索与邻近搜索，结果带上下文片段并可跳转。
- **书签与文本工具**
  - 长按正文选词（按系统词边界），按住拖动或拖两端手柄扩选（可跨行）；工具条提供**复制、直接全文搜索、全选、分享**。点选区外、按返回键或翻页会收起选区；选区存在时点翻页区只收起选区，不会误翻页。
  - 在当前页添加/取消书签，从书签列表跳转或删除。
  - 自动探测常见 TXT 编码，也可手动切换 UTF-8、UTF-16LE、GB2312 并重新加载。
  - 修复被硬换行截断的段落：先预览、再应用；支持简繁转换。
  - 智能格式化：统一段首缩进（默认 2 个全角空格）、清理行首尾空白，章节标题和分隔线不缩进，可先合并硬换行；先看统计与前后样例再应用，只改排版不改正文文字和标点。
  - 「写回本书文件」写回的是应用私有目录中的副本，并带有原编码无法表示新字符时回退 UTF-8 的保护。**改书前请先自行备份。**

## 下载与安装

前往 [Releases](https://github.com/stjianshen/YunChong-Reader/releases/latest) 下载最新 APK 和 `SHA256SUMS.txt`：

- `YunChong-Reader-0.2.1.apk`：Android 7.0 及以上可安装，包名为 `com.yunchong.reader`。v0.2.1 与 v0.2.0 功能相同，仅为复核 VirusTotal 告警而重新构建（`versionCode 3`）。
- 下载后可使用 `sha256sum -c SHA256SUMS.txt`（Linux/macOS）或 `Get-FileHash <apk> -Algorithm SHA256`（Windows PowerShell）核对校验值。
- 在手机上允许浏览器或文件管理器「安装未知来源应用」，然后打开 **云虫阅读**。首次使用点右下角 **＋** 导入 TXT。

> Release APK 使用开发签名，仅用于个人侧载体验，不适合应用商店分发。若手机上已有使用其他签名构建的 `com.yunchong.reader`，覆盖安装会失败；需先卸载旧版（会清除应用数据）。

### 病毒扫描

`YunChong-Reader-0.2.1.apk` 已于 2026-12-25 提交 [VirusTotal](https://www.virustotal.com/gui/file/66a76c2901f9cf9b343850f403c5d62ead30e118d467896d2f0e9d2c206a58a0) 多引擎扫描：

- 页面显示 **2 / 66 家安全厂商报毒**：Google 报 `Detected`，Ikarus 报 `Trojan-SMS.AndroidOS.FakeInst`；其余 64 家未检出、1 家超时、7 家不支持该文件类型（共 74 个引擎条目）。两家命中的 `method` 都是 `blacklist`。
- 本地核对：APK 清单只声明 `INTERNET`（用于用户主动触发的 AI 推断）与自签名权限，没有 `SEND_SMS` / `READ_SMS` / 电话状态 / 无障碍 / 设备管理员等权限；没有 native `.so` 库，DEX 中未发现短信、动态加载或命令执行调用，外部业务地址只有 `https://api.deepseek.com/chat/completions`。v0.2.0 与仅改版本号重新构建的 v0.2.1 均只有这 2 家命中，倾向静态引擎误报；但没有厂商复核结论，不能保证绝对安全，请核对 SHA-256 或从源码自行构建。

![VirusTotal 扫描结果：2 / 66 家安全厂商报毒](assets/virustotal-0.2.1.png)

## 从源码构建

环境要求：

- JDK 17
- Android SDK Platform 35 与 Build-Tools 35.0.0
- 设置 `ANDROID_HOME`（或 `ANDROID_SDK_ROOT`）；Gradle Wrapper 使用 8.9，首次构建时会自动下载

```bash
git clone https://github.com/stjianshen/YunChong-Reader.git
cd YunChong-Reader/reader

# JVM 单元测试
./gradlew :core:test :app:testDebugUnitTest

# 构建可安装的 debug 包
./gradlew :app:assembleDebug
# 输出：reader/app/build/outputs/apk/debug/app-debug.apk

# 构建未签名 release 包（需自行使用自己的 keystore 做 zipalign + apksigner）
./gradlew :app:assembleRelease
```

Windows 命令提示符 / PowerShell 中把 `./gradlew` 换成 `.\gradlew.bat`。

本项目为应用设置了 `minSdk 24`、`compileSdk 35`、`targetSdk 35`。签名密钥不随仓库分发，`.gitignore` 已忽略常见 keystore 文件。

## 项目结构

```text
.
├── CHANGELOG.md
├── README.md
├── THIRD_PARTY_NOTICES.md
└── reader/
    ├── app/       Android 应用层：书架、阅读页、目录、搜索、文本工具、Room 数据层
    ├── core/      纯 Kotlin 核心：编码探测、文本整理、分章、分页、搜索、简繁转换
    └── gradle/    Gradle Wrapper 与版本目录
```

`core` 不依赖 Android，可在 JVM 上直接跑单元测试；`app` 负责界面与持久化。

## 已知限制

- **仅支持 TXT**。EPUB、MOBI、AZW、PDF、UMD 等格式尚未实现。
- v0.2.1（与 v0.2.0 功能相同）主要在 Android 17 真机上验证；其他系统版本可能存在未发现的问题。
- 夜间模式覆盖阅读页与详情页，部分底部弹层仍使用浅色配色。
- AI 推断目录规则固定调用 DeepSeek 的 OpenAI 兼容接口，需要自备 API Key、联网，并可能产生费用。输入欠佳或网络失败时会保留原目录规则，不会自动应用推断结果。

## 隐私与权限

- 应用声明 `INTERNET` 权限，仅用于用户主动触发的「AI 推断目录规则」。
- 没有账号、广告、统计或遥测；本地阅读、搜索、导入不需要联网。
- 使用 AI 推断时，会把**勾选的章节标题样例行和少量上下文**发送到 `api.deepseek.com`；关键字搜索与勾选在本地完成。
- API Key 保存在应用私有的 SharedPreferences 中，未加密；应用已关闭系统备份（`allowBackup=false`）。清理应用数据会同时删除书架、阅读记录和已导入副本。

## 许可

本仓库暂未添加顶层的 `LICENSE` 文件，作者保留权利；第三方组件与字体遵循其各自许可，详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。如需以明确的开源许可证复用代码，请先通过 Issue 联系作者。

# Paper — 纯本地的 Android 办公套件与文件管理器

Paper 是一款**完全离线**的 Android 应用：Word / Excel / PowerPoint 编辑、PDF 阅读与编辑、压缩包管理和类 Apple「文件」风格的文件管理器。
APK 不申请 `INTERNET` 权限，没有账号、云、后台服务器、遥测或广告，飞行模式下全部功能可用。

- 安装包：`release/Paper.apk`（release，已签名）· `release/Paper-debug.apk`（debug，包名 `com.paper.office.debug`，可与正式版并存）
- 最低 Android 8.0（API 26），目标 API 35
- 文档：`docs/01-技术可行性报告.md` · `docs/02-依赖与许可证清单.md` · `docs/03-功能清单.md` · `docs/04-测试报告.md`

## 目录结构

```
app/                     Application、MainActivity、外部 Intent（VIEW/SEND/SEND_MULTIPLE/GET_CONTENT）、根导航
core/common              格式枚举、文件名/大小/日期工具
core/design              Liquid Glass 设计系统（Tokens、主题、毛玻璃栏、组件、线性图标）
core/database            Room：最近、收藏、回收站、草稿
core/storage             文件仓库、SAF/ContentResolver 外部文件、原子写入、FileProvider 分享、设置（DataStore）
core/navigation          路由、DocumentSession（来源/可写性判断）、EditorSaveState（自动保存、冲突、另存为）
core/file-engine         引擎：DOCX/DOC/RTF/ODT/TXT、XLSX/XLS/CSV/ODS、PPTX/PPT、PDF、压缩包、格式检测
feature/home|files|document|spreadsheet|presentation|pdf|archive|settings   各界面
release/                 APK、签名密钥（paper-release.jks + keystore.properties，请妥善保管，勿外传）
```

## 构建

所有工具链都在 D 盘：JDK 17 `D:\PaperDev\jdk17`，Android SDK `D:\PaperDev\android-sdk`，Gradle 缓存 `D:\PaperDev\gradle-home`。

```powershell
. D:\PaperDev\env.ps1; Set-Location D:\Paper; .\gradlew.bat :app:assembleDebug :app:assembleRelease
```

```powershell
. D:\PaperDev\env.ps1; Set-Location D:\Paper; .\gradlew.bat :core:file-engine:testDebugUnitTest
```

release 构建读取 `release/keystore.properties`。文件不存在时构建出未签名的 release 包。

## 设计要点

- **真编辑，不是“提取文本再生成”**：DOCX 在原始 XML 上修改，未改动的段落、表格、图片、书签、域代码、页眉页脚逐字节保留；PPTX 直接编辑 DrawingML；XLSX/XLS 使用 POI 原生对象模型。
- **来源透明**：DocumentSession 区分本地可写、只读、临时缓存（微信/QQ 等）、SAF 授权四种来源。无法写回时明确提示“另存为”，绝不假装已修改原文件。
- **数据安全**：写入先写临时文件，fsync 后原子替换；编辑中实时保存草稿，崩溃或进程被杀后可恢复；保存前检查外部修改冲突和剩余空间。
- **诚实标注限制**：PDF 区分“批注 / 叠加层 / 表单填写 / 页面操作”，不声称支持修改 PDF 原文；RAR 只解压不创建（unRAR 许可）。

## 已知限制（另见功能清单）

- Word 编辑视图为连续流式排版，分页只在导出 PDF 时进行；复杂元素（文本框、公式、SmartArt、修订）以只读块原样保留。
- DOC / PPT 旧格式只导入，保存为 DOCX / PPTX；ODT / ODS 只导入。
- 幻灯片文字格式按整个文本框应用；表格只读显示。
- 表格中图表在图表面板中显示和创建，不悬浮在网格上。
- PDF 签名是图片叠加，不是数字证书签名。

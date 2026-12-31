# CalendarLite 构建说明

> 对应需求文档第7节"构建与交付门槛":换一台机器按本说明应能构建出等价 APK。
> 本文件内容已按同行审查与 2026-12-31 构建验证后的实际代码状态更新。

## 环境要求

- Android Studio(建议用当前稳定版)。
- JDK 17。
- 本仓库**已包含 Gradle Wrapper**(`gradlew`、`gradlew.bat`、`gradle/wrapper/gradle-wrapper.properties`、
  `gradle-wrapper.jar`),版本锁定 **Gradle 8.9**(与 `build.gradle.kts` 里的 **AGP 8.7.0** 官方最低要求匹配——
  第三轮复审发现最初锁的是 8.7,和 AGP 8.7.0 要求的 8.9 不兼容,已经改正)。
  Unix/macOS 上第一次用可能需要你自己执行 `chmod +x gradlew`,这个可执行权限位没法通过写文件内容的方式设置。
- 本仓库**已包含 `app/proguard-rules.pro`**(目前是保守的空规则集,`isMinifyEnabled=false`
  时不影响构建;真正开混淆打包时如果运行时报类找不到,优先从这里补 `-keep` 规则)。
- 本仓库未提供签名密钥(`keystore`)。正式发布版签名密钥由项目持有者单独保管、
  加密备份,不进本仓库;调试构建用 Android Studio 默认的 debug keystore 即可。

## 构建步骤

```bash
# 解压本压缩包后,项目根目录就是解压出来的这个文件夹本身(里面直接是
# settings.gradle.kts / app / build.gradle.kts 等),不需要再 cd 进一层"android"子目录。
./gradlew assembleDebug      # 调试包
./gradlew assembleRelease    # 发布包(需要先配置签名)
./gradlew test               # 跑 JVM 单元测试(recurrence 模块 + ics 模块,只有最早写的两个文件,
                              # 本轮新增的 href 规范化/ICS定点patch/时区解析等逻辑还没有补测试)
./gradlew lint               # 静态检查,结果需要在交付说明里记录(通过与否都要写)
```

**原始交付包未执行过上述命令**——作者交付时没有 Android/JDK/Gradle 的构建环境。2026-12-31 为生成 APK 首次实际构建时，先修复了 4 处编译错误与 3 个 lint 错误（2 处通知权限显式检查、1 处 AGP 8.7.0 对 `SCHEDULE_EXACT_ALARM` 的已知 lint 误报抑制），随后在以下环境执行并通过：

- 环境：JDK 17.0.21.1、Gradle 8.9、Android SDK Platform 35、Build-Tools 35.0.0
- `gradle test`：通过（9/9：`RecurrenceEngineTest` 5、`IcsCodecTest` 4）
- `gradle lint`：通过（0 errors，98 warnings）
- `gradle assembleDebug`：通过 → `app/build/outputs/apk/debug/app-debug.apk`
- `gradle assembleRelease`：通过 → `app/build/outputs/apk/release/app-release-unsigned.apk`（未签名，需正式 keystore 才能分发）

发布页附带的 debug APK 包名为 `com.example.calendarlite.debug`、versionCode 2 / versionName 0.2.0，使用 Android Debug 签名，可直接安装测试。

- `app-debug.apk`（7,537,270 字节）SHA256：`8EA55EA0B03F5A0A4803CF919F4FD0332383814E058A4F500FAE764525B4307C`
- `app-release-unsigned.apk`（5,937,496 字节）SHA256：`73B0BFA1960DB68DE1D26E848C618248E23622070A8CB1625EAF188F007A2DE3`

## X-CALENDARLITE-ALARM 自定义字段说明(需求文档第5.5节要求)

- 字段名:`X-CALENDARLITE-ALARM`
- 取值:`TRUE` / `FALSE`(大小写不敏感)
- 写入时机:App 导出/推送事件到 Radicale 时(`IcsEventExporter`),按
  `EventEntity.alarmReminderEnabled` 写入这个字段。
- 读取时机:从 Radicale 拉取事件时(`IcsEventCodec.import`),按这个字段的值
  还原 `alarmReminderEnabled`;字段缺失时按 `FALSE` 处理。
- 如果服务器端要直接写入事件带这个标志(不经过本 App),字段名和取值需要
  和上面完全一致,大小写不敏感。

## 产物校验

每次交付:

- `versionCode` 在 `app/build.gradle.kts` 里递增(当前为 2)。
- 对生成的 APK 算一次 SHA256(例如 `shasum -a 256 app-release.apk`),写进交付说明。

## 当前已知缺口(如实列出,不是"已经全部修好")

- **正式 App 名称 / 包名 / 图标**:当前都是占位。
- **签名密钥未接线**:见上文"环境要求"。
- **界面还远不是对照截图的像素级还原**——目前体量最大的遗留项。只做了颜色取色
  (`colors.xml` 里每个颜色都标了对应的截图来源文件名),月历网格、事件详情、三日视图、
  新建/编辑页、提醒/重复选择器的**结构**(顶栏、拖拽面板、事件卡片、整页式选择器等)
  仍是早期搭的骨架版本,没有按截图逐屏重做。
- **农历/节气/法定节假日数据**完全空白(数据结构已留好字段,数据源属于后续批次,这是
  有意延后,不是漏做)。
- **ICS 导出的"定点 patch"不是 100% 无损**:`IcsEventExporter.patchExisting` 已经做到
  "只替换认识的属性、保留原文里不认识的属性",但 VALARM 整体按当前提醒列表重新生成
  (不是逐条 patch 原 VALARM),如果原 VALARM 带有我们不认识的属性(比如少见的 UID、
  ACKNOWLEDGED 字段),推送后会丢失。
- **数据库升级会清空本地数据**:`AppDatabase` 的 `fallbackToDestructiveMigration()`
  没有写真正的 Migration(1→2),装过旧版本的设备升级会导致本地日程/账户配置被清空重建
  (不会崩溃,但会丢数据),发布前必须换成字段级 Migration。
- **单元测试没有覆盖本轮新增的逻辑**(href 规范化、ICS 定点patch、时区/UNTIL解析等),
  仍然只有最早写的两个测试文件。
- **CalDAV 账户发现**用的是直接配置日历集合 URL,没有实现标准的 `.well-known/caldav`
  + principal 发现流程。
- **重复/提醒选择器仍是 AlertDialog 形式**,不是截图里的整页卡片列表;自定义重复
  还不能在界面上选具体星期几/日期(数据模型和展开引擎已经支持,UI 没接上)。
- **闹钟提醒的几个细节**:通知权限被关闭时只会在"同步冲突记录"里留一条记录,
  当下没有任何用户可见的即时提示;"稍后5分钟"降级成不精确调度时没有提示;
  只读导入事件(IMPORTED_READONLY,比如节假日)目前被排除在闹钟重排之外——这是
  第一批范围内的有意选择(该类事件本来就不支持设置提醒),不是遗漏。
- **不再声称"已修复全部 P0 问题"**——UI 类 P0(1:1 界面还原)和数据库迁移类问题仍未
  解决,之前这句表述不准确,已经去掉。

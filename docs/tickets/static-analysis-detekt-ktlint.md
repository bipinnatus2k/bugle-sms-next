# 静态分析接入 — detekt 2.0.0-alpha.7 + ktlint wrapper + Compose 规则（2026-11-19，2026-12-11 换版）

全仓 16 模块首次接入静态分析。Gate 已进 `check`（detekt Gradle 插件自动把普通 `detekt`
任务挂进 check，dry-run 实证：check → `detekt` 单任务，不拉变体任务，release 变体
过滤因此无需做）。存量告警按模块入 baseline，gate 只对新代码生效。

## 版本裁定（工具链强制的选型，非自由裁量）

| 工具 | 版本 | 为什么只能是它 |
|------|------|----------------|
| detekt | **2.0.0-alpha.7**（`dev.detekt`，2026-12-11 随 compileSdk 37.1 / Kotlin 2.5.0 换版） | Kotlin 2.5.0 下 detekt 1.x 全线报废：detekt#8865（内嵌编译器元数据版本上限 2.1，`The actual metadata version is 2.3.0…`，closed not planned）。2.0 alpha 线是唯一可用线；alpha.7 官方构建基线 Kotlin 2.4.21，与本仓同代（参照仓 f245ba61 同版本）。**catalog "alpha/beta/rc/dev rejected" 政策对本条目显式豁免**（用户计划批准）。换版注意：alpha.7 把约 20 条规则（NestedScopeFunctions / UseLet / UnnecessaryApply 等）迁到新 `standard-library` 规则集，旧 `detekt.yml` 的对应键会被判定为 misspelled —— 必须用 `detektGenerateConfig` 重新生成默认配置后再套本仓裁定 |
| Compose 规则集 | **io.nlopez.compose.rules:detekt:0.6.10** | mrmans0n/compose-rules（Twitter compose-rules 血统的事实标准）；0.6.10 的 POM 直接依赖 `dev.detekt:detekt-core:2.0.0-alpha.7` —— 必须与 detektPlugin 同代升。detekt 自身无官方 Compose 规则集。**ktlint 层不可用的备胎已核实**：jlleitschuh 14.2.0 / Spotless 8.11.0 都锁死 ktlint 1.x，而 ktlint 1.8.0 在 Kotlin 2.4.x 必崩（ktlint#3403/#3289，修复只在 ktlint 2.0.0-ALPHA-4；两插件对 ktlint 2.x 支持均未发布：Spotless#3156、jlleitschuh#1113） |
| ktlint 层 | **detekt 官方 `detekt-rules-ktlint-wrapper`**（规则集 id = `ktlint`） | 2.0 把 formatting 规则集重做成 ktlint 包装；官方 `ktlint-repackage` 重打包构件防 Kotlin 编译器 classloader 冲突（即 ktlint#3403 的崩溃机制，设计上规避）。单引擎单配置单 baseline。自动修复 = `./gradlew detekt --auto-correct`（**会改工作区文件**，用前自查 diff） |

## 配置裁定（config/detekt/detekt.yml，2.0 严格 YAML）

基线 = `detektGenerateConfig` 生成的全量默认配置（每条规则显式钉住，不依赖隐式默认），
在其上只做四类本仓裁定：

1. **`code_style: 'intellij_idea'`（ktlint 段，保持生成默认）**——probe 对比实证：
   `android_studio` 会把本仓刻意使用的尾逗号判成 123 条"应删除"，而 intellij_idea
   要求尾逗号（与本仓一致）且行宽 120 与 detekt `style.MaxLineLength` 的 120 对齐。
2. **`ktlint.ClassSignature` / `ktlint.FunctionSignature` 关闭**——probe 实测：签名规则
   只认一种规范形（forceMultiline=unset 强迫"装得下就单行"；=1 强迫有参必多行），
   而本仓两种形状并存（短签名 `initialsOf` 单行、长签名 `ChatAvatar` 多行 + 尾逗号），
   调哪头都与一半源码相抵、永不收敛。多行签名内部的缩进/空白仍由 Indentation 等规则覆盖。
3. **`naming.FunctionNaming` + `ignoreAnnotated: ['Composable']`**——@Composable 的
   PascalCase 命名由 Compose 规则集 `ComposableNaming` 专管，避免双重报（probe：
   ChatListRow/ChatSwipeToReveal 全被误标 camelCase 违例）。
4. **`Compose.ViewModelInjection` + `viewModelFactories: ['hiltViewModel']`**——本仓
   Hilt 全仓装配（Gotcha 5），`hiltViewModel()` 是合法的组合内 VM 工厂，不加白名单整仓误报。

严格 YAML 两个实测坑（2.0 #9049）：类型必须精确（`ClassSignature.forceMultiline…`
是 String 型，数字要写 `'1'`）；逗号分隔字符串已删除（#6819），列表一律 YAML list。

**2026-12-11 alpha.7 换版实测坑**：`ktlint.NoConsecutiveBlankLines` 在「文件末尾有空行」
（EOF 为 `}\n\n`）的源文件上会让 wrapper 崩——finding 偏移落到 `text.length`，
`KtFile.findElementAt(length)` 返回 null → `KtlintRule.emitFinding` 抛
`IllegalStateException: Required value was null`，整个 detekt 任务失败。
处置 = 修文件（全仓仅两处尾空行：`VCardDetailScreen.kt` / `ChatUiScreenshotPreviews.kt`，
另 `ClassZeroAccess.kt` 是 63585612 内联后只剩 import 零声明的死文件，直接删除），
规则保持启用。别再引入「末尾空行」的 Kotlin 文件。

## 覆盖面裁定

- **接线面**：`build-logic/convention/.../DevDetektSetup.kt` 是单一实现源；
  `messaging.android.library` / `messaging.android.application` 末尾各调用一次（全部
  Android 模块自动获得）；`:core:domain` 经 `messaging.detekt` 薄壳按 id 应用。
  detektPlugins（ktlint wrapper + Compose 规则）由 helper 程序化查目注入。
- **:app 补源**（`app/build.gradle.kts` 的 `detekt { source.setFrom(…) }`）：detekt 默认
  源判定只看模块内 `src/main|test/{java,kotlin}`，不走 android.sourceSets 的 AOSP 布局
  注入 —— 根 `src/` 树（39 个 .kt legacy 面）必须显式补进，否则 gate 对它失明
  （补源后 :app baseline 410 → 912 条）。
- **`:core:chiptextfield` 豁免**：vendored dokar3/chiptextfield 上游源码（文件头政策：
  原样保留，仅本地适配才注记），修它 = 无谓偏离上游；按任务名前缀 `detekt*` 关闭
  （连 baseline 任务一并豁免）。
- **`:core:mmslib` 正常覆盖**：非纯 Java —— `src/main/java` 下有 3 个 .kt
  （CarrierConfigValuesLoader/MmsManager/UserAgentInfoLoader），147 条存量合理。

## Baseline 政策与全量读数（2026-11-19 首跑）

存量 = 2262 条，按模块入 `config/detekt/baselines/<模块名>.xml`（helper 里按项目名
落文件；probe 实证 baseline 生成是"最后写者胜"，不能共享单文件，main/test 同理）。
生成入口 `./gradlew detektBaseline`。gate 只咬新代码：chatui 注入违例（PascalCase
函数名 + 超长行 + 超参列表）→ 红；删除回滚 → 绿。

| 模块 | 条数 | | 模块 | 条数 |
|------|-----:|-|------|-----:|
| :app（含根 src 树） | 912 | | :feature:conversationlist | 87 |
| :core:data | 490 | | :feature:mediapicker | 65 |
| :core:chatui | 120 | | :feature:contactpicker | 44 |
| :core:mmslib | 147 | | :feature:settings | 32 |
| :core:mms-protocol | 112 | | :core:domain | 33 |
| :feature:conversation | 179 | | :feature:search | 12 |
| :feature:widgets | 9 | | :feature:photoviewer | 3 |
| :core:designsystem | 17 | | :core:chiptextfield | （豁免） |

规则分布 Top（吸收存量时优先看"真代码债"，格式面走 auto-correct 批量消化）：

```
399 ArgumentListWrapping      210 TrailingCommaOnCallSite    136 FunctionExpressionBody
119 Wrapping                   99 ImportOrdering              82 SpacingBetweenDeclarationsWithComments
 81 ReturnCount                81 MagicNumber                 69 NoUnusedImports
 67 StatementWrapping          64 SpacingBetweenDeclarationsWithAnnotations
 56 MayBeConstant              54 LongMethod                  51 MultiLineIfElse
 42 TooManyFunctions           42 MaxLineLength               40 BlankLineBetweenWhenConditions
 36 TooGenericExceptionCaught  36 Indentation                 35 ParameterListWrapping
```

Compose 规则集真命中（举例）：MutableStateAutoboxing / ModifierNotUsedAtRoot /
ModifierWithoutDefault / MissingReadOnlyComposable / UnnecessaryLaunchedEffect /
LambdaParameterInRestartableEffect / ContentSlotReused。

## 后续入口（按票消化）

1. **格式面批量修**：`./gradlew detekt --auto-correct` 一次吃掉 ktlint 格式类存量
   （ArgumentListWrapping/TrailingComma/Wrapping/ImportOrdering…约 1300 条），diff
   审查后分模块入库。注意会碰未提交工作，须在干净树上做。
2. **真代码债按规则分包票**：NoUnusedImports / MayBeConstant / MagicNumber /
   TooGenericExceptionCaught / SwallowedException 各一票。
3. **Compose 规则命中逐条裁定**：真问题修掉，误报走 `@Suppress` + 注记或规则配置
   （如 `contentEmitters` 白名单）。
4. **detekt 2.0 stable 出来后**：换版时注意 detekt.yml 语法可能再变、
   io.nlopez compose-rules 同步升、baseline 重新生成。

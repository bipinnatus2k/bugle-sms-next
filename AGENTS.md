# AGENTS.md — android_packages_apps_Messaging

## Project Overview
A multi-module Android SMS/MMS app (AOSP Bugle derivative) written in Kotlin + Compose. Modularized into core libraries and feature modules.

## Module Structure
```
:app                          # Application, DI aggregation, legacy Activity bridges
:core:domain                  # Pure-Kotlin domain models & repository interfaces
:core:designsystem            # Compose theme, typography, color, shared UI primitives
:core:chiptextfield           # Chip-based text input (recipient entry)
:core:data                    # Room implementation of domain repositories
:core:mms-protocol            # MMS PDU facade, dual transport, carrier config
:core:mmslib                  # Legacy MMS protocol (Java, being phased out)
:core:chatui                  # Clean-room chat UI primitives (avatar/bubble/list/composer)
:feature:conversationlist     # Conversation list screen (Nav3 destination)
:feature:conversation         # Conversation screen + MediaPickerPanelSlot (slot interface)
:feature:settings             # Settings hub (general + per-subscription)
:feature:contactpicker        # New-conversation recipient picker
:feature:photoviewer          # Full-screen photo viewer (Coil + pinch zoom)
:feature:mediapicker          # **Attachment picker panel** (gallery/camera/audio/doc tabs)
:feature:search               # Message search screen (compound: keyword × SIM card)
:feature:widgets              # Glance app widgets
```

**Dependency Rule**: Feature modules depend **only** on `:core:*` modules. Cross-feature dependencies are forbidden (enforced by hygiene-boundaries T2.2). The `:app` module aggregates and wires feature modules via slot interfaces (e.g., `MediaPickerPanelSlot`).

## Build System
- **Gradle** (Kotlin DSL) with version catalog: `gradle/libs.versions.toml`
- **Convention plugins** in `build-logic/convention`:
  - `messaging.android.application` → `:app`
  - `messaging.android.library` → library modules
  - `messaging.compose` → adds Compose BOM + compiler
  - `messaging.hilt` → Hilt DI (`:app` + 需要图参与的核心/feature 模块;见 Gotcha 5)

### Frozen Versions (do not bump without user decision)
| Tool | Version | Reason |
|------|---------|--------|
| AGP | 9.4.1 | User constraint |
| Gradle wrapper | 9.7.1 | `gradle/wrapper/gradle-wrapper.properties` |
| Kotlin | 2.4.20 | `libs.versions.toml` (`kotlin`) |
| KSP | 2.3.12 | Standalone version line (`ksp`) — no longer paired with Kotlin patch-for-patch |
| Hilt | 2.60.1 | Needs AGP 9+ (AGP is 9.4.1) |
| compileSdk | 37 (+ compileSdkMinor 0) | Declared ONLY in the conventions |
| Compose BOM | 2026.09.00 | compileSdk 37 unlocks the 2026.09 line |
| Lifecycle | 2.11.0 | compileSdk 37 unlocks 2.11 |
| androidx.core | 1.19.1 | Needs compileSdk 37 + AGP 9.1 |
| coil3 | 3.6.3 | `libs.versions.toml` (`coil3`) |
| paging | 3.5.3 | `libs.versions.toml` (`paging`) |
| navigation3 | 1.2.0 | compileSdk 37 unlocks 1.2.x |
| detekt | 2.0.0-alpha.6 | Kotlin 2.4.20 kills detekt 1.x entirely (detekt#8865, metadata ceiling 2.1, closed not planned) — only the 2.0 alpha line runs; explicit waiver of the catalog's "alpha rejected" policy. New Maven group/plugin id `dev.detekt` |
| compose-rules (detekt) | 0.6.8 | `io.nlopez.compose.rules:detekt` — POM binds `dev.detekt:detekt-core:2.0.0-alpha.6`, must move together with the detekt version |
| roborazzi | 1.79.0 | Screenshot testing on Robolectric NATIVE graphics (needs Robolectric ≥4.10; we pin 4.17). Verified 2026-11-19 on AGP 9.4.1 / Gradle 9.7.1 / Windows |
| paparazzi | 2.0.0-alpha05.1 | layoutlib engine, second screenshot track. First 2.x alpha to support the AGP 9 line (declares AGP 9.0.0; verified on 9.4.1 + Windows 2026-11-19). Explicit waiver of the "alpha rejected" policy (same precedent as detekt); needs Java 21+ |
| screenshotEngine | 0.0.1-alpha16 | Official Compose Preview Screenshot Testing engine (AGP test-suites path, `screenshotTests.create` DSL). Docs recommend AGP 9.5+ but AGP 9.4.1 emits the full task family (verified 2026-11-19). The standalone `com.android.compose.screenshot` plugin is deprecated upstream — do not adopt |

Authoritative source for these numbers is `gradle/libs.versions.toml` and
`build-logic/convention/src/main/kotlin/messaging.android.library.gradle.kts`
(compileSdk / compileSdkMinor / minSdk live in the convention only). This table is a
summary — when the two disagree, **the code wins**. Do not read a ceiling out of this
table that the catalog does not actually impose.

## Key Commands
```bash
# Full debug build
./gradlew assembleDebug

# Run all tests
./gradlew test

# Run tests for a specific module
./gradlew :feature:mediapicker:test
./gradlew :core:domain:test

# Lint (all modules)
./gradlew lint

# Static analysis — detekt (2.0.0-alpha.6) + ktlint wrapper + Compose rules,
# auto-wired into `check`. Existing findings live in per-module baselines
# (config/detekt/baselines/<module>.xml); the gate only bites NEW code.
./gradlew detekt
# Regenerate baselines after config changes (per-module, chiptextfield excluded):
./gradlew detektBaseline
# Auto-fix formatting findings (ktlint wrapper) — MUTATES working files; review the diff before commit:
./gradlew detekt --auto-correct

# Stop Gradle daemons (required before clean test on Windows due to file locks)
./gradlew --stop

# ---- Coverage gate (ticket quality-gates; CI-only, PR must target `dev`) ----
# Five gated modules (:core:domain/data/mms-protocol/analysis + :app non-UI packages).
# Floors live in <module>/coverage-thresholds.properties (instruction/branch percent);
# the gate is intentionally NOT wired into `check`/`test` (user ruling 2026-12-04).
./gradlew jacocoUnitTestVerification
# Per-module report only: jacocoUnitTestReport (HTML/XML under build/reports/jacoco/)
# CI: .github/workflows/build.yml; screenshot tracks excluded there via -PciSkipScreenshotTracks.

# ---- Screenshot testing (ticket screenshot-testing; verify is NEVER wired into `check` — user ruling) ----
# Three engines run side by side on the pilot modules (:core:chatui, :feature:conversationlist);
# golden images are NOT interchangeable across engines, each track keeps its own directory.
#
# Roborazzi (Robolectric NATIVE graphics) — the interaction-capable track:
./gradlew :core:chatui:recordRoborazziDebug      # re-record goldens (src/test/snapshots/images/)
./gradlew :core:chatui:verifyRoborazziDebug      # verify against goldens
#
# Official Compose Preview Screenshot Testing (test-suites path; @PreviewTest in src/screenshotTest/):
./gradlew :core:chatui:updateScreenshotTestDefaultDebugTestSuite    # record (src/screenshotTestDefaultDebug/reference/)
./gradlew :core:chatui:testScreenshotTestDefaultDebugTestSuite      # verify
#
# Paparazzi (layoutlib):
./gradlew :core:chatui:recordPaparazziDebug      # record (src/test/snapshots/images/, FQCN_method.png)
./gradlew :core:chatui:verifyPaparazziDebug      # verify
```

## Architecture Conventions

### Slot Pattern for Cross-Feature UI
Feature modules expose **slot interfaces** (function types) instead of depending on each other.
Example: `:feature:conversation` defines `MediaPickerPanelSlot`; `:app` implements it by wiring `:feature:mediapicker`'s `MediaPickerPanel`.

```kotlin
// feature/conversation/MediaPickerPanelSlot.kt — 6 参(7e9b1929 起带 expansion 双向;
// 2026-10-26 真机反馈 R4 起 onConfirm 移除——确认条退役,选择即时回调,收面 =
// 附件键切换请求/返回/拖拽;登记见 docs/spec/drafts/05-composer-capsule-draft.md §9)
typealias MediaPickerPanelSlot = @Composable (
    selected: List<MediaPick>,
    onSelect: (MediaPick) -> Unit,
    onUnselect: (uri: String) -> Unit,
    onDismiss: () -> Unit,
    expansion: ComposerPanelExpansion,
    onExpansionChange: (ComposerPanelExpansion) -> Unit,
) -> Unit
```

`:app` 侧实现曾是同名 `private val mediaPickerPanelSlot`(原 5 参示例已过时)——
7e9b1929 起内联进 ConversationAccess 绑定层;S14/T14.3 按 Q9 裁定把 ConversationAccess
按职能拆散删除(slot 实现 + 三态映射 + 两个绑定归 `ConversationScreenBindings.kt`,
意图桥归 `ConversationIntents.kt`)。**示例以 ConversationScreenBindings.kt 现状为准,
不在本文维护逐行副本。**

### Adding a New Shared Component
**Chat UI primitives (avatar / bubble / list row / swipe / composer) → `:core:chatui`** (sizing comes from the `:core:designsystem` tokens; see `docs/spec/README.md`).
1. Create the Composable in `core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/`
2. Export via the module's public API (no extra config needed — convention plugin publishes all)
3. Consume from any `:feature:*` or `:app` via `implementation(project(":core:chatui"))` (`:core:designsystem` arrives transitively through its `api` dependency)

**Existing example**: `ChatAvatar.kt` (`:core:chatui`) — Coil-backed circular photo with a hollow-initials disc / generic person glyph fallback. Its `size: Dp` parameter has **no default value**: every call site passes a `MessagingAvatarSize.*` token, and the caller's `modifier` must not carry a size (`Modifier.size(...)` there is a contract violation).

**Second example**: `AvatarStack.kt` (`:core:chatui`) — group-conversation stack of ≤`MessagingAvatarStack.maxLayers` discs plus a `+N` badge, fed from `avatarTilesOf(…)` (`:core:domain`, the parser for our own `messaging://avatar/…` `icon` protocol). Same size contract; a single-layer stack delegates straight to `ChatAvatar`, so 1:1 rows stay pixel-identical.

**Third example**: `ChatListRow.kt` (`:core:chatui`) — the conversation-list row as a custom `SubcomposeLayout`, per gotcha 8: four slots (leading / body / trailing / full-height trailing re-measure), one pointer surface, every dp from `MessagingRow`. Slots must not carry a `Modifier.weight(…)`; the layout never reads it. Its partner `ChatSwipeToReveal.kt` is the reveal-in-place swipe — the action layer is sized by `Modifier.matchParentSize()` (`BoxScope`-only, not importable), which is the sole fill that stays the row's height inside a `LazyColumn`.

### MediaPickerPanel (Attachment Picker) — `:feature:mediapicker`
- **Entry point**: `MediaPickerPanel(...)` — bottom sheet ↔ full-screen draggable panel with 4 tabs: Gallery, Camera, Audio, Document
- **Callbacks**: `onSelect`, `onUnselect`, `onDismiss` — immediate attachment add/remove, panel closes via ×/back/drag(2026-10-26 真机反馈 R4:onConfirm 与确认条退役,选中即时进 composer 展示)
- **Key files**:
  - `MediaPickerPanel.kt` — panel state machine, drag/fling, tab switching
  - `GalleryTabContent.kt` — MediaStore grid + Coil thumbnails
  - `CameraTabContent.kt` — CameraX viewfinder + system camera fallback (dual mode)
  - `RecordAudioTabContent.kt` — MediaRecorder + waveform visualization
  - `DocumentTabContent.kt` — OpenDocument multi-select
- **Test entry points**: `MediaPickerPanelTest`, `PanelExpansionTest`, `CameraTabTest`, etc.

## Testing Quirks
- **Robolectric** + Compose `createComposeRule` (ui-test-manifest registers test Activity)
- **K2 IR limitation(OBSOLETE since c0d8bfb2, 2026-10-20;S14/T14.2 复核;S14/T14.3 终版)**: Nested `viewModel()` inside composable lambdas crashes compiler — this绕道不再需要。Workaround superseded: settings 三屏 (c0d8bfb2) 与会话/选人/People&Options 各屏 (S14/T14.2) 均在 `@AndroidEntryPoint` Activity 的 `setContent` 内组合期 `hiltViewModel()`(assisted 参数走 `creationCallback { factory.create(...) }`,见 PerSubscriptionSettingsActivity / ConversationScreenBindings.kt)。Current rule: VM 一律组合内 `hiltViewModel()`;"点按时以当下状态点火、每次新实例"的延迟创建(如 PeopleAndOptions 加参与者流)用 **keyed `hiltViewModel`(每次点火递增 generation 作 key)** 在组合内解析。**AssistedFactory 不可注入图**(`@Inject`/EntryPoint 暴露它 = `hiltJavaCompileDebug` 直接报 "Injection of an assisted factory for Hilt ViewModel is prohibited";S14/T14.3 实测,PeopleAndOptionsActivity 曾踩)。
- **Windows file locks**: Run `./gradlew --stop` + delete `app/build/intermediates` before full test suite.
- **One `setContent` per Compose test method**: a second `setContent` in the same Robolectric test throws `ComponentActivity … has already set content`. Loop over input tiers by holding them in a `mutableStateOf` the composable reads, then `waitForIdle()` before each assertion.
- **`assertTextEquals` has no `includeSubtree`** (Compose ui 1.12.1): a tagged container node does not carry its child `Text`'s text, so assert in two steps — `onNodeWithTag(…).assertExists()` + `onNodeWithText(…).assertExists()`.
- **Pixel assertions do work here**: annotate the test class `@GraphicsMode(GraphicsMode.Mode.NATIVE)`, then `onNodeWithTag(…).captureToImage().asAndroidBitmap().getPixel(x, y)`. `toBitmap()` does not resolve in this toolchain, and `performGesture`/`GestureScope` are deprecated (`swipeEnd` is absent there) — keep to `performTouchInput`. Sample a blank region of the node, not the text. To name the expected colour, use `toArgb()` — `Color(0xFF112233).value.toInt()` is **not** an ARGB int (it yields `0`, measured), so a comparison written with it can only ever disagree.
- **A distance-controlled drag must add the touch slop**: `performTouchInput { down + moveTo + up }` spends `ViewConfiguration.touchSlop` (measured 16.0 here) before the component starts moving, and that part never counts toward its displacement — assert in "how far the row yielded" terms by reading `LocalViewConfiguration.current.touchSlop` in the composition (it returns a `Float`, not a `Dp`; `with(density) { …toPx() }` fails to compile). `swipeLeft()`/`swipeRight()` travel 80% of the hit node's width and cannot express a dp threshold at all.
- **`getBoundsInRoot()` exists — as an imported extension only** (ui-test 1.12.1; ⑦-r3 C-8 overturned the earlier claim). `import androidx.compose.ui.test.getBoundsInRoot` / `…getUnclippedBoundsInRoot` compile (`EXIT=0`) and run: they return a **`DpRect`, in dp, no `@GraphicsMode` needed**. Omit the import and the compiler says `Unresolved reference 'getBoundsInRoot' on receiver of type 'SemanticsNodeInteraction'.` — that message is exactly what an earlier round misread as "the API is absent". What really does not exist on `SemanticsNodeInteraction` is `positionInRoot()` / `boundsInRoot()` (both the member form and the import form fail). `assertWidthIsEqualTo(Dp)` / `assertHeightIsEqualTo(Dp)` resolve too (not experimental; already used in `ChatAvatarSizeTest.kt`, `AvatarStackTest.kt`). Bounds are **layout** coords, so a `Box` carrying `.offset { IntOffset(50, 0) }` still reports `left = 0.0.dp` (measured) and nothing about colour: whether something *painted* where it moved to stays a pixel-plus-real-tap question (gotcha 12), while size tiers belong to `assert*IsEqualTo`. Geometry therefore has three faces, not two. **A *child* of the offsetting node, though, does travel in both variants** (measured ⑦-r5 §19.1 M-8): a row inside a parent carrying `Modifier.offset { IntOffset(-96, 0) }` reports `getUnclippedBoundsInRoot().left = -96.0.dp`, while `getBoundsInRoot()` — the intersection with the container — collapses that `left` to `0.0.dp`, so on the negative side "open" and "closed" are indistinguishable there and only the unclipped form can read a reveal offset (the `+96` side still reads `left = 96` clipped). `@GraphicsMode` lives in `org.robolectric.annotation`, **not** `androidx.compose.ui.test`. **And merged semantics collapses the query**: on a container with `MergeDescendants = true` (a chat bubble does it), `onNodeWithText(body)` and `onNodeWithText(metaLabel)` both report the *same* `DpRect` (measured ③: `(8,180,35,268)` for both), so any "which one is lower" assertion is always false until you take the leaf — `onNodeWithText(x, useUnmergedTree = true).getBoundsInRoot()` is the only form that separates siblings.
- **Robolectric's `System.currentTimeMillis()` is the real wall clock — you cannot pin "now"**. Measured ③: `composeRule.mainClock.advanceTimeBy(60_000)` leaves it where it was (Δ≈2ms), `ShadowSystemClock.advanceBy(Duration)` likewise (Δ=0), and `ShadowSystemClock.setCurrentTimeMillis` **does not exist** in 4.17 (compiler: `Unresolved reference 'setCurrentTimeMillis'`; `javap` offers only `currentTimeMillis` / `nanoTime` / `setNanoTime` / `advanceBy` / `simulateDeepSleep` / `reset`). A `setContent` + `waitForIdle` round drifts it about +916ms. So any behaviour that compares against "now" (a 60s cluster window, a "Today" label) must be tested by **giving the two rows the same timestamp**, or anchoring them on both sides of **local midnight** (`LocalDate.now().atStartOfDay(zone)…`) — never `now ± half the window`, which is a false red around midnight.
- **The centre date separator comes in pairs, and its label is a 24-hour rule, not a calendar day** (measured ③): `dateSeparatorBetween` also appends a header separator for the *oldest* group (`after == null`), so a 2-message flow has **two** separator nodes — `onNodeWithTag("conversation_date_separator")` asserts "exactly 1" and fails; use `onAllNodesWithTag(…).onFirst()`. And the row *insertion* uses calendar days while the *label* uses `numberOfDaysPassed` (whole 24h), so a pair straddling midnight gets a separator and both rows still say `Today`. That mismatch is existing product behaviour, filed as ③ §13.2 R-9 — don't "fix" it from a test ticket.
- **Every Robolectric class here pins `@Config(sdk = …)`** — 60 of 60 `@RunWith(RobolectricTestRunner::class)` classes today (`sdk = [34]`, occasionally with `application =`; count with `git grep -l --untracked -F "@RunWith(RobolectricTestRunner::class)" -- "*/src/test/*"`). Drop it on a scratch test and the runner asks for `android-all-instrumented-17-robolectric-15733970-i7.jar`, which is not in `D:/Android/gradle-home/robolectric-deps`, so the run dies with `IllegalArgumentException: Path is not a file: …` before the first assertion — an infrastructure-shaped error that is really a missing annotation (measured by a probe, ⑦ §17.10 C-8).
- **A `contentDescription` sitting on a child of a clickable resolves to the whole clickable node** (measured ⑦-r3, twice): semantics merging gives `onNodeWithContentDescription(x).performClick()` the node's **bounds centre**, not the icon's — so when an overlay covers that centre the click goes to the overlay and the action never runs. Hit a region by coordinate (`performTouchInput { down(Offset(…)) ; up() }`), and still name the `contentDescription` — it is the accessibility surface. This is the flip side of gotcha 12 ("`performClick()` *is* a real touch"): a real touch lands where the bounds are. `TouchInjectionScope` implements `Density`, so convert dp→px with `someDp.toPx()` **inside** the injection block; `LocalDensity.current` is composition-only and does not resolve there.
- **`waitUntil` cannot observe a purely programmatic settle** (measured ⑦-r3): a state-driven `animateTo` with no pointer input converges only while the test pumps idle cycles, so `waitUntil(1000ms)` times out even though the row is verifiably open (node present, pixels painted). Every gesture-driven route is fine with `waitUntil`. Assert after `waitForIdle()` (the delivery uses 1 + `repeat(5)` rounds) and never book "the wait helper timed out" as a contract failure — that is a measurement fault, and "fixing" it by loosening the component is how the empty `programmaticSettle` latch got written.
- **`enabled = false` on a drag layer turns the whole `swipeLeft()` into a body click** (measured ⑦-r3): with the pointer consumer disabled the gesture is dispatched as a tap to the `clickable` underneath, so a test that logs body events must clear the log before asserting "nothing fired". The body staying clickable is the behaviour worth locking (the disabled-reveal test does exactly that).
- **`Modifier.fillMaxSize()` inside a `LazyColumn` row's overlay collapses to its own content**: the swipe action layer measured 24dp (its icon) in a 48dp row and the row's midline sampled the content colour; `matchParentSize()` — a `BoxScope` member extension, so importing it does not resolve — measured 48dp, matching the row. Inside a bounded test root the same `fillMaxSize()` instead stretches to the *parent* (48dp row → 470px), so the failure only shows in the list. Measured in ⑦ §3.12.
- **A `Measurable` may be measured once** — a second `measure()` on the same one throws `IllegalStateException: measure() may not be called multiple times on the same Measurable…`, and the intrinsics that message suggests are unavailable for arbitrary slot content. A layout that measures a slot twice (loose, then fixed) is a `SubcomposeLayout` with one `subcompose(slotId)` per pass (⑦ §3.13).
- **The two layout entries take different policy shapes** (ui 1.12.1): `Layout` is `MeasureScope.(List<Measurable>, Constraints) -> MeasureResult` — the measurables are a **parameter**, there is no `measurables` property on the receiver (`Unresolved reference 'measurables'`); `SubcomposeLayout` is `SubcomposeMeasureScope.(Constraints) -> MeasureResult` and produces content through `subcompose(…)`. Neither signature is guessable.
- **`AnchoredDraggableState`'s `positionalThreshold` is inert** (foundation 1.12.1, measured): a released drag settles to the *nearest anchor*, so its boundary is always half the anchor distance — feeding the threshold to the deprecated 6-arg factory *and* to `AnchoredDraggableDefaults.flingBehavior` moved nothing. `confirmValueChange` (also `@Deprecated` "without replacement"; the sanctioned alternative is dynamic anchors) is the only public lever and it reads the live offset — it can tighten that half-anchor boundary, never loosen it, so a threshold token needs `threshold >= revealLimit / 2`. Side effect: it also gates the mid-drag `targetValue`, so nothing is revealed below the threshold. Measured in ⑦ §3.10.
- **A flag that is only true inside one injected gesture may never be composed**: `performTouchInput { down + moveTo(one 60px jump) + up }` really scrolls a `LazyColumn` (measured: row top 86dp → 130dp, i.e. travel minus `touchSlop` 16), yet `LazyListState.isScrollInProgress` never gets a frame in which the composition reads it `true`, so a `LaunchedEffect(isScrollInProgress)` / derived-value gate written against it does nothing in the test while working on device. Spread the same travel over **several `moveTo` calls** (three or four) and the flag becomes observable and the gate fires. It is the *flag*, not the delta: a multi-step drag at the **end of the list**, where nothing moves at all, still flipped it and still closed the open row (⑦-r5 §19.1 M-7). And never hardcode the resulting position — the post-release fling depends on the step count (same 60px: 3 steps → top 86→416dp, 4 steps → 86→304dp), so write "it moved" as an inequality. Measured in ⑦ §19.
- **A `SnackbarHostState` remembered inside a composable is out of the test's reach**: every swipe-to-dismiss route times out (`performTouchInput` and `performGesture`, on the message node and on the tagged host node). Its Indefinite message and action label are findable and clickable right after `waitForIdle()` — no clock advance needed. To assert the `Dismissed` branch, hoist the host into a parameter with a default value.
- **Application module tests** (e.g., `PermissionCheckScreenSmokeTest`) need a dummy Activity host in test manifest — feature module smoke tests use the slot pattern with empty panel stubs.
- **A `SelectionContainer` over a pressable surface steals the long press**: `performTouchInput { longClick() }` on the text region never reaches the outer `combinedClickable`, and the platform magnifier it summons kills the whole Robolectric run (`Cannot invoke "android.view.Surface.destroy()" because "this.mSurface" is null`). Free-copy belongs in an overlay, not on the pressable body. Attribute gestures with a *real touch*: `performSemanticsAction(SemanticsActions.OnLongClick)` bypasses pointer-input dispatch and reaches the clickable either way, so a test written that way cannot see this class of regression (measured in `docs/spec/03-…md` §3.1/§3.2).
- **Popup windows split by widget**: material3 `DropdownMenu` items are findable *and* `performClick()`-able, even nested inside a `LazyColumn` row's own Box; a bare `Popup`'s content is findable but not clickable (semantics `OnClick` only). No outside tap — semantics click or real touch — fires `onDismissRequest`, so click-outside dismissal has no test face; keep the open flag row-local, where a spontaneous re-open on scroll-back would be observable.
- **Import traps in gesture/pixel tests**: `longClick`, `asAndroidBitmap`, `toArgb` are top-level extensions needing explicit imports; `TouchInjectionScope` has no `click(Offset)` member — write `down(Offset(…))` + `up()`. The counting/geometry family is the same story (all top-level extensions in `androidx.compose.ui.test`): `assertCountEquals`, `onAllNodesWithText`, `onAllNodesWithTag`, `onFirst`, `getBoundsInRoot`. `onAllNodesWithText(x)[i]` indexing does work.
- **`createComposeRule` is deprecated** in ui-test 1.12.1 (replacement lives in `androidx.compose.ui.test.junit4.v2`). The whole repo stays on v1; migrating is a user decision (③ §13.2 R-7), not a drive-by.
- **Screenshot goldens need three locks or they drift/fail spuriously** (measured 2026-11-19, ticket screenshot-testing): ① `BugleTheme(darkTheme = false, dynamicColor = false)` — the default `dynamicColor = true` hits `dynamicLightColorScheme` on API 34, which under Robolectric returns the framework **stub** palette (not the repo's `LightColors`) and on real devices follows the wallpaper; ② `@Config(sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel7)` — the window size is part of the PNG, and without qualifiers it follows Robolectric's default window so verify goes red for no reason; ③ a **fixed timestamp constant** — time labels compare against "now" and Robolectric's now is the real wall clock (gotcha above), so `System.currentTimeMillis()` goldens go red the next day.
- **Interaction states are Roborazzi-only** (measured 2026-11-19): the two layoutlib-family engines capture the **first frame** — a controlled `revealed = EndToStart` renders the *closed* position in both the official screenshot engine **and** Paparazzi (even though Paparazzi drives its own choreographer loop), because neither pumps `LaunchedEffect`/`animateTo` to convergence. Roborazzi's compose test clock settles it after `waitForIdle()`. Same story for paging: `collectAsLazyPagingItems` under the official engine stays on the "Loading conversations…" intermediate state, so screen-level previews there are wrong-intent goldens — official track previews must compose static content (see `ConversationListScreenshotPreviews.kt`).
- **Renaming a `@PreviewTest` function breaks the golden association** (official engine): the reference file name embeds the function name; treat first-record naming as final.
- **A `Dialog` does not inherit the caller's `LocalLayoutDirection`** (measured 2026-11-20, R11): ui 1.12.1's `Dialog` hands the caller's direction to the window View (`DialogWrapper.setLayoutDirection`), but the dialog composition's `LocalLayoutDirection` comes from the window's own `AndroidComposeView` — initialised from the window context's locale and updated only by the View-level `onRtlPropertiesChanged` chain. When that chain does not fire (measured under Robolectric: caller injected RTL → bubble mirrors left, dialog reads `Ltr`, overlay stays right = the real-device "floating bubble and menu on the opposite side" bug), the two windows disagree. Fix: read `LocalLayoutDirection.current` at the call site and `CompositionLocalProvider` it around the Dialog content (`ChatBubbleActionOverlay`; regression lock `ChatBubbleActionOverlayDirectionTest`, centre-face + edge-face assertions). The same test also locks R12 (spec 03 §11.6): the overlay's direction-side edge sits on the anchor snapshot's edge (the bubble's own edge) — the retired fixed 56/16dp insets came from a reference list geometry with avatars and pushed wide-bubble overlays across the screen midline to the opposite side. And Robolectric's view RTL resolution does not run under RTL locale qualifiers either (`callerConfig=1` yet `callerLocal=Ltr`) — inject RTL via `CompositionLocalProvider` to test this chain, not `qualifiers = "ar-…"`.

## Domain Vocabulary (from CONTEXT.md)
| Term | Meaning | Avoid |
|------|---------|-------|
| Conversation | Message thread with participants | Thread, Chat, Thread |
| Message | Single SMS/MMS record | SMS, Bubble |
| Part | Text or attachment unit in a message | Attachment (UI only), Media item |
| Participant | One party in conversation | Member, Recipient |
| Self | Local subscription's identity in conversation | Me, Self account |
| Subscription (subId) | SIM identity in system | SIM card, Dual SIM |
| Pending Message | Submitted but incomplete send/download | Outbox, Outbox message |
| Sync | App store ↔ Telephony Provider reconciliation | Backup, Import |

## Common Gotchas
1. **Never add feature→feature dependencies** — use slot interfaces in the consumer feature, implement in `:app`.
2. **Don't bump versions in `libs.versions.toml`** without a user decision — the table above is the summary of what the user last settled on. Do **not** infer a compatibility ceiling from the stale comment blocks that survived earlier toolchains; several of them argued for Kotlin 2.1.21 / BOM 2026.06.01 / coil 3.1.0 ceilings that the current wrapper (Gradle 9.7.1) no longer imposes. Read the values, then the comment.
3. **Compose BOM manages `androidx.compose.*` only** — `activity-compose` versioned separately.
4. **KSP version scheme** — the catalog now carries the standalone line `ksp = "2.3.12"` (not the old `<kotlin>-<ksp>` paired form) alongside Kotlin 2.4.20; KSP2 does not track Kotlin patch-for-patch. Verify pairing against `libs.versions.toml`, not against memory of the old pair.
5. **Hilt 的模块面(c0d8bfb2 + S14/T14.2 裁定,替代旧"only `:app`"规则)** — feature 模块允许 `@HiltViewModel` + 组合内 `hiltViewModel()`(需 `messaging.hilt` 约定,现 :app/:core:data/:core:mms-protocol + 5 个 feature 均已 apply);构造注入/构造参数仍是 feature 的默认取数方式。**EntryPoint 保留给** receiver/service/引导面(BugleApplication、NotifierAccess、NoConfirmationSmsSendService 等系统入口)与 `:core:data` 六 Access 三段式的图供给;UI 桥层不再手搓 VM(EntryPointAccessors + 手工 factory 构造零命中)。
6. **Test APK on Windows**: Gradle daemon holds file locks — always `./gradlew --stop` before clean runs.
7. **Chat UI sizing goes through the tokens** — every `dp` / corner radius in chat UI resolves through `:core:designsystem`'s `MessagingSpacing / MessagingCorner / MessagingShapes / MessagingAvatarSize / MessagingRow / MessagingSwipe`; never write a new bare literal in a `feature/*` module. Each token carries a **Metrics Provenance** tag (`current-code` / `legacy-bugle` / `m3-default` / `us` / `structure:stream`) — before tuning a value, check its source: `current-code` values are pinned to existing call sites, only `us` / `structure:stream` invite a visual change. Avatar sizes go through `MessagingAvatarSize` (`list` / `picker` / `chip` / `bubble` / `info`) — `ChatAvatar`'s `size` parameter has **no default value**, so every call site must name a token. **Provenance evidence is a grep-able snippet + file name, never a line number** — line numbers drift on any unrelated edit (spec 02's avatar migration shifted 12 of them at once); verify with `git grep -nF "<snippet>" -- <file>`. Dated line-number snapshots belong in the migration tables under `docs/spec/`, which are allowed to go stale.

8. **Chat rows are not laid on top of an m3 high-level component** — a list row is a `SubcomposeLayout` in `:core:chatui` (not `Layout`: a slot measured twice throws `IllegalStateException`, ⑦ §3.13) whose every dp comes from `MessagingRow` tokens (⑦ §16, user ruling: m3's layout cannot express the trailing slot's full height, and its size tiers drift with each design revision). Consequence: background is `Modifier.background` on the row's own modifier, and selection is that plus `Modifier.semantics { this.selected = … }` — the `this.` is a compile requirement when the composable has a same-named parameter: without it the simple name binds to the parameter (lexical scope outranks the implicit receiver's extension property) and the compiler says `'val' cannot be reassigned` (measured ③ §10.5 mutation A; the earlier "self-assignment compiles, only a test can kill it" claim was wrong). The m3 facts that drove the ruling stay as evidence (material3 1.4.0): `ListItem` paints `Surface(color = colors.containerColor())` over an **opaque** `colorScheme.surface`, so a `Modifier.background(…)` under it is entirely covered (§3.8); it has **no `selected` parameter** and `ListItemColors` **no `selectedContainerColor`**; its slot line is a **custom `Layout`**, not a `Row`, so a `Modifier.weight(…)` inside a slot is never read — it only ever compiles by borrowing an outer `RowScope` (§3.11). Its one/two/three-line container heights are hardcoded 56/72/88dp with 8dp vertical padding, and the trailing slot is measured with loose height constraints, which is exactly why `Arrangement.SpaceBetween` there collapses (§16.1, T17). Elsewhere an m3 component that paints its own `Surface` still takes fills only through its `colors` slot.
9. **Never stack a second pointer input on a clickable row** — `combinedClickable(…).selectable(…)` swallows the long press no matter what wraps the row (⑦ §3.1's 2×2 probe); the tap only *looks* fine because `selectable`'s `onClick` carries the same callback. The one shape this does *not* rule out is a **sibling layer in a `Box` with a disjoint hit region**: ⑦-r3's reveal shield (`matchParentSize().padding(<opened side> = revealLimit)`, then `anchoredDraggable`, then `clickable`) takes the body tap, leaves the revealed cell reachable, and still closes on a reverse swipe — measured (§3.15). Keep the two layers' regions disjoint; that is the whole mechanism.
10. **A nested plain `clickable` child claims its parent's long press as its own `onClick`** — an attachment thumbnail inside a long-pressable bubble is the case that bit us (③ §3.5: `fired=[attachment-tap]`). Give such children a `combinedClickable` that forwards `onLongClick` to the parent's handler; a press outside the child's bounds dispatches to nothing.
11. **material3 1.4.0's `DropdownMenu` has no anchoring API at all** — no `anchor` parameter, no `DropdownMenuAnchor`, no `Modifier.dropdownMenuAnchor` (all `Unresolved reference` / `No parameter with name 'anchor' found.`). The composition site is the only lever on position, so neither code nor a spec may promise one; and it is **not** `@ExperimentalMaterial3Api`.
12. **A modifier's place in the chain moves the hit region, not just the pixels** — `Modifier.offset { … }` translates drawing and children while the node it sits on keeps its own un-offset bounds, so a pointer-input layer written *before* it (`….anchoredDraggable(…).offset { … }`) keeps capturing touches over the area the content visually vacated, and anything underneath becomes untappable (⑦ §3.14: the revealed swipe action compiled, dragged, sprang back and painted — only its own `onClick` never fired). Put the `offset` **first** so the drag layer travels with the visual. The symptom is silent in every test that only looks at semantics: `assertHasClickAction()` passes either way, because it reads `SemanticsActions.OnClick`, and `performClick()` on Android *is* a real touch (`performTouchInput { click() }`) — so a tap test against the node proves the dispatch works, while the semantics test alone proves nothing.
13. **Read a commit hash out of the output that printed it, never from the message you are about to write** — a fabricated short SHA reads exactly like a real one, so it lands in the spec, in the README status table, and in the next commit message, and nothing downstream can tell it from a genuine registration (measured in ③'s delivery round: `b1f81d68` / `83398017` were written into three places before `git log --oneline -4` showed the real pair `14af939f` / `8a2952b9`). After each commit, take `git log --oneline -1` (or `git rev-parse --short HEAD`) and copy from *that* line. Same rule as provenance anchors: the evidence is a command's output, not your recollection of it.

## Relevant Docs
- `CONTEXT.md` — Domain vocabulary (source of truth for naming)
- `docs/spec/README.md` — Clean-room chat UI port: spec index & status (execution order), plus the measured **"facts before writing the next spec"** list — resolved Compose artifact versions, `AnchoredDraggable`/`ListItem`/`DropdownMenu` API surfaces, gesture and pixel-assertion mechanics, snackbars and popup windows under Robolectric
- `docs/adr/0005-clean-room-chat-ui-port.md` — Why chat UI is rebuilt from design ideas only (proprietary upstream license)
- `docs/tickets/hygiene-boundaries.md` — Module boundary rules & completed tasks
- `docs/tickets/static-analysis-detekt-ktlint.md` — detekt 2.0.0-alpha.6 + ktlint wrapper + Compose rules: toolchain-forced version picks, config rulings (code style, disabled signature rules, `hiltViewModel` whitelist), baseline policy & per-module inventory
- `docs/tickets/u4-mediapicker.md` — MediaPickerPanel implementation details & deliberate deviations
- `docs/tickets/u7-message-search.md` — compound message search (keyword × SIM): interface shape, SQL semantics, LIKE-vs-FTS ruling
- `docs/tickets/u9-sms-analysis-pipeline.md` — SMS receive analysis pipeline (OTP extraction / per-message spam interception + spambox / async tagging): :core:analysis rules module, message_analysis side table (intercepted-bit semantics), notification copy-code action, per-sub switch; T5 tags / T6 ML deferred
- `docs/tickets/u10-custom-rules.md` — custom intercept rules: code-rule library (keyword + candidate regex pairs, SmsCodeHelper-shaped), spam keyword/regex rules with strong/weak tiers merged into the same scoring pipeline, sender allow/block lists (hand-checked on flip/mark-spam dialogs), 全局「拦截规则」settings screen; DB v6
- `docs/tickets/u11-ml-feedback.md` — ML feedback loop: analysis_feedback ledger (FLIP_TO_CLEAN / MARK_SPAM), SpamFeedbackTrainer seam, online adaptive model (hashed char n-grams + logistic SGD, trainedCount≥10 gate, threshold 0.9 on the consumer side), promotion rule (rules CLEAN only; UNKNOWN fail-safe), DB v7; T6 offline training / LiteRT deferred
- `docs/tickets/u13-offline-pretrained-model.md` — offline pretrained weights (T6 lightweight): FBS 14k + 80w corpus (local training only, never committed) → hash-feature parity logistic regression → isomorphic v2 sparse weights (32KB asset in :core:analysis), feedback-store-over-asset priority, direct promotion at cold start; D1 model-status card
- `docs/tickets/u14-negative-rules.md` — negative (exempt) rules: strong veto (hit → CLEAN, overrides rules+model, below code guard), intercept_exempt_rules table DB v8, fourth cache flow, fourth section on the intercept-rules screen; T5 async tags / LiteRT still deferred
- `docs/tickets/u15-async-tagging.md` — T5 async tagging leg + spambox category chip: FBS 14 categories verbatim, lexical classifier in :core:analysis behind domain seam, fire-and-forget write after notify (ReceiveSmsUseCase tail), tags JSON in message_analysis, primary-tag chip on spambox rows; LiteRT still deferred
- `docs/tickets/rcs-provider/README.md` — RCS 双 APK 票面索引(15 票,P0–P5):`RcsClient` 接口在 `:core:domain`、契约**前缀兼容 + 版本协商**(全等摘要作废)、Provider 必须特权预装(AKA 走 `getIccAuthentication`)、上游 Rust FFI 无能力查询/typing/reaction(04 落为本地策略缓存,13/14 待 11 探针裁定)
- `docs/tickets/screenshot-testing.md` — screenshot testing, three engines side by side (Roborazzi / official test-suites / Paparazzi): version picks, per-engine capability rulings (interaction states are Roborazzi-only), golden determinism locks, task workflows
- `docs/adr/` — Architecture Decision Records (strangler-fig, dual-store, execution engine, multi-activity Compose, clean-room port)
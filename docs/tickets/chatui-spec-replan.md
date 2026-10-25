# 票面:chatui 规格重新规划(2026-10-25 立案;同日 grilling Q1-Q6 裁定落位,转入实施)

目标(用户 2026-10-25 判定):之前 agent 制定的 chatui 规格明显跑偏,未能正确描述相关
组件,导致无法还原 Stream 侧组件样式和逻辑;用户被迫手动先改了一部分代码,引入了净室
问题。规格需要重新规划。

## 跑偏事实(2026-10-25 盘点)

### 规格侧共性缺口(③⑤⑦ 三票返工史归纳)

- docs/spec/ 共 10 份 8636 行(README 462 行总账);执行顺序 ①②②b⑦③⑤④a④b⑥。
- ⑦ 五轮返工(dd97aa2d→r5 4e496060,其中 r3 触发模型整层重做);③ 交付即被裁
  "与 stream 差太多、SelectionContainer 没菜单" → ③-r2 全节翻案(§16,5d10083c);
  ⑤ 交付后被用户重做(7d02824e/4ff2fb01/54d6a52c/3599af6c)且**规格零回写**。
- **共性根因:规格只写"交互结构+可测面"(签名/行为骨架/测试锚),不写视觉目标值**
  (尺寸/色/圆角/动画数值表)。净室流程下设计方 A 只重述交互结构,实现方 B 拿不到
  样式真相源,还原 Stream 视觉只能靠用户手改。
- ③-r2 在制:10 个 Scratch*ProbeTest 探针(整行命中/选中底色/带图标卡片浮层/文本选择
  系统菜单 `ComposeFoundationFlags.isNewContextMenuEnabled`/自绘 TextContextMenuProvider)
  已量完读数,代码未交;探针自标"一次性探针(交付删净)"——**读数只存未跟踪文件,删除即丢**。
- README 状态表已失实(③⑤ 标"已实现待审计",与用户手改后的现实脱节)。

### 净室冲突既成事实(需处置)

1. `0c263698` 新增 core/chatui/.../core/util/IsKeyboardVisibleAsState.kt(33 行):
   commit 自述"移植(Stream 源, 包路径本地化)",逐行移植实现表达(算法/常量名
   KeyboardVisibilityThreshold=0.15/逻辑),踩 ADR-0005 §45 禁令。
2. ConversationScreen.kt:431 携带 Stream 英文注释原句"(if instructed by ChatTheme)"
   ——复制注释,且 ChatTheme 是 ADR 点名的对方设计语言。
3. ⑤ 的四笔用户手改提交未申报参照方式(净室重做 or 参照 Stream)——**Q3 已裁定,见下**。

### ADR-0005 现状

- 三方角色:设计方 A(读码重述规格)/实现方 B(无上下文)/审计方 C(provenance)。
- 许可门:参照库专有许可硬阻断,只允许"读完码后用自己的话重述**行为层面**交互结构";
  "宽松许可同类库"替代方案未穷尽评估。
- **ADR 无修订/豁免机制**:历次放宽都是规格增量节临时裁定(如 ③ §16 视觉数值),
  ADR 本体未动;无"用户直接改码"角色与合法化通道。

## 重新规划要解决的问题

(a) 规格新增"视觉规格"文体:逐组件数值表(尺寸/色/圆角/动画),每格带来源标注
    (Stream-measured / us / structure:stream,与 designsystem 令牌 provenance 五档对齐);
(b) 净室边界定义"重述到多细算合法"(视觉参数是否算实现表达);
(c) 用户手改的合法化通道(申报格式/回写流程);
(d) 探针读数落盘(③-r2 读数入新规格,探针删净);
(e) README 状态表重建 + ⑤ 手改四笔回写;
(f) **Q5 新增设计面:气泡共享元素动画**(浮层展开/收起等过渡,现规格完全未考虑)。

## 技术路线裁定(2026-10-25 用户补充,已定,下称 R1)

**尽可能不依赖 m3 组件;自绘组件参照 Stream 侧的 layout 结构与原理绘制;m3 引用限于
theme、color、字体(typography),以及 Text、Icon 这类基础组件。**

理由(用户原话归纳,登记进 ADR-0006):
1. 要还原设计,m3 现成组件肯定搭不出来 → **规格必须把 layout 结构和逻辑写到尽可能详细**;
2. m3 正向 m3 expressive(m3e)迁移设计,代码逻辑与设计变动大,压在 m3 组件上的
   视觉会随版本漂移——自绘+令牌是稳定层。

由此确定:
- **规格文体三层**(Q4 方向就此敲定):layout 结构(层级树/容器选择/约束与测量策略)
  + 原理(绘制次序/手势与状态机映射/动画相位)+ 视觉数值(尺寸/色/圆角/曲线,带来源档)。
- **m3 白名单** = MaterialTheme/colorScheme/typography、Text、Icon、LocalContentColor、
  **Surface(Q6 裁定入列)**;IconButton/TextButton 家族**不可直接使用**(Q6:按设计用
  Modifier 等自绘样式);**其余 m3 组件一律拒绝**(Q6)。

### R1 现状差距(chatui 依赖面盘点,2026-10-25 git grep 实测)

| 分级 | 现状 | 处置 |
|---|---|---|
| 白名单内(合规) | MaterialTheme ×12、Text ×7、Icon ×3、LocalContentColor ×1、Surface ×3 | 保留 |
| 禁直用,自绘样式 | IconButton/TextButton/FilledIconButton/OutlinedIconButton ×4(ChatComposerBar) | 基础交互件 + Modifier 按设计定制 |
| **踩线,必须自绘** | OutlinedTextField(ChatComposerBar:105,胶囊输入框应改 BasicTextField + 自绘容器/边框);DropdownMenu + DropdownMenuItem(ChatBubbleActionOverlay:48/66) | 纳入规格重画清单(**Q5 裁定 DropdownMenu 路线作废,浮层自绘**) |
| 屏级骨架(主裁定之外) | feature/:app 的 Scaffold ×9、TopAppBar ×8、AlertDialog ×7、TabRow ×3、Switch/RadioButton/FilterChip/ModalBottomSheet、Snackbar 家族 | **Q6 裁定:拒绝,纳入替换路线**(排期后置另票) |

## 裁定记录(2026-10-25 grilling,Q1-Q6 全部落位)

- **Q1 = B(删除重写)**:IsKeyboardVisibleAsState.kt 删除,按"平台 API 样板工具"行为级
  重述重写并申报;ConversationScreen:431 的 ChatTheme 注释原句改写。ADR-0005 修订增
  "平台 API 样板工具"合法申报类别(读 Stream 实现→行为级重述+申报;实现表达仍禁)。
- **Q2 = A(仅设计方可读)+ 路径登记**:参照树
  `D:\Project\kotlin\stream-chat-android-develop\stream-chat-android-compose`
  (本地盘外参照,不入仓);可读者仅设计方 A(规格作者角色),实现方/审计方不可读。
- **Q3 = 仅 4ff2fb01(面板 AnimatedVisibility + 键盘/面板互斥)参照过**:该笔按 Q1 的
  申报类别走(行为级重述 + 申报锚),审计方 C 复核其实现表达是否存在逐行移植段需重写;
  其余三笔(7d02824e/54d6a52c/3599af6c)纯手写,只补规格回写,无净室义务。
- **Q4 = 折中分工**:agent 以设计方 A 身份读参照树产出三层规格草案,用户裁争议格,
  审计方 C 审 provenance(每格带可检索来源锚)。首批组件:气泡+浮层菜单(含共享元素
  动画)、composer 胶囊(含 OutlinedTextField 自绘改造)、列表行+侧滑。
- **Q5 = 重新规划(③-r2 现稿作废,冻结重排)**:用户裁定两点——①浮层采用 DropdownMenu
  实现不了(坐实 R1 自绘路线);②③-r2 未考虑**气泡共享元素动画**等设计。探针读数保留,
  作为新规格数值层素材;新规格按 R1 三层重出,共享元素动画纳入设计面
  (Compose `SharedTransitionLayout`,BOM 2026.09 已稳定)。
- **Q6 = Surface 入白名单;其余收紧**:IconButton/TextButton 家族不可直接使用,按设计用
  Modifier 等做样式变更;**其余 m3 组件拒绝**——屏级骨架(Scaffold/TopAppBar/AlertDialog/
  TabRow/Switch/RadioButton/FilterChip/ModalBottomSheet/Snackbar)纳入替换路线,
  排期后置、另票登记。
- **Q7 = A**:ADR-0005 修订(申报类别+数值重述合法性)+ 新立 ADR-0006(自绘路线/
  m3 白名单/m3e 漂移论据),分开成文。
- **Q8 = A**(S13):分窗推进,①叶子批立即,②通知栈读库面紧随(前置已满足),
  ③④⑤ 排后;每窗独立提交 + 全仓测试绿 + 真机冒烟。(详见 s13 票)
- **Q9 = 不更名 UiBoundary,按职能拆散**:Access 文件(含 :app Access 家族与 core
  ConversationUiAccess)按内部函数职能进一步拆分,各函数自行选择拆到新文件或并入
  既有文件,**原 Access 文件删除**。(详见 s14 票)
- **Q10 = A**(S14/S15):S15 批1 先走;S15 批2 与 S14-T14.3/T15.8 并到**新 ③ 规格交付后**
  同窗(③-r2 冻结重排,窗口依赖随之改写)。
- **Q11 = (a) 低危项登记**,随新 ③ 窗顺带;(b) 审计账目回写**派闲时子代理**独立执行,
  排后,不占主线。

## 实施序(裁定后 DAG)

```
ADR-0005 修订 + ADR-0006 起草(纯文档,不阻塞任何编码)──────────┐
S13① 叶子批(独立,可先跑)────────────────────────────────────┤
S15 批1(非冲突项,独立)───────────────────────────────────────┤
S14 非冲突部分(T14.1 死壳/T14.2 四 VM 入图/T14.4/T14.5 拆散)──┤
                                                                  ├─→ 稳定
新 ③ 规格起草(设计方读参照树:首批三组件三层 + 共享元素动画)──┤
  → 探针读数入规格 → 探针删净 → 新 ③ 代码落地                    │
  → ⑤ 回写 + composer 自绘改造 + S15 批2 + T14.3/T15.8 ──────────┘
审计账目回写(闲时子代理,不占主线)····························· (并行)
```

## 产出物清单

1. **ADR-0005 修订案**(申报类别含"平台 API 样板工具";数值/结构重述合法性;用户手改
   申报通道)+ **ADR-0006**(R1 自绘路线/m3 白名单/m3e 漂移论据)——可立即起草。
2. 规格模板(R1 三层)+ 首批组件规格(气泡+浮层含共享元素动画、composer 胶囊、
   列表行+侧滑),草案由 agent 按参照树产出、用户裁争议格。
3. 新 ③:探针读数入规格,探针文件删净;浮层自绘方案(DropdownMenu 路线作废)。
4. ⑤ 回写:四笔手改按新文体补规格节(4ff2fb01 附申报锚)。
5. docs/spec/README.md 状态表重建(含手改登记与门禁约定增补);AGENTS.md Gotcha 8
   泛化为 R1 全局条款(chatui 自绘、m3 白名单)。
6. IsKeyboardVisibleAsState.kt 删除重写落地(Q1-B),净室门重开零违规。
7. 屏级骨架替换路线登记(另票,Scaffold/TopAppBar/AlertDialog/TabRow/Switch 等按 Q6
   拒绝清单排期)。

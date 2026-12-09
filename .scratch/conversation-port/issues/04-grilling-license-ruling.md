# 04 — 许可裁定:整页复制 vs 净室教条(烤问)

Type: grilling
Status: resolved
Blocked by: —

## Question

参照仓 `GrapheneOS/Messaging@f245ba61` **没有 LICENSE 文件**(根目录无 LICENSE/COPYING,
GitHub API `license = null`,默认「保留所有权利」;`assets/licenses.html` 只是第三方依赖声明)。
本仓 `docs/adr/0005-clean-room-chat-ui-port.md` 立过净室教条:不得复制上游源码/类名/字符串,
只取行为结构;理由是分发面许可不兼容。用户本次明确要求「除底栏都抄过来」,但提出时未必知道
参照仓无许可证。

整页复制(约 1.7 万行 + 模型/资源)在**公开发行**时会构成版权风险;若本仓不公开分发或用户
已自行安排授权,风险由用户承担。请裁定:

- **A(推荐)** 按指示整体复制;新增 ADR 记录来源仓库、commit、无许可证事实与风险;
  代码隔离在独立包/模块,文件头/README/NOTICE 标注来源;ADR-0005 的净室教条限定为
  「对 stream-chat 源」而非全仓通用。
- **B** 净室重写:只取行为结构(符合 ADR-0005),但工作量/失真度大增。
- **C** 先向 GrapheneOS 申请授权/澄清(AOSP Apache-2.0 血缘可作主张),等回复再动工。

## Answer

**用户裁定(2026-12-09):按指示整页复制,许可不构成阻断。**

- 参照项目是 GrapheneOS 的**系统组件**,跟随系统本身的许可证(AOSP 平台许可,
  Apache-2.0),**不单独发布**;AOSP 里大量 `packages/apps/*` 仓库本来就不放 per-repo
  LICENSE 文件,「无 LICENSE 文件」不等于「默认保留所有权利」,这是本票最初的误判。
- 代码侧证据:AOSP 衍生的 231 个 Java 文件中绝大多数保留 Apache 许可证注释,
  仓库另有 `assets/licenses.html`(第三方依赖声明)。
- 补充事实(仅作 ADR 记录,不是阻断):被移植的**新 Kotlin 重写文件本身基本不带
  per-file 头**(页面主体 0/84 带 Apache 头,GrapheneOS 重写时省了文件头);
  许可继承依据是系统组件身份 + 平台许可,不是文件头。
- 因此 **ADR-0005 的净室教条不适用于本来源**(该 ADR 的约束对象是 stream-chat
  专有源码,不是 Apache-2.0 的 AOSP 系统组件);移植按整页复制推进。

落地要求(执行期):

1. 新增 ADR:记录来源仓库、`f245ba61`、系统组件许可依据(Apache-2.0/AOSP 平台)、
   无 per-repo LICENSE 与无 per-file 头的解释、复制范围与隔离位置。
2. 移植包顶部/仓库 NOTICE 标注来源与 commit;不把 GrapheneOS 代码声称为本仓原创。
3. ADR-0005 的适用范围在 ADR 中显式限定为「stream-chat 源」,避免后续误读为全仓禁抄。

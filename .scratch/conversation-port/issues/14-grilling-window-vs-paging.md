# 14 — 窗口保真 vs paging 的 UX 取舍(烤问)

Type: grilling
Status: resolved
Blocked by: 03

## Question

参照的消息列表是**窗口模型**:`Newest(n)` / `Around(position, older, newer)` 请求,仓库
`flatMapLatest` 重查;`hasOlder/hasNewer` 靠多取一行"证明";`latestMessage` 用于区分
"窗口移动"与"真来新消息";配套 UX 有"上方有新消息"横幅、窗口进程死亡恢复。
本仓是 **room-paging**(pageSize 60、placeholders、快滚 jumpThreshold、首载握手
`SyncAccess.conversationFirstLoadPresented`)。

03 票推荐 **(c) 改写委托走 paging**,代价是丢掉:
- 固定窗口(不会一直向后加载);
- "上方有新消息"横幅 / `latestMessage` 新到检测(本仓今天也没有);
- 窗口级进程死亡恢复。

请裁定:

- **A(推荐)** 接受 paging 语义,按 (c) 改写委托;追求的是"页面质量/布局/交互以参照为基线",
  不追求窗口机本身。
- **B** 保真窗口:按 (b) 给 `:core:domain` 加窗口查询 + `:core:data` 双查询,
  接受第二读路径与首载握手重调风险。
- **C** 折中:先 (c) 落地,把"新消息提示"作为后续增强票(用 paging 的 append 事件近似)。

## Answer

**落定(按用户 2026-12-09/10 裁定「全部按上游设计、能复用就复用」):选 B(窗口保真)。**

把上游窗口委托改写回 paging 属于"重新造轮子",会丢固定窗口、"上方有新消息"横幅、
`latestMessage` 新到检测与窗口级恢复 —— 与"按他们的设计"冲突。因此:

1. `:core:domain` 增 `observeMessagesWindow(conversationId, requests:
   Flow<ConversationMessagesWindowRequest>): Flow<ConversationMessagesWindow>`,
   类型从上游原样移植(`Newest(size)` / `Around(position, older, newer)`;
   `hasOlder/hasNewer` 多取一行证明;`latestMessage` 保留)。
2. `:core:data` 实现:两条方向查询(`(received_timestamp, _id)` 复合键 + `LIMIT n+1`)+
   点查 `getMessagePosition`;**必须复刻三处排除谓词**(垃圾/草稿/状态),否则会漏行。
3. 上游 `ConversationMessagesDelegate`(724 行)几乎原样移植,只改数据源接线;
   paging 读路径保留给其他消费方(会话列表/旧屏过渡期),不动。
4. **风险与缓解**:第二条读路径 + 首载性能握手(`SyncAccess.conversationFirstLoadPresented`):
   P2 用 `ConvEntryPerf` 同款计时对比首屏;窗口适配层在首个窗口到达时翻 flag;
   若真机首载显著劣化,回退为"窗口请求背后复用 paging 的已加载页"。
5. `getMessagePosition` 用 13 票的 `messageStreamIndex` 点查,不扫全量。

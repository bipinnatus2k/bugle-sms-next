# 11: P4 能力探针——IMDN 明细 / typing / reaction / group(go/no-go)

**阶段**:P4 · **主模块**:探针票(不承诺功能代码)

**要建成的行为**:把"上游 FFI 到底支持哪些能力"从猜测变成一张实测矩阵,并据此裁掉或拆开条件票
(13 群组、14 typing/reaction)。本票的产出是**决定**,不是半成品功能。

**Blocked by**:10

**Status**: ready-for-agent

## 已知(实测,2026-12-09)

- `librust_rcs_client.h` 有:auto-config/OTP、setup/connect、`send_message`(recipient_type =
  contact / chatbot / group / resource_list)、IMDN 上报、HTTP 文件上传/下载、multi-conference v1、
  chatbot 搜索/详情。
- `librust_rcs_client.h` **没有**:能力查询(OPTIONS)、typing/isComposing、reaction。
- `rust-rcs-client` 源码里 `is_imdn` 有处理,但**逐接收方的 delivered/displayed 明细是否能出到
  回调**未验证。

## 验收标准

- [ ] 逐项实测并记录:IMDN 明细(逐接收方 delivered/displayed)、typing、reaction、group
      (`recipient_type_group` 是否只够"往群发";multi-conference v1 是否群聊还是会议)、chatbot。
- [ ] 每一项给出三档结论:**现成可用 / 需改 rust-rcs-client / 本轮不做**,附证据(头文件函数、
      源码路径、真机抓包或日志)。
- [ ] 对"现成可用"项给出契约追加草案(方法名、参数、回调),按前缀兼容规则。
- [ ] 据此更新 13/14 的 Blocked by / 状态;若裁定不做,在票面写明并关闭。
- [ ] 不把探针代码留进交付面(临时测试类删除或移进 `docs/` 附注)。

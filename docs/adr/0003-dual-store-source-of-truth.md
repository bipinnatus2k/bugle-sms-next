# 0003 - 双库写入长期保留:自有 Room 库为真相源,Telephony Provider 为镜像

状态: 已接受 (2026-09-30)

## 背景

作为默认短信应用,必须把所有收发写入系统 Telephony Provider(`content://sms`、`content://mms`)承担互操作义务;同时应用需要参与者、订阅、拉黑、草稿、去规范化列表等 Provider 不支持的模型。旧架构因此双写。曾考虑以 Telephony 为主、自有库仅存元数据来消灭双写债。

## 决定

**长期保留双库写入**:自有 Room 库是真相源(可备份、可迁移、查询能力完整),Telephony Provider 是互操作镜像;Sync 对账(Sync 领域服务)保留旧语义——批量同步、脏窗口重扫、全量节流、同一时刻只允许一个同步。彩信 PDU 落镜像库沿用 PDU 编解码资产(Kotlin 化重写)。

MMS 传输通道保留双轨:`MmsTransport` 接口后,**平台 `SmsManager` 为主**(进程外、免网络权限),**自建 HTTP 栈为兜底**(Kotlin + OkHttp + `ConnectivityManager.requestNetwork` 申请 MMS APN,复用按订阅的 Carrier Config/APN/UA 资产);失败驱动自动降级 + 设置手动切换。

## 考虑过的替代方案

- **Telephony 为主 + 元数据小库**:消灭双写,但会话元数据四处散落、查询能力受限,等价性风险大;且失去备份/迁移自主权。否决。

## 后果

- 双写的一致性语义(先写谁、失败补偿、Sync 兜底)必须原样进特征测试,是绞杀期间最重要的行为资产。
- 用户对换卡的担忧经核实不成立(Telephony 数据存机身,换卡不清数据),真实风险是刷机/迁移/备份自主权——由"自有库为真相源"解决,结论与本决定一致。

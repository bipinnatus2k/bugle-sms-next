package dev.bipinnatus.messaging.core.rcs

import dev.bipinnatus.messaging.core.rcs.contract.IRcsProvider
import dev.bipinnatus.messaging.core.rcs.contract.IRcsProviderCallback
import dev.bipinnatus.messaging.core.rcs.contract.RcsContract
import dev.bipinnatus.messaging.core.rcs.contract.RcsContractLayout
import dev.bipinnatus.messaging.core.rcs.contract.RcsOutgoingMessage
import dev.bipinnatus.messaging.core.rcs.contract.RcsProviderCaps
import dev.bipinnatus.messaging.core.rcs.contract.RcsSendResult
import dev.bipinnatus.messaging.core.rcs.contract.RcsSubInfo

/** Scriptable in-process Provider binder: the app-side tests never touch real IPC. */
class FakeRcsProvider(
    var contractLayoutValue: String = RcsContractLayout.encode(RcsContractLayout.localLayout()),
    var contractVersionValue: Int = RcsContract.VERSION,
    var capsValue: RcsProviderCaps = RcsProviderCaps(
        providerLabel = "Fake Provider",
        contractVersion = RcsContract.VERSION,
        featureFlags = RcsContract.FEATURE_TEXT,
        priority = 0,
    ),
    var attachToken: String? = "token-1",
    var sendResult: RcsSendResult = RcsSendResult(true, RcsContract.REASON_OK, null),
    var otpResult: RcsSendResult = RcsSendResult(true, RcsContract.REASON_OK, null),
    var tosResult: RcsSendResult = RcsSendResult(true, RcsContract.REASON_OK, null),
) : IRcsProvider.Stub() {

    val calls: MutableList<String> = mutableListOf()
    var attachedCallback: IRcsProviderCallback? = null

    override fun getContractVersion(): Int = contractVersionValue

    override fun getContractLayout(): String = contractLayoutValue

    override fun getProviderCaps(): RcsProviderCaps = capsValue

    override fun attach(callback: IRcsProviderCallback?, desiredContractVersion: Int): String? {
        calls += "attach:$desiredContractVersion"
        attachedCallback = callback
        return attachToken
    }

    override fun detach(token: String?) {
        calls += "detach:$token"
    }

    override fun startForSub(token: String?, info: RcsSubInfo?) {
        calls += "start:$token:${info?.subId}"
    }

    override fun stopForSub(token: String?, subId: Int) {
        calls += "stop:$token:$subId"
    }

    override fun canServeSub(token: String?, info: RcsSubInfo?): Int =
        RcsContract.LINE_ELIGIBLE

    override fun sendText(token: String?, message: RcsOutgoingMessage?): RcsSendResult {
        calls += "send:$token:${message?.messageId}"
        return sendResult
    }

    override fun ackInboundMessages(token: String?, messageIds: Array<out String>?) {
        calls += "ack:$token:${messageIds?.joinToString()}"
    }

    override fun submitOtp(token: String?, subId: Int, otp: String?): RcsSendResult {
        calls += "submitOtp:$token:$subId:$otp"
        return otpResult
    }

    override fun submitTosConsent(
        token: String?,
        subId: Int,
        tosId: String?,
        accepted: Boolean,
    ): RcsSendResult {
        calls += "tos:$token:$subId:$tosId:$accepted"
        return tosResult
    }
}

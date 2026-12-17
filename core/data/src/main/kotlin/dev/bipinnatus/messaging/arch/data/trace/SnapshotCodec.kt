package dev.bipinnatus.messaging.arch.data.trace

import dev.bipinnatus.messaging.arch.model.LockState
import dev.bipinnatus.messaging.arch.model.NetworkState
import dev.bipinnatus.messaging.arch.model.PermissionSnapshot
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import dev.bipinnatus.messaging.arch.model.RadioState
import dev.bipinnatus.messaging.arch.model.SimIdentity
import dev.bipinnatus.messaging.arch.model.SmsRole
import dev.bipinnatus.messaging.arch.model.UserRole
import org.json.JSONArray
import org.json.JSONObject

/** JSON codec for [PlatformSnapshot] used in journal events and metadata. */
object SnapshotCodec {
    fun encode(snapshot: PlatformSnapshot): String {
        val root = JSONObject()
        root.put("userRole", snapshot.userRole.name)
        root.put("smsRole", snapshot.smsRole.name)
        root.put("lockState", snapshot.lockState.name)
        val sims = JSONArray()
        for (sim in snapshot.activeSims) {
            sims.put(JSONObject().put("subId", sim.subId).put("simId", sim.simId))
        }
        root.put("activeSims", sims)
        root.put("radioState", snapshot.radioState.name)
        root.put("networkState", snapshot.networkState.name)
        root.put("bootId", snapshot.bootId)
        root.put("permissions", encodePermissions(snapshot.permissions))
        if (snapshot.focusedConversationId != null) {
            root.put("focusedConversationId", snapshot.focusedConversationId)
        } else {
            root.put("focusedConversationId", JSONObject.NULL)
        }
        return root.toString()
    }

    fun decode(text: String): PlatformSnapshot {
        val root = JSONObject(text)
        val sims = ArrayList<SimIdentity>()
        val simsArr = root.optJSONArray("activeSims") ?: JSONArray()
        for (i in 0 until simsArr.length()) {
            val o = simsArr.getJSONObject(i)
            sims.add(SimIdentity(o.getInt("subId"), o.getString("simId")))
        }
        val focus = if (root.isNull("focusedConversationId")) null else root.getLong("focusedConversationId")
        return PlatformSnapshot(
            userRole = UserRole.valueOf(root.optString("userRole", UserRole.PRIMARY.name)),
            smsRole = SmsRole.valueOf(root.optString("smsRole", SmsRole.DEFAULT_APP.name)),
            lockState = LockState.valueOf(root.optString("lockState", LockState.UNLOCKED.name)),
            activeSims = sims,
            radioState = RadioState.valueOf(root.optString("radioState", RadioState.ON.name)),
            networkState = NetworkState.valueOf(root.optString("networkState", NetworkState.CONNECTED.name)),
            bootId = root.optLong("bootId", 1L),
            permissions = decodePermissions(root.optJSONObject("permissions")),
            focusedConversationId = focus,
        )
    }

    private fun encodePermissions(p: PermissionSnapshot): JSONObject = JSONObject()
        .put("smsSend", p.smsSend)
        .put("smsReceive", p.smsReceive)
        .put("smsRead", p.smsRead)
        .put("contactsRead", p.contactsRead)
        .put("phoneStateRead", p.phoneStateRead)
        .put("notifications", p.notifications)
        .put("camera", p.camera)
        .put("microphone", p.microphone)

    private fun decodePermissions(o: JSONObject?): PermissionSnapshot {
        if (o == null) return PermissionSnapshot()
        val defaults = PermissionSnapshot()
        return PermissionSnapshot(
            smsSend = o.optBoolean("smsSend", defaults.smsSend),
            smsReceive = o.optBoolean("smsReceive", defaults.smsReceive),
            smsRead = o.optBoolean("smsRead", defaults.smsRead),
            contactsRead = o.optBoolean("contactsRead", defaults.contactsRead),
            phoneStateRead = o.optBoolean("phoneStateRead", defaults.phoneStateRead),
            notifications = o.optBoolean("notifications", defaults.notifications),
            camera = o.optBoolean("camera", defaults.camera),
            microphone = o.optBoolean("microphone", defaults.microphone),
        )
    }
}

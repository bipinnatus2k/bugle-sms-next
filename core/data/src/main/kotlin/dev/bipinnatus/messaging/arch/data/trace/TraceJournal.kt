package dev.bipinnatus.messaging.arch.data.trace

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

data class TraceEvent(
    val seq: Int,
    val kind: String,
    val payload: Map<String, String>,
) {
    fun toAction(): TraceAction = TraceAction.fromEvent(kind, payload)
        ?: error("unknown trace event kind=$kind seq=$seq")

    fun toJson(): String {
        val obj = JSONObject()
        obj.put("seq", seq)
        obj.put("kind", kind)
        val p = JSONObject()
        for ((key, value) in payload) p.put(key, value)
        obj.put("payload", p)
        return obj.toString()
    }

    companion object {
        fun fromJson(text: String): TraceEvent {
            val obj = JSONObject(text)
            val p = obj.getJSONObject("payload")
            val payload = LinkedHashMap<String, String>()
            for (key in p.keys()) payload[key] = p.getString(key)
            return TraceEvent(obj.getInt("seq"), obj.getString("kind"), payload)
        }
    }
}

/**
 * Ordered external-input journal plus per-step state hashes and optional checkpoints.
 * This is the durable artifact exported for diagnosis / imported for replay.
 */
class TraceJournal(
    val metadata: MutableMap<String, String> = LinkedHashMap(),
    val events: MutableList<TraceEvent> = ArrayList(),
    val hashes: MutableList<String> = ArrayList(),
    val checkpoints: MutableMap<Int, LogicalSnapshot> = LinkedHashMap(),
) {
    fun append(action: TraceAction, hash: String, checkpoint: LogicalSnapshot? = null) {
        val seq = events.size
        events.add(TraceEvent(seq, action.kind, action.payload()))
        hashes.add(hash)
        if (checkpoint != null) checkpoints[events.size] = checkpoint
    }

    fun toJson(includeCheckpoints: Boolean = false): String {
        val root = JSONObject()
        val meta = JSONObject()
        for ((k, v) in metadata) meta.put(k, v)
        root.put("metadata", meta)
        val ev = JSONArray()
        for (event in events) ev.put(JSONObject(event.toJson()))
        root.put("events", ev)
        root.put("hashes", JSONArray(hashes))
        if (includeCheckpoints) {
            val cps = JSONObject()
            for ((step, snapshot) in checkpoints) cps.put(step.toString(), JSONObject(snapshot.toJsonString()))
            root.put("checkpoints", cps)
        }
        return root.toString()
    }

    fun save(file: File, includeCheckpoints: Boolean = false) {
        file.parentFile?.mkdirs()
        file.writeText(toJson(includeCheckpoints), Charsets.UTF_8)
    }

    companion object {
        fun fromJson(text: String): TraceJournal {
            val root = JSONObject(text)
            val metadata = LinkedHashMap<String, String>()
            root.optJSONObject("metadata")?.let { meta ->
                for (key in meta.keys()) metadata[key] = meta.getString(key)
            }
            val events = ArrayList<TraceEvent>()
            root.optJSONArray("events")?.let { arr ->
                for (i in 0 until arr.length()) events.add(TraceEvent.fromJson(arr.getJSONObject(i).toString()))
            }
            val hashes = ArrayList<String>()
            root.optJSONArray("hashes")?.let { arr ->
                for (i in 0 until arr.length()) hashes.add(arr.getString(i))
            }
            val checkpoints = LinkedHashMap<Int, LogicalSnapshot>()
            root.optJSONObject("checkpoints")?.let { cps ->
                for (key in cps.keys()) {
                    checkpoints[key.toInt()] = LogicalSnapshot.fromJsonString(cps.getJSONObject(key).toString())
                }
            }
            return TraceJournal(metadata, events, hashes, checkpoints)
        }

        fun load(file: File): TraceJournal = fromJson(file.readText(Charsets.UTF_8))
    }
}

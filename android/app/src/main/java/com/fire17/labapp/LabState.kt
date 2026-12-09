package com.fire17.labapp

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Process-wide view of the stored data: the latest snapshot (filesDir/snapshots/latest.json) + the
 * ring of 500, the bundled sample (assets/sample-snapshot.json) used, labelled "דוגמה", until the first
 * real snapshot arrives, and the notification rule state.
 */
object LabState {
    @Volatile private var store: SnapshotStore? = null
    @Volatile var version = 0L
        private set
    @Volatile private var parsedSeq: Long? = null
    @Volatile private var parsed: Snapshot? = null
    @Volatile private var sample: Snapshot? = null

    fun store(ctx: Context): SnapshotStore = store ?: synchronized(this) {
        store ?: SnapshotStore(File(ctx.applicationContext.filesDir, "snapshots")).also { store = it }
    }

    fun haveSeq(ctx: Context): Long? = store(ctx).haveSeq()

    fun accept(ctx: Context, seq: Long, data: JSONObject): SnapshotStore.Result {
        // Parse first: a payload the app cannot read is refused instead of stored.
        val snap = Snapshot.parse(data)
        val r = store(ctx).accept(seq, data.toString())
        if (r is SnapshotStore.Result.Ok) {
            synchronized(this) { parsed = snap; parsedSeq = seq; version++ }
            Notes.check(ctx, snap)
        }
        return r
    }

    data class View(val snapshot: Snapshot, val isSample: Boolean, val seq: Long?, val receivedAtMs: Long?)

    fun current(ctx: Context): View {
        val st = store(ctx)
        val latest = st.latest()
        if (latest != null) {
            val p = synchronized(this) {
                if (parsedSeq != latest.seq || parsed == null) { parsed = Snapshot.parse(latest.data); parsedSeq = latest.seq }
                parsed!!
            }
            return View(p, false, latest.seq, latest.receivedAt)
        }
        return View(sample(ctx), true, null, null)
    }

    fun sample(ctx: Context): Snapshot = sample ?: synchronized(this) {
        sample ?: Snapshot.parse(ctx.assets.open("sample-snapshot.json").bufferedReader().use { it.readText() }).also { sample = it }
    }

    /** Oldest first; for "then vs now". */
    fun ring(ctx: Context): List<SnapshotStore.Stored> = store(ctx).ring()
}

/**
 * Append-only on-device log of every link action (genie-link-apk invariant 5): `filesDir/labapp-log.jsonl`.
 * Never rewritten, never truncated. Shown in the app (Link screen) with Export.
 */
object ActionLog {
    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, "labapp-log.jsonl")

    @Synchronized
    fun append(ctx: Context, action: String, extra: JSONObject = JSONObject()) {
        extra.put("t", System.currentTimeMillis() / 1000).put("action", action)
        try {
            java.io.FileOutputStream(file(ctx), true).use { it.write((extra.toString() + "\n").toByteArray(Charsets.UTF_8)); it.fd.sync() }
        } catch (_: Throwable) {}
    }

    /** Newest first, at most [max] rows. */
    @Synchronized
    fun rows(ctx: Context, max: Int = 300): List<JSONObject> = try {
        val f = file(ctx)
        if (!f.exists()) emptyList()
        else f.readLines(Charsets.UTF_8).takeLast(max).mapNotNull { try { JSONObject(it) } catch (_: Throwable) { null } }.reversed()
    } catch (_: Throwable) { emptyList() }

    @Synchronized
    fun raw(ctx: Context, max: Int = 400_000): String = try {
        val b = file(ctx).takeIf { it.exists() }?.readBytes() ?: ByteArray(0)
        if (b.size <= max) String(b, Charsets.UTF_8) else {
            var start = b.size - max
            while (start < b.size && b[start] != '\n'.code.toByte()) start++
            String(b, start + 1, b.size - start - 1, Charsets.UTF_8)
        }
    } catch (_: Throwable) { "" }
}

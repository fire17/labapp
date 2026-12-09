package com.fire17.labapp

import android.content.Context
import android.util.Log
import computer.iroh.Endpoint
import computer.iroh.EndpointOptions
import computer.iroh.presetN0
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * The phone's end of the link to its ONE genie (the Mac feeder). Copied from Storage Genie's Link.kt
 * (the phone is an iroh node with a stable id; the Mac dials it) on its own ALPN `labapp/1`.
 * Verbs per lab-app/CONTRACT.md: `ping` and `snapshot` only. v1 is read-only toward the Mac.
 *
 * Frames: 4-byte big-endian length + payload. Replies: type byte 0 (json) + body. Codec in Frames.kt.
 */
object Link {
    private const val TAG = "LabLink"
    val ALPN: ByteArray = "labapp/1".toByteArray(Charsets.UTF_8)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var running = false
    @Volatile var lastHeardAt = 0L
        private set
    @Volatile var online = false
        private set
    /** UI refresh hook (set by MainActivity while visible). */
    @Volatile var onChange: (() -> Unit)? = null
    @Volatile var visible = false
    @Volatile var lastVisibleAt = 0L
    private const val GRACE_MS = 2 * 60 * 1000L
    /**
     * The genie may look when the app is on screen (or was within 2 min), OR while the visible
     * background link runs — its persistent notification ("your genie can look… last looked
     * 14:05", with Stop) is what makes background access something she can see and end.
     */
    fun appOpen() = visible || System.currentTimeMillis() - lastVisibleAt < GRACE_MS || LinkService.running
    @Volatile private var endpoint: Endpoint? = null

    fun start(ctx: Context) {
        if (running) return
        running = true
        val app = ctx.applicationContext
        scope.launch {
            while (running) {
                try {
                    val ep = Endpoint.bind(
                        EndpointOptions(preset = presetN0(), secretKey = Binding.secretKey(app).toBytes(), alpns = listOf(ALPN)),
                    )
                    endpoint = ep
                    online = true; onChange?.invoke()
                    acceptLoop(app, ep)
                    endpoint = null
                    try { ep.close() } catch (_: Throwable) {}
                } catch (t: Throwable) {
                    Log.w(TAG, "bind/accept failed: ${t.javaClass.simpleName}")
                }
                online = false; onChange?.invoke()
                delay(3000)
            }
        }
    }

    /** The person pressed Stop: close the endpoint so the genie can no longer reach the phone. */
    fun stop() {
        running = false
        val ep = endpoint; endpoint = null
        scope.launch { try { ep?.close() } catch (_: Throwable) {} }
        online = false
    }

    private suspend fun acceptLoop(ctx: Context, ep: Endpoint) {
        while (running) {
            val inc = try { ep.acceptNext() } catch (_: Throwable) { delay(200); continue }
            if (inc == null) { delay(200); continue }
            scope.launch {
                try {
                    val accepting = inc.accept()
                    if (!accepting.alpn().contentEquals(ALPN)) return@launch
                    val conn = accepting.connect()
                    val bi = conn.acceptBi()
                    val recv = bi.recv()
                    val send = bi.send()

                    suspend fun readFrame(): ByteArray {
                        val n = Frames.length(recv.readExact(4u))
                        if (n > Frames.MAX) throw IllegalStateException("frame too big")
                        return if (n <= 0) ByteArray(0) else recv.readExact(n.toUInt())
                    }
                    suspend fun writeJson(o: JSONObject) {
                        send.writeAll(Frames.reply(o.toString()))
                    }

                    val hello = try { JSONObject(String(readFrame())) } catch (_: Throwable) { JSONObject() }
                    when (val a = Binding.authenticate(ctx, hello.optString("auth"), hello.optString("genie"))) {
                        is Binding.Auth.Refused -> {
                            ActionLog.append(ctx, "refused", JSONObject().put("error", a.error))
                            writeJson(JSONObject().put("error", a.error))
                            delay(300); return@launch
                        }
                        is Binding.Auth.Ok -> {
                            val r = JSONObject().put("ok", true).put("app", APP)
                                .put("version", BuildConfig.VERSION_NAME).put("genie", a.genie)
                                .put("have_seq", LabState.haveSeq(ctx) ?: JSONObject.NULL)
                            if (a.newToken != null) {
                                r.put("paired", true).put("token", a.newToken)
                                ActionLog.append(ctx, "paired", JSONObject().put("genie", a.genie))
                                Notes.paired(ctx, a.genie.ifBlank { "Mac" })
                            } else {
                                ActionLog.append(ctx, "connected", JSONObject().put("genie", a.genie))
                                Notes.connected(ctx, a.genie.ifBlank { "Mac" })
                            }
                            writeJson(r)
                            onChange?.invoke()
                        }
                    }
                    lastHeardAt = System.currentTimeMillis()
                    while (running) {
                        val cmd = try { JSONObject(String(readFrame())) } catch (e: Throwable) {
                            if (e is org.json.JSONException) { writeJson(JSONObject().put("error", "bad json")); continue }
                            throw e
                        }
                        lastHeardAt = System.currentTimeMillis()
                        // A forget in the app ends every session on the next command.
                        if (!Binding.isBound(ctx)) {
                            ActionLog.append(ctx, "unpaired_refused", JSONObject().put("cmd", cmd.optString("cmd")))
                            writeJson(JSONObject().put("error", "unpaired")); break
                        }
                        writeJson(run(ctx, cmd))
                        onChange?.invoke()
                    }
                } catch (t: Throwable) {
                    Log.d(TAG, "session ended: ${t.javaClass.simpleName}")
                }
            }
        }
    }

    const val APP = "labapp"

    /** CONTRACT.md "Verbs (Mac → phone)": exactly `ping` and `snapshot`. Nothing here changes anything on the Mac. */
    internal fun run(ctx: Context, cmd: JSONObject): JSONObject = try {
        when (cmd.optString("cmd")) {
            "ping" -> JSONObject().put("ok", true).put("app", APP).put("version", BuildConfig.VERSION_NAME)
                .put("genie", Binding.genie(ctx)).put("have_seq", LabState.haveSeq(ctx) ?: JSONObject.NULL)
            "snapshot" -> snapshot(ctx, cmd)
            else -> JSONObject().put("error", "unknown cmd ${cmd.optString("cmd")}".take(80))
        }
    } catch (t: Throwable) {
        JSONObject().put("error", "${t.javaClass.simpleName}: ${t.message ?: ""}".take(200))
    }

    private fun snapshot(ctx: Context, cmd: JSONObject): JSONObject {
        // seq must be a JSON integer (org.json yields Int or Long); a float or string is refused.
        val seq = when (val seqRaw = cmd.opt("seq")) {
            is Int -> seqRaw.toLong()
            is Long -> seqRaw
            else -> null
        } ?: return JSONObject().put("error", "bad_seq")
        val data = cmd.optJSONObject("data") ?: return JSONObject().put("error", "bad_data")
        return when (val r = LabState.accept(ctx, seq, data)) {
            is SnapshotStore.Result.Ok -> {
                ActionLog.append(ctx, "snapshot", JSONObject().put("seq", seq))
                LinkService.looked(ctx)
                JSONObject().put("ok", true).put("seq", r.seq)
            }
            is SnapshotStore.Result.Stale -> {
                ActionLog.append(ctx, "snapshot_stale", JSONObject().put("seq", seq).put("have_seq", r.haveSeq))
                JSONObject().put("error", "stale").put("have_seq", r.haveSeq)
            }
        }
    }
}

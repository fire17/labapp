package com.fire17.labapp

import org.json.JSONObject
import java.io.File

/**
 * Durable snapshot storage (CONTRACT.md "Verbs"): the latest snapshot in `<dir>/latest.json`, plus a ring
 * of the last [RING] snapshots in `<dir>/ring/<seq>.json` for "then vs now". Pure JVM, unit-tested.
 *
 * A snapshot is accepted only when its seq is greater than the stored one; otherwise the caller replies
 * `{error:"stale", have_seq}`. Writes go to a temp file and are renamed into place, so a crash mid-write
 * never leaves a half file as "latest".
 */
class SnapshotStore(private val dir: File) {
    companion object { const val RING = 500 }

    data class Stored(val seq: Long, val receivedAt: Long, val data: JSONObject)

    sealed class Result {
        data class Ok(val seq: Long) : Result()
        data class Stale(val haveSeq: Long) : Result()
    }

    private val latestFile get() = File(dir, "latest.json")
    private val ringDir get() = File(dir, "ring")
    @Volatile private var cachedSeq: Long? = null
    @Volatile private var seqLoaded = false

    @Synchronized
    fun haveSeq(): Long? {
        if (!seqLoaded) {
            cachedSeq = try { latestFile.takeIf { it.exists() }?.let { JSONObject(it.readText()).optLong("seq") } } catch (_: Throwable) { null }
            seqLoaded = true
        }
        return cachedSeq
    }

    @Synchronized
    fun accept(seq: Long, dataJson: String, nowMs: Long = System.currentTimeMillis()): Result {
        haveSeq()?.let { if (seq <= it) return Result.Stale(it) }
        dir.mkdirs(); ringDir.mkdirs()
        val body = "{\"seq\":$seq,\"received_at\":$nowMs,\"data\":$dataJson}"
        atomicWrite(File(ringDir, "%020d.json".format(seq)), body)
        atomicWrite(latestFile, body)
        cachedSeq = seq; seqLoaded = true
        trimRing()
        return Result.Ok(seq)
    }

    @Synchronized
    fun latest(): Stored? = read(latestFile)

    @Synchronized
    fun ringCount(): Int = ringFiles().size

    /** Oldest first. */
    @Synchronized
    fun ring(): List<Stored> = ringFiles().mapNotNull { read(it) }

    private fun ringFiles(): List<File> =
        (ringDir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()).sortedBy { it.name }

    private fun trimRing() {
        val files = ringFiles()
        if (files.size > RING) files.take(files.size - RING).forEach { it.delete() }
    }

    private fun read(f: File): Stored? = try {
        if (!f.exists()) null else JSONObject(f.readText()).let { Stored(it.getLong("seq"), it.optLong("received_at"), it.getJSONObject("data")) }
    } catch (_: Throwable) { null }

    private fun atomicWrite(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        java.io.FileOutputStream(tmp).use { it.write(text.toByteArray(Charsets.UTF_8)); it.fd.sync() }
        if (!tmp.renameTo(f)) { f.delete(); if (!tmp.renameTo(f)) throw java.io.IOException("rename failed") }
    }
}

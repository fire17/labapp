package com.fire17.labapp

import org.json.JSONArray
import org.json.JSONObject

/**
 * Snapshot v1 (CONTRACT.md "Snapshot v1 fields the UI uses"), exactly as feeder/snapshot.py writes it.
 * Null means unknown and stays null all the way to the screen, which shows "—". Never default a number to 0.
 * Pure JVM (org.json only) so it is unit-tested against feeder/sample-snapshot.json.
 */
data class Pool(
    val accounts: Int?, val capped: Int?, val leftPct: Double?,
    val burnPctPerH: Double?, val runwayH: Double?, val nextResetAt: Double?,
)

data class Account(
    val label: String, val account: String?, val active: Boolean,
    val weeklyPct: Double?, val weeklyResetsAt: Double?, val fiveHourPct: Double?, val cappedUntil: Double?,
    val burn1h: Double?, val burn3h: Double?, val fullInH: Double?, val fullBeforeReset: Boolean?,
    val history: List<Pair<Long, Double>>, val fiveHourCoverage: Double?,
) {
    val capped: Boolean get() = cappedUntil != null || (weeklyPct != null && weeklyPct >= 100.0)
}

data class Session(
    val id: String?, val name: String?, val model: String?, val effort: String?,
    val ctxPct: Double?, val costUsd: Double?, val seenAt: Double?,
)

data class SystemInfo(
    val tierCounts: Map<String, List<Int?>>, val skillsLive: Int?, val skillsArchived: Int?,
    val archivedOn: String?, val tiersSnapshot: String?,
)

data class Alert(val level: String, val text: String)

data class Spend(
    val todayUsd: Double?, val lastHourUsd: Double?, val weekUsd: Double?,
    val todayByModel: Map<String, Double?>, val source: String?,
)

data class Snapshot(
    val v: Int?, val generatedAt: Double?, val sourceAgeS: Double?,
    val activeAccount: String?, val switchedAt: Double?,
    val pool: Pool?, val accounts: List<Account>, val sessions: List<Session>,
    val system: SystemInfo?, val alerts: List<Alert>, val spend: Spend?,
) {
    companion object {
        fun parse(text: String): Snapshot = parse(JSONObject(text))

        fun parse(o: JSONObject): Snapshot = Snapshot(
            v = o.i("v"),
            generatedAt = o.d("generated_at"),
            sourceAgeS = o.d("source_age_s"),
            activeAccount = o.s("active_account"),
            switchedAt = o.d("switched_at"),
            pool = o.obj("pool")?.let {
                Pool(it.i("accounts"), it.i("capped"), it.d("left_pct"), it.d("burn_pct_per_h"), it.d("runway_h"), it.d("next_reset_at"))
            },
            accounts = o.arr("accounts").objects().map { a ->
                val burn = a.obj("burn_pct_per_h")
                Account(
                    label = a.s("label") ?: "—", account = a.s("account"), active = a.b("active") == true,
                    weeklyPct = a.d("weekly_pct"), weeklyResetsAt = a.d("weekly_resets_at"),
                    fiveHourPct = a.d("five_hour_pct"), cappedUntil = a.d("capped_until"),
                    burn1h = burn?.d("1h"), burn3h = burn?.d("3h"),
                    fullInH = a.d("full_in_h"), fullBeforeReset = a.b("full_before_reset"),
                    history = history(a.arr("history")), fiveHourCoverage = a.d("five_hour_coverage"),
                )
            },
            sessions = o.arr("sessions").objects().map { s ->
                Session(s.s("id"), s.s("name"), s.s("model"), s.s("effort"), s.d("ctx_pct"), s.d("cost_usd"), s.d("seen_at"))
            },
            system = o.obj("system")?.let { s ->
                val tc = LinkedHashMap<String, List<Int?>>()
                s.obj("tier_counts")?.let { t ->
                    for (k in t.keys()) {
                        val a = t.optJSONArray(k) ?: continue
                        tc[k] = (0 until a.length()).map { i -> num(a.opt(i))?.toInt() }
                    }
                }
                SystemInfo(tc, s.i("skills_live"), s.i("skills_archived"), s.s("archived_on"), s.s("tiers_snapshot"))
            },
            alerts = o.arr("alerts").objects().mapNotNull { a ->
                a.s("text")?.let { Alert(a.s("level") ?: "info", it) }
            },
            spend = o.obj("spend")?.let { s ->
                val m = LinkedHashMap<String, Double?>()
                s.obj("today_by_model")?.let { t -> for (k in t.keys()) m[k] = t.d(k) }
                Spend(s.d("today_usd"), s.d("last_hour_usd"), s.d("week_usd"), m, s.s("source"))
            },
        )

        private fun history(a: JSONArray?): List<Pair<Long, Double>> {
            if (a == null) return emptyList()
            val out = ArrayList<Pair<Long, Double>>(a.length())
            for (i in 0 until a.length()) {
                val p = a.optJSONArray(i) ?: continue
                val t = num(p.opt(0)) ?: continue
                val v = num(p.opt(1)) ?: continue   // an unknown point is skipped, never drawn as 0
                out += t.toLong() to v
            }
            return out
        }
    }
}

internal fun num(v: Any?): Double? = when (v) {
    is Number -> v.toDouble()
    is String -> v.toDoubleOrNull()
    else -> null
}?.takeIf { !it.isNaN() && !it.isInfinite() }

internal fun JSONObject.d(k: String): Double? = if (!has(k) || isNull(k)) null else num(opt(k))
internal fun JSONObject.i(k: String): Int? = d(k)?.toInt()
internal fun JSONObject.s(k: String): String? = if (!has(k) || isNull(k)) null else opt(k)?.toString()
internal fun JSONObject.b(k: String): Boolean? = if (!has(k) || isNull(k)) null else opt(k) as? Boolean
internal fun JSONObject.obj(k: String): JSONObject? = if (!has(k) || isNull(k)) null else optJSONObject(k)
internal fun JSONObject.arr(k: String): JSONArray? = if (!has(k) || isNull(k)) null else optJSONArray(k)
internal fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

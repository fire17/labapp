package com.fire17.labapp

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/** Display formatting. Every function maps null to "—" (CONTRACT.md: null means unknown, never 0). */
object Fmt {
    const val DASH = "—"
    private val US = Locale.US

    fun num(d: Double): String {
        val r = Math.round(d * 10) / 10.0
        return if (r % 1.0 == 0.0) r.toLong().toString() else String.format(US, "%.1f", r)
    }

    fun pct(d: Double?) = d?.let { num(it) + "%" } ?: DASH
    fun burn(d: Double?) = d?.let { (if (it > 0) "+" else "") + num(it) + "%/ש׳" } ?: DASH

    fun hours(h: Double?): String = when {
        h == null -> DASH
        h < 1 -> "${(h * 60).roundToInt()} דק׳"
        h < 48 -> num(h) + " ש׳"
        else -> num(h / 24) + " ימים"
    }

    fun usd(d: Double?) = d?.let { if (it >= 100) String.format(US, "\$%,.0f", it) else String.format(US, "\$%.2f", it) } ?: DASH

    fun whenAt(epochS: Double?, tz: TimeZone = TimeZone.getDefault()): String = epochS?.let {
        SimpleDateFormat("dd.MM HH:mm", US).apply { timeZone = tz }.format(Date((it * 1000).toLong()))
    } ?: DASH

    fun dayAt(epochS: Long, tz: TimeZone = TimeZone.getDefault()): String =
        SimpleDateFormat("dd.MM", US).apply { timeZone = tz }.format(Date(epochS * 1000))

    fun ago(sec: Long?): String = when {
        sec == null -> DASH
        sec < 60 -> "לפני ${maxOf(sec, 0)} שנ׳"
        sec < 3600 -> "לפני ${sec / 60} דק׳"
        sec < 48 * 3600 -> "לפני ${sec / 3600} ש׳"
        else -> "לפני ${sec / 86400} ימים"
    }

    enum class Age { FRESH, AMBER, RED, UNKNOWN }

    /** CONTRACT.md: amber after 15 min, red after 30 min. */
    fun ageLevel(sec: Long?): Age = when {
        sec == null -> Age.UNKNOWN
        sec >= 30 * 60 -> Age.RED
        sec >= 15 * 60 -> Age.AMBER
        else -> Age.FRESH
    }

    fun ageSec(generatedAt: Double?, nowMs: Long): Long? = generatedAt?.let { (nowMs / 1000.0 - it).toLong() }
}

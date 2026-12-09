package com.fire17.labapp

/**
 * CONTRACT.md "Phone notifications (v1)", as a pure function so it is unit-tested:
 * notify when pool.runway_h drops below 6, and when a new alerts[] entry with level "bad" appears.
 * Once per state change, no repeats: runway re-arms only after it is seen at or above 6 again;
 * a bad alert re-notifies only after it disappeared and came back. An unknown (null) runway changes nothing.
 */
object NotifyRules {
    const val RUNWAY_LOW_H = 6.0

    data class State(val runwayLow: Boolean = false, val badSeen: Set<String> = emptySet())

    sealed class Event {
        data class RunwayLow(val hours: Double) : Event()
        data class Bad(val text: String) : Event()
    }

    fun decide(prev: State, s: Snapshot): Pair<List<Event>, State> {
        val events = ArrayList<Event>()
        val runway = s.pool?.runwayH
        val low = if (runway == null) prev.runwayLow else runway < RUNWAY_LOW_H
        if (runway != null && low && !prev.runwayLow) events += Event.RunwayLow(runway)
        val bad = s.alerts.filter { it.level == "bad" }.map { it.text }.toSet()
        (bad - prev.badSeen).forEach { events += Event.Bad(it) }
        return events to State(low, bad)
    }
}

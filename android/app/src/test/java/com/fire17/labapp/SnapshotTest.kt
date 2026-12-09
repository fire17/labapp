package com.fire17.labapp

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.TimeZone

/** Parsing is tested against the SYNTHETIC fixture src/test/resources/sample-snapshot.json (same shape as the feeder output, invented values). */
class SnapshotTest {
    @get:Rule val tmp = TemporaryFolder()

    private val raw: String by lazy {
        javaClass.classLoader!!.getResourceAsStream("sample-snapshot.json")!!.bufferedReader().use { it.readText() }
    }
    private val s: Snapshot by lazy { Snapshot.parse(raw) }

    @Test fun topLevel() {
        assertEquals(1, s.v)
        assertEquals(1800604800.5, s.generatedAt!!, 1e-6)
        assertEquals(120.0, s.sourceAgeS!!, 0.0)
        assertEquals("acct-b", s.activeAccount)
    }

    @Test fun pool() {
        val p = s.pool!!
        assertEquals(4, p.accounts); assertEquals(3, p.capped)
        assertEquals(78.0, p.leftPct!!, 0.0); assertEquals(4.5, p.burnPctPerH!!, 0.0)
        assertEquals(17.3, p.runwayH!!, 0.0); assertEquals(1800644800.0, p.nextResetAt!!, 0.0)
    }

    @Test fun accounts() {
        assertEquals(listOf("acct-a", "acct-b", "acct-c", "acct-d"), s.accounts.map { it.label })
        val base = s.accounts.single { it.active }
        assertEquals("acct-b", base.label)
        assertEquals(22.0, base.weeklyPct!!, 0.0)
        assertEquals(4.5, base.burn1h!!, 0.0)
        assertNull("3h burn is null in the sample and must stay null", base.burn3h)
        assertNull("5h % is null, never 0", base.fiveHourPct)
        assertNull(base.cappedUntil)
        assertEquals(17.3, base.fullInH!!, 0.0)
        assertEquals(true, base.fullBeforeReset)
        assertEquals(0.5, base.fiveHourCoverage!!, 0.0)
        assertFalse(base.capped)
        assertTrue(base.history.size > 100)
        assertEquals(1800004800L to 7.0, base.history.first())

        val a = s.accounts.first { it.label == "acct-a" }
        assertTrue(a.capped); assertNull(a.fullInH); assertEquals(0.0, a.burn1h!!, 0.0)
        val d = s.accounts.first { it.label == "acct-d" }
        assertEquals(0.0, d.fiveHourPct!!, 0.0)       // a real 0 stays 0
        assertEquals(1801004800.25, d.weeklyResetsAt!!, 1e-6)
        assertEquals(3, s.accounts.count { it.capped })
    }

    @Test fun sessions() {
        assertEquals(10, s.sessions.size)
        val top = s.sessions.maxByOrNull { it.costUsd ?: -1.0 }!!
        assertEquals("demo-1", top.name); assertEquals("Model A", top.model); assertEquals("high", top.effort)
        assertEquals(31.0, top.ctxPct!!, 0.0); assertEquals(412.5, top.costUsd!!, 1e-9)
        assertEquals("", s.sessions[6].name)
    }

    @Test fun systemAlertsSpend() {
        val sys = s.system!!
        assertEquals(5, sys.tierCounts.size)
        assertEquals(listOf(10, 8, 5, 40, 1), sys.tierCounts["skill"])
        assertEquals(42, sys.skillsLive); assertEquals(58, sys.skillsArchived); assertEquals("2000-01-02", sys.archivedOn)
        assertEquals(2, s.alerts.size)
        assertEquals("warn", s.alerts[0].level); assertEquals("3 מתוך 4 חשבונות מלאים לשבוע", s.alerts[0].text)
        assertEquals(1.25, s.spend!!.todayUsd!!, 0.0)
        assertEquals(1.25, s.spend!!.todayByModel["model-a"]!!, 0.0)
    }

    @Test fun nullsAndMissingStayNull() {
        val m = Snapshot.parse("""{"v":1,"pool":{"runway_h":null},"accounts":[{"label":"x","weekly_pct":null,"history":[[1,null],[2,5]]}]}""")
        assertNull(m.generatedAt); assertNull(m.pool!!.runwayH); assertNull(m.pool!!.accounts)
        assertNull(m.accounts[0].weeklyPct); assertNull(m.accounts[0].burn1h)
        assertEquals(listOf(2L to 5.0), m.accounts[0].history)
        assertTrue(m.sessions.isEmpty()); assertNull(m.system); assertNull(m.spend)
        assertEquals("—", Fmt.pct(null)); assertEquals("—", Fmt.hours(null)); assertEquals("—", Fmt.usd(null))
        assertEquals("—", Fmt.burn(null)); assertEquals("—", Fmt.whenAt(null)); assertEquals("—", Fmt.ago(null))
        assertEquals("0%", Fmt.pct(0.0))
    }

    @Test fun formatting() {
        assertEquals("+4.5%/ש׳", Fmt.burn(4.5))
        assertEquals("17.3 ש׳", Fmt.hours(17.3))
        assertEquals("2.1 ימים", Fmt.hours(51.0))
        assertEquals("$1,288", Fmt.usd(1288.25)); assertEquals("$5.19", Fmt.usd(5.19))
        assertEquals("22.01 21:06", Fmt.whenAt(1800644800.0, TimeZone.getTimeZone("Asia/Jerusalem")))
    }

    @Test fun dataAgeThresholds() {
        assertEquals(Fmt.Age.FRESH, Fmt.ageLevel(14 * 60 + 59))
        assertEquals(Fmt.Age.AMBER, Fmt.ageLevel(15 * 60))
        assertEquals(Fmt.Age.RED, Fmt.ageLevel(30 * 60))
        assertEquals(Fmt.Age.UNKNOWN, Fmt.ageLevel(null))
        assertEquals(40L, Fmt.ageSec(1000.0, 1_040_000))
        assertNull(Fmt.ageSec(null, 1_040_000))
    }

    @Test fun storeSeqStaleAndRing() {
        val st = SnapshotStore(tmp.newFolder("snaps"))
        assertNull(st.haveSeq())
        assertEquals(SnapshotStore.Result.Ok(5), st.accept(5, raw))
        assertEquals(SnapshotStore.Result.Stale(5), st.accept(5, raw))
        assertEquals(SnapshotStore.Result.Stale(5), st.accept(4, raw))
        val latest = st.latest()!!
        assertEquals(5L, latest.seq)
        assertEquals("acct-b", Snapshot.parse(latest.data).activeAccount)
        // a fresh store over the same dir reads the durable seq back
        assertEquals(5L, SnapshotStore(tmp.root.resolve("snaps")).haveSeq())
    }

    @Test fun ringKeepsLast500() {
        val st = SnapshotStore(tmp.newFolder("ring"))
        for (i in 1L..510L) st.accept(i, """{"v":1,"generated_at":$i}""")
        assertEquals(500, st.ringCount())
        val r = st.ring()
        assertEquals(11L, r.first().seq); assertEquals(510L, r.last().seq)
        assertEquals(510L, st.latest()!!.seq)
    }

    @Test fun frameCodec() {
        val json = """{"cmd":"ping"}"""
        val req = Frames.request(json)
        assertEquals(json.toByteArray().size, Frames.length(req.copyOfRange(0, 4)))
        val rep = Frames.reply("""{"ok":true}""")
        assertEquals(12, Frames.length(rep.copyOfRange(0, 4)))
        assertEquals(0.toByte(), rep[4])
        assertEquals("""{"ok":true}""", String(rep, 5, rep.size - 5))
        assertArrayEquals(byteArrayOf(0, 0x0f, 0x42, 0x40), Frames.header(1_000_000))
        assertEquals(1_000_000, Frames.length(Frames.header(1_000_000)))
        assertEquals(0x01020304, Frames.length(byteArrayOf(1, 2, 3, 4)))
        assertEquals(200, Frames.length(byteArrayOf(0, 0, 0, 200.toByte())))   // unsigned byte handling
    }

    private fun withRunway(r: Double?, vararg bad: String): Snapshot {
        val o = JSONObject().put("v", 1).put("pool", JSONObject().put("runway_h", r ?: JSONObject.NULL))
        val a = org.json.JSONArray(); bad.forEach { a.put(JSONObject().put("level", "bad").put("text", it)) }
        a.put(JSONObject().put("level", "warn").put("text", "just a warning"))
        return Snapshot.parse(o.put("alerts", a))
    }

    @Test fun notifyOncePerStateChange() {
        var st = NotifyRules.State()
        var (ev, n) = NotifyRules.decide(st, withRunway(12.4)); assertTrue(ev.isEmpty()); st = n
        NotifyRules.decide(st, withRunway(5.5)).let { assertEquals(listOf(NotifyRules.Event.RunwayLow(5.5)), it.first); st = it.second }
        NotifyRules.decide(st, withRunway(4.0)).let { assertTrue("no repeat while still low", it.first.isEmpty()); st = it.second }
        NotifyRules.decide(st, withRunway(null)).let { assertTrue("unknown changes nothing", it.first.isEmpty()); assertTrue(it.second.runwayLow); st = it.second }
        NotifyRules.decide(st, withRunway(8.0)).let { assertTrue(it.first.isEmpty()); st = it.second }
        NotifyRules.decide(st, withRunway(3.0)).let { assertEquals(1, it.first.size); st = it.second }

        NotifyRules.decide(st, withRunway(3.0, "feeder offline")).let { assertEquals(listOf(NotifyRules.Event.Bad("feeder offline")), it.first); st = it.second }
        NotifyRules.decide(st, withRunway(3.0, "feeder offline")).let { assertTrue(it.first.isEmpty()); st = it.second }
        NotifyRules.decide(st, withRunway(3.0, "feeder offline", "all capped")).let { assertEquals(listOf(NotifyRules.Event.Bad("all capped")), it.first); st = it.second }
        NotifyRules.decide(st, withRunway(3.0)).let { assertTrue(it.first.isEmpty()); st = it.second }
        NotifyRules.decide(st, withRunway(3.0, "feeder offline")).let { assertEquals(1, it.first.size) }
        // the fixture: runway 17.3 h and only `warn` alerts -> nothing
        assertTrue(NotifyRules.decide(NotifyRules.State(), s).first.isEmpty())
    }
}

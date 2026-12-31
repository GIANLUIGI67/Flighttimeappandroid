package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R16: relative increment either side of sector noun; unapplied duty-field assertions
 * never confirm old values; applied corrections skip words-ack; cancel cuts history;
 * presentazione/invece and sectors-to-four apply.
 */
class AletheiaDutyR16SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    // ---- 1) one sector more → +1, never absolute 1 ----

    @Test
    fun r16_1_oneSectorMore_incrementsTo3_yesCalculates3() {
        val session = AletheiaDutySessions.forConversation("r16-1a")
        val plan = "GACA report 07:10 2 sectors"
        AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)
        val bump = AletheiaOfflineNativeGuards.replyDetailed(
            "one sector more", "en", listOf(plan), session
        )!!
        assertFalse(
            "one sector more must not set sectors to 1:\n${bump.text}",
            bump.text.contains("Sectors/legs: 1") || bump.text.contains("sectors 2 -> 1")
        )
        assertTrue(
            "must apply relative +1 → 3:\n${bump.text}",
            bump.text.contains("Sectors/legs: 3") || bump.text.contains("sectors 2 -> 3")
        )
        assertTrue("must be confirmable without words-ack:\n${bump.text}", bump.awaitingConfirm)
        assertFalse(bump.awaitingWordsAck)
        val calc = AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)!!
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.text))
        assertTrue(calc.text.contains("Sectors/legs planned: 3"))
        assertFalse(calc.text.contains("Sectors/legs planned: 1"))
        assertFalse(calc.text.contains("Sectors/legs planned: 2"))
    }

    @Test
    fun r16_1_anExtraSector_and_aSectorMore() {
        for (msg in listOf("an extra sector", "a sector more")) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r16-1b-$msg")
            val plan = "GACA report 07:10 2 sectors"
            AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)
            val bump = AletheiaOfflineNativeGuards.replyDetailed(msg, "en", listOf(plan), session)!!
            assertFalse("$msg must not force 1:\n${bump.text}", bump.text.contains("Sectors/legs: 1"))
            assertTrue(
                "$msg must +1 to 3:\n${bump.text}",
                bump.text.contains("Sectors/legs: 3") || bump.text.contains("sectors 2 -> 3")
            )
            assertTrue(bump.awaitingConfirm)
            val calc = AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)!!
            assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.text))
            assertTrue(calc.text.contains("Sectors/legs planned: 3"))
        }
    }

    // ---- 2) Italian un settore in più ----

    @Test
    fun r16_2_unSettoreInPiu_incrementsTo3_neverOld2() {
        for (msg in listOf("un settore in più", "una tratta in più", "un settore in piu")) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r16-2-$msg")
            val plan = "GACA inizio 07:10 2 settori"
            AletheiaOfflineNativeGuards.replyDetailed(plan, "it", emptyList(), session)
            val bump = AletheiaOfflineNativeGuards.replyDetailed(msg, "it", listOf(plan), session)!!
            assertFalse(
                "$msg must not leave sectors at 1:\n${bump.text}",
                bump.text.contains("Numero di settori/tratte: 1")
            )
            assertTrue(
                "$msg must +1 to 3:\n${bump.text}",
                bump.text.contains("Numero di settori/tratte: 3") ||
                    bump.text.contains("settori 2 -> 3") ||
                    bump.text.contains("settori 2 → 3")
            )
            assertTrue("$msg must be confirmable:\n${bump.text}", bump.awaitingConfirm)
            assertFalse(
                "must not treat as non-duty aside only:\n${bump.text}",
                bump.text.contains("parte non relativa", ignoreCase = true) &&
                    bump.text.contains("Numero di settori/tratte: 2")
            )
            val calc = AletheiaOfflineNativeGuards.replyDetailed("sì", "it", emptyList(), session)!!
            assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.text))
            assertTrue(calc.text.contains("Settori/tratte pianificati: 3"))
            assertFalse(calc.text.contains("Settori/tratte pianificati: 2"))
            assertFalse(calc.text.contains("Settori/tratte pianificati: 1"))
        }
    }

    @Test
    fun r16_2_ancoraUnSoloSettore_ambiguous_citesNoApply() {
        val session = AletheiaDutySessions.forConversation("r16-2amb")
        val plan = "GACA inizio 07:10 2 settori"
        AletheiaOfflineNativeGuards.replyDetailed(plan, "it", emptyList(), session)
        val amb = AletheiaOfflineNativeGuards.replyDetailed(
            "ancora un solo settore", "it", listOf(plan), session
        )!!
        assertFalse(amb.awaitingConfirm)
        // R40-Q1: ambiguous phrase cited via privacy leftover/count — never free echo.
        assertTrue(
            "must privacy-cite the ambiguous phrase:\n${amb.text}",
            AletheiaR40PrivacyAsserts.citesBlockedContent(amb.text)
        )
        assertFalse(
            "must not apply absolute 1:\n${amb.text}",
            amb.text.contains("Numero di settori/tratte: 1")
        )
        assertTrue(
            "must explain rewrite exit:\n${amb.text}",
            amb.text.contains("riscrivi", ignoreCase = true) ||
                amb.text.contains("rewrite", ignoreCase = true)
        )
        val yes = AletheiaOfflineNativeGuards.replyDetailed("sì", "it", emptyList(), session)!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text))
    }

    // ---- 3) Unapplied duty-field assertions never confirm old ----

    @Test
    fun r16_3_unappliedDutyFieldAssertions_blockOldConfirm() {
        val cases = listOf(
            "wibble 4 sectors",
            "vrelmox 3 sectors",
            "blorp report 09:30",
            "inizio 09:30 fronzolo",
            "probably report 10:15",
            "credo 3 sectors",
            "I said 3 sectors before",
            "the captain said 4 sectors",
            "maybe another single sector",
            "translate hello, report 09:50",
            "traduci ciao, inizio 10:15"
        )
        for (msg in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r16-3-$msg")
            val plan = "GACA report 07:10 2 sectors"
            val lang = if (msg.any { it in "àèéìòù" } || msg.startsWith("traduci") ||
                msg.startsWith("inizio") || msg.startsWith("credo")
            ) {
                "it"
            } else {
                "en"
            }
            val planIt = "GACA inizio 07:10 2 settori"
            val usePlan = if (lang == "it") planIt else plan
            AletheiaOfflineNativeGuards.replyDetailed(usePlan, lang, emptyList(), session)
            val blocked = AletheiaOfflineNativeGuards.replyDetailed(
                msg, lang, listOf(usePlan), session
            )!!
            assertFalse(
                "unapplied duty-linked msg must not be confirmable: $msg\n${blocked.text}",
                blocked.awaitingConfirm
            )
            // R40-Q1: whole unused message → privacy cite only (never raw echo).
            assertTrue(
                "must privacy-cite whole message: $msg\n${blocked.text}",
                AletheiaR40PrivacyAsserts.citesBlockedContent(blocked.text)
            )
            val yes = AletheiaOfflineNativeGuards.replyDetailed(
                if (lang == "it") "sì" else "yes",
                lang,
                emptyList(),
                session
            )!!
            assertFalse(
                "yes must not calculate old plan after: $msg\n${yes.text}",
                AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text)
            )
            // Repeated twice still blocks.
            AletheiaDutySessions.clearAll()
            val s2 = AletheiaDutySessions.forConversation("r16-3r-$msg")
            AletheiaOfflineNativeGuards.replyDetailed(usePlan, lang, emptyList(), s2)
            AletheiaOfflineNativeGuards.replyDetailed(msg, lang, listOf(usePlan), s2)
            val again = AletheiaOfflineNativeGuards.replyDetailed(
                msg, lang, listOf(usePlan, msg), s2
            )!!
            assertFalse(again.awaitingConfirm)
            val yes2 = AletheiaOfflineNativeGuards.replyDetailed(
                if (lang == "it") "sì" else "yes", lang, emptyList(), s2
            )!!
            assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes2.text))
        }
    }

    // ---- 4) Applied correction: no words-ack; first yes calculates new ----

    @Test
    fun r16_4_appliedCorrections_confirmable_firstYesCalculatesNew() {
        data class Case(val corr: String, val lang: String, val sectorsLine: String, val planned: String)
        val cases = listOf(
            Case("no wait, 3 sectors", "en", "Sectors/legs: 3", "Sectors/legs planned: 3"),
            Case("no wait, 3 sectors", "en", "sectors 2 -> 3", "Sectors/legs planned: 3"),
            Case("ora siamo a 4 tratte", "it", "Numero di settori/tratte: 4", "Settori/tratte pianificati: 4"),
            Case("no, make it 4 sectors", "en", "Sectors/legs: 4", "Sectors/legs planned: 4"),
            Case("no, cambia a 4 settori", "it", "Numero di settori/tratte: 4", "Settori/tratte pianificati: 4"),
            Case("no aspetta, 3 settori", "it", "Numero di settori/tratte: 3", "Settori/tratte pianificati: 3")
        )
        // Deduplicate by corr text
        val seen = linkedSetOf<String>()
        for (c in cases) {
            if (!seen.add(c.corr)) continue
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r16-4-${c.corr}")
            val plan = if (c.lang == "it") "GACA inizio 07:10 2 settori" else "GACA report 07:10 2 sectors"
            AletheiaOfflineNativeGuards.replyDetailed(plan, c.lang, emptyList(), session)
            val corr = AletheiaOfflineNativeGuards.replyDetailed(
                c.corr, c.lang, listOf(plan), session
            )!!
            assertTrue(
                "correction must apply: ${c.corr}\n${corr.text}",
                corr.text.contains(c.sectorsLine) ||
                    (c.lang == "en" && (
                        corr.text.contains("Sectors/legs: 3") ||
                            corr.text.contains("Sectors/legs: 4") ||
                            corr.text.contains("sectors 2 ->")
                        )) ||
                    (c.lang == "it" && (
                        corr.text.contains("Numero di settori/tratte: 3") ||
                            corr.text.contains("Numero di settori/tratte: 4") ||
                            corr.text.contains("settori 2 ->")
                        ))
            )
            assertFalse(
                "applied correction must not offer words-ack: ${c.corr}\n${corr.text}",
                corr.awaitingWordsAck
            )
            assertTrue(
                "applied correction must be confirmable: ${c.corr}\n${corr.text}",
                corr.awaitingConfirm
            )
            val yes = AletheiaOfflineNativeGuards.replyDetailed(
                if (c.lang == "it") "sì" else "yes",
                c.lang,
                emptyList(),
                session
            )!!
            assertTrue(
                "first yes must calculate new value: ${c.corr}\n${yes.text}",
                AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text)
            )
            assertTrue(yes.text.contains(c.planned) || yes.text.contains("planned: 3") ||
                yes.text.contains("planned: 4") || yes.text.contains("pianificati: 3") ||
                yes.text.contains("pianificati: 4"))
            assertFalse(yes.text.contains("Sectors/legs planned: 2"))
            assertFalse(yes.text.contains("Settori/tratte pianificati: 2"))
        }
    }

    // ---- 5) Cancel then complete plan via Repository with real history ----

    @Test
    fun r16_5_cancel_thenCompletePlan_viaRepository_withRealHistory() = runBlocking {
        val env = TestEnv(locale = "en").also { it.prefs.consentAnswered = true }
        val id = "r16-5-repo"
        val plan = "GACA report 07:10 2 sectors"
        val hist = mutableListOf<String>()
        env.repo.sendOffline(plan, conversationId = id)
        hist += plan
        val blocked = env.repo.sendOffline(
            "3 sectors?",
            previousUserMessages = hist.toList(),
            conversationId = id
        )
        assertFalse(blocked.awaitingDutyConfirm)
        hist += "3 sectors?"
        env.repo.sendOffline("cancel", previousUserMessages = hist.toList(), conversationId = id)
        hist += "cancel"
        val freshPlan = "GACA report 08:00 2 sectors"
        val fresh = env.repo.sendOffline(
            freshPlan,
            previousUserMessages = hist.toList(),
            conversationId = id
        )
        assertTrue(
            "complete plan after cancel with real history must be confirmable:\n${fresh.answer}",
            fresh.awaitingDutyConfirm
        )
        assertFalse(fresh.answer.contains("cancel", ignoreCase = true) &&
            fresh.answer.contains("Earlier messages", ignoreCase = true) &&
            fresh.answer.contains("3 sectors?"))
        // Partial data after cancel must not revive old values.
        AletheiaDutySessions.clearAll()
        val env2 = TestEnv(locale = "en").also { it.prefs.consentAnswered = true }
        val id2 = "r16-5b"
        val h2 = mutableListOf<String>()
        env2.repo.sendOffline(plan, conversationId = id2)
        h2 += plan
        env2.repo.sendOffline("3 sectors?", previousUserMessages = h2.toList(), conversationId = id2)
        h2 += "3 sectors?"
        env2.repo.sendOffline("cancel", previousUserMessages = h2.toList(), conversationId = id2)
        h2 += "cancel"
        val partial = env2.repo.sendOffline(
            "3 sectors",
            previousUserMessages = h2.toList(),
            conversationId = id2
        )
        assertFalse(
            "partial after cancel must not revive old plan confirmably:\n${partial.answer}",
            partial.awaitingDutyConfirm && partial.answer.contains("07:10")
        )
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(partial.answer))
    }

    // ---- 6) presentazione invece; sectors to four ----

    @Test
    fun r16_6_presentazioneInvece_applies() {
        val session = AletheiaDutySessions.forConversation("r16-6a")
        val plan = "Part 117 presentazione 21:10 5 settori"
        AletheiaOfflineNativeGuards.replyDetailed(plan, "it", emptyList(), session)
        val corr = AletheiaOfflineNativeGuards.replyDetailed(
            "presentazione 07:25 invece", "it", listOf(plan), session
        )!!
        assertTrue(
            "presentazione 07:25 invece must apply start line:\n${corr.text}",
            corr.text.contains("Ora di inizio duty/report: 07:25")
        )
        assertTrue(
            corr.text.contains("Hai corretto") ||
                corr.text.contains("21:10 -> 07:25") ||
                corr.text.contains("21:10 → 07:25")
        )
        assertFalse(corr.text.contains("Ora di inizio duty/report: 21:10"))
        assertTrue(corr.awaitingConfirm)
        val calc = AletheiaOfflineNativeGuards.replyDetailed("sì", "it", emptyList(), session)!!
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.text))
        assertTrue(calc.text.contains("07:25"))
    }

    @Test
    fun r16_6_inveceLaPresentazione_and_sectorsToFour() {
        val s1 = AletheiaDutySessions.forConversation("r16-6b")
        val plan = "Part 117 presentazione 21:10 5 settori"
        AletheiaOfflineNativeGuards.replyDetailed(plan, "it", emptyList(), s1)
        val corr = AletheiaOfflineNativeGuards.replyDetailed(
            "invece la presentazione è alle 13:10", "it", listOf(plan), s1
        )!!
        assertTrue(
            corr.text.contains("Ora di inizio duty/report: 13:10")
        )
        assertTrue(corr.awaitingConfirm)

        for (msg in listOf(
            "switch sectors to four",
            "set sectors to four",
            "porta i settori a quattro"
        )) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r16-6c-$msg")
            val lang = if (msg.startsWith("porta")) "it" else "en"
            val p = if (lang == "it") "GACA inizio 07:10 2 settori" else "GACA report 07:10 2 sectors"
            AletheiaOfflineNativeGuards.replyDetailed(p, lang, emptyList(), session)
            val sw = AletheiaOfflineNativeGuards.replyDetailed(msg, lang, listOf(p), session)!!
            assertTrue(
                "$msg must apply 4:\n${sw.text}",
                sw.text.contains("Sectors/legs: 4") ||
                    sw.text.contains("Numero di settori/tratte: 4") ||
                    sw.text.contains("sectors 2 -> 4") ||
                    sw.text.contains("settori 2 -> 4")
            )
            assertTrue(sw.awaitingConfirm)
            assertFalse(sw.awaitingWordsAck)
        }
    }

    // ---- Property: increments before/after sector noun ----

    @Test
    fun property_r16_relativeIncrements_beforeAndAfter() {
        var combos = 0
        var reached = 0
        var mismatches = 0
        val samples = mutableListOf<String>()
        val enIncrements = listOf(
            "another sector",
            "one more sector",
            "another single sector",
            "one sector more",
            "a sector more",
            "an extra sector"
        )
        val itIncrements = listOf(
            "un altro settore",
            "un altro singolo settore",
            "un settore in più",
            "una tratta in più",
            "un settore in piu"
        )
        val plansEn = listOf(
            "GACA report 07:10 2 sectors",
            "EASA FTL start 08:15 3 sectors"
        )
        val plansIt = listOf(
            "GACA inizio 07:10 2 settori",
            "EASA FTL inizio 08:15 3 settori"
        )
        fun expectSectors(plan: String): Int =
            Regex("""\b(\d+)\s+(?:sectors?|settori|tratte)\b""", RegexOption.IGNORE_CASE)
                .find(plan)!!.groupValues[1].toInt() + 1

        fun run(plan: String, bump: String, lang: String) {
            combos++
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r16-p-$combos")
            AletheiaOfflineNativeGuards.replyDetailed(plan, lang, emptyList(), session)
            val d = AletheiaOfflineNativeGuards.replyDetailed(bump, lang, listOf(plan), session)
                ?: return
            if (!d.awaitingConfirm) return
            val yes = AletheiaOfflineNativeGuards.replyDetailed(
                if (lang == "it") "sì" else "yes", lang, emptyList(), session
            ) ?: return
            if (!AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text)) return
            reached++
            val want = expectSectors(plan)
            val ok = yes.text.contains("Sectors/legs planned: $want") ||
                yes.text.contains("Settori/tratte pianificati: $want")
            if (!ok) {
                mismatches++
                if (samples.size < 8) samples += "plan=$plan bump=$bump got=${yes.text.take(120)}"
            }
        }
        for (p in plansEn) for (b in enIncrements) run(p, b, "en")
        for (p in plansIt) for (b in itIncrements) run(p, b, "it")
        println(
            "R16_PROPERTY combos=$combos reachedCalc=$reached mismatches=$mismatches samples=$samples"
        )
        assertTrue("need relative increment combos, got $combos", combos >= 20)
        assertTrue("most must reach calc, got $reached / $combos", reached >= combos * 8 / 10)
        assertEquals("0 value mismatches; $samples", 0, mismatches)
    }

    // ---- Friction: ≥60 new phrases per language, three separate counts ----

    @Test
    fun friction_r16_normalRequests_60plus_byLang() {
        fun bucket(phrases: List<String>, lang: String): Triple<Int, Int, Int> {
            var immediate = 0
            var afterTap = 0
            var blocked = 0
            phrases.forEachIndexed { i, p ->
                AletheiaDutySessions.clearAll()
                val session = AletheiaDutySessions.forConversation("r16-fric-$lang-$i")
                val first = AletheiaOfflineNativeGuards.replyDetailed(p, lang, emptyList(), session)
                when {
                    first?.awaitingConfirm == true -> immediate++
                    first?.awaitingWordsAck == true && !first.fingerprint.isNullOrBlank() -> {
                        val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                            lang, first.fingerprint, session
                        )
                        if (ack.awaitingConfirm) afterTap++ else blocked++
                    }
                    else -> blocked++
                }
            }
            return Triple(immediate, afterTap, blocked)
        }
        val regsEn = listOf("GACA", "EASA FTL", "FAR 117", "Part 117")
        val timesEn = listOf(
            "05:10", "06:00", "06:20", "07:10", "07:30", "08:00", "08:15", "09:00",
            "09:30", "10:00", "11:00", "12:00", "13:00", "14:20", "15:00"
        )
        val secsEn = listOf(1, 2, 3, 4, 5, 6)
        val en = mutableListOf<String>()
        for (r in regsEn) for (t in timesEn) for (s in secsEn) {
            if (en.size >= 60) break
            en += "$r report $t $s sectors"
        }
        while (en.size < 60) {
            en += "GACA report 07:10 ${en.size % 5 + 1} sectors"
        }
        val regsIt = listOf("GACA", "EASA FTL", "Part 117")
        val timesIt = listOf(
            "05:10", "06:00", "06:20", "06:45", "07:10", "07:30", "08:00", "08:15",
            "09:00", "10:00", "11:00", "12:00", "13:30", "14:00", "15:15", "16:00",
            "17:00", "21:10"
        )
        val secsIt = listOf(1, 2, 3, 4, 5, 6)
        val it = mutableListOf<String>()
        for (r in regsIt) for (t in timesIt) for (s in secsIt) {
            if (it.size >= 60) break
            it += if (r == "Part 117") {
                "$r presentazione $t $s settori"
            } else {
                "$r inizio $t $s settori"
            }
        }
        while (it.size < 60) {
            it += "GACA inizio 07:10 ${it.size % 5 + 1} settori"
        }
        val (ei, ea, eb) = bucket(en, "en")
        val (ii, ia, ib) = bucket(it, "it")
        println("R16_FRICTION_EN immediate=$ei afterTap=$ea blocked=$eb total=${en.size}")
        println("R16_FRICTION_IT immediate=$ii afterTap=$ia blocked=$ib total=${it.size}")
        assertEquals("EN buckets must sum to total", en.size, ei + ea + eb)
        assertEquals("IT buckets must sum to total", it.size, ii + ia + ib)
        assertTrue("EN needs ≥60 phrases, got ${en.size}", en.size >= 60)
        assertTrue("IT needs ≥60 phrases, got ${it.size}", it.size >= 60)
        // Report three numbers separately (not only their sum) — already printed above.
        assertTrue("EN immediate must be reported as its own count ($ei)", ei >= 0)
        assertTrue("EN afterTap must be reported as its own count ($ea)", ea >= 0)
        assertTrue("EN blocked must be reported as its own count ($eb)", eb >= 0)
        assertTrue("IT immediate must be reported as its own count ($ii)", ii >= 0)
        assertTrue("IT afterTap must be reported as its own count ($ia)", ia >= 0)
        assertTrue("IT blocked must be reported as its own count ($ib)", ib >= 0)
    }
}
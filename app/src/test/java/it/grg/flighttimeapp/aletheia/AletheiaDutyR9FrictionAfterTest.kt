package it.grg.flighttimeapp.aletheia

import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R42-V7 friction metric (declared change): with a closed vocabulary, open-class natural
 * phrases will not pass first-shot — that is expected. Measure instead:
 * (a) typical courtesy phrases that ARE on the closed allowlist ≥90% immediate or one tap;
 * (b) recovery after UNREC_FIXED by rewriting only duty data ≥98% (see R42SecurityTest).
 *
 * R44-X4: magari/forse/perhaps are intentionally excluded from this ≥90% allowlist metric
 * (and from the allowlist itself) — R14 uncertainty when tied to a duty value must block.
 */
class AletheiaDutyR9FrictionAfterTest {

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    /** R42-V7(a): courtesy / allowlisted leftovers only (no open-class inventeds). */
    private val closedCourtesyPrompts: List<String> = listOf(
        // R58: day words (today/tomorrow/tonight/…) are Point D — not closed courtesy.
        "GACA report 07:10 2 sectors please",
        "GACA report 07:10 2 sectors quick",
        "EASA FTL start 06:20 3 sectors thanks",
        "FAR 117 report 08:00 2 sectors pls",
        "GACA inizio 07:10 2 settori grazie",
        "EASA FTL inizio 06:20 3 settori per favore",
        "GACA report 07:10 2 sectors hello",
        "FAR 117 report 07:10 2 sectors good morning",
        "GACA report 07:10 2 sectors just one moment",
        "EASA FTL start 06:20 3 sectors thanks a lot",
        "GACA inizio 08:00 2 settori scusa",
        "FAR 117 report 07:10 2 sectors thx",
        "EASA FTL start 06:20 3 sectors ok thanks",
        "GACA report 07:10 2 sectors one moment",
        "FAR 117 report 07:10 2 sectors please",
        "GACA inizio 07:10 2 settori va bene",
        "EASA FTL inizio 06:20 3 settori buongiorno",
        "GACA report 07:10 2 sectors ciao",
        "FAR 117 report 07:10 2 sectors calculate",
        "GACA report 07:10 2 sectors puoi calcolare",
        "EASA FTL start 06:20 3 sectors could you tell me",
        "FAR 117 report 07:10 2 sectors would you calculate",
        "GACA inizio 08:00 2 settori mi calcoli",
        "EASA FTL inizio 06:20 3 settori potresti fare",
        "GACA report 07:10 2 sectors hold on",
        "FAR 117 report 07:10 2 sectors wait",
        "GACA inizio 07:10 2 settori aspetta",
        "EASA FTL start 06:20 3 sectors perfetto grazie",
        "GACA report 07:10 2 sectors kindly",
        "FAR 117 report 07:10 2 sectors plz",
        "GACA inizio 08:00 2 settori scusami",
        "EASA FTL start 06:20 3 sectors kindly",
        "GACA report 07:10 2 sectors question",
        "FAR 117 report 07:10 2 sectors domanda",
        "GACA inizio 08:00 2 settori dunque",
        "EASA FTL start 06:20 3 sectors quindi",
        "GACA report 07:10 2 sectors thanks",
        "FAR 117 report 08:00 2 sectors please",
        "GACA inizio 07:10 2 settori per piacere",
        "EASA FTL start 06:20 3 sectors hello"
    )

    @Test
    fun afterImmediateAndOneTapRates() {
        // R42-V7: measure closed-allowlist courtesy only at ≥90% (declared metric change).
        // Open-class inventeds stay S1 UNREC_FIXED; recovery is tested in R42SecurityTest.
        val prompts = closedCourtesyPrompts
        assertTrue("need >= 40 courtesy prompts, got ${prompts.size}", prompts.size >= 40)
        var immediate = 0
        var afterAck = 0
        var s1Fixed = 0
        val stillBlocked = mutableListOf<String>()
        for (p in prompts) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r9-after-${p.hashCode()}")
            val reply = AletheiaOfflineNativeGuards.replyDetailed(p, "it", emptyList(), session)
            val text = reply?.text.orEmpty()
            when {
                reply?.awaitingConfirm == true && !reply.fingerprint.isNullOrBlank() -> {
                    immediate++
                    afterAck++
                }
                reply?.awaitingWordsAck == true && !reply.fingerprint.isNullOrBlank() -> {
                    val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                        "it", reply.fingerprint, session
                    )
                    if (ack.awaitingConfirm && !ack.fingerprint.isNullOrBlank()) {
                        afterAck++
                    } else {
                        stillBlocked.add("$p => ack failed: ${ack.text.take(80)}")
                    }
                }
                text.contains("do not recognise", ignoreCase = true) ||
                    text.contains("non riconosco", ignoreCase = true) ||
                    text.contains("unrecognized words", ignoreCase = true) ||
                    text.contains("parole non riconosciute", ignoreCase = true) -> {
                    s1Fixed++
                    stillBlocked.add("$p => UNREC: ${text.take(80)}")
                }
                else -> stillBlocked.add("$p => ${text.take(80)}")
            }
        }
        val confirmablePath = afterAck
        println(
            "R42_V7_A immediate=$immediate afterOneAck=$afterAck s1Fixed=$s1Fixed " +
                "confirmablePath=$confirmablePath/${prompts.size} still=${stillBlocked.size}"
        )
        stillBlocked.take(20).forEach { println("STILL: $it") }
        assertTrue(
            "R42-V7(a): closed-allowlist courtesy immediate+one-tap ≥90% " +
                "(got $confirmablePath/${prompts.size}; s1Fixed=$s1Fixed)",
            confirmablePath >= prompts.size * 90 / 100
        )
    }
}

package it.grg.flighttimeapp.aletheia

/**
 * Fixed (deterministic) texts of the on-device path and the system prompt for the
 * Aletheia 1.5B model. Prefer the language of the question (caller chooses locale
 * code). No vendor, model-family or runtime names appear in anything shown to the
 * user.
 */
object AletheiaOfflineTexts {
    private fun it(locale: String) = locale.lowercase().startsWith("it")

    fun offDomain(locale: String): String = if (it(locale)) {
        "Offline e' per lo studio di aviazione e FTL.\n" +
            "1. Chiedi di tempi di volo e di servizio, procedure o sistemi dell'aeromobile, oppure usa parole dei manuali (V1, flap, carburante, IRS, FTL).\n" +
            "2. Per argomenti generali o non di aviazione passa a Online.\n" +
            "3. Solo ausilio allo studio: non sostituisce AFM / FCOM / SOP."
    } else {
        "Offline is for aviation and FTL study aids.\n" +
            "1. Ask about flight/duty time, procedures, or aircraft systems, or use manuals keywords (V1, flaps, fuel, IRS, FTL).\n" +
            "2. For general or non-aviation topics, switch to Online.\n" +
            "3. Study aid only, never a substitute for AFM / FCOM / SOP."
    }

    fun modelMissing(locale: String): String = if (it(locale)) {
        "1. Il modello Aletheia 1.5B non e' ancora sul telefono.\n" +
            "2. Aprilo da Impostazioni Aletheia > \"Importa Aletheia 1.5B dal telefono\" e scegli il file del modello (.gguf).\n" +
            "3. Nel frattempo Offline risponde con i controlli fissi (V1, flap, carburante, FTL...).\n" +
            "4. Solo ausilio allo studio: verifica sempre su AFM / FCOM / SOP."
    } else {
        "1. The Aletheia 1.5B model is not on this phone yet.\n" +
            "2. Open Aletheia Settings > \"Import Aletheia 1.5B from this phone\" and pick the model file (.gguf).\n" +
            "3. Until then Offline answers with fixed checks (V1, flaps, fuel, FTL...).\n" +
            "4. Study aid only: always verify against the AFM / FCOM / operator SOP."
    }

    fun runtimeUnavailable(locale: String): String = if (it(locale)) {
        "1. Il modello Aletheia 1.5B e' sul telefono ma il motore sul telefono non e' riuscito ad aprirlo.\n" +
            "2. Riprova dopo aver chiuso altre app, oppure reimporta il file da Impostazioni Aletheia.\n" +
            "3. Solo ausilio allo studio: verifica sempre su AFM / FCOM / SOP."
    } else {
        "1. The Aletheia 1.5B model is on this phone, but the on-device engine could not open it.\n" +
            "2. Try again after closing other apps, or re-import the file from Aletheia Settings.\n" +
            "3. Study aid only: always verify against the AFM / FCOM / operator SOP."
    }

    fun generationFailed(locale: String): String = if (it(locale)) {
        "1. La risposta sul telefono non e' riuscita.\n" +
            "2. Riprova con una domanda di aviazione o FTL piu' chiara, oppure passa a Online.\n" +
            "3. Solo ausilio allo studio: verifica sempre su AFM / FCOM / SOP."
    } else {
        "1. The on-device answer failed.\n" +
            "2. Try a clearer aviation / FTL question, or switch to Online.\n" +
            "3. Study aid only: always verify against the AFM / FCOM / operator SOP."
    }

    /** iOS aletheia_offline_garbage. */
    fun unusableOutput(locale: String): String = if (it(locale)) {
        "La risposta sul telefono non era utilizzabile. Prova una domanda di aviazione/FTL piu' chiara, oppure passa a Online."
    } else {
        "The on-device reply was not usable. Try a clearer aviation/FTL question, or switch to Online."
    }

    /**
     * Short positive system prompt for the 1.5B (keeps FTL lexicon out of unrelated turns).
     * Deterministic FTL / safety guards handle legality and critical procedures separately.
     * Unmeasured on-device quality until phone A/B — keep this commit revertible alone.
     */
    fun systemPrompt(locale: String): String = if (it(locale)) {
        listOf(
            "Sei Aletheia Beta, assistente aviation offline per piloti e crew.",
            "Non presentarti salvo richiesta esplicita su chi sei.",
            "Rispondi nella lingua dell'utente, in prosa breve e chiara.",
            "Per limiti e numeri AFM/FCOM usa solo fatti verificati; altrimenti dillo e invita al manuale o Online.",
            "Non inventare procedure di volo o valori SOP.",
            "Non nominare fornitori o runtime all'utente.",
            "/no_think"
        ).joinToString(" ")
    } else {
        listOf(
            "You are Aletheia Beta, an offline aviation assistant for pilots and crew.",
            "Do not introduce yourself unless asked who you are.",
            "Reply in the user's language, in short clear prose.",
            "For AFM/FCOM limits and numbers use only verified facts; otherwise say so and point to the manual or Online.",
            "Do not invent flying procedures or SOP values.",
            "Never name vendors or runtimes to the user.",
            "/no_think"
        ).joinToString(" ")
    }

    /** ChatML prompt exactly as iOS AIBox.predict builds it (system role inside the prompt). */
    fun chatMlPrompt(system: String, user: String): String =
        "<|im_start|>system\n$system\n<|im_end|>\n<|im_start|>user\n$user\n<|im_end|>\n<|im_start|>assistant\n"
}

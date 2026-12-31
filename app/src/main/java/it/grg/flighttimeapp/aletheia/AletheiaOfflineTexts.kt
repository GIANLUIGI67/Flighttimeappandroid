package it.grg.flighttimeapp.aletheia

/**
 * Fixed (deterministic) texts of the on-device path and the system prompt for the
 * Aletheia 1.5B model. Prefer the language of the question (caller chooses locale
 * code). No vendor, model-family or runtime names appear in anything shown to the
 * user.
 */
object AletheiaOfflineTexts {
    private fun it(locale: String) = locale.lowercase().startsWith("it")

    /** Brief fixed reply when Offline has no verified card / duty / allowlisted fixed text. */
    fun needsNetwork(locale: String): String = if (it(locale)) {
        "Per questa domanda serve la rete. Passa a Online, oppure riprova con un tema coperto offline (FTL con conferma, schede manuali verificate, o un saluto)."
    } else {
        "This question needs network. Switch to Online, or ask something Offline covers (FTL with confirm, a verified manuals card, or a greeting)."
    }

    fun greeting(locale: String): String = if (it(locale)) {
        "Ciao. Sono Aletheia in modalità Offline: posso aiutarti con il calcolo FTL (riepilogo e conferma), le schede manuali già in app, e indicazioni sull'uso dell'app. Per il resto serve la rete."
    } else {
        "Hello. I am Aletheia in Offline mode: I can help with FTL calculations (summary then confirm), the manuals cards already in the app, and how to use the app. Everything else needs network."
    }

    fun thanks(locale: String): String = if (it(locale)) {
        "Prego. Se ti serve altro offline: FTL con conferma, schede manuali, o una domanda sull'uso dell'app."
    } else {
        "You're welcome. Offline I can still help with FTL (confirm flow), manuals cards, or how to use the app."
    }

    /**
     * App-use help limited to features present in the Android code
     * (chat Online/Offline, manuals keywords, FTL summary+confirm, settings import, feedback, credits).
     */
    fun appUse(locale: String): String = if (it(locale)) {
        "Offline posso: calcolare FTL/FAR 117/EASA/GACA dopo un riepilogo che confermi; mostrare schede manuali verificate (es. V1, flap, carburante, IRS); rispondere a saluti. " +
            "I totali delle ore e le impostazioni di backup sono nell'app (profilo / impostazioni), non nelle schede manuali. " +
            "In chat scegli Online o Offline. Da Impostazioni Aletheia puoi importare il modello 1.5B sul telefono (non genera testo offline finché disattivato). " +
            "Con il consenso RL puoi valutare le risposte. I crediti e il limite giornaliero valgono per Online."
    } else {
        "Offline I can: calculate FTL/FAR 117/EASA/GACA after a summary you confirm; show verified manuals cards (e.g. V1, flaps, fuel, IRS); answer greetings. " +
            "Hour totals and backup settings are in the app (profile / settings), not in manuals cards. " +
            "In chat choose Online or Offline. From Aletheia Settings you can import the 1.5B model onto the phone (it does not generate Offline text while disabled). " +
            "With RL consent you can rate answers. Credits and the daily limit apply to Online."
    }

    fun offDomain(locale: String): String = if (it(locale)) {
        "Offline è per lo studio di aviazione e FTL.\n" +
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
        "1. Il modello Aletheia 1.5B non è ancora sul telefono.\n" +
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
        "1. Il modello Aletheia 1.5B è sul telefono ma il motore sul telefono non è riuscito ad aprirlo.\n" +
            "2. Riprova dopo aver chiuso altre app, oppure reimporta il file da Impostazioni Aletheia.\n" +
            "3. Solo ausilio allo studio: verifica sempre su AFM / FCOM / SOP."
    } else {
        "1. The Aletheia 1.5B model is on this phone, but the on-device engine could not open it.\n" +
            "2. Try again after closing other apps, or re-import the file from Aletheia Settings.\n" +
            "3. Study aid only: always verify against the AFM / FCOM / operator SOP."
    }

    fun generationFailed(locale: String): String = if (it(locale)) {
        "1. La risposta sul telefono non è riuscita.\n" +
            "2. Riprova con una domanda di aviazione o FTL più chiara, oppure passa a Online.\n" +
            "3. Solo ausilio allo studio: verifica sempre su AFM / FCOM / SOP."
    } else {
        "1. The on-device answer failed.\n" +
            "2. Try a clearer aviation / FTL question, or switch to Online.\n" +
            "3. Study aid only: always verify against the AFM / FCOM / operator SOP."
    }

    /** iOS aletheia_offline_garbage. */
    fun unusableOutput(locale: String): String = if (it(locale)) {
        "La risposta sul telefono non era utilizzabile. Prova una domanda di aviazione/FTL più chiara, oppure passa a Online."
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

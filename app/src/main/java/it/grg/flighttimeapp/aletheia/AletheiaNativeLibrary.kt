package it.grg.flighttimeapp.aletheia

import android.os.Build
import android.util.Log
import java.io.File

/**
 * 20/12/2026: two builds of the same llama.cpp snapshot ship for arm64-v8a.
 * - [BASE]: armv8-a, runs on every 64-bit phone (the library used until 1.12.28).
 * - [DOTPROD]: armv8.2-a+dotprod, measured on the Samsung A07 with identical greedy answers (20/20)
 *   and 33% faster (43.35 s -> 29.07 s per answer). It would crash with an illegal instruction on a CPU
 *   without the dot-product extension, so it is loaded only when every core reports `asimddp`.
 * fp16 is deliberately NOT enabled: it changed 14/20 answers.
 * Any failure to load the dotprod library falls back to the base library.
 */
object AletheiaNativeLibrary {
    const val BASE = "aletheia_llama"
    const val DOTPROD = "aletheia_llama_dotprod"

    /** Debug builds only: `adb shell setprop debug.aletheia.llama base|fail_dotprod`. */
    const val DEBUG_OVERRIDE_PROPERTY = "debug.aletheia.llama"
    /** Name that never exists: used by the `fail_dotprod` override to exercise the fallback path. */
    const val MISSING_FOR_TEST = "aletheia_llama_dotprod_missing_for_test"

    private const val TAG = "AletheiaLlama"

    /** Library actually loaded in this process (null until [load] succeeds). */
    @Volatile var loaded: String? = null
        private set

    /** True when every `Features` line of /proc/cpuinfo lists the `asimddp` token (and at least one exists). */
    fun cpuHasDotProd(cpuinfo: String): Boolean {
        val features = cpuinfo.lineSequence()
            .filter { it.trimStart().startsWith("Features", ignoreCase = true) }
            .map { line -> line.substringAfter(':', "").trim().split(Regex("\\s+")) }
            .toList()
        return features.isNotEmpty() && features.all { "asimddp" in it }
    }

    /** Libraries to try, in order. The last entry is always [BASE]. */
    fun candidates(primaryAbi: String?, cpuinfo: String?, debugOverride: String?): List<String> {
        when (debugOverride?.trim()?.lowercase()) {
            "base" -> return listOf(BASE)
            "fail_dotprod" -> return listOf(MISSING_FOR_TEST, BASE)
        }
        val dotprodOk = primaryAbi == "arm64-v8a" && cpuinfo != null && cpuHasDotProd(cpuinfo)
        return if (dotprodOk) listOf(DOTPROD, BASE) else listOf(BASE)
    }

    /**
     * Loads the best library for this device and returns its name.
     * Throws the base library's error when nothing could be loaded (same behaviour as before).
     */
    fun load(
        loader: (String) -> Unit = { System.loadLibrary(it) },
        primaryAbi: String? = Build.SUPPORTED_ABIS.firstOrNull(),
        cpuinfo: String? = readCpuInfo(),
        debugOverride: String? = readDebugOverride()
    ): String {
        val order = candidates(primaryAbi, cpuinfo, debugOverride)
        var last: Throwable? = null
        for (name in order) {
            try {
                loader(name)
                loaded = name
                Log.i(TAG, "native library loaded: $name (abi=$primaryAbi, override=${debugOverride ?: "none"})")
                return name
            } catch (t: Throwable) {
                last = t
                Log.w(TAG, "native library $name not loaded, trying next: ${t.javaClass.simpleName}: ${t.message}")
            }
        }
        throw last ?: UnsatisfiedLinkError("no Aletheia native library")
    }

    private fun readCpuInfo(): String? = try {
        File("/proc/cpuinfo").readText()
    } catch (_: Throwable) {
        null
    }

    private fun readDebugOverride(): String? {
        if (!it.grg.flighttimeapp.BuildConfig.DEBUG) return null
        return try {
            val sp = Class.forName("android.os.SystemProperties")
            (sp.getMethod("get", String::class.java).invoke(null, DEBUG_OVERRIDE_PROPERTY) as? String)
                ?.takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            null
        }
    }
}

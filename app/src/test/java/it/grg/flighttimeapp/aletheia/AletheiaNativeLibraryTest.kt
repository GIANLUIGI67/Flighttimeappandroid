package it.grg.flighttimeapp.aletheia

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 20/12/2026: choice between the base and the dotprod llama library (no fp16). */
class AletheiaNativeLibraryTest {
    private val a07 = """
        processor	: 0
        Features	: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm lrcpc dcpop asimddp
        processor	: 7
        Features	: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm lrcpc dcpop asimddp
    """.trimIndent()
    private val a53 = """
        processor	: 0
        Features	: fp asimd evtstrm aes pmull sha1 sha2 crc32 cpuid
    """.trimIndent()
    private val mixed = a07 + "\nprocessor\t: 8\nFeatures\t: fp asimd evtstrm aes crc32 cpuid\n"

    @Test fun dotprodCpuOnArm64TriesDotprodThenBase() {
        assertEquals(listOf(AletheiaNativeLibrary.DOTPROD, AletheiaNativeLibrary.BASE),
            AletheiaNativeLibrary.candidates("arm64-v8a", a07, null))
    }
    @Test fun cpuWithoutDotprodGetsBaseOnly() {
        assertEquals(listOf(AletheiaNativeLibrary.BASE), AletheiaNativeLibrary.candidates("arm64-v8a", a53, null))
    }
    @Test fun oneCoreWithoutDotprodGetsBaseOnly() {
        assertFalse(AletheiaNativeLibrary.cpuHasDotProd(mixed))
        assertEquals(listOf(AletheiaNativeLibrary.BASE), AletheiaNativeLibrary.candidates("arm64-v8a", mixed, null))
    }
    @Test fun x86AndUnreadableCpuinfoGetBaseOnly() {
        assertEquals(listOf(AletheiaNativeLibrary.BASE), AletheiaNativeLibrary.candidates("x86_64", a07, null))
        assertEquals(listOf(AletheiaNativeLibrary.BASE), AletheiaNativeLibrary.candidates("arm64-v8a", null, null))
        assertFalse(AletheiaNativeLibrary.cpuHasDotProd(""))
    }
    @Test fun tokenMustMatchExactly() {
        assertFalse(AletheiaNativeLibrary.cpuHasDotProd("Features\t: fp asimd asimddpx"))
        assertTrue(AletheiaNativeLibrary.cpuHasDotProd("Features\t: asimddp fp"))
    }
    @Test fun debugOverrides() {
        assertEquals(listOf(AletheiaNativeLibrary.BASE), AletheiaNativeLibrary.candidates("arm64-v8a", a07, "base"))
        assertEquals(listOf(AletheiaNativeLibrary.MISSING_FOR_TEST, AletheiaNativeLibrary.BASE),
            AletheiaNativeLibrary.candidates("arm64-v8a", a07, "fail_dotprod"))
    }
    @Test fun loadFallsBackToBaseWhenDotprodFails() {
        val tried = mutableListOf<String>()
        val name = AletheiaNativeLibrary.load(
            loader = { tried += it; if (it != AletheiaNativeLibrary.BASE) throw UnsatisfiedLinkError(it) },
            primaryAbi = "arm64-v8a", cpuinfo = a07, debugOverride = null
        )
        assertEquals(AletheiaNativeLibrary.BASE, name)
        assertEquals(listOf(AletheiaNativeLibrary.DOTPROD, AletheiaNativeLibrary.BASE), tried)
        assertEquals(AletheiaNativeLibrary.BASE, AletheiaNativeLibrary.loaded)
    }
    @Test fun loadUsesDotprodWhenItLoads() {
        val name = AletheiaNativeLibrary.load(loader = { }, primaryAbi = "arm64-v8a", cpuinfo = a07, debugOverride = null)
        assertEquals(AletheiaNativeLibrary.DOTPROD, name)
    }
    @Test(expected = UnsatisfiedLinkError::class) fun loadThrowsWhenNothingLoads() {
        AletheiaNativeLibrary.load(loader = { throw UnsatisfiedLinkError(it) },
            primaryAbi = "x86_64", cpuinfo = null, debugOverride = null)
    }
}

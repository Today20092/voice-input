package org.futo.voiceinput.s1

import org.futo.voiceinput.settings.S1MiniRuntime
import org.futo.voiceinput.settings.toS1MiniRuntime
import org.junit.Assert.assertEquals
import org.junit.Test

class S1MiniRuntimeTest {
    @Test
    fun autoIsTheCpuAndAnExplicitChoiceIsKept() {
        assertEquals("cpu", "auto".toS1MiniRuntime().backend)
        assertEquals("cpu", S1MiniRuntime.Cpu.backend)
        assertEquals("opencl", "opencl".toS1MiniRuntime().backend)
    }
}

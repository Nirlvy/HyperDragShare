package com.leaf.hyperdragshare.codex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RootTouchSourceTest {
    @Test
    fun badRangesFallThroughWithoutOpeningAnIndirectTouchpad() {
        fun panel(index: Int, props: Int) =
            "N: Name=\"Touch${index}\"\nH: Handlers=event$index\nB: PROP=$props\nB: ABS=263800000000000"
        val inputs = listOf(panel(1, 1), panel(3, 0), panel(4, 2), panel(8, 2))
        val probed = mutableListOf<String>()
        val selected = RootTouchSource.findTouchDevicePath(inputs.joinToString("\r\n\r\n")) {
            probed.add(it)
            it.endsWith("event8")
        }
        assertEquals("/dev/input/event8", selected)
        assertEquals(listOf("/dev/input/event4", "/dev/input/event8"), probed)
    }

    @Test
    fun directTouchscreenOutranksATouchpadAndAPenWithoutMultitouchAxes() {
        val devices = """
            N: Name="USB Touchpad"
            H: Handlers=mouse0 event2
            B: PROP=5
            B: ABS=260800000000003

            N: Name="Pen"
            H: Handlers=event4
            B: PROP=2
            B: ABS=1000003

            N: Name="Built-in panel"
            H: Handlers=event9
            B: PROP=2
            B: ABS=263800000000000
        """.trimIndent()
        assertEquals("/dev/input/event9", RootTouchSource.findTouchDevicePath(devices))
    }

    @Test
    fun directIsAPropertyBitAndMtAxesCanSpanTwoWords() {
        val devices = """
            N: Name="Panel"
            H: Handlers=event12
            B: PROP=12
            B: ABS=2638000 0
        """.trimIndent()
        assertEquals("/dev/input/event12", RootTouchSource.findTouchDevicePath(devices))
    }

    @Test
    fun findsDirectTouchscreenEventHandler() {
        val devices = "" +
            "N: Name=\"gpio-keys\"\n" +
            "H: Handlers=event0 cpufreq\n" +
            "B: PROP=0\n" +
            "B: EV=3\n" +
            "\n" +
            "N: Name=\"Xiaomi_Touch_Input_0\"\n" +
            "H: Handlers=event7 cpufreq xiaomitouch\n" +
            "B: PROP=2\n" +
            "B: EV=b\n" +
            "B: ABS=263800000000000\n"

        assertEquals(
            "/dev/input/event7",
            RootTouchSource.findTouchDevicePath(devices),
        )
    }

    @Test
    fun returnsNullForFilteredDeviceList() {
        val devices = "" +
            "N: Name=\"gpio-keys\"\r\n" +
            "H: Handlers=event0 cpufreq\r\n" +
            "B: PROP=0\r\n" +
            "B: EV=3\r\n"

        assertNull(RootTouchSource.findTouchDevicePath(devices))
    }
}

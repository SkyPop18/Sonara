package com.ozyern.exhale.desktop.ui.shell

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class MonitorFitTest {
    @Test fun maximizedBorderStopsAtMonitorSeam() {
        val work = intArrayOf(-1920, -34, 0, 935)
        assertArrayEquals(work, Win32WindowController.fitWindow(intArrayOf(-1931, -45, 11, 946), work, 144, true))
        assertArrayEquals(external, Win32WindowController.fitWindow(intArrayOf(-8, -8, 1688, 984), external, 96, true))
    }

    private val external = intArrayOf(0, 0, 1680, 976)
    private val laptop = intArrayOf(-1920, 0, 0, 969)

    @Test fun maximizedFillsDestinationInBothDirections() {
        assertArrayEquals(laptop, Win32WindowController.fitWindow(external, laptop, 144, true))
        assertArrayEquals(external, Win32WindowController.fitWindow(laptop, external, 96, true))
    }

    @Test fun dragAboveTaskbarPreservesSize() {
        assertArrayEquals(intArrayOf(-1800, 9, -360, 969),
            Win32WindowController.fitWindow(intArrayOf(-1800, 120, -360, 1080), laptop, 144, false))
    }

    @Test fun scaledMinimumAndOversizedRestoreFitWorkArea() {
        assertArrayEquals(intArrayOf(-1920, 0, -480, 960),
            Win32WindowController.fitWindow(intArrayOf(-1920, 0, -916, 640), laptop, 144, false))
        assertArrayEquals(laptop, Win32WindowController.fitWindow(intArrayOf(-1920, 10, 60, 1300), laptop, 144, false))
    }

    @Test fun smallDisplayAndOffsetTaskbarTakePriorityOverMinimum() {
        val work = intArrayOf(40, 42, 900, 610)
        assertArrayEquals(work, Win32WindowController.fitWindow(external, work, 144, false))
    }
}

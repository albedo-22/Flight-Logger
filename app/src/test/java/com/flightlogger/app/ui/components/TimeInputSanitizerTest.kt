package com.flightlogger.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class TimeInputSanitizerTest {

    @Test
    fun sanitizeUtcClockInputRejectsNonDigitsAndFormatsHhmm() {
        assertEquals("12:34", sanitizeUtcClockInput("12a3b4"))
        assertEquals("15:3", sanitizeUtcClockInput("153"))
        assertEquals("15:34", sanitizeUtcClockInput("1534"))
        assertEquals("15:3", sanitizeUtcClockInput("15:3"))
        assertEquals("15:", sanitizeUtcClockInput("15:"))
        assertEquals("15", sanitizeUtcClockInput("15"))
        assertEquals("", sanitizeUtcClockInput(""))
        assertEquals("15:34", sanitizeUtcClockInput("15.34"))
        assertEquals("15:34", sanitizeUtcClockInput("15,34"))
        assertEquals("15:34", sanitizeUtcClockInput("15:345"))
        assertEquals("15:34", sanitizeUtcClockInput("153499"))
    }

    @Test
    fun sanitizeDurationInputSupportsDecimalAndHhmmWithoutMixing() {
        assertEquals("1.5", sanitizeDurationInput("1.5h"))
        assertEquals("", sanitizeDurationInput("abc"))
        assertEquals("1.5", sanitizeDurationInput("1,5"))
        assertEquals("1.52", sanitizeDurationInput("1.5.2"))
        assertEquals("01:30", sanitizeDurationInput("01:30.5"))
        assertEquals("01:30", sanitizeDurationInput("01:30"))
        assertEquals("12:45", sanitizeDurationInput("12:45"))
    }
}

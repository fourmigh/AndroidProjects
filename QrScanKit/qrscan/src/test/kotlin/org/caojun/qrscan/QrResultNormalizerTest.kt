package org.caojun.qrscan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrResultNormalizerTest {

    @Test
    fun trimsWhitespaceAndNewlines() {
        assertEquals("ss://abc", QrResultNormalizer.normalize("  ss://abc\n"))
    }

    @Test
    fun blankBecomesNull() {
        assertNull(QrResultNormalizer.normalize(null))
        assertNull(QrResultNormalizer.normalize(""))
        assertNull(QrResultNormalizer.normalize("   \n\t "))
    }
}

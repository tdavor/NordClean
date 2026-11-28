package com.kutija.nordclean
import com.kutija.nordclean.update.newerVersion
import org.junit.Assert.*
import org.junit.Test
class UpdateVersionTest {
    @Test fun comparesNumericParts() { assertTrue(newerVersion("1.10.0","1.2.0"));assertTrue(newerVersion("2.0.0","1.99.99"));assertFalse(newerVersion("1.2.0","1.2.0"));assertFalse(newerVersion("1.1.9","1.2.0"));assertFalse(newerVersion("1.2.0-beta","1.1.0")) }
}

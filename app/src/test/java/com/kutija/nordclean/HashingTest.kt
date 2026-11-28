package com.kutija.nordclean
import com.kutija.nordclean.data.Hashing
import org.junit.Test
import org.junit.Assert.*
class HashingTest {
    @Test fun distance() { assertEquals(0,Hashing.distance(0,0)); assertEquals(64,Hashing.distance(0,-1L)); assertEquals(3,Hashing.distance(0,7)) }
    @Test fun bandIndex() { assertEquals(255,Hashing.bandKey(255,0)); assertEquals(257,Hashing.bandKey(256,1)) }
}

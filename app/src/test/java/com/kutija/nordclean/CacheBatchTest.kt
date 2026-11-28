package com.kutija.nordclean
import com.kutija.nordclean.domain.*
import org.junit.Assert.*
import org.junit.Test

class CacheBatchTest {
    private fun app(name: String, uid: Int, cache: Long) = AppInfo(name,name,uid,0,0,cache)
    @Test fun missingStatsAreNotSavings() {
        val report = cacheReport(listOf(app("a",1,100)),emptyList(),0)
        assertNull(report.reduction)
        assertEquals(0,report.measuredGroups)
    }
    @Test fun sharedUidCountedOnlyOnce() {
        val report = cacheReport(listOf(app("a",1,100),app("b",1,100)),listOf(app("a",1,20),app("b",1,20)),1)
        assertEquals(80L,report.reduction)
        assertEquals(1,report.measuredGroups)
        assertEquals(2,report.visited)
        assertEquals(1,report.skipped)
    }
    @Test fun increasingCacheIsNotSavings() {
        assertEquals(0L,cacheReport(listOf(app("a",1,100)),listOf(app("a",1,200)),0).reduction)
    }
    @Test fun changedUidExcluded() {
        assertNull(cacheReport(listOf(app("a",1,100)),listOf(app("a",2,0)),0).reduction)
    }
}

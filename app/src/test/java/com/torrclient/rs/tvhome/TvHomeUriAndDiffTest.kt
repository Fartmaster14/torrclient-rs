package com.torrclient.rs.tvhome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvHomeUriAndDiffTest {

    @Test
    fun `rejects loopback and localhost poster urls`() {
        assertFalse(PosterCacheManager.isRemoteSafeUrl("http://127.0.0.1:8090/poster.jpg"))
        assertFalse(PosterCacheManager.isRemoteSafeUrl("http://localhost:8090/poster.jpg"))
        assertFalse(PosterCacheManager.isRemoteSafeUrl(""))
        assertTrue(PosterCacheManager.isRemoteSafeUrl("https://image.tmdb.org/t/p/w500/abc.jpg"))
    }

    @Test
    fun `computes PreviewChannel diff for inserts updates deletions and unchanged rows`() {
        val existing = listOf(
            ExistingProgramRow(10L, "h1:1", "Dune", "content://p/h1.jpg", 20),
            ExistingProgramRow(11L, "h2:1", "Old Title", "content://p/h2.jpg", 19),
            ExistingProgramRow(12L, "h3:1", "Removed", "content://p/h3.jpg", 18),
        )
        val desired = listOf(
            ChannelProgramSpec("h1:1", "Dune", "content://p/h1.jpg", "torrclient://play?hash=h1&id=1", 20, false),
            ChannelProgramSpec("h2:1", "New Title", "content://p/h2.jpg", "torrclient://play?hash=h2&id=1", 19, false),
            ChannelProgramSpec("h4:1", "Severance", "content://p/h4.jpg", "torrclient://play?hash=h4&id=1", 18, true),
        )

        val diff = TvChannelDiff.compute(existing, desired)
        assertEquals(listOf("h4:1"), diff.toInsert.map { it.providerId })
        assertEquals(listOf(11L to "New Title"), diff.toUpdate.map { it.first to it.second.title })
        assertEquals(listOf(12L), diff.toDeleteIds)
        assertEquals("torrclient://play?hash=abc&id=4&profile=local", TvChannelDiff.buildPlayTrampolineUri("abc", 4))
        assertEquals("torrclient://play?hash=abc&id=4&profile=nas-1", TvChannelDiff.buildPlayTrampolineUri("abc", 4, "nas-1"))
    }
}

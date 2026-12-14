package com.torrclient.rs.tvhome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PosterContentProviderTest {

    @Test
    fun `validatePosterPathSegments accepts valid single jpeg segment`() {
        assertEquals("hash_1234abcd.jpg", validatePosterPathSegments(listOf("hash_1234abcd.jpg")))
        assertEquals("abc-DEF_99.jpg", validatePosterPathSegments(listOf("abc-DEF_99.jpg")))
    }

    @Test
    fun `validatePosterPathSegments rejects traversal slashes multi-segment non-jpg and blank names`() {
        assertNull(validatePosterPathSegments(null))
        assertNull(validatePosterPathSegments(emptyList()))
        assertNull(validatePosterPathSegments(listOf("")))
        assertNull(validatePosterPathSegments(listOf("   ")))
        assertNull(validatePosterPathSegments(listOf("..")))
        assertNull(validatePosterPathSegments(listOf("../secret.jpg")))
        assertNull(validatePosterPathSegments(listOf("hash..1234.jpg")))
        assertNull(validatePosterPathSegments(listOf("dir/hash_1234abcd.jpg")))
        assertNull(validatePosterPathSegments(listOf("dir\\hash_1234abcd.jpg")))
        assertNull(validatePosterPathSegments(listOf("dir", "hash_1234abcd.jpg")))
        assertNull(validatePosterPathSegments(listOf("hash_1234abcd.png")))
        assertNull(validatePosterPathSegments(listOf("hash_1234abcd.jpeg")))
    }

    @Test
    fun `isReadOnlyMode allows only lowercase r`() {
        assertTrue(isReadOnlyMode("r"))
        assertFalse(isReadOnlyMode("rw"))
        assertFalse(isReadOnlyMode("w"))
        assertFalse(isReadOnlyMode("wt"))
        assertFalse(isReadOnlyMode(""))
        assertFalse(isReadOnlyMode("R"))
    }
}

package com.neroturbo.swap.v2

import org.junit.Assert.assertEquals
import org.junit.Test

class V2SourceRolesTest {
    @Test fun selectsFirstFreeRoleWithoutReplacingExistingPhotos() {
        assertEquals("source", V2SourceRoles.next(emptySet()))
        assertEquals("source2", V2SourceRoles.next(setOf("source", "source3", "target")))
        assertEquals("source4", V2SourceRoles.next(setOf("source", "source2", "source3")))
        assertEquals("source", V2SourceRoles.next(setOf("source2")))
    }
}

package com.neroturbo.swap.v2

/** Allocates the first free source slot without replacing an existing photo. */
internal object V2SourceRoles {
    fun next(existing: Set<String>): String {
        var i = 1
        while (i < Int.MAX_VALUE) {
            val role = if (i == 1) "source" else "source$i"
            if (role !in existing) return role
            i++
        }
        error("No available source slot")
    }
}

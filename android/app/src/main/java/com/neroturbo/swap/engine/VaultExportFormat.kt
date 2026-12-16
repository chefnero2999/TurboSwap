package com.neroturbo.swap.engine

/** Match MediaStore labels to the bytes copied from the private Gallery. */
internal data class VaultExportDescriptor(val extension: String, val mime: String, val isVideo: Boolean)

internal object VaultExportFormat {
    fun forItem(type: String, fileName: String): VaultExportDescriptor = when {
        type == "video" -> VaultExportDescriptor("mp4", "video/mp4", true)
        type == "gif" -> VaultExportDescriptor("gif", "image/gif", false)
        type == "photo" && fileName.endsWith(".png", ignoreCase = true) ->
            VaultExportDescriptor("png", "image/png", false)
        else -> VaultExportDescriptor("jpg", "image/jpeg", false)
    }
}

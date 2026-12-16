package com.neroturbo.swap.v2

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

internal data class V2ArchiveEntry(val name: String, val size: Long, val sha: String)

/** Only accepts three explicitly named files; verified temporary files precede replacement. */
internal object V2ModelArchive {
    fun install(input: InputStream, destination: File, entries: List<V2ArchiveEntry>,
                check: () -> Unit, progress: (Long) -> Unit) {
        require(entries.isNotEmpty() && entries.map { it.name }.toSet().size == entries.size)
        check(destination.isDirectory || destination.mkdirs())
        destination.listFiles()?.filter { it.name.startsWith("v2-archive-") && it.name.endsWith(".partial") }?.forEach { it.delete() }
        val staged = mutableMapOf<String, File>()
        var completed = 0L
        try {
            ZipInputStream(input).use { zip ->
                while (true) {
                    check()
                    val entry = zip.nextEntry ?: break
                    val spec = entries.singleOrNull { it.name == entry.name }
                        ?: error("Unexpected file in V2 package")
                    check(!entry.isDirectory && !staged.containsKey(spec.name)) { "Duplicate V2 package file" }
                    val tmp = File.createTempFile("v2-archive-", ".partial", destination)
                    staged[spec.name] = tmp
                    tmp.outputStream().use { out ->
                        V2VerifiedCopy.copy(zip, out, spec.size, spec.sha, check) { progress(completed + it) }
                    }
                    completed += spec.size
                    zip.closeEntry()
                }
            }
            check(staged.size == entries.size) { "Incomplete V2 package" }
            check()
            for (entry in entries) {
                Files.move(staged.getValue(entry.name).toPath(), File(destination, entry.name).toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            }
        } finally { staged.values.forEach { it.delete() } }
    }

    fun export(output: OutputStream, entries: List<V2ArchiveEntry>, directory: File, check: () -> Unit) {
        ZipOutputStream(output).use { zip ->
            zip.setLevel(0)
            for (entry in entries) {
                check()
                zip.putNextEntry(ZipEntry(entry.name))
                File(directory, entry.name).inputStream().use { input ->
                    V2VerifiedCopy.copy(input, zip, entry.size, entry.sha, check) { }
                }
                zip.closeEntry()
            }
        }
    }
}

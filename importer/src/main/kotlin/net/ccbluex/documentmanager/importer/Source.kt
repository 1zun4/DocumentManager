package net.ccbluex.documentmanager.importer

import java.io.File
import java.security.MessageDigest

/** @agent claude-opus-5-5 */
internal class Source(val file: File, val folders: List<String>, depth: Int) {
    val project: List<String>? =
        folders
            .takeIf { path -> path.none { it.startsWith("_") } }
            ?.take(depth)
            ?.map { it.replace('_', ' ').trim() }
            ?.takeIf { it.isNotEmpty() }

    val hint: String
        get() = "Folder: ${folders.joinToString(" / ")}"

    val checksum: String by lazy { MessageDigest.getInstance("SHA-256").digest(file.readBytes()).toHexString() }
}

/** @agent claude-opus-5-5 */
internal fun sources(root: File, depth: Int): List<Source> =
    root
        .walkTopDown()
        .onEnter { it == root || !it.name.startsWith(".") }
        .filter { file ->
            file.isFile &&
                !file.name.startsWith(".") &&
                file.extension.lowercase() in setOf("pdf", "png", "jpg", "jpeg", "tif", "tiff", "webp", "gif", "heic")
        }
        .map { file ->
            val folders = file.parentFile.relativeTo(root).invariantSeparatorsPath.split('/').filter(String::isNotEmpty)
            Source(file, folders, depth)
        }
        .sortedBy { it.file.path }
        .toList()

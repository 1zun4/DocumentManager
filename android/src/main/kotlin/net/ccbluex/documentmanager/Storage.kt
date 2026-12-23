package net.ccbluex.documentmanager

import android.content.Context
import android.os.StatFs
import android.system.ErrnoException
import android.system.OsConstants
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** @agent claude-opus-5-6 */
fun File.fill(write: (File) -> Unit) {
    val part = File("$path.part")
    try {
        write(part)
        RandomAccessFile(part, "rw").use { it.fd.sync() }
        if (!part.renameTo(this)) throw IOException("Can't write $name")
    } finally {
        part.delete()
    }
}

/** @agent claude-opus-5-6 */
fun File.leftovers(): List<File> =
    listFiles().orEmpty().flatMap { file ->
        if (file.name != "shared") return@flatMap listOf(file)
        file.listFiles().orEmpty().filterNot { it.name.all(Char::isDigit) }
    }

/** @agent claude-opus-5-6 */
fun Context.hasRoom(megabytes: Int): Boolean = StatFs(filesDir.path).availableBytes > megabytes * 1024L * 1024

/** @agent claude-opus-5-6 */
fun Context.isFull(e: IOException): Boolean =
    generateSequence<Throwable>(e) { it.cause }.any { it is ErrnoException && it.errno == OsConstants.ENOSPC } ||
        e !is ServiceException && !hasRoom(5)

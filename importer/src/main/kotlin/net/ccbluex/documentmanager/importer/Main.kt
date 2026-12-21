package net.ccbluex.documentmanager.importer

import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import net.ccbluex.documentmanager.paperless.Paperless
import net.ccbluex.documentmanager.sorting.Decisions
import net.ccbluex.documentmanager.sorting.OpenAiCompatible
import net.ccbluex.documentmanager.sorting.Sorting
import okhttp3.OkHttpClient

/** @agent claude-opus-5-5 */
public fun main(args: Array<String>): Unit = runBlocking {
    fun option(name: String) = args.indexOf(name).takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
    val root = args.lastOrNull()?.let(::File)?.takeIf { it.isDirectory } ?: stop("No folder to import given")
    val depth = option("--depth")?.toIntOrNull() ?: 4
    val sample = option("--sample")?.toIntOrNull()
    val types = option("--types")?.split(',')?.map(String::trim)?.filter(String::isNotEmpty).orEmpty()

    val all = sources(root, depth)
    val unique =
        all.groupBy { it.checksum }.values.map { same -> same.firstOrNull { it.project != null } ?: same.first() }
    val picked = sample?.let { size -> unique.filterIndexed { index, _ -> index % maxOf(1, unique.size / size) == 0 } }
        ?.take(sample) ?: unique
    println("${all.size} files, ${unique.size} distinct, ${picked.size} to import")
    if ("--dry-run" in args) {
        picked.forEach { println("${it.project?.joinToString(" / ") ?: "(by content)"}\t${it.file.relativeTo(root)}") }
        return@runBlocking
    }

    val client =
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .build()
    val key = environment("GEMINI_API_KEY")
    val paperless = Paperless(environment("PAPERLESS_URL"), environment("PAPERLESS_TOKEN"), client)
    val sorting = Sorting(Decisions(key, client), OpenAiCompatible.gemini(key, client))
    val import = Import.of(paperless, sorting, types, unique)
    val permits = Semaphore(8)
    val outcomes =
        picked
            .map { source -> async { permits.withPermit { import.file(source) }.also { println(line(it, root)) } } }
            .awaitAll()

    val imported = outcomes.filterIsInstance<Outcome.Imported>()
    val failed = outcomes.filterIsInstance<Outcome.Failed>()
    println()
    imported
        .groupingBy { it.project?.joinToString(" / ") ?: "(no project)" }
        .eachCount()
        .toSortedMap()
        .forEach { (project, count) -> println("$count\t$project") }
    val skipped = outcomes.count { it is Outcome.Skipped }
    println("${imported.size} imported, $skipped already there, ${failed.size} failed")
    if (failed.isNotEmpty()) exitProcess(1)
}

private fun line(outcome: Outcome, root: File): String {
    val path = outcome.source.file.relativeTo(root).path
    val columns =
        when (outcome) {
            is Outcome.Imported ->
                listOf(
                    "imported",
                    "#${outcome.document}",
                    outcome.project?.joinToString(" / ") ?: "-",
                    outcome.summary,
                    path,
                )
            is Outcome.Skipped -> listOf("skipped", "#${outcome.document}", path)
            is Outcome.Failed -> listOf("failed", path, outcome.reason)
        }
    return columns.joinToString("\t")
}

private fun environment(name: String): String =
    System.getenv(name)?.takeIf { it.isNotBlank() } ?: stop("$name is not set")

private fun stop(message: String): Nothing {
    System.err.println(
        "$message\nUsage: importer [--dry-run] [--sample N] [--depth N] [--types A,B] <folder>\n" +
            "Environment: PAPERLESS_URL, PAPERLESS_TOKEN, GEMINI_API_KEY"
    )
    exitProcess(2)
}

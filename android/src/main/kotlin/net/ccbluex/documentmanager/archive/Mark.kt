package net.ccbluex.documentmanager.archive

import android.content.Context
import androidx.work.Operation
import androidx.work.WorkManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import net.ccbluex.documentmanager.payment.Settlement
import net.ccbluex.documentmanager.reminder.Finish
import net.ccbluex.documentmanager.settings.Library
import net.ccbluex.documentmanager.settings.Location

/** @agent claude-opus-5-6 */
interface Mark {
    val library: String
    val document: String
    val title: String
    val label: Int
    val work: String

    fun enqueue(context: Context, location: Location): Operation

    companion object {
        fun waiting(context: Context): Flow<List<Mark>> =
            combine(Settlement.waiting(context), Finish.waiting(context)) { settlements, finished ->
                settlements + finished
            }

        fun waiting(context: Context, tag: String): Flow<List<String>> =
            WorkManager.getInstance(context).getWorkInfosByTagFlow(tag).map { infos ->
                infos
                    .filterNot { it.state.isFinished }
                    .mapNotNull { info -> info.tags.firstOrNull { it.startsWith("{") } }
            }

        suspend fun forget(context: Context, library: String) {
            val manager = WorkManager.getInstance(context)
            waiting(context).first().filter { it.library == library }.forEach { manager.cancelUniqueWork(it.work) }
            manager.pruneWork()
        }

        suspend fun retry(context: Context, library: Library) =
            waiting(context)
                .first()
                .filter { it.library == library.id }
                .forEach { it.enqueue(context, library.location) }
    }
}

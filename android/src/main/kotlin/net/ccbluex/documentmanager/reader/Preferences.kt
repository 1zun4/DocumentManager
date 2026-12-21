package net.ccbluex.documentmanager.reader

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import kotlinx.serialization.Serializable
import net.ccbluex.documentmanager.settings.JsonSerializer

/** @agent claude-opus-5-5 */
@Serializable
internal data class Preferences(
    val pages: Map<String, Int> = emptyMap(),
    val isIncognito: Boolean = false,
    val darkPages: Boolean? = null,
    val isDualPage: Boolean = false,
    val keepScreenOn: Boolean = true,
    val speed: Float = 60f,
    val reflow: Reflow = Reflow(),
)

/** @agent claude-opus-5-5 */
@Serializable
internal data class Reflow(
    val font: Font = Font.SERIF,
    val size: Int = 18,
    val width: Int = 60,
    val paper: Paper? = null,
)

/** @agent claude-opus-5-5 */
internal enum class Font {
    SERIF,
    SANS,
    MONO,
}

/** @agent claude-opus-5-5 */
internal enum class Paper {
    LIGHT,
    SEPIA,
    DARK,
}

private var store: DataStore<Preferences>? = null

/** @agent claude-opus-5-5 */
@Synchronized
internal fun preferences(context: Context): DataStore<Preferences> =
    store
        ?: DataStoreFactory.create(
                serializer = JsonSerializer(Preferences(), Preferences.serializer()),
                corruptionHandler = ReplaceFileCorruptionHandler { Preferences() },
                produceFile = { context.applicationContext.dataStoreFile("reader.json") },
            )
            .also { store = it }

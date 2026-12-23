package net.ccbluex.documentmanager.settings

import android.content.Context
import android.os.SystemClock
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import androidx.datastore.tink.AeadSerializer
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Serializable
data class Settings(
    val libraries: List<Library> = emptyList(),
    val current: String = "",
    val geminiKey: String = "",
    val anthropicKey: String = "",
    val openAiKey: String = "",
    val bankApp: String = "",
    val reminderDays: Int = 3,
    val pdfPasswords: List<String> = emptyList(),
    val isLocked: Boolean = false,
    val folder: String = "",
) {
    val library: Library?
        get() = libraries.firstOrNull { it.id == current } ?: libraries.firstOrNull()

    val services: List<String>
        get() =
            listOf("Google Gemini" to geminiKey, "Anthropic Claude" to anthropicKey, "OpenAI" to openAiKey)
                .filter { (_, key) -> key.isNotBlank() }
                .map { (name, _) -> name }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Serializable
data class Library(
    val id: String,
    val name: String,
    val location: Location,
    val inbox: String = "",
    val isKept: Boolean = true,
)

/** @agent claude-opus-5-5 */
@Serializable
sealed interface Location {
    /** @agent claude-opus-5-5 */
    @Serializable @SerialName("phone") data class Phone(val uri: String) : Location

    /** @agent claude-opus-5-5 */
    @Serializable
    @SerialName("webdav")
    data class WebDav(val url: String, val user: String, val password: String) : Location

    /** @agent claude-opus-5-5 */
    @Serializable
    @SerialName("smb")
    data class Smb(
        val host: String,
        val port: Int = 445,
        val share: String,
        val folder: String = "",
        val user: String = "",
        val password: String = "",
        val domain: String = "",
    ) : Location

    /** @agent claude-opus-5-5 */
    @Serializable
    @SerialName("paperless")
    data class Paperless(val url: String, val token: String, val user: String = "") : Location
}

/** @agent claude-opus-5-5 */
class JsonSerializer<T>(override val defaultValue: T, private val serializer: KSerializer<T>) : Serializer<T> {
    override suspend fun readFrom(input: InputStream): T =
        try {
            format.decodeFromString(serializer, input.readBytes().decodeToString())
        } catch (e: SerializationException) {
            throw CorruptionException("Unreadable file", e)
        }

    override suspend fun writeTo(t: T, output: OutputStream) {
        output.write(format.encodeToString(serializer, t).encodeToByteArray())
    }
}

private val format = Json { ignoreUnknownKeys = true }

/** @agent claude-opus-5-5 */
fun settingsStore(context: Context): DataStore<Settings> =
    DataStoreFactory.create(
        serializer = AeadSerializer(aead(context), JsonSerializer(Settings(), Settings.serializer())),
        corruptionHandler = ReplaceFileCorruptionHandler { Settings() },
        produceFile = { context.dataStoreFile("settings.json") },
    )

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
private fun aead(context: Context): Aead {
    AeadConfig.register()
    repeat(3) {
        storedKey(context)?.let {
            return it
        }
        SystemClock.sleep(300)
    }
    context.deleteSharedPreferences("settings_keys")
    KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry("settings_master_key")
    return key(context)
}

/** @agent claude-opus-5-6 */
private fun storedKey(context: Context): Aead? =
    try {
        key(context)
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: ProviderException) {
        null
    } catch (_: IOException) {
        null
    }

/** @agent claude-opus-5-5 */
private fun key(context: Context): Aead =
    AndroidKeysetManager.Builder()
        .withSharedPref(context, "settings_keyset", "settings_keys")
        .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
        .withMasterKeyUri("android-keystore://settings_master_key")
        .build()
        .keysetHandle
        .getPrimitive(RegistryConfiguration.get(), Aead::class.java)

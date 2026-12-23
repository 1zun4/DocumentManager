package net.ccbluex.documentmanager.smb

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.protocol.commons.EnumWithValue.EnumUtils
import com.hierynomus.protocol.transport.TransportException
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.common.SMBRuntimeException
import com.hierynomus.smbj.share.DiskShare
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.net.UnknownHostException
import java.util.EnumSet
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.Refusal
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.archive.Entry
import net.ccbluex.documentmanager.archive.Files

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public class Share(
    private val host: String,
    private val share: String,
    private val user: String,
    private val password: String,
    private val domain: String = "",
    private val port: Int = SMBClient.DEFAULT_PORT,
) : Files, AutoCloseable {
    private val client = SMBClient(SmbConfig.builder().withDirectoryLeasingEnabled(false).build())
    private val lock = Mutex()
    private var disk: DiskShare? = null

    override val name: String = share

    override suspend fun list(path: String): List<Entry> =
        access(path) { disk ->
            disk
                .list(path)
                .filter { it.fileName != "." && it.fileName != ".." }
                .map { info ->
                    val isFolder = EnumUtils.isSet(info.fileAttributes, FileAttributes.FILE_ATTRIBUTE_DIRECTORY)
                    Entry(
                        path = if (path.isEmpty()) info.fileName else "$path/${info.fileName}",
                        size = if (isFolder) 0 else info.endOfFile,
                        modified = info.lastWriteTime.toEpochMillis(),
                        isFolder = isFolder,
                    )
                }
        }

    override suspend fun read(path: String): ByteArray =
        access(path) { disk -> ByteArrayOutputStream().also { disk.read(path, it) }.toByteArray() }

    override suspend fun copy(path: String, to: File): Unit =
        access(path) { disk -> to.outputStream().use { disk.read(path, it) } }

    override suspend fun write(path: String, bytes: ByteArray): Unit = write(path) { it.write(bytes) }

    override suspend fun write(path: String, from: File): Unit =
        write(path) { to -> from.inputStream().use { it.copyTo(to) } }

    private suspend fun write(path: String, fill: (OutputStream) -> Unit): Unit =
        access(path) { disk ->
            disk
                .openFile(
                    path.replace(Regex("[^/]+$"), ".${UUID.randomUUID()}.part"),
                    EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.DELETE),
                    null,
                    SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OVERWRITE_IF,
                    null,
                )
                .use { file ->
                    file.outputStream.use(fill)
                    file.rename(path.replace('/', '\\'), true)
                }
        }

    override suspend fun createFolder(path: String): Unit =
        access(path) { disk ->
            path
                .split('/')
                .runningReduce { parent, name -> "$parent/$name" }
                .forEach { folder ->
                    disk
                        .openDirectory(
                            folder,
                            EnumSet.of(AccessMask.FILE_READ_ATTRIBUTES),
                            null,
                            SMB2ShareAccess.ALL,
                            SMB2CreateDisposition.FILE_OPEN_IF,
                            null,
                        )
                        .close()
                }
        }

    override suspend fun move(from: String, to: String): Unit =
        access(from) { disk ->
            disk
                .open(
                    from,
                    EnumSet.of(AccessMask.DELETE),
                    null,
                    SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OPEN,
                    null,
                )
                .use { it.rename(to.replace('/', '\\'), false) }
        }

    override suspend fun delete(path: String): Unit =
        access(path) { disk ->
            disk
                .open(
                    path,
                    EnumSet.of(AccessMask.DELETE),
                    null,
                    SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OPEN,
                    null,
                )
                .use { it.deleteOnClose() }
        }

    override fun close() {
        client.close()
    }

    private suspend fun <T> access(path: String, block: (DiskShare) -> T): T = lock.withLock {
        withContext(Dispatchers.IO) {
            try {
                attempt(block)
            } catch (e: SMBApiException) {
                throw failure(e, path)
            } catch (e: SMBRuntimeException) {
                throw ServiceException(SERVICE, null, e.message.orEmpty(), e)
            } catch (e: IOException) {
                throw ServiceException(SERVICE, null, e.message ?: e.javaClass.simpleName, e)
            }
        }
    }

    private fun <T> attempt(block: (DiskShare) -> T): T {
        val current = disk?.takeIf { it.isConnected } ?: connect()
        return try {
            block(current)
        } catch (e: SMBApiException) {
            throw e
        } catch (_: SMBRuntimeException) {
            block(connect())
        } catch (_: TransportException) {
            block(connect())
        }
    }

    private fun DiskShare.read(path: String, to: OutputStream) {
        openFile(
                path,
                EnumSet.of(AccessMask.GENERIC_READ),
                null,
                SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OPEN,
                null,
            )
            .use { it.read(to) }
    }

    private fun connect(): DiskShare {
        if (port !in 1..65535) throw UnknownHostException("$host:$port")
        client.close()
        val session =
            client.connect(host, port).authenticate(AuthenticationContext(user, password.toCharArray(), domain))
        val opened = session.connectShare(share) as? DiskShare ?: throw IOException("$share is not a shared folder")
        disk = opened
        return opened
    }

    private fun failure(e: SMBApiException, path: String): IOException =
        when (e.status) {
            NtStatus.STATUS_OBJECT_NAME_NOT_FOUND,
            NtStatus.STATUS_OBJECT_PATH_NOT_FOUND,
            NtStatus.STATUS_NO_SUCH_FILE,
            NtStatus.STATUS_BAD_NETWORK_NAME -> FileNotFoundException(path).apply { initCause(e) }
            NtStatus.STATUS_LOGON_FAILURE -> ServiceException(SERVICE, 401, e.message.orEmpty(), e)
            NtStatus.STATUS_ACCESS_DENIED -> ServiceException(SERVICE, 403, e.message.orEmpty(), e, Refusal.NOT_ALLOWED)
            NtStatus.STATUS_DISK_FULL -> ServiceException(SERVICE, 507, e.message.orEmpty(), e, Refusal.FULL)
            else -> ServiceException(SERVICE, null, e.message.orEmpty(), e)
        }

    private companion object {
        const val SERVICE = "SMB"
    }
}

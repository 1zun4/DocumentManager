package net.ccbluex.documentmanager.pdf

import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocumentInformation
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDAction
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationFileAttachment
import java.time.Instant
import java.util.Calendar

/** @agent claude-opus-5-5 */
data class Metadata(
    val title: String = "",
    val author: String = "",
    val subject: String = "",
    val keywords: String = "",
    val creator: String = "",
    val producer: String = "",
    val created: Instant? = null,
    val modified: Instant? = null,
)

/** @agent claude-opus-5-5 */
enum class Cleanup {
    DETAILS,
    ATTACHMENTS,
    COMMENTS,
    SCRIPTS,
}

/** @agent claude-opus-5-5 */
suspend fun Pdf.protect(pdf: ByteArray, password: String): ByteArray {
    require(password.isNotEmpty()) { "Empty password" }
    return edit(pdf) {
        protect(StandardProtectionPolicy(password, password, AccessPermission()).apply { encryptionKeyLength = 256 })
    }
}

/** @agent claude-opus-5-5 */
suspend fun Pdf.unlock(pdf: ByteArray, password: String): ByteArray =
    read(pdf, password) {
        isAllSecurityToBeRemoved = true
        bytes()
    }

/** @agent claude-opus-5-5 */
suspend fun Pdf.repair(pdf: ByteArray): ByteArray = edit(pdf) {}

/** @agent claude-opus-5-5 */
suspend fun Pdf.metadata(pdf: ByteArray): Metadata =
    read(pdf) {
        documentInformation.run {
            Metadata(
                title = title.orEmpty(),
                author = author.orEmpty(),
                subject = subject.orEmpty(),
                keywords = keywords.orEmpty(),
                creator = creator.orEmpty(),
                producer = producer.orEmpty(),
                created = creationDate?.toInstant(),
                modified = modificationDate?.toInstant(),
            )
        }
    }

/** @agent claude-opus-5-5 */
suspend fun Pdf.setMetadata(pdf: ByteArray, metadata: Metadata): ByteArray =
    edit(pdf) {
        documentInformation.apply {
            title = metadata.title.trim().ifEmpty { null }
            author = metadata.author.trim().ifEmpty { null }
            subject = metadata.subject.trim().ifEmpty { null }
            keywords = metadata.keywords.trim().ifEmpty { null }
            modificationDate = Calendar.getInstance()
        }
    }

/** @agent claude-opus-5-5 */
suspend fun Pdf.sanitize(pdf: ByteArray, cleanups: Set<Cleanup>): ByteArray =
    edit(pdf) {
        val catalog = documentCatalog
        if (Cleanup.DETAILS in cleanups) {
            documentInformation = PDDocumentInformation()
            catalog.metadata = null
            pages.forEach { it.metadata = null }
        }
        if (Cleanup.ATTACHMENTS in cleanups) {
            catalog.names?.embeddedFiles = null
            catalog.cosObject.removeItem(COSName.getPDFName("AF"))
            pages.forEach { page -> page.annotations = page.annotations.filterNot { it is PDAnnotationFileAttachment } }
        }
        if (Cleanup.COMMENTS in cleanups) pages.forEach { it.removeMarkup() }
        if (Cleanup.SCRIPTS in cleanups) {
            catalog.names?.setJavascript(null)
            if (catalog.openAction is PDAction) catalog.cosObject.removeItem(COSName.OPEN_ACTION)
            catalog.cosObject.removeItem(COSName.AA)
            pages.forEach { page ->
                page.cosObject.removeItem(COSName.AA)
                page.annotations.forEach { annotation ->
                    annotation.cosObject.removeItem(COSName.AA)
                    val action = annotation.cosObject.getDictionaryObject(COSName.A) as? COSDictionary
                    if (
                        action?.getNameAsString(COSName.S) in setOf("JavaScript", "Launch", "SubmitForm", "ImportData")
                    ) {
                        annotation.cosObject.removeItem(COSName.A)
                    }
                }
            }
        }
    }

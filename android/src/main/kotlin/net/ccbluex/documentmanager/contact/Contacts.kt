package net.ccbluex.documentmanager.contact

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.archive.Contact

/** @agent claude-opus-5-5 */
@Composable
fun rememberContactPicker(onPicked: (Contact) -> Unit): () -> Unit {
    val context = LocalContext.current
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val uri = result.data?.data ?: return@rememberLauncherForActivityResult
            val columns =
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                )
            context.contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) onPicked(Contact(cursor.getString(0).orEmpty(), cursor.getString(1)))
            }
        }
    return {
        try {
            launcher.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.contact_missing, Toast.LENGTH_LONG).show()
        }
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
fun call(context: Context, contact: Contact) {
    val number = Uri.fromParts("tel", contact.number ?: return, null)
    try {
        context.startActivity(Intent(Intent.ACTION_DIAL, number))
    } catch (_: ActivityNotFoundException) {
        try {
            context.startActivity(Intent(ContactsContract.Intents.SHOW_OR_CREATE_CONTACT, number))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.contact_missing, Toast.LENGTH_LONG).show()
        }
    }
}

package io.github.abdullahkaraman.pano

import android.app.Activity
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.widget.Toast

/**
 * Görünmez aktivite. Android panoyu yalnız odaktaki uygulamaya okutur; kutucuk ve bildirim
 * düğmesi bu yüzden buraya gelir, pano odak alınınca okunur. Paylaş menüsünden gelen metin
 * ve dosyalar doğrudan gönderilir.
 */
class SendActivity : Activity() {

    private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when (intent?.action) {
            Intent.ACTION_SEND -> {
                val uri = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                if (uri != null) finishWith(listOf(uri)) else finishWith(intent.getStringExtra(Intent.EXTRA_TEXT))
            }
            Intent.ACTION_SEND_MULTIPLE ->
                finishWith(intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || done) return
        val clip = getSystemService(ClipboardManager::class.java).primaryClip
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        finishWith(text)
    }

    private fun finishWith(text: String?) {
        val message = when {
            text.isNullOrEmpty() -> R.string.clipboard_empty
            else -> BridgeService.instance?.send(text) ?: R.string.sending_to_mac
        }
        finishWith(message)
    }

    private fun finishWith(uris: List<Uri>) {
        var problem = if (uris.isEmpty()) R.string.transfer_failed else null
        val files = uris.mapNotNull { uri ->
            try {
                openFile(uri)
            } catch (_: FolderException) {
                problem = R.string.folders_not_supported
                null
            } catch (_: Exception) { // sağlayıcı herhangi bir hata atabilir
                problem = R.string.transfer_failed
                null
            }
        }
        if (files.isNotEmpty()) {
            val service = BridgeService.instance
            if (service == null) files.forEach { it.fd.close() }
            val refused = if (service == null) R.string.mac_not_connected else service.sendFiles(files)
            if (refused != null) problem = refused
        }
        finishWith(problem ?: R.string.sending_to_mac)
    }

    private fun finishWith(message: Int) {
        done = true
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        finish()
    }

    private class FolderException : Exception()

    /** URI izni aktiviteyle biter; dosya bu yüzden burada açılır. */
    private fun openFile(uri: Uri): OutFile {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
        if (contentResolver.getType(uri) == DocumentsContract.Document.MIME_TYPE_DIR) throw FolderException()
        var name: String? = null
        var size = -1L
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) {
                val nameColumn = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeColumn = it.getColumnIndex(OpenableColumns.SIZE)
                if (nameColumn >= 0) name = it.getString(nameColumn)
                if (sizeColumn >= 0 && !it.isNull(sizeColumn)) size = it.getLong(sizeColumn)
            }
        }
        val fd = checkNotNull(contentResolver.openFileDescriptor(uri, "r"))
        // Gerçek dosyada boyutu tanıtıcı kesin bilir; sağlayıcının sütunu yalnız akışlarda gerekir.
        if (fd.statSize >= 0) size = fd.statSize else if (size <= 0) size = -1
        return OutFile(fd, name ?: uri.lastPathSegment ?: "file", size)
    }
}

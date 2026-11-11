package io.github.abdullahkaraman.pano

import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * Görünmez aktivite. Android panoyu yalnız odaktaki uygulamaya okutur; kutucuk ve bildirim
 * düğmesi bu yüzden buraya gelir, pano odak alınınca okunur. Paylaş menüsünden gelen metin
 * doğrudan gönderilir.
 */
class SendActivity : Activity() {

    private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action == Intent.ACTION_SEND) {
            finishWith(intent.getStringExtra(Intent.EXTRA_TEXT))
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
        done = true
        val message = when {
            text.isNullOrEmpty() -> R.string.clipboard_empty
            else -> BridgeService.instance?.send(text) ?: R.string.sending_to_mac
        }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        finish()
    }
}

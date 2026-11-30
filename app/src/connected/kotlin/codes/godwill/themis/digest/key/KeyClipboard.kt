package codes.godwill.themis.digest.key

import android.content.ClipboardManager
import android.content.Context

/**
 * The clipboard a key was most likely pasted from. Once the key is saved, a copy left on the
 * clipboard is the only other place it remains on the phone, so it is cleared, but only when it
 * is that same key: anything else the owner copied is left alone.
 */
interface KeyClipboard {
    /** True when the clipboard's first item is [typed], spaces around either ignored. Reads only; keeps nothing. */
    fun holds(typed: CharArray): Boolean

    fun clear()

    /** No clipboard: tests and previews. */
    object None : KeyClipboard {
        override fun holds(typed: CharArray): Boolean = false
        override fun clear() = Unit
    }
}

/** The system clipboard. [ClipboardManager.clearPrimaryClip] needs API 28; minSdk is 31. */
class AndroidKeyClipboard(context: Context) : KeyClipboard {
    private val manager = context.getSystemService(ClipboardManager::class.java)

    override fun holds(typed: CharArray): Boolean {
        val clip = manager?.primaryClip ?: return false
        if (clip.itemCount < 1) return false
        // The item's own text only: coerceToText could open a URI the clip points to.
        val text = clip.getItemAt(0).text ?: return false
        return trimmed(text) == trimmed(String(typed))
    }

    override fun clear() {
        manager?.clearPrimaryClip()
    }

    override fun toString(): String = "AndroidKeyClipboard"

    private fun trimmed(text: CharSequence): String = text.trim().toString()
}

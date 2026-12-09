package zeus.android.remote

import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import zeus.core.remote.Vk

/**
 * View invisível que recebe o teclado do celular e repassa ao PC: texto vai como texto (acentos
 * certos), Apagar/Enter vão como teclas. O teclado é configurado sem sugestões para que cada
 * letra chegue na hora.
 */
class KeyboardCaptureView(
    context: Context,
    private val onText: (String) -> Unit,
    private val onKey: (vk: Int) -> Unit,
) : View(context) {
    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun onCheckIsTextEditor(): Boolean = true

    fun show() {
        requestFocus()
        context.getSystemService(InputMethodManager::class.java)?.showSoftInput(this, 0)
    }

    fun hide() {
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_ACTION_NONE
        return Connection()
    }

    /** Texto em composição já enviado ao PC (alguns teclados compõem mesmo sem sugestões). */
    private var composing = ""

    private fun replaceComposing(next: String) {
        val common = composing.commonPrefixWith(next).length
        repeat(composing.length - common) { onKey(Vk.BACK) }
        val add = next.substring(common)
        if (add.isNotEmpty()) sendText(add)
        composing = next
    }

    private fun sendText(s: String) {
        for (part in s.split('\n')) {
            if (part.isNotEmpty()) onText(part)
        }
        repeat(s.count { it == '\n' }) { onKey(Vk.RETURN) }
    }

    private inner class Connection : BaseInputConnection(this@KeyboardCaptureView, false) {
        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
            replaceComposing(text?.toString().orEmpty())
            composing = ""
            return true
        }

        override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
            replaceComposing(text?.toString().orEmpty())
            return true
        }

        override fun finishComposingText(): Boolean {
            composing = ""
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            repeat(beforeLength.coerceAtMost(200)) { onKey(Vk.BACK) }
            repeat(afterLength.coerceAtMost(200)) { onKey(Vk.DELETE) }
            return true
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (event.action == KeyEvent.ACTION_DOWN) handleKey(event)
            return true
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = handleKey(event) || super.onKeyDown(keyCode, event)

    /** Teclado físico (Bluetooth/USB) ou teclas enviadas pelo teclado virtual. */
    private fun handleKey(event: KeyEvent): Boolean {
        val vk = androidToVk(event.keyCode)
        if (vk != null) { onKey(vk); return true }
        val ch = event.unicodeChar
        if (ch != 0) { onText(String(Character.toChars(ch))); return true }
        return false
    }

    companion object {
        fun androidToVk(code: Int): Int? = when (code) {
            KeyEvent.KEYCODE_DEL -> Vk.BACK
            KeyEvent.KEYCODE_FORWARD_DEL -> Vk.DELETE
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> Vk.RETURN
            KeyEvent.KEYCODE_TAB -> Vk.TAB
            KeyEvent.KEYCODE_ESCAPE -> Vk.ESCAPE
            KeyEvent.KEYCODE_DPAD_LEFT -> Vk.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> Vk.RIGHT
            KeyEvent.KEYCODE_DPAD_UP -> Vk.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> Vk.DOWN
            KeyEvent.KEYCODE_MOVE_HOME -> Vk.HOME
            KeyEvent.KEYCODE_MOVE_END -> Vk.END
            KeyEvent.KEYCODE_PAGE_UP -> Vk.PRIOR
            KeyEvent.KEYCODE_PAGE_DOWN -> Vk.NEXT
            KeyEvent.KEYCODE_INSERT -> Vk.INSERT
            in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> Vk.F1 + (code - KeyEvent.KEYCODE_F1)
            else -> null
        }
    }
}

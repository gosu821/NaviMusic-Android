package com.navimusic.ytm

import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection

/**
 * The view the on-screen keyboard types into. NativeActivity's own view only takes key
 * events, so a keyboard that composes (Vietnamese Telex, Chinese, Japanese) can't: this
 * one hands the keyboard an InputConnection and passes what it composes and commits to
 * Rust (MainActivity.ime), where egui shows it in the focused text field.
 */
class ImeView(ctx: Context) : View(ctx) {
    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(out: EditorInfo): InputConnection {
        out.inputType = InputType.TYPE_CLASS_TEXT
        out.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_DONE
        return Conn(this)
    }

    private class Conn(v: View) : BaseInputConnection(v, false) {
        private fun ime(kind: Int, text: String, n: Int) {
            runCatching { MainActivity.ime(kind, text, n) }.onFailure { NaviApp.log("ime: $it") }
        }

        override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
            ime(1, text?.toString() ?: "", 0)
            return true
        }

        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
            ime(2, text?.toString() ?: "", 0)
            return true
        }

        override fun finishComposingText(): Boolean {
            ime(3, "", 0)
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            ime(4, afterLength.toString(), beforeLength)
            return true
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (event.action == KeyEvent.ACTION_DOWN) ime(5, "", event.keyCode)
            return true
        }

        override fun performEditorAction(editorAction: Int): Boolean {
            ime(5, "", KeyEvent.KEYCODE_ENTER)
            return true
        }
    }
}

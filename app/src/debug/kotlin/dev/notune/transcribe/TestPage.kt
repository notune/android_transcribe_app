package dev.notune.transcribe

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.speech.RecognizerIntent
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat

/** Text fields and voice buttons as other apps have them. Only in debug builds. */
class TestPage : Activity() {
    /** A text field that can also behave like one in a browser: it selects a moment later, and tells where the cursor is until then. */
    class Field(context: Context) : EditText(context) {
        var likeBrowser = false

        override fun onCreateInputConnection(info: EditorInfo): InputConnection? {
            val connection = super.onCreateInputConnection(info) ?: return null
            return object : InputConnectionWrapper(connection, false) {
                override fun setSelection(start: Int, end: Int): Boolean =
                    if (likeBrowser && start != end) post { super.setSelection(start, end) } else super.setSelection(start, end)
            }
        }
    }

    lateinit var note: Field
    lateinit var search: EditText
    lateinit var send: EditText
    lateinit var log: TextView

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = show("pending", resultCode, intent)
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
        }
        fun field(name: String, type: Int, action: Int) = Field(this).also {
            it.hint = name
            it.inputType = type
            it.imeOptions = action
            it.id = name.hashCode() and 0xFFFFFF
            it.setOnEditorActionListener { _, id, _ -> log.append("$name action $id\n"); id != EditorInfo.IME_NULL && id != EditorInfo.IME_ACTION_UNSPECIFIED }
            page.addView(it)
        }
        fun button(name: String, onClick: () -> Unit) = page.addView(Button(this).apply { text = name; isAllCaps = false; setOnClickListener { onClick() } })
        note = field("note", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, EditorInfo.IME_ACTION_NONE)
        search = field("search", InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEARCH)
        send = field("send", InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEND)
        val ask = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).setPackage(packageName).putExtra(RecognizerIntent.EXTRA_PROMPT, "Say something")
        button("ask for result") { startActivityForResult(ask, 1) }
        button("ask with pending intent") {
            val target = PendingIntent.getBroadcast(this, 0, Intent(ANSWER).setPackage(packageName), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            startActivity(Intent(ask).putExtra(RecognizerIntent.EXTRA_RESULTS_PENDINGINTENT, target))
        }
        button("ask without result") { startActivity(ask) }
        log = TextView(this).also(page::addView)
        setContentView(page)
        ContextCompat.registerReceiver(this, receiver, IntentFilter(ANSWER), ContextCompat.RECEIVER_NOT_EXPORTED)
        current = this
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) = show("result", resultCode, data)

    private fun show(kind: String, code: Int, data: Intent?) =
        log.append("$kind $code ${data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()}\n")

    override fun onDestroy() {
        unregisterReceiver(receiver)
        super.onDestroy()
    }

    companion object {
        private const val ANSWER = "dev.notune.transcribe.TEST_ANSWER"
        var current: TestPage? = null
    }
}

package de.hazeberry.keyboard

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.webkit.MimeTypeMap
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebViewRenderProcess
import android.webkit.WebViewRenderProcessClient
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import kotlin.concurrent.thread

/**
 * FORGE, der Arbeitsraum für Code (assets/forge), in einem eigenen Fenster.
 *
 * Code kommt hinein über die Zwischenablage, über "In FORGE öffnen" im Textmenü anderer Apps oder als
 * Datei. Zurück geht es mit "In den Chat": Der Text wartet in der [FileBridge], und die Tastatur setzt
 * ihn ein, genau wie bei 📁.
 *
 * Läuft in einem eigenen Prozess (siehe Manifest): Bleibt ausgeführter Code hängen, geht die Tastatur
 * weiter. Deshalb teilt diese Klasse keinen Speicher mit ihr. Auch die [FileBridge] wäre hier eine
 * andere, der Weg dorthin führt über [ForgeReceiver].
 */
class ForgeActivity : Activity() {

    private val main = Handler(Looper.getMainLooper())
    private val clipboard by lazy { getSystemService(CLIPBOARD_SERVICE) as ClipboardManager }
    private val prefs by lazy { getSharedPreferences("forge", MODE_PRIVATE) }

    /** Kopie von FORGEs Speicher. WebView schreibt ihn verzögert auf die Platte, siehe app.js. */
    private val standFile by lazy { File(filesDir, "forge.json") }

    private lateinit var frame: FrameLayout
    private var web: WebView? = null
    private var visible = false

    /** Ist FORGE geladen? Aufrufe davor warten in [waiting]. */
    private var ready = false
    private val waiting = ArrayList<() -> Unit>()

    /** So oft ist die Seite nacheinander schon beim Laden abgestürzt. */
    private var failedStarts = 0

    /** Die App, aus der FORGE geöffnet wurde. Dorthin geht "In den Chat". */
    private var target: String? = null

    /** Beim nächsten Fokus nachsehen, ob in der Zwischenablage neuer Code liegt. Früher darf es die App nicht. */
    private var checkClip = false

    private var question: AlertDialog? = null
    private var hangDialog: AlertDialog? = null
    private var fileChooser: ValueCallback<Array<Uri>>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        frame = FrameLayout(this)
        setContentView(frame)
        target = savedInstanceState?.getString(EXTRA_PACKAGE)
        // Aus der Liste der letzten Apps käme sonst der alte Auftrag noch einmal.
        val fromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !fromHistory) accept(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        accept(intent)
    }

    private fun accept(intent: Intent) {
        target = intent.getStringExtra(EXTRA_PACKAGE)
        val text = intent.getStringExtra(EXTRA_TEXT)
        if (text.isNullOrBlank()) checkClip = true else open(text, "Auswahl")
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(EXTRA_PACKAGE, target)
    }

    override fun onStart() {
        super.onStart()
        visible = true
        if (web == null) {
            failedStarts = 0
            startForge()
        }
        web?.onResume()
        web?.resumeTimers() // Auch bei einer neuen Seite: Das Anhalten in onStop gilt für alle in der App.
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && checkClip) {
            checkClip = false
            offerClip()
        }
    }

    override fun onPause() {
        rememberClip()
        if (ready) web?.evaluateJavascript("forgeApp.save()") { if (it?.startsWith("{") == true) writeStand(it) }
        super.onPause()
    }

    override fun onStop() {
        visible = false
        web?.onPause()
        web?.pauseTimers() // Ein laufendes Spiel soll im Hintergrund keinen Strom ziehen.
        super.onStop()
    }

    override fun onDestroy() {
        question?.dismiss()
        hangDialog?.dismiss()
        web?.destroy()
        web = null
        super.onDestroy()
    }

    /** Schließt erst, was in FORGE offen ist. Danach geht es zurück in den Chat, FORGE bleibt offen. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!ready) {
            moveTaskToBack(true)
            return
        }
        // Hängt der Code, kommt keine Antwort. Zurück muss trotzdem gehen.
        val leave = Runnable { moveTaskToBack(true) }
        main.postDelayed(leave, 500)
        call("forgeApp.back()") {
            main.removeCallbacks(leave)
            if (it != "true") leave.run()
        }
    }

    // ------------------------------------------------------------------ WebView

    @SuppressLint("SetJavaScriptEnabled")
    private fun startForge() {
        ready = false
        val view = try {
            EditorView(this)
        } catch (e: Exception) {
            showProblem()
            return
        }
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(false)
            // Sonst stünde "In FORGE öffnen" auch hier im Textmenü.
            disabledActionModeMenuItems = WebSettings.MENU_ITEM_PROCESS_TEXT
        }
        view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        view.setBackgroundColor(getColor(R.color.forge_background))
        view.webViewClient = Client(readStand())
        view.webChromeClient = Chrome()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) view.webViewRenderProcessClient = HangClient()
        frame.removeAllViews()
        frame.addView(view)
        web = view
        view.loadUrl(ForgePage.ADDRESS)
    }

    private fun showProblem() {
        ready = false
        frame.removeAllViews()
        frame.addView(TextView(this).apply {
            text = "FORGE startet nicht.\n\nEs braucht „Android System WebView“. Bitte im Play Store " +
                "aktualisieren oder in den Einstellungen unter Apps einschalten, dann FORGE neu öffnen."
            textSize = 16f
            gravity = Gravity.CENTER
            val space = (24 * resources.displayMetrics.density).toInt()
            setPadding(space, space, space, space)
        })
        web?.destroy()
        web = null
    }

    /** Ruft die Seite auf, sobald sie bereit ist. [done] bekommt die Antwort als JSON. */
    private fun call(script: String, done: (String) -> Unit = {}) {
        if (ready) web?.evaluateJavascript(script) { done(it ?: "null") } else waiting += { call(script, done) }
    }

    /** Verrät der Tastatur, dass hier Code getippt wird. */
    private class EditorView(context: Context) : WebView(context) {
        override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
            val connection = super.onCreateInputConnection(outAttrs)
            outAttrs.privateImeOptions = FIELD
            return connection
        }
    }

    private inner class Client(private val stand: String?) : WebViewClient() {

        /** Liefert die Seite aus der App. Alles andere bleibt leer, auch wenn es ins Netz wollte. */
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            val page = if (request.isForMainFrame && request.url.toString() == ForgePage.ADDRESS) {
                ForgePage.build(asset("forge.html"), asset("app.css"), asset("app.js"), stand)
            } else {
                ""
            }
            return WebResourceResponse("text/html", "utf-8", page.byteInputStream())
        }

        private fun asset(name: String) = assets.open("forge/$name").use { it.readBytes().decodeToString() }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            // So meldet sich die Seite (siehe app.js).
            if (request.isForMainFrame && request.url.scheme == "forge") call("forgeApp.take()", ::onMessages)
            return true // Kein Link führt aus FORGE hinaus.
        }

        override fun onPageFinished(view: WebView, url: String?) {
            if (ready || view !== web) return
            view.evaluateJavascript("!!window.forgeApp && forgeApp.started()") {
                if (view !== web) return@evaluateJavascript
                if (it != "true") {
                    showProblem()
                    return@evaluateJavascript
                }
                ready = true
                failedStarts = 0
                val calls = waiting.toList()
                waiting.clear()
                calls.forEach { call -> call() }
            }
        }

        /** Der Code wurde beendet, ist abgestürzt, oder Android brauchte den Speicher. */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (view !== web) return true
            hangDialog?.dismiss()
            fileChooser = null
            frame.removeAllViews()
            view.destroy()
            web = null
            if (ready) toast("Der Code wurde beendet. FORGE startet neu.") else failedStarts++
            when {
                failedStarts >= 3 -> showProblem()
                visible -> startForge()
                // Im Hintergrund erst wieder laden, wenn jemand zurückkommt (onStart).
                else -> ready = false
            }
            return true
        }
    }

    /** Ein Dateifeld: "Öffnen" in FORGE oder eins in der Seite, die gerade läuft. */
    private inner class Chrome : WebChromeClient() {
        override fun onShowFileChooser(
            view: WebView,
            callback: ValueCallback<Array<Uri>>,
            params: FileChooserParams
        ): Boolean {
            val pick = Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
            // Endungen wie ".html" versteht der Dateidialog nicht, er zeigte dann nichts an.
            val types = params.acceptTypes.orEmpty().filter { it.isNotBlank() }
            if (types.isNotEmpty() && types.all { '/' in it }) pick.putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray())
            fileChooser?.onReceiveValue(null)
            fileChooser = callback
            if (!startPicker(pick, REQUEST_FILE)) {
                fileChooser = null
                callback.onReceiveValue(null)
            }
            return true
        }
    }

    /**
     * Endlosschleifen im Modus "HTML + JavaScript" blockieren FORGE mitsamt seinem Stop. Ab Android 10
     * sagt WebView Bescheid, und die App kann den Code von außen beenden.
     */
    @TargetApi(Build.VERSION_CODES.Q)
    private inner class HangClient : WebViewRenderProcessClient() {
        override fun onRenderProcessUnresponsive(view: WebView, renderer: WebViewRenderProcess?) {
            // Solange FORGE lädt, läuft noch kein Code. Dann ist nur das Handy langsam.
            if (!ready || hangDialog?.isShowing == true || isFinishing) return
            hangDialog = AlertDialog.Builder(this@ForgeActivity)
                .setTitle("Der Code reagiert nicht")
                .setMessage("Vielleicht steckt er in einer Endlosschleife.\n\nBeenden startet FORGE neu. Dein Code bleibt erhalten.")
                .setPositiveButton("Beenden") { _, _ ->
                    // Auf Handys mit wenig Speicher gibt es keinen getrennten Prozess für den Code.
                    if (renderer?.terminate() != true) Process.killProcess(Process.myPid())
                }
                .setNegativeButton("Weiter warten", null)
                .show()
        }

        override fun onRenderProcessResponsive(view: WebView, renderer: WebViewRenderProcess?) {
            hangDialog?.dismiss()
        }
    }

    // ------------------------------------------------------------------ Gespeicherter Stand

    private fun readStand(): String? = try {
        standFile.readText()
    } catch (e: Exception) {
        null
    }

    /** Erst daneben schreiben: Wird die App dabei beendet, bleibt die alte Kopie ganz. */
    private fun writeStand(json: String) {
        try {
            val new = File(filesDir, "forge.neu")
            new.writeText(json)
            new.renameTo(standFile)
        } catch (e: Exception) {
            // Platte voll. Dann zählt, was WebView selbst gespeichert hat.
        }
    }

    // ------------------------------------------------------------------ Code hinein

    /** Öffnet den Code aus [text]. Der bisherige bleibt in FORGE unter "Verlauf". */
    private fun open(text: String, name: String) {
        val source = ForgeCode.fromText(text, name)
        if (source == null) toast("Kein HTML, CSS oder JavaScript gefunden.") else open(source)
    }

    private fun open(source: ForgeSource) {
        val file = JSONObject().put("name", source.name).put("mode", source.mode).put("code", source.code)
        call("forgeApp.open($file)")
    }

    private fun clipText(): String? = clipboard.primaryClip?.getItemAt(0)?.text?.toString()?.takeIf { it.isNotBlank() }

    /** Was jetzt in der Zwischenablage liegt, ist beim nächsten Öffnen kein neuer Code aus dem Chat. */
    private fun rememberClip() {
        clipboard.primaryClipDescription?.let { prefs.edit().putLong(K_CLIP, it.timestamp).apply() }
    }

    /** Liegt neuer Code in der Zwischenablage, wurde FORGE wohl seinetwegen geöffnet. */
    private fun offerClip() {
        val clip = clipboard.primaryClipDescription ?: return
        if (clip.timestamp == prefs.getLong(K_CLIP, 0)) return
        rememberClip()
        val text = clipText() ?: return
        if (!ForgeCode.looksLikeCode(text)) return
        val source = ForgeCode.fromText(text, CLIP_NAME) ?: return
        ask(
            AlertDialog.Builder(this)
                .setTitle("Code aus der Zwischenablage öffnen?")
                .setMessage(source.code.trim().take(160) + "\n\nDein bisheriger Code bleibt unter „Verlauf“.")
                .setPositiveButton("Öffnen") { _, _ -> open(source) }
                .setNegativeButton("Nein", null)
        )
    }

    private fun ask(builder: AlertDialog.Builder) {
        question?.dismiss()
        question = builder.show()
    }

    // ------------------------------------------------------------------ Code hinaus

    private fun onMessages(json: String) {
        val messages = JSONArray(json)
        for (i in 0 until messages.length()) {
            val message = messages.getJSONObject(i)
            when (message.getString("type")) {
                "clip" -> clipText()?.let { open(it, CLIP_NAME) } ?: toast("In der Zwischenablage ist kein Text.")
                "export" -> export(message.getString("name"))
                "chat" -> chooseForChat(message.getString("code"), message.getString("mode"), message.getString("log"))
            }
        }
    }

    private fun chooseForChat(code: String, mode: String, log: String) {
        when {
            log.isNotBlank() -> ask(
                AlertDialog.Builder(this)
                    .setTitle("In den Chat")
                    .setItems(arrayOf("Ausgabe", "Code", "Code und Ausgabe")) { _, choice ->
                        sendToChat(code.takeIf { choice != 0 }, mode, log.takeIf { choice != 1 })
                    }
            )
            code.isNotBlank() -> sendToChat(code, mode, null)
            else -> toast("Der Editor ist leer.")
        }
    }

    private fun sendToChat(code: String?, mode: String, log: String?) {
        val text = ForgeCode.forChat(code, mode, log, FilePickerActivity.MAX_CHARS)
        val app = target
        if (text == null) {
            toast("Zu lang für den Chat (höchstens ${FilePickerActivity.MAX_CHARS / 1000}.000 Zeichen).")
        } else if (app == null || !KeyboardService.isSelected(this)) {
            copyForChat(text)
        } else {
            val intent = Intent(this, ForgeReceiver::class.java)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                .putExtra(EXTRA_TEXT, text)
                .putExtra(EXTRA_PACKAGE, app)
            // Erst zurück in den Chat, wenn der Text bereitliegt. Sonst fände die Tastatur ihn noch nicht.
            val done = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (resultCode != RESULT_OK) return copyForChat(text)
                    toast("Bereit. Tippe ins Eingabefeld.")
                    moveTaskToBack(true)
                }
            }
            sendOrderedBroadcast(intent, null, done, main, RESULT_CANCELED, null, null)
        }
    }

    /** Ohne diese Tastatur oder ohne bekannte App bleibt die Zwischenablage. */
    private fun copyForChat(text: String) {
        try {
            clipboard.setPrimaryClip(ClipData.newPlainText("FORGE", text))
        } catch (e: Exception) {
            toast("Kopieren hat nicht geklappt (Text zu groß?).")
            return
        }
        rememberClip()
        toast("Kopiert. Jetzt im Chat einfügen.")
        if (target != null) moveTaskToBack(true)
    }

    private fun export(name: String) {
        // Mit dem Typ, den dieses Handy für die Endung kennt. Bei einem anderen hängt Android eine zweite an.
        val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.')) ?: "text/plain"
        val create = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(type)
            .putExtra(Intent.EXTRA_TITLE, name)
        startPicker(create, REQUEST_EXPORT)
    }

    private fun startPicker(intent: Intent, request: Int): Boolean = try {
        startActivityForResult(intent, request)
        true
    } catch (e: Exception) {
        toast("Auf diesem Gerät gibt es keinen Dateidialog.")
        false
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val result = data?.takeIf { resultCode == RESULT_OK }
        when (requestCode) {
            REQUEST_FILE -> {
                val several = result?.clipData?.let { clip -> List(clip.itemCount) { clip.getItemAt(it).uri } }
                val uris = several ?: listOfNotNull(result?.data)
                // Auch ein Abbruch muss ankommen, sonst öffnet das Feld nie wieder einen Dialog.
                fileChooser?.onReceiveValue(uris.toTypedArray().takeIf { it.isNotEmpty() })
                fileChooser = null
            }
            REQUEST_EXPORT -> result?.data?.let(::write)
        }
    }

    private fun write(uri: Uri) = call("forgeApp.code()") { json ->
        val code = JSONTokener(json).nextValue().toString()
        thread {
            val message = try {
                contentResolver.openOutputStream(uri, "wt")!!.use { it.write(code.toByteArray()) }
                "Gespeichert."
            } catch (e: Exception) {
                "Speichern hat nicht geklappt."
            }
            main.post { toast(message) }
        }
    }

    private fun toast(message: String) = Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()

    companion object {
        /** App, in die "In den Chat" einfügt. */
        const val EXTRA_PACKAGE = "de.hazeberry.keyboard.extra.PACKAGE"

        /** Markierter Text, der in FORGE aufgehen soll. An [ForgeReceiver]: der Text für den Chat. */
        const val EXTRA_TEXT = "de.hazeberry.keyboard.extra.TEXT"

        /** Steht als `privateImeOptions` in den Eingabefeldern von FORGE, damit die Tastatur sie erkennt. */
        const val FIELD = "de.hazeberry.keyboard.forge"

        private const val K_CLIP = "known_clip"
        private const val CLIP_NAME = "Zwischenablage"
        private const val REQUEST_FILE = 1
        private const val REQUEST_EXPORT = 2
    }
}

/**
 * "In FORGE öffnen" im Textmenü anderer Apps, unsichtbar. Den Zwischenschritt braucht es, weil Android
 * FORGE sonst trotz `singleTask` in den Stapel der anderen App legt (die App startet das Menü mit
 * `startActivityForResult`). "In den Chat" schöbe dann den Chat selbst nach hinten, und neben einem
 * schon offenen FORGE liefe ein zweites.
 */
class ForgeTextActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(
            Intent(this, ForgeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(ForgeActivity.EXTRA_PACKAGE, referrer?.host)
                .putExtra(ForgeActivity.EXTRA_TEXT, intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString())
        )
        finish()
    }
}

/** Nimmt den Text für den Chat an. Läuft im Prozess der Tastatur, wo sie ihn in der [FileBridge] findet. */
class ForgeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val text = intent.getStringExtra(ForgeActivity.EXTRA_TEXT) ?: return
        FileBridge.put(text, intent.getStringExtra(ForgeActivity.EXTRA_PACKAGE))
        if (isOrderedBroadcast) resultCode = Activity.RESULT_OK
    }
}

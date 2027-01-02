package de.hazeberry.keyboard

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewRenderProcess
import android.webkit.WebViewRenderProcessClient
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowActivity
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowToast
import org.robolectric.shadows.ShadowWebView
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration

/**
 * Das Fenster um FORGE: was hineinkommt, was hinausgeht, und was bei Abstürzen passiert. Die Seite
 * selbst läuft hier nicht (dafür ist [ForgePageTest] da), ihre Antworten gibt [FakeForge].
 */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [FakeForge::class, FakeTask::class])
class ForgeActivityTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val clipboard get() = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private lateinit var controller: ActivityController<ForgeActivity>
    private val activity get() = controller.get()

    @Before
    fun setUp() {
        FakeForge.reset()
        FileBridge.clear()
        select("de.hazeberry.keyboard/.KeyboardService")
    }

    // ------------------------------------------------------------------ Hilfen

    private fun select(keyboard: String) =
        Settings.Secure.putString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, keyboard)

    private fun idle(millis: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    /** Öffnet FORGE wie die Taste </> in [app], oder ohne App wie das Symbol auf dem Startbildschirm. */
    private fun open(app: String? = "com.example.chat", loaded: Boolean = true) {
        val intent = Intent(context, ForgeActivity::class.java).putExtra(ForgeActivity.EXTRA_PACKAGE, app)
        start(intent, loaded)
    }

    private fun start(intent: Intent, loaded: Boolean = true) {
        controller = Robolectric.buildActivity(ForgeActivity::class.java, intent).setup().windowFocusChanged(true)
        idle()
        if (loaded) load()
    }

    private fun web(): WebView? = find(activity.window.decorView, WebView::class.java)

    private fun <T : View> find(view: View, type: Class<T>): T? {
        if (type.isInstance(view)) return type.cast(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) find(view.getChildAt(i), type)?.let { return it }
        return null
    }

    private fun load() {
        web()!!.webViewClient.onPageFinished(web()!!, ForgePage.ADDRESS)
        idle()
    }

    private fun copy(text: String, minute: Long = 1) {
        clipboard.setPrimaryClip(ClipData.newPlainText("", text))
        // Robolectric setzt den Zeitpunkt nicht, das echte Android schon.
        ClipDescription::class.java.getDeclaredMethod("setTimestamp", java.lang.Long.TYPE)
            .apply { isAccessible = true }.invoke(clipboard.primaryClipDescription, minute * 60_000)
    }

    /** Was app.js melden würde, etwa nach einem Tipp auf "In den Chat". */
    private fun message(vararg messages: JSONObject) {
        FakeForge.answers["forgeApp.take()"] = JSONArray(messages.toList()).toString()
        assertTrue(web()!!.webViewClient.shouldOverrideUrlLoading(web()!!, request("forge:app")))
        idle()
    }

    private fun chat(code: String, log: String = "", mode: String = "worker") =
        message(JSONObject().put("type", "chat").put("code", code).put("mode", mode).put("log", log))

    private fun request(url: String, mainFrame: Boolean = true) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame() = mainFrame
        override fun isRedirect() = false
        override fun hasGesture() = false
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }

    private fun answer(url: String, mainFrame: Boolean = true) =
        web()!!.webViewClient.shouldInterceptRequest(web()!!, request(url, mainFrame))!!.data.readBytes().decodeToString()

    private fun question(): AlertDialog? = ShadowAlertDialog.getLatestAlertDialog()?.takeIf { it.isShowing }
    private fun toast(): String = ShadowToast.getTextOfLatestToast().orEmpty()
    private fun inBackground() = FakeForge.movedToBack
    private fun opened(): JSONObject? = FakeForge.calls.lastOrNull { it.startsWith("forgeApp.open(") }
        ?.let { JSONObject(it.removePrefix("forgeApp.open(").removeSuffix(")")) }

    private fun crash(view: WebView) = view.webViewClient.onRenderProcessGone(view, object : RenderProcessGoneDetail() {
        override fun didCrash() = true
        override fun rendererPriorityAtExit() = 0
    })

    // ------------------------------------------------------------------ Seite

    @Test
    fun servesOnlyItsOwnPage() {
        open()
        val page = answer(ForgePage.ADDRESS)
        assertTrue("forgeApp" in page && "id=\"editor\"" in page)
        assertEquals("", answer("https://example.com/bild.png", mainFrame = false))
        assertEquals("Nur die Hauptseite", "", answer(ForgePage.ADDRESS, mainFrame = false))
        // Links führen nirgendwohin.
        assertTrue(web()!!.webViewClient.shouldOverrideUrlLoading(web()!!, request("https://example.com/")))
        assertNull(shadowOf(activity).nextStartedActivity)
    }

    /** Kernversprechen der App. */
    @Test
    fun appHasNoInternetPermission() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        assertFalse(info.requestedPermissions.orEmpty().any { "INTERNET" in it })
    }

    /**
     * Hängt der Code, muss die Tastatur weiterlaufen: eigener Prozess. Der Empfänger dagegen gehört zu
     * ihr, sonst fände sie den Text nicht. Robolectric kennt keine Prozesse, deshalb der Blick ins Manifest.
     */
    @Test
    fun onlyTheReceiverSharesTheProcessOfTheKeyboard() {
        val manager = context.packageManager
        for (window in listOf(ForgeActivity::class.java, ForgeTextActivity::class.java)) {
            assertEquals("${context.packageName}:forge", manager.getActivityInfo(ComponentName(context, window), 0).processName)
        }
        val receiver = manager.getReceiverInfo(ComponentName(context, ForgeReceiver::class.java), 0)
        val keyboard = manager.getServiceInfo(ComponentName(context, KeyboardService::class.java), 0)
        assertEquals(keyboard.processName, receiver.processName)
        assertFalse("Sonst könnte jede App Text in den Chat schmuggeln", receiver.exported)
    }

    /** Daran erkennt die Tastatur, dass Code getippt wird. */
    @Test
    fun editorIntroducesItselfToTheKeyboard() {
        open()
        val info = EditorInfo()
        web()!!.onCreateInputConnection(info)
        assertEquals(ForgeActivity.FIELD, info.privateImeOptions)
    }

    @Test
    fun tellsWhatIsMissingWhenThePageDoesNotStart() {
        FakeForge.answers["!!window.forgeApp && forgeApp.started()"] = "false"
        open()
        assertNull(web())
        assertTrue("WebView" in find(activity.window.decorView, TextView::class.java)!!.text)
    }

    // ------------------------------------------------------------------ Code hinein

    @Test
    fun offersCopiedCodeOnceAndOpensIt() {
        copy("Hier dein Spiel:\n```html\n<p id=x>Hallo</p><script>x.title = 1</script>\n```\nViel Spaß!")
        open(loaded = false)
        val dialog = question()!!
        assertTrue("Der Code selbst steht da, nicht die Antwort", "<p id=x>" in shadowOf(dialog).message)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idle()
        assertNull("Wartet, bis FORGE geladen ist", opened())
        load()
        val code = opened()!!
        assertEquals("Zwischenablage.html", code.getString("name"))
        assertEquals("dom", code.getString("mode"))
        assertEquals("<p id=x>Hallo</p><script>x.title = 1</script>", code.getString("code"))

        controller.pause().stop()
        open()
        assertNull("Dieselbe Kopie fragt nicht noch einmal", question())
    }

    @Test
    fun doesNotAskForOrdinaryText() {
        copy("Treffen wir uns morgen um 8?")
        open()
        assertNull(question())
    }

    @Test
    fun opensMarkedTextFromOtherApps() {
        val menu = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
        val entry = context.packageManager.queryIntentActivities(menu, 0).single().activityInfo
        assertEquals(ForgeTextActivity::class.java.name, entry.name)

        copy("let kopie = 1;")
        val step = Robolectric.buildActivity(
            ForgeTextActivity::class.java,
            menu.putExtra(Intent.EXTRA_PROCESS_TEXT, "console.log(1);")
                .putExtra(Intent.EXTRA_REFERRER, Uri.parse("android-app://com.example.chat"))
        ).create().get()
        assertTrue(step.isFinishing)
        val intent = shadowOf(step).nextStartedActivity
        // Im Stapel der anderen App schöbe "In den Chat" den Chat selbst nach hinten.
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)

        start(intent)
        assertNull("Hier zählt die Markierung, nicht die Zwischenablage", question())
        assertEquals("Auswahl.js", opened()!!.getString("name"))
        assertEquals("worker", opened()!!.getString("mode"))
        chat("console.log(2);")
        assertEquals("```js\nconsole.log(2);\n```\n", FileBridge.take("com.example.chat"))
    }

    @Test
    fun openButtonTakesAnyTextButExplainsForeignCode() {
        open(null)
        message(JSONObject().put("type", "clip"))
        assertEquals("In der Zwischenablage ist kein Text.", toast())
        copy("```python\nprint(1)\n```")
        message(JSONObject().put("type", "clip"))
        assertEquals("Kein HTML, CSS oder JavaScript gefunden.", toast())
        assertNull(opened())
        copy("nur ein Satz", minute = 2)
        message(JSONObject().put("type", "clip"))
        assertEquals("nur ein Satz", opened()!!.getString("code"))
    }

    // ------------------------------------------------------------------ In den Chat

    @Test
    fun codeGoesToTheAppForgeWasOpenedFrom() {
        open()
        chat("let a = 1;")
        assertEquals("Bereit. Tippe ins Eingabefeld.", toast())
        assertTrue(inBackground())
        assertNull("Nur für den Chat", FileBridge.take("com.example.other"))
        assertEquals("```js\nlet a = 1;\n```\n", FileBridge.take("com.example.chat"))
    }

    @Test
    fun outputLetsYouChoose() {
        open()
        chat("fehlt();", log = "Fehler: fehlt is not defined (Zeile 1)")
        assertNull("Erst wählen", FileBridge.take("com.example.chat"))
        shadowOf(question()).clickOnItem(0)
        idle()
        val output = FileBridge.take("com.example.chat")!!
        assertTrue(output, "Fehler: fehlt is not defined" in output && "fehlt();" !in output)

        chat("fehlt();", log = "Fehler: fehlt is not defined (Zeile 1)")
        shadowOf(question()).clickOnItem(1)
        idle()
        assertEquals("```js\nfehlt();\n```\n", FileBridge.take("com.example.chat"))

        chat("fehlt();", log = "Fehler: fehlt is not defined (Zeile 1)")
        shadowOf(question()).clickOnItem(2)
        idle()
        val both = FileBridge.take("com.example.chat")!!
        assertTrue(both, "fehlt();" in both && "Fehler: fehlt is not defined" in both)
    }

    /** Vom Startbildschirm geöffnet oder mit fremder Tastatur gibt es niemanden, der einfügt. */
    @Test
    fun fallsBackToTheClipboard() {
        open(null)
        chat("let a = 1;")
        assertEquals("```js\nlet a = 1;\n```\n", clipboard.primaryClip!!.getItemAt(0).text.toString())
        assertEquals("Kopiert. Jetzt im Chat einfügen.", toast())
        assertFalse("Ohne Chat bleibt FORGE vorn", inBackground())

        select("com.other/.Keyboard")
        open()
        chat("let b = 2;")
        assertEquals("```js\nlet b = 2;\n```\n", clipboard.primaryClip!!.getItemAt(0).text.toString())
        assertFalse(FileBridge.hasPending())
        assertTrue(inBackground())
    }

    @Test
    fun saysWhenThereIsNothingOrTooMuch() {
        open()
        chat("  \n")
        assertEquals("Der Editor ist leer.", toast())
        chat("x".repeat(FilePickerActivity.MAX_CHARS + 1))
        assertEquals("Zu lang für den Chat (höchstens 100.000 Zeichen).", toast())
        assertFalse(FileBridge.hasPending())
    }

    // ------------------------------------------------------------------ Dateien

    @Test
    fun exportWritesTheCodeToTheChosenFile() {
        open()
        message(JSONObject().put("type", "export").put("name", "forge-code.html"))
        val request = shadowOf(activity).nextStartedActivityForResult
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, request.intent.action)
        assertEquals("forge-code.html", request.intent.getStringExtra(Intent.EXTRA_TITLE))
        val uri = Uri.parse("content://dateien/1")
        val written = ByteArrayOutputStream()
        shadowOf(context.contentResolver).registerOutputStream(uri, written)
        FakeForge.answers["forgeApp.code()"] = JSONObject.quote("<p>\"Größe\" & 1</p>\n")
        shadowOf(activity).receiveResult(request.intent, Activity.RESULT_OK, Intent().setData(uri))
        val end = System.currentTimeMillis() + 10_000
        while (toast() != "Gespeichert." && System.currentTimeMillis() < end) { idle(); Thread.sleep(10) }
        assertEquals("Gespeichert.", toast())
        assertEquals("<p>\"Größe\" & 1</p>\n", written.toString("UTF-8"))
    }

    private class Params(private val types: Array<String>, private val multiple: Boolean) : WebChromeClient.FileChooserParams() {
        override fun getMode() = if (multiple) MODE_OPEN_MULTIPLE else MODE_OPEN
        override fun getAcceptTypes() = types
        override fun isCaptureEnabled() = false
        override fun getTitle(): CharSequence? = null
        override fun getFilenameHint(): String? = null
        override fun createIntent() = Intent()
    }

    @Test
    fun fileFieldsAlwaysGetAnAnswer() {
        open()
        val answers = ArrayList<List<Uri>?>()
        fun choose(params: Params) {
            val callback = ValueCallback<Array<Uri>> { answers += it?.toList() }
            assertTrue(web()!!.webChromeClient!!.onShowFileChooser(web()!!, callback, params))
        }
        choose(Params(arrayOf(".html", ".js"), multiple = false))
        var request = shadowOf(activity).nextStartedActivityForResult
        assertNull("Endungen versteht der Dialog nicht", request.intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES))
        shadowOf(activity).receiveResult(request.intent, Activity.RESULT_CANCELED, null)
        assertEquals(listOf(null), answers)

        choose(Params(arrayOf("image/*"), multiple = true))
        request = shadowOf(activity).nextStartedActivityForResult
        assertEquals(listOf("image/*"), request.intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)!!.toList())
        val uris = listOf(Uri.parse("content://a/1"), Uri.parse("content://a/2"))
        val clip = ClipData.newRawUri("", uris[0]).apply { addItem(ClipData.Item(uris[1])) }
        shadowOf(activity).receiveResult(request.intent, Activity.RESULT_OK, Intent().apply { clipData = clip })
        assertEquals(uris, answers.last())
    }

    // ------------------------------------------------------------------ Zurück, Speichern, Abstürze

    @Test
    fun backClosesFirstAndThenReturnsToTheChat() {
        open()
        FakeForge.answers["forgeApp.back()"] = "true"
        activity.onBackPressed()
        idle(1000)
        assertFalse(inBackground())
        FakeForge.answers["forgeApp.back()"] = "false"
        activity.onBackPressed()
        idle()
        assertTrue(inBackground())
        assertFalse("FORGE bleibt offen", activity.isFinishing)
    }

    @Test
    fun backWorksEvenWhenTheCodeHangs() {
        open()
        FakeForge.silent = true
        activity.onBackPressed()
        idle(400)
        assertFalse(inBackground())
        idle(200)
        assertTrue(inBackground())
    }

    @Test
    fun codeSurvivesTheEndOfTheApp() {
        open()
        FakeForge.answers["forgeApp.save()"] = """{"forge5":"let a = '</script>';","forge-app-stand":"3"}"""
        controller.pause().stop().destroy()
        idle()
        assertFalse(FakeForge.timersRun)
        open()
        assertTrue("Der Prozess lebt noch, seine Zeitgeber standen still", FakeForge.timersRun)
        val page = answer(ForgePage.ADDRESS)
        val stand = page.substringAfter("var forgeStand=").substringBefore(";</script>")
        assertEquals("let a = '</script>';", JSONObject(stand).getString("forge5"))
        assertFalse("Hier endete die Seite mittendrin", "</script" in stand)

        // Hängt die Seite, darf nichts Halbes die gute Kopie ersetzen.
        FakeForge.answers["forgeApp.save()"] = "null"
        controller.pause()
        idle()
        assertTrue("forge5" in File(context.filesDir, "forge.json").readText())
    }

    @Test
    fun crashedCodeRestartsForge() {
        open()
        val first = web()!!
        assertTrue(crash(first))
        idle()
        assertTrue(toast().startsWith("Der Code wurde beendet."))
        val second = web()!!
        assertNotSame(first, second)
        assertTrue("Der alte WebView ist weg", shadowOf(first).wasDestroyCalled())

        // Stürzt es schon beim Laden immer wieder ab, ist irgendwann Schluss.
        repeat(3) { crash(web()!!) }
        assertNull(web())
        assertNotNull(find(activity.window.decorView, TextView::class.java))
        // Beim nächsten Öffnen gibt es einen neuen Versuch.
        controller.pause().stop().start().resume()
        assertNotNull(web())
    }

    @Test
    fun crashInTheBackgroundWaitsUntilSomeoneReturns() {
        open()
        controller.pause().stop()
        crash(web()!!)
        assertNull(web())
        controller.start().resume()
        assertNotNull(web())
        assertTrue(FakeForge.timersRun)
    }

    @Test
    fun hangingCodeCanBeEnded() {
        open(loaded = false)
        var ended = 0
        val process = object : WebViewRenderProcess() {
            override fun terminate(): Boolean { ended++; return true }
        }
        fun hang() = web()!!.webViewRenderProcessClient!!.onRenderProcessUnresponsive(web()!!, process)
        hang()
        assertNull("Beim Laden läuft noch kein Code", question())
        load()
        hang()
        assertEquals("Der Code reagiert nicht", shadowOf(question()).title)
        hang() // Android meldet sich alle 5 Sekunden wieder, es bleibt bei einer Frage.
        assertEquals(1, ShadowAlertDialog.getShownDialogs().size)
        question()!!.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idle()
        assertEquals(1, ended)

        hang()
        web()!!.webViewRenderProcessClient!!.onRenderProcessResponsive(web()!!, process)
        assertNull("Es geht doch weiter", question())
    }
}

/** Steht für die Seite: merkt sich Aufrufe und gibt vorbereitete Antworten, wie ein WebView als JSON. */
@Implements(WebView::class)
class FakeForge : ShadowWebView() {

    @Implementation
    override fun evaluateJavascript(script: String, callback: ValueCallback<String>?) {
        calls += script
        if (!silent) callback?.onReceiveValue(answers[script] ?: "null")
    }

    @Implementation
    fun getWebViewRenderProcessClient() = processClient

    @Implementation
    fun setWebViewRenderProcessClient(client: WebViewRenderProcessClient?) { processClient = client }

    private var processClient: WebViewRenderProcessClient? = null

    @Implementation
    fun pauseTimers() { timersRun = false }

    @Implementation
    fun resumeTimers() { timersRun = true }

    companion object {
        val calls = ArrayList<String>()
        val answers = HashMap<String, String>()

        /** true: Der Code hängt, es kommen keine Antworten. */
        var silent = false
        var movedToBack = false

        /** Gilt wie in Android für alle WebViews der App, auch für spätere. */
        var timersRun = true

        fun reset() {
            calls.clear()
            answers.clear()
            answers["!!window.forgeApp && forgeApp.started()"] = "true"
            silent = false
            movedToBack = false
            timersRun = true
        }
    }
}

/** Merkt sich, ob FORGE dem Chat Platz gemacht hat. */
@Implements(Activity::class)
class FakeTask : ShadowActivity() {

    @Implementation
    public override fun moveTaskToBack(nonRoot: Boolean): Boolean {
        FakeForge.movedToBack = true
        return true
    }
}

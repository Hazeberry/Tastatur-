# Hazeberry Keyboard – Regressionstest

Der Testlauf vom 29. November 2026 überprüfte die Abnahmekriterien aus dem Handoff auf `main` bei `db5f24c`. Seit dem Review-Stand `7158908` hatte sich ausschließlich das Handoff-Dokument geändert. [Handoff.md](../Handoff.md) · [Getesteter Commit](https://github.com/Hazeberry/Tastatur-/tree/db5f24c483eec815001c23d3bd30ff84907ecc37)

Nachtrag: Die sechs Fehler sind inzwischen behoben, und die Zusatztests gehören zu `TermuxAndroidTest`. Der siebte heißt dort `emptyShortcutOutputKeepsShortcutAndSpace`, weil das Kürzel bei leerer Ausgabe jetzt stehen bleibt. Der Rest dieses Dokuments beschreibt den Stand `db5f24c`.

## Testlauf

Mit Java 17, Gradle 8.7 und Android SDK 34 bestanden alle 85 vorhandenen Tests. Der Debug-Build war erfolgreich und `apksigner verify` bestätigte die APK-Signatur.

In einem separaten Checkout liefen 19 Tests aus `TermuxAndroidTest` unter Robolectric. Die 12 vorhandenen Tests bestanden, darunter das selbst getippte Kürzel, die unveränderte Markierung und das Ersetzen eines vollständigen Felds. Von den sieben Zusatztests reproduzierten sechs offene Fehler. Der siebte dokumentierte das Verhalten bei leerer Ausgabe. [TermuxAndroidTest.kt](../app/src/test/java/de/hazeberry/keyboard/TermuxAndroidTest.kt)

| Handoff | Zusatztest | Erwartung | Beobachtung bei `db5f24c` |
| --- | --- | --- | --- |
| 2 | `importedShortcutDoesNotRunWhenSpaceIsTyped` | Nach dem Import von Text mit einem Kürzel am Ende löst ein getipptes Leerzeichen keinen Skriptaufruf aus. | Der simulierte Termux-Client erhielt einen Aufruf. |
| 3a | `movingToAnIdenticalSelectionUsesClipboard` | Beim Wechsel zu einer gleichlautenden Markierung bleibt das Feld erhalten. Die Ausgabe landet in der Zwischenablage. | Die zweite markierte Stelle wurde überschrieben. |
| 3a | `differentInputSessionWithSameFieldIdUsesClipboard` | Beim Feldwechsel landet die Ausgabe in der Zwischenablage, auch wenn App, Feld-ID und Auswahltext übereinstimmen. | Die Ausgabe wurde in das neue Feld eingesetzt. |
| 3b | `extractedTextWithNonzeroOffsetDoesNotChangeField` | Ein Auszug mit positivem `startOffset` führt zu keiner Feldänderung. | Ein Bereich am Feldanfang wurde ersetzt. |
| 3b | `extractedTextWithPartialUpdateOffsetsDoesNotChangeField` | Ein als Teilaktualisierung markierter Auszug führt zu keiner Feldänderung. | Die Ausgabe wurde in das Feld eingesetzt. |
| 3b | `editorRejectingSelectionLeavesWholeFieldUntouchedAndUsesClipboard` | Bei `setSelection() == false` bleibt das Feld erhalten. Die Ausgabe landet in der Zwischenablage. | Die Ausgabe wurde am Cursor angehängt. |
| 5 | `emptyShortcutOutputDocumentsCurrentBehavior` | Der Test hält das Ist-Verhalten fest. Die Produktentscheidung im Handoff ist offen. | Bei erfolgreichem Skript mit leerer Ausgabe wurde das Kürzel entfernt. Ein Leerzeichen blieb stehen. |

Die Codeprüfung zu Punkt 1 bestätigte die fehlende Token-Prüfung für `ACTION_SIGNATURE_DUE` und `ACTION_RESET`. Die Abnahme mit Termux und Tasker auf einem Android-Gerät, der signierte Release-Build mit R8 und der Gradle-Wrapper-Test aus einem frischen Checkout stehen aus. [TaskerReceiver.kt](../app/src/main/java/de/hazeberry/keyboard/TaskerReceiver.kt) · [Handoff.md](../Handoff.md#prioritäten)

## Testlauf wiederholen

Im Checkout von `db5f24c` mit Java 17, Gradle 8.7 und Android SDK 34 ausführen.

```sh
gradle testDebugUnitTest assembleDebug
"$ANDROID_HOME/build-tools/34.0.0/apksigner" verify app/build/outputs/apk/debug/app-debug.apk
```

Den unten aufgeführten Diff als `termux-regression.patch` speichern und in einer separaten Arbeitskopie von `db5f24c` anwenden. Der gezielte Testlauf endet auf diesem Stand mit sechs erwarteten Fehlschlägen. Der HTML-Bericht liegt unter `app/build/reports/tests/testDebugUnitTest/index.html`.

```sh
git apply --check /pfad/zu/termux-regression.patch
git apply /pfad/zu/termux-regression.patch
gradle testDebugUnitTest --tests de.hazeberry.keyboard.TermuxAndroidTest
```

<details>
<summary>Diff für die sieben Robolectric-Zusatztests</summary>

```diff
diff --git a/app/src/test/java/de/hazeberry/keyboard/TermuxAndroidTest.kt b/app/src/test/java/de/hazeberry/keyboard/TermuxAndroidTest.kt
index 28a4807..9908a3b 100644
--- a/app/src/test/java/de/hazeberry/keyboard/TermuxAndroidTest.kt
+++ b/app/src/test/java/de/hazeberry/keyboard/TermuxAndroidTest.kt
@@ -49,6 +49,8 @@ class TermuxAndroidTest {
         val text = StringBuilder(initial)
         var start = initial.length
         var end = initial.length
+        var selectionAccepted = true
+        var extractedTextOverride: ExtractedText? = null
 
         val connection: InputConnection = Proxy.newProxyInstance(
             InputConnection::class.java.classLoader, arrayOf(InputConnection::class.java)
@@ -58,7 +60,13 @@ class TermuxAndroidTest {
                     val s = (a[0] as CharSequence).toString()
                     text.replace(start, end, s); start += s.length; end = start; true
                 }
-                "setSelection" -> { start = a[0] as Int; end = a[1] as Int; true }
+                "setSelection" -> {
+                    if (selectionAccepted) {
+                        start = a[0] as Int
+                        end = a[1] as Int
+                    }
+                    selectionAccepted
+                }
                 "deleteSurroundingText" -> {
                     val n = minOf(a[0] as Int, start)
                     text.delete(start - n, start); start -= n; end -= n; true
@@ -66,7 +74,13 @@ class TermuxAndroidTest {
                 "getTextBeforeCursor" -> text.substring(maxOf(0, start - (a[0] as Int)), start)
                 "getTextAfterCursor" -> text.substring(end, minOf(text.length, end + (a[0] as Int)))
                 "getSelectedText" -> if (start == end) null else text.substring(start, end)
-                "getExtractedText" -> ExtractedText().apply { this.text = this@FakeEditor.text.toString() }
+                "getExtractedText" -> extractedTextOverride ?: ExtractedText().apply {
+                    text = this@FakeEditor.text.toString()
+                    partialStartOffset = -1
+                    partialEndOffset = -1
+                    selectionStart = start
+                    selectionEnd = end
+                }
                 "beginBatchEdit", "endBatchEdit" -> true
                 else -> when (m.returnType) {
                     java.lang.Boolean.TYPE -> false
@@ -91,18 +105,28 @@ class TermuxAndroidTest {
     @After
     fun tearDown() {
         KeyboardService.testTermux = null
+        FileBridge.clear()
     }
 
     private fun keyboard(editor: FakeEditor, type: Int = InputType.TYPE_CLASS_TEXT): KeyboardService {
         val service = Robolectric.buildService(KeyboardService::class.java).create().get()
         val info = EditorInfo().apply { packageName = "com.example.chat"; inputType = type; fieldId = 42 }
-        fun set(name: String, value: Any?) =
-            InputMethodService::class.java.getDeclaredField(name).apply { isAccessible = true }.set(service, value)
-        set("mStartedInputConnection", editor.connection)
-        set("mInputEditorInfo", info)
+        connect(service, editor, info)
         return service
     }
 
+    private fun connect(service: KeyboardService, editor: FakeEditor, info: EditorInfo) {
+        InputMethodService::class.java.getDeclaredField("mStartedInputConnection")
+            .apply { isAccessible = true }.set(service, editor.connection)
+        InputMethodService::class.java.getDeclaredField("mInputEditorInfo")
+            .apply { isAccessible = true }.set(service, info)
+        service.onStartInput(info, false)
+    }
+
+    private fun clipboardText(): String? =
+        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
+            .primaryClip?.getItemAt(0)?.text?.toString()
+
     private fun typeChars(service: KeyboardService, s: String) = s.forEach { service.onChar(it.toString()) }
 
     // ------------------------------------------------------------------ Aktionen
@@ -214,6 +238,116 @@ class TermuxAndroidTest {
         assertEquals("14:05", clip.getItemAt(0).text.toString())
     }
 
+    @Test
+    fun importedShortcutDoesNotRunWhenSpaceIsTyped() {
+        val editor = FakeEditor("")
+        val service = keyboard(editor)
+        val info = service.currentInputEditorInfo
+        FileBridge.put("Import ;;datum", info.packageName)
+        service.onStartInput(info, false)
+        assertEquals("Import ;;datum", editor.toString())
+
+        typeChars(service, " ")
+        assertEquals("Import ;;datum ", editor.toString())
+        assertEquals("Aufrufe nach Dateiimport", 0, fake.calls.size)
+    }
+
+    @Test
+    fun movingToAnIdenticalSelectionUsesClipboard() {
+        val editor = FakeEditor("eins eins").apply { start = 0; end = 4 }
+        val service = keyboard(editor)
+        service.runAction("standard")
+        assertEquals("eins", fake.calls.single().stdin)
+
+        editor.start = 5
+        editor.end = 9
+        service.onUpdateSelection(0, 4, 5, 9, -1, -1)
+        fake.answer("EINS")
+
+        assertEquals("eins eins", editor.toString())
+        assertEquals("EINS", clipboardText())
+    }
+
+    @Test
+    fun differentInputSessionWithSameFieldIdUsesClipboard() {
+        val original = FakeEditor("eins").apply { start = 0; end = 4 }
+        val service = keyboard(original)
+        service.runAction("standard")
+        assertEquals("eins", fake.calls.single().stdin)
+
+        val anotherField = FakeEditor("eins").apply { start = 0; end = 4 }
+        val previousInfo = service.currentInputEditorInfo
+        val newInfo = EditorInfo().apply {
+            packageName = previousInfo.packageName
+            inputType = previousInfo.inputType
+            fieldId = previousInfo.fieldId
+        }
+        connect(service, anotherField, newInfo)
+        fake.answer("EINS")
+
+        assertEquals("eins", original.toString())
+        assertEquals("eins", anotherField.toString())
+        assertEquals("EINS", clipboardText())
+    }
+
+    @Test
+    fun extractedTextWithNonzeroOffsetDoesNotChangeField() {
+        val editor = FakeEditor("vorne hinten").apply {
+            extractedTextOverride = ExtractedText().apply {
+                text = "hinten"
+                startOffset = 6
+                partialStartOffset = -1
+                partialEndOffset = -1
+                selectionStart = 6
+                selectionEnd = 6
+            }
+        }
+        keyboard(editor).runAction("standard")
+        if (fake.calls.isNotEmpty()) fake.answer("HINTEN")
+
+        assertEquals("vorne hinten", editor.toString())
+    }
+
+    @Test
+    fun extractedTextWithPartialUpdateOffsetsDoesNotChangeField() {
+        val editor = FakeEditor("vorne hinten").apply {
+            extractedTextOverride = ExtractedText().apply {
+                text = "vorne"
+                startOffset = 0
+                partialStartOffset = 0
+                partialEndOffset = 5
+                selectionStart = 12
+                selectionEnd = 12
+            }
+        }
+        keyboard(editor).runAction("standard")
+        if (fake.calls.isNotEmpty()) fake.answer("VORNE")
+
+        assertEquals("vorne hinten", editor.toString())
+    }
+
+    @Test
+    fun editorRejectingSelectionLeavesWholeFieldUntouchedAndUsesClipboard() {
+        val editor = FakeEditor("Entwurf").apply { selectionAccepted = false }
+        keyboard(editor).runAction("standard")
+        assertEquals("Entwurf", fake.calls.single().stdin)
+        fake.answer("ERGEBNIS")
+
+        assertEquals("Entwurf", editor.toString())
+        assertEquals("ERGEBNIS", clipboardText())
+    }
+
+    @Test
+    fun emptyShortcutOutputDocumentsCurrentBehavior() {
+        val editor = FakeEditor("")
+        val service = keyboard(editor)
+        typeChars(service, ";;datum ")
+        assertEquals(1, fake.calls.size)
+        fake.answer("\n")
+
+        assertEquals(" ", editor.toString())
+    }
+
     // ------------------------------------------------------------------ Echter Client: Intent und Rückgabe
 
     @Test
```

</details>

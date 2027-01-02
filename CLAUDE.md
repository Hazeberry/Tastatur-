# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Projekt

Android-Tastatur (Kotlin, ein Modul `app`, Paket `de.hazeberry.keyboard`) für lange KI-Chats:
setzt automatisch eine "Signatur" (Ziel/Regeln/Stand) vor Nachrichten, kann über die Taste 📁
den Text von Dateien einfügen oder Dateien anhängen und öffnet über `</>` FORGE, einen Arbeitsraum für
Code. Alles läuft offline auf dem Gerät.
README, Code-Kommentare und alle Texte für Nutzer sind **deutsch**.

## Befehle

Voraussetzungen: JDK 17, Gradle 8.7+ (kein Wrapper im Repo; CI nutzt 8.7), Android SDK 34.
Lokal braucht es `local.properties` mit `sdk.dir=...` (steht in `.gitignore`).

```bash
gradle assembleDebug                      # Debug-APK -> app/build/outputs/apk/debug/
gradle testDebugUnitTest                  # alle Tests (JVM + Robolectric)
gradle testDebugUnitTest --tests '*MoreFormatsTest*'               # eine Testklasse
gradle testDebugUnitTest --tests '*MoreFormatsTest.encrypted7z'    # ein Test
gradle lintDebug                          # Bericht: app/build/reports/lint-results-debug.txt
```

CI (`.github/workflows/build.yml`) führt bei jedem Push/PR erst die Tests, dann `assembleDebug`
aus; ein Tag `v*` hängt die APK an ein Release. Es gibt nur Debug-APKs. Ihr Schlüssel kommt aus dem
Repository-Secret `DEBUG_KEYSTORE` (base64 einer `debug.keystore`, Alias `androiddebugkey`, Passwort
`android`), damit sich neue Versionen über alte installieren lassen. Fehlt es, bekommt jede APK einen
neuen Schlüssel. Das Repository ist öffentlich: den Schlüssel nie einchecken.
Robolectric braucht zwei Android-Abbilder (14 und 15, zusammen ~350 MB) und lädt sie lokal beim ersten
Lauf aus Maven Central. In der CI macht das ein eigener Schritt mit Zwischenspeicher und zweiter Quelle,
weil Maven Central Abrufe manchmal ablehnt. Bei einer neuen Robolectric-Version oder einem anderen `sdk`
dort Fassungen, Prüfsummen und Cache-Schlüssel mitziehen.

## Architektur

### Tastatur und Signatur
- `KeyboardService` (InputMethodService): komplette UI programmatisch (keine XML-Layouts),
  Signatur-Logik, Erkennung "Nachricht gesendet" (Feld war gefüllt und ist jetzt leer, siehe
  `trackMessage`). Alles Getippte läuft über `type()`, Text aus Dateien und Skripten über
  `insertText()`; beide stellen bei leerem Feld eine fällige Signatur voran. Passwortfelder
  (`isSensitiveField`) sind überall ausgenommen.
- Dass die App ein Feld geleert hat, erfährt die Tastatur auf drei Wegen: als neue Cursorstelle
  (`onUpdateSelection`), als Neustart des Felds (`onStartInput` mit `restarting = true`: `setText("")` und
  das Compose-Textfeld mit `value`) oder erst bei der Rückkehr, wenn die App vorher den Fokus wegnimmt.
  Ein Neustart kann auch das nächste Feld eines Formulars sein, deshalb zählt er nur bei `isChatField`.
  Keine Antwort der App (`null`) heißt nie "leer", und eine Markierung ist Text.
- Meldungen zeigt die Tastatur nur über `showMessage`: über der untersten Tastenreihe, Berührungen
  gehen durch, und bei geschlossener Tastatur wartet die Meldung bis zu 3 Minuten. Ein Toast käme ab
  Android 13 nicht an, denn das System unterdrückt ihn bei Apps ohne Benachrichtigungsrecht, die nicht
  im Vordergrund sind, und eine Tastatur zählt nicht dazu. In den Activities sind Toasts richtig. Ab
  Android 12 zeigen sie nur zwei Zeilen, rund 65 Zeichen: kurz halten, das Wichtigste zuerst.
- Die Umschalttaste hat eine eigene Berührungslogik (`onShiftTouch`), weil sie schon beim Berühren
  wirken muss. Tasten mit Langdruck entscheiden sonst erst beim Loslassen.
- `KeySound` spielt zu jeder Taste einen Klang (`SoundPool`, Nutzungsart "Systemton", also still bei
  lautlos und Vibration). Alles läuft in seinem eigenen Thread, weil `play()` dort, wo es aufgerufen wird,
  bis zu 10 ms braucht. Welche Fassung kommt, entscheidet der Zufall und **nie der Buchstabe**, sonst
  verriete eine Tonaufnahme den Text. Die Dateien in `res/raw` berechnet `tools/tastenklang.py` (mit Festwerten
  für den Zufall, also jederzeit wiederholbar); 48 kHz und Abspieltempo 1 müssen bleiben, sonst nimmt Android
  den langsamen Weg zum Lautsprecher. Keine fremden Aufnahmen einbauen: Ihre Herkunft ist selten klar.
- `SignatureStore`: alle Einstellungen in SharedPreferences. `TaskerReceiver`: Broadcast-API,
  Signatur ändern nur mit Token. `SettingsActivity`: Einrichtung, UI ebenfalls programmatisch;
  speichert beim Verlassen alle Felder, die Signatur aber nur, wenn sie dort geändert wurde
  (sonst ginge eine verloren, die Tasker inzwischen gesetzt hat).

### Datei-Taste 📁 (Ablauf über mehrere Dateien)
1. `KeyboardService.openFilePicker` startet `FilePickerActivity` (durchsichtig, eigener Task) und
   gibt `packageName` und `contentMimeTypes` des aktuellen Eingabefelds als Extras mit. Ist noch
   ein Dateidialog offen, holt Android nur den nach vorn, ohne die neuen Extras. Gehört er zu einer
   anderen App (`isOpenFor`), wird er deshalb per `FLAG_ACTIVITY_CLEAR_TASK` ersetzt.
2. `FilePickerActivity` öffnet das Storage Access Framework (keine Speicher-Berechtigung) und
   verarbeitet die Auswahl in **einem Hintergrund-Thread**, mit Zwischendateien in einem eigenen
   Ordner je Aufruf (`workDir`). Rückfragen (Text oder Anhang, Archiv-Auswahl, Passwort) laufen
   über `ask { answer -> Dialog }`: zeigt den Dialog auf dem Main-Thread und blockiert den Worker
   per `CountDownLatch`. Abbruch -> `CancelledException`.
3. Der Text wird in `FilePickerActivity.deliver` zusammengesetzt (`FileCompose.build`:
   `[Datei: name]`-Blöcke, Trennlinie, Abfrage; Abfrage-Vorlagen kommen aus
   `SignatureStore.queryTemplates`, ein Textformat mit `=== Name`-Zeilen, damit Markdown in den
   Abfragen erlaubt bleibt). Standard ist `showPreview` (Abfrage wählen, Dateien abwählen,
   "Einfügen" oder "In Zwischenablage"); ohne Vorschau (`filePreview = false`) wird sofort mit
   `lastQuery` eingefügt. Erst "Einfügen" legt den Text in die `FileBridge`, und erst dann wird
   `lastQuery` gespeichert. Die Signatur kommt danach automatisch davor, weil das Einfügen über
   `insertText()` läuft.
   - Lassen sich Dateien abwählen (`canDeselect`), wird jede bis zur Höchstlänge gelesen. Verteilt
     wird erst in `FileCompose.fit`, damit eine abgewählte Datei Platz schafft. Die Hinweise auf
     Gekürztes und Fehlendes entstehen in `FileCompose.notes` aus den `Part`s.
   - Dialoge der Activity: Views immer mit `builder.context` bauen (die Activity selbst ist dunkel
     und durchsichtig), `showUntilAnswered()` statt `show()` (sonst verwirft ein Tipp daneben
     alles) und höchstens zwei Knöpfe (drei brechen auf kleinen Handys um und verschwinden).
4. Ergebnis geht an `FileBridge` (Singleton im selben Prozess, nur im Speicher, verfällt nach
   3 Minuten, gilt nur für das Ziel-Paket).
5. `KeyboardService.onStartInput` -> `insertPendingFile`: Text per `insertText()` (Signatur greift),
   Anhänge per `commitContent` nur, wenn das Feld den MIME-Typ annimmt.
   Alternativ "Teilen" direkt an die Ziel-App (`<queries>` im Manifest für die Sichtbarkeit).
6. Anhänge liegen als Kopie im Cache und werden über `AttachmentProvider` bereitgestellt
   (nicht exportiert, `grantUriPermissions`, Pfadprüfung, Aufräumen nach 24 h).

### FORGE (Taste `</>`)
- `assets/forge/forge.html` ist eine **unveränderte** Kopie von <https://hazeberry.github.io/FORGE-Sandbox/>
  (Fassung: siehe „Hilfe“ in FORGE). Alles, was nur die App braucht, steht in `app.js` und `app.css`;
  `ForgePage.build` setzt beides hinter die Inhaltsrichtlinie und vor alles andere. Neue Fassung: Datei
  austauschen und `ForgePageTest` laufen lassen, er bemerkt umbenannte Bedienelemente.
- `ForgeActivity` und `ForgeTextActivity` laufen im Prozess **`:forge`**, damit hängender Code die Tastatur
  nicht mitnimmt. Dort gibt es also eine eigene, leere `FileBridge`. "In den Chat" schickt den Text
  deshalb an `ForgeReceiver` (Prozess der Tastatur) und wechselt erst nach dessen Antwort zurück; ab da
  läuft alles über `insertPendingFile` wie bei 📁.
- `ForgeTextActivity` ("In FORGE öffnen" im Textmenü) ist nötig, weil Android `singleTask` übergeht, wenn
  eine App mit `startActivityForResult` startet: FORGE läge sonst im Stapel des Chats, und "In den Chat"
  schöbe den Chat selbst nach hinten.
- Die Seite meldet sich über `location.href = 'forge:app'`, die App holt die Nachrichten mit
  `forgeApp.take()`. Bewusst kein `addJavascriptInterface`: Das könnte auch der Code in der Vorschau rufen.
- WebView schreibt `localStorage` verzögert. Beim Verlassen holt die App deshalb eine Kopie
  (`forgeApp.save()` -> `files/forge.json`) und gibt sie beim Start als `forgeStand` zurück.
- Endlosschleifen im Modus "HTML + JavaScript" blockieren die ganze Seite. Ab Android 10 bietet
  `HangClient` das Beenden an; `onRenderProcessGone` baut danach einen neuen WebView auf.
- In der Tastatur gilt `inForge()`, wenn das Feld `privateImeOptions = ForgeActivity.FIELD` hat: Code-Reihe
  statt Statuszeile, keine Signatur, kein Zählen, nichts aus der `FileBridge` (`isMessageField`). FORGE
  schließt Klammern nicht selbst, daher die Paar-Tasten. ⌫ im leeren Paar schickt zusätzlich eine
  Entf-Taste, denn aus `deleteSurroundingText(1, 1)` macht CodeMirror im WebView eine einzelne ⌫.
- `ForgeCode` ist Android-frei: Codeblöcke aus einer KI-Antwort holen, Modus wählen, getrennt gelieferte
  Dateien zusammensetzen und umgekehrt den Text für den Chat bauen.

### Termux-Anbindung (Taste ▶, Kürzel `;;name`)
- `TermuxClient` startet `com.termux.app.RunCommandService` (Intent `com.termux.RUN_COMMAND`,
  immer `bash` mit Argumenten, stdin per `RUN_COMMAND_STDIN`, Hintergrundmodus) und bekommt das
  Ergebnis über einen **veränderbaren** PendingIntent an den nicht exportierten
  `TermuxResultReceiver` zurück (Bundle `result`: stdout, stderr, exitCode, err == -1 heißt kein
  interner Fehler). Callbacks laufen auf dem Main-Thread, genau einmal (auch bei Timeout).
  Von mehr als 102.400 Zeichen (mit stderr: 51.200) schickt Termux nur das Ende: `stdoutTruncated`.
- `TermuxClient` **verbindet** sich erst mit dem Dienst (`bindService`) und startet ihn dann. Steht der Akku
  von Termux auf "Eingeschränkt", verwirft Android den Start sonst stillschweigend, sobald Termux geschlossen
  ist (`startForegroundService` gibt nur `null` zurück). Solange die Tastatur verbunden ist, gilt Termux als
  benutzt. Getrennt wird erst mit dem Ergebnis.
- `TermuxLogic` ist Android-frei: Konvention `~/.tastatur/aktionen/<name>` (stdin -> stdout) und
  `~/.tastatur/kuerzel <kürzel>`, Namensprüfung, Kürzel-Erkennung, Fehlertexte und das
  Einrichtungsskript (`SETUP_SCRIPT`, ein Kotlin-Rohstring: `$` als `${'$'}` schreiben).
- `KeyboardService.readTarget` liest das Ziel beim Start und noch einmal vor dem Einsetzen. Nur wenn
  beide `TermuxTarget` gleich sind, kommt das Ergebnis ins Feld, sonst in die Zwischenablage.
  - `inputSession` zählt jedes `onStartInput`, auch mit `restarting = true`: So melden Browser und
    Compose den Wechsel zu einem anderen Feld, und die `fieldId` ist dort für alle Felder gleich.
  - Das ganze Feld nur mit nachweislich vollständigem Auszug (`completeFieldText`), sonst startet
    nichts.
  - `setSelection` meldet auf dem Gerät immer Erfolg. Deshalb die Markierung zurücklesen, und zwar
    außerhalb von `beginBatchEdit` (Compose wendet Änderungen darin erst am Ende an).
- Hinter einem Kürzel darf weitergetippt werden: `OpenTrigger` führt mit, was seit dem Start über
  `type()`, `backspace()` und `enter()` dazukam. Ersetzt wird nur, wenn genau das dahinter steht.
  Mehrere offene Kürzel zieht `otherReplaced` nach.
- Kürzel lösen nur aus, wenn sie in `typedBuffer` stehen (nur was über `type()` lief). Leere Ausgabe
  ersetzt nie Text, auch kein Kürzel. Passwortfelder sind gesperrt. Die Funktion ist standardmäßig
  aus (`SignatureStore.termuxEnabled`).
- Die Tastatur greift nie direkt auf Termux-Dateien oder Shared Storage zu (keine
  Speicher-Berechtigung); alles läuft über Befehle in Termux.

### Textextraktion
- `DocumentReader` ist **bewusst frei von Android-Code**, damit die JVM-Tests ohne Gerät laufen.
  Android-Abhängiges wird injiziert: `PdfEngine` (`PdfText`, PDFBox-Android), `OcrEngine`
  (`TesseractOcr`), `Progress` (Fortschritt/Abbruch). Das so lassen.
- `detect()` bestimmt die Dateiart aus Name/MIME **und** Magic Bytes (`sniff`); der Inhalt
  gewinnt, außer bei ZIP-basierten Formaten mit passender Endung. Dann `readFile` -> Dispatch.
- Ergebnis ist immer ein `Part` (Text oder `problem`, plus `needsPassword`/`wrongPassword`,
  `ocr`, `missing` für Lücken trotz Text, `children` bei Archiven). Fehler werden als `ReadProblem` mit deutscher, direkt
  anzeigbarer Meldung geworfen; `PasswordRequired` löst in der Activity den Passwort-Dialog aus;
  `CancelledException` muss immer durchgereicht werden (nie in Generic-Catches schlucken).
- Konvention für Längen: Leser bekommen `maxChars + 1`; `finish()` kürzt und setzt `truncated`.
  Grenzen (100.000 Zeichen gesamt, 100 MB Datei, ZIP-Bomben-Schutz, Verschachtelungstiefe 2)
  stehen als Konstanten in `DocumentReader` bzw. `FilePickerActivity`.
- Formate verteilt auf: `LegacyOffice` (.doc/.xls/.ppt auf Basis von `Cfb`, dem OLE2-Leser;
  PowerPoint über das Persistenz-Verzeichnis, damit Schnellspeicher-Altstände nicht mitkommen),
  `ExcelFormats` (Datums-/Zahlenformat, Tabellenausgabe für .xls und .xlsx), `OfficeCrypto`
  (verschlüsselte .docx/.xlsx/.pptx, Agile + Standard, probiert zuerst das Office-Standardpasswort),
  `Archives` (ZIP via zip4j inkl. CP437-Namen und Passwort, 7z/tar via Commons Compress),
  `RtfText`, `HtmlText` (für EPUB und Outlook-HTML). OOXML/ODF/EPUB parst `DocumentReader` per SAX
  mit gesperrten externen Entitäten.

## Build-Besonderheiten (`app/build.gradle.kts`)
- Nur ARM-ABIs (`abiFilters`) und `jniLibs.useLegacyPackaging = true`, sonst wird die APK durch
  Tesseract ~40 MB statt ~17 MB. BouncyCastle-PQC-Ressourcen sind ausgeschlossen.
- JitPack ist in `settings.gradle.kts` nur für die Gruppe `cz.adaptech.tesseract4android` freigegeben.
- Tesseract-Sprachdaten liegen in `app/src/main/assets/tessdata/` (deu, eng, tessdata_fast) und
  werden zur Laufzeit nach `filesDir/tesseract/tessdata` kopiert (`DATA_VERSION` in `TesseractOcr`).
- Die App hat **keine INTERNET-Berechtigung**; das ist ein Kernversprechen (README) und soll so bleiben.

## Tests
- JVM-Tests: `DocumentReaderTest`, `MoreFormatsTest`, `PdfBoxTest`, `FileComposeTest`. Echte Beispieldateien in
  `app/src/test/resources/samples/` (Herkunft und Passwörter siehe README dort); alles andere
  (ZIP, 7z, tar, verschlüsselte ZIPs, RTF, EPUB) erzeugen die Tests selbst.
- PDFBox braucht außerhalb von Android seine Schriftdaten auf dem Klassenpfad: die Gradle-Aufgabe
  `pdfboxTestResources` entpackt sie aus dem AAR. Auf dem Gerät lädt `PdfText.init(context)` sie aus
  den Assets.
- Robolectric (`AndroidFlowTest`, SDK 34 per `robolectric.properties`): Activity-Abläufe mit
  `EXTRA_NO_PICKER` + `start(uris)`, Fake-OCR über `FilePickerActivity.ocrEngine`, Meldungen über
  `lastToast`/`lastSummary`; Dialoginhalte der Vorschau werden über View-Tags gefunden
  (`query:<Name>`, `file:<n>`, `preview`, `counter`, `notes`, `copy`), Kontrast und Sichtbarkeit der
  Knöpfe werden gemessen (Abschnitt "Aussehen"); Tastatur-Tests nutzen eine Proxy-`InputConnection`.
  Braucht `--add-opens java.base/java.io` (in `build.gradle.kts` gesetzt).
- `KeyboardTestSupport`: `connect()` setzt das Eingabefeld per Reflection, `open()` blendet die Tastatur
  über den echten Android-Ablauf ein (mit Fenster und Größe), `message()` liest ihre Meldung.
  `KeyboardViewTest` tippt darauf mit echten Berührungen, auch mit mehreren Fingern.
- Wer misst, ob Text passt, braucht `@GraphicsMode(NATIVE)`. Sonst ist bei Robolectric jedes Zeichen einen
  Pixel breit, und der Test wird nie rot.
- `SettingsActivityTest` (Robolectric): Abfragen bearbeiten, Rückfragen, Tastenklang, was gespeichert wird.
- `KeySoundTest` prüft Format und Zuordnung der Klangdateien. Wie sie klingen, prüft kein Test. Ohne
  `setStreamVolume` ist das Handy bei Robolectric stumm, und es erklingt nichts.
- FORGE: `ForgeCodeTest` (JVM). `ForgePageTest` führt die echte Seite samt `app.js` in Chrome ohne Fenster
  aus (wird ohne Chrome übersprungen, die CI hat eins). `ForgeActivityTest` (Robolectric) prüft das Fenster
  darum, die Seite spielt dort `FakeForge`. Prozesse und App-Stapel kennt Robolectric nicht.
- Termux: `TermuxLogicTest` führt das echte `SETUP_SCRIPT` mit bash in einem Temp-Home aus und
  ruft die Beispielaktionen und Kürzel auf (wird ohne bash übersprungen). `TermuxAndroidTest`
  ersetzt Termux über `KeyboardService.testTermux` und simuliert das Eingabefeld mit `FakeEditor`
  (Text, Cursor, Markierung; in `KeyboardTestSupport`). Schwierige Apps lassen sich dort einstellen:
  abgelehnte Markierung, unvollständiger Auszug, aufgeschobene Änderungen wie bei Compose.
- Nicht automatisch testbar: Tesseract zur Laufzeit (native Bibliothek), echtes Verhalten
  fremder Apps bei `commitContent`/Teilen, das Zusammenspiel mit einem echten Termux und FORGE im
  echten WebView (Tippen, Hänger, Wechsel zwischen Chat und FORGE).
- Achtung in Kotlin-Testquellen: `\uXXXX` wird auch in Rohstrings (`"""..."""`) als Unicode-Escape
  übersetzt. Für RTF-Steuerwörter wie `\u8364` einen Platzhalter ersetzen (siehe `MoreFormatsTest.rtf`).

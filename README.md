# Hazeberry Keyboard

> [!WARNING]
> **Experimentell, nicht fertig.** Das ist ein privates Projekt zum Ausprobieren. Es wurde
> **nicht unabhängig auf Sicherheit geprüft** und kann Fehler enthalten. Eine Tastatur
> verarbeitet alles, was du damit tippst. Nutze sie deshalb nicht für Passwörter, Bankdaten oder
> andere vertrauliche Eingaben. Nutzung auf eigene Gefahr.

Eine kleine Android-Tastatur, die **in langen KI-Chats** (Claude, ChatGPT, Mistral, ...)
automatisch eine Signatur vor deine Nachricht setzt, zum Beispiel Ziel, Regeln und aktuellen
Stand eines Projekts. So verliert das Modell den Faden nicht.

Alles läuft lokal auf dem Handy. Es gibt keinen Server, keine Datenbank und keine
Internet-Berechtigung. Über die Taste 📁 kannst du außerdem den Text von Dateien (PDF, Word,
Excel, Bilder, ZIP ...) direkt in den Chat einfügen oder Dateien anhängen.

## Funktionen

- QWERTZ-Tastatur mit Umlauten, Shift/Caps-Lock, automatischer Großschreibung am Satzanfang,
  Zahlen- und Symbolseiten (inkl. `[]{}<>|\~^$` für YAML und Code) und Emoji-Seite
- Signatur nach **N gesendeten Nachrichten**, nach **N Minuten** oder **per Tasker**
- Die Signatur wird der nächsten Nachricht **vorangestellt**, sobald du das erste Zeichen tippst
- Statuszeile über der Tastatur ("Noch 3 Nachricht(en) bis zur Signatur")
- Taste **Sig** zum manuellen Einfügen
- Taste **📁** öffnet deine Dateien und fügt ihren Text ein: Textdateien, **PDF** (auch
  eingescannt), **Word/Excel/PowerPoint** (neu und alt, auch mit Passwort), **LibreOffice**,
  **RTF**, **E-Books**, **Outlook-Mails**, **Google Docs**, **Bilder** (Texterkennung) und
  **Archive** (ZIP, 7z, tar.gz ...), auch mehrere auf einmal. Wo die App es zulässt, auch als
  **Anhang**. Vorher zeigt eine **Vorschau** den fertigen Text; dort lässt sich eine **Abfrage**
  anhängen, Dateien abwählen und alles auch **in die Zwischenablage** kopieren
- Taste **</>** öffnet **FORGE**, einen Arbeitsraum für Code: HTML, CSS und JavaScript aus dem Chat
  ansehen, ändern, ausführen und zurück in den Chat geben
- Taste **▶** (optional): eigene **Termux-Skripte** auf den markierten Text oder das ganze Feld
  anwenden, Kürzel wie `;;datum` ersetzen lassen
- **Tastenklang** wie bei einer mechanischen Tastatur, in vier Arten und abschaltbar
- Passwortfelder werden nie gezählt und nie mit einer Signatur versehen
- Hell/Dunkel folgt dem System

## APK mit GitHub Actions bauen

1. Neues Repository auf GitHub anlegen und den Inhalt dieses Ordners hochladen (auf `main`).
2. Im Repository auf **Actions** gehen. Der Workflow **Build APK** läuft bei jedem Push.
   Manuell starten: Actions > Build APK > Run workflow.
3. Nach dem Lauf unter **Artifacts** die Datei `hazeberry-keyboard-debug-apk` herunterladen
   und entpacken.
4. Optional: Einen Tag `v1.0.0` pushen, dann hängt der Workflow die APK an ein GitHub-Release.

Lokal geht es mit Android Studio (Ordner öffnen) oder mit `gradle assembleDebug`
(Gradle 8.7, JDK 17). Tests: `gradle testDebugUnitTest`.

## Installieren und einrichten

1. APK auf dem Handy öffnen und die Installation aus dieser Quelle erlauben.
2. **Hazeberry Keyboard** öffnen. Dort **Tastatur aktivieren** und danach **Tastatur auswählen**.
3. Signatur eintragen (Button "Beispiel einfügen" zeigt ein Beispiel für eine GitHub Action),
   Intervall festlegen, **Speichern**.
4. In der KI-App tippen. Ein Tipp auf 🌐 wechselt zurück zu deiner vorigen Tastatur, langes
   Drücken zeigt alle zur Auswahl. Wieder hierher kommst du über das kleine Tastatur-Symbol ganz
   unten am Bildschirmrand, das Android beim Tippen zeigt.

## Tastenklang

Jede Taste klickt beim Drücken und leiser beim Loslassen. Leertaste, Enter und ⌫ klingen größer als
die Buchstaben. In den Einstellungen unter **Klang und Vibration** wählst du **Satt** (vorgegeben),
**Hell**, **Weich**, **Schreibmaschine** oder **Aus**, hörst gleich eine Kostprobe und stellst die
Lautstärke ein.

- Der Klang zählt zu den Systemtönen: Steht das Handy auf lautlos oder Vibration, bleiben auch die
  Tasten still. Ist er trotz vollem Regler zu leise, hilft die Lautstärke der Systemtöne in den
  Android-Einstellungen (bei Samsung der Regler „System“).
- Jede Taste hat mehrere Klänge. Welcher kommt, entscheidet der Zufall und nie der Buchstabe; der Klang
  verrät also nicht, welchen du tippst.
- Mit Bluetooth-Kopfhörern kommt er etwas verspätet.
- Alle Klänge sind berechnet, nicht aufgenommen: `tools/tastenklang.py`.

## Dateien (📁)

1. Ins Eingabefeld tippen, damit die Tastatur erscheint, dann auf **📁** tippen.
2. Im Android-Dateidialog eine oder mehrere Dateien wählen (lange drücken für Mehrfachauswahl).
   Der Dialog zeigt alle Ordner des Handys, Downloads und installierte Cloud-Anbieter
   (Google Drive, Nextcloud, OneDrive ...).
3. Nimmt die App Dateien an (siehe "Anhänge" unten), fragt die Tastatur, ob der **Text**
   eingefügt oder die **Datei** angehängt werden soll. Sonst geht es direkt mit dem Text weiter.
4. Bei einem Archiv erscheint eine Liste der enthaltenen Dateien. Lesbare sind angehakt (Bilder
   nicht, weil die Texterkennung dauert). Abwählen, was nicht rein soll (die oberste Zeile
   schaltet alle um), dann **Einfügen**. Wählst du ein Archiv zusammen mit anderen Dateien,
   entfällt die Liste: Alles Lesbare außer Bildern kommt mit, und die Vorschau nennt, was fehlt.
5. Ist eine Datei mit Passwort geschützt, fragt die Tastatur danach. Falsches Passwort: noch
   einmal fragen. "Überspringen" lässt die Datei weg. Das Passwort wird nicht gespeichert.
6. Es erscheint die **Vorschau** (siehe "Abfragen und Vorschau"): Abfrage wählen, Dateien an-
   oder abwählen, **Einfügen** oder **In Zwischenablage**.
7. Du kommst zurück in die App, der Text wird eingefügt. Ist die Signatur fällig, steht sie davor.

### Abfragen und Vorschau

Vor dem Einfügen zeigt die Tastatur den fertigen Text und lässt dich noch eingreifen:

- **Abfrage anhängen:** Eine Abfrage sagt dem Modell, was es mit dem Dateiinhalt tun soll
  (zusammenfassen, übersetzen, Fragen stellen ...). Sie steht **hinter** dem Inhalt, getrennt durch
  eine Linie. So empfiehlt es Anthropic für lange Texte mit Claude, und du kannst nach dem Einfügen
  direkt weitertippen. Mitgeliefert sind *Zusammenfassen*, *Analysieren* und *Fragen finden*. Die
  zuletzt benutzte Abfrage ist beim nächsten Mal wieder ausgewählt; "Keine Abfrage" fügt nur den
  Inhalt ein.
- **Dateien abwählen:** Bei mehreren Dateien (bis 30) gibt es je ein Häkchen mit Zeichenzahl. Sind
  sie zusammen zu lang, macht eine abgewählte Datei Platz für die anderen.
- **Fertiger Text:** Anfang des Inhalts, die gewählte Abfrage und die Gesamtlänge.
- **In Zwischenablage:** kopiert den fertigen Text, statt ihn einzufügen. Praktisch, wenn die
  Tastatur nach dem Dateidialog nicht von selbst erscheint oder du den Text in einer anderen App
  brauchst. Dort ins Feld tippen und "Einfügen" wählen.
- Hinweise zu Dateien, die nicht lesbar waren, oder zu Text aus der Texterkennung stehen in der
  Vorschau.

Reihenfolge im Chat: **Signatur** (falls fällig), dann **Dateiinhalt**, dann **Abfrage**.

**Eigene Abfragen** schreibst du in den Einstellungen (Abschnitt "Abfragen") in ein Textfeld. Jede
beginnt mit einer Zeile `=== Name` ("Neue Abfrage anlegen" setzt sie für dich), darunter steht ihr
Text. Überschriften wie `## Aufgabe` sind im Text erlaubt:

```
=== Übersetzen
Übersetze den Text oben ins Englische und behalte die Absätze.

=== Mail-Antwort
Schreibe eine höfliche Antwort auf die Mail oben. Halte sie kurz.
```

"Vorlagen zurücksetzen" stellt die mitgelieferten wieder her. Wer die Vorschau nicht mag, schaltet
sie in den Einstellungen aus; dann wird sofort eingefügt, mit der Abfrage, die dort unter
"Vorausgewählte Abfrage" steht.

### Was gelesen wird

| Format | Was herauskommt |
| --- | --- |
| Textdateien (`.txt`, `.md`, `.yml`, `.json`, `.csv`, Code, ...) | Inhalt 1:1. UTF-8, UTF-16 und alte Windows-Dateien (Umlaute) werden erkannt |
| PDF | Der Text aller Seiten. Eingescannte Seiten per Texterkennung (bis 40 Seiten) |
| PDF mit Passwort | Nach Eingabe des Passworts wie oben |
| Word `.docx`, `.doc` (97–2003) | Absätze, Aufzählungen, Tabellen mit Tabulator zwischen den Zellen |
| Excel `.xlsx`, `.xls` (97–2003) | Jedes Blatt mit Namen, Zellen mit Tabulator, leere Zellen bleiben als Spalte erhalten. Datumswerte als `15.03.2023` (nicht als Zahl `45000`) |
| PowerPoint `.pptx`, `.ppt` (97–2003) | Text jeder Folie, mit "Folie N" davor |
| Word/Excel/PowerPoint mit Passwort (`.docx`, `.xlsx`, `.pptx`) | Nach Eingabe des Passworts wie oben. Dateien mit reinem Schreibschutz öffnen sich ohne Frage |
| LibreOffice `.odt`, `.ods`, `.odp` | Wie bei Word, Excel und PowerPoint |
| RTF | Text mit Absätzen, Sonderzeichen und Links |
| E-Books `.epub` | Kapitel in Lesereihenfolge |
| Outlook-Mails `.msg` | Betreff, Absender, Empfänger, Anhangsnamen und Text |
| Google Docs, Tabellen, Präsentationen (aus Drive) | Werden von Drive als Text bzw. Office-Datei exportiert und dann gelesen |
| Bilder (`.jpg`, `.png`, `.webp`, `.heic` ...) | Texterkennung (Deutsch und Englisch), z. B. für Screenshots oder fotografierte Dokumente |
| Archive: ZIP (auch mit Passwort), 7z (auch mit Passwort), `.tar`, `.tar.gz`, `.tar.bz2`, `.tar.xz` | Alle obigen Formate darin, auswählbar, jede Datei mit `[Datei: pfad]` davor. Archive im Archiv werden eine Ebene tief geöffnet |
| Einzelne komprimierte Dateien `.gz`, `.bz2`, `.xz` | Werden entpackt und dann gelesen |

Die Dateiart wird am **Inhalt** erkannt, nicht nur an der Endung. Eine `.doc`, die in Wahrheit
RTF ist, oder ein Download ohne Endung werden also trotzdem richtig gelesen.

Bei mehreren Dateien steht vor jeder `[Datei: name]`. Bei einer einzelnen Datei lässt sich das in
den Einstellungen abschalten.

### Texterkennung

Für eingescannte PDF-Seiten und Bilder nutzt die Tastatur **Tesseract** mit Sprachdaten für
Deutsch und Englisch, komplett auf dem Handy, ohne Internet. Erkannter Text kann Fehler
enthalten, die Tastatur weist darauf hin. Je Seite dauert es ein paar Sekunden; der Fortschritt
wird angezeigt, "Abbrechen" stoppt sofort. Seiten, die schon Text haben, werden nicht erkannt,
sondern direkt gelesen.

### Anhänge

Statt des Textes kann die Datei selbst in den Chat:

- **Als Datei anhängen:** Nur, wenn das Eingabefeld der App das ausdrücklich erlaubt
  (Android "Rich Content"). Viele Messenger erlauben es für Bilder, KI-Apps meist gar nicht.
  Die Tastatur bietet die Option nur an, wenn das Feld den Dateityp annimmt.
- **An die App senden (Teilen):** Wie "Teilen" im Dateimanager, aber direkt an die App, aus
  der du 📁 angetippt hast. Klappt bei allen Apps mit Teilen-Funktion (Claude, ChatGPT,
  Messenger ...), öffnet dort aber unter Umständen einen **neuen Chat**.

Für Anhänge legt die Tastatur eine Kopie der Datei im eigenen Cache ab. Die App, an die du sie
gibst, darf genau diese Datei lesen, sonst niemand. Die Kopien werden nach einem Tag gelöscht.

### Was nicht geht, und warum

- **RAR-Archive.** Das Format ist proprietär; das aktuelle RAR5 lässt sich ohne die Bibliothek
  von WinRAR nicht entpacken, und die gibt es nicht für eine solche App. Bitte als ZIP oder 7z
  packen.
- **Audio und Video.** Dafür bräuchte es Spracherkennung; brauchbare Modelle sind hunderte MB
  groß. Abschriften erstellen KI-Apps selbst besser.
- **Alte Office-Dateien mit Passwort** (`.doc`, `.xls`, `.ppt` mit Kennwort) und
  **passwortgeschützte OpenDocument-Dateien** (`.odt` ...). Das sind seltene, ältere
  Verschlüsselungsverfahren; die Tastatur sagt dir, dass die Datei geschützt ist. Bitte ohne
  Passwort, als `.docx`/`.xlsx` oder als PDF speichern. (Neue Office-Dateien mit Passwort gehen.)
- **Word 6/95 mit Schnellspeicherung, Excel 5/95, Apple Pages/Numbers/Keynote.** Sehr alte
  bzw. geschlossene Formate. Bitte als `.docx` oder PDF exportieren.
- **Handschrift** erkennt die Texterkennung kaum, gedruckter Text klappt gut.

### Grenzen und Schutz

- **Keine Speicher-Berechtigung.** Die App sieht nur die Dateien, die du antippst, und nur in
  diesem Moment. Gelesen wird komplett auf dem Handy. Der Text liegt nur kurz im
  Arbeitsspeicher, Zwischendateien werden sofort gelöscht. Mit **In Zwischenablage** gibst du ihn
  dagegen an Android weiter: Dort bleibt er länger, andere Tastaturen und die gerade geöffnete App
  können ihn lesen, und manche Handys führen einen Verlauf.
- Höchstens **100.000 Zeichen** insgesamt (etwa 40 Buchseiten). Was darüber hinausgeht, wird
  abgeschnitten, und du siehst, welche Dateien betroffen sind. Für weitere Bilder und eingescannte
  Seiten startet dann keine Texterkennung mehr.
- Dateien über 100 MB werden nicht gelesen (bei Textdateien: nur der Anfang). Archive sind gegen
  "ZIP-Bomben" abgesichert (höchstens 40 MB je entpackter Datei, 200 MB insgesamt, 2000 Einträge).
- Eingefügt wird nur in **die App, aus der du 📁 angetippt hast**, nie in ein Passwortfeld.
  Wartet der Text länger als 3 Minuten, verfällt er. Steht im Feld schon etwas, beginnt
  mehrzeiliger Text in einer neuen Zeile.
- Erscheint die Tastatur nach der Auswahl nicht von selbst, einmal ins Eingabefeld tippen.
- Die APK ist rund 17 MB groß. Den größten Teil macht die Texterkennung aus (Programm und
  Sprachdaten, rund 9 MB), dann die PDF-Unterstützung.

## FORGE (Taste </>)

[FORGE](https://hazeberry.github.io/FORGE-Sandbox/) ist ein Arbeitsraum für Code: ein Editor mit
Vorschau und Konsole für HTML, CSS und JavaScript. In der App läuft es in einem eigenen Fenster und
komplett ohne Internet. Außer über **</>** öffnest du es über das Symbol **FORGE** bei deinen Apps.

**Code aus dem Chat holen**

1. Code oder die ganze Antwort der KI kopieren.
2. Auf **</>** tippen. FORGE merkt, dass neuer Code in der Zwischenablage liegt, und bietet an, ihn zu
   öffnen. Später geht das mit dem Knopf **📋 Kopiertes**.
3. **Start** drücken.

Aus einer ganzen Antwort nimmt FORGE nur den Code und stellt den passenden Modus ein. Kommen HTML, CSS
und JavaScript getrennt, setzt es sie zu einer Seite zusammen. Was vorher im Editor stand, bleibt unter
**Verlauf**.

Manche Apps zeigen nach dem Markieren im Menü auch **In FORGE öffnen** (oft hinter ⋮). Ob es erscheint,
bestimmt die App: Seit Android 11 sieht sie solche Einträge nur, wenn sie danach fragt.

**Zurück in den Chat**

**In den Chat** setzt den Code als Codeblock ins Eingabefeld der App, aus der du kommst, mit fälliger
Signatur davor, genau wie bei 📁. Hat der Code schon etwas ausgegeben, kannst du **Ausgabe**, **Code**
oder beides wählen. So bekommt die KI die Fehlermeldung im Wortlaut. Hast du FORGE über das Symbol
geöffnet oder tippst mit einer anderen Tastatur, landet der Text in der Zwischenablage.

**Tippen in FORGE**

Statt der Statuszeile steht über den Buchstaben eine Reihe mit Code-Zeichen. `""`, `()` und `{}` kommen
als Paar, der Cursor steht dazwischen; `→` führt hinaus, und ⌫ löscht ein leeres Paar wieder ganz.
Eine Signatur kommt nie in den Code, und dort gezählt wird auch nichts.

**Die drei Modi**

| Modus | Wofür |
| --- | --- |
| HTML · ohne JavaScript | Seiten ansehen, Skripte bleiben aus |
| JavaScript · Worker | Reines JavaScript, Ausgabe in der Konsole. Endet spätestens nach 5 Sekunden |
| HTML + JavaScript | Seiten, die etwas tun (Spiele, Rechner ...). FORGE fragt vorher nach |

**Gut zu wissen**

- **Nichts kommt aus dem Netz oder geht hinaus.** Die App hat keine Internet-Berechtigung, also auch der
  Code nicht, der darin läuft. Seiten, die Bibliotheken von einem CDN laden, funktionieren deshalb
  nicht. Bitte die KI in dem Fall um eine Fassung ohne externe Dateien.
- Speichert eine Seite etwas (`localStorage`), bleibt das bis zum nächsten **Start** erhalten.
- Hängt der Code in einer Endlosschleife, bietet die App ab Android 10 an, ihn zu beenden. Dein Code
  bleibt erhalten, und die Tastatur läuft die ganze Zeit weiter. Auf Android 8 und 9 hilft nur, FORGE in
  der Liste der letzten Apps wegzuwischen.
- **Export** speichert den Code als Datei, **Öffnen** liest eine ein. Was in FORGE liegt, gibt es nur auf
  diesem Handy, und **beim Deinstallieren der App ist es weg**. Wichtiges also exportieren.
- FORGE braucht "Android System WebView" (auf jedem Handy vorinstalliert). Startet es nicht, WebView im
  Play Store aktualisieren.
- Die Taste **</>** lässt sich in den Einstellungen ausblenden.

## Termux (Taste ▶)

Mit [Termux](https://termux.dev) kann die Tastatur eigene Skripte ausführen. Die Tastatur
selbst bleibt ohne Internet und liest keine Dateien; sie bittet Termux über dessen offizielle
Schnittstelle (`RUN_COMMAND`), ein Skript zu starten, und setzt die Ausgabe ein.

**Einrichten**

1. Termux von **F-Droid oder GitHub** installieren (die Google-Play-Fassung ist eingeschränkt).
2. In den Einstellungen der Tastatur **Termux-Anbindung** einschalten,
   **Einrichtungsskript kopieren**, in Termux einfügen, Enter. Das Skript legt `~/.tastatur/` mit
   Beispielen an und setzt `allow-external-apps = true` (ohne das nimmt Termux keine Befehle von
   anderen Apps an). Eigene Skripte überschreibt es nie.
3. **Berechtigung für Termux erteilen** (Android fragt nach).
4. **Verbindung testen.**

**Benutzen**

- **Tippen auf ▶:** Die Standard-Aktion (Einstellungen, vorgegeben `standard`) bekommt den
  markierten Text, ohne Markierung das ganze Feld. Ihre Ausgabe ersetzt diesen Text. Bei leerem
  Feld wird die Ausgabe eingefügt (z. B. für Vorlagen).
- **Lange auf ▶ drücken:** Liste aller Aktionen als Tasten, eine antippen.
- **Kürzel:** `;;name` tippen, dann Leertaste. Das Kürzel wird durch die Ausgabe von
  `~/.tastatur/kuerzel name` ersetzt. Beispiele: `;;datum`, `;;zeit`, `;;iso`, `;;=23*7`.
- Während Termux arbeitet, zeigt die Statuszeile "⏳ Termux: …". Fehler kommen als Meldung.
- **Termux muss nicht offen sein.** Hast du es geschlossen, startet die Tastatur es unsichtbar im
  Hintergrund; das erste Ergebnis dauert dann etwas länger. Meldet sie, dass Android das nicht zulässt,
  stelle in den App-Infos von Termux den Akku auf **Nicht eingeschränkt**.

**Skript-Konvention**

| Datei | Bekommt | Liefert |
| --- | --- | --- |
| `~/.tastatur/aktionen/<name>` | Text über **stdin** | Ergebnis über **stdout**, Exit-Code 0 = Erfolg |
| `~/.tastatur/kuerzel` | das Kürzel ohne `;;` als **erstes Argument** | Ersatztext über **stdout** |

Die Skripte laufen mit `bash`, müssen also nicht ausführbar sein. Ein abschließender
Zeilenumbruch der Ausgabe fällt weg. Was ein Skript tut, bestimmst du: übersetzen, eine KI-API
mit `curl` fragen, Text per `termux-clipboard-set` (Termux:API) in die Zwischenablage legen,
mehrere Schritte verketten, Aufträge in eine Warteschlange schreiben ... Bearbeiten lassen sich
die Skripte in Termux (`nano`) oder mit jedem Editor über den Dateidialog (Speicherort "Termux").

**Schutzregeln**

- Aus, bis du es einschaltest. In Passwortfeldern läuft nie etwas.
- Ausgeführt werden nur Dateien aus `~/.tastatur/`, deren Namen die Tastatur prüft. Getippter
  Text wird nie zu einem Befehl, er geht nur als stdin bzw. als Kürzel-Argument an dein Skript.
- Kürzel lösen nur aus, wenn du sie gerade selbst getippt hast, nicht durch Text, den eine App
  vorgibt oder der aus einer Datei oder einem Skript stammt. Das Beispiel-Rechenkürzel nimmt nur
  Zahlen und Rechenzeichen an.
- Das Ergebnis wird nur eingesetzt, wenn Feld, Text und Markierung noch genau so sind wie beim
  Start. Hast du inzwischen weitergetippt, etwas anderes markiert oder das Feld verlassen (auch
  wenn du danach zurückkommst), landet es in der **Zwischenablage**. Ausnahme: Hinter einem
  **Kürzel** darfst du einfach weitertippen, es wird trotzdem ersetzt.
- Das ganze Feld bearbeitet eine Aktion nur, wenn die App seinen Text nachweislich vollständig
  herausgibt. Sonst startet sie nicht; markiere dann den Text, den das Skript bekommen soll.
- Gibt ein Skript nichts aus, bleibt dein Text unverändert (nie versehentlich gelöscht). Auch ein
  Kürzel bleibt dann stehen, samt dem Leerzeichen dahinter.
- Höchstens 100.000 Zeichen gehen an Termux. Zurück kommen höchstens rund 100.000 Zeichen, und nur
  halb so viele, wenn das Skript auch etwas auf stderr ausgibt (`curl` zum Beispiel ohne `-s`). Von
  einer längeren Ausgabe fehlt der Anfang; sie ersetzt deshalb keinen Text, sondern landet in der
  Zwischenablage. Nur ins leere Feld und anstelle eines Kürzels wird sie trotzdem eingesetzt, mit
  einer Meldung.

**Wichtig:** Die Tastatur selbst hat keine Internet-Berechtigung, Termux schon. Ruft ein Skript
einen Online-Dienst auf (z. B. eine KI-API), verlässt der Text das Handy. API-Schlüssel gehören
dann in Termux (z. B. `~/.tastatur/schluessel`, `chmod 600`), nie in die Tastatur.

## Tasker

Aktion **Intent senden**, Ziel **Broadcast-Empfänger**, Paket `de.hazeberry.keyboard`.

| Aktion | Wirkung |
| --- | --- |
| `de.hazeberry.keyboard.ACTION_SIGNATURE_DUE` | Signatur beim nächsten Nachrichtenbeginn einfügen |
| `de.hazeberry.keyboard.ACTION_RESET` | Zähler und Flag zurücksetzen |
| `de.hazeberry.keyboard.ACTION_SET_SIGNATURE` | Signaturtext ersetzen, Extras `token:<Token>` und `text:<Text>` |

Das Ändern der Signatur funktioniert nur mit dem Token aus den Einstellungen. Ohne Token ist es
gesperrt, damit keine fremde App Text in deine Chats einschleusen kann. Die App muss einmal
geöffnet worden sein, sonst stellt Android keine Broadcasts zu.

## Grenzen

- **Die Nachrichtenzählung ist eine Näherung.** Die Tastatur sieht den Senden-Button der App
  nicht. Eine Nachricht zählt, wenn ein gefülltes Eingabefeld leer wird (und du es nicht selbst
  mit der Löschtaste geleert hast). Das passt zu den üblichen Chat-Apps. Falsch zählt sie, wenn du
  den ganzen Text ausschneidest oder einen Entwurf stehen lässt und in derselben App einen anderen,
  leeren Chat öffnest. Teste es einmal pro App.
- Was die Datei-Taste nicht kann, steht oben unter "Dateien", was für Code gilt, unter "FORGE".
- Wortvorschläge, Swipe-Eingabe und Sprachen außer Deutsch (QWERTZ) gibt es nicht.
- Die gebaute APK ist eine Debug-APK (mit Debug-Schlüssel signiert). Zum Verteilen über einen
  Store bräuchtest du einen eigenen Release-Schlüssel.

## Aufbau

```
app/src/main/java/de/hazeberry/keyboard/
  KeyboardService.kt    Tastatur, Zählung, Einfügen
  SignatureStore.kt     Einstellungen, Zähler, Fälligkeitslogik
  TaskerReceiver.kt     Tasker-Schnittstelle
  SettingsActivity.kt   Einrichtung und Einstellungen
  FilePickerActivity.kt Dateidialog, Text oder Anhang, Archiv-Auswahl, Passwort, Meldungen
  DocumentReader.kt     Dateiart erkennen, Text aus allen Formaten (ohne Android-Code)
  LegacyOffice.kt       Alte Office-Formate .doc/.xls/.ppt, Excel-Datumswerte
  Cfb.kt                Containerformat alter Office-Dateien (OLE2)
  OfficeCrypto.kt       Entschlüsselung passwortgeschützter .docx/.xlsx/.pptx
  RtfText.kt            RTF
  Archives.kt           ZIP (zip4j), 7z und tar (Commons Compress)
  PdfText.kt            Text aus PDFs (PDFBox)
  TesseractOcr.kt       Texterkennung für Bilder und eingescannte PDF-Seiten
  AttachmentProvider.kt Dateien für Anhänge bereitstellen
  FileCompose.kt        Abfrage-Vorlagen und Zusammensetzen von Abfrage + Dateien
  FileBridge.kt         Übergabe von Text und Anhängen an die Tastatur
  ForgeActivity.kt      Fenster von FORGE, Weg in den Chat und zurück, Öffnen und Export
  ForgeCode.kt          Code in KI-Antworten finden, Text für den Chat bauen (ohne Android-Code)
  ForgePage.kt          Setzt FORGE und den Zusatz der App zu einer Seite zusammen
  TermuxClient.kt       Termux-Befehle starten (RUN_COMMAND), Ergebnis empfangen
  TermuxLogic.kt        Regeln der Termux-Anbindung, Einrichtungsskript
app/src/main/assets/forge/     FORGE (unverändert), Zusatz der App, Lizenzen (MIT)
app/src/main/assets/tessdata/  Sprachdaten Deutsch/Englisch (tessdata_fast, Apache-2.0)
app/src/test/           Tests (gradle testDebugUnitTest): alle Formate mit echten
                        Beispieldateien, dazu Robolectric-Tests für Dialoge, Anhänge und Tastatur
.github/workflows/build.yml
```

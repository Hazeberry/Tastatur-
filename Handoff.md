# Hazeberry Keyboard – Handoff

Die Tabelle fasst die beiden Reviews zusammen und dient als Arbeitsliste für die Umsetzung. Geprüfter Stand ist `main` bei `7158908`. Alle Punkte sind offen. [Repository](https://github.com/Hazeberry/Tastatur-/tree/71589082c7d4c643ebd8f05829a5dccd3d7a2892) · [Termux-Anbindung in PR #4](https://github.com/Hazeberry/Tastatur-/pull/4)

## Prioritäten

| Reihenfolge | Thema | Änderung | Abnahmekriterien |
| --- | --- | --- | --- |
| 1 | Tasker-Broadcasts absichern | In `TaskerReceiver` für `ACTION_SIGNATURE_DUE` und `ACTION_RESET` ein konfiguriertes Token prüfen. Die Umstellung bestehender Tasker-Profile dokumentieren. Ein leeres Token lässt `ACTION_SET_SIGNATURE` weiterhin gesperrt und sperrt künftig auch `ACTION_SIGNATURE_DUE` und `ACTION_RESET`. | Fehlende oder falsche Tokens lassen Signaturstatus und Zähler unverändert. Mit gültigem Token funktionieren beide Aktionen. Ein bestehendes Tasker-Profil lässt sich anhand der Anleitung umstellen. |
| 2 | Termux-Kürzel nach Dateiimport | In `KeyboardService` den Puffer für selbst getippte Zeichen beim Import leeren und den eingefügten Text nicht darin erfassen. | Nach dem Import einer Datei, die auf `;;datum` endet, löst die Leertaste kein Skript aus. Selbst getipptes `;;datum` funktioniert bei aktivierten Kürzeln weiterhin. |
| 3a | Termux-Ergebnis in die ursprüngliche Markierung einsetzen | In `onStartInput` und `onStartInputView` einen eigenen Sitzungszähler erhöhen und ihn mit Paketname und Auswahlbereich in `TermuxTarget` speichern. Beim Einsetzen Sitzungszähler, Auswahlbereich und Text prüfen. Bei einem abweichenden Ziel den vorhandenen Zwischenablage-Fallback verwenden. | Bei zwei identischen Textstellen führt der Wechsel der Markierung zur Zwischenablage. Bei unveränderter Markierung wird der ursprüngliche Bereich ersetzt. Ein Feldwechsel verhindert das Einsetzen auch bei identischer Feld-ID. |
| 3b | Termux-Aktion auf das ganze Feld | Einen Editor-Auszug nur als vollständig werten, wenn er vorliegt, `startOffset` gleich `0` ist, er keine Teiländerung meldet, seine Länge unter dem Abruflimit liegt und geprüft ist, dass dahinter kein weiterer Text steht. `hintMaxChars` ist ein Hinweis. Auch ein Abruf vor und nach dem Cursor kann am jeweiligen Limit enden. Die Rückgabe von `setSelection()` vor `commitText()` prüfen. | Ein fehlender oder nachweislich unvollständiger Auszug sowie eine unklare Vollständigkeit verhindern Änderungen am Feld. Liegt bereits ein Ergebnis vor, landet es in der Zwischenablage. Dasselbe gilt, wenn der Editor die Auswahl für das Ersetzen ablehnt. Ein vollständig erfasstes Feld lässt sich weiterhin ersetzen. |
| 4a | Signierten Release-Build einrichten | Zuerst die R8-/ProGuard-Regeln für die Abhängigkeiten prüfen und lokal oder in CI einen minifizierten Release-Build erzeugen. Danach die Release-Signierung in CI einrichten. Signing-Material über CI-Secrets bereitstellen. | CI erzeugt ein installierbares Release-APK. `apksigner verify --print-certs` bestätigt das vorgesehene Release-Zertifikat. Ein Starttest prüft Tastatur, Dateiimport und Termux-Anbindung mit aktiviertem R8. |
| 4b | Gradle Wrapper einchecken | Den Wrapper für die im Workflow genutzte Gradle-Version 8.7 committen und CI auf `./gradlew` umstellen. | In einem frischen Checkout laufen Unit-Tests und Debug-Build mit `./gradlew` ohne vorinstalliertes Gradle. |
| 5 | Leere Termux-Ausgabe bei Kürzeln | Produktentscheidung offen. Vorschlag ist, das Kürzel samt getippter Leertaste zu behalten. Das gewählte Verhalten im README festhalten. | Ein Test deckt ein erfolgreiches Kürzel-Skript mit leerer Ausgabe ab. Test und README beschreiben dasselbe Verhalten. |

## Weitere Befunde

| Thema | Folgeschritt |
| --- | --- |
| Speicherverbrauch bei alten Office-Dateien | Spitzenverbrauch von `legacyOffice` bei großen Eingaben bis 100 MB messen und daraus ein Limit oder eine speichersparende Verarbeitung ableiten. |
| Erkennung gesendeter Nachrichten | Prüfen, wann das Leeren eines Eingabefelds fälschlich als gesendete Nachricht zählt. Relevante Fälle festhalten, bevor die Heuristik geändert wird. |
| Termux-Timeout | Prüfen, ob sich der geplante Timeout nach Abschluss eines Aufrufs in `TermuxClient` entfernen lässt. |
| Eingabe der Intervalle | Ungültige Eingaben in den Einstellungen sichtbar behandeln, bevor sie als `0` gespeichert werden. |
| Signaturen in Suchfeldern | Prüfen, in welchen Suchfeldern die automatische Signatur ausgelöst wird und welches Verhalten dort gewünscht ist. |

## Verifikation

- Für den geprüften PR-Commit liefen Unit-Tests und Debug-APK-Build erfolgreich. [GitHub Actions](https://github.com/Hazeberry/Tastatur-/actions/runs/43799193961)
- Die Termux-Befunde stammen aus der Codeprüfung. Für die Abnahme sind Regressionstests sowie ein kurzer Gerätetest mit Termux und Tasker vorgesehen.

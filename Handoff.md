# Hazeberry Keyboard – Handoff

Die Tabelle fasst die beiden Reviews zusammen und dient als Arbeitsliste für die Umsetzung. Geprüfter Stand ist `main` bei `7158908`. Alle Punkte sind offen. [Repository](https://github.com/Hazeberry/Tastatur-/tree/71589082c7d4c643ebd8f05829a5dccd3d7a2892) · [Termux-Anbindung in PR #4](https://github.com/Hazeberry/Tastatur-/pull/4)

## Prioritäten

| Reihenfolge | Thema | Änderung | Abnahmekriterien |
| --- | --- | --- | --- |
| 1 | Tasker-Broadcasts absichern | In `TaskerReceiver` für `ACTION_SIGNATURE_DUE` und `ACTION_RESET` ein konfiguriertes Token prüfen. Die Umstellung bestehender Tasker-Profile dokumentieren. | Fehlende oder falsche Tokens lassen Signaturstatus und Zähler unverändert. Mit gültigem Token funktionieren beide Aktionen. Ein bestehendes Tasker-Profil lässt sich anhand der Anleitung umstellen. |
| 2 | Termux-Kürzel nach Dateiimport | In `KeyboardService` den Puffer für selbst getippte Zeichen beim Import leeren und den eingefügten Text nicht darin erfassen. | Nach dem Import einer Datei, die auf `;;datum` endet, löst die Leertaste kein Skript aus. Selbst getipptes `;;datum` funktioniert bei aktivierten Kürzeln weiterhin. |
| 3a | Termux-Ergebnis in die ursprüngliche Markierung einsetzen | Eingabesitzung und ursprünglichen Auswahlbereich zusammen mit dem Text prüfen. Bei einem abweichenden Ziel den vorhandenen Zwischenablage-Fallback verwenden. | Bei zwei identischen Textstellen führt der Wechsel der Markierung zur Zwischenablage. Bei unveränderter Markierung wird der ursprüngliche Bereich ersetzt. Ein Feldwechsel verhindert das Einsetzen auch bei identischer Feld-ID. |
| 3b | Termux-Aktion auf das ganze Feld | `ExtractedText.startOffset` und Hinweise auf Teilauszüge berücksichtigen. Nur eine vollständig erfasste Feldkopie als Grundlage verwenden. Die Rückgabe von `setSelection()` vor `commitText()` prüfen. | Ein Teilauszug führt zu keiner Feldänderung. Lehnt der Editor die Auswahl für das Ersetzen ab, landet das Ergebnis in der Zwischenablage. Ein vollständig erfasstes Feld lässt sich weiterhin ersetzen. |
| 4a | Signierten Release-Build einrichten | Einen minifizierten Release-Build mit Release-Signierung in CI einrichten. Signing-Material über CI-Secrets bereitstellen. | CI erzeugt ein installierbares Release-APK. `apksigner verify --print-certs` bestätigt das vorgesehene Release-Zertifikat. Ein Starttest prüft Tastatur, Dateiimport und Termux-Anbindung mit aktiviertem R8. |
| 4b | Gradle Wrapper einchecken | Den Wrapper für die im Workflow genutzte Gradle-Version 8.7 committen und CI auf `./gradlew` umstellen. | In einem frischen Checkout laufen Unit-Tests und Debug-Build mit `./gradlew` ohne vorinstalliertes Gradle. |
| 5 | Leere Termux-Ausgabe bei Kürzeln | Produktentscheidung offen. Vorschlag ist, das Kürzel samt getippter Leertaste zu behalten. Das gewählte Verhalten im README festhalten. | Ein Test deckt ein erfolgreiches Kürzel-Skript mit leerer Ausgabe ab. Test und README beschreiben dasselbe Verhalten. |

## Weitere Befunde

| Thema | Folgeschritt |
| --- | --- |
| Speicherverbrauch bei alten Office-Dateien | Spitzenverbrauch von `legacyOffice` bei großen Eingaben bis 100 MB messen und daraus ein Limit oder eine speichersparende Verarbeitung ableiten. |
| Erkennung gesendeter Nachrichten | Prüfen, wann das Leeren eines Eingabefelds fälschlich als gesendete Nachricht zählt. Relevante Fälle festhalten, bevor die Heuristik geändert wird. |

## Verifikation

- Für den geprüften PR-Commit liefen Unit-Tests und Debug-APK-Build erfolgreich. [GitHub Actions](https://github.com/Hazeberry/Tastatur-/actions/runs/43799193961)
- Die Termux-Befunde stammen aus der Codeprüfung. Für die Abnahme sind Regressionstests sowie ein kurzer Gerätetest mit Termux und Tasker vorgesehen.

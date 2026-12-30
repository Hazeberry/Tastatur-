package de.hazeberry.keyboard

/**
 * Baut die Seite, die [ForgeActivity] anzeigt: FORGE (assets/forge/forge.html, unverändert) und davor
 * der Zusatz der App. Ohne Android-Code, damit ein Test sie auf dem Rechner in Chrome ausführen kann.
 */
object ForgePage {

    /** Reservierte Adresse, die es im Netz nicht gibt. Mit https, sonst fehlen FORGE Browser-Funktionen. */
    const val ADDRESS = "https://appassets.androidplatform.net/forge.html"

    /**
     * [stand]: Kopie des gespeicherten Stands als JSON (siehe `save` in app.js) oder null.
     *
     * Der Zusatz kommt hinter die Inhaltsrichtlinie von FORGE, aber vor alles andere: Er muss den Stand
     * zurückgeben und seine Haken setzen, bevor FORGE startet.
     */
    fun build(forge: String, css: String, js: String, stand: String?): String {
        val at = forge.indexOf("<title>")
        require(at > 0) { "forge.html hat keinen Titel, der Zusatz findet seinen Platz nicht." }
        // "<" gibt es in JSON nur in Zeichenketten. Ein "</script>" im Code würde hier alles beenden.
        val data = (stand ?: "null").replace("<", "\\u003c")
        return forge.substring(0, at) + "<style>$css</style><script>var forgeStand=$data;</script><script>$js</script>" + forge.substring(at)
    }
}

package de.hazeberry.keyboard

import android.content.Context

/**
 * Alle Einstellungen und der Zählerstand. Liegt in SharedPreferences,
 * bleibt also nach einem Neustart erhalten und verlässt das Gerät nie.
 */
class SignatureStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Hauptschalter für das automatische Einfügen. */
    var enabled: Boolean
        get() = prefs.getBoolean(K_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(K_ENABLED, value).apply()
        }

    var signature: String
        get() = prefs.getString(K_SIGNATURE, "") ?: ""
        set(value) {
            prefs.edit().putString(K_SIGNATURE, value).apply()
        }

    /** Nach wie vielen gesendeten Nachrichten die Signatur fällig wird. 0 = aus. */
    var messageInterval: Int
        get() = prefs.getInt(K_MESSAGES, 5)
        set(value) {
            prefs.edit().putInt(K_MESSAGES, value.coerceAtLeast(0)).apply()
        }

    /** Nach wie vielen Minuten seit der letzten Signatur sie wieder fällig wird. 0 = aus. */
    var minuteInterval: Int
        get() = prefs.getInt(K_MINUTES, 0)
        set(value) {
            prefs.edit().putInt(K_MINUTES, value.coerceAtLeast(0)).apply()
        }

    var haptics: Boolean
        get() = prefs.getBoolean(K_HAPTICS, true)
        set(value) {
            prefs.edit().putBoolean(K_HAPTICS, value).apply()
        }

    /** Klang der Tasten, null = aus. */
    var keySound: KeySoundStyle?
        get() {
            val name = prefs.getString(K_KEY_SOUND, KeySoundStyle.RICH.name)
            return KeySoundStyle.entries.find { it.name == name }
        }
        set(value) {
            prefs.edit().putString(K_KEY_SOUND, value?.name ?: "OFF").apply()
        }

    /** Lautstärke des Tastenklangs in Prozent, zusätzlich zur Lautstärke des Handys. */
    var keySoundVolume: Int
        get() = prefs.getInt(K_KEY_SOUND_VOLUME, 70)
        set(value) {
            prefs.edit().putInt(K_KEY_SOUND_VOLUME, value.coerceIn(0, 100)).apply()
        }

    /** Beim Einfügen einer einzelnen Datei "[Datei: name]" darüber setzen. Bei mehreren immer. */
    var fileHeader: Boolean
        get() = prefs.getBoolean(K_FILE_HEADER, true)
        set(value) {
            prefs.edit().putBoolean(K_FILE_HEADER, value).apply()
        }

    /** Vorschau mit Abfrage-Auswahl, bevor Dateien eingefügt werden. Aus = direkt einfügen. */
    var filePreview: Boolean
        get() = prefs.getBoolean(K_FILE_PREVIEW, true)
        set(value) {
            prefs.edit().putBoolean(K_FILE_PREVIEW, value).apply()
        }

    /**
     * Abfrage-Vorlagen als Text (Format siehe [FileCompose]). Nie bearbeitet = die mitgelieferten;
     * ein leerer Text bedeutet bewusst "keine Vorlagen". Die mitgelieferten werden nicht als eigene
     * gespeichert, damit verbesserte Fassungen auch ankommen.
     */
    var queryTemplatesText: String
        get() = prefs.getString(K_QUERIES, null) ?: FileCompose.DEFAULT_TEMPLATES
        set(value) {
            prefs.edit().putString(K_QUERIES, value.takeIf { it != FileCompose.DEFAULT_TEMPLATES }).apply()
        }

    val queryTemplates: List<QueryTemplate> get() = FileCompose.parseTemplates(queryTemplatesText)

    /**
     * Name der Abfrage, die in der Vorschau vorausgewählt ist und ohne Vorschau gleich angehängt
     * wird; leer = keine. Folgt der zuletzt benutzten, änderbar in den Einstellungen.
     */
    var lastQuery: String
        get() = prefs.getString(K_LAST_QUERY, "") ?: ""
        set(value) {
            prefs.edit().putString(K_LAST_QUERY, value).apply()
        }

    /** Taste </> in der Leiste, die FORGE öffnet. */
    var forgeKey: Boolean
        get() = prefs.getBoolean(K_FORGE_KEY, true)
        set(value) {
            prefs.edit().putBoolean(K_FORGE_KEY, value).apply()
        }

    /** Termux-Anbindung (Taste ▶ und Kürzel). Aus, bis der Nutzer sie einschaltet. */
    var termuxEnabled: Boolean
        get() = prefs.getBoolean(K_TERMUX, false)
        set(value) {
            prefs.edit().putBoolean(K_TERMUX, value).apply()
        }

    /** Name der Aktion in ~/.tastatur/aktionen, die beim Tippen auf ▶ läuft. */
    var termuxAction: String
        get() = prefs.getString(K_TERMUX_ACTION, "standard") ?: "standard"
        set(value) {
            prefs.edit().putString(K_TERMUX_ACTION, value).apply()
        }

    /** Kürzel wie ";;datum" nach der Leertaste an Termux geben. */
    var termuxTriggers: Boolean
        get() = prefs.getBoolean(K_TERMUX_TRIGGERS, true)
        set(value) {
            prefs.edit().putBoolean(K_TERMUX_TRIGGERS, value).apply()
        }

    /** Wer die Signatur per Tasker ändern will, muss dieses Token mitschicken. Leer = gesperrt. */
    var taskerToken: String
        get() = prefs.getString(K_TOKEN, "") ?: ""
        set(value) {
            prefs.edit().putString(K_TOKEN, value).apply()
        }

    var count: Int
        get() = prefs.getInt(K_COUNT, 0)
        private set(value) {
            prefs.edit().putInt(K_COUNT, value).apply()
        }

    /** Wird z. B. von Tasker gesetzt: die Signatur ist beim nächsten Nachrichtenbeginn fällig. */
    var pending: Boolean
        get() = prefs.getBoolean(K_PENDING, false)
        set(value) {
            prefs.edit().putBoolean(K_PENDING, value).apply()
        }

    private var lastInsertedAt: Long
        get() = prefs.getLong(K_LAST, 0L)
        set(value) {
            prefs.edit().putLong(K_LAST, value).apply()
        }

    /** Eine Nachricht gilt als gesendet. */
    fun registerMessageSent() {
        count += 1
        if (lastInsertedAt == 0L) lastInsertedAt = System.currentTimeMillis()
    }

    fun isDue(now: Long = System.currentTimeMillis()): Boolean {
        if (!enabled || signature.isBlank()) return false
        if (pending) return true
        if (messageInterval > 0 && count >= messageInterval) return true
        val last = lastInsertedAt
        if (minuteInterval > 0 && last > 0L && now - last >= minuteInterval * 60_000L) return true
        return false
    }

    /** Wie viele Nachrichten noch bis zur Signatur, oder null, wenn nicht nach Anzahl gezählt wird. */
    fun messagesUntilDue(): Int? =
        if (messageInterval > 0) (messageInterval - count).coerceAtLeast(0) else null

    /** Gibt die Signatur zurück, wenn sie fällig ist, und setzt dann Zähler und Flag zurück. */
    fun takeDueSignature(): String? {
        if (!isDue()) return null
        reset()
        return signature
    }

    /** Zähler, Flag und Zeitbasis zurücksetzen (z. B. nach manuellem Einfügen). */
    fun reset() {
        count = 0
        pending = false
        lastInsertedAt = System.currentTimeMillis()
    }

    private companion object {
        const val PREFS = "hazeberry_keyboard"
        const val K_ENABLED = "enabled"
        const val K_SIGNATURE = "signature"
        const val K_MESSAGES = "message_interval"
        const val K_MINUTES = "minute_interval"
        const val K_HAPTICS = "haptics"
        const val K_KEY_SOUND = "key_sound"
        const val K_KEY_SOUND_VOLUME = "key_sound_volume"
        const val K_TOKEN = "tasker_token"
        const val K_FILE_HEADER = "file_header"
        const val K_FILE_PREVIEW = "file_preview"
        const val K_QUERIES = "query_templates"
        const val K_LAST_QUERY = "last_query"
        const val K_FORGE_KEY = "forge_key"
        const val K_TERMUX = "termux_enabled"
        const val K_TERMUX_ACTION = "termux_action"
        const val K_TERMUX_TRIGGERS = "termux_triggers"
        const val K_COUNT = "count"
        const val K_PENDING = "pending"
        const val K_LAST = "last_inserted_at"
    }
}

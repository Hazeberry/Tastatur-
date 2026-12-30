package de.hazeberry.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * FORGE mit unserem Zusatz in einem echten Browser. Läuft vor allem dann auf Fehler, wenn eine neue
 * Fassung von forge.html Bedienelemente umbenennt, die app.js benutzt. Ohne Chrome wird übersprungen.
 */
class ForgePageTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val assets = File("src/main/assets/forge")
    private fun asset(name: String) = File(assets, name).readText()

    private val chrome = listOf(
        "/opt/pw-browsers/chromium", "/usr/bin/google-chrome", "/usr/bin/chromium", "/usr/bin/chromium-browser",
        "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
    ).map(::File).firstOrNull { it.canExecute() }

    /**
     * Baut die Seite wie die App und führt darin [script] aus. Was es an `say(...)` übergibt, kommt zurück.
     * Hilfen im Skript: `code(text)` öffnet Code, `until(bedingung)` wartet, `start()` drückt Start.
     */
    private fun run(script: String, stand: String? = null): List<String> {
        assumeNotNull(chrome)
        val helpers = """
            const ${'$'} = id => document.getElementById(id);
            const say = value => console.log('SAGT ' + JSON.stringify(value) + ' ENDE');
            const until = async check => {
              for (let i = 0; i < 400; i++) { if (check()) return; await new Promise(r => setTimeout(r, 25)); }
              throw new Error('Wartet vergeblich auf ' + check);
            };
            const code = async (text, mode = 'worker', name = 'a.js') => {
              forgeApp.open({ name, mode, code: text });
              await until(() => forgeApp.code() === text);
            };
            const start = () => {
              ${'$'}('run').click();
              if (${'$'}('consent').open) ${'$'}('consentYes').click();
            };
            const logs = () => ${'$'}('logs').textContent;
            const click = id => { ${'$'}(id).click(); return forgeApp.take(); };
        """.trimIndent()
        val page = ForgePage.build(asset("forge.html"), asset("app.css"), asset("app.js"), stand) +
            "<script>addEventListener('load', async () => { $helpers\n" +
            "try { await until(() => forgeApp.started());\n$script\n} catch (e) { say('FEHLER ' + e.message); } say('FERTIG'); });</script>"
        val file = folder.newFile("${System.nanoTime()}.html").apply { writeText(page) }
        val process = ProcessBuilder(
            chrome!!.path, "--headless=new", "--no-sandbox", "--disable-gpu", "--window-size=411,900", "--no-first-run",
            "--proxy-server=http://127.0.0.1:9", "--enable-logging=stderr", "--user-data-dir=${folder.newFolder()}", file.toURI().toString()
        ).redirectErrorStream(true).start()
        val killer = Thread { if (!process.waitFor(60, TimeUnit.SECONDS)) process.destroyForcibly() }.apply { isDaemon = true; start() }
        val said = ArrayList<String>()
        process.inputStream.bufferedReader().useLines { lines ->
            for (line in lines) {
                val value = Regex("SAGT (.*) ENDE").find(line)?.groupValues?.get(1) ?: continue
                if (value == "\"FERTIG\"") break
                said += value
            }
        }
        process.destroyForcibly()
        killer.join()
        return said
    }

    @Test
    fun opensCodeRunsItAndHandsOverCodeAndOutput() {
        val result = run(
            """
            await code('console.log("erster"); fehlt();');
            start();
            await until(() => ${'$'}('state').dataset.kind === 'error');
            say(${'$'}('appChat').classList.contains('hint'));
            await code('console.log("Hallo", 6 * 7);');
            say(click('appChat')[0].log);
            start();
            await until(() => logs().includes('Hallo 42'));
            say(click('appChat'));
            say(click('export'));
            say(click('appClip'));
            """
        )
        assertEquals("true", result[0]) // Nach einem Fehler fällt "In den Chat" auf.
        assertEquals("Neuer Code, der noch nicht lief, hat keine Ausgabe", "\"\"", result[1])
        assertTrue(result[2], result[2].contains(""""type":"chat","code":"console.log(\"Hallo\", 6 * 7);","mode":"worker","log":"""))
        assertTrue("Nur der letzte Lauf: ${result[2]}", "Hallo 42" in result[2] && "erster" !in result[2])
        assertEquals("""[{"type":"export","name":"forge-code.js"}]""", result[3])
        assertEquals("""[{"type":"clip"}]""", result[4])
        assertEquals(5, result.size)
    }

    /** Viele Seiten merken sich etwas. Im abgeschotteten Rahmen gibt es dafür nur unseren Ersatz. */
    @Test
    fun previewedPagesCanStoreValues() {
        val result = run(
            """
            await code('<!doctype html>\n<body>\n<script>\nlocalStorage.setItem("best", 7);\nlocalStorage.zahl = 5;\n' +
              'console.log(localStorage.getItem("best"), localStorage.zahl, localStorage.length, sessionStorage.getItem("x"));\n' +
              'gibtEsNicht();\n<' + '/script>', 'dom', 'a.html');
            start();
            await until(() => logs().includes('gibtEsNicht'));
            say(logs());
            say([localStorage.getItem('best'), localStorage.zahl ?? null]);
            """
        )
        assertTrue(result[0], "7 5 2 null" in result[0])
        assertTrue("Zeile 7 muss stimmen: ${result[0]}", "7" in result[0].substringAfter("gibtEsNicht"))
        assertEquals("FORGE selbst bleibt unberührt", "[null,null]", result[1])
    }

    @Test
    fun backClosesWhatIsOpen() {
        val result = run(
            """
            say(forgeApp.back());
            ${'$'}('help').click(); say([!!document.querySelector('dialog[open]'), forgeApp.back(), !!document.querySelector('dialog[open]')]);
            ${'$'}('view').value = 'preview'; ${'$'}('view').dispatchEvent(new Event('change'));
            say([forgeApp.back(), ${'$'}('view').value, forgeApp.back()]);
            """
        )
        assertEquals(listOf("false", "[true,true,false]", """[true,"editor",false]"""), result)
    }

    /** Die Kopie der App gilt, bis auf der Platte etwas Neueres liegt. */
    @Test
    fun savedCopyBringsCodeAndSettingsBack() {
        val stand = run(
            """
            await code('let gemerkt = 1;');
            ${'$'}('wrap').click();
            say(forgeApp.save());
            """
        ).single()
        val result = run(
            """
            await until(() => forgeApp.code() !== '');
            say([forgeApp.code(), ${'$'}('wrap').checked]);
            """,
            stand
        )
        assertEquals(listOf("""["let gemerkt = 1;",true]"""), result)
        assertEquals("Eine kaputte Kopie stört nicht", listOf("true"), run("say(forgeApp.started());", "{\"x\":1}"))
    }

    /** Alles, was app.js anfasst, ist für den Finger da: sichtbar und nicht abgeschnitten. */
    @Test
    fun buttonsAreVisibleOnPhones() {
        val result = run(
            """
            for (const id of ['run', 'stop', 'appChat', 'view', 'appClip', 'open', 'export', 'help']) {
              const r = ${'$'}(id).getBoundingClientRect();
              if (r.width < 30 || r.height < 30 || r.left < 0 || r.right > innerWidth + 1) say([id, r.left, r.right, r.width, r.height]);
            }
            say([innerWidth < 760, innerHeight > 620]);
            """
        )
        assertEquals(listOf("[true,true]"), result)
    }
}

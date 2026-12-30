/*
 * Verbindet FORGE mit der Tastatur-App. Läuft nur dort, und zwar vor FORGE selbst (siehe ForgePage.kt).
 *
 * forge.html bleibt unverändert, damit sich eine neue Fassung einfach austauschen lässt. Deshalb geht
 * hier alles über Bedienelemente und Browser-Funktionen, nichts über Innereien von FORGE.
 */
(() => {
  'use strict';
  const $ = id => document.getElementById(id);
  const change = (id, value) => {
    $(id).value = value;
    $(id).dispatchEvent(new Event('change'));
  };

  document.documentElement.classList.add('app');

  // ------------------------------------------------------------------ Gespeicherter Stand
  // WebView schreibt localStorage erst nach bis zu einer Minute auf die Platte. Schließt Android die App
  // vorher, fehlt das Letzte. Deshalb behält die App beim Verlassen eine Kopie (save) und gibt sie beim
  // Start zurück (forgeStand). Der Zähler verrät, ob danach noch Neueres auf die Platte kam.
  const COUNT = 'forge-app-stand';
  const count = data => Number(data[COUNT] ?? 0);
  try {
    if (window.forgeStand && count(forgeStand) >= count(localStorage)) {
      localStorage.clear();
      for (const [key, value] of Object.entries(forgeStand)) localStorage.setItem(key, value);
    }
  } catch { /* ohne Speicher startet FORGE eben leer */ }

  // ------------------------------------------------------------------ Nachrichten an die App
  // Die App bemerkt den Seitenwechsel, verhindert ihn und holt sich, was hier liegt (take). Code in der
  // Vorschau kann das nicht auslösen: Sein Rahmen darf die Hauptseite nicht wechseln.
  const outbox = [];
  const send = message => {
    outbox.push(message);
    location.href = 'forge:app';
  };

  // ------------------------------------------------------------------ Vorschau
  // Im abgeschotteten Rahmen wirft schon der Zugriff auf localStorage einen Fehler, und die halbe Seite
  // läuft nicht (Bestwerte, Aufgabenlisten ...). Ersatz im Arbeitsspeicher, bis zum nächsten Start.
  const storage = () => {
    for (const name of ['localStorage', 'sessionStorage']) {
      const map = new Map();
      const api = {
        getItem: k => map.get(String(k)) ?? null,
        setItem: (k, v) => { map.set(String(k), String(v)); },
        removeItem: k => { map.delete(String(k)); },
        clear: () => map.clear(),
        key: i => [...map.keys()][i] ?? null
      };
      const value = new Proxy(api, {
        get: (t, k) => k === 'length' ? map.size : k in t ? t[k] : map.get(k),
        set: (t, k, v) => { map.set(String(k), String(v)); return true; },
        has: (t, k) => k in t || map.has(k),
        deleteProperty: (t, k) => { map.delete(k); return true; },
        ownKeys: () => [...map.keys()],
        getOwnPropertyDescriptor: (t, k) =>
          map.has(k) ? { value: map.get(k), writable: true, enumerable: true, configurable: true } : undefined
      });
      Object.defineProperty(window, name, { value });
    }
  };

  let run = null; // Letzter Start: die Konsolenzeile davor. null = der Code lief noch nicht.
  const srcdoc = Object.getOwnPropertyDescriptor(HTMLIFrameElement.prototype, 'srcdoc');
  Object.defineProperty(HTMLIFrameElement.prototype, 'srcdoc', {
    ...srcdoc,
    set(page) {
      run = { after: $('logs').lastElementChild };
      if (this.sandbox.contains('allow-scripts')) {
        // Hinter die Inhaltsrichtlinie, in dieselbe Zeile: Sonst stimmen die Zeilennummern bei Fehlern nicht.
        const at = page.indexOf('>', page.indexOf('Content-Security-Policy')) + 1;
        page = page.slice(0, at) + '<script>(' + String(storage).replace(/\s*\n\s*/g, ' ') + ')()<\/script>' + page.slice(at);
      }
      srcdoc.set.call(this, page);
    }
  });

  /** Was der Code beim letzten Start ausgegeben hat. */
  const output = () => {
    if (!run) return '';
    const lines = [...$('logs').children];
    const label = { error: 'Fehler: ', warn: 'Warnung: ' };
    return lines.slice(lines.indexOf(run.after) + 1)
      .map(line => (label[line.className] ?? '') + line.textContent)
      .join('\n');
  };

  // ------------------------------------------------------------------ Code holen
  // Heraus gibt FORGE ihn nur über „Export“: Es baut eine Datei und klickt einen Link zum Herunterladen.
  // Damit kann ein WebView nichts anfangen, also merken wir uns den Inhalt, und die App speichert ihn.
  let file = '';
  let onlyCode = false;
  window.Blob = class extends Blob {
    constructor(parts, options) {
      super(parts, options);
      file = parts[0];
    }
  };
  HTMLAnchorElement.prototype.click = function () {
    if (!onlyCode) send({ type: 'export', name: this.download });
  };
  const code = () => {
    onlyCode = true;
    $('export').click();
    onlyCode = false;
    return file;
  };

  // ------------------------------------------------------------------ Aufrufe aus der App
  window.forgeApp = {
    /** Hat FORGE seine Oberfläche aufgebaut? Ein zu alter WebView bricht vorher ab. */
    started: () => $('position').textContent !== '',

    take: () => outbox.splice(0),

    code,

    /** FORGE öffnet den Code wie eine Datei: Der bisherige Stand kommt in den Verlauf, Fehler stehen in der Konsole. */
    open({ name, code, mode }) {
      while (this.back());
      change('mode', mode);
      const files = new DataTransfer();
      files.items.add(new File([code], name));
      $('import').files = files.files;
      $('import').dispatchEvent(new Event('change'));
    },

    /** Zurück-Taste: schließt, was gerade offen ist. false = nichts mehr offen. */
    back() {
      const dialog = document.querySelector('dialog[open]');
      const search = document.querySelector('.cm-search [name=close]');
      if (dialog) dialog.close();
      else if (document.body.classList.contains('fullscreen')) $('full').click();
      else if (search) search.click();
      else if (matchMedia('(max-width:760px)').matches && $('view').value === 'preview') change('view', 'editor');
      else return false;
      return true;
    },

    /** Sofort sichern. FORGE tut das sonst erst kurz nach dem Tippen. Liefert die Kopie für die App. */
    save() {
      dispatchEvent(new Event('pagehide'));
      const stand = { ...localStorage };
      localStorage.setItem(COUNT, count(stand) + 1);
      return stand;
    }
  };

  // ------------------------------------------------------------------ Oberfläche
  addEventListener('DOMContentLoaded', () => {
    const button = (id, label, action) => {
      const b = document.createElement('button');
      b.id = id;
      b.textContent = label;
      b.onclick = action;
      return b;
    };
    // Die Kopfzeile entfällt in der App, ihre Knöpfe wandern in die Leiste.
    const chat = button('appChat', 'In den Chat', () =>
      send({ type: 'chat', code: code(), mode: $('mode').value, log: output() }));
    $('stop').after(chat, $('view'));
    const clip = button('appClip', '📋 Kopiertes', () => send({ type: 'clip' }));
    clip.ariaLabel = 'Kopierten Code öffnen';
    $('open').before(clip);
    $('history').after($('help'));

    new MutationObserver(() => {
      const kind = $('state').dataset.kind;
      if (kind === 'loaded') run = null;
      // Nach einem Fehler ist der nächste Schritt fast immer: der KI davon erzählen.
      chat.classList.toggle('hint', kind === 'error');
    }).observe($('state'), { attributeFilter: ['data-kind'] });

    // Umbruch, Schriftgröße und Ansicht merken. Den Modus nicht: Den setzt FORGE absichtlich zurück.
    const KEY = 'forge-app';
    let saved = {};
    try { saved = JSON.parse(localStorage.getItem(KEY)) ?? {}; } catch { /* unlesbar: Vorgaben */ }
    const remember = (name, value) => {
      saved[name] = value;
      try { localStorage.setItem(KEY, JSON.stringify(saved)); } catch { /* Speicher voll */ }
    };
    if (saved.wrap) $('wrap').click();
    if (saved.font) change('font', saved.font);
    change('view', saved.view ?? 'editor');
    $('wrap').addEventListener('change', () => remember('wrap', $('wrap').checked));
    $('font').addEventListener('change', () => remember('font', $('font').value));
    $('view').addEventListener('change', () => remember('view', $('view').value === 'all' ? 'all' : 'editor'));
    document.documentElement.classList.add('ready');
  });
})();

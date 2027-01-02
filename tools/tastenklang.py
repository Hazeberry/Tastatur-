#!/usr/bin/env python3
"""Berechnet die Tastenklänge der App. Nichts davon ist aufgenommen, also gehören sie niemand anderem.

Aufruf im Hauptordner des Projekts (braucht numpy):

    python3 tools/tastenklang.py

Schreibt app/src/main/res/raw/<Klang>_<Taste>_<Nummer>.wav und kommt immer zum selben Ergebnis. Neue Dateien
auch in KeySoundStyle (KeySound.kt) eintragen.

Eine echte Taste klingt so, und daraus besteht auch hier jeder Anschlag:
  1. ein leiser Vorschlag, der Schalter schnappt,
  2. der Hauptschlag: viele Schwingungen von 250 Hz bis 10 kHz, die schon nach wenigen Millisekunden fast weg
     sind. Klingen sie länger, hört man ein Xylophon statt einer Taste,
  3. leises Nachrasseln, rund 60 ms lang. Ohne das klingt es wie ein Knall.
"""
import pathlib
import wave

import numpy as np

RATE = 48000  # Das Tempo fast aller Handys. Bei jedem anderen müsste Android umrechnen, und der Klang käme später.
TARGET = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/res/raw"

# Sechs Gruppen von Schwingungen: Mitte in Hertz und Anzahl.
GROUPS = [(300, 5), (650, 9), (1300, 14), (2600, 18), (5200, 20), (9500, 14)]

# pitch: Tonhöhe. levels: Lautstärke der sechs Gruppen in dB. decay: So viele ms, bis eine Schwingung von 1 kHz
# auf ein Zehntel gefallen ist. slope: wie viel schneller hohe Töne verklingen. contact: Dauer des Stoßes in ms.
# tail: Ausklang (dB, ms). pre: Vorschlag (dB, ms davor, Tonhöhe). post: Nachschlag (dB, ms danach).
# rattle: Rauschen (dB, ms). ticks: kleine Nachschläge (Anzahl, dB). up: Loslassen (Tonhöhe, dB).
STYLES = {
    "rich": {
        "pitch": 0.93, "levels": [-6, -17, 6, 3, -14, -5], "decay": 9.4, "slope": 0.89,
        "contact": 0.08, "tail": (-16, 46), "pre": (-19, 3, 1), "post": (-25, 16),
        "rattle": (-32, 68), "ticks": (0, -33), "up": (1.46, -9),
        "seeds": {
            "letter": [3, 17, 23, 24, 25], "space": [6, 23], "enter": [7],
            "delete": [3, 23], "letter_up": [7, 23, 24], "big_up": [23],
        },
    },
    "bright": {
        "pitch": 1.27, "levels": [-7, -17, -7, 6, -3, -11], "decay": 10.0, "slope": 0.86,
        "contact": 0.17, "tail": (-25, 55), "pre": (-8, 12, 2.6), "post": (-18, 12),
        "rattle": (-42, 30), "ticks": (2, -26), "up": (0.99, -11),
        "seeds": {
            "letter": [5, 10, 14, 21, 22], "space": [5, 9], "enter": [5],
            "delete": [10, 14], "letter_up": [21, 22, 23], "big_up": [23],
        },
    },
    "soft": {
        "pitch": 0.78, "levels": [-8, -19, -1, 2, -8, -26], "decay": 9.8, "slope": 0.9,
        "contact": 0.12, "tail": (-17, 42), "pre": (-22, 3, 2.2), "post": (-30, 13),
        "rattle": (-43, 49), "ticks": (7, -28), "up": (1.84, -7),
        "seeds": {
            "letter": [2, 6, 9, 19, 26], "space": [6, 19], "enter": [19],
            "delete": [6, 9], "letter_up": [6, 23, 25], "big_up": [14],
        },
    },
    "typewriter": {
        "pitch": 1.11, "levels": [-6, -11, -8, 3, -9, -14], "decay": 17.1, "slope": 0.9,
        "contact": 0.07, "tail": (-24, 100), "pre": (-12, 16.6, 0.7), "post": (-22, 20),
        "rattle": (-34, 72), "ticks": (4, -34), "up": (0.9, -2), "bell": True,
        "seeds": {
            "letter": [1, 6, 10, 14, 24], "space": [5, 9], "enter": [8],
            "delete": [1, 10], "letter_up": [1, 10, 14], "big_up": [14],
        },
    },
}

# Andere Tasten, andere Größe: Tonhöhe, mehr Höhen in dB je Gruppe, Ausklang, Lautstärke in dB, weitere Schläge.
# Eine lange Taste kommt nicht überall zugleich auf, daher die Nachschläge der Leertaste (ms, dB).
KEYS = {
    "letter": (1.00, 0.0, 1.00, 0.0, []),
    "delete": (0.95, -0.2, 1.05, 0.0, []),
    "space": (0.80, -0.6, 1.25, 0.5, [(4.5, -8), (13, -15)]),
    "enter": (0.88, -0.4, 1.15, 0.5, [(7, -12)]),
    "letter_up": (1.00, 0.6, 0.85, 0.0, []),
    "big_up": (0.82, 0.2, 1.05, 1.0, [(5, -8)]),
}


def noise(rng, n, low, high):
    """Rauschen zwischen zwei Frequenzen."""
    spectrum = np.fft.rfft(rng.standard_normal(n))
    f = np.fft.rfftfreq(n, 1 / RATE)
    spectrum *= 1 / np.sqrt(1 + (low / np.maximum(f, 1)) ** 4) / np.sqrt(1 + (f / high) ** 4)
    y = np.fft.irfft(spectrum, n)
    return y / y.std()


def hit(rng, s, n, pitch, treble, damping=1.0):
    """Ein Schlag: Ein kurzer Stoß bringt viele gedämpfte Schwingungen zum Klingen."""
    f, level = [], []
    for i, (center, count) in enumerate(GROUPS):
        place = (np.arange(count) + rng.uniform(.15, .85, count)) / count * 2 - 1
        f.append(center * pitch * 2 ** (place * .5))
        level.append(s["levels"][i] + treble * (i - 2.5) + rng.normal(0, 3, count) - 10 * np.log10(count))
    f, level = np.concatenate(f), np.concatenate(level)
    t = np.arange(n) / RATE * 1000
    fast = s["decay"] * (f / 1000) ** -s["slope"] * rng.uniform(.75, 1.3, len(f)) * damping
    slow = s["tail"][1] * rng.uniform(.7, 1.3, len(f)) * (f / 1500) ** -.25
    envelope = 10 ** (-t / fast[:, None]) + 10 ** (s["tail"][0] / 20) * 10 ** (-t / slow[:, None])
    phase = rng.uniform(-np.pi, np.pi, len(f))
    waves = np.sin(2 * np.pi * f[:, None] * t / 1000 + phase[:, None])
    y = (10 ** (level / 20) / np.sqrt(fast / 5) @ (envelope * waves))
    m = max(3, int(s["contact"] * RATE / 1000))
    push = np.sin(np.pi * (np.arange(m) + .5) / m)
    y = np.convolve(y, push / push.sum())[:n]
    return y / np.abs(y).max()


def bell(n):
    """Die Glocke der Schreibmaschine."""
    t = np.arange(n) / RATE
    partials = [(1, 1, .42), (1.003, .5, .38), (2.72, .5, .17), (5.15, .28, .08), (8.2, .12, .04)]
    y = sum(a * np.exp(-t / decay) * np.sin(2 * np.pi * 2150 * k * t) for k, a, decay in partials)
    return y * (1 - np.exp(-t / .0006)) / np.abs(y).max()


def sound(rng, s, key):
    """Eine Taste beim Drücken oder Loslassen."""
    pitch, treble, damping, _, extra = KEYS[key]
    up = key.endswith("_up")
    pitch *= s["pitch"] * (s["up"][0] if up else 1)
    ring = key == "enter" and s.get("bell")
    n = int((900 if ring else 150 if key in ("space", "enter") else 125) * RATE / 1000)
    y = np.zeros(n)

    def add(ms, db, **how):
        i = int(ms * RATE / 1000)
        y[i:] += 10 ** (db / 20) * hit(rng, s, n - i, **{"pitch": pitch, "treble": treble, "damping": damping, **how})

    db, before, higher = s["pre"]
    start = before * rng.uniform(.88, 1.12) * (.7 if up else 1)
    add(0, db + rng.uniform(-1.3, 1.3), pitch=pitch * higher, treble=treble + 1.5, damping=.7)
    add(start, 0)
    for ms, db in [(s["post"][1], s["post"][0])] + extra:
        add(start + ms * rng.uniform(.85, 1.15), db + rng.uniform(-1.6, 1.6), pitch=pitch * rng.uniform(.95, 1.12))

    i = int(start * RATE / 1000)
    t = np.arange(n - i) / RATE * 1000
    rattle = noise(rng, n - i, 900 * pitch, 5200 * pitch) * np.clip(1 + .55 * noise(rng, n - i, 20, 260), .1, None)
    rattle *= 10 ** (s["rattle"][0] / 20) * 10 ** (-t / s["rattle"][1])
    for _ in range(s["ticks"][0]):
        j, m = int(rng.uniform(10, 60) * RATE / 1000), int(7 * RATE / 1000)
        db = s["ticks"][1] + rng.uniform(-6, 3)
        rattle[j:j + m] += 10 ** (db / 20) * hit(rng, s, m, pitch * rng.uniform(1.1, 1.6), treble + 1, .6)
    y[i:] += rattle * np.minimum(1, t)
    if ring:
        j = i + int(30 * RATE / 1000)
        y[j:] += .5 * bell(n - j)

    y[:8] *= np.arange(8) / 8
    fade = int((120 if ring else 15) * RATE / 1000)
    y[-fade:] *= np.cos(np.linspace(0, np.pi / 2, fade)) ** 2
    return y


def loudness(y):
    """Wie laut man das auf einem Handy hört: Das Ohr und der kleine Lautsprecher mögen keine Tiefen."""
    f = np.fft.rfftfreq(RATE, 1 / RATE)
    ear = 12194 ** 2 * f ** 4 / ((f ** 2 + 20.6 ** 2) * (f ** 2 + 12194 ** 2)
                                 * np.sqrt((f ** 2 + 107.7 ** 2) * (f ** 2 + 737.9 ** 2)))
    speaker = (f / 700) ** 2 / np.sqrt(1 + (f / 700) ** 4)
    return 10 * np.log10((np.abs(np.fft.rfft(y[:RATE // 8], RATE) * ear * speaker) ** 2).sum())


def main():
    sounds = {}
    for name, s in STYLES.items():
        for key, seeds in s["seeds"].items():
            for number, seed in enumerate(seeds, 1):
                y = sound(np.random.default_rng(seed), s, key)
                wanted = KEYS[key][3] + (s["up"][1] if key.endswith("_up") else 0)
                sounds[f"{name}_{key}_{number}"] = y * 10 ** ((wanted - loudness(y)) / 20)
    # Alle gleich laut, und der höchste Ausschlag knapp unter der Grenze.
    peak = max(np.abs(y).max() for y in sounds.values())
    TARGET.mkdir(parents=True, exist_ok=True)
    for name, y in sounds.items():
        with wave.open(str(TARGET / f"{name}.wav"), "wb") as file:
            file.setparams((1, 2, RATE, 0, "NONE", ""))
            file.writeframes((y / peak * .89 * 32767).round().astype("<i2").tobytes())
    print(f"{len(sounds)} Klänge nach {TARGET} geschrieben.")


if __name__ == "__main__":
    main()

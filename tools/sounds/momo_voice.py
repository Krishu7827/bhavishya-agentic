"""Momo's voice and body sounds, made from scratch (no samples, no licences).

Character: a tiny squishy dumpling. Two layers, one creature:
  - BODY: soft dough squishes, boops, plops, bubbles (touch, movement, UI).
  - VOICE: a tiny high voice that only ever says "mo" (feelings and events).

The voice is a small formant synthesiser: a glottal-pulse source with vibrato, jitter and breath,
shaped by time-varying vocal-tract resonances, so "m" (nasal hum) slides into "o" / "a" / "ee".
Every sound gets 3 variants (slightly different pitch, timing and wobble) so nothing repeats.

Run:  python3 momo_voice.py OUTDIR   -> OUTDIR/wav/*.wav and OUTDIR/ogg/*.ogg (Android res/raw)
"""
import os
import subprocess
import sys

import numpy as np
from scipy import signal
from scipy.io import wavfile

SR = 44100


# ----------------------------------------------------------------------------- helpers
def t_of(dur):
    return np.arange(int(SR * dur)) / SR


def curve(n, pts):
    """Piecewise-linear curve through (time_fraction, value) points, n samples long."""
    xs = np.array([p[0] for p in pts]) * (n - 1)
    ys = np.array([p[1] for p in pts], dtype=float)
    return np.interp(np.arange(n), xs, ys)


def env_adsr(n, a=0.008, d=0.06, s=0.75, r=0.08):
    a_n, d_n, r_n = int(SR * a), int(SR * d), int(SR * r)
    s_n = max(0, n - a_n - d_n - r_n)
    e = np.concatenate([
        np.linspace(0, 1, max(a_n, 1)),
        np.linspace(1, s, max(d_n, 1)),
        np.full(s_n, s),
        np.linspace(s, 0, max(r_n, 1)),
    ])
    return np.pad(e, (0, max(0, n - len(e))))[:n]


def fade(x, ms=4):
    k = int(SR * ms / 1000)
    if k and len(x) > 2 * k:
        x[:k] *= np.linspace(0, 1, k)
        x[-k:] *= np.linspace(1, 0, k)
    return x


def resonate(x, freqs, bws, block=64):
    """Time-varying 2-pole resonator (one formant). freqs/bws: per-sample arrays."""
    y = np.zeros_like(x)
    zi = np.zeros(2)
    for i in range(0, len(x), block):
        f = float(freqs[min(i, len(freqs) - 1)])
        bw = float(bws[min(i, len(bws) - 1)])
        r = np.exp(-np.pi * bw / SR)
        c = 2 * r * np.cos(2 * np.pi * f / SR)
        a = [1.0, -c, r * r]
        g = (1 - r * r) / 2
        b = [g, 0.0, -g]  # band-pass: unity peak gain, no DC/Nyquist buzz
        seg, zi = signal.lfilter(b, a, x[i:i + block], zi=zi)
        y[i:i + block] = seg
    return y


def glottal(f0, rng, breath=0.08, jitter=0.004):
    """Band-limited glottal-ish pulse train following f0 (per-sample array)."""
    n = len(f0)
    f = f0 * (1 + jitter * rng.standard_normal(n).cumsum() / np.sqrt(np.arange(1, n + 1)))
    ph = 2 * np.pi * np.cumsum(f) / SR
    out = np.zeros(n)
    top = int(7000 / max(f.min(), 80))
    shimmer = 1 + 0.04 * signal.lfilter([0.02], [1, -0.98], rng.standard_normal(n))
    for k in range(1, max(2, top)):
        out += (k * f < 8000) * np.sin(k * ph + 0.3 * k) / (k ** 1.75)
    out = out * shimmer / (np.max(np.abs(out)) + 1e-9)
    noise = rng.standard_normal(n)
    # Breath rides on the same pulses (aspiration), so it goes through the mouth with the voice.
    puls = 0.5 + 0.5 * np.cos(ph)
    return out + breath * 1.6 * noise * puls


# Small-creature vowel formants (adult values scaled up ~1.35x).
VOWELS = {
    'm': ([320, 1400, 3300], [90, 300, 400], 0.28),   # nasal hum, lips closed
    'o': ([620, 1080, 3300], [90, 110, 220], 1.0),
    'a': ([1050, 1650, 3500], [110, 130, 250], 1.0),
    'i': ([420, 3000, 3900], [70, 160, 250], 0.85),
    'u': ([450, 1000, 3100], [80, 110, 220], 0.9),
}


def voice(dur, f0_pts, phones, amp_pts=None, rng=None, breath=0.08, vibrato=(6.5, 0.012)):
    """A tiny voice saying [phones]: list of (time_fraction, phone) keyframes, e.g.
    [(0, 'm'), (0.18, 'o'), (1, 'o')]. f0_pts: (time_fraction, Hz) points."""
    rng = rng or np.random.default_rng(0)
    n = int(SR * dur)
    t = np.arange(n) / SR
    f0 = curve(n, f0_pts) * (1 + vibrato[1] * np.sin(2 * np.pi * vibrato[0] * t + rng.uniform(0, 6)))
    src = glottal(f0, rng, breath=breath)
    # Interpolate formants and nasal gain between phone keyframes.
    fr = [curve(n, [(p, VOWELS[v][0][i]) for p, v in phones]) for i in range(3)]
    bw = [curve(n, [(p, VOWELS[v][1][i]) for p, v in phones]) for i in range(3)]
    gain = curve(n, [(p, VOWELS[v][2]) for p, v in phones])
    y = sum(resonate(src, fr[i], bw[i]) * [1.0, 0.55, 0.18][i] for i in range(3))
    # Nasal "m": the mouth is closed, so only the low murmur gets out.
    nasal = 1 - gain  # 0.72 while humming, 0 on the vowel
    low = signal.lfilter(*signal.butter(2, 420 / (SR / 2), 'low'), src)
    y = y * gain + low * nasal * 0.9
    y = signal.lfilter(*signal.butter(2, 5200 / (SR / 2), 'low'), y)
    amp = curve(n, amp_pts) if amp_pts else env_adsr(n, a=0.012, d=0.05, s=0.85, r=min(0.08, dur * 0.3))
    y *= amp
    y = signal.lfilter(*signal.butter(2, 120 / (SR / 2), 'high'), y)
    return fade(y / (np.max(np.abs(y)) + 1e-9))


def mo(dur=0.22, p0=620, p1=700, vowel='o', nasal=0.2, rng=None, amp=None, breath=0.08):
    """One 'mo' syllable."""
    return voice(dur, [(0, p0 * 0.92), (nasal, p0), (1, p1)],
                 [(0, 'm'), (nasal * 0.8, 'm'), (nasal + 0.12, vowel), (1, vowel)],
                 amp_pts=amp, rng=rng, breath=breath)


def seq(parts, gap=0.04):
    """Join sounds with small gaps (gap can be a list)."""
    out = []
    for i, p in enumerate(parts):
        out.append(p)
        g = (gap[i] if i < len(gap) else gap[-1]) if isinstance(gap, (list, tuple)) else gap
        if i < len(parts) - 1 and g > 0:
            out.append(np.zeros(int(SR * g)))
    return np.concatenate(out)


def mix(*layers):
    n = max(len(l) for l in layers)
    out = np.zeros(n)
    for l in layers:
        out[:len(l)] += l
    return out


def pad_to(x, start, total=None):
    y = np.concatenate([np.zeros(int(SR * start)), x])
    if total:
        y = np.pad(y, (0, max(0, int(SR * total) - len(y))))
    return y


def noise(dur, lo, hi, rng, env=None):
    n = int(SR * dur)
    x = rng.standard_normal(n)
    x = signal.lfilter(*signal.butter(2, [lo / (SR / 2), min(hi, 20000) / (SR / 2)], 'band'), x)
    if env is not None:
        x *= env
    return x / (np.max(np.abs(x)) + 1e-9)


# ----------------------------------------------------------------------------- body sounds
def squish(dur=0.12, f_from=900, f_to=300, rng=None, wet=0.6):
    """Soft dough squeeze: a sweeping band of noise + a rubbery low boop."""
    rng = rng or np.random.default_rng(1)
    n = int(SR * dur)
    centre = np.geomspace(f_from, f_to, n)
    x = rng.standard_normal(n)
    y = resonate(x, centre, np.full(n, 160.0), block=32)
    boop_f = np.geomspace(f_from * 0.42, f_to * 0.55, n)
    boop = np.sin(2 * np.pi * np.cumsum(boop_f) / SR)
    e = np.exp(-np.arange(n) / (SR * dur * 0.35)) * np.minimum(1, np.arange(n) / (SR * 0.004))
    out = (wet * y / (np.max(np.abs(y)) + 1e-9) + boop) * e
    return fade(out / (np.max(np.abs(out)) + 1e-9))


def boop(dur=0.16, f0=520, f1=330, rng=None):
    n = int(SR * dur)
    f = np.geomspace(f0, f1, n)
    ph = 2 * np.pi * np.cumsum(f) / SR
    x = np.sin(ph) + 0.25 * np.sin(2 * ph) + 0.08 * np.sin(3 * ph)
    e = np.exp(-np.arange(n) / (SR * dur * 0.3)) * np.minimum(1, np.arange(n) / (SR * 0.003))
    return fade(x * e)


def plop(dur=0.28, rng=None):
    rng = rng or np.random.default_rng(2)
    n = int(SR * dur)
    f = np.geomspace(420, 95, n)
    body = np.sin(2 * np.pi * np.cumsum(f) / SR) * np.exp(-np.arange(n) / (SR * 0.09))
    wet = noise(dur, 200, 2200, rng) * np.exp(-np.arange(n) / (SR * 0.03)) * 0.5
    return fade(body + wet)


def bubble(dur=0.11, f0=520, f1=1500):
    n = int(SR * dur)
    f = np.geomspace(f0, f1, n)
    x = np.sin(2 * np.pi * np.cumsum(f) / SR)
    e = np.exp(-np.arange(n) / (SR * dur * 0.35)) * np.minimum(1, np.arange(n) / (SR * 0.002))
    return fade(x * e)


def whoosh(dur=0.6, up=True, rng=None):
    rng = rng or np.random.default_rng(3)
    n = int(SR * dur)
    c = np.geomspace(500, 3200, n) if up else np.geomspace(3200, 450, n)
    x = resonate(rng.standard_normal(n), c, np.full(n, 900.0), block=32)
    e = np.sin(np.pi * np.linspace(0, 1, n)) ** 1.6
    return fade(x / (np.max(np.abs(x)) + 1e-9) * e)


def bell(dur=0.9, f=1318.5, rng=None):
    t = t_of(dur)
    parts = [(1, 1.0, 0.9), (2.0, 0.35, 0.5), (2.76, 0.22, 0.35), (5.4, 0.08, 0.18)]
    x = sum(a * np.sin(2 * np.pi * f * m * t) * np.exp(-t / d) for m, a, d in parts)
    x *= np.minimum(1, t / 0.002)
    # a soft wooden knock under the chime
    x += 0.25 * np.sin(2 * np.pi * 220 * t) * np.exp(-t / 0.03)
    return fade(x / np.max(np.abs(x)))


def sparkle(dur=0.6, rng=None):
    rng = rng or np.random.default_rng(4)
    notes = [1568, 2093, 2637, 3136]
    out = np.zeros(int(SR * dur))
    for i, f in enumerate(notes):
        b = bell(0.4, f) * 0.5
        s = int(SR * (0.05 * i + rng.uniform(0, 0.01)))
        out[s:s + len(b)] += b[:len(out) - s]
    return fade(out / np.max(np.abs(out)))


# ----------------------------------------------------------------------------- the 37 sounds
def build(rng, v):
    """All sounds for variant v (0..2). Returns {name: (samples, group)}."""
    j = lambda a=0.06: 1 + rng.uniform(-a, a)        # pitch jitter between variants
    P = 640 * j(0.05)                                  # Momo's base pitch for this variant
    S = {}

    # ---- A. touch
    S['momo_pop'] = (mix(squish(0.11, 1100 * j(), 380, rng, wet=0.4) * 0.7,
                         pad_to(mo(0.13, P * 1.25, P * 1.4, rng=rng, nasal=0.15), 0.05)), 'touch')
    S['momo_giggle'] = (seq([mo(0.085, P * 1.35 * j(0.04), P * 1.5, 'i', 0.12, rng) for _ in range(4 + (v % 2))],
                            gap=[0.035, 0.03, 0.04, 0.03, 0.03]), 'voice')
    purr_n = int(SR * 1.6)
    trem = 0.65 + 0.35 * np.sin(2 * np.pi * 24 * np.arange(purr_n) / SR)
    purr = voice(1.6, [(0, P * 0.42), (1, P * 0.38)], [(0, 'm'), (1, 'm')],
                 amp_pts=[(0, 0), (0.1, 1), (0.75, 0.9), (1, 0)], rng=rng, breath=0.25, vibrato=(3, 0.02)) * trem
    S['momo_purr'] = (purr, 'voice')
    S['momo_coo'] = (voice(0.62, [(0, P * 0.95), (0.6, P * 1.05), (1, P * 1.28)], [(0, 'm'), (0.2, 'm'), (0.38, 'u'), (1, 'o')],
                           amp_pts=[(0, 0), (0.15, 0.7), (0.7, 1), (1, 0)], rng=rng, breath=0.18), 'voice')
    S['momo_hello'] = (seq([mo(0.16, P * 1.05, P * 1.1, rng=rng), mo(0.24, P * 1.35, P * 1.55, rng=rng)], 0.03), 'voice')
    S['momo_whoosh'] = (mix(whoosh(0.7, True, rng) * 0.6,
                            pad_to(voice(0.45, [(0, P * 1.1), (1, P * 1.9)], [(0, 'm'), (0.15, 'o'), (1, 'u')], rng=rng), 0.1)), 'touch')
    S['momo_bonk'] = (mix(boop(0.18, 260 * j(), 140), squish(0.08, 600, 200, rng) * 0.5,
                          pad_to(mo(0.11, P * 1.5, P * 1.7, rng=rng, nasal=0.1), 0.06)), 'touch')
    S['momo_thud'] = (mix(plop(0.3, rng), pad_to(voice(0.12, [(0, P * 0.8), (1, P * 0.6)], [(0, 'm'), (1, 'u')], rng=rng) * 0.6, 0.12)), 'touch')
    S['momo_dizzy'] = (voice(1.1, [(0, P), (0.2, P * 1.3), (0.4, P * 0.85), (0.6, P * 1.25), (0.8, P * 0.8), (1, P * 0.95)],
                             [(0, 'm'), (0.1, 'o'), (1, 'o')], rng=rng, vibrato=(5, 0.04)), 'voice')
    S['momo_grumble'] = (voice(0.9, [(0, P * 0.55), (0.5, P * 0.5), (1, P * 0.45)], [(0, 'm'), (0.5, 'm'), (0.7, 'o'), (1, 'm')],
                               rng=rng, breath=0.2, vibrato=(11, 0.05)), 'voice')
    S['momo_hmph'] = (mix(noise(0.12, 800, 4000, rng, np.exp(-np.arange(int(SR * 0.12)) / (SR * 0.03))) * 0.4,
                          mo(0.22, P * 1.1, P * 0.85, rng=rng, nasal=0.35)), 'voice')
    S['momo_ugh'] = (seq([noise(0.25, 500, 3000, rng, np.sin(np.pi * np.linspace(0, 1, int(SR * 0.25)))) * 0.45,
                          voice(0.5, [(0, P * 1.05), (1, P * 0.62)], [(0, 'm'), (0.15, 'o'), (1, 'o')], rng=rng)], 0.0), 'voice')

    # ---- B. moods and task events
    S['momo_listen_on'] = (mix(bubble(0.08, 700, 1200) * 0.35, pad_to(voice(0.28, [(0, P), (1, P * 1.35)], [(0, 'm'), (0.3, 'm'), (0.5, 'o'), (1, 'o')], rng=rng), 0.03)), 'event')
    S['momo_listen_off'] = (seq([mo(0.12, P * 1.1, P * 1.05, rng=rng), mo(0.18, P * 1.3, P * 1.25, rng=rng)], 0.02), 'event')
    S['momo_think'] = (voice(1.0, [(0, P * 0.8), (0.5, P * 0.86), (1, P * 0.78)], [(0, 'm'), (1, 'm')],
                             amp_pts=[(0, 0), (0.15, 0.9), (0.85, 0.8), (1, 0)], rng=rng, vibrato=(4, 0.03)), 'voice')
    tune = [1.0, 1.12, 1.26, 1.12, 1.0, 0.89, 1.0]
    S['momo_hum'] = (seq([voice(0.26, [(0, P * 0.7 * k), (1, P * 0.7 * k)], [(0, 'm'), (1, 'm')], rng=rng, breath=0.12) * 0.9
                          for k in tune[: 5 + v]], 0.05), 'voice')
    S['momo_ask'] = (seq([mo(0.13, P, P * 1.02, rng=rng), mo(0.24, P * 1.05, P * 1.55, rng=rng)], 0.03), 'event')
    S['momo_done'] = (mix(seq([mo(0.11, P * 1.1, P * 1.15, rng=rng), mo(0.11, P * 1.3, P * 1.35, rng=rng),
                               mo(0.26, P * 1.6, P * 1.75, rng=rng)], 0.025),
                          pad_to(sparkle(0.6, rng) * 0.35, 0.3)), 'event')
    S['momo_error'] = (voice(0.75, [(0, P * 1.05), (1, P * 0.6)], [(0, 'm'), (0.15, 'o'), (1, 'o')],
                             rng=rng, breath=0.15, vibrato=(5.5, 0.03)), 'event')
    S['momo_guard'] = (seq([mo(0.14, P * 1.15, P * 1.1, rng=rng), mo(0.16, P * 0.95, P * 0.9, rng=rng)], 0.06), 'event')
    sniff_burst = lambda: noise(0.09, 1500, 6000, rng, np.sin(np.pi * np.linspace(0, 1, int(SR * 0.09))) ** 2) * 0.5
    S['momo_sniff'] = (seq([sniff_burst(), sniff_burst(),
                            voice(0.38, [(0, P * 1.1), (1, P * 0.8)], [(0, 'm'), (0.2, 'o'), (1, 'o')], rng=rng, vibrato=(7, 0.05))],
                           [0.07, 0.12]), 'voice')
    S['momo_phew'] = (seq([noise(0.45, 400, 4000, rng, np.sin(np.pi * np.linspace(0, 1, int(SR * 0.45)))) * 0.6,
                           mo(0.18, P * 0.95, P * 0.9, rng=rng) * 0.8], 0.0), 'voice')

    # ---- C. sleep and wake
    S['momo_yawn'] = (voice(1.3, [(0, P * 1.0), (0.3, P * 1.15), (1, P * 0.7)], [(0, 'm'), (0.12, 'o'), (0.35, 'a'), (0.85, 'a'), (1, 'm')],
                            amp_pts=[(0, 0), (0.2, 0.8), (0.6, 1), (1, 0)], rng=rng, breath=0.3), 'voice')
    sn = int(SR * 2.4)
    inhale = noise(1.2, 150, 900, rng, np.sin(np.pi * np.linspace(0, 1, int(SR * 1.2)))) * 0.5
    exhale = mix(noise(1.0, 900, 4000, rng, np.sin(np.pi * np.linspace(0, 1, int(SR * 1.0)))) * 0.25,
                 voice(1.0, [(0, P * 1.9), (1, P * 1.6)], [(0, 'u'), (1, 'u')], amp_pts=[(0, 0), (0.3, 0.25), (1, 0)], rng=rng, breath=0.5) * 0.4)
    S['momo_snore'] = (np.concatenate([inhale, np.zeros(int(SR * 0.1)), exhale])[:sn], 'voice')
    S['momo_mumble'] = (seq([voice(0.2 + 0.05 * (k % 2), [(0, P * (0.75 + 0.08 * k)), (1, P * 0.7)], [(0, 'm'), (0.4, 'u' if k % 2 else 'o'), (1, 'm')],
                                   rng=rng, breath=0.3) * 0.7 for k in range(4)], [0.12, 0.2, 0.1]), 'voice')
    S['momo_stretch'] = (mix(squish(0.5, 300, 1200, rng, wet=0.3) * 0.4,
                             seq([voice(0.7, [(0, P * 0.9), (0.7, P * 1.6), (1, P * 1.5)], [(0, 'm'), (0.2, 'o'), (0.7, 'a'), (1, 'a')], rng=rng),
                                  noise(0.3, 400, 3000, rng, np.linspace(1, 0, int(SR * 0.3))) * 0.3], 0.02)), 'voice')

    # ---- D. quirks
    S['momo_hiccup'] = (mix(squish(0.06, 1500, 700, rng, wet=0.5) * 0.5, mo(0.09, P * 1.6, P * 1.8, 'i', 0.1, rng)), 'voice')
    S['momo_sneeze'] = (seq([voice(0.35, [(0, P), (1, P * 1.35)], [(0, 'a'), (1, 'a')], amp_pts=[(0, 0), (0.6, 0.5), (1, 0.8)], rng=rng, breath=0.4),
                             mix(noise(0.22, 1200, 9000, rng, np.exp(-np.arange(int(SR * 0.22)) / (SR * 0.05))),
                                 mo(0.15, P * 1.5, P * 1.1, rng=rng) * 0.6)], 0.03), 'voice')
    S['momo_burp'] = (seq([voice(0.2, [(0, P * 0.3), (1, P * 0.26)], [(0, 'o'), (1, 'a')], rng=rng, breath=0.3, vibrato=(30, 0.06)),
                           seq([mo(0.08, P * 1.4, P * 1.5, 'i', 0.12, rng) for _ in range(2)], 0.03)], 0.12), 'voice')

    # ---- E. auto-reply
    S['momo_sent'] = (mix(whoosh(0.25, True, rng) * 0.35, pad_to(mo(0.2, P * 1.2, P * 1.35, rng=rng), 0.1)), 'event')
    S['momo_uhoh'] = (seq([mo(0.15, P * 1.15, P * 1.1, 'u', 0.1, rng), mo(0.22, P * 0.9, P * 0.78, rng=rng)], 0.03), 'event')
    S['momo_alarm'] = (seq([mo(0.17, P * 1.55, P * 1.65, 'a', 0.12, rng, breath=0.04) for _ in range(3)], 0.07), 'alarm')

    # ---- F. app clicks (body only)
    S['momo_tick'] = (squish(0.05, 1800 * j(), 900, rng, wet=0.3), 'ui')
    S['momo_toggle'] = (bubble(0.09, 600 * j(), 1300), 'ui')
    S['momo_sheet_open'] = (whoosh(0.32, True, rng) * 0.8, 'ui')
    S['momo_sheet_close'] = (whoosh(0.26, False, rng) * 0.8, 'ui')
    S['momo_ding'] = (bell(0.9, 1318.5 * j(0.02)), 'ui')
    # kept names used by older code
    S['momo_ting'] = (sparkle(0.55, rng), 'ui')
    S['momo_hiss'] = (S['momo_guard'][0], 'event')
    S['momo_error_old'] = None
    return {k: v for k, v in S.items() if v is not None}


LOUD = {'ui': -26.0, 'touch': -20.0, 'voice': -19.0, 'event': -18.0, 'alarm': -14.0}


def normalise(x, target_db):
    x = x - np.mean(x)
    rms = np.sqrt(np.mean(x ** 2)) + 1e-12
    y = x * (10 ** (target_db / 20) / rms)
    peak = np.max(np.abs(y))
    if peak > 0.95:
        y *= 0.95 / peak  # never clip
    return y


def main(out):
    os.makedirs(f'{out}/wav', exist_ok=True)
    os.makedirs(f'{out}/ogg', exist_ok=True)
    names = []
    for v in range(3):
        rng = np.random.default_rng(100 + v * 17)
        for name, (x, group) in build(rng, v).items():
            x = fade(normalise(np.asarray(x, dtype=float), LOUD[group]), 6)
            fname = name if v == 0 else f'{name}_{v + 1}'
            wav = f'{out}/wav/{fname}.wav'
            wavfile.write(wav, SR, (x * 32767).astype(np.int16))
            subprocess.run(['ffmpeg', '-y', '-loglevel', 'error', '-i', wav, '-c:a', 'libvorbis', '-q:a', '5',
                            f'{out}/ogg/{fname}.ogg'], check=True)
            names.append(fname)
    print(f'{len(names)} files')


if __name__ == '__main__':
    main(sys.argv[1] if len(sys.argv) > 1 else 'out')

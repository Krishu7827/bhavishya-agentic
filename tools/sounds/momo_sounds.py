"""Momo's sounds, made from scratch (no samples, no licences).

One palette: warm, rounded, a little bit of voice. Musical notes come from C major
pentatonic so every sound sits in the same key. Each sound is normalised to a loudness
for its group, so taps are quieter than the 'done' chime.

Run:  python3 momo_sounds.py  -> wav/*.wav (mockup) and ogg/*.ogg (Android res/raw)
"""
import os, subprocess
import numpy as np
from scipy import signal
from scipy.io import wavfile

SR = 44100
RNG = np.random.default_rng(7)


# ---------- building blocks ----------
def tl(dur):
    return np.arange(int(SR * dur)) / SR


def phase(freq):
    """Integrate an instantaneous frequency (array or number) into phase."""
    f = np.asarray(freq, dtype=float)
    return 2 * np.pi * np.cumsum(f) / SR


def env(n, a=0.005, decay=0.15, hold=0.0, release=0.02):
    """Fast attack, optional hold, exponential decay, short release to zero."""
    t = np.arange(n) / SR
    e = np.where(t < a, t / max(a, 1e-6), 1.0)
    after = np.clip(t - a - hold, 0, None)
    e = e * np.exp(-after / max(decay, 1e-6))
    r = int(SR * release)
    if r > 0 and r < n:
        e[-r:] *= np.linspace(1, 0, r)
    return e


def fade(x, ms=3):
    k = int(SR * ms / 1000)
    if k and len(x) > 2 * k:
        x[:k] *= np.linspace(0, 1, k)
        x[-k:] *= np.linspace(1, 0, k)
    return x


def harmonic_source(freq, n, bright=1.0, max_hz=7000):
    """Band-limited buzz (like vocal cords): sum of harmonics with gentle roll-off."""
    f = np.broadcast_to(np.asarray(freq, dtype=float), (n,))
    ph = phase(f)
    out = np.zeros(n)
    top = int(max_hz / max(f.min(), 50))
    for k in range(1, max(2, top)):
        mask = (k * f) < max_hz
        out += mask * np.sin(k * ph) / (k ** (1.6 / bright))
    return out / np.max(np.abs(out) + 1e-9)


VOWELS = {  # formant (Hz, gain) for a small, cute voice (shifted up from adult values)
    'i': [(390, 1.0), (2600, 0.45), (3400, 0.2)],
    'e': [(600, 1.0), (2100, 0.4), (2900, 0.2)],
    'a': [(850, 1.0), (1300, 0.6), (2800, 0.2)],
    'o': [(620, 1.0), (980, 0.55), (2700, 0.15)],
    'u': [(380, 1.0), (950, 0.35), (2500, 0.1)],
    'm': [(300, 1.0), (1300, 0.08), (2600, 0.04)],
}


def formant(x, vowel, q=6.0):
    y = np.zeros_like(x)
    for fc, g in VOWELS[vowel]:
        b, a = signal.iirpeak(fc / (SR / 2), q)
        y += g * signal.lfilter(b, a, x)
    return y


def syllable(f0, dur, vowel, f1=None, vib=0.0, vib_rate=6.0, bright=1.0, attack=0.012, decay=None, breath=0.04):
    """One sung syllable of Momo's voice."""
    n = int(SR * dur)
    t = np.arange(n) / SR
    f = np.linspace(f0, f1 if f1 else f0, n)
    if vib:
        f = f * (1 + vib * np.sin(2 * np.pi * vib_rate * t))
    src = harmonic_source(f, n, bright=bright)
    src += breath * RNG.standard_normal(n)
    v = formant(src, vowel)
    e = env(n, a=attack, decay=decay if decay else dur * 0.6, hold=dur * 0.25, release=min(0.03, dur * 0.3))
    return v * e


def noise(n, color='white'):
    w = RNG.standard_normal(n)
    if color == 'white':
        return w
    if color == 'pink':
        b = [0.049922035, -0.095993537, 0.050612699, -0.004408786]
        a = [1, -2.494956002, 2.017265875, -0.522189400]
        return signal.lfilter(b, a, w) * 8
    if color == 'brown':
        x = np.cumsum(w)
        x = signal.lfilter([1, -1], [1, -0.995], x)  # remove drift
        return x / (np.max(np.abs(x)) + 1e-9)
    raise ValueError(color)


def sweep_bandpass(x, f_from, f_to, q=1.2, blocks=64, mid=None):
    """Band-pass whose centre moves over time (block-wise, smooth enough for whooshes)."""
    n = len(x)
    out = np.zeros(n)
    edges = np.linspace(0, n, blocks + 1).astype(int)
    zi = None
    b0 = None
    for i in range(blocks):
        p = i / max(1, blocks - 1)
        if mid is not None:
            fc = f_from + (mid - f_from) * (p * 2) if p < 0.5 else mid + (f_to - mid) * ((p - 0.5) * 2)
        else:
            fc = f_from * (f_to / f_from) ** p
        bw = fc / q
        lo, hi = max(30, fc - bw / 2), min(SR / 2 - 100, fc + bw / 2)
        b, a = signal.butter(2, [lo / (SR / 2), hi / (SR / 2)], btype='band')
        seg = x[edges[i]:edges[i + 1]]
        if zi is None:
            zi = signal.lfilter_zi(b, a) * 0
        y, zi = signal.lfilter(b, a, seg, zi=zi)
        out[edges[i]:edges[i + 1]] = y
    return out


def lowpass(x, hz, order=2):
    b, a = signal.butter(order, hz / (SR / 2))
    return signal.lfilter(b, a, x)


def highpass(x, hz, order=2):
    b, a = signal.butter(order, hz / (SR / 2), btype='high')
    return signal.lfilter(b, a, x)


def fm_bell(freq, dur, ratio=3.5, index=3.0, index_decay=0.12, decay=0.35, attack=0.002):
    t = tl(dur)
    I = index * np.exp(-t / index_decay)
    y = np.sin(2 * np.pi * freq * t + I * np.sin(2 * np.pi * freq * ratio * t))
    return y * env(len(t), a=attack, decay=decay, release=0.05)


_IR = None


def reverb(x, wet=0.15, size=0.6):
    """Small warm room: exponentially decaying, low-passed noise impulse."""
    global _IR
    if _IR is None or len(_IR) != int(SR * size):
        n = int(SR * size)
        ir = RNG.standard_normal(n) * np.exp(-np.arange(n) / (SR * size / 5))
        ir = lowpass(ir, 4500)
        _IR = ir / np.sqrt(np.sum(ir ** 2))
    tail = signal.fftconvolve(np.concatenate([x, np.zeros(int(SR * size * 0.7))]), _IR)[: len(x) + int(SR * size * 0.7)]
    dry = np.concatenate([x, np.zeros(int(SR * size * 0.7))])
    return dry * (1 - wet) + tail * wet


def place(total, *parts):
    """Mix (start_seconds, signal) parts into one buffer."""
    end = max(int(SR * s) + len(p) for s, p in parts)
    out = np.zeros(max(end, int(SR * total)))
    for s, p in parts:
        i = int(SR * s)
        out[i:i + len(p)] += p
    return out


def trim_tail(x, thresh_db=-60):
    a = np.abs(x)
    th = np.max(a) * 10 ** (thresh_db / 20)
    idx = np.where(a > th)[0]
    return x[: idx[-1] + int(SR * 0.01)] if len(idx) else x


def loudness(x, rms_db, peak_db=-1.5):
    x = x - np.mean(x)
    rms = np.sqrt(np.mean(x ** 2)) + 1e-12
    y = x * (10 ** (rms_db / 20) / rms)
    peak = np.max(np.abs(y))
    lim = 10 ** (peak_db / 20)
    if peak > lim:
        y *= lim / peak
    return y


# ---------- notes (C major pentatonic) ----------
C5, D5, E5, G5, A5 = 523.25, 587.33, 659.25, 783.99, 880.0
C6, D6, E6, G6, A6, C7 = 1046.5, 1174.66, 1318.51, 1567.98, 1760.0, 2093.0
G3 = 196.0


# ---------- the sounds ----------
def s_pop():  # tap: a soft bubble
    t = tl(0.11)
    f = 520 + 520 * (1 - np.exp(-t / 0.018))
    y = np.sin(phase(f)) * env(len(t), a=0.002, decay=0.035, release=0.02)
    y += 0.25 * np.sin(2 * phase(f)) * env(len(t), a=0.002, decay=0.02, release=0.02)
    click = lowpass(noise(int(SR * 0.006)), 2500) * 0.3
    return reverb(place(0.11, (0, y), (0, click)), wet=0.1, size=0.3)


def s_giggle():  # tickle: hee-hee-hee-hee
    notes = [(E5, G5), (G5, A5), (E5, G5), (A5, C6)]
    parts = [(i * 0.095, 0.55 * syllable(a, 0.075, 'i', f1=b, bright=1.2, decay=0.05)) for i, (a, b) in enumerate(notes)]
    return reverb(place(0.45, *parts), wet=0.12, size=0.4)


def s_purr():  # petting: soft rumble, loops every ~0.9 s
    n = int(SR * 0.9)
    t = np.arange(n) / SR
    rumble = lowpass(noise(n, 'brown'), 220, 4)
    am = 0.55 + 0.45 * np.maximum(0, np.sin(2 * np.pi * 23 * t)) ** 1.5
    body = 0.35 * np.sin(2 * np.pi * 58 * t)
    y = (rumble * 2 + body) * am
    e = np.minimum(1, t / 0.12) * np.minimum(1, (t[-1] - t) / 0.15)
    return y * e


def s_coo():  # happy after petting: "mm-hmm!"
    a = syllable(C5, 0.16, 'm', f1=D5, bright=0.8, decay=0.12)
    b = syllable(E5, 0.22, 'o', f1=G5, vib=0.015, bright=1.0, decay=0.16)
    return reverb(place(0.45, (0, 0.8 * a), (0.15, b)), wet=0.15, size=0.5)


def s_hello():  # wake / wave: "ba-da!"
    p1 = lowpass(noise(int(SR * 0.012)), 1800) * 0.25
    a = syllable(C5, 0.1, 'a', f1=D5, decay=0.08)
    b = syllable(E5, 0.16, 'a', f1=G5, vib=0.01, decay=0.12)
    return reverb(place(0.35, (0, p1), (0.005, a), (0.11, p1), (0.115, b)), wet=0.14, size=0.45)


def s_whoosh():  # thrown
    n = int(SR * 0.42)
    x = noise(n, 'pink')
    y = sweep_bandpass(x, 350, 900, q=1.4, mid=2600)
    t = np.arange(n) / SR
    e = np.sin(np.pi * np.clip(t / 0.42, 0, 1)) ** 1.5
    return y * e


def s_bonk():  # bumps a wall: little wooden knock
    y = fm_bell(G3 * 2, 0.16, ratio=4.0, index=2.2, index_decay=0.015, decay=0.05)
    return reverb(y, wet=0.08, size=0.25)


def s_thud():  # lands: soft body thump + squish
    t = tl(0.24)
    f = 150 * np.exp(-t / 0.06) + 52
    body = np.sin(phase(f)) * env(len(t), a=0.002, decay=0.09, release=0.03)
    thump = lowpass(noise(int(SR * 0.07)), 400, 4) * env(int(SR * 0.07), a=0.001, decay=0.02)
    squish = sweep_bandpass(noise(int(SR * 0.09)), 700, 300, q=2) * env(int(SR * 0.09), a=0.004, decay=0.03)
    return place(0.26, (0, body), (0, 0.8 * thump), (0.02, 0.5 * squish))


def s_grumble():  # angry: "hmm-grr" with a puff at the end
    n = int(SR * 0.42)
    t = np.arange(n) / SR
    f = 230 - 50 * (t / t[-1])
    src = harmonic_source(f, n, bright=0.9) * (0.7 + 0.3 * np.sin(2 * np.pi * 32 * t))  # rough growl
    v = formant(src, 'u') * env(n, a=0.02, decay=0.25, hold=0.12, release=0.04)
    puff = lowpass(highpass(noise(int(SR * 0.08)), 700), 3200) * env(int(SR * 0.08), a=0.003, decay=0.03) * 0.12
    return reverb(place(0.55, (0, v), (0.36, puff)), wet=0.1, size=0.35)


def s_hmph():  # sulking: short "hmph"
    v = syllable(262, 0.17, 'm', f1=210, bright=0.8, decay=0.1)
    puff = lowpass(highpass(noise(int(SR * 0.07)), 800), 3200) * env(int(SR * 0.07), a=0.002, decay=0.025) * 0.12
    return place(0.3, (0, v), (0.14, puff))


def s_sniff():  # forgiving: two little sniffs
    def one():
        n = int(SR * 0.085)
        return sweep_bandpass(noise(n), 1800, 4200, q=1.5) * env(n, a=0.02, decay=0.03, release=0.01)
    return place(0.3, (0, one()), (0.13, one()))


def s_dizzy():  # spinning: wobbly "woo-oo-oo"
    v = syllable(G5, 0.75, 'u', f1=D5, vib=0.12, vib_rate=7.5, bright=1.0, decay=0.5)
    return reverb(v * 0.9, wet=0.18, size=0.5)


def s_hiss():  # steam starts: kettle-like, soft
    n = int(SR * 0.85)
    t = np.arange(n) / SR
    x = highpass(lowpass(noise(n, 'pink'), 6500), 2400, 3)
    wob = 0.85 + 0.15 * np.sin(2 * np.pi * 9 * t)
    e = np.minimum(1, t / 0.15) * np.exp(-np.clip(t - 0.45, 0, None) / 0.15)
    return x * wob * e


def s_phew():  # relief: breathy exhale with a tiny voice
    n = int(SR * 0.5)
    breath = sweep_bandpass(noise(n, 'pink'), 1400, 450, q=1.1) * env(n, a=0.03, decay=0.2, hold=0.05)
    v = syllable(392, 0.3, 'u', f1=330, bright=0.7, decay=0.18, breath=0.2) * 0.35
    return reverb(place(0.55, (0, breath), (0.03, v)), wet=0.12, size=0.4)


def s_ding():  # task done: warm two-note chime, C6 then G6
    a = fm_bell(C6, 1.0, ratio=3.5, index=2.4, index_decay=0.08, decay=0.32)
    b = fm_bell(G6, 1.1, ratio=3.5, index=2.0, index_decay=0.08, decay=0.36)
    pad = 0.15 * fm_bell(C5, 1.0, ratio=2.0, index=0.8, index_decay=0.2, decay=0.4)
    return reverb(place(1.3, (0, a), (0.09, 0.85 * b), (0, pad)), wet=0.22, size=0.8)


def s_ting():  # idea: three quick sparkles
    parts = [(i * 0.055, (0.9 - i * 0.15) * fm_bell(f, 0.45, ratio=2.0, index=1.2, index_decay=0.05, decay=0.12))
             for i, f in enumerate([E6, G6, C7])]
    return reverb(place(0.7, *parts), wet=0.25, size=0.7)


# name: (maker, target RMS dBFS). Taps are quietest, the chimes loudest.
SOUNDS = {
    'pop': (s_pop, -27), 'bonk': (s_bonk, -28), 'sniff': (s_sniff, -30),
    'giggle': (s_giggle, -24), 'coo': (s_coo, -24), 'hello': (s_hello, -24),
    'grumble': (s_grumble, -24), 'hmph': (s_hmph, -25), 'dizzy': (s_dizzy, -25),
    'purr': (s_purr, -30), 'hiss': (s_hiss, -32), 'whoosh': (s_whoosh, -27), 'phew': (s_phew, -28),
    'thud': (s_thud, -24), 'ding': (s_ding, -22), 'ting': (s_ting, -24),
}

if __name__ == '__main__':
    here = os.path.dirname(os.path.abspath(__file__))
    os.makedirs(os.path.join(here, 'wav'), exist_ok=True)
    os.makedirs(os.path.join(here, 'ogg'), exist_ok=True)
    for name, (make, rms) in SOUNDS.items():
        y = fade(trim_tail(make().astype(float)))
        y = loudness(y, rms)
        pcm = np.int16(np.clip(y, -1, 1) * 32767)
        wav = os.path.join(here, 'wav', f'momo_{name}.wav')
        wavfile.write(wav, SR, pcm)
        ogg = os.path.join(here, 'ogg', f'momo_{name}.ogg')
        subprocess.run(['ffmpeg', '-y', '-loglevel', 'error', '-i', wav, '-c:a', 'libvorbis', '-q:a', '5', ogg], check=True)
        print(f'{name:8} {len(y)/SR:5.2f}s  peak {20*np.log10(np.max(np.abs(y))+1e-9):6.1f} dBFS')

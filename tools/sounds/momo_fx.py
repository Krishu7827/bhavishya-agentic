"""Splash, bubbles and boing for Momo's glass drop (made in code, like momo_voice.py)."""
import numpy as np, subprocess, sys
from scipy.signal import butter, sosfilt
SR = 44100
rng = np.random.default_rng(7)

def bp(x, lo, hi, order=2):
    return sosfilt(butter(order, [lo, hi], btype='band', fs=SR, output='sos'), x)

def env(n, a, d):
    t = np.arange(n) / SR
    return np.minimum(1, t / a) * np.exp(-t / d)

def norm(x, peak=0.8):
    return x / (np.max(np.abs(x)) + 1e-9) * peak

def fade(x, ms=15):
    n = int(SR * ms / 1000); x[-n:] *= np.linspace(1, 0, n); return x

def splash(seed):
    r = np.random.default_rng(seed)
    n = int(SR * 0.65)
    noise = r.standard_normal(n)
    body = bp(noise, 350, 2600) * env(n, 0.004, 0.16)
    hiss = bp(noise, 2500, 7000) * env(n, 0.002, 0.06) * 0.35
    t = np.arange(n) / SR
    plop = np.sin(2 * np.pi * (180 + 260 * np.exp(-t * 22)) * t) * env(n, 0.002, 0.07) * 0.8
    drops = np.zeros(n)
    for _ in range(r.integers(4, 8)):
        st = int(SR * r.uniform(0.12, 0.5)); m = int(SR * 0.03)
        f = r.uniform(900, 1700); tt = np.arange(m) / SR
        seg = np.sin(2 * np.pi * (f + 900 * tt / 0.03) * tt) * np.exp(-tt / 0.012) * 0.3
        drops[st:st + m] += seg[:max(0, min(m, n - st))]
    return fade(norm(body + hiss + plop + drops, 0.85))

def bubbles(seed):
    r = np.random.default_rng(seed)
    n = int(SR * 0.7); out = np.zeros(n)
    for _ in range(r.integers(5, 9)):
        st = int(SR * r.uniform(0.0, 0.6)); m = int(SR * r.uniform(0.03, 0.06))
        f0 = r.uniform(500, 900); tt = np.arange(m) / SR
        seg = np.sin(2 * np.pi * (f0 * tt + 0.5 * (f0 * 1.8) * tt * tt / (m / SR))) * np.sin(np.pi * tt / (m / SR)) ** 2
        out[st:st + m] += seg[:max(0, min(m, n - st))] * r.uniform(0.4, 0.9)
    return fade(norm(out, 0.6))

def boing(seed):
    r = np.random.default_rng(seed)
    n = int(SR * 0.55); t = np.arange(n) / SR
    f = 160 + 520 * (1 - np.exp(-t * 9)) + 40 * np.sin(2 * np.pi * r.uniform(16, 22) * t) * np.exp(-t * 3)
    ph = 2 * np.pi * np.cumsum(f) / SR
    x = (np.sin(ph) + 0.35 * np.sin(2 * ph) + 0.12 * np.sin(3 * ph)) * env(n, 0.006, 0.22)
    return fade(norm(x, 0.75))

def write(name, x):
    pcm = (np.clip(x, -1, 1) * 32767).astype('<i2').tobytes()
    subprocess.run(['ffmpeg', '-v', 'error', '-y', '-f', 's16le', '-ar', str(SR), '-ac', '1', '-i', '-',
                    '-c:a', 'libvorbis', '-q:a', '4', f'{name}.ogg'], input=pcm, check=True)

for i, s in enumerate([11, 23, 37]):
    sfx = '' if i == 0 else f'_{i+1}'
    write(f'momo_splash{sfx}', splash(s)); write(f'momo_bubbles{sfx}', bubbles(s)); write(f'momo_boing{sfx}', boing(s))

#!/usr/bin/env python3
"""Step 2 (on the Mac, no installs needed): listen to each cut and press one key.
  y = "Hey Bhavishya" (poora, saaf)     n = kuch aur (gaana, baat, aadha phrase)
  x = samajh nahi aaya (skip)           r = dobara suno     b = pichla     q = save + band
usage: python3 real_label.py <wake_samples dir>      (resumes where you stopped; saves after every key)"""
import json, os, sys, wave, subprocess, tempfile, termios, tty

HERE = os.path.dirname(os.path.abspath(__file__)); OUT = os.path.join(HERE, "real")
src = sys.argv[1]
cands = json.load(open(os.path.join(OUT, "cands.json")))
lab_path = os.path.join(OUT, "labels.json")
labels = json.load(open(lab_path)) if os.path.exists(lab_path) else {}
key = lambda c: f"{c['file']}:{c['start']}"
# gaane wale pehle (sabse zaroori), phir baaki
order = sorted(range(len(cands)), key=lambda i: (not cands[i]["music"], cands[i]["file"], cands[i]["start"]))
paths = {}
for root, _, fs in os.walk(src):
    for f in fs:
        if f.endswith(".wav"): paths[f[:-4]] = os.path.join(root, f)
tmp = os.path.join(tempfile.gettempdir(), "bhv_cut.wav")

def cut(c):
    with wave.open(paths[c["file"]]) as w:
        sr = w.getframerate(); a = max(0, c["start"] - int(0.35 * sr)); b = min(w.getnframes(), c["end"] + int(0.35 * sr))
        w.setpos(a); data = w.readframes(b - a)
    with wave.open(tmp, "wb") as o:
        o.setnchannels(1); o.setsampwidth(2); o.setframerate(sr); o.writeframes(data)

_play = None
def play(c):
    """Start playback in the background, so a key press is taken at once (and stops the sound)."""
    global _play
    stop(); _play = subprocess.Popen(["afplay", "-v", louder(c), tmp])

def stop():
    global _play
    if _play and _play.poll() is None: _play.kill(); _play.wait()
    _play = None

def getch():
    return sys.stdin.read(1).lower()

def louder(c):  # AEC files are very quiet: play them louder so you can hear
    return "6" if c["rms"] < -35 else "2"

pos = next((k for k, i in enumerate(order) if key(cands[i]) not in labels), len(order))
fd = sys.stdin.fileno(); saved = termios.tcgetattr(fd)
tty.setcbreak(fd)          # keys go straight to us the whole time (none get lost while a clip plays)
try:
    while pos < len(order):
        c = cands[order[pos]]; cut(c)
        done = sum(1 for i in order if key(cands[i]) in labels)
        print(f"[{done}/{len(order)}] {'GAANA ' if c['music'] else 'shaant'} {c['file'][-15:]} {c['dur']}s "
              f"purana-model {c['old']:+.2f}  -> y / n / x / r / b / q : ", end="", flush=True)
        play(c)
        while True:
            k = getch()
            if not k: raise SystemExit("input band ho gaya")
            if k in "ynx":
                stop(); labels[key(c)] = k; json.dump(labels, open(lab_path, "w")); print(k); pos += 1; break
            if k == "r": play(c); continue
            if k == "b": stop(); print("<- pichla"); pos = max(0, pos - 1); break
            if k in ("q", "\x03"):
                stop(); print(f"\nSaved {len(labels)} labels -> {lab_path}"); sys.exit(0)
finally:
    stop(); termios.tcsetattr(fd, termios.TCSADRAIN, saved)
y = sum(v == "y" for v in labels.values()); n = sum(v == "n" for v in labels.values())
print(f"\nSab ho gaya: {len(labels)} labels (y={y}, n={n}) -> {lab_path}")

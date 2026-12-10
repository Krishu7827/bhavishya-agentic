"""Step 1: embeddings + old-model scores for every recording, then cut candidate "Hey Bhavishya" segments.
usage: python real_prep.py <wake_samples dir>        (output: real/ next to this script)"""
import sys, os, json, numpy as np
from real_common import *

src = sys.argv[1]; out = os.path.join(HERE, "real"); os.makedirs(os.path.join(out, "emb"), exist_ok=True)
old = head()
cands = []
for p in wav_files(src):
    name = os.path.basename(p)[:-4]; cache = os.path.join(out, "emb", name + ".npz")
    x = read_wav(p)
    if os.path.exists(cache):
        d = np.load(cache); E, ends, sc = d["E"], d["ends"], d["sc"]
    else:
        E, ends = embeddings(x); W, idx = windows(E)
        sc = np.full(len(E), -1, np.float32); sc[idx] = old(W)
        np.savez_compressed(cache, E=E, ends=ends, sc=sc)
    # --- speech bursts: 80 ms RMS vs this file's floor
    n = len(x) // HOP
    rms = 20 * np.log10(np.sqrt((x[:n * HOP].reshape(n, HOP) ** 2).mean(1)) + 1e-7)
    floor = np.percentile(rms, 20)
    act = rms > max(floor + 10, -62)
    segs, i = [], 0
    while i < n:
        if act[i]:
            j = i
            while j < n and (act[j] or (j + 3 < n and act[j + 1:j + 4].any())): j += 1   # bridge gaps ≤ 240 ms
            segs.append((i, j)); i = j
        else: i += 1
    music, test = kind(name)
    hop_end = ends  # sample index where each embedding window ends
    for a, b in segs:
        dur = (b - a) * HOP / SR
        if not (0.45 <= dur <= 2.6): continue
        s0, s1 = a * HOP, b * HOP
        m = (hop_end >= s1 - HOP) & (hop_end <= s1 + 6 * HOP)        # windows ending just after the burst
        peak = float(sc[m].max()) if m.any() else -1
        cands.append(dict(file=name, start=s0, end=s1, dur=round(dur, 2), old=round(peak, 3),
                          music=music == "music", test=test, rms=round(float(rms[a:b].max()), 1)))
    print(f"{name}: {len(x)/SR/60:.1f} min, floor {floor:.0f} dB, bursts {sum(1 for c in cands if c['file']==name)}, "
          f"old≥0.5 hops {(sc>=0.5).sum()}", flush=True)
json.dump(cands, open(os.path.join(out, "cands.json"), "w"), indent=0)
print("candidates", len(cands), "| old≥0.9:", sum(c["old"] >= 0.9 for c in cands),
      "| music:", sum(c["music"] for c in cands))

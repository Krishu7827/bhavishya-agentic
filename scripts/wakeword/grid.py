import numpy as np, onnxruntime as ort, sys, json
model = sys.argv[1]; sys.argv = sys.argv[:1]
import train as T, stream_tools as S
H = ort.InferenceSession(model)
rng = np.random.default_rng(2024)
adv = [T.trim(a) for a in T.load("test", "neg")]; sent = T.load("test", "sent"); pos = [T.trim(a) for a in T.load("test", "pos")]
speech = sent + adv
def fires(sc, thr, c, refractory=25):
    out, run, last = [], 0, -10**9
    for i, s in enumerate(sc):
        run = run + 1 if s >= thr else 0
        if run >= c and i - last > refractory: out.append(i); last = i; run = 0
    return np.array(out, int)
GRID = [(t, c) for t in (0.9, 0.95, 0.97, 0.975, 0.98) for c in (1, 2, 3, 4)]
rec = {}
for snr in [None, 20, 10, 5]:
    pieces, ends_at, cur = [], [], 0
    for p0 in pos * 2:
        p = T.speed(p0); p = p / (np.abs(p).max() + 1e-9) * 10 ** rng.uniform(-1.3, -0.1)
        pre = speech[rng.integers(len(speech))][-int(rng.uniform(0.3, 1.5) * 16000):] * rng.uniform(0, 0.8)
        seg = np.concatenate([pre, np.zeros(int(rng.uniform(0.1, 0.5) * 16000)), p, np.zeros(int(2.5 * 16000))]).astype(np.float32)
        if rng.random() < 0.4: seg = T.channel(seg)
        ends_at.append(cur + len(seg) - int(2.5 * 16000)); pieces.append(seg); cur += len(seg)
    x = np.concatenate(pieces)
    if snr is not None:
        nz = np.concatenate([T.noise(16000 * 30, speech) for _ in range(len(x) // (16000 * 30) + 1)])[:len(x)]
        x = x + nz * np.sqrt(((x ** 2).mean()) / ((nz ** 2).mean()) / 10 ** (snr / 10))
    E, wend = S.stream_embeddings(np.clip(x, -1, 1).astype(np.float32)); W, idx = S.windows(E); wend = wend[idx]
    sc = H.run(None, {"input": W})[0][:, 0]; del W, E
    k = "clean" if snr is None else f"{snr}dB"
    for (t, c) in GRID:
        f = fires(sc, t, c); fw = wend[f] if len(f) else np.array([])
        rec.setdefault(f"{t}/{c}", {})[k] = round(sum(((fw >= e - 4800) & (fw <= e + 19200)).any() for e in ends_at) / len(ends_at), 4)
fa = {f"{t}/{c}": 0 for (t, c) in GRID}; mins = 0
for sd in (31, 32, 33):
    r2 = np.random.default_rng(sd)
    x, _ = S.build_stream(speech, adv, 60, r2, snr=[None, 15, 8][sd % 3]); mins += len(x) / 16000 / 60
    E, _ = S.stream_embeddings(x); W, _ = S.windows(E); sc = H.run(None, {"input": W})[0][:, 0]; del W, E, x
    for (t, c) in GRID: fa[f"{t}/{c}"] += len(fires(sc, t, c))
out = {g: {"recall": rec[g], "false_wakes_per_hour": round(fa[g] / (mins / 60), 2)} for g in rec}
out["_fa_minutes"] = round(mins, 1)
json.dump(out, open("grid.json", "w"), indent=1)
for g in rec: print(g, rec[g], "FW/h", out[g]["false_wakes_per_hour"])

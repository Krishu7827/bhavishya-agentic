"""Held-out (TEST voices only) streaming evaluation, batch form of WakeWordEngine (verified identical).
Recall: phrase inside running audio at several SNRs; hit = fires within 1.2 s after the phrase ends.
False wakes: 60 min of held-out speech (Hindi/English sentences + look-alike phrases) and noise."""
import numpy as np, onnxruntime as ort, sys, json
sys.argv = sys.argv[:1]
import train as T, stream_tools as S
H = ort.InferenceSession("hey_bhavishya.onnx")
rng = np.random.default_rng(2024)
adv = [T.trim(a) for a in T.load("test", "neg")]; sent = T.load("test", "sent"); pos = [T.trim(a) for a in T.load("test", "pos")]
speech = sent + adv
THRS = [0.95, 0.97, 0.98, 0.985, 0.99, 0.995]

def fires(sc, thr, consecutive=2, refractory=25):
    out, run, last = [], 0, -10**9
    for i, s in enumerate(sc):
        run = run + 1 if s >= thr else 0
        if run >= consecutive and i - last > refractory: out.append(i); last = i; run = 0
    return np.array(out, int)

res = {"recall": {}, "false_wakes_per_hour": {}, "per_type_fw_at": {}}
for snr in [None, 20, 10, 5, 0]:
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
    sc = H.run(None, {"input": W})[0][:, 0]
    key = "clean" if snr is None else f"snr{snr}dB"; res["recall"][key] = {}
    for t in THRS:
        f = wend[fires(sc, t)] if len(fires(sc, t)) else np.array([])
        hit = sum(((f >= e - 0.3 * 16000) & (f <= e + 1.2 * 16000)).any() for e in ends_at)
        res["recall"][key][t] = round(hit / len(ends_at), 4)
    print("recall", key, res["recall"][key], flush=True)

import os
MIN = int(os.environ.get("FA_MIN", "60"))
x, labels = S.build_stream(speech, adv, MIN, rng, snr=15)
E, wend = S.stream_embeddings(x); W, idx = S.windows(E); wend = wend[idx]
sc = H.run(None, {"input": W})[0][:, 0]
hours = len(x) / 16000 / 3600
for t in THRS:
    f = fires(sc, t); res["false_wakes_per_hour"][t] = round(len(f) / hours, 2)
    types = {}
    for i in f:
        p = wend[i]; lab = [l for (a, b, l) in labels if a <= p <= b + 16000]
        k = lab[-1] if lab else "gap"; types[k] = types.get(k, 0) + 1
    res["per_type_fw_at"][t] = types
res["stream_minutes"] = round(hours * 60, 1)
print(json.dumps(res, indent=1)); json.dump(res, open("eval.json", "w"), indent=1)

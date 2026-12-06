"""Hard-negative mining + streaming-aligned positives (TRAIN voices only), then retrain.
Usage: python mine.py <round>"""
import numpy as np, onnxruntime as ort, sys, time, torch, torch.nn as nn, os
R = int(sys.argv[1]); sys.argv = sys.argv[:1]
import train as T, stream_tools as S
torch.set_num_threads(2)
rng = np.random.default_rng(100 + R)
t0 = time.time()
H = ort.InferenceSession("hey_bhavishya.onnx")
adv = [T.trim(a) for a in T.load("train", "neg")]; sent = T.load("train", "sent"); pos = [T.trim(a) for a in T.load("train", "pos")]
speech = sent + adv

SKIP = os.path.exists(f"mined_{R}.npz")
# ---- negatives from long streams
negs = []
for snr in ([] if SKIP else [None, 25, 15, 10, 5, 20, None, 15, 10, 30]):
    x, _ = S.build_stream(speech, adv, 20, rng, snr=snr)
    if rng.random() < 0.5: x = T.channel(x).astype(np.float32)
    E, _ = S.stream_embeddings(x); W, _ = S.windows(E)
    sc = H.run(None, {"input": W})[0][:, 0]
    keep = (sc > 0.02) | (rng.random(len(sc)) < 0.08)
    negs.append(W[keep]); print(f"neg stream snr={snr}: {len(W)} hops, hard {(sc>0.02).sum()}, >0.5 {(sc>0.5).sum()}", flush=True)
Nm = np.concatenate(negs) if negs else None

# ---- streaming positives: phrase inside running audio, windows at the hops right after it ends (chunked: RAM)
Pm = []
order = [] if SKIP else list(range(len(pos))) * 2
for c0 in range(0, len(order), 300):
    pieces, ends_at, cur = [], [], 0
    for i in order[c0:c0 + 300]:
        p = T.speed(pos[i]); p = p / (np.abs(p).max() + 1e-9) * 10 ** rng.uniform(-1.3, -0.1)
        pre = speech[rng.integers(len(speech))][-int(rng.uniform(0.3, 1.5) * 16000):] * rng.uniform(0, 0.8) if rng.random() < 0.5 \
            else T.noise(int(rng.uniform(0.4, 1.5) * 16000), speech) * rng.uniform(0, 0.05)
        g1 = np.zeros(int(rng.uniform(0.05, 0.5) * 16000)); post = np.zeros(int(0.6 * 16000))
        seg = np.concatenate([pre, g1, p, post]).astype(np.float32)
        ends_at.append(cur + len(pre) + len(g1) + len(p)); pieces.append(seg); cur += len(seg)
    x = np.concatenate(pieces)
    nz = np.concatenate([T.noise(16000 * 30, speech) for _ in range(len(x) // (16000 * 30) + 1)])[:len(x)].astype(np.float32)
    snr = np.repeat(rng.uniform(3, 30, len(x) // 16000 + 1), 16000)[:len(x)]
    x = np.clip(x + nz * np.sqrt(((x ** 2).mean()) / ((nz ** 2).mean()) / 10 ** (snr / 10)), -1, 1).astype(np.float32)
    E, wend = S.stream_embeddings(x); W, idx = S.windows(E); wend = wend[idx]
    sel = []
    for e in ends_at:
        j = np.searchsorted(wend, e)
        sel += [k for k in range(j, j + 5) if 0 <= k < len(W)]
    Pm.append(W[sel]); del W, E, x
Pm = np.concatenate(Pm) if Pm else None
print(f"stream positives {0 if Pm is None else len(Pm)}  negatives mined {0 if Nm is None else len(Nm)}  {time.time()-t0:.0f}s", flush=True)
if not SKIP: np.savez_compressed(f"mined_{R}.npz", Pm=Pm, Nm=Nm)

# ---- retrain on everything
d = np.load("feats.npz")
_r = np.random.default_rng(R)
def _cap(a, n): return a[_r.choice(len(a), min(n, len(a)), replace=False)]
Ps = [d["Xp"]] + [_cap(np.load(f"mined_{r}.npz")["Pm"], 10000) for r in range(1, R + 1)]
Ns = [d["Xn"]] + [np.load(f"mined_{r}.npz")["Nm"] for r in range(1, R + 1)]
Xp, Xn = np.concatenate(Ps), np.concatenate(Ns); Xp_, Xn_ = Ps, Ns
print("train set", Xp.shape, Xn.shape, flush=True)
X = torch.from_numpy(np.concatenate([Xp, Xn])); del Xp_, Xn_; y = torch.tensor(np.r_[np.ones(len(Xp)), np.zeros(len(Xn))], dtype=torch.float32)
w = torch.tensor(np.r_[np.full(len(Xp), len(Xn) / len(Xp) * 0.5), np.ones(len(Xn))], dtype=torch.float32)
torch.manual_seed(R)
m = T.Head(h=256); opt = torch.optim.AdamW(m.parameters(), 7e-4, weight_decay=2e-2)
EP = 18; sched = torch.optim.lr_scheduler.OneCycleLR(opt, 2e-3, total_steps=EP * ((len(X) + 511) // 512))
for ep in range(EP):
    m.train(); perm = torch.randperm(len(X))
    for i in range(0, len(X), 512):
        j = perm[i:i + 512]
        xb = (X[j] + 0.05 * torch.randn_like(X[j])) * (torch.rand(len(j), T.N_FRAMES, 1) > 0.08).float()
        p = m(xb).squeeze(1).clamp(1e-6, 1 - 1e-6)
        loss = (w[j] * nn.functional.binary_cross_entropy(p, y[j] * 0.97 + 0.015, reduction="none")).mean()
        opt.zero_grad(); loss.backward(); opt.step(); sched.step()
    print(f"ep{ep} loss {loss.item():.4f}", flush=True)
m.eval(); torch.save(m.state_dict(), f"head_r{R}.pt")
torch.onnx.export(m, torch.zeros(1, T.N_FRAMES, 96), "hey_bhavishya.onnx", input_names=["input"], output_names=["score"],
                  dynamic_axes={"input": {0: "b"}, "score": {0: "b"}}, opset_version=13, dynamo=False)
print("round", R, "done", f"{time.time()-t0:.0f}s")

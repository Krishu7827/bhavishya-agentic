"""Train + evaluate the "Hey Bhavishya" head on openWakeWord features (melspectrogram.onnx + embedding_model.onnx).
Streaming evaluation mirrors the Kotlin engine exactly (1280-sample hops, 1760-sample mel input, 76-frame windows).
"""
import glob, json, math, os, random, sys, time
import numpy as np
import onnxruntime as ort
from scipy.signal import fftconvolve, butter, sosfilt, resample_poly
import torch, torch.nn as nn

SR = 16000
N_FRAMES = 20                    # embeddings fed to the head (20 x 80 ms = 1.6 s)
CLIP = int(2.4 * SR)             # enough for 20 full embeddings
rng = np.random.default_rng(0)
random.seed(0); torch.manual_seed(0)
torch.set_num_threads(2)

so = ort.SessionOptions(); so.intra_op_num_threads = 2
MEL = ort.InferenceSession("m/melspectrogram.onnx", so)
EMB = ort.InferenceSession("m/embedding_model.onnx", so)

def load(split, label):
    out = []
    for f in sorted(glob.glob(f"data/{split}_{label}_*.npy")):
        out += list(np.load(f, allow_pickle=True))
    return [a.astype(np.float32) / 32767 for a in out]

def trim(a, thr=0.02):
    idx = np.where(np.abs(a) > thr * np.abs(a).max())[0]
    return a[max(0, idx[0] - 800): idx[-1] + 800] if len(idx) else a

# ---------------- noise (synthetic, licence-clean) ----------------
def colored(n, beta):
    f = np.fft.rfftfreq(n); f[0] = f[1]
    s = (rng.standard_normal(len(f)) + 1j * rng.standard_normal(len(f))) / f ** (beta / 2)
    x = np.fft.irfft(s, n); return x / (np.abs(x).max() + 1e-9)

def hum(n):
    t = np.arange(n) / SR; f0 = rng.choice([50, 60, 100])
    x = sum(rng.uniform(0.2, 1) / (k + 1) * np.sin(2 * np.pi * f0 * (k + 1) * t + rng.uniform(0, 6)) for k in range(6))
    return x / (np.abs(x).max() + 1e-9) + 0.05 * colored(n, 1)

def music(n):
    t = np.arange(n) / SR; x = np.zeros(n); pos = 0
    while pos < n:
        d = int(rng.uniform(0.15, 0.6) * SR); f = 110 * 2 ** (rng.integers(0, 36) / 12)
        seg = np.arange(min(d, n - pos)) / SR
        env = np.exp(-seg * rng.uniform(2, 8))
        x[pos:pos + len(seg)] += env * sum(np.sin(2 * np.pi * f * h * (seg + pos / SR)) / h for h in (1, 2, 3, 4))
        pos += int(d * rng.uniform(0.5, 1))
    return x / (np.abs(x).max() + 1e-9)

def babble(n, speech):
    x = np.zeros(n)
    for _ in range(rng.integers(3, 7)):
        s = speech[rng.integers(len(speech))]
        if len(s) < n: s = np.tile(s, n // len(s) + 1)
        st = rng.integers(0, len(s) - n + 1); x += s[st:st + n] * rng.uniform(0.3, 1)
    return x / (np.abs(x).max() + 1e-9)

def noise(n, speech):
    k = rng.choice(["white", "pink", "brown", "babble", "hum", "music", "tv"], p=[.1, .2, .1, .25, .1, .1, .15])
    if k == "white": return colored(n, 0)
    if k == "pink": return colored(n, 1)
    if k == "brown": return colored(n, 2)
    if k == "hum": return hum(n)
    if k == "music": return music(n)
    if k == "tv":
        s = speech[rng.integers(len(speech))]; s = np.tile(s, n // len(s) + 1)[:n]; return s / (np.abs(s).max() + 1e-9)
    return babble(n, speech)

def rir():
    rt60 = rng.uniform(0.15, 0.7); n = int(rt60 * SR)
    t = np.arange(n) / SR
    h = rng.standard_normal(n) * np.exp(-6.9 * t / rt60); h[0] = 1.0
    return h / np.sqrt((h ** 2).sum())

def channel(x):
    if rng.random() < 0.4: x = fftconvolve(x, rir())[:len(x)]
    if rng.random() < 0.5:
        lo, hi = rng.uniform(60, 250), rng.uniform(3400, 7600)
        x = sosfilt(butter(4, [lo, hi], btype="band", fs=SR, output="sos"), x)
    return x

def speed(a):
    if rng.random() < 0.6:
        f = rng.uniform(0.88, 1.12); up = 100; down = int(round(100 * f))
        a = resample_poly(a, up, down)
    return a

def place(phrase, speech, end_off=(0.0, 0.35), ctx_p=0.3):
    """Phrase ends end_off seconds before the clip end; noise/speech around it; random level."""
    x = np.zeros(CLIP)
    ph = phrase[-CLIP:]
    end = CLIP - int(rng.uniform(*end_off) * SR)
    st = max(0, end - len(ph)); x[st:st + len(ph[-(end - st):])] = ph[-(end - st):]
    if rng.random() < ctx_p and st > SR * 0.4:   # some other speech before the wake phrase
        s = speech[rng.integers(len(speech))]; gap = int(rng.uniform(0.15, 0.5) * SR)
        e2 = st - gap
        if e2 > 1600:
            seg = s[-e2:] if len(s) >= e2 else s
            x[e2 - len(seg):e2] += seg * rng.uniform(0.3, 1)
    x = channel(x)
    x = x / (np.abs(x).max() + 1e-9) * 10 ** rng.uniform(-1.6, -0.05)    # -32 .. -0.4 dBFS peak
    if rng.random() < 0.8:
        snr = rng.uniform(0, 25); nz = noise(CLIP, speech)
        ps = (x ** 2).mean() + 1e-12; pn = (nz ** 2).mean() + 1e-12
        x = x + nz * np.sqrt(ps / pn / 10 ** (snr / 10))
    x = x + rng.standard_normal(CLIP) * 10 ** rng.uniform(-4.5, -3)
    return np.clip(x, -1, 1).astype(np.float32)

def bg_only(speech):
    x = noise(CLIP, speech) * 10 ** rng.uniform(-2.5, -0.3)
    if rng.random() < 0.3: x = channel(x)
    return np.clip(x + rng.standard_normal(CLIP) * 1e-4, -1, 1).astype(np.float32)

# ---------------- features ----------------
def mel(x):     # x float [-1,1] -> (frames,32) transformed like openWakeWord
    return MEL.run(None, {"input": (x * 32767).astype(np.float32)[None]})[0][:, 0] / 10 + 2

def feats(clips, bs=64):
    """Last N_FRAMES embeddings per clip (windows aligned to the clip end, like streaming)."""
    out = np.zeros((len(clips), N_FRAMES, 96), np.float32)
    for i in range(0, len(clips), bs):
        b = np.stack([(c * 32767) for c in clips[i:i + bs]]).astype(np.float32)
        spec = MEL.run(None, {"input": b})[0][:, 0] / 10 + 2          # (B, T, 32)
        T = spec.shape[1]
        wins = np.stack([spec[:, T - 76 - 8 * k: T - 8 * k] for k in range(N_FRAMES - 1, -1, -1)], 1)  # B,N,76,32
        e = EMB.run(None, {"input_1": wins.reshape(-1, 76, 32, 1)})[0].reshape(len(b), N_FRAMES, 96)
        out[i:i + len(b)] = e
    return out

# ---------------- model ----------------
class Head(nn.Module):
    def __init__(s, n=N_FRAMES, h=256):
        super().__init__()
        s.net = nn.Sequential(nn.Flatten(), nn.Linear(n * 96, h), nn.LayerNorm(h), nn.ReLU(), nn.Dropout(0.3),
                              nn.Linear(h, h), nn.LayerNorm(h), nn.ReLU(), nn.Dropout(0.3),
                              nn.Linear(h, 64), nn.ReLU(), nn.Linear(64, 1))
    def forward(s, x): return torch.sigmoid(s.net(x))

def gen_feats(make, n, bs=256):
    out = np.zeros((n, N_FRAMES, 96), np.float32); buf = []; k = 0
    for i in range(n):
        buf.append(make(i))
        if len(buf) == bs or i == n - 1:
            out[k:k + len(buf)] = feats(buf); k += len(buf); buf = []
    return out

def build(split, mult):
    pos, adv, sent = [trim(a) for a in load(split, "pos")], [trim(a) for a in load(split, "neg")], load(split, "sent")
    speech = sent + adv
    print(split, "raw pos/adv/sent", len(pos), len(adv), len(sent), flush=True)
    P = gen_feats(lambda i: place(speed(pos[i % len(pos)]), speech), len(pos) * mult["pos"])
    def sent_clip(i):
        s = sent[i % len(sent)]
        s2 = speed(s); s2 = np.concatenate([s2, sent[rng.integers(len(sent))]]) if rng.random() < 0.5 else s2
        st = rng.integers(0, max(1, len(s2) - int(0.8 * SR)))
        return place(s2[st:st + CLIP], speech, end_off=(0.0, 0.6), ctx_p=0.0)
    N = np.concatenate([
        gen_feats(lambda i: place(speed(adv[i % len(adv)]), speech, end_off=(0.0, 1.2), ctx_p=0.4), len(adv) * mult["adv"]),
        gen_feats(sent_clip, len(sent) * mult["sent"]),
        gen_feats(lambda i: bg_only(speech), mult["bg"]),
    ])
    return P, N, speech

if __name__ == "__main__":
    t0 = time.time()
    Xp, Xn, sp_tr = build("train", dict(pos=5, adv=4, sent=6, bg=4000))
    print("train feats", Xp.shape, Xn.shape, f"{time.time()-t0:.0f}s", flush=True)
    Tp, Tn, sp_te = build("test", dict(pos=4, adv=3, sent=4, bg=600))
    print("test feats", Tp.shape, Tn.shape, f"{time.time()-t0:.0f}s", flush=True)
    np.savez_compressed("feats.npz", Xp=Xp, Xn=Xn, Tp=Tp, Tn=Tn)

    X = torch.tensor(np.concatenate([Xp, Xn])); y = torch.tensor(np.r_[np.ones(len(Xp)), np.zeros(len(Xn))], dtype=torch.float32)
    w = torch.tensor(np.r_[np.ones(len(Xp)), np.full(len(Xn), 1.5)], dtype=torch.float32)
    model = Head(); opt = torch.optim.AdamW(model.parameters(), 1e-3, weight_decay=1e-3)
    sched = torch.optim.lr_scheduler.CosineAnnealingLR(opt, 40)
    Tpt, Tnt = torch.tensor(Tp), torch.tensor(Tn)
    best = (-1, None)
    for ep in range(40):
        model.train(); perm = torch.randperm(len(X))
        for i in range(0, len(X), 256):
            j = perm[i:i + 256]; xb = X[j] + 0.02 * torch.randn_like(X[j])
            p = model(xb).squeeze(1).clamp(1e-6, 1 - 1e-6)
            loss = (w[j] * nn.functional.binary_cross_entropy(p, y[j], reduction="none")).mean()
            opt.zero_grad(); loss.backward(); opt.step()
        sched.step(); model.eval()
        with torch.no_grad():
            sp, sn = model(Tpt).squeeze(1).numpy(), model(Tnt).squeeze(1).numpy()
        rec = (sp >= 0.5).mean(); fpr = (sn >= 0.5).mean()
        score = rec - 5 * fpr
        if score > best[0]: best = (score, {k: v.clone() for k, v in model.state_dict().items()}, ep, rec, fpr)
        print(f"ep{ep} loss {loss.item():.4f} test recall@0.5 {rec:.4f} neg-clip FPR@0.5 {fpr:.4f}", flush=True)
    model.load_state_dict(best[1]); model.eval()
    print("best epoch", best[2], best[3], best[4])
    torch.onnx.export(model, torch.zeros(1, N_FRAMES, 96), "hey_bhavishya.onnx", input_names=["input"],
                      output_names=["score"], dynamic_axes={"input": {0: "b"}, "score": {0: "b"}}, opset_version=13)
    torch.save(model.state_dict(), "head.pt")
    print("exported", os.path.getsize("hey_bhavishya.onnx"), f"{time.time()-t0:.0f}s")

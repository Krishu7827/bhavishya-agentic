"""Step 3: fine-tune the wake head on your labelled phone recordings, compare old vs new, write the new model.
Needs numpy + onnxruntime only (no torch).
usage: python3 real_train.py <wake_samples dir> [--labels real/labels.json] [--out real] [--install]
  --install  copies the new model into app/src/main/assets/wakeword/ (old one is kept as real/hey_bhavishya_old.onnx)"""
import argparse, json, os, shutil, time
import numpy as np
from real_common import *
from real_mlp import NAMES, score, loss_grad, Adam
from onnxw import initializers, write_weights

ap = argparse.ArgumentParser(); ap.add_argument("src"); ap.add_argument("--labels", default=os.path.join(HERE, "real/labels.json"))
ap.add_argument("--out", default=os.path.join(HERE, "real")); ap.add_argument("--install", action="store_true")
ap.add_argument("--epochs", type=int, default=20); ap.add_argument("--aug", type=int, default=8)
ap.add_argument("--budget", type=float, default=0, help="stop after N seconds and resume on the next run (0 = no limit)")
a = ap.parse_args(); os.makedirs(a.out, exist_ok=True)
import hashlib, pickle
CACHE = os.path.join(a.out, "cache"); os.makedirs(CACHE, exist_ok=True)
def out_of_time():
    return a.budget and time.time() - t0 > a.budget
def pause():
    print("\n...time budget used up, progress saved. Same command dobara chalao, wahi se aage chalega."); raise SystemExit(3)
rng = np.random.default_rng(7); t0 = time.time()
OLD_PATH = os.path.join(ASSETS, "hey_bhavishya.onnx")
cands = json.load(open(os.path.join(HERE, "real/cands.json"))); labels = json.load(open(a.labels))
paths = {os.path.basename(p)[:-4]: p for p in wav_files(a.src)}
files = sorted(paths)
# ---------- split by file: every 4th file of each kind is held out (never trained on)
test = set()
for k in ("music", "quiet"):
    fs = [f for f in files if kind(f)[0] == k]; test |= set(fs[2::4])
ys = {f: [] for f in files}; ns = {f: [] for f in files}; xs = {f: [] for f in files}
for c in cands:
    l = labels.get(f"{c['file']}:{c['start']}")
    if c["file"] not in ys: continue
    (ys if l == "y" else ns if l == "n" else xs)[c["file"]].append((c["start"], c["end"]))
unl = sum(1 for c in cands if f"{c['file']}:{c['start']}" not in labels)
print(f"files {len(files)} (held-out {len(test)}), y {sum(map(len, ys.values()))}, n {sum(map(len, ns.values()))}, "
      f"skipped/unlabelled {sum(map(len, xs.values()))} (unlabelled {unl})", flush=True)

def load_emb(f):
    d = np.load(os.path.join(HERE, "real/emb", f + ".npz")); return d["E"], d["ends"]

def near(ends, segs, before, after):
    m = np.zeros(len(ends), bool)
    for s, e in segs: m |= (ends >= s - before) & (ends <= e + after)
    return m

# ---------- music / noise beds for mixing (no labelled phrase inside)
beds = []
for f in files:
    if f in test or kind(f)[0] != "music": continue
    x = read_wav(paths[f]); keep = np.ones(len(x), bool)
    for s, e in ys[f] + xs[f]: keep[max(0, s - 24000): e + 24000] = False
    x = x[keep]
    if len(x) > SR * 3 and np.sqrt((x ** 2).mean()) > 1e-4: beds.append(x)
def bed(n):
    k = rng.random()
    if beds and k < 0.6:
        b = beds[rng.integers(len(beds))]; st = rng.integers(0, len(b) - n) if len(b) > n else 0
        return np.resize(b[st:st + n], n)
    f = np.fft.rfftfreq(n); f[0] = f[1]; s = (rng.standard_normal(len(f)) + 1j * rng.standard_normal(len(f))) / f ** (rng.uniform(0, 2) / 2)
    return np.fft.irfft(s, n)
print(f"beds: {len(beds)} music pieces, {sum(map(len, beds))/SR/60:.1f} min", flush=True)

CL = int(2.64 * SR)   # exactly enough audio for 20 embeddings
def clip_window(x, end):
    """The head input the phone would see at the hop ending at `end` (audio before it only)."""
    seg = x[max(0, end - CL): end]; seg = np.concatenate([np.zeros(CL - len(seg), np.float32), seg])
    E, _ = embeddings(seg); return E[-N_FRAMES:] if len(E) >= N_FRAMES else None

def augment(x, s, e, label_pos):
    out = []
    for _ in range(a.aug):
        end = e + int(rng.integers(-2, 4)) * HOP
        seg = x[max(0, end - CL - SR // 4): end].astype(np.float64)
        if rng.random() < 0.6:                                    # speed 0.9 .. 1.1
            f = rng.uniform(0.9, 1.1); t = np.arange(0, len(seg) - 1, f); seg = np.interp(t, np.arange(len(seg)), seg)
        seg = seg[-CL:]; seg = np.concatenate([np.zeros(CL - len(seg)), seg])
        seg *= 10 ** rng.uniform(-1.0, 0.5)                        # quieter / louder voice
        if rng.random() < 0.8:
            nz = bed(CL); ps = (seg ** 2).mean() + 1e-12; pn = (nz ** 2).mean() + 1e-12
            seg = seg + nz * np.sqrt(ps / pn / 10 ** (rng.uniform(-3, 20) / 10))
        seg = np.clip(seg + rng.standard_normal(CL) * 10 ** rng.uniform(-5, -3.5), -1, 1).astype(np.float32)
        E, _ = embeddings(seg)
        if len(E) >= N_FRAMES: out.append(E[-N_FRAMES:])
    return out

# ---------- build train set
Xp, Xn, Wn = [], [], []
for f in files:
    if f in test: continue
    E, ends = load_emb(f); W, idx = windows(E); en = ends[idx]
    pos = np.zeros(len(en), bool)
    for s, e in ys[f]: pos |= (en >= e - 2 * HOP) & (en <= e + 3 * HOP)
    excl = near(en, ys[f], int(0.3 * SR), SR) | near(en, xs[f], int(0.3 * SR), SR)
    hard = near(en, ns[f], 0, int(0.5 * SR))
    Xp.append(W[pos]); negm = ~excl & ~pos
    Xn.append(W[negm]); Wn.append(np.where(hard[negm], 3.0, 1.0))
    h = hashlib.md5(json.dumps([f, ys[f], ns[f], a.aug, len(beds)]).encode()).hexdigest()[:12]
    cp = os.path.join(CACHE, f"aug_{f}_{h}.npz")
    if os.path.exists(cp):
        d = np.load(cp); ap_, an_ = d["p"], d["n"]
    else:
        if out_of_time(): pause()
        rng = np.random.default_rng(int(h, 16) % 2**32)
        x = read_wav(paths[f]); ap_, an_ = [], []
        for s, e in ys[f]: ap_ += augment(x, s, e, True)
        for s, e in ns[f]: an_ += augment(x, s, e, False)
        ap_ = np.array(ap_, np.float32).reshape(-1, N_FRAMES, 96); an_ = np.array(an_, np.float32).reshape(-1, N_FRAMES, 96)
        np.savez(cp, p=ap_, n=an_)
    Xp.append(ap_); Xn.append(an_); Wn.append(np.full(len(an_), 3.0))
    print(f"  {f}: pos {pos.sum()} neg {negm.sum()} ({time.time()-t0:.0f}s)", flush=True)
cp = os.path.join(CACHE, f"bg_{len(beds)}.npz")
if os.path.exists(cp): bg = np.load(cp)["n"]
else:
    rng = np.random.default_rng(11); bg = []
    for _ in range(400):                                           # pure music / noise, no voice
        seg = np.clip(bed(CL) * 10 ** rng.uniform(-2.5, -0.3), -1, 1).astype(np.float32)
        E, _ = embeddings(seg); bg.append(E[-N_FRAMES:])
    bg = np.array(bg, np.float32); np.savez(cp, n=bg)
Xn.append(bg); Wn.append(np.ones(len(bg)))
rng = np.random.default_rng(7)
Xp = np.concatenate(Xp).astype(np.float32); Xn = np.concatenate(Xn).astype(np.float32); Wn = np.concatenate(Wn)
print(f"train windows: pos {len(Xp)}  neg {len(Xn)}  ({time.time()-t0:.0f}s)", flush=True)
if len(Xp) < 30: raise SystemExit("Bahut kam 'y' labels hain — pehle real_label.py se label karo.")

# ---------- streaming evaluation exactly like WakeWordService (music: 0.95 x2, otherwise 0.975 x3)
def detections(sc, music):
    thr, need = (0.95, 2) if music else (0.975, 3); run = 0; cool = 0; out = []
    for i, v in enumerate(sc):
        if cool: cool -= 1; run = 0; continue
        run = run + 1 if v >= thr else 0
        if run >= need: out.append(i); run = 0; cool = 25
    return out

def evaluate(P, fs):
    r = {"music": [0, 0, 0, 0.0], "quiet": [0, 0, 0, 0.0]}    # hits, phrases, false wakes, minutes
    for f in fs:
        E, ends = load_emb(f); W, idx = windows(E); en = ends[idx]
        sc = score(P, W); k = kind(f)[0]; det = [en[i] for i in detections(sc, k == "music")]
        got = set(); fa = 0
        for d in det:
            hit = [j for j, (s, e) in enumerate(ys[f]) if s <= d <= e + int(1.2 * SR)]
            if hit: got.add(hit[0])
            elif not any(s - SR // 2 <= d <= e + int(1.2 * SR) for s, e in xs[f]): fa += 1
        r[k][0] += len(got); r[k][1] += len(ys[f]); r[k][2] += fa; r[k][3] += len(E) * HOP / SR / 60
    return r

def fmt(r):
    return "  ".join(f"{k}: wake {h}/{n} ({100*h/max(n,1):.0f}%), galat wake {fa} in {m:.1f} min"
                     for k, (h, n, fa, m) in r.items() if m > 0)

P0 = {k: v.astype(np.float64) for k, v in initializers(OLD_PATH).items()}
held = sorted(test); trainf = [f for f in files if f not in test]
r_old = evaluate(P0, held); print("OLD  held-out |", fmt(r_old), flush=True)

# ---------- fine-tune (start from the shipped head, stay close to it so other voices keep working)
P = {k: v.copy() for k, v in P0.items()}; opt = Adam(P, 6e-4, anchor=P0, l2sp=3e-3)
X = np.concatenate([Xp, Xn]); y = np.r_[np.ones(len(Xp)), np.zeros(len(Xn))]
w = np.r_[np.full(len(Xp), max(1.0, Wn.sum() / len(Xp) / 4)), Wn * 1.0]
best = None; ep0 = 0
ck = os.path.join(a.out, "ckpt.pkl"); sig = hashlib.md5(json.dumps([sorted(labels.items()), a.aug, a.epochs]).encode()).hexdigest()
if os.path.exists(ck):
    st = pickle.load(open(ck, "rb"))
    if st["sig"] == sig:
        P, opt, best, ep0 = st["P"], st["opt"], st["best"], st["ep"]; rng.bit_generator.state = st["rng"]
        print(f"resuming at epoch {ep0}", flush=True)
def goal(r):  # one missed phrase costs 1, one false wake costs 3
    return sum(h - 3 * fa for h, n, fa, m in r.values())
for ep in range(ep0, a.epochs):
    if out_of_time(): pause()
    opt.lr = 6e-4 * 0.5 * (1 + np.cos(np.pi * ep / a.epochs)); perm = rng.permutation(len(X)); tl = 0
    for i in range(0, len(X), 256):
        j = perm[i:i + 256]; xb = X[j] + 0.05 * rng.standard_normal(X[j].shape)
        xb = xb * (rng.random((len(j), N_FRAMES, 1)) > 0.08)
        l, g = loss_grad(P, xb, y[j] * 0.995 + 0.002, w[j], rng); opt.step(P, g); tl += l
    r = evaluate(P, held); rt = evaluate(P, trainf)
    print(f"ep{ep} loss {tl/(len(X)/256):.4f} | held-out {fmt(r)} | train {fmt(rt)}", flush=True)
    if best is None or goal(r) > goal(best[0]) or (goal(r) == goal(best[0]) and goal(rt) > best[2]):
        best = (r, {k: v.copy() for k, v in P.items()}, goal(rt), ep)
    pickle.dump(dict(sig=sig, P=P, opt=opt, best=best, ep=ep + 1, rng=rng.bit_generator.state), open(ck + ".tmp", "wb"))
    os.replace(ck + ".tmp", ck)
r_new, Pn = best[0], best[1]
print(f"\nBEST epoch {best[3]}\nOLD  held-out | {fmt(r_old)}\nNEW  held-out | {fmt(r_new)}")
newp = os.path.join(a.out, "hey_bhavishya_new.onnx")
write_weights(OLD_PATH, newp, {k: v.astype(np.float32) for k, v in Pn.items()})
chk = head(newp)(Xp[:64]); assert np.allclose(chk, score(Pn, Xp[:64]), atol=1e-4), "export check failed"
print("written", newp, os.path.getsize(newp), "bytes (same size/graph as old, only weights changed)")
better = goal(r_new) > goal(r_old)
if a.install:
    if not better: print("NOT installed: new model is not better on held-out data.")
    else:
        bk = os.path.join(a.out, "hey_bhavishya_old.onnx")
        if not os.path.exists(bk): shutil.copy(OLD_PATH, bk)
        shutil.copy(newp, OLD_PATH); print("INSTALLED ->", OLD_PATH, "(old kept at", bk + ")")
print(f"done in {time.time()-t0:.0f}s")

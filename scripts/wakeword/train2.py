"""Retrain the head from saved features (feats.npz) with stronger regularisation; pick the best of a few
seeds by recall at a strict per-clip false-positive budget; export ONNX (legacy exporter)."""
import numpy as np, torch, torch.nn as nn, sys, os
sys.argv = sys.argv[:1]
from train import Head, N_FRAMES

d = np.load("feats.npz"); Xp, Xn, Tp, Tn = d["Xp"], d["Xn"], d["Tp"], d["Tn"]
X = torch.tensor(np.concatenate([Xp, Xn])); y = torch.tensor(np.r_[np.ones(len(Xp)), np.zeros(len(Xn))], dtype=torch.float32)
w = torch.tensor(np.r_[np.ones(len(Xp)), np.full(len(Xn), 2.0)], dtype=torch.float32)
Tpt, Tnt = torch.tensor(Tp), torch.tensor(Tn)
torch.set_num_threads(2)

def evaluate(m):
    m.eval()
    with torch.no_grad():
        sp, sn = m(Tpt).squeeze(1).numpy(), m(Tnt).squeeze(1).numpy()
    thr = max(0.5, float(np.quantile(sn, 0.997)))         # ≤0.3 % of negative clips may pass
    return (sp >= thr).mean(), (sn >= thr).mean(), thr, (sp >= 0.5).mean(), (sn >= 0.5).mean()

best = None
for seed in range(3):
    torch.manual_seed(seed)
    m = Head(h=256); opt = torch.optim.AdamW(m.parameters(), 7e-4, weight_decay=2e-2)
    E = 30; sched = torch.optim.lr_scheduler.OneCycleLR(opt, 2e-3, total_steps=E * ((len(X) + 255) // 256))
    for ep in range(E):
        m.train(); perm = torch.randperm(len(X))
        for i in range(0, len(X), 256):
            j = perm[i:i + 256]
            xb = X[j] + 0.05 * torch.randn_like(X[j])                     # feature noise
            yb = y[j] * 0.97 + 0.015                                       # label smoothing
            if True:                                                        # random time-masking of embeddings
                mask = (torch.rand(len(j), N_FRAMES, 1) > 0.08).float(); xb = xb * mask
            p = m(xb).squeeze(1).clamp(1e-6, 1 - 1e-6)
            loss = (w[j] * nn.functional.binary_cross_entropy(p, yb, reduction="none")).mean()
            opt.zero_grad(); loss.backward(); opt.step(); sched.step()
        rec, fpr, thr, r5, f5 = evaluate(m)
        print(f"seed{seed} ep{ep} recall {rec:.4f} fpr {fpr:.4f} @thr {thr:.3f} | @0.5 recall {r5:.4f} fpr {f5:.4f}", flush=True)
        if ep >= 8 and (best is None or rec > best[0]):
            best = (rec, {k: v.clone() for k, v in m.state_dict().items()}, seed, ep, thr, r5, f5)
print("BEST", best[0], "seed", best[2], "ep", best[3], "thr", best[4], "@0.5", best[5], best[6])
m = Head(h=256); m.load_state_dict(best[1]); m.eval()
torch.save(best[1], "head.pt")
torch.onnx.export(m, torch.zeros(1, N_FRAMES, 96), "hey_bhavishya.onnx", input_names=["input"], output_names=["score"],
                  dynamic_axes={"input": {0: "b"}, "score": {0: "b"}}, opset_version=13, dynamo=False)
print("exported", os.path.getsize("hey_bhavishya.onnx"))

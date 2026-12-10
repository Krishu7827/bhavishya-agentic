"""The wake head (same layers as train.py Head) in plain numpy: forward, backward, Adam. No torch needed."""
import numpy as np
NAMES = ["net.1.weight", "net.1.bias", "net.2.weight", "net.2.bias", "net.5.weight", "net.5.bias",
         "net.6.weight", "net.6.bias", "net.9.weight", "net.9.bias", "net.11.weight", "net.11.bias"]

def _ln_f(h, g, b):
    mu = h.mean(1, keepdims=True); var = h.var(1, keepdims=True); sd = np.sqrt(var + 1e-5)
    xh = (h - mu) / sd; return xh * g + b, (xh, sd)

def _ln_b(dy, g, cache):
    xh, sd = cache; dxh = dy * g
    dh = (dxh - dxh.mean(1, keepdims=True) - xh * (dxh * xh).mean(1, keepdims=True)) / sd
    return dh, (dy * xh).sum(0), dy.sum(0)

def logits(P, X, train=False, rng=None, drop=0.3):
    x = X.reshape(len(X), -1); c = {"x": x}
    z1 = x @ P["net.1.weight"].T + P["net.1.bias"]; l1, c["ln1"] = _ln_f(z1, P["net.2.weight"], P["net.2.bias"])
    r1 = np.maximum(l1, 0); m1 = (rng.random(r1.shape) > drop) / (1 - drop) if train else 1.0; a1 = r1 * m1
    z2 = a1 @ P["net.5.weight"].T + P["net.5.bias"]; l2, c["ln2"] = _ln_f(z2, P["net.6.weight"], P["net.6.bias"])
    r2 = np.maximum(l2, 0); m2 = (rng.random(r2.shape) > drop) / (1 - drop) if train else 1.0; a2 = r2 * m2
    z3 = a2 @ P["net.9.weight"].T + P["net.9.bias"]; a3 = np.maximum(z3, 0)
    z4 = a3 @ P["net.11.weight"].T + P["net.11.bias"]
    c.update(l1=l1, m1=m1, a1=a1, l2=l2, m2=m2, a2=a2, z3=z3, a3=a3)
    return z4[:, 0], c

def score(P, X, bs=4096):
    return np.concatenate([1 / (1 + np.exp(-logits(P, X[i:i + bs])[0])) for i in range(0, len(X), bs)]) if len(X) else np.zeros(0)

def loss_grad(P, X, y, w, rng, drop=0.3):
    z, c = logits(P, X, True, rng, drop)
    p = 1 / (1 + np.exp(-z)); W = w / w.sum()
    loss = float((W * (np.logaddexp(0, z) - y * z)).sum())
    g = {}; dz = (W * (p - y))[:, None]
    g["net.11.weight"] = dz.T @ c["a3"]; g["net.11.bias"] = dz.sum(0)
    d3 = (dz @ P["net.11.weight"]) * (c["z3"] > 0)
    g["net.9.weight"] = d3.T @ c["a2"]; g["net.9.bias"] = d3.sum(0)
    d2 = (d3 @ P["net.9.weight"]) * c["m2"] * (c["l2"] > 0)
    d2, g["net.6.weight"], g["net.6.bias"] = _ln_b(d2, P["net.6.weight"], c["ln2"])
    g["net.5.weight"] = d2.T @ c["a1"]; g["net.5.bias"] = d2.sum(0)
    d1 = (d2 @ P["net.5.weight"]) * c["m1"] * (c["l1"] > 0)
    d1, g["net.2.weight"], g["net.2.bias"] = _ln_b(d1, P["net.2.weight"], c["ln1"])
    g["net.1.weight"] = d1.T @ c["x"]; g["net.1.bias"] = d1.sum(0)
    return loss, g

class Adam:
    def __init__(s, P, lr, anchor=None, l2sp=0.0):
        s.m = {k: np.zeros_like(v) for k, v in P.items()}; s.v = {k: np.zeros_like(v) for k, v in P.items()}
        s.t = 0; s.lr = lr; s.anchor = anchor; s.l2sp = l2sp
    def step(s, P, g):
        s.t += 1
        for k in P:
            gk = g[k] + (s.l2sp * (P[k] - s.anchor[k]) if s.anchor is not None else 0)   # stay near the old head
            s.m[k] = 0.9 * s.m[k] + 0.1 * gk; s.v[k] = 0.999 * s.v[k] + 0.001 * gk * gk
            mh = s.m[k] / (1 - 0.9 ** s.t); vh = s.v[k] / (1 - 0.999 ** s.t)
            P[k] -= s.lr * mh / (np.sqrt(vh) + 1e-8)

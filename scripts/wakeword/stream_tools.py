"""Fast, streaming-equivalent scoring of long audio (batch mel + batch embeddings, verified == hop loop)."""
import numpy as np, sys
sys.argv = sys.argv[:1]
import train as T

def stream_embeddings(x, chunk_s=60):
    """All embeddings (one per 80 ms hop, aligned like WakeWordEngine) for long audio x in [-1,1]."""
    pcm = (np.clip(x, -1, 1) * 32767).astype(np.float32)
    # mel over the whole signal: frames start every 160 samples (same framing as the 1760-sample chunks)
    mels = []
    step = chunk_s * 16000
    for st in range(0, len(pcm), step):
        seg = pcm[st: st + step + 352]                       # 352 = 512-160 overlap so frames continue exactly
        if len(seg) < 512: break
        m = T.MEL.run(None, {"input": seg[None]})[0][:, 0][0] / 10 + 2
        n_full = step // 160 if st + step < len(pcm) else len(m)
        mels.append(m[:n_full])
    mel = np.concatenate(mels)
    # embedding windows end at frame 8k+4 (streaming alignment) -> take every 8th window
    ends = np.arange(85, len(mel) + 1, 8)          # = streaming (first full 76-frame window ends at frame 85)
    E = []
    for i in range(0, len(ends), 512):
        w = np.stack([mel[e - 76:e] for e in ends[i:i + 512]])[..., None].astype(np.float32)
        E.append(T.EMB.run(None, {"input_1": w})[0].reshape(-1, 96))
    return np.concatenate(E), ends * 160          # embeddings, sample index of each window end

def windows(E):
    idx = np.arange(T.N_FRAMES - 1, len(E))
    return np.stack([E[i - T.N_FRAMES + 1:i + 1] for i in idx]).astype(np.float32), idx

def build_stream(speech, adv, minutes, rng, snr=15, with_labels=True):
    secs, pieces, labels = 0, [], []
    while secs < minutes * 60:
        r = rng.random()
        if r < 0.55: s, lab = T.speed(speech[rng.integers(len(speech))]), "sent"
        elif r < 0.78: s, lab = T.speed(adv[rng.integers(len(adv))]), "adv"
        else: s, lab = T.noise(int(rng.uniform(1, 4) * 16000), speech) * 0.3, "noise"
        s = s / (np.abs(s).max() + 1e-9) * 10 ** rng.uniform(-1.5, -0.1)
        gap = np.zeros(int(rng.uniform(0.05, 0.8) * 16000))
        start = sum(len(p) for p in pieces)
        pieces += [s.astype(np.float32), gap.astype(np.float32)]; labels.append((start, start + len(s), lab))
        secs += (len(s) + len(gap)) / 16000
    x = np.concatenate(pieces)
    if snr is not None:
        nz = np.concatenate([T.noise(16000 * 30, speech) for _ in range(int(len(x) / 16000 / 30) + 1)])[:len(x)]
        x = x + nz * np.sqrt(((x ** 2).mean() + 1e-12) / ((nz ** 2).mean() + 1e-12) / 10 ** (snr / 10))
    return np.clip(x + rng.standard_normal(len(x)) * 1e-4, -1, 1).astype(np.float32), labels

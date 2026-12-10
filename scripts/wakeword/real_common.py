"""Shared bits for training the wake head on real phone recordings (WakeSampleRecorder output).
Needs only numpy + onnxruntime. Feature path == WakeWordEngine (80 ms hops, 76-frame mel windows, 20 embeddings)."""
import json, os, wave, glob
import numpy as np
import onnxruntime as ort

HERE = os.path.dirname(os.path.abspath(__file__))
ASSETS = os.path.normpath(os.path.join(HERE, "../../app/src/main/assets/wakeword"))
SR, HOP, N_FRAMES = 16000, 1280, 20
_so = ort.SessionOptions(); _so.intra_op_num_threads = 4; _so.log_severity_level = 3
MEL = ort.InferenceSession(os.path.join(ASSETS, "melspectrogram.onnx"), _so)
EMB = ort.InferenceSession(os.path.join(ASSETS, "embedding_model.onnx"), _so)

def read_wav(p):
    with wave.open(p) as w:
        assert w.getframerate() == SR and w.getnchannels() == 1 and w.getsampwidth() == 2, p
        return np.frombuffer(w.readframes(w.getnframes()), "<i2").astype(np.float32) / 32767

def write_wav(p, x):
    with wave.open(p, "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR)
        w.writeframes((np.clip(x, -1, 1) * 32767).astype("<i2").tobytes())

def read_meta(wav):
    j = wav[:-4] + ".jsonl"; rows = []
    if os.path.exists(j):
        for line in open(j):
            line = line.strip()
            if line:
                try: rows.append(json.loads(line))
                except ValueError: pass
    return rows

def embeddings(x, chunk_s=60):
    """One 96-d embedding per 80 ms hop; returns (E, end_sample_of_each_embedding_window)."""
    pcm = (np.clip(x, -1, 1) * 32767).astype(np.float32)
    mels, step = [], chunk_s * SR
    for st in range(0, len(pcm), step):
        seg = pcm[st: st + step + 352]
        if len(seg) < 512: break
        m = MEL.run(None, {"input": seg[None]})[0][:, 0][0] / 10 + 2
        n_full = step // 160 if st + step < len(pcm) else len(m)
        mels.append(m[:n_full])
    if not mels: return np.zeros((0, 96), np.float32), np.zeros(0, int)
    mel = np.concatenate(mels)
    ends = np.arange(85, len(mel) + 1, 8)
    E = []
    for i in range(0, len(ends), 512):
        w = np.stack([mel[e - 76:e] for e in ends[i:i + 512]])[..., None].astype(np.float32)
        E.append(EMB.run(None, {"input_1": w})[0].reshape(-1, 96))
    return (np.concatenate(E) if E else np.zeros((0, 96), np.float32)), ends * 160

def windows(E):
    """Head inputs for every hop that has 20 embeddings; idx[k] = embedding index the window ends on."""
    idx = np.arange(N_FRAMES - 1, len(E))
    if len(idx) == 0: return np.zeros((0, N_FRAMES, 96), np.float32), idx
    return np.stack([E[i - N_FRAMES + 1:i + 1] for i in idx]).astype(np.float32), idx

def head(path=None):
    s = ort.InferenceSession(path or os.path.join(ASSETS, "hey_bhavishya.onnx"), _so)
    return lambda W: s.run(None, {"input": W})[0][:, 0] if len(W) else np.zeros(0, np.float32)

def wav_files(src):
    return sorted(glob.glob(os.path.join(src, "**", "wake_*.wav"), recursive=True))

def kind(name):
    """music / quiet, and which mic mode the file was recorded in."""
    test = name.split("_test-")[1].split(".")[0] if "_test-" in name else None
    return ("music" if "_music" in name else "quiet"), test

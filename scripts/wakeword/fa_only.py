import numpy as np, onnxruntime as ort, sys, json
seed = int(sys.argv[1]); model = sys.argv[2]; sys.argv = sys.argv[:1]
import train as T, stream_tools as S
H = ort.InferenceSession(model)
rng = np.random.default_rng(seed)
adv = [T.trim(a) for a in T.load("test", "neg")]; sent = T.load("test", "sent"); speech = sent + adv
def fires(sc, thr, consecutive=2, refractory=25):
    out, run, last = [], 0, -10**9
    for i, s in enumerate(sc):
        run = run + 1 if s >= thr else 0
        if run >= consecutive and i - last > refractory: out.append(i); last = i; run = 0
    return out
x, labels = S.build_stream(speech, adv, 60, rng, snr=[None, 15, 8][seed % 3])
E, _ = S.stream_embeddings(x); W, _ = S.windows(E)
sc = H.run(None, {"input": W})[0][:, 0]
print(json.dumps({"seed": seed, "minutes": round(len(x)/16000/60,1), "fw": {t: len(fires(sc, t)) for t in [0.9, 0.95, 0.97, 0.98, 0.99]}}))

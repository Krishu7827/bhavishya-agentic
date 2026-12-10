
## Retrain on real phone recordings (music + AEC) — no torch needed

Recordings come from Settings → Voice → "Wake word samples record karo" (debug build), pulled with
`tools/qa/test_session.sh` into `.claude-work/wake_samples/files/wake_samples`.

```bash
cd scripts/wakeword
python3 -m pip install --user numpy onnxruntime                 # only once
S=../../.claude-work/wake_samples/files/wake_samples
python3 real_prep.py  $S      # embeddings + cut every speech burst -> real/cands.json (cached in real/emb)
python3 real_label.py $S      # listen + press y / n / x  (r replay, b back, q quit; resumes)
python3 real_train.py $S      # fine-tune, old vs new on held-out files -> real/hey_bhavishya_new.onnx
python3 real_train.py $S --install   # same, and copies it into app assets only if it beats the old one
```

- Features are bit-identical to the phone (checked: recomputed scores == logged scores, hop offset 10).
- Fine-tunes the shipped head (stays close to it, so other voices keep working); every 4th file is held out.
- The new .onnx is the old file with only the weight bytes swapped (same graph, input `input`, output `score`).

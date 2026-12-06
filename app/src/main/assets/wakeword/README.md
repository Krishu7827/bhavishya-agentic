# "Hey Bhavishya" wake word — on-device, offline, free

Files (≈4.7 MB total, loaded by `wakeword/WakeWordEngine.kt` with the app's existing onnxruntime):

| File | Size | What | Licence |
|---|---|---|---|
| `melspectrogram.onnx` | 1.1 MB | audio → mel frames (openWakeWord v0.5.1) | Apache-2.0 |
| `embedding_model.onnx` | 1.3 MB | Google speech_embedding (openWakeWord v0.5.1) | Apache-2.0 |
| `hey_bhavishya.onnx` | 2.3 MB | our classifier, 20 × 96 embeddings (1.6 s) → score | ours |

SHA-256: hey_bhavishya `788240866992…cd67`, melspectrogram `ba2b0e0f8b7b…176f`, embedding `70d164290c1d…5c1f`.

## How it was trained (2026-12-05)
- Positives: 2,400 synthetic "Hey Bhavishya" clips from Kokoro-82M (Apache-2.0): the 4 Hindi voices, 22 English
  voices and ~35 % random voice blends (new timbres), 15 Hindi/Indian-English pronunciations
  (`heː bʰəʋɪʂjə`, `heɪ bəʋɪʃjə`, `heɪ bʰəʋɪʃjaː`, …) and Devanagari/English text, speed 0.78–1.25×.
- Negatives: 1,300 look-alikes ("bhavishya" alone, "bhavishya mein", "mera bhavishya", "hey bhai", "hey Vishal",
  "Bhavesh", "Abhishek", "hey Google", …) + 700 everyday Hindi/English sentences + synthetic noise.
- Augmentation: speed ±12 %, room reverb, phone band-limit, level −32…0 dBFS, noise 0–25 dB SNR
  (white/pink/brown, babble, TV speech, hum, music), speech before the phrase.
- 4 rounds of hard-negative mining on long continuous streams (training voices only) + streaming-aligned positives.

## Measured results (held-out voices never used in training; streaming exactly like the app)
720 wake phrases per condition; false wakes on 3 h of held-out speech + noise that is deliberately dense with
look-alikes (≈23 % look-alike phrases, many sentences containing "bhavishya").

| Preset (app slider) | Rule | Recall clean | 20 dB | 10 dB | 5 dB | False wakes / hour |
|---|---|---|---|---|---|---|
| Strict | score ≥ 0.98, 4 hops | 94.2 % | 92.9 % | 83.2 % | 72.8 % | 0.33 |
| **Balanced (default)** | score ≥ 0.975, 3 hops | **96.1 %** | **95.1 %** | **87.4 %** | 78.3 % | **1.33** |
| Sensitive | score ≥ 0.95, 2 hops | 97.9 % | 97.4 % | 91.8 % | 83.5 % | 7.67 |

## Limits (honest)
- All training and test speech is synthetic (TTS). Real voices, real phone mics and real rooms will differ;
  measure on devices with real speakers before release. Collecting ~50 real "Hey Bhavishya" recordings
  (men, women, kids, elders) and re-training the 2.3 MB head is the single biggest accuracy gain left.
- False-wake numbers come from a look-alike-heavy synthetic stream, not from days of real household audio.
- Battery/CPU were not measured on a phone in this session.

Reproduce: `scripts/wakeword/` (gen.py → train.py → mine.py 1..4 → grid.py).

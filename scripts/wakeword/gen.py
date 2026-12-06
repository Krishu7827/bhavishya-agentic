"""Synthetic data for the "Hey Bhavishya" wake word (Kokoro-82M, Apache-2.0, all on CPU).
Writes 16 kHz int16 clips into data/<split>_<label>/<worker>.npz  (list of arrays + meta).
"""
import os, sys, random, json, numpy as np
from scipy.signal import resample_poly

os.environ.setdefault("OMP_NUM_THREADS", "1")
import onnxruntime as ort
from kokoro_onnx import Kokoro

W, NW = int(sys.argv[1]), int(sys.argv[2])
rng = random.Random(1000 + W)

V = dict(np.load("voices.npz"))
names = sorted(V)
HINDI = ["hf_alpha", "hf_beta", "hm_omega", "hm_psi"]
TEST_VOICES = {"hf_beta", "hm_psi", "am_onyx", "bf_emma", "af_sky", "im_nicola"}

def mix(rnd, pool_a, pool_b):
    a, b = rnd.choice(pool_a), rnd.choice(pool_b)
    w = rnd.uniform(0.35, 0.8)
    return f"{a}*{w:.2f}+{b}", w * V[a] + (1 - w) * V[b]

POS_PH = [
    "hˈeː bʰəʋˈɪʂjə", "hˈeː bʰəʋˈɪʃjə", "hˈeɪ bʰəʋˈɪʃjə", "hˈeɪ bəʋˈɪʃjə", "hˈeː bʰəvˈɪʃjə",
    "hˈe bʰəʋˈɪʃjaː", "hˈeɪ bʰəʋˈɪʃjaː", "hˈɛ bʰəʋˈɪʃjə", "hˈeɪ bʰʌvˈɪʃjə", "hˈeː bʰəʋˈɪʃə",
    "hˈeɪ bəvˈɪʃɪə", "hˈeː, bʰəʋˈɪʂjə", "hˈeɪ bʰəʋɪʃjˈə", "hˈeɪ, bəvˈɪʃjə", "hˈæː bʰəʋˈɪʃjə",
]
POS_TXT = [("हे भविष्य", "hi"), ("हे भविष्य!", "hi"), ("हे, भविष्य।", "hi"), ("हेय भविष्य", "hi"),
           ("Hey Bhavishya", "en-us"), ("Hey Bhavishya!", "en-gb"), ("Hey, Bhavishya.", "en-us")]

NEG_HI = ["भविष्य", "भविष्य में", "मेरा भविष्य", "हमारा भविष्य", "भविष्य की बात करो", "भविष्यवाणी", "हे भगवान",
          "हे भाई", "हे राम", "अरे भैया", "हे विशाल", "अभिषेक", "भावेश", "हे भावना", "हे वैष्णवी", "विश्वास करो",
          "हे दिव्या", "हे भव्या", "सविता जी", "हे अविनाश", "हे मनीषा", "अभी सो जा", "बहुत बढ़िया", "हे सखी",
          "भविष्य उज्ज्वल है", "आने वाला कल", "हे", "हेलो", "हां भाई", "बस हो गया", "हे भैया सुनो", "अरे विशु",
          "भविष्य के बारे में सोचो", "भाई क्या कर रहा है", "हे प्रभु", "भावी पीढ़ी", "हे भवानी", "विषय क्या है"]
NEG_EN = ["hey", "hey there", "hey google", "okay google", "hey siri", "alexa", "hey vishal", "hey bhavya",
          "hey bhavesh", "hey abhishek", "heavy shower", "have a wish", "hey avinash", "the visa", "obviously",
          "hey bhai", "hey buddy", "a bright future", "Bhavishya", "hey Krishna", "hey Ishita", "hey Vishnu",
          "hey Bhavna", "hey Vaishnavi", "hey Bharat", "hey Lavisha", "a wish", "every wish", "hey Rishabh"]
NEG_PH = ["bʰəʋˈɪʂjə", "bʰəʋˈɪʃjə", "hˈeː bʰˈaːʋeːʃ", "hˈeː bʰˈəʋjaː", "hˈeː ʋɪʃˈaːl", "hˈeː bʰˈaːiː",
          "hˈeː bʰəʋˈaːni", "hˈeɪ ʋˈɪʃnuː", "əbʰˈɪʂeːk", "hˈeː dɪʋˈjaː", "hˈeː bʰəɡʋˈaːn"]
SENT_HI = [
    "आज मौसम बहुत अच्छा है", "मुझे बाजार जाना है", "भविष्य में हम क्या करेंगे", "बच्चों का भविष्य अच्छा होना चाहिए",
    "चाय बना दो", "कल ऑफिस जल्दी जाना है", "उसने कहा था कि वो आएगा", "टीवी की आवाज कम करो", "मम्मी को फोन लगाओ",
    "ये गाना बहुत अच्छा है", "आज खाने में क्या बना है", "भाई तुम कहाँ हो", "मेरा फोन कहाँ रखा है",
    "इस साल बारिश बहुत हुई", "पापा अभी घर नहीं आए", "हमारे देश का भविष्य युवाओं के हाथ में है", "क्रिकेट मैच कब है",
    "दवाई का समय हो गया", "दरवाजा बंद कर दो", "आज की ताज़ा खबरें", "बिजली का बिल भरना है", "स्कूल की छुट्टी कब है",
    "अपने भविष्य के बारे में सोचो", "सुबह सुबह टहलने चलो", "मुझे नींद आ रही है", "रास्ते में बहुत ट्रैफिक है",
]
SENT_EN = [
    "what's the weather like today", "set an alarm for seven in the morning", "call mom on whatsapp",
    "play some music", "I will be late for the meeting", "the future of this country is bright",
    "can you turn off the lights", "let's go for a walk", "the train is running late today",
    "send me the document", "how much does it cost", "I think it is going to rain", "please open youtube",
    "my brother is coming home tonight", "the match starts at eight", "remind me to drink water",
    "bhai kya scene hai aaj", "mera bhavishya kya hoga", "kal subah jaldi uthna hai", "chalo khana kha lete hain",
]

# Build job list (deterministic), each worker takes every NW-th job.
jobs = []
R = random.Random(7)
def voice_for(split, hindi_bias=0.5):
    pool = [n for n in names if (n in TEST_VOICES) == (split == "test")]
    hindi = [n for n in HINDI if n in pool]
    if R.random() < 0.35:
        return mix(R, hindi if R.random() < hindi_bias else pool, pool)
    n = R.choice(hindi) if R.random() < hindi_bias * 0.5 else R.choice(pool)
    return n, V[n]

for split, n_pos, n_adv, n_sent in [("train", 2400, 1300, 700), ("test", 360, 260, 220)]:
    for _ in range(n_pos):
        vn, st = voice_for(split, 0.6)
        if R.random() < 0.72:
            jobs.append((split, "pos", R.choice(POS_PH), True, "hi", vn, R.uniform(0.78, 1.25)))
        else:
            t, l = R.choice(POS_TXT); jobs.append((split, "pos", t, False, l, vn, R.uniform(0.8, 1.2)))
    for _ in range(n_adv):
        vn, st = voice_for(split, 0.5)
        r = R.random()
        if r < 0.45: jobs.append((split, "neg", R.choice(NEG_HI), False, "hi", vn, R.uniform(0.8, 1.2)))
        elif r < 0.8: jobs.append((split, "neg", R.choice(NEG_EN), False, R.choice(["en-us", "en-gb"]), vn, R.uniform(0.8, 1.2)))
        else: jobs.append((split, "neg", R.choice(NEG_PH), True, "hi", vn, R.uniform(0.8, 1.2)))
    for _ in range(n_sent):
        vn, st = voice_for(split, 0.5)
        if R.random() < 0.55: jobs.append((split, "sent", R.choice(SENT_HI), False, "hi", vn, R.uniform(0.85, 1.15)))
        else: jobs.append((split, "sent", R.choice(SENT_EN), False, R.choice(["en-us", "en-gb", "hi"]), vn, R.uniform(0.85, 1.15)))

def style(vn):
    if "*" in vn:
        a, rest = vn.split("*"); w, b = rest.split("+"); w = float(w)
        return w * V[a] + (1 - w) * V[b]
    return V[vn]

so = ort.SessionOptions(); so.intra_op_num_threads = 1; so.inter_op_num_threads = 1
k = Kokoro.from_session(ort.InferenceSession("kok/package/build/kokoro-quantized.onnx", so), "voices.npz") \
    if hasattr(Kokoro, "from_session") else Kokoro("kok/package/build/kokoro-quantized.onnx", "voices.npz")

out = {}
mine = jobs[W::NW]
for i, (split, label, text, isph, lang, vn, speed) in enumerate(mine):
    try:
        if isph:
            a, sr = k.create(text, voice=style(vn), speed=speed, is_phonemes=True)
        else:
            a, sr = k.create(text, voice=style(vn), speed=speed, lang=lang)
    except Exception as e:
        print("fail", text, vn, e, flush=True); continue
    a = resample_poly(np.asarray(a, np.float32), 2, 3)  # 24k -> 16k
    a = a / (np.abs(a).max() + 1e-6) * 0.9
    out.setdefault(f"{split}_{label}", []).append((a * 32767).astype(np.int16))
    if i % 100 == 0:
        print(f"w{W} {i}/{len(mine)}", flush=True)
os.makedirs("data", exist_ok=True)
for key, arrs in out.items():
    np.save(f"data/{key}_{W}.npy", np.array(arrs, dtype=object), allow_pickle=True)
print(f"w{W} done", {k: len(v) for k, v in out.items()}, flush=True)

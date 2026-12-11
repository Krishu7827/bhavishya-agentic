# Bhavishya — Install & Usage (app + backend)

## 1. Backend (bhavishya-backend)
Requirements: Node 24+, MongoDB (Atlas), Razorpay account, an OpenAI-compatible LLM (Bedrock Kimi K2.5).

```bash
cd bhavishya-backend
npm ci
cp .env.example .env   # if missing, create .env with the keys below
npm run build
npm start              # listens on HOST:PORT (default 127.0.0.1:3000)
```

`.env` keys (one file; on the server: `/home/ubuntu/bhavishya-backend/.env`):

| Key | Example / note |
|---|---|
| MONGODB_URI | `mongodb+srv://…` (TLS) |
| MONGODB_DATABASE | `bhavishya_auth` |
| GOOGLE_WEB_CLIENT_ID | Web OAuth client id |
| HOST / PORT | `127.0.0.1` / `8081` on the server (nginx proxies `/agentic`) |
| PUBLIC_BASE_URL | `https://bhavishya.site/agentic` (required in production) |
| RAZORPAY_KEY_ID / _SECRET / _WEBHOOK_SECRET | live keys for production |
| LLM_BASE_URL / LLM_API_KEY / LLM_MODEL | `https://bedrock-mantle.ap-south-1.api.aws/v1`, key, `moonshotai.kimi-k2.5` |
| REFERRAL_* (optional) | BONUS_TOKENS=200000, BONUS_DAYS=7, APPLY_WINDOW_DAYS=7, MAX_BONUS_DAYS=90 |
| QUOTA_DAILY_TOKENS (optional) | JSON per tier |

First-time DB setup: `npm run db:setup` (indexes + plans).
Deploy: push to `main` → GitHub Actions deploys to EC2 (`.github/scripts/deploy.sh`), validates `.env` before switching, rolls back if unhealthy.
nginx: set `client_max_body_size 4m;` (screenshots for vision).
Health: `curl https://bhavishya.site/agentic/health`.

## 2. Android app (pokeclaw)
Requirements: Android Studio (JDK 17), Android SDK 36, a phone with Android 9+ (screenshots need 11+).

```bash
cd pokeclaw
./gradlew :app:assembleDebug   # talks to http://127.0.0.1:3000 (use: adb reverse tcp:3000 tcp:3000)
./gradlew :app:assembleLive    # debug build, talks to https://65-2-231-144.sslip.io
./gradlew :app:bundleRelease   # Play Store AAB (needs KEYSTORE_FILE/PASSWORD/KEY_ALIAS/KEY_PASSWORD in local.properties)
adb install -r app/build/outputs/apk/live/*.apk
```
Debug and live builds share the package name: installing one replaces the other.

Both `live` and `release` now use `https://65-2-231-144.sslip.io` as the backend root (no `/agentic` prefix). Auth, subscription and chat share this base URL; Chirp TTS calls Google directly. Debug stays on localhost. Rebuild and install the matching variant to apply this change; an already-installed APK does not change automatically. Public health: `curl https://65-2-231-144.sslip.io/health`. The `/agentic` deployment examples above describe the previous host; the new server must expose backend routes at its root and have its matching `PUBLIC_BASE_URL` configured by the operator. Changing the app URL does not deploy or reconfigure the server.

### Client-side voice streaming (unreleased; device acceptance pending)

- Chirp: supply `CHIRP_TTS_API_KEY` through the build environment (legacy untracked root `local.properties` input is also accepted). A nonblank environment value takes precedence. Gradle wraps the value using AES-256-GCM; generated BuildConfig/APK fields contain only the encrypted payload and unwrap key, never a plaintext API-key field. Never commit credentials. Enable Google Cloud Text-to-Speech and billing for its project. A build without provisioning still builds, but Chirp catalog/synthesis reports a missing-key error; there is no backend or automatic voice fallback.
- Persistent encrypted provisioning: untracked root `local.properties` may instead contain `CHIRP_TTS_KEY_PAYLOAD` and `CHIRP_TTS_KEY_WRAP`. Both are Base64: payload = 12-byte IV + ciphertext + 16-byte authentication tag; wrap = random 32-byte AES key. Generate these together from the intended API key, keep the file owner-only, and do not retain a plaintext `CHIRP_TTS_API_KEY` entry. Gradle authenticates/decrypts the pair before packaging; incomplete/malformed envelopes fail the build. Explicit plaintext input takes precedence over this pair and is wrapped afresh; it does not overwrite the persisted pair. The installed debug build uses persistent encrypted provisioning, so normal rebuilds retain its key.
- Catalog: HTTPS `texttospeech.googleapis.com/v1/voices`. Synthesis: TLS/HTTP2 gRPC `texttospeech.googleapis.com:443`, `StreamingSynthesize`, authenticated with `x-goog-api-key`. Speech goes directly from the app to Google, independently of app sign-in/backend TTS quotas; Google Cloud charges apply.
- An APK-embedded key is extractable, **not a secret**. Encryption here is obfuscation: the APK contains the unwrap key and decrypts the API key in memory; the encrypted local pair is likewise recoverable. It is not Android Keystore protection. Use a dedicated key, API restrictions, monitored quotas/budgets and rotation. Confirm any application restrictions against the actual Android gRPC transport before distribution; the host API-key probe does not certify Android-restricted keys. Do not disable restrictions just to bypass an authentication error.
- ElevenLabs and Gemini retain user-supplied encrypted keys. ElevenLabs uses its streaming PCM endpoint; Gemini uses Interactions SSE with `gemini-3.8-flash-tts`. Saved legacy Gemini TTS model selections migrate with a notice, preserving key/voice. Model access and billing can differ; no silent model retry.
- Replies, narration, voice previews/key tests and `speak(text)` consume cloud PCM incrementally rather than waiting for a complete audio file. Long text uses bounded sequential synthesis segments. The tool now takes only exact `text` (1–6000 characters), begins synthesis at the call, and returns after playback drains; old prepare/play/release IDs are rejected. The model still chooses microphone, recording and send controls. Playback success does not verify recording or delivery.
- Android TTS remains available: ordinary speech is engine-controlled, while the tool buffers native synthesis before speaker-routed playback and reports `streaming=false`. Failed/timed-out speech is not automatically replayed. Piper/DhVaani code and controls are removed; selected-engine flags migrate with a notice, downloaded user files remain untouched, and wakeword ONNX is retained.
- Interrupted, muted, unsupported, empty or incomplete streams report errors instead of success or replay. Keys/voice changes save only after their uncancelled preview completes. Release still requires the [TS1–TS5/device QA gates](../../QA_CHECKLIST.md).

## 3. Using the app
1. Sign in with Google. New accounts get a "friend's referral code" step (Skip is fine).
2. Allow: Accessibility (to tap/read screens), Display over other apps (notch island), Microphone (voice), Notifications.
3. Type a task in chat, or tap the notch mic, or long-press the app icon → **Speak a task** (new chat).
4. Premium: Settings → Subscription. Daily AI limit resets 12:00 AM IST. Upgrades are immediate; no downgrades (choose a lower plan after the current one ends).
5. Refer & earn: Settings → Refer & earn → share your code; both get extra daily AI for 7 days.
6. Voice replies (optional): Settings → Voice replies → paste your own Gemini (AI Studio) or ElevenLabs key; saved only if it works.
7. Theme: Settings → Theme → Noir (dark) / Ivory (light).
8. Payment apps (GPay, PhonePe, banks): Bhavishya switches its accessibility off and hides the notch automatically.

## 4. Troubleshooting
- Deploy fails with `ENV ERROR` → fix the named key in the server `.env`, re-run the workflow.
- "Can't reach Bhavishya" in the app → check `/health`, internet, and that you installed the right build (debug vs live).
- 413 on screenshot tasks → nginx `client_max_body_size`.
- Voice key "rejected" → recreate the key (ElevenLabs: enable Text to Speech permission).

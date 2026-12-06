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
./gradlew :app:assembleLive    # debug build, talks to https://bhavishya.site/agentic
./gradlew :app:bundleRelease   # Play Store AAB (needs KEYSTORE_FILE/PASSWORD/KEY_ALIAS/KEY_PASSWORD in local.properties)
adb install -r app/build/outputs/apk/live/*.apk
```
Debug and live builds share the package name: installing one replaces the other.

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

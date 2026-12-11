# Changelog

Every version of the Bhavishya app, newest first: what changed, in plain words.
The app shows the highlights from `app/src/main/assets/whats_new.json` (sidebar card and Settings → Help → What's new).
Rule (Q198): whoever ships features updates this file and `whats_new.json` together, in all 3 languages there.
Versions (Q197): small fixes → x.y.(z+1); new features → x.(y+1).0; `versionCode` +1 on every release
(`app/build.gradle.kts`, or `BHAVISHYA_VERSION_NAME` / `BHAVISHYA_VERSION_CODE` in local.properties or the environment).

## Unreleased

- Skills (new section in the sidebar): teach Bhavishya a task once by doing it in any app; it saves the steps on the phone and runs them again by one tap, by voice ("punch in chalao") or from a time reminder. Runs need no AI, survive moved buttons and new popups, never submit the same entry twice in a day, and say "done" only after seeing the success text. Skills with blanks (shop, quantity) run over a list typed, pasted, spoken or photographed. Not yet device-tested.

- Voice input now requests automatic language switching where Android's speech recognizer supports it, independently of the output voice. Chat and task replies use the chosen speaking language, including selected Chirp or active Piper voices, unless the user requests a different reply language. Older/unsupported speech recognizers still follow the phone's input language; device listening tests are pending.
- Chirp 3 HD can gently vary speaking pace when a spoken answer contains a clear happy or sad emoji; it keeps the reply's words, skips the emoji name, and stays neutral for mixed signals. The preview SSML control is available for synchronous Chirp voices across their offered languages, but a specific emotional tone is not guaranteed; device listening tests are pending.
- Momo's voice-task answers and chat Read aloud now speak the whole reply in order, even when it is long. Short on-screen cards remain short; device listening tests are still pending.
- Optional Chirp 3 HD cloud voices: browse the backend's available languages and voices, including Hindi and Indian English, with Android voice fallback when the service cannot speak. Requires backend and Google Cloud setup; not yet released.
- Voice language: one setting for speaking and answering (Hindi, Marathi, Bengali, Tamil, Telugu … 13 + Auto); Piper phone voices (offline, ~3× faster than speech) with a list of every Piper language; DhVaani hidden.
- Voice: ElevenLabs voice can be changed by voice ID (your own cloned voice too); DhVaani never leaves you in silence (phone voice after 12 s) and is measured for speed.

- Spotify: misheard or Hindi-script song names still match (by sound); songs that played are learned so the mic hears them right next time.
- Spotify: much faster (opens its search and taps the song row directly, ~5 s instead of ~20 s); a different song that starts is no longer reported as playing (title/artist checked); the song row is
  tapped, never its ⋯ button; on failure the wrong song is paused and Momo says so instead of tapping around.
- One look across the app: sidebar has no duplicate Settings gear (your photo opens Settings, with a small gear
  badge); older screens (Shake, Voice, Plans, Referral, Channels, Theme) got the same top bar and soft cards;
  one red / green / amber everywhere; Settings home groups Account + Momo in one card.
- Wake word: "Hey Bhavishya" head fine-tuned on 43 min of real phone recordings (music + echo cancel, 84 labelled
  phrases). Held-out test, normal setting: wakes 2/4 during music (was 0/4), 11/19 in quiet (was 0/19).
  Old model kept at `scripts/wakeword/real/hey_bhavishya_old.onnx`; pipeline `scripts/wakeword/real_*.py`.

## 0.8.0 (30) — 8 Dec 2026

**Highlights**
- Files: every photo, PDF and zip that goes in or out of a task, in one place; zip "What's inside" cards, mini web apps,
  share-to-Bhavishya, locked PDFs (e-Aadhaar opens by itself).
- Orders end to end: research → pick → cart → login with your number → OTP → address → one confirm before paying
  (online by default, COD only if you choose it). Common no-prescription medicines only.
- Own camera (front/back lens by code) and ads skipped by themselves; unskippable ads are muted.
- Tap Momo = "Hey Bhavishya" (glow, chime, mic); his menu works again.

**Also new**
- WhatsApp: read the latest photos in a chat; send photos; group names match ("Momo Testing Group" → "momo testing").
- Auto-reply for groups from the notification, without opening WhatsApp; unsaved numbers open by link.
- Settings → General → Mere details (number, name, birth year, address) and My rules ("ab se kam poochho").
- Listening: music pauses while you speak, the mic waits for Momo's voice to end, echo/noise cleanup, one quiet retry.
- Result card stays ~12 s for lists and long answers; Momo stops jittering above the keyboard.
- Long tasks are never cut short; only a stuck task stops, and Momo names the app ("YouTube ki screen padh nahi pa raha tha…").
- Search inside apps in one step; typing submits with the keyboard's own key ("enter" never worked before).
- play_media pause / resume / next are checked against the player; "saved to gallery" works for videos and fails honestly.
- Sidebar: Momo header with status pill, Kaam / Auto-reply / Files card, chats scroll, "What's new" card.
- "+" button next to the message box replaces the ⋯ menu; Momo sits on a pattal in the app and reacts to what happens.
- Translations: every new screen in English, हिंदी and Hinglish (`tools/qa/check_strings.py`).
- WhatsApp photos are sent as photos (also to groups and in Hindi WhatsApp), never as text instead.
- When a job needs a permission (contacts, notification access, accessibility), Momo asks right then and carries on.
- Auto-reply: "jaldi", "zaroori", "call kar lena" no longer ring the urgent alarm; only a real emergency does.
- Settings no longer starts too low; older screens keep their buttons above the gesture bar.

## 0.7.1 (29) — 6 Dec 2026
- Gold theme, notch island and Momo's new look; Bhavishya rebrand and backend gateway.
- "Speak a task" launcher shortcut; spoken replies with your own Gemini (AI Studio) key.
- Vision screenshots when screen text isn't enough; Refer & earn.
- Payment-app accessibility guard and guided accessibility recovery.

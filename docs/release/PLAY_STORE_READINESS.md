# Play Store readiness — Bhavishya (checked 10 Dec 2026)

Cross-check of everything Google Play (and Razorpay) will ask for, against the current app, backend and website.
✅ ready · ⚠️ needs work · ❌ blocker. Policies change: re-read each linked Google page on submission day.

## 1. Blockers (fix before the first submission)

| # | Item | Status | What to do |
|---|---|---|---|
| B1 | **Accessibility API policy** | ❌ | Play's policy says the Accessibility API may not be used by apps that "autonomously initiate, plan, and execute actions or decisions"; only deterministic, user-scripted automation is allowed. An LLM agent that plans taps is exactly what reviewers look for. Make every task clearly **user-initiated and user-visible**: Momo acts only after an explicit request, narrates each step, stops for confirmation before sending/paying, and nothing runs through Accessibility on its own (scheduled tasks and auto-reply must not drive the UI unattended, or must be off in the Play build). Write the declaration honestly. Rejection risk stays real: keep a fallback (direct APK download from bhavishya.site, or a "lite" Play build). |
| B2 | `isAccessibilityTool="true"` in `res/xml/accessibility_service_config.xml` | ❌ | Only for apps whose core purpose is helping people with disabilities; Google lists assistants and automation tools as **not** qualifying. Set it to `false`. Also drop `flagRequestTouchExplorationMode` (changes how touch works for TalkBack users; not needed). |
| B3 | **Prominent disclosure + consent** before Accessibility | ❌ | Current screen (`accessibility_welcome_body`) does not say that screen content is **sent to an AI server**. Needs an in-app screen, shown in normal use (not only in settings or the privacy policy), separate from other disclosures, saying what is read (screen text, screenshots), why (to do the task you asked), that it is sent to our AI provider, that it is off in banking apps — with "Agree" / "No thanks" buttons. Record a video of: disclosure → agree, disclosure → decline, a task using it. |
| B4 | **Payments for digital plans** | ❌ | Plans are sold with Razorpay inside the app. Play requires Google Play Billing for in-app digital subscriptions unless you are enrolled in an allowed alternative/user-choice billing programme for India. Decide: Play Billing, or enrol (Play Console → Monetisation setup) before submitting. The website no longer says "paid through Razorpay". |
| B5 | `MANAGE_EXTERNAL_STORAGE` (All files access) | ❌ | Allowed only for file managers, backup, antivirus, document managers, on-device search, encryption, migration. An assistant does not qualify → remove it; use MediaStore for photos/videos/downloads and the Storage Access Framework for user-picked files (6 call sites use `isExternalStorageManager`). |
| B6 | Release keys and secrets | ❌ | Razorpay **test** keys in `app/build.gradle.kts` and backend `.env`; rotate every secret ever pasted in chat (MongoDB, Razorpay, LLM/Azure key). |
| B7 | Release signing + Google Sign-In | ⚠️ | Upload key + Play App Signing; add the **Play signing SHA-1** to the Google Cloud OAuth Android client, or sign-in fails for Play installs. |

## 2. Permissions declarations (Play Console → App content)

| Permission | Status | Note |
|---|---|---|
| AccessibilityService | ❌ see B1–B3 | Declaration form + video. |
| `QUERY_ALL_PACKAGES` | ⚠️ | Needs a declaration and a qualifying core use. Simpler: replace with `<queries><intent><action MAIN/><category LAUNCHER/></intent></queries>` — `get_installed_apps` and the new installed-apps context only list launcher apps, so this covers them without the restricted permission. |
| `REQUEST_INSTALL_PACKAGES` | ⚠️ | No code requests install permission. Remove unless opening APK files is a real feature (then declare). |
| `USE_EXACT_ALARM` | ⚠️ | Reserved for alarm-clock / calendar apps. Remove; keep `SCHEDULE_EXACT_ALARM` (already checked with `canScheduleExactAlarms()`). |
| `READ_PHONE_STATE` | ⚠️ | No code uses it → remove. |
| `ACCESS_FINE/COARSE_LOCATION` | ⚠️ | Only mini-apps (`MiniAppActivity`) ask. Fine at targetSdk 36; disclose in Data safety. From 27 Jan 2027 (target API 37+) fine location needs a declaration. |
| Foreground services `microphone`, `specialUse` | ⚠️ | Declare each type with a short video. `specialUse` needs the subtype text in the manifest. |
| `SYSTEM_ALERT_WINDOW`, notification listener, `READ_CONTACTS`, `CAMERA`, `RECORD_AUDIO`, `POST_NOTIFICATIONS` | ✅ | Explained on bhavishya.site/permissions; asked only when a task needs them (ToolAccess). Contacts: Android 17 contact-picker rule applies from 27 Jan 2027 for target API 37+. |

## 3. Data safety form (draft answers)

Data leaves the phone → it counts as collected, even if processed only for the moment.

| Data type | Collected | Shared | Why / note |
|---|---|---|---|
| Name, email, user ID (Google Sign-In) | Yes | No | Account. |
| Purchase history | Yes | Razorpay (processor) | Plans, refunds. |
| App interactions, usage counts | Yes | No | Daily limits. |
| Other user content: task text, screen text, screenshots | Yes, **ephemeral** | AI provider (processor) | App functionality. Not stored on our servers. |
| Messages (notification text for auto-reply) | Yes, ephemeral | AI provider | Only for contacts the user turned auto-reply on for. |
| Contacts (names used in a task) | Yes, ephemeral | AI provider | Only the names in that task. |
| Photos/files the user asks about | Yes, ephemeral | AI provider | Only those files. |
| Audio | No | — | Speech recognition runs through the phone's recogniser; audio is not sent to us. |
| Approximate/precise location | Only if a mini-app asks | No | Stays on the phone unless the user's task sends it. |
| Encrypted in transit | Yes | | HTTPS. |
| Deletion | Yes | | In app + https://bhavishya.site/delete-account |

Processors: AI provider (AWS Bedrock and/or Microsoft Azure — match what is live), Razorpay, MongoDB Atlas, AWS hosting. Optional, user's own key: Google AI Studio, ElevenLabs. Not sold, no ads.

## 4. Other Play Console items

| Item | Status | Note |
|---|---|---|
| Privacy policy URL | ✅ (after domain) | https://bhavishya.site/privacy — updated: where data is kept, rights, grievance contact. |
| Account deletion URL | ✅ (after domain + backend) | https://bhavishya.site/delete-account ("Delete on the web" needs the AWS backend at /agentic). |
| Target audience | ✅ | 18+ only. |
| Content rating | ⚠️ | Fill the questionnaire (no violence; user-generated AI chat → answer the "user interaction / AI" questions honestly). |
| Generative-AI policy | ✅ | In-app reporting of AI replies exists (message menu → Report a problem). Keep it in the Play build. |
| Ads | ✅ | None. |
| Health apps declaration | ⚠️ | Medicine ordering goes through other apps; declare "not a health app" unless features change. |
| Financial features declaration | ⚠️ | Not a financial app; payments only for its own plans. |
| App access for reviewers | ⚠️ | Give a test Google account with an active plan, and steps to turn on Accessibility. |
| Testing track | ⚠️ | New personal developer accounts: closed test with the required number of testers for 14 days before production (check the current numbers in Play Console). |
| Store listing | ⚠️ | Icon 512×512, feature graphic 1024×500, 2–8 phone screenshots, short (80) + full (4000) description. Describe the Accessibility use in the listing too. |
| Trader / contact details | ⚠️ | Play shows developer address/email; Razorpay needs the same on the website → fill `legalName`, `address`, `grievanceOfficer` in `website/assets/config.js`. |

## 5. Website (bhavishya.site) — done in this round

| Page | Purpose |
|---|---|
| `/` | Landing: what Momo does, safety, languages, pricing, FAQ, walking interactive Momo with his app sounds. |
| `/privacy` | Privacy policy (Play + DPDP Act). |
| `/terms` | Terms of use. |
| `/refunds` | Refund & cancellation (Razorpay requires it): 50% within 7 days, cancel any time, upgrade pro-rata, digital delivery. Matches backend `subscription.ts`. |
| `/permissions` | Every permission and the Accessibility use, in plain words (supports the declaration). |
| `/delete-account` | Play's account-deletion URL. |
| `/support` | Support & contact. |

Still open for the website: point `bhavishya.site` to Vercel with `/agentic` forwarded to AWS; create `support@bhavishya.site`; fill business name/address/grievance officer; add the Play link when live.

Sources: Accessibility API policy (support.google.com/googleplay/android-developer/answer/10964491), permissions policy preview (…/answer/16909972), All files access (…/answer/10467955), QUERY_ALL_PACKAGES (…/answer/10158779), policy announcements Oct 2026 (…/answer/18100766).

# Before Play Store — checklist (Bhavishya)

Verify each policy item against the current Google Play policy pages before submitting; policies change.

## A. Blockers to resolve first
1. **Payments for digital subscriptions.** Premium is sold via Razorpay. Play requires Google Play Billing for in-app digital goods, unless you enrol in an allowed alternative/user-choice billing program for India. Decide: Play Billing, or enrol in the program, before submitting.
2. **AccessibilityService.** `accessibility_service_config.xml` sets `isAccessibilityTool="true"`. That flag is only for apps whose primary purpose is helping people with disabilities. Otherwise set it to false and complete the **Accessibility API declaration** in Play Console plus an in-app **prominent disclosure + consent** screen before enabling (what is read, why, that it is sent to AI).
3. **Release keys.** Razorpay test keys are hardcoded in `app/build.gradle.kts` (`RAZORPAY_KEY`) and the backend `.env` uses `rzp_test_…`. Switch to live keys; rotate every secret that was ever shared in chat (MongoDB password, Razorpay, LLM key).
4. **Release signing.** Create the upload keystore, enable Play App Signing; register the release SHA-1 in Google Cloud OAuth (Android client) or Google Sign-In fails in release.
5. **Target SDK.** targetSdk 36 is fine; build an **AAB** (`bundleRelease`) with versionCode bumped.

## B. Play Console declarations
| Item | What to declare |
|---|---|
| Accessibility API | Reads screen content and performs gestures to complete user-requested tasks; disabled automatically in payment apps. |
| SYSTEM_ALERT_WINDOW | Notch island showing task status / voice input. |
| RECORD_AUDIO | Speech-to-text for spoken tasks, only while the user holds the mic. |
| Foreground service type(s) | Declare the types used in the manifest with a justification + video. |
| Notification listener (if enabled) | Only if a feature needs it; otherwise remove. |
| Data safety | See section C. |
| Content rating | Complete questionnaire. |
| Target audience | 18+ recommended (payments, automation). |
| Ads | None. |

## C. Data safety (draft answers — confirm)
- **Collected:** email, name, profile photo (Google sign-in); purchase history (Razorpay); app interactions; text/voice the user gives as tasks; **screen content and screenshots** sent to the AI provider during tasks; usage counts (tokens).
- **Shared with processors:** AI provider (AWS Bedrock), Razorpay (payments), MongoDB Atlas (storage). Optional: Google AI Studio / ElevenLabs only with the user's own key.
- **Encrypted in transit:** yes (HTTPS). **Deletion:** provide an account-deletion request method (in-app + web URL) — required.
- **Not sold**, not used for ads.

## D. Store listing assets
- App name, short (80) and full (4000) description; no claims you can't support.
- Icon 512×512, feature graphic 1024×500, 2–8 phone screenshots (Chat, Notch, Premium, Refer & earn).
- **Privacy Policy URL** (draft: `PRIVACY_POLICY.md`), support email, website.

## E. Final QA before upload
- Run QA_CHECKLIST sections: theme TH1–TH4, logo LG1, Premium PR1–PR4, downgrade DG1–DG3, referral RF1–RF11, voice GV/EL, shortcut SV, vision VS.
- Release build on a real device: sign-in, purchase (live, small amount), refund, payment-app auto-off (GPay).
- Internal testing track first, then closed testing (new personal accounts need 12+ testers for 14 days before production).

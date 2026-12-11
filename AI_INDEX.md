# Bhavishya AI Index

This is the repo map for coding agents. Keep canonical information in existing files; do not create new root docs when one of these files already owns the topic.

## Canonical Root Docs

| File | Owns |
|------|------|
| `README.md` | Public product direction, roadmap, platform constraints, benchmark claims, changelog |
| `CLAUDE.md` | Agent/project working rules |
| `QA_CHECKLIST.md` | QA methodology, release gate, test cases, debug changelog |
| `RELEASING.md` | Release signing, tag workflow, stable APK publishing |
| `BACKLOG.md` | Prioritized bugs, features, QA gaps, ideas |
| `ARCHITECTURE_RECONSTRUCTION.md` | Historical architecture reconstruction plan and refactor guardrails |
| `CLA.md` | Contributor license agreement |
| `AI_INDEX.md` | This repo map |
| `CHANGELOG.md` | Every app version, newest first; update with `assets/whats_new.json` (Q198) |

## Directory Map

| Path | Purpose |
|------|---------|
| `app/src/main/java/site/bhavishya/agent/` | Android app source |
| `app/src/main/java/site/bhavishya/agent/voice/BhavishyaVoiceCard.kt` | Direct Google Chirp carousel; explicit streaming preview and selection, no synthesis when browsing |
| `app/src/main/java/site/bhavishya/agent/tool/impl/SpeakTool.kt` | Generic immediate `speak(text)` contract; no app/recorder workflow |
| `app/src/main/java/site/bhavishya/agent/voice/TaskSpeech.kt` | Task-owned speech reservation, bounded completion/cancellation, narration isolation |
| `app/src/main/java/site/bhavishya/agent/voice/VoiceTts.kt` | Shared cancellable voice worker, settings/key migration, replies/narration/previews/tool dispatch |
| `app/src/main/java/site/bhavishya/agent/voice/SpeechStream.kt` | Bounded incremental PCM AudioTrack playback, transport cancellation, speaker-route/drain checks |
| `app/src/main/java/site/bhavishya/agent/voice/ChirpTts.kt` | Direct Google catalog and API-key-authenticated gRPC streaming; no backend TTS |
| `app/src/main/java/site/bhavishya/agent/voice/CloudSpeech.kt` | Gemini Interactions SSE and ElevenLabs PCM streaming |
| `app/src/main/java/site/bhavishya/agent/voice/AndroidSpeech.kt` | Engine-controlled Android TTS; buffered speaker-routed tool exception, no automatic replay |
| `app/src/main/java/site/bhavishya/agent/ui/chat/AccessibilityWelcomeDialog.kt` | Themed accessibility-OFF guidance; chat activity owns visibility, coordinator owns system-settings navigation |
| `app/src/main/java/site/bhavishya/agent/agent/AgentConfig.kt` | Cloud base system prompt restored to original text at user request; runtime round cap remains removed |
| `app/src/main/java/site/bhavishya/agent/agent/DefaultAgentService.kt` | Agent loop and prompt composition; email-specific guard and its tests removed 2026-11-04, other existing guards retained |
| `app/src/main/java/site/bhavishya/agent/agent/ResponseStyle.kt` | Per-request TEXT/SPOKEN presentation and shared generation guidance; independent of STT/TTS language and playback |
| `app/src/main/assets/playbooks/` | Built-in playbooks used by the agent harness |
| `app/src/main/res/drawable/ic_bhavishya.xml` | Original B. vector mark for adaptive/themed icons and notification status |
| `app/build.gradle.kts` | Bhavishya APK naming and generated `assets/legal/` copies of root LICENSE/NOTICE; original package/signing retained |
| `app/src/test/` | JVM/unit regression tests |
| `scripts/` | QA and automation scripts |
| `.github/workflows/` | CI, CLA check, signed release workflow |
| `.vscode/launch.json` | Optional Java/JDWP attach to a locally forwarded Android debug process |
| `app/src/main/java/site/bhavishya/agent/debug/AccessibilityDiagnostics.kt` | Explicit debug-only root/API and bounded node-metadata comparison; no polling or actions |
| `docs/` | GitHub Pages site and public site assets |
| `docs/screenshots/` | Screenshot assets used by the landing page |
| `demo/` | Legacy demo GIF assets |
| `Screenshots/` | Legacy screenshot assets |
| `prototype/` | Historical UI prototypes |
| `mockup/` | Early interactive mockups |
| `signatures/` | CLA signature state |

## Direction Rules

- Bhavishya is a generic Android mobile-agent harness with a product shell on top.
- Prefer fixing deterministic harness/runtime/device problems before tuning one stochastic task.
- Keep prompts, tools, skills, and playbooks generic.
- Treat Cloud/Local exploratory task success as a repeated-trial metric, not a single-run truth.
- For GPU/local runtime reports, collect logs and keep CPU fallback truthful before changing backend selection.


## Skills — teach once, run many times (11 Dec 2026)
- Own section: `autoskill/` (engine) + `autoskill/ui/` (SkillsActivity: list, teach, edit, run/rows; SkillRunActivity: reminder tap → run). Sidebar → Skills (MomoDrawer `onOpenSkills`). Strings: `res/values*/strings_skills.xml`.
- `TaughtSkill.kt` model, `SkillJson.kt` (schema v1 + migrate), `SkillStore.kt` (files/autoskill: skills, runs.jsonl, per-day done rows).
- `SkillRecorder.kt` teach mode (fed from BhavishyaAccessibilityService.onAccessibilityEvent); `SkillPill.kt` overlay bar (accessibility overlay, no extra permission).
- `SkillRunner.kt` executor: `NodeFinder` + `LocatorScore` (layer 1), `NodeFinder.recover` (layer 2), `AiHeal` (layer 3, once per step). `ScreenSignal.kt` event-driven waits + toasts. `AiRows` rows from text/photo.
- Triggers: `SkillVoice.kt` (TaskOrchestrator.startNewTask → runTaughtSkill, before QuickCommand), `SkillAlarms.kt` + `SkillReceiver` (AlarmManager reminders; rearmed in BhavishyaApplication), `SkillNotices.kt`.
- Pure logic (TextMatch, RowsParser, LocatorScore, TriggerTime, SkillVoice.matchIn) has JVM tests in `app/src/test/java/site/bhavishya/agent/autoskill/`. QA: QA_CHECKLIST SK1–SK14.


## Session-test fixes, Q164–Q190 (8 Dec 2026)
- Spec: docs/MOMO_REDESIGN_SPEC.md "Session-test fixes — round 5/6/7". QA: QA_CHECKLIST.md R1–R16.
- Tap on tucked Momo = wake pipeline: FloatingCircleManager.wakeByTap(); overlay callbacks wired in wireOverlay() (were never set).
- Keyboard jitter: MomoOverlay.setKeyboardTop (48dp step), KeyboardWatch debounce 300 ms.
- Result card: SpokenBrief.cardText (line + 5 list rows), MomoOverlay ANSWER_STAY_MS 12 s.
- Guards: agent/RunawayGuard.kt (backstop), DefaultAgentService unreadable/unchanged stops with frontAppLabel();
  ActionClaimGuard pushes back "मैं समझा" openers and login/OTP refusals.
- Search: OpenAppTool query (ACTION_SEARCH), InputTextTool submit, BhavishyaAccessibilityService.pressImeEnter.
- Camera: ui/camera/PhotoActivity.kt (CameraX) via PhoneActionTool.takePhoto; photos attached to the AI as images.
- Ads: media/AdWatch.kt (skip / mute), started by PlayMediaTool, fed by the accessibility service.
- Voice: VoiceInputActivity audio focus + TTS tail + one quiet retry; WakeWordEngine AEC + NS; VoiceWords COMMON words.
- WhatsApp: WhatsAppFinder.clean/loose/closest; tool/impl/WhatsAppImagesTool.kt; group titles in BhavishyaNotificationListener;
  unsaved numbers opened by wa.me in AutoReplyManager.navigateToContactChat.
- PDFs: files/PdfLock.kt (Android 15+ passwords, Aadhaar auto-unlock), FileViewerActivity.LockedPdf.
- Orders: profile/MyDetails.kt, service/OtpWatch.kt, tool/impl/ProfileTools.kt (remember_rule, save_my_detail, read_otp),
  agent/MyRules.kt, AgentConfig Rules 4/17/19/20. Settings pages MyDetails / MyRules (General).
- Translations: tools/qa/check_strings.py must pass.
- Night fixes: tool/impl/PlayMediaTool.kt pause/resume/next verified through media sessions (pauseAll, resumeAny, skip).
- Night fixes: FileTools save_gallery takes videos (ChatFiles.saveToGallery → Movies/Bhavishya); hiddenDownloadsHint for Chrome downloads.

## Momo v4 + Files additions (8 Dec 2026)
- `service/KeyboardWatch.kt` — tells the overlay Momo where the keyboard is (he moves above it).
- `voice/VoiceWords.kt` — on-phone voice fixes: 5 guesses, mishearings, hints, "My words" corrections.
- `agent/TaskMemory.kt` — the last task's person/app for 15 min, for "usko / same person".
- `files/FileInspector.kt` — looks inside files/zips/folders on the phone; the "What's inside" summary and buttons.
- `files/MiniApps.kt` — web apps from zips installed inside Bhavishya (own folder, own address, home-screen shortcut).
- `ui/chat/ChatFiles.kt` — the Files store (filesDir/bhavishya_files + index.json): kept, made, sent, shared files.
- `ui/chat/FileCards.kt` — file thumbnails in chat, "What's inside" card, attachment tray, folder sheet.
- `ui/files/` — `FilesActivity` (Files page), `FileViewerActivity`, `MiniAppActivity`, `ShareReceiverActivity`, `ThemedActivity`.
- `tool/impl/FileTools.kt` — `open_file` and `share_file` agent tools.
- `utils/SessionTrace.kt` + `tools/qa/test_session.sh` — test-session recorder (debug builds): JSONL trace of voice, tasks, tools, Momo, notes; script pulls it with logcat and screen video.

## Momo v3 additions (8 Dec 2026)
- `ui/theme/Chrome.kt` — shared top-bar height, round icon button, Phosphor icon helper, one motion curve.
- `res/drawable/ph_*.xml` — Phosphor icons (MIT), generated by `tools/icons/phosphor_to_vector.py`.
- `ui/momo/MomoPour.kt` — the chutney glass behind a held Momo, the drop-away pour and its surprises, the bottom drop strip.
- `floating/MidTaskRouter.kt` — what talking to Momo mid-task means (stop / related / unrelated / urgent).
- `agent/OverlayProbe.kt` — tells the agent when a popup/dialog window sits on top of the app.
- `tool/impl/AppSettingTool.kt` — change non-security app settings by voice.
- `tool/impl/AutoReplyContactPicker.kt` — finds the real chat/contact name for voice auto-reply.
- `ui/chat/TaskStats.kt` — finished-task card data (+ `ChatPins`).
- `ui/chat/ChatFiles.kt` — 📎 attachments store and the Files sheet.
- `ui/chat/GuideTip.kt` — Momo's once-per-screen help line (`ScreenGuide`).
- `subscription/InvitePopup.kt` — centre invite popup.
- `tools/sounds/momo_fx.py` — splash, bubbles and boing sounds for the drop.

## Sidebar, What's new, "+", pattal, reactions — rounds 8/9 (8 Dec 2026)
- Spec: docs/MOMO_REDESIGN_SPEC.md rounds 8 (Q191–Q200) and 9 (Q201–Q208). QA: SB1–SB6, PL1–PL2, PT1, RX1–RX4.
- Versioning: app/build.gradle.kts 0.8.0 (30); CHANGELOG.md; app/src/main/assets/whats_new.json (en/hi/hinglish).
- ui/momo/WhatsNew.kt — reads whats_new.json, card due per versionCode, versionLine() for Settings → Help.
- ui/chat/MomoDrawer.kt — SidebarHeader (live Momo, name, status pill), feature card, WhatsNewCard.
- ui/settings/MomoSettings.kt — SettingsPage.WhatsNew (under Help), version line, debug "show again".
- ui/chat/ChatScreen.kt — "+" sheet (Jodo / Momo se karwao / Yeh chat) replacing the ⋯ menu; MoComposer "+" (MomoChatUi.kt).
- ui/momo/MomoPattal.kt — in-app pattal + katori (replaces the glass in MomoStage); overlay unchanged.
- ui/momo/MomoEvents.kt — reaction events (emit from tools: PhotoActivity, PlayMediaTool, AdWatch, MyRules,
  ProfileTools read_otp, money question in ChatScreen); MomoBrain.event/badge; MomoOverlay.reactTo (only when big).

## WhatsApp photos, permission gate, urgent check, layout — round 10 (8 Dec 2026)
- tool/ToolAccess.kt — what every tool needs (Accessibility / Notification access / Contacts) and the ask → grant → run
  flow; called from ToolRegistry.executeTool. tool/PermissionAskActivity.kt — Android's runtime permission dialog.
- tool/impl/SendMessageTool.java file_path → WhatsAppShareTool.sendFile (jid fast path, "Send to" search, any language).
- service/AutoReplyManager.java — URGENT_TALK / bursts only trigger the "URGENT: yes/no" line in the reply call.
- base/BaseActivity.kt — no padding on Compose roots; navigation-bar padding on Android 15+.

# Momo v2 — spec (grilled 7 Dec 2026; steps 1–6 implemented 7 Dec; device-tested 8 Dec — see v3 round below)

Constraint carried over: no change to the agent flow, except the one small steering queue in §2.3.

## 1. Momo replaces the notch
- The top notch island (FloatingCircleManager UI) is deleted. The floating Momo (MomoOverlay) does everything it did:
  progress, ask_user questions + chips, permission notices, payment-safety prompt, final answer, mic, stop.
- Appears only when called (wake word, shake, shortcut, a task) and leaves when the task ends.
- Also comes out by himself when he needs you: agent question, approval, payment prompt, auto-reply Undo,
  failed auto-reply, urgent message. Leaves once handled.
- Cards = soft speech bubble pointing at Momo, opening toward screen centre, max 3 buttons, app theme (Sunrise default).
  Black-gold notch styling is retired with the notch.
- Answer to a question: tap a chip, or tap Momo and speak. No text box.
- Final answer: bubble, up to 3 lines + "Open chat"; stays 8 s then waves bye; touching him keeps him. Voice tasks still read it aloud.

## 2. Controls
1. Tap → mic (headphones on, Listening).
2. Long-press → menu beside him (Stop · Open chat · Hide · Auto-reply… when any is on) AND a small × on his corner.
   × flings him off-screen (whoosh).
3. Drag onto the bottom × target → stop task + send him away. Drag anywhere else → move (spot remembered).
4. After being thrown away he still returns for: question, payment prompt, auto-reply Undo, urgent alarm. Otherwise stays away until next task.

### 2.3 Talking mid-task (only agent-loop change)
- Tap while working → speech goes into a queue the agent reads before each step, as a steering instruction.
- "ruko" / "stop" always stops. If he has asked a question, speech answers it.

## 3. Art and moods
- Target look: the reference sheet (soft painted 3D, blush, stubby arms, props). Built in code (upgrade of Momo.kt drawMomo):
  radial-gradient body, rim light, specular shine, soft contact shadow, arms, squash & stretch.
- Moods: Idle, Thinking, Reading (book), Listening (headphones), Working (laptop), Asking, Done, Error, Waving, Sleeping
  + new Guarding (shield/lock) for the payment prompt.
- Reactions: the sheet's duplicates merged to ~14 unique (pop, giggle, purr, coo, hello, whoosh, bonk, thud, dizzy,
  grumble, hmph, sniff, ugh, phew).

## 4. Habits and quirks
- Rules: max one habit per 30–60 s; never during a question or payment prompt; Calm level = blink + breathe only.
- Habits: blink, breathe, look around, yawn → nap after 2 min idle, stretch after a task, follow finger, sleepy at night, steam on slow step.
- Quirks (1-in-N chance): hiccup after 3 tasks in a row, steam sneeze on slow step, hum while working (in app),
  tiny burp + blush after a long task, giggle then eye-roll on long rubbing, grumble on phone shake, sleep mumbling, squeaky stretch on waking.
- Edge cases: slides above the keyboard; fullscreen video / games / landscape → small edge tab, only question/payment/urgent bring him out;
  secure screens → today's rules unchanged.

## 5. Sounds
- All new, AI-generated (ElevenLabs), prompts in tools/sounds/ELEVENLABS_PROMPTS.md. Adarsh generates 4 takes each → tools/sounds/takes/.
  Claude builds an HTML sound board to pick, then trims, loudness-matches, converts to res/raw/*.ogg.
- 2–3 variants per sound chosen at random + existing pitch jitter.
- Over other apps, only on real events: touch, ask, done, error, guard, auto-reply sent/failed, urgent alarm.
  Quieter than in-app. Never on silent/vibrate, during a call, while other audio plays, or in Do Not Disturb
  (urgent alarm included: in DND Momo only comes out visually). No attention-seeking pings.
- Quiet hours (11 PM–7 AM, only the urgent honk allowed): a user setting under Momo → Sounds, OFF by default.

## 6. Auto-reply
- Burst handling: wait 2 s after the last message (cap 5 s), then ONE reply covering all of them.
- If the user replies in that chat during the wait → drop Momo's reply.
- > 8 messages in a burst, or urgent/argument words ("call me", "urgent", "hospital"…) → no auto-reply; Momo comes out
  with an alarm honk (momo_alarm) + "<Name> ne kuch zaroori likha hai" + Open.
- Each sent reply: Momo peeks ~3 s with "Mom ko reply kiya: '…'"; Undo button there when the Undo switch is on (5 s).
- Small dot on Momo while any auto-reply is on.
- Picker gets "kab tak": 1 hour / Aaj raat tak / Hamesha (default). On expiry Momo peeks to say it's off.
- Discoverable: full card at top of Kaam ("Auto-reply · Mom, Rahul · on" / "Set up"), own Settings page, Momo long-press.
- Unchanged: WhatsApp/Telegram/Messages, tones, Unknown numbers (10/h cap), OTP/password skip, notification quick-reply first.

## 7. Settings (ChatGPT structure, our themes)
- Tum sheet stays as the Settings home: top = you, plan, Momo level, quick switches (unchanged look).
  Below it, category rows, each opening a full page. Theme/language leave the top part (live only in General).
- Pages: General (theme, language, Momo's name, what Momo calls you) · Momo (level, bubbles, fun, sounds, habits, position, play moods)
  · Voice (Hey Bhavishya, shake, reply voice, Gemini key) · Auto-reply · Notifications · Safety (always ask, autopilot, Undo, payment guard)
  · Permissions · Connections (Telegram, LAN, Tasker) · Usage & plan · Privacy & data · Help & about (help, version, sign out).
- Style: grouped rounded cards, value + chevron on the right, help text under the card.
- Notifications: Task done (on), Momo needs you (on), Auto-reply sent (on), Urgent message (on, cannot be silent),
  Scheduled tasks (on), Usage & plan (on), Tips (off).
- Usage & plan page: today's usage bar ("72% bacha hai", resets 12:00 AM) · current plan + trial days left · all plans
  (upgrade immediate, unused days credited 100%; no downgrade) · Cancel · payment history (payments + refunds) · Invite & earn.

## 8. Refunds (new rule, applies to everyone — no existing real customers)
- Cancel or delete within 7 days of payment → 50% refund. After 7 days → none. Upgrade credit stays 100%.
- Shown on plan cards and checkout before paying ("7 din ke andar cancel = 50% refund"), and in terms + privacy pages.

## 9. Account deletion (soft delete)
- In-app: Privacy & data → Delete account → sheet listing what happens + refund amount → hold 2 s (Momo sniffs).
- Web: bhavishya.site/delete-account, Google sign-in → same endpoint. Linked in Play Data safety form.
- Backend DELETE /account: revoke all sessions, cancel auto-renew, apply refund rule, set deletedAt, wipe local data on device.
- Sign in within 30 days → "Wapas aa gaye! Account restore karein?" → full restore.
- Retention (owner's decision): hashed Google ID forever; payments/refunds forever without name; usage/session logs 1 year;
  name, email, photo NEVER erased.
  ⚠ Release risk: Play policy requires deleting associated data unless retained for security/fraud/regulatory reasons
  and disclosed; DPDP Act s.8(7) requires erasure on consent withdrawal from 13 May 2027. Must be disclosed in the
  privacy policy and Data safety form; get legal review before launch.
- Privacy & data page also has: Export my chats (JSON), Clear chat history.

## 9b. Drawer (from the 7 Dec mockup)
- Width ~78% of screen, max 360dp, chat dimmed behind.
- Header: live Momo in current mood, his (renamable) name, subtitle "personal assistant" line, status pill with real
  state ("Free hai" / "Kaam kar raha hai · 2" / "Auto-reply on · Mom, Rahul" / "Internet nahi hai"); tap → Kaam.
- Then: + New chat, search, chat history (Today / Yesterday / This week; swipe delete, long-press rename kept).
- Rows: Kaam (count badge) and "Kya kya kar sakta hoon" (36 tools as friendly groups, each with Try). Copy short and professional.
- "Try asking" 2x2 chips from Momo ideas, only while the user has < 3 chats.
- Dropped: Memory, Momo's Mood, Activity Log, Quick Actions, CTA card, Agent Features card, and the whole bottom row
  (Sleep Mode, Usage Stats, Feedback, Logout). No new bottom functionality.
- Gear (top right) opens the Tum sheet / Settings home.
- Copy register: fixed UI text uses "Aap" ("Aapka personal assistant"; EN "Your personal assistant");
  Momo's bubbles and chat replies stay casual with "tum".

## 10. Build order
1. Notch → Momo merge + controls  2. Auto-reply fixes + Kaam card  3. Settings + Usage & plan
4. Art, moods, habits  5. Backend delete/restore + 50% refund  6. Sounds (after Adarsh's ElevenLabs takes)
Each step installed and tested on HMD Vibe2 5G and OnePlus CPH2381 before the next.

## 11. Privacy policy
- Not touched in this round. Backend retention stays as it is; owner will decide later (Q56).

## 12. Out of scope for v1
- Just-in-time permissions (onboarding keeps current order).
- Agent behaviour changes beyond §2.3.

---

# Momo v3 — round 2 (grilled 8 Dec 2026, Q67–Q117, after first device test)

Reference: Adarsh's ChatGPT iOS screen recording (8 Dec). It is a reference for freshness, motion and better organisation
of what we already have — NOT a feature list to copy.

## A. Bugs from the device test
- Settings pages opened inside the chat; back went to chat. → Settings is its own screen stack (see F).
- Top bars of different heights; big boxy pages; too much spacing.
- "Open chat" did nothing during a running task. Momo Stop did not stop. Wake word did not start Momo.
- Payment history empty → show real error/empty state; check payment userId on backend.
- Accessibility toggle stuck "off" after the payment-app guard paused it.
- Giggle too long. Calm still animated. Voice "auto-reply on for X" did not pick a contact (now: choice list, Q113).

## B. Momo on screen
- Always present over other apps when "Momo over other apps" is on, in a small **resting** state (~30% size, dimmed),
  at his remembered spot. Tap → full size + mic open. One resting state everywhere: after a task, after a conversation
  ends, while auto-reply is on (green dot). (Q68, Q98)
- Accessibility-shortcut button → Momo with mic. Default position ~70% down the screen.
- Idle life (Q89): drops fall to the bottom edge; he walks along edges, sometimes climbs a side; max 3 tips/jokes/ideas
  a day, never while typing / video / game / call; none for 2 h after being ignored or swiped twice.
- Drop away (Q92/Q96): bottom strip is the drop zone. i-Beer glass of orange chutney behind him, sloshing with real phone
  tilt while held (visual only — tilt never drops him). Drop → glass tips, chutney spills, he slides off with the wave,
  bubbles + splash. Parting gift (Q95): one short line (tip/joke/wave) for ~2 s before leaving, not counted in the 3/day,
  no repeats until all used.
- Surprise drops (Q97): ~70% normal; else hang-and-wave, umbrella float, wave-surf; rare (1/30) bounce back "Arre nahi!"
  with own sound. Never the same surprise twice in a row. Variants are a list (easy to extend).
- Cards (Q106): Momo's own talk = dark theme card, white text, soft shadow, thin orange edge, readable on any app —
  including the live transcript while the user speaks. Auto-reply peeks = the target app's bubble (WhatsApp green /
  Telegram blue) with "To: name" and the real installed app icon (read from PackageManager at runtime). Main chip filled
  orange, others outlined.
- Status/activity uses Phosphor icons and coloured dots, never emojis (Q86).

## C. Talking to Momo
- Mid-task (Q90): related → steer current task; unrelated → queued, "Next: …" card, "Ye khatam karke karta hoon";
  urgent → pause current, run new, then "Pehle wala continue karun?". Decided by meaning (LLM), any language.
- Continuous conversation (Q91): after a task Momo offers at most one useful next step, mic stays open; ends on
  bye/bas/thank you (any language), 6 s silence, or when he has nothing useful; then resting state.
- Choices (Q113): follow-up questions show tappable options (in chat: inline list; over apps: buttons on his card) and the
  mic opens too — tap or say "pehla".
- Voice can change non-security settings (Momo level, sounds, auto-reply targets…). Security settings stay manual.
- Reopening a finished chat (Q117): Momo above the input asks "Aur koi kaam? Ya main chalun?" with mic open; bye → he
  goes. Never offers "Repeat" right after a task finishes.

## D. Stuck handling (Q102) — general, no app-specific rules
1. Compound action: "tap A then tap B" in one quick move without observing in between.
2. Screen info tells the LLM when a dialog/popup window is on top; the LLM decides.
3. A tap that changed nothing is reported plainly to the next step.
4. Only hard rule: screen unchanged after 3 actions → Momo card "Yahan atak gaya, aap madad karoge?", continue after.

## E. In-app (ChatGPT-style, our theme + Momo)
- One living Momo across the app (Q99): chat (above the input), Settings (avatar), drawer none. Overlay Momo hides while
  the app is open, returns when it leaves.
- Chat (Q104): user = rounded bubble right; Bhavishya = plain full-width text; task steps = thin collapsible "Working…"
  line; input pill (+, mic, send→stop); top bar: drawer, title (✏️ rename), new chat, ⋯; tighter spacing; ↓ scroll button.
- ⋯ menu (Q111): Rename, Pin, Find in chat, Share (export), Delete (red).
- Under each reply (Q112): Copy, Read aloud (Momo voice), Share, ⋯ (Retry, Report problem).
- Empty chat (Q115): "Kaise ho, {nickname}?" + 3 daily suggestion chips with icons; Upgrade pill for free users only.
- Finished-task card: time taken, steps, tokens, network quality (only at the end — nothing live while working).
- Sidebar (Q110): "Bhavishya" + search; rows Kaam, Auto-reply, Files; pinned + recent chats (blue dot = new);
  bottom: small orange "Chat" pill left, user photo right → Settings. Opening pushes the chat into a rounded card.
- Kaam: like ChatGPT Scheduled — Active/Paused/Done tabs, Recommended (Phosphor duotone icons, soft colour, no emojis),
  floating "New task" button. Auto-reply card at top.
- Invite: centre popup, code auto-copied, Momo pleading, code input.
- Play Store installs allowed with an approval card. Files section + 📎 attach (last).
- Writing card / editor: skipped (Q114).
- Motion (Q116): sidebar push, settings sheet rise, subpage push, stretchy overscroll, card grow/shrink, send→stop,
  ↓ button — 250–300 ms, one easing curve everywhere. Icons: Phosphor everywhere.

## F. Settings (Q103, Q107, Q109, Q100, Q93)
- Tum sheet removed; Settings is the single place. Opened from the sidebar photo. Back: page → Settings → where you came from.
- Top: round live-Momo avatar with a status bubble (Calm / Normal / Playful as tiny Momo faces), name, plan/Upgrade card;
  then Account, Momo, main group, Log out (red).
- ChatGPT look: round back/close button, centred title, one top-bar height, compact grouped cards with section labels,
  pure black (dark) / off-white (light), orange only for switches and main actions.
- Scrolling: Momo jumps out of the avatar to ~70% width and stays, showing one help line per page the first time
  (tap for more, voice works). Same once-per-screen guide rule on chat, Kaam, auto-reply setup, Plans (Q101).

## G. Build order (Q105)
1 bugs → 2 chat restyle + icons + motion → 3 resting Momo + glass drop → 4 mid-task + continuous talk → 5 settings + guide
→ 6 finished card, invite, Kaam → 7 stuck handling → 8 files. Checked by Adarsh in one go at the end. No commits by Claude.

---

# Momo v4 — round 3 (grilled 8 Dec 2026, Q118–Q139, after the second device test)

Decisions (supersede v3 where they differ):
- Q118 Old chat screen back (pre-8-Dec header with Momo's seat, old bubbles, Baat/Kaam tabs). Keep only: finished-task
  card, 📎 attach + Files, ⋯ menu (Rename, Pin, Find, Share, Delete), Phosphor icons. New sidebar + Settings stay.
- Q119/Q133 In the app: Momo in his old header seat, old size (~64dp), always big. Drag him → the chutney glass appears
  behind him automatically and sloshes with tilt; let go → he runs back up to his seat. Ideas/tips only in the app: he
  walks down, tells it, runs back up. No walking/climbing/tips outside the app.
- Q120/Q138 Outside the app: ONE Momo. Big while a task runs; when done he slides to the screen edge and tucks in
  half-hidden, small, like Android's accessibility button (right edge in Adarsh's screenshot; draggable along any edge;
  tap → big + mic). Moves above the keyboard when it opens; cards never cover the keyboard. Stop requesting Android's
  accessibility button (it showed a third "Momo"). Throwing him away outside keeps the chutney pour.
- Q122/Q134 After a task: one short line on the card ("Ho gaya: alarm 7 baje"), speaks one short sentence; confirmations
  shrink after ~1 s, readable answers after 2.5 s. Tap the tucked Momo to see the result again.
- Q123 Mic stays open after a task only when the AI ends with a real question; Momo stays big while listening; closes
  after 3 s silence. Otherwise new tasks only via "Hey Bhavishya" or a tap.
- Q124 Wake only on "Hey/Hi/OK Bhavishya" at the start; "Bhavishya app" mid-sentence and Momo's own voice ignored.
- Q125 Wake word works inside the app → the chat's mic.
- Q127 Remember the last task's person/app/chat for 15 min ("usko", "same person", "phir se bhejo"); short summary of the
  last task to the AI; several matching contacts → always ask.
- Q128 Groups: reply through the notification whenever possible; with no Reply button behave as now (open the app), no notice.
- Q129 Cards follow the theme (light theme → light card, dark → dark) with a stronger shadow and thin accent edge.
- Q130 The AI follows the user's decisions: legal personal tasks (e.g. medicine on 1mg/PharmEasy/Apollo) are never
  refused; prescription asked only when the app asks; still asks before paying, sending, deleting.
- Q131 Zip web apps (HTML/CSS/JS): unpack and run as a mini app inside Bhavishya (own screen, offline, no special
  permissions), "Add to home screen", listed in Files.
- Q136 Agent taps on Momo's spot: he visibly hops aside ~his width first, stays there.
- Q135/Q137 Voice, free, no added delay: Google returns 5 guesses, the AI picks inside its existing call; no "Suna" pause,
  no Gemini.
- Q139 On-phone word list, ~1 ms lookup, no network: app + contact names as Google hints; common mishearings of popular
  apps ("chai beti"→ChatGPT, "blank it"→Blinkit, Zepto, Swiggy, Zomato, PhonePe, Paytm…); words typed in Bhavishya's chat
  and the user's corrections (retyping a misheard task remembers the pair). Nothing read from other apps.
  Settings → Voice → "My words": see, add, edit and delete corrections, so it improves every day.

Bugs from the second test:
- Settings → Auto-reply → Add people opens outside Settings and lands in the chat → stay in Settings.
- Overlay Momo not hiding inside the Bhavishya app.
- Momo and his cards over the keyboard.
- "Open chat" on Momo's card does nothing.

# Files & zips — round 4 (grilled 8 Dec 2026, Q140–Q163)

Found causes (why Files "doesn't work"): only 📎 attachments were kept; stored in cacheDir (Android may clear it);
tap opens other apps (nothing happens without a PDF viewer); 📎 accepts only image/PDF; whatsapp_share is image-only;
no "Share to Bhavishya"; v3 Files is a bottom sheet over the chat with a weak grid.

Decisions:
- Q140 Files keeps a copy of everything going in/out of tasks: 📎 attachments, images Momo made (Meta AI, camera),
  every file Momo sent (line "Sent to Rahul · WhatsApp"), files shared in, unpacked zips. No agent screenshots.
  Each file links back to its chat.
- Q141 Move storage from cacheDir to filesDir; never auto-deleted.
- Q142/Q156 Files = full page (not a sheet over chat), slides in like new Settings, same design language (top bar,
  back arrow, dark rounded cards, Phosphor duotone, Momo tip once: "Jo bhi kaam me banta ya bhejta hun, sab yahan
  milega"). Search bar; chips All · Photos · PDFs · Mini apps · Other; photos grid, documents list; long-press
  multi-select → Share / Delete.
- Q157 Two views: Recent (default, Today / This week / Older, source line per file) and By chat (card per chat/task
  with its files; title → chat). Chips work in both.
- Q158 Mini apps as an icon row at the top of Files (zip's own icon, else coloured circle + first letter; same icon
  for the home-screen shortcut).
- Q143 In-app viewer: images (pinch zoom, swipe), PDF (android.graphics.pdf.PdfRenderer), text/CSV(table)/JSON
  reader; video & music → phone's player. Buttons: Share · Send with Momo · Delete · Go to chat.
- Q144 Real thumbnails in chat (image / PDF page 1) for your messages and Momo's finished-task card ("Rahul ko bheja").
- Q145 📎 accepts any file type; Bhavishya in Android share menu (ACTION_SEND / SEND_MULTIPLE).
- Q162 Shared-in file → new chat, file attached, "What's inside" card shown, Momo asks "Iska kya karun?"; typed or
  spoken text becomes the task with the file.
- Q146 Any file in one step: whatsapp_share takes any file (not just images); other apps via Android share intent
  targeted to that app, then the agent picks the person on screen.
- Q147 Code inspects, not the AI: every zip/file/folder inspected on arrival (types, counts, size, index.html), "What's
  inside" card with 1–3 buttons; AI gets a two-line summary; buttons run directly without the LLM.
- Q148 Buttons by content: web app → Run · Add to home screen; photos → album · Save to gallery · Send; PDFs/docs →
  list · Open · Send; music/video → Play · Save to phone; APK → unsafe warning, Install hands to Android installer
  (Momo never installs); code project → browse/read, Momo explains on request; mixed → folder browser per-file
  buttons; nested zips auto-unpacked (≤2 levels); password/broken → said plainly.
- Q149 📎 can also pick a whole folder (OpenDocumentTree), same inspection.
- Q150/Q155 Mini apps: internet allowed; phone features only by per-feature prompt like Play Store apps (camera, mic,
  location, file picker), answer remembered per app; never contacts, SMS, call logs, other files, or any bridge to
  Momo/agent. (WebView JS only — no downloaded native/dex code, Play policy.)
- Q151 Mini app keeps its storage between opens; same zip again → replace version, keep data, show "Updated".
- Q159 Mini app screen: full screen + thin top bar (name, ✕, ⋯: Reload · Add to home screen · Share zip · Delete);
  home-screen shortcut opens the app directly; back goes back inside the app first.
- Q152 Limits: ≤200 MB unpacked, ≤2000 files, block path traversal, "Ye zip bahut bada hai" instead of hanging.
- Q153 Questions about a PDF: render first 3 pages to images for the model (existing vision path); longer → ask pages.
- Q160 Delete in Files removes only Bhavishya's copy ("Bhavishya se hatega, gallery me rahega").
- Q161 Agent tool to open/inspect a file by path (same inspection + same buttons) for "Downloads wala zip chala do".
- Q163 Settings → "Files: N MB" → Older than 3 months / Older than 1 year / Everything except mini apps. Never automatic.

Status (8 Dec 2026): v4 + Files & zips implemented in code (not yet built). Q131's "offline, no special permissions" is
replaced by Q150/Q155 (internet allowed, phone features only after asking). QA: QA_CHECKLIST.md W1–W27, F1–F15.

# Session-test fixes — round 5 (grilled 8 Dec 2026, Q164–Q177, after the 2–3 hour recorded test session_20261208_1115)

Findings from the session log that drove this round:
- Tapping the tucked Momo did nothing, and his menu's "Open chat" did nothing: `MomoOverlay.onTap/onAction/extraMenu`
  are wired only in `FloatingCircleManager.show()`, which nothing calls (dead since before v3). Fix: wire them
  idempotently whenever Momo is drawn.
- YouTube Shorts search looped 47 rounds / 1,160,620 tokens (voice-search mic tapped, screen unreadable, Enter failed,
  Play Store page mistaken for YouTube) until cancelled by hand.
- Every task costs 16–25k tokens even at 1 round (large prompt) → every avoidable AI round is slow and costly.
- Camera lens flip failed → 6 hand-driven rounds, 91k tokens; "photo dekh ke batao" used a screenshot, not the photo.
- Keyboard top flips 958↔994 px every few seconds → Momo jitters.
- Several "मैं समझा!" text-only replies to instructions, with no action.
- Google TTS process spams "Invalid buffer" (~190 lines/s) from before the session started — not Bhavishya.

Decisions:
- Q164 Tap on tucked Momo = exactly the "Hey Bhavishya" pipeline (glow, chime, big Momo, mic; mid-task it stops the
  task and listens, like the wake word). Plus the callback-wiring fix so menu Open chat / Stop / Hide work.
- Q165 Momo follows the keyboard only when its top moves by more than 48dp (suggestion strip ignored).
- Q166 Short confirmations leave after ~1.2 s. Lists, more than one sentence, or anything to read stay as a card
  until tapped/swiped away or 12 s (user: 10–15 s, not 30). Card shows up to 5 list rows and always an "Open chat"
  button. Tapping Momo within 10 min still brings the last result back.
- Q167 Ad skip is fully automatic — the user never touches the screen. After play_media starts something, code watches
  that app for 5 min and taps any "Skip / Skip ad / विज्ञापन छोड़ें"-type button as soon as it is tappable; no AI.
  Matching is by button text, not by app. (Unskippable ads: see Q178.)
- Q168 WhatsApp images. Send: "photo bhejo X ko" = latest photo in Files / the photo just taken, via whatsapp_share
  file_path; never a screenshot instead of a photo. Read: new tool opens the chat, opens the last N (default 3) images
  full screen, saves each to Files as "Received", sends them to the vision model.
- Q169 Groups are auto-reply targets like contacts, matched by group name in the notification. Saved contacts and
  groups are answered from the notification reply box (WhatsApp never opens). A number-only (unsaved) sender, or a
  notification with no reply box, opens WhatsApp.
- Q170 Transcription stays on Google's recognizer; improve the input: (1) transient exclusive audio focus while
  listening (music pauses/ducks, resumes after), (2) mic opens ~300 ms after Momo stops speaking, (3) AEC + NS + AGC on
  our own wake-word AudioRecord, (4) one quiet retry after recognizer error 7/11. No new speech engine.
- Q171 take_photo is code, not UI driving: in-app CameraX capture, lens by parameter (front/back can't fail), small
  preview with 3-2-1 countdown, photo saved to Files; the AI looks only if the request needs it. 0 AI rounds.
- Q172 send_message is code-first: number → open chat by link; group/name → WhatsApp search; matcher ignores
  "group/grp" and case ("Momo Testing Group" = "momo testing") when one strong match; several close matches → Momo asks
  with buttons (not the AI); code types and sends. Removes the "Open chat shortcut shows chat list first" problem.
- Q173 (changed by the user during build) A task that is working is never cut short — order flows must not break.
  It stops early only when it is getting nowhere: same screens repeating (StuckDetector), 3 actions in a row that
  changed nothing, or the screen unreadable twice in a row; Momo then says in one line what blocked it (with the app's
  name), no question. Backstop: the user's own token budget (Settings → Budget) when set, else 1.2M tokens; and 60
  rounds. Also from the log: open_app takes an optional query (Android search intent → the app's results in one
  step), input_text takes submit=true (keyboard search/send key), and "enter" uses the keyboard action instead of the
  shell `input keyevent` that always failed.
- Q174 Locked PDFs: viewer shows "This PDF is locked" + password box (Android 15+ PdfRenderer LoadParams; older →
  "Open with another app"); password saved on the phone per file, never sent to the AI; Aadhaar hint when the filename
  has "aadhaar". Momo also says one short line about it (user: autopilot, but keep the user told — trust first).
- Q175 Correction: Play Store was signed in. Real story: "mujhe cough hai" → Google search → medicine options →
  asked the user → added to cart → stopped at the shop's own login. Follow-ups in round 6 (login by phone + OTP).
- Q176 Order follow-through: if the words asked to get it ("mangwa do / order karo / le aao") the agent goes straight on
  after research; if only "kaun si dawa", it answers + one "Mangwa doon?" button. Always stop before paying.
- Q176b Translations: every new user-facing string in all 3 locales (values, values-hi, values-b+hi+Latn) — no
  English-only leftovers.
- Q177 An instruction ("ab se consent kam poochho") becomes a saved standing rule, confirmed in one line; an action
  request must start with a tool, not a paragraph; "मैं समझा!" openers banned.


## Round 6 (Q178–Q186)
- Q178 Unskippable ad (screen shows "Ad"/"Sponsored"/"विज्ञापन" and no Skip): mute media volume during the ad, restore
  it when the ad ends; Momo says once, short, "ad chal raha hai, awaaz band ki".
- Q179 Aadhaar PDFs open by themselves: Momo asks name + birth year once (saved on the phone only), builds the password
  (first 4 letters of name in CAPS + birth year), opens the PDF and says "Aadhaar khol diya". Other locked PDFs →
  password box (Q174).
- Q180 Logins: agent fills the user's own phone number (saved once on the phone); OTP read from the SMS notification by
  code (existing notification access, no SMS permission) and filled by code. The OTP never goes to the AI. Momo says
  "OTP aaya, bhar diya".
- Q181 Continue wherever the cart is (same website or app); install the app from Play Store only when the site says the
  order must be placed in the app.
- Q182 Before paying: one confirmation (item, total, address) by voice "haan" or tap. NOT Cash on Delivery by default;
  the AI may ask the user about COD and use it if the user says yes. UPI PIN is always typed by the user.
- Q185 Delivery address: the one already saved in the shop; else the one saved once in Bhavishya.
- Q186 tools/qa/check_strings.py fails when any key is missing in one of the 3 locales; Momo/AI replies always in the
  app language.

## Round 7 (Q183–Q190)
- Q183 Fewer questions: the agent picks by itself (most common, good rating, fair price), says in one line what it
  picked, and asks at most once per task — only before paying, sending to a new person, or deleting. The user never
  has to say "urgent".
- Q184 Medicine: only common no-prescription medicines are ordered by the agent, with one short line "3 din mein theek
  na ho to doctor ko dikhana"; prescription-only medicines → says first that a prescription is needed.
- Q187 Confirm card has "Online pay karo" (shop's saved method, else UPI) and "Cash on Delivery"; a plain spoken "haan"
  = online. COD only when the user picks it.
- Q188 Settings → General → "Mere details": phone number, name, birth year, address — stored on the phone only. When
  something is needed and empty, Momo asks once by voice at that moment, saves it, and carries on.
- Q189 (user changed it) The AI DOES see the user's details (number, name, address) and the OTP and can type them
  itself. Reason: every app/site shows addresses and fields differently, so tool calls alone can't be relied on. Code
  helpers (fill-my-number, latest OTP) exist as a help, not as the only path.
- Q190 (user changed it) OTP stays with the AI: code watches SMS notifications and hands the newest OTP to the AI; the AI
  types it, and if it expired or didn't come, the AI presses Resend and uses the new one. No hard 60-second stop;
  the Q173 runaway guard still applies.

## What the on-phone trace added (pulled after round 7)
- Medicine (14:15–14:23): the AI found Benadryl, put it in the 1mg cart, then refused the login 6 times ("security
  policy") — the prompt itself said "Login: do not proceed, notify the user". Fixed by Rules 4/17 + ActionClaimGuard.
- VoiceWords picked worse guesses ("Spotify pay" over "Spotify per", "Tere pay kar dun") because "pay" from app names
  counted as a known word. Short Hinglish words and generic app-name parts no longer decide.
- An auto-reply answered "📷 Sent a photo" with "What's in the photo?" — it can't see notification images yet (later).
- "enter" never worked: an app can't run `input keyevent`; now the keyboard action on the focused field.

Status (8 Dec 2026, evening): rounds 5–7 implemented in code, not built yet. QA: QA_CHECKLIST.md R1–R16.

## Session-trace fixes, night of 8 Dec (done while the user was away — not grilled)
- Media controls are checked, not assumed (session trace 12:05: "pause karo" answered "paused" twice while Spotify
  kept playing; 14:04: "gane bajao" answered "gana baj raha hai" after a bare play key). `play_media` pause / resume /
  play-with-no-song now ask the players' media sessions directly and report success only when the sound really
  stopped or started; next / previous say the new title when the player reports one. On failure the tool tells the AI
  what to do instead (tap pause on screen / pick a song itself, per Q183).
- Static review of the unbuilt rounds 5–7 code (no Gradle/Android SDK in Claude's sandbox): manifest classes, R.*
  resources, project imports, named arguments and Object.function arities all resolve; check_strings.py passes.
  A real compile is still needed on the Mac.
- Left open for the user (not changed):
  - 13:50 "Failed to connect to 127.0.0.1:3000": that is the `debug` build's backend address; test with the `live`
    build (assembleLive) unless a local backend is running.
- Reel "download kr k save kr do" (13:58): the AI DID download it (turbosave site in Chrome, 3.94 MB, round 9), then
  failed to save it: `open_file save_gallery` only took photos and reported "Saved 0 photo(s)" as success, and the
  Chrome download was invisible to Bhavishya (no All files access). Fixed: save_gallery takes videos too (Movies/
  Bhavishya) and fails honestly when nothing was saved; "file not found" now tells the AI the generic way round
  (open the download from Chrome's notification/Downloads → Share → Bhavishya). The user later said the real wish was
  "Instagram pe autoscroll on kar do" — no app-specific code (generic harness rule); the agent does it on screen.

# Sidebar, What's new & versioning — round 8 (grilled 8 Dec 2026, Q191–Q200)
- Q191 Sidebar header: the "Bhavishya" line goes; a big Momo header instead — live Momo (face follows his mood), his
  name (from Settings), a small line "Aapka phone agent", and a status pill. Small round Search and Settings buttons
  in the header's top-right corner.
- Q192 Status pill: green "Online" when internet and accessibility are both on; orange "Kaam chal raha hai" while a
  task runs; red "Setup adhoora" when accessibility or the overlay is off (tap → Permissions page). Tap the green
  pill → Momo's settings page.
- Q193 One rounded card with only features that really exist: Kaam, Auto-reply, Files. Memory / Mood / Activity Log
  etc. appear only once those features exist — nothing fake. User's note: take the feeling of the reference
  screenshot, never a copy of it; it must look professional and our own.
- Q194 Header and the Kaam / Auto-reply / Files card stay fixed at the top; only the chats scroll in the middle; the
  "Naya kya hai" card and the Chat button + photo row stay fixed at the bottom. Closing the card gives its space to
  the chats.
- Q195 "Naya kya hai" card (like the reference's "Agent Features", our way): "NEW" badge, title "v0.8.0 mein naya",
  3–4 lines each with a Phosphor icon and ✓ (no emojis, Q86), happy Momo on the right, × in the corner. Tap → a full
  "Naya kya hai" page listing every version.
- Q196 The card comes back on every new version (versionCode changes), not on every build. Debug builds get Settings →
  Help → "Naya kya hai dobara dikhao".
- Q197 Versioning: this batch (Files, Momo v4, session fixes) = 0.8.0 (code 30). Small fixes → 0.8.1, new features →
  0.9.0; versionCode +1 every release. Repo: CHANGELOG.md with date and full list per version. App:
  assets/whats_new.json with 3–4 highlights per version in all 3 languages. Settings → Help → Version:
  "v0.8.0 (30) · 8 Dec 2026 · abc1234" (git hash).
- Q198 Whoever ships features updates CHANGELOG.md and whats_new.json, in plain words, all 3 languages. Rule written in
  CLAUDE.md.
- Q199 Bottom row unchanged: Chat button + your photo (→ Settings). No Sleep Mode / Usage Stats / Feedback / Logout
  (Logout and Usage are already in Settings).
- Q200 The v0.8.0 card's 4 lines: (1) Files: all photos, PDFs, zips in one place; locked Aadhaar opens too. (2) Order
  end to end: medicine or things; Momo does login and OTP, asks before paying. (3) Own camera and ad skip. (4) Tap Momo
  and speak = same as "Hey Bhavishya". The full list (WhatsApp photos, group auto-reply, Mere details, My rules,
  better listening, …) lives on the What's new page and in CHANGELOG.md.

# + button, pattal, Momo reacting — round 9 (grilled 8 Dec 2026, Q201–Q208)
- Q201 The ⋯ in the chat header goes. A round "+" button left of the message box, same style as the send arrow; the
  paperclip merges into it. "+" opens a bottom sheet with three parts — Jodo: Photo or file · Camera · Poora folder;
  Momo se karwao: Photo lo · Gaana bajao · Auto-reply · Files (tap writes a starter like "Gaana bajao: " into the box);
  Yeh chat: Dhoondo · Naam badlo · Pin · Share · Delete (red). Header keeps only Momo's seat and your photo.
- Q202 (user changed it) Holding Momo shows a silver-foil round pattal (not the beer-like glass) with a small chutney
  katori on its rim; tilting the phone moves only the katori's chutney. ONLY inside the app.
- Q203 + Q207 (user changed it) Outside the app nothing changes for now: today's outside drag/drop behaviour stays.
  Pattal and the spill outside may come later once the in-app version has proved itself. Inside the app, dropping
  Momo makes him run back to his seat as before.
- Q204 In the app Momo reacts in 1–2 s, never blocking the chat: file/photo attached → leans in ("Kya hai ye?"); photo
  taken → wink + flash; music playing → head nod + notes; ad skipped → little kick; money question → holds his
  shield; new rule saved → nods and writes in a tiny diary; OTP filled → "shh"; task done → ding + joy; error → sniff.
- Q208 (user's version of Q204 outside) The same reactions outside the app ONLY while Momo is big (task running or
  listening), with his card. Nothing while he is tucked.
- Q205 Inside the app Momo is livelier (the "max 3 tips a day, no walking" rules stay for outside only): looks toward
  the keyboard while you type, eyes move while a long answer is read, now and then stretches or tastes the chutney in
  an empty chat; on a new version walks down once by himself to show "Naya kya hai"; ideas only from real features
  (Files, Mere details, My rules, auto-reply), more than 3 a day allowed but at least 10 minutes apart.
- Q206 Settings "Calm" keeps him quiet in the app too: small reactions, no sounds, one idea a day. "Normal" and
  "Playful" get everything above. The setting tunes him; the rules never switch him off.

Status (8 Dec 2026, night): rounds 8 and 9 in code, not built yet (no Android SDK in Claude's sandbox; static checks
pass). Done: Q191–Q202, Q204, Q206, Q208, and of Q205 the What's new pointer, the stretch in an empty chat and the
10-minute idea gap. Not done yet: Q205 eyes moving while a long answer is read, and limiting in-app ideas to the real
features list (MomoIdeas still offers its existing ideas). Outside, reactions are the face only (no badge/line/sound).
QA: QA_CHECKLIST.md SB1–SB6, PL1–PL2, PT1, RX1–RX4.

# WhatsApp photos, permissions, urgent alarm, layout — round 10 (grilled 8 Dec 2026 night, Q209–)
Root causes found in the code (before any change):
- Photos went as text: the prompt's "Skill: Send Message" maps every "bhejo" to send_message (text only, "follow its
  steps exactly"); and whatsapp_share drives WhatsApp by English labels ("Camera", "Gallery", "Photo, date …") and picks
  the gallery tile by clock time — it fails on Hindi WhatsApp / 24-hour clocks, and the AI then falls back to text.
- Permissions: no central check. Without Contacts access ContactResolver silently returns nothing → "contact not found"
  instead of "permission missing"; the prompt even says never ask for contacts permission. Same pattern for storage,
  camera, notification access (OTP, auto-reply), location: tools fail late with the wrong reason and the AI improvises.
- Urgent alarm: AutoReplyManager.URGENT_TALK has everyday words (jaldi, turant, zaroori, call karo, phone karo) → any of
  them = no auto-reply + an alarm notification.
- Settings starts low: BaseActivity pads the root by the status bar AND MomoSettings pads WindowInsets.systemBars →
  the status-bar gap twice. View-based screens pad only the top, not the navigation bar (Android 15+ edge-to-edge).

Decisions:
- Q209 One tool sends everything: send_message gets file_path / image_path (with the message as caption). Photos go
  through Android's share straight into the chat (number known → that chat directly; only a name → WhatsApp's "Send
  to" search), not by finding a gallery tile by time; "sent" only once the chat shows it. The prompt's Send Message
  skill says: a photo or file → send it with file_path, never text instead of it.
- Q211 (user) Urgent is decided by meaning (intent), not by keywords: words like urgent / asap / jaldi are only a trigger
  to check the intent. Only a real urgent intent raises the popup/alarm; everything else gets the normal auto-reply.
- Q210 One permission gate for every tool: each tool declares what it needs (Contacts, Camera, Storage/All files,
  Notification access, Mic, Location, Overlay, Accessibility); ToolRegistry checks before running it. Missing → Momo asks
  at that moment ("Contacts ki permission chahiye, de doon?" · Do / Rehne do) → Android's permission dialog → on yes the
  same tool runs again and the task carries on. Declined or no answer in 60 s → the AI gets the real reason ("user did
  not give contacts permission") and takes another route or says so in one line; it never assumes. The prompt line
  "never ask for contacts permission" goes. Settings → Permissions shows, per permission, which jobs need it.
- Q212 Urgent check: trigger words (urgent, asap, jaldi, turant, zaroori, call karo, hospital, accident …) or a burst of
  more than 8 messages only start the check; without them, the normal auto-reply. The same AI call that writes the
  auto-reply also answers "urgent: yes/no" with a one-line reason (no extra call). Urgent = someone's life or health at
  risk (accident, hospital, ambulance), police, "call right now, something happened". "Jaldi bata", "zaroori kaam hai",
  "paise kab dega", "call kar lena" are not urgent → normal auto-reply. Truly urgent → the auto-reply still goes
  ("abhi phone pe nahi hoon, unhe bata diya hai, jaldi call karenge") AND the popup + alarm. Not sure → only a normal
  notification, no alarm.
- Q213 Layout across the app: every screen edge-to-edge, system bars counted once. BaseActivity no longer pads Compose
  screens (Settings' double gap goes); view-based screens (Plans, Refer, Voice settings, Shake, Theme, Web, Channel
  config, Guide) get the navigation-bar padding at the bottom too. Same top bar everywhere (round back button, centred
  title, Chrome.TopBarHeight). QA gets a per-screen check (title right under the status bar; last button above the
  gesture bar).
- User, after Q213: build it now, no more questions.

Status (8 Dec 2026, late night): round 10 in code, not built yet; static checks pass.
- Q209: send_message takes file_path ("last" = image just made/taken) and hands photos/files to whatsapp_share, which now
  sends photos like any file through Android's share: saved number → WhatsApp "jid" share straight into that chat;
  otherwise "Send to…" → search (English or Hindi label / view id) → Send (any language) → chat verified. The gallery-tile
  route is no longer used for sending. Prompt rules 18/20, the tool list and the Send Message skill updated.
- Q210: tool/ToolAccess.kt (the whole needs table) + tool/PermissionAskActivity.kt; ToolRegistry runs ToolAccess.ensure
  before every tool. Needs: Accessibility for screen tools; Notification access for read_otp, get_notifications,
  auto_reply on; Contacts for a phone call or dial to a name. Storage (All files) stays a hint in open_file, not a gate.
- Q212: AutoReplyManager — trigger words / >8 messages only add the URGENT check to the reply call; only "URGENT: yes"
  raises the popup + alarm, and the auto-reply still goes.
- Q213: BaseActivity skips Compose roots and pads the navigation bar on Android 15+. Not done yet: one shared top bar
  for the old view screens (they keep their own toolbars).
QA: QA_CHECKLIST.md WA1–WA3, PM1–PM4, UR1–UR2, LY1–LY2.
- Q214 (user: "kro implement") auto_reply asks for contacts only when the name matches no recent chat and contacts
  can't be read; then it looks again. Groups and recent chats work without contacts as before. Declined → auto-reply
  is still set with the name as said, and the AI is told it may not match, to say so in one line (no silent success).
- Q215 "Meta AI se image bana ke Adarsh ko text ke saath bhejo" → image made, only text sent. Causes in code: (1) the
  made image is found in the gallery only with All files access and only if its file time is new — WhatsApp's Save can
  keep an old time → "could not be identified" → no path → the AI sent the text alone; (2) Save was found by the English
  label only; (3) meta_ai_image told the AI "next call whatsapp_share" while the Send Message skill says send_message
  (old build: text only). Fixed: gallery row found by MediaStore DATE_ADDED; Save in English/Hindi/view id; the result
  says send_message with file_path=<path> + the text as message; Files access asked first through the gate (Q210).
- Q216 (user) Every permission a task needs is asked by Momo at that moment, in the app and outside it. The gate now
  covers: Accessibility (screen tools), Notification access (OTP, notifications, auto-reply), Contacts (call/dial to a
  name; auto-reply when the name isn't in recent chats), Files (Meta AI image to send on), Camera (take_photo),
  Notifications (auto-reply alerts, reminders — soft: the tool still runs if declined). Inside the app the question
  shows in the chat even without the overlay (askBlocking now allows it when a Bhavishya screen is on top); outside with
  no overlay, the same question comes as a high-priority notification that opens the right dialog/settings, and the
  task waits up to 60 s for the switch. Mic is asked by the voice screen itself; Overlay and Battery stay in setup.

Deep review (8 Dec 2026, 23:50) of everything changed today — found and fixed:
- whatsapp_share jid fast path: if Send was tapped but the chat wasn't confirmed it fell back to the share screen →
  could send twice. Now it stops with "check before sending again".
- Send button / yes-answer matching used \b, which is unreliable for Hindi words → plain word checks.
- "Send to…" search used the raw name ("Momo Testing Group") → now WhatsAppFinder.clean like the chat search.
- Urgent check: the "URGENT: yes/no" line was only removed when it was the very first line → it could reach the chat.
  Now removed wherever it appears; the burst trigger is counted from the joined messages (no name-key mismatch).
- Permission gate: never blocks the main thread; a "Rehne do" is remembered 5 min so one task doesn't ask on every
  step; "app in front" now means the chat screen is showing (where the question appears inline), not any helper screen.
Verified statically: every R.* resource exists, manifest classes exist, project imports resolve, named arguments match,
brace/paren balance in every changed file, strings in all 3 languages, XML and whats_new.json parse.
Not verifiable here: Kotlin/Java compilation and on-phone behaviour (no Android SDK / device in Claude's sandbox).

# Wake word over music — round 11 (9 Dec 2026, Q217–)
Root causes (code + assets/wakeword/README.md): (1) the start-of-sentence loudness check reads a song's beat/vocals as
"talking before the phrase" → wake_ignored mid-sentence; (2) the platform AEC on VOICE_COMMUNICATION is often inactive
outside call mode, so the song isn't really removed; (3) the KWS head was trained only on TTS voices with noise down to
5 dB SNR — a speaker next to the mic is ~0 to −5 dB; (4) the mic restarted on every short sound (300 ms poll), blanking
the model for 1–3 s.
- Q217 Pipeline AEC → KWS. No VAD model (user): its jobs are covered — CPU is already low, and "mid-sentence"
  look-alikes are taught to the KWS as hard negatives; the loudness check stays only in a quiet room.
- Q218 Playback capture (a real reference for other apps' music) NOT now: a consent prompt every app start, a
  recording icon, some apps block it. Revisit as a Settings switch only if AEC + retrained KWS are not enough.
- Done in code: musicMode (speaker playing) skips the loudness check and uses the Sensitive preset (0.95 · 2 hops)
  unless Momo himself is speaking; the mic switches mode only after a playback change lasts 2 s; trace events
  wake_mic (source, aec, ns) and wake_detected (score, music, aec, threshold, hops).
- Next: Momo's own-voice AEC in Kotlin (our TTS as reference, no native lib); a debug "Wake word samples" recorder;
  retraining the 2.3 MB head with real voices + songs with vocals at 0…−5 dB (needs the user's recordings and a Mac).
- Q219 (user: "main on kar dunga recording") No separate clip screen: one ON/OFF switch in Settings → Voice (debug
  builds only). While on, the wake-word engine also saves exactly what its mic hears (16 kHz mono, after AEC) as 1-minute
  WAVs + a .jsonl per 80 ms hop (score, music, aec) in files/wake_samples; a detection is only noted (wake_sample_hit),
  the voice screen does not open, so "Hey Bhavishya" can be said again and again. Off after 30 min; "Recordings mita
  do" deletes them; never uploaded; tools/qa/test_session.sh stop copies them to the Mac. Needs "Hey Bhavishya" ON and
  the screen on/unlocked (the engine only listens then).
- Q220 First recording (29 min, 9 Dec 01:04–01:33): with music the wake mic (VOICE_COMMUNICATION + AEC + NS) was
  near-silent — median level 0, p90 5–93 in 4 of 6 music files — so the song AND the user's voice were removed: 1
  detection in ~6 music minutes. In quiet, 67 score peaks ≥ 0.5 but ~12–16 detections (many 0.8–0.95): real voices
  score lower than the TTS-trained head. → "Mic mode test" (debug, Settings → Voice): 1 min each in call+AEC+NS,
  call+AEC without NS, plain mic; file names carry _test-<mode>; the winner becomes the music-time default.
- Q221 Mic mode test result (9 Dec 02:05–02:08, HMD Vibe2, song at ~70 %): this phone has NO NoiseSuppressor
  (ns=null everywhere), so modes 1 and 2 are the same mic. Call+AEC: the song is mostly removed (median level 0) and
  the voice survives (12 speech bursts in 34 s) but the model scores it low (one peak 0.97, rest ≤ 0.3). Plain mic: the
  song dominates (median 5,746, no speech bursts), scores ≤ 0.03. After the song stopped, plain mic woke at 0.988/0.989.
  Decision: keep VOICE_COMMUNICATION + AEC while music plays (already the default); the fix is retraining the head on
  this AEC-processed audio (the recorder captures exactly that).
- Q222 (user: wake word retrained) The head was fine-tuned on the real recordings (43 min, 84 labelled phrases,
  scripts/wakeword/real_*.py, numpy + onnxruntime only). Held-out files, balanced preset: music 2/4 (was 0/4), quiet
  11/19 (was 0/19), 1 false wake in ~10 min. Old head kept at scripts/wakeword/real/hey_bhavishya_old.onnx.

## Round 12: one look for the whole app — 9 Dec (user: "poori app me ux theek kro", then "apne hisab se end to end")

- Q223 Sidebar: the top-right ⚙ is removed (it duplicated the photo at the bottom). Settings = your photo, which now
  wears a small gear badge so it is still findable. Header keeps only 🔍. Unread-chat dot uses the theme accent
  instead of a stray blue; search field aligned with the features card (12 dp).
- Q224 One look everywhere:
  - The old View screens (Shake to talk, Voice settings, Plans, Referral, Channels, Theme, Web) use CommonToolbar,
    which now looks like the Compose top bar: 56 dp, page colour behind (no darker toolbar band), round soft disc
    behind ←, Phosphor arrow, 17 sp medium centred title. Their status bar = page colour.
  - Their cards and buttons: no grey borders; cards are the same soft filled panel as Compose (aiBubble, ≥16 dp
    corners); grey-outlined buttons become soft filled pills (surface2); an accent border still means "selected".
  - One semantic palette in Chrome.kt: Danger (#E0565B), Success (#2EAA5E), Warning (#E38A1E). Two different reds
    and three greens across Settings, chat, Files and the sidebar were replaced by these.
  - Settings home: "Account" and "Customise Momo" are one card (two one-row cards made the page look busier).

## Round 13: Spotify plays the wrong song / gives up / the model wanders — 9 Dec (session 05:40)

- Q225 What the session showed: "Kharch Karod" was heard as "Karachi Karan Aujla slow version"; Spotify's own
  playFromSearch can start a different song, which counted as success (only "is Spotify making sound" was checked);
  the fallback tapped "More options for song Kharch Karod (Slow)" (the ⋯ button, whose text contains the song name),
  so nothing played; the error then told the model to tap the row itself → tap_node n36, n13 … (wandering, ~48k tokens).
  Fix (PlayMediaTool):
  - Every "it plays" is checked against the query: at least half of the identifying words (fillers like song/gaana/
    play/version dropped; one word is enough for 1–2 word queries; slow≈slowed) must be in the player's title + artist.
    A wrong song is not success (trace media_wrong_song).
  - Result rows: buttons next to a row (More options, Add to, Download, Share, Go to, Like …) are never tapped; rows
    are ranked by how many query words they contain; if the first row does not start the right song, the next one is
    tried (max 2).
  - On failure the wrong song (if one started) is paused, and the model is told NOT to tap around the app but to tell
    the user in one line and offer a retry. Prompt: exact song name + artist in query, fix obvious mishearings, one call.
- Q226 Spotify fails → Momo says so in one line and offers YouTube; switches only on "haan" (recommended default,
  user did not object).
- Q227 (user: "aur fast kr skte hain, faltu ke clicks marta hai") Spotify route rewritten: no more playFromSearch
  (it starts wrong songs) and no "Songs" chip / blind Play taps. Open spotify:search:<query> → wait for results →
  tap the best SONG row (most query words; songs before artist/album/playlist rows) → check the right song plays
  (4 s). If the tap opened a page, press that page's Play once; Back only if the results screen was left; second-best
  row once. Old Spotify without spotify:search: → one standard play-from-search. Old route ~16–22 s; target 4–6 s.
  resumeLoaded wait 4 → 2.5 s. YouTube Music keeps the old route.
- Q228 Artist-only requests: open question to the user (A = first matching song, current code; B = artist page →
  Shuffle play; suggested mix: song name → A, artist only → B; depends on Spotify Free vs Premium).
- Q229 (user: "agar galat hua to dhund kr shi bhi kr de?") Verification stays in code (media session title/artist,
  ~0.5 s, no tokens). New: when Spotify fails, the error lists up to 5 result titles the app showed; the model may call
  play_media ONE more time with a title that is clearly what the user meant (fixes misheard names, e.g. "Karachi" →
  "Kharch Karod"). A second failure within 90 s gets no retry offer: Momo asks for the name again. No change at all
  when the first try works.
- Q230 (user: "transcribe ka issue thoda idhar udhar kr deta hai, handle kro") Song names and speech recognition:
  - Matching by sound: new Phonetic.kt (Devanagari → Latin, kh→k, bh→b, ch→c …, vowels after the first letter
    dropped). play_media counts a word as matching when it sounds the same: "Karachi" ~ "Kharch", "करण औजला" ~
    "Karan Aujla", "केसरिया" ~ "Kesariya". Word splitting keeps Hindi vowel signs, so Devanagari queries work.
  - The phone learns music: every song that really played (title + artist from the player, never our query) is
    remembered (last 150) and given to Google's recogniser as words to listen for, and VoiceWords.pick prefers the
    guess that contains them. Second time "Kharch Karod" is heard right.
  - Prompt: query in Latin letters, as the song is officially titled, mishearings fixed. Existing: the other 4
    recogniser guesses already reach the AI (VoiceWords.promptSection); Q229's one retry with real result titles.

## Round 14: DhVaani voice silent — 9 Dec
- Q231 Log: `DhVaani: synthesize: chars=8 audioMs=1205 tookMs=66473` — "Namaste!" (1.2 s) took 66 s on the HMD Vibe2:
  ~55× slower than speech, so "Play sample" stayed silent with no message (the tokens list does include Latin letters,
  so Hinglish text was not the cause). Fix (VoiceTts/DhVaani): the measured slowness is saved; above 6× real time the
  phone voice speaks at once (one toast says why); otherwise a 12 s watchdog hands the text to the phone voice if
  DhVaani has not made a sound, and marks it too slow. Selecting DhVaani again re-measures. DhVaani stays debug-only.
- Q233 (user: "iska fast kaise bna skte, cpu core badhana") First speed-ups, then measure: XNNPACK execution
  provider (4 threads; plain CPU fallback if a model won't take it), full graph optimisation, model loaded in the
  background when DhVaani is selected (first reply no longer pays the load), load time excluded from the slowness
  measure, a cold-start watchdog does not mark "too slow". The log now splits encoder / decoder (8 steps, prompt vs
  text frames) / vocoder time. Next levers, chosen from that split: shorter reference sentence (the decoder works on
  the whole reference every step — ~5–8 s of prompt for 1.2 s of speech), 8 → 4–6 steps, whole reply in one pass.
- Q234 Log 9 Dec 14:35/14:37: load 9.0 s (threads 4); "Play sample" was pressed while the model was still loading, so
  the 12 s watchdog gave the sample to the phone voice before any synthesis finished — no speed measured. Now warm-up
  (on select) loads the model AND synthesises "नमस्ते।" silently once, logging the encoder/decoder/vocoder split and
  setting the slowness, before anyone waits for a reply.
- Q235 (user: "elevenlabs main voice id daal sakte hai? nahi to add karo") Before: the voice was fixed to George
  (the code stored a voice field but nothing let you change it). Now Settings → Voice → (ElevenLabs card) "ElevenLabs
  voice": paste any voice ID from ElevenLabs → Voices, incl. your own cloned voice → "Use this voice" speaks the test
  line with it using the saved key and keeps it only if that worked (error shown otherwise); "Back to the default
  voice" returns to George. A new ElevenLabs key keeps the chosen voice. Stored encrypted with the key.
- Q236–Q237 DhVaani speed-up plan (short reference, fewer steps, cached lines) and "one Indian voice" options were
  discussed; the user asked for a male voice → Piper hi_IN-rohan-medium chosen for a test.
- Q238 Piper speed on the HMD Vibe2 (debug "Piper speed test", Settings → Voice → Voice; onnxruntime already in the
  app, random phoneme ids of realistic length, nothing played): load 2.1 s; 1.8 s audio in 0.54 s (0.30×), 3.6 s in
  1.03 s (0.29×), 5.6 s in 1.55 s (0.28×) — ~3.5× faster than speech, ~190× faster than DhVaani (55×). Sentence by
  sentence the first sound would come ~0.5 s after the text. Piper wants text in the language's own script (Hindi in
  Devanagari, phonemised by espeak-ng); Roman Hinglish would be read with English rules.

## Round 15: one voice language + Piper replaces DhVaani — 9 Dec
- Q239 (user: "implement kro, saari languages ki list do, TTS lang = STT lang, DhVaani comment kr do"):
  - **Voice language** (Settings → Voice → Voice, top card): Auto (as before), Hindi, English (India), Marathi,
    Bengali, Gujarati, Punjabi, Odia, Tamil, Telugu, Kannada, Malayalam, Nepali, Urdu. The choice sets Google speech
    recognition (both mics: Momo's and the chat's), the phone voice's language, and the prompt ("reply in <language>,
    in its own script; English words and names in that script too") — so what is heard, said and written match.
  - **Piper card**: the chosen language's Piper voices from Piper's own catalogue (voices.json, cached a week),
    Download / Use / Delete per voice, a sample line in the language after choosing. "All Piper languages (N)" lists
    every language Piper has, marked "reads on this phone" (Indian scripts) or "phone's Google voice speaks it".
  - **Speech**: VoiceTts uses Piper when the chosen voice is installed, matches the voice language and the text is
    mostly in an Indian script (IndicG2p: Indian script → IPA, one table for all Indian scripts via the shared
    Unicode layout, Hindi schwa rules, anusvara → nasal); sentence by sentence; any failure → phone voice. Latin
    text (e.g. Momo's Hinglish status lines) → phone voice in the same language. No new native library: Piper runs on
    the app's onnxruntime (Q238: 0.3× real time).
  - DhVaani: DHVAANI_ENABLED=false in debug too (hidden, never selected); code kept. Saving a Gemini/ElevenLabs key
    switches Piper off (newest choice wins), choosing a Piper voice switches DhVaani off.
  - Limits: Piper's Indian voices depend on its catalogue (Hindi "rohan" confirmed); non-Indian scripts are not read
    by Piper here (would need espeak-ng); numbers are read digit by digit in Hindi words.
- Q240 (user: "alag jagah alag awaaz… user ne jo select kiya wahi hona chahiye") Agreed: the chosen voice speaks
  everything — the "ठीक है / check कर रहा हूँ" status lines, step lines, final answers. Before, Piper only took
  mostly-Devanagari text, so status lines (mixed with English words) and Roman Hinglish answers went to Google's
  voice. Now IndicG2p also reads Roman letters with Indian-reading rules (kar → kəɾ, raha → ɾəɦaː, nahi → nəɦiː,
  gaya → ɡəjaː, silent final e), so Piper says every line; with voice language Auto a Hindi Piper voice is used.
  Cloud voices (Gemini/ElevenLabs) already spoke steps and answers alike; only on a provider error does the phone
  voice cover that line (toast says so). Next (Q241, open): Piper "mood" (speed/pitch per reply mood tag).
- Q242 (user: "wake word ke baad lagatar bolta rehta to beech me mic off ho jaata, VAD se solve hoga?") Cause: Google's
  recogniser decides "done" at its own short pause (session log: MIC_END_OF_DATA ~5 s after the mic opened). A VAD
  of ours can't keep Google's mic open, so the fix is in how we ask: (1) Android 13+: a segmented session
  (EXTRA_SEGMENTED_SESSION by silence) — the mic stays open through breaths, each piece comes back
  (onSegmentResults) and the session ends after 2 s of real quiet; pieces are joined (each piece's best guess via
  VoiceWords) and the notch shows the joined text live. (2) Every mode asks for a 2 s end-silence. (3) A recogniser
  that refuses segmented sessions falls back to plain mode once, remembered. Max 45 s; tapping Momo ends it with
  everything heard so far.
- Q243 Same question again ("VAD sahi tarika hai?"). Answer kept: a VAD can't keep Google's mic open — Q242's segmented
  session does. Added the useful half of a VAD: in a segmented session, Google's level meter (onRmsChanged) is watched
  (floor that follows the room, voice = floor + 4 dB); after speech, ~2.3 s of quiet closes the mic and delivers the
  joined text, so no recogniser can keep a finished request waiting until the 45 s limit. Log: "quiet for … ms".
- Q244 (user: "installed apps on device model ke context me add karo") Device Info now ends with "Installed apps on this
  phone (N)": every launchable app as Name=package, the user's own apps first, max 220 (the rest counted), cached
  10 min (InstalledAppsContext). The model opens apps by the exact package, knows when an app is NOT installed, and
  calls get_installed_apps only to re-check after an install. Cost: ~1.5–2.5k input tokens per model call.

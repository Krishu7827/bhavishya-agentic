def ico(d): return f'<div class="ico"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">{d}</svg></div>'
I = {
 'chat': '<path d="M21 12a8 8 0 0 1-11.6 7.1L4 20l1-4.6A8 8 0 1 1 21 12z"/>',
 'music': '<path d="M9 18V5l11-2v13"/><circle cx="6" cy="18" r="3"/><circle cx="17" cy="16" r="3"/>',
 'cart': '<circle cx="9" cy="20" r="1.5"/><circle cx="18" cy="20" r="1.5"/><path d="M3 4h2l2.6 11h11l2-8H6.2"/>',
 'reply': '<path d="M9 14 4 9l5-5"/><path d="M4 9h10a6 6 0 0 1 6 6v3"/>',
 'mic': '<rect x="9" y="3" width="6" height="11" rx="3"/><path d="M5 11a7 7 0 0 0 14 0M12 18v3"/>',
 'file': '<path d="M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z"/><path d="M14 3v5h5"/>',
 'clock': '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>',
 'key': '<circle cx="8" cy="15" r="4"/><path d="m11 12 9-9M17 6l3 3"/>',
 'camera': '<path d="M4 8h3l2-3h6l2 3h3v11H4z"/><circle cx="12" cy="13" r="3.5"/>',
}
TICK = '<div class="tick"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round" stroke-linejoin="round"><path d="M5 12l5 5 9-10"/></svg></div>'
PLAY = '''<a class="btn btn-primary play-badge" data-play href="#"><svg width="22" height="22" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M4 3.5v17a1 1 0 0 0 1.5.86L20 13a1.2 1.2 0 0 0 0-2L5.5 2.64A1 1 0 0 0 4 3.5z"/></svg><span><small>Get it on</small><b>Google Play</b></span></a>'''

features = [
 ('chat','Messages &amp; photos','Send WhatsApp messages, photos and files to anyone or any group — Momo finds the chat and sends it, never text in place of a photo.','“Adarsh ko kal wali photo bhej do”'),
 ('music','Music that listens','Plays the exact song on Spotify, YouTube or YouTube Music, checks it really started, and skips ads by itself.','“Spotify pe Karan Aujla bajao”'),
 ('cart','Orders, with your OK','Searches, compares and fills the cart on shopping and medicine apps, logs in with your number and OTP — and always asks you before paying.','“Zepto se 2 litre doodh mangwa do”'),
 ('reply','Auto-reply','Replies to chosen people and groups while you are busy, in your style — and rings you only when something is really urgent.','“Mummy ko auto-reply on karo”'),
 ('mic','“Hey Bhavishya”','Wake Momo hands-free — even with music playing. Speak naturally, pause to think; he waits till you finish.','14 languages'),
 ('file','Files in one place','Every photo, PDF and zip from your tasks, in one place. Locked PDFs open, e-Aadhaar opens by itself.','“Mera Aadhaar PDF dikhao”'),
 ('clock','Later &amp; every day','Schedule tasks: “har subah 8 baje mausam batao” — and Momo does it on time.','Reminders, alarms, timers'),
 ('key','OTP &amp; your details','Reads the OTP for you and fills your saved name, number and address — kept on your phone.','Your details stay on the phone'),
 ('camera','Sees what you see','Reads your screen, photos and documents to answer questions about them.','“Is bill me total kitna hai?”'),
]
feat_html = '\n'.join(f'<article class="card">{ico(I[i])}<h3>{h}</h3><p>{p}</p><p class="ex">{e}</p></article>' for i,h,p,e in features)

plans = [
 ('Free trial','₹0','1 day','',['~10 AI tasks a day','All features','Daily limit resets at midnight'],False),
 ('Silver','₹599','per month','₹20 a day',['~50 AI tasks a day','Priority support','Cancel any time'],False),
 ('Gold','₹3,499','per 6 months','Save 20% · ₹583/month',['~100 AI tasks a day','Priority support','Best for daily use'],True),
 ('Diamond','₹6,999','per year','Save 50% · ₹583→₹583',['~200 AI tasks a day','Priority support','Early access to new features'],False),
]
plans[3] = ('Diamond','₹6,999','per year','Save 50% · about ₹583/month',['~200 AI tasks a day','Priority support','Early access to new features'],False)
plans[2] = ('Gold','₹3,499','per 6 months','Save 20% · about ₹583/month',['~100 AI tasks a day','Priority support','Best for daily use'],True)
plans[2] = ('Gold','₹3,499','per 6 months','Save 20%',['~100 AI tasks a day','Priority support','Best for daily use'],True)
plans[3] = ('Diamond','₹6,999','per year','Save 50%',['~200 AI tasks a day','Priority support','Early access to new features'],False)
def plan(n,p,per,eff,feats,best):
    tag = '<span class="tag">Most popular</span>' if best else ''
    lis = ''.join(f'<li>{f}</li>' for f in feats)
    if p == '₹0':
        btn = '<div style="margin-top:auto;padding-top:18px"><a class="btn btn-soft" style="width:100%" href="#download">Start in the app</a></div>'
    else:
        btn = f'<div style="margin-top:auto;padding-top:18px"><a class="btn btn-primary" style="width:100%" data-api="/plans-web?plan={n.lower()}" href="#">Get {n}</a></div>'
    return f'<div class="plan{" best" if best else ""}">{tag}<h3>{n}</h3><div class="price">{p}</div><div class="per">{per}</div><div class="eff">{eff}</div><ul>{lis}</ul>{btn}</div>'
plans_html = '\n'.join(plan(*p) for p in plans)

faqs = [
 ('What is Bhavishya?','An Android app with a helper called Momo. You tell Momo what you want — by voice or by typing — and he does it on your phone: opens apps, taps, types, sends, plays and orders, the way you would.'),
 ('Which phones does it work on?','Android phones. Momo uses Android’s Accessibility permission to tap and type for you, so it does not work on iPhone.'),
 ('Will it pay or order without asking me?','No. Momo fills the cart and gets everything ready, then stops and asks you before any payment. Cash on delivery is used only if you choose it. You can also set your own limits.'),
 ('Does it read my bank or UPI apps?','No. Momo switches himself off inside payment and banking apps.'),
 ('Why does it need Accessibility permission?','To see the screen and tap or type for you — that is how Momo uses your apps. It is only used for tasks you ask for, and you can turn it off any time. <a href="/permissions">Every permission, explained</a>.'),
 ('Which languages does it understand?','Hindi, English, Hinglish, Marathi, Bengali, Gujarati, Punjabi, Odia, Tamil, Telugu, Kannada, Malayalam, Nepali and Urdu. Pick one voice language and Momo listens, answers and speaks in it.'),
 ('Can it speak without internet?','Yes — download an on-phone voice in Settings → Voice. Doing tasks still needs internet, because the thinking happens on our AI servers.'),
 ('What happens to my data?','Your task, and the screen while a task runs, are sent to our AI provider to do the task. We don’t sell data or show ads. Your saved details and voice keys stay on your phone. Read the <a href="/privacy">privacy policy</a>.'),
 ('How do I buy a plan?','Right here on this website: pick a plan above, sign in with the same Google account you use in the app, and pay with UPI, card or net banking (secured by Razorpay). Your plan shows up in the app within a minute.'),
 ('How do I cancel, get a refund or delete my account?','Cancel any time in Settings → Plan. Within 7 days of a payment you can cancel with a 50% refund — see <a href="/refunds">refunds</a>. To delete your account: Settings → Account → Delete, or the <a href="/delete-account">delete account page</a>.'),
 ('Is it on Google Play yet?','Not yet — we are getting ready for launch. The Play Store button on this page goes live the day it is published.'),
]
faq_html = '\n'.join(f'<details><summary>{q}</summary><p>{a}</p></details>' for q,a in faqs)

langs = [('हिन्दी','hi'),('English','en'),('Hinglish',''),('मराठी','mr'),('বাংলা','bn'),('ગુજરાતી','gu'),('ਪੰਜਾਬੀ','pa'),('ଓଡ଼ିଆ','or'),('தமிழ்','ta'),('తెలుగు','te'),('ಕನ್ನಡ','kn'),('മലയാളം','ml'),('नेपाली','ne'),('اردو','ur')]
langs_html = ''.join((f'<span lang="{c}"' + (' dir="rtl"' if c == 'ur' else '') + f'>{l}</span>') if c else f'<span>{l}</span>' for l, c in langs)

checks = [
 ('Asks before paying','Every order stops for your “haan” before money moves.'),
 ('Off in banking apps','Momo turns himself off inside payment and banking apps.'),
 ('Asks for permissions when needed','Contacts, camera, files — only when a task needs them, with a reason.'),
 ('You can stop him any time','Tap Momo or say stop. Everything he did is in the chat.'),
 ('Your details stay on your phone','Name, number and address are stored on the device, not on our servers.'),
]
checks_html = '\n'.join(f'<li>{TICK}<div><b>{b}</b><span>{s}</span></div></li>' for b,s in checks)

BODY = f'''<main id="main">
<section class="hero" data-momo="hero">
  <div class="wrap">
    <div>
      <span class="eyebrow"><span class="dot"></span>Android · Hindi, Hinglish &amp; 12 more</span>
      <h1>Bolo, aur phone <em>khud kar dega.</em></h1>
      <p class="lead">Bhavishya is a helper that uses your phone for you. Tell Momo what you need — message someone, play a song, order groceries — and watch it get done.</p>
      <p class="hindi">WhatsApp, Spotify, Zepto, YouTube… jo app aap chalate ho, Momo bhi chala leta hai.</p>
      <div class="cta-row" id="download">{PLAY}<a class="btn btn-soft" href="#features">See what Momo can do</a></div>
      <div class="trust"><span>✓ Asks before paying</span><span>✓ No ads</span><span>✓ Works in Hindi &amp; Hinglish</span></div>
    </div>
    <div class="hero-visual">
      <div class="phone">
        <div class="screen">
          <div class="top"><momo-mascot class="momo" size="28" mood="listening"></momo-mascot>Momo<span class="pill">● Online</span></div>
          <div class="chat">
            <div class="bubble me">Adarsh ko WhatsApp pe bolo main 10 min me pahunch raha hoon 🙏</div>
            <div class="bubble doing">WhatsApp khol raha hoon</div>
            <div class="bubble doing">Adarsh ki chat mili, likh raha hoon</div>
            <div class="bubble ai">Bhej diya ✅ — “Main 10 min me pahunch raha hoon 🙏”</div>
            <div class="bubble me">Ab Spotify pe kuch chill bajao</div>
          </div>
          <div class="mic-bar"><span class="wave"><i></i><i></i><i></i><i></i><i></i></span>Sun raha hoon…<span class="mic"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="2.4" stroke-linecap="round"><rect x="9" y="3" width="6" height="11" rx="3"/><path d="M5 11a7 7 0 0 0 14 0M12 18v3"/></svg></span></div>
        </div>
      </div>
    </div>
  </div>
</section>

<section class="alt">
  <div class="wrap">
    <div class="section-head center"><span class="kicker">Just say it</span><h2>Kaam bolo, app nahi.</h2><p>No menus to learn. Say it the way you’d say it to a friend.</p></div>
    <div class="say">
      <span>“<b>Mummy ko call karo</b>”</span><span>“<b>Kal subah 6 baje alarm</b>”</span><span>“<b>Spotify pe Arijit bajao</b>”</span>
      <span>“<b>Group me photo bhejo</b>”</span><span>“<b>Paracetamol order karo</b>”</span><span>“<b>Torch on karo</b>”</span>
      <span>“<b>Is PDF me kya likha hai?</b>”</span><span>“<b>Office group ko auto-reply</b>”</span>
    </div>
  </div>
</section>

<section id="features" data-momo="features">
  <div class="wrap">
    <div class="section-head"><span class="kicker">What Momo does</span><h2>One helper for all your apps.</h2><p>Momo works inside the apps you already use — no new accounts, no switching.</p></div>
    <div class="grid">{feat_html}</div>
  </div>
</section>

<section class="alt" data-momo="steps">
  <div class="wrap">
    <div class="section-head center"><span class="kicker">How it works</span><h2>Three steps. Bas.</h2></div>
    <div class="steps">
      <div class="step"><h3>Install &amp; sign in</h3><p>Get the app from Google Play and sign in with Google. Momo shows you each permission and why he needs it.</p></div>
      <div class="step"><h3>Say or type a task</h3><p>Tap Momo, or say “Hey Bhavishya”. Speak in your language — pause as much as you like.</p></div>
      <div class="step"><h3>Watch it happen</h3><p>Momo tells you each step as he goes, asks when he needs you, and says when it’s done.</p></div>
    </div>
  </div>
</section>

<section id="safety" data-momo="safety">
  <div class="wrap safety">
    <div>
      <div class="section-head"><span class="kicker">Safe by design</span><h2>Your phone. Your rules.</h2><p>Momo can use your phone, so we built him to be careful with it.</p></div>
      <ul class="checks">{checks_html}</ul>
    </div>
    <div class="shield"><div class="big"><momo-mascot size="220" mood="done" label="Momo — tap me"></momo-mascot></div></div>
  </div>
</section>

<section class="alt" data-momo="langs">
  <div class="wrap">
    <div class="section-head center"><span class="kicker">Your language</span><h2>Apni bhasha me bolo.</h2><p>Pick one voice language — Momo listens in it, answers in it and speaks in it.</p></div>
    <div class="langs">{langs_html}</div>
  </div>
</section>

<section id="pricing" data-momo="pricing">
  <div class="wrap">
    <div class="section-head center"><span class="kicker">Pricing</span><h2>Start free. Upgrade when you love it.</h2><p>Every plan has every feature — plans only change how many tasks a day.</p></div>
    <div class="plans">{plans_html}</div>
    <p class="fine">Prices in INR, incl. taxes where applicable. A task count is approximate — long tasks use more. Limits reset at 12:00 AM IST. Paid securely on this website via Razorpay (UPI, cards, net banking). <a href="/refunds">Refunds &amp; cancellation</a>.</p>
  </div>
</section>

<section id="faq" class="alt" data-momo="faq">
  <div class="wrap">
    <div class="section-head center"><span class="kicker">FAQ</span><h2>Questions? Jawab yahan.</h2></div>
    <div class="faq">{faq_html}</div>
  </div>
</section>

<section>
  <div class="wrap">
    <div class="band">
      <div><h2>Momo is ready when you are.</h2><p>Free for a day. No card needed to try.</p></div>
      {PLAY}
    </div>
  </div>
</section>
</main>
'''

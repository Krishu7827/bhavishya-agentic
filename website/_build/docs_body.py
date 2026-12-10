UPDATED = '10 December 2026'
PRIVACY = f'''<main id="main" class="doc" data-momo="doc">
<span class="kicker">Legal</span>
<h1>Privacy policy</h1>
<p class="updated">Last updated: {UPDATED}</p>
<p>Bhavishya (“we”, “us”) makes the Bhavishya Android app, in which an assistant called Momo completes tasks on your phone when you ask. This policy explains what we collect, why, and the choices you have.</p>

<h2>What we collect</h2>
<ul>
<li><b>Account:</b> your name, email address and profile photo from Google Sign-In.</li>
<li><b>Tasks:</b> the text or speech you give as a task, Momo’s replies, and — only while a task is running — the content of the screen and screenshots needed to complete it.</li>
<li><b>Purchases:</b> your plan, payment status and refund records. Card, UPI and bank details are handled by Razorpay; we never see or store them.</li>
<li><b>Usage:</b> how much AI you used each day, and referral codes you share or use.</li>
<li><b>Diagnostics:</b> if you choose to send a problem report from the app, the logs in that report.</li>
</ul>

<h2>What stays on your phone</h2>
<ul>
<li>Your saved details (name, number, birth year, address), your rules for Momo, and words Momo learned for voice.</li>
<li>Voice keys you add for Google AI Studio or ElevenLabs (encrypted on the device), and on-phone voices.</li>
<li>Files Momo saves for you, unless you send them somewhere in a task.</li>
</ul>

<h2>How we use it</h2>
<p>To run your tasks, keep your account and plan working, apply daily limits, process payments and refunds, prevent abuse, and find and fix problems. We do not sell your data and we do not show ads.</p>

<h2>Who processes it for us</h2>
<ul>
<li><b>AI providers</b> (such as Amazon Web Services and Microsoft Azure) receive the task and screen content to produce Momo’s answers.</li>
<li><b>Razorpay</b> processes payments. <b>MongoDB Atlas</b> stores account and usage data. Our servers run on <b>Amazon Web Services</b>.</li>
<li><b>Speech:</b> voice input uses your phone’s speech recognition (usually Google’s). Spoken replies use your phone’s voice, an on-phone voice, or — only if you add your own key — Google AI Studio or ElevenLabs, sent directly from your phone under their terms.</li>
</ul>

<h2>Permissions Momo uses</h2>
<p>Each permission is used only for the tasks that need it, and Momo asks first. <a href="/permissions">See every permission and why</a>. In short: Accessibility (to see the screen and tap/type for you), notification access (auto-reply and reading OTPs), contacts, microphone, camera, files, notifications and display over other apps. <b>Momo switches himself off inside payment and banking apps.</b></p>

<h2>Where your data is kept</h2>
<ul>
<li>Your chats with Momo are stored on your phone.</li>
<li>Our servers keep your account, plan, payments and daily usage counts. Task text and screenshots pass through our servers to the AI provider to produce an answer; we do not keep them, except short error logs when something fails.</li>
</ul>

<h2>Retention and deletion</h2>
<p>We keep account data while your account is active. You can delete your account from the app (Settings → Account → Delete) or on our <a href="/delete-account">delete account page</a>. You can restore a deleted account by signing in again within 30 days; after that, account, usage and referral data are deleted, except records the law requires us to keep (such as payment records).</p>

<h2>Security</h2>
<p>Data is encrypted in transit (HTTPS). Sign-in tokens and voice keys are encrypted on your device.</p>

<h2>Children</h2>
<p>Bhavishya is not meant for anyone under 18.</p>

<h2>Changes</h2>
<p>If we change this policy we will update the date above, and tell you in the app if the change is important.</p>

<h2>Your rights</h2>
<p>You can ask to see, correct or delete your data, or withdraw consent, by writing to us. Turning off a permission in Android settings stops that use at once.</p>

<h2>Contact and grievance officer</h2>
<p>Questions, requests or complaints: <a data-email href="#"></a>.</p>
<p data-legal="grievance"></p>
<p data-legal="address"></p>
</main>
'''

TERMS = f'''<main id="main" class="doc" data-momo="doc">
<span class="kicker">Legal</span>
<h1>Terms of use</h1>
<p class="updated">Last updated: {UPDATED}</p>
<p>By using Bhavishya you agree to these terms. Please read them with our <a href="/privacy">privacy policy</a>.</p>
<h2>What Bhavishya does</h2>
<p>Momo carries out tasks you ask for by using apps on your phone. He can make mistakes — check important actions, and you are responsible for what you ask him to do. Momo asks before any payment; you confirm payments yourself.</p>
<h2>Your account</h2>
<p>You need a Google account and must be 18 or older. Keep your phone and account secure. Don’t use Bhavishya to break the law, spam people, or break other apps’ terms.</p>
<h2>Plans and payments</h2>
<ul>
<li>Plans give a daily amount of AI use; the “tasks a day” numbers are approximate. Limits reset at 12:00 AM IST.</li>
<li>Plans are bought on our website (bhavishya.site) and paid through Razorpay. They renew automatically until you cancel in the app (Settings → Plan). Cancelling stops the next renewal; you keep the plan until the end of the period you paid for.</li>
<li>Refunds follow our <a href="/refunds">refund and cancellation policy</a>.</li>
</ul>
<h2>Availability</h2>
<p>We work to keep Bhavishya running, but it may sometimes be unavailable, and features may change. Third-party apps can change at any time, which can stop a task from working.</p>
<h2>Liability</h2>
<p>Bhavishya is provided “as is”. To the extent the law allows, we are not liable for indirect losses or for actions taken in other apps on your instruction.</p>
<h2>Contact</h2>
<p><a data-email href="#"></a> · These terms are governed by the laws of India.</p>
<p data-legal="address"></p>
</main>
'''

DELETE = f'''<main id="main" class="doc" data-momo="doc">
<span class="kicker">Account</span>
<h1>Delete your Bhavishya account</h1>
<p class="updated">For the Bhavishya Android app by Bhavishya.</p>
<div class="panel">
<h2>In the app (fastest)</h2>
<ol class="howto">
<li>Open Bhavishya and tap your photo at the bottom of the side menu.</li>
<li>Go to <b>Account</b> and tap <b>Delete account</b>.</li>
<li>Read what happens and confirm.</li>
</ol>
</div>
<div class="panel">
<h2>On the web</h2>
<p>Don’t have the app any more? Sign in with the same Google account and delete it here:</p>
<p><a class="btn btn-primary" data-api="/delete-account" href="#">Delete on the web</a></p>
<p>Or email <a data-email href="#"></a> from the email address of your account, with the subject “Delete my account”.</p>
</div>
<h2>What happens</h2>
<ul>
<li>You are signed out everywhere and any plan stops renewing.</li>
<li>Paid within the last 7 days? You get 50% of that payment back within 7 days.</li>
<li>Changed your mind? Sign in again within <b>30 days</b> to restore everything.</li>
<li>After 30 days your account, usage and referral data are deleted. Payment records we must keep by law are kept.</li>
<li>Data on your phone (saved details, files, voices) goes when you uninstall the app or clear its data.</li>
</ul>
</main>
'''

SUPPORT = '''<main id="main" class="doc" data-momo="doc">
<span class="kicker">Help</span>
<h1>Support &amp; contact</h1>
<p class="updated">Hum yahan hain. We usually reply within a day.</p>
<div class="panel">
<h2>Something went wrong in a task?</h2>
<p>On Momo’s reply in the chat, open its menu and tap <b>Report a problem</b>. Add a line about what went wrong — like <i>galat contact khula</i>. The report includes what Momo saw, so we can fix it fast.</p>
</div>
<div class="panel">
<h2>Write to us</h2>
<p>Email <a data-email href="#"></a> with your account email and what happened.</p>
<p data-legal="address"></p>
</div>
<h2>Quick fixes</h2>
<ul>
<li><b>Momo can’t tap or type:</b> Settings → Accessibility → Bhavishya → turn it on again (Android can turn it off after updates).</li>
<li><b>Momo doesn’t hear “Hey Bhavishya”:</b> allow the microphone, and keep Bhavishya’s battery setting “Unrestricted”.</li>
<li><b>Daily limit reached:</b> it resets at 12:00 AM IST, or upgrade in Settings → Plan.</li>
<li><b>Payment done but plan not active:</b> wait a minute and reopen the app; if it’s still not active, email us with the payment ID.</li>
</ul>
<p>See also: <a href="/#faq">FAQ</a> · <a href="/refunds">Refunds</a> · <a href="/permissions">Permissions</a> · <a href="/privacy">Privacy</a> · <a href="/delete-account">Delete account</a></p>
</main>
'''

NOTFOUND = '''<main id="main" class="doc" style="text-align:center">
<momo-mascot size="120" mood="sleeping" label="Momo" style="margin:20px auto;display:block"></momo-mascot>
<h1>Yeh page nahi mila</h1>
<p class="updated">Momo looked everywhere. This page doesn’t exist.</p>
<p><a class="btn btn-primary" href="/">Go home</a></p>
</main>
'''

REFUNDS = f"""<main id="main" class="doc" data-momo="doc">
<span class="kicker">Plans</span>
<h1>Refunds &amp; cancellation</h1>
<p class="updated">Last updated: {UPDATED}</p>
<div class="panel">
<h2>In short</h2>
<ul>
<li><b>Free trial:</b> nothing is charged.</li>
<li><b>Cancel any time</b> in the app (Settings → Plan). You keep your plan until the end of the period you paid for; it will not renew.</li>
<li><b>Changed your mind within 7 days of a payment?</b> Choose “Cancel now and refund” — you get <b>50%</b> of that payment back, and the plan ends right away.</li>
<li><b>Upgrading</b> to a bigger plan refunds the unused days of your old plan automatically.</li>
</ul>
</div>
<h2>How refunds are paid</h2>
<p>Refunds go back to the original payment method (UPI, card or net banking) through Razorpay. They usually arrive in 5–7 working days, depending on your bank.</p>
<h2>After 7 days</h2>
<p>After 7 days from a payment, cancelling stops the next renewal but does not refund the current period. Partial periods are not refunded, except for upgrades as above.</p>
<h2>Deleting your account</h2>
<p>If you <a href="/delete-account">delete your account</a> within 7 days of a payment, you get the same 50% refund.</p>
<h2>If a payment went wrong</h2>
<p>Charged twice, or paid but the plan isn’t active? Email <a data-email href="#"></a> with the payment ID from your bank, UPI app or Razorpay receipt — we fix it and refund any duplicate charge in full.</p>
<h2>Delivery</h2>
<p>Bhavishya plans are digital services. Nothing is shipped: your plan is active in the app as soon as the payment is confirmed.</p>
<p data-legal="address"></p>
</main>
"""

PERMISSIONS = f"""<main id="main" class="doc" data-momo="doc">
<span class="kicker">Transparency</span>
<h1>Permissions we use, and why</h1>
<p class="updated">Last updated: {UPDATED}</p>
<div class="panel">
<h2>Accessibility — the important one</h2>
<p>Momo does tasks by using your apps the way you would. To do that, Bhavishya uses Android’s <b>Accessibility service</b> to:</p>
<ul>
<li><b>read what is on the screen</b> (text, buttons, and a screenshot when needed) while a task you asked for is running, and</li>
<li><b>tap, type and scroll</b> to complete that task.</li>
</ul>
<p>What it reads is sent to our AI provider only to decide the next step of <b>your</b> task; it is not used for ads or sold. Momo shows each step as he goes, asks before any payment, and <b>switches himself off inside payment and banking apps</b>. You decide when to turn it on, and you can turn it off any time in Android Settings → Accessibility.</p>
</div>
<h2>Other permissions</h2>
<ul>
<li><b>Microphone</b> — to hear your spoken tasks and “Hey Bhavishya”, only while listening.</li>
<li><b>Notification access</b> — for auto-reply to the people and groups you choose, and to read OTPs for you.</li>
<li><b>Contacts</b> — to find the person you name (“Adarsh ko message bhejo”).</li>
<li><b>Camera</b> — when you ask Momo to take a photo.</li>
<li><b>Files and media</b> — to send, save and open the photos and documents you ask about.</li>
<li><b>Display over other apps</b> — to show Momo and task status while another app is open.</li>
<li><b>Notifications</b> — to tell you when a task is done or needs you.</li>
<li><b>Alarms</b> — to run tasks you schedule (“har subah 8 baje…”) on time.</li>
<li><b>Battery optimisation exception</b> — optional, so “Hey Bhavishya” and scheduled tasks keep working.</li>
<li><b>Installed apps list</b> — to open the app you name and know which apps you have.</li>
</ul>
<p>Every permission is asked only when a task needs it, with the reason shown. Saying no only switches off that one feature.</p>
<p>More: <a href="/privacy">privacy policy</a>.</p>
</main>
"""

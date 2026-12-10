import sys, os
sys.path.insert(0, os.path.dirname(__file__))
from parts import page
from index_body import BODY
import docs_body as d
OUT = sys.argv[1]
pages = {
 'index.html': ('/', 'Bhavishya — Bolo, aur phone khud kar dega', 'Momo uses your Android phone for you: sends WhatsApp messages and photos, plays songs, orders groceries and medicine with your OK — in Hindi, Hinglish and 12 more Indian languages.', BODY),
 'privacy.html': ('/privacy', 'Privacy policy — Bhavishya', 'What Bhavishya collects, why, who processes it, and how to delete your account.', d.PRIVACY),
 'terms.html': ('/terms', 'Terms of use — Bhavishya', 'The terms for using the Bhavishya app and its plans.', d.TERMS),
 'delete-account.html': ('/delete-account', 'Delete your account — Bhavishya', 'How to delete your Bhavishya account in the app or on the web, and what happens to your data.', d.DELETE),
 'support.html': ('/support', 'Support — Bhavishya', 'Get help with the Bhavishya app.', d.SUPPORT),
 'refunds.html': ('/refunds', 'Refunds & cancellation — Bhavishya', 'Cancel any time; 50% refund within 7 days of a payment; how refunds are paid.', d.REFUNDS),
 'permissions.html': ('/permissions', 'Permissions we use — Bhavishya', 'Why Bhavishya uses Accessibility and each Android permission, and how you stay in control.', d.PERMISSIONS),
 '404.html': ('/404', 'Page not found — Bhavishya', 'This page does not exist.', d.NOTFOUND),
}
for f,(p,t,desc,b) in pages.items():
    open(os.path.join(OUT,f),'w').write(page(p,t,desc,b))
print('ok', len(pages))

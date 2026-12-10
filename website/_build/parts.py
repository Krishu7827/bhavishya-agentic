HEAD = '''<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>{etitle}</title>
<meta name="description" content="{desc}">
{seo}<meta name="theme-color" content="#FFF8F2" media="(prefers-color-scheme: light)">
<meta name="theme-color" content="#16110D" media="(prefers-color-scheme: dark)">
<link rel="icon" href="/favicon.svg" type="image/svg+xml">
<link rel="preconnect" href="https://fonts.googleapis.com">
<link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>
<link href="https://fonts.googleapis.com/css2?family=Baloo+2:wght@600;700;800&family=Inter:wght@400;500;600;700&display=swap" rel="stylesheet">
<link rel="stylesheet" href="/assets/style.css">
<script src="/assets/momo.js" defer></script>
<script src="/assets/momo-roam.js" defer></script>
<script>try{{var t=localStorage.getItem("theme");if(t)document.documentElement.setAttribute("data-theme",t)}}catch(e){{}}</script>
</head>
<body>
<a class="skip" href="#main">Skip to content</a>
<header class="nav" id="site-header"></header>
'''

FOOT = '''<footer id="site-footer"></footer>
<script src="/assets/config.js"></script>
<script src="/assets/site.js"></script>
</body>
</html>
'''
def page(path, title, desc, body):
    et = title.replace("&", "&amp;")
    if path == "/404":
        seo = '<meta name="robots" content="noindex">\n'
    else:
        seo = ('<link rel="canonical" href="https://bhavishya.site' + path + '">\n<meta property="og:type" content="website">\n'
               '<meta property="og:title" content="' + et + '">\n<meta property="og:description" content="' + desc + '">\n'
               '<meta property="og:url" content="https://bhavishya.site' + path + '">\n<meta name="twitter:card" content="summary">\n')
    return HEAD.format(etitle=et, desc=desc, seo=seo) + body + FOOT

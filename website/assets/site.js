(function () {
  var cfg = window.BHAVISHYA || {};
  // One header and footer for every page (edit here, not in each page).
  var h = document.getElementById("site-header"), f = document.getElementById("site-footer");
  if (h && !h.children.length) h.innerHTML = '<div class="wrap"> <a class="brand" href="/"><momo-mascot class="momo" size="36"></momo-mascot>Bhavishya</a> <nav class="nav-links" aria-label="Main"> <a href="/#features">Features</a> <a href="/#safety">Safety</a> <a href="/#pricing">Pricing</a> <a href="/#faq">FAQ</a> <a href="/support">Support</a> </nav> <a class="btn btn-primary btn-sm nav-cta" href="/#download">Get the app</a> <button class="menu-btn" aria-label="Menu" aria-expanded="false"><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><path d="M4 7h16M4 12h16M4 17h16"/></svg></button> </div>';
  if (f && !f.children.length) f.innerHTML = '<div class="wrap"> <div class="about"> <a class="brand" href="/"><momo-mascot class="momo" size="36"></momo-mascot>Bhavishya</a> <p>Your phone\'s own helper. Bolo, aur Momo kar dega.</p> </div> <div> <h4>Product</h4> <ul><li><a href="/#features">Features</a></li><li><a href="/#pricing">Pricing</a></li><li><a href="/#faq">FAQ</a></li><li><a href="/#download">Download</a></li></ul> </div> <div> <h4>Help &amp; legal</h4> <ul><li><a href="/support">Support &amp; contact</a></li><li><a href="/privacy">Privacy policy</a></li><li><a href="/terms">Terms</a></li><li><a href="/refunds">Refunds &amp; cancellation</a></li><li><a href="/permissions">Permissions we use</a></li><li><a href="/delete-account">Delete account</a></li></ul> </div> <div class="copy"><span>© <span data-year>2026</span> Bhavishya. Made in India.</span><span class="copy-btns"><button class="theme-btn" data-momo-toggle type="button">Momo ko chhupao</button><button class="theme-btn" data-theme-toggle type="button">Light / dark</button></span></div> </div>';
  var root = document.documentElement;
  try { var t = localStorage.getItem("theme"); if (t) root.setAttribute("data-theme", t); } catch (e) {}
  document.querySelectorAll("[data-theme-toggle]").forEach(function (b) {
    b.addEventListener("click", function () {
      var dark = root.getAttribute("data-theme") === "dark" ||
        (!root.getAttribute("data-theme") && matchMedia("(prefers-color-scheme: dark)").matches);
      var next = dark ? "light" : "dark";
      root.setAttribute("data-theme", next);
      try { localStorage.setItem("theme", next); } catch (e) {}
    });
  });
  var nav = document.querySelector(".nav");
  if (nav) addEventListener("scroll", function () { nav.classList.toggle("scrolled", scrollY > 8); }, { passive: true });
  var menu = document.querySelector(".menu-btn"), links = document.querySelector(".nav-links");
  if (menu && links) {
    menu.addEventListener("click", function () { var o = links.classList.toggle("open"); menu.setAttribute("aria-expanded", o); });
    links.querySelectorAll("a").forEach(function (a) { a.addEventListener("click", function () { links.classList.remove("open"); }); });
  }
  document.querySelectorAll("[data-play]").forEach(function (a) {
    if (cfg.playStoreUrl) { a.href = cfg.playStoreUrl; a.target = "_blank"; a.rel = "noopener"; }
    else {
      a.setAttribute("aria-disabled", "true"); a.removeAttribute("href");
      var s = a.querySelector("small"); if (s) s.textContent = "Coming soon on";
    }
  });
  document.querySelectorAll("[data-email]").forEach(function (a) {
    a.href = "mailto:" + cfg.supportEmail; if (!a.textContent.trim()) a.textContent = cfg.supportEmail;
  });
  document.querySelectorAll("[data-api]").forEach(function (a) { a.href = cfg.apiBase + a.getAttribute("data-api"); });
  document.querySelectorAll("[data-legal]").forEach(function (e) {
    var k = e.getAttribute("data-legal"), text = "";
    if (k === "address" && (cfg.legalName || cfg.address)) text = [cfg.legalName, cfg.address].filter(Boolean).join(", ");
    if (k === "grievance" && cfg.grievanceOfficer) text = "Grievance officer: " + cfg.grievanceOfficer;
    if (text) e.textContent = text; else e.remove();
  });
  document.querySelectorAll("[data-year]").forEach(function (e) { e.textContent = new Date().getFullYear(); });
})();

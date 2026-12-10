/*
 * The walking Momo: the same <momo-mascot> strolls along the bottom of every page, like Momo walks in the app
 * (MomoStage: walk tweens with a step bob, ~38 dp/s). Tap him: giggle. Drag him: he kicks his feet; let go and he
 * falls with a thud (throw hard and he gets dizzy). Leave him alone and he yawns and naps. He says one short line
 * about the part of the page you are reading (elements with data-momo="…"). Sounds only after the visitor turns
 * them on (the speaker chip next to him). Reduced motion: he stays still in the corner.
 */
(function () {
  if (window.__momoRoam) return;
  window.__momoRoam = true;
  var reduced = matchMedia("(prefers-reduced-motion: reduce)").matches;
  var hidden = false;
  try { hidden = localStorage.getItem("momo-hidden") === "1"; } catch (e) {}

  var css = '' +
    '#momo-roam{position:fixed;left:0;right:0;bottom:0;height:0;z-index:40;pointer-events:none}' +
    '#momo-roam .walker{position:absolute;left:0;bottom:0;will-change:transform;pointer-events:auto;touch-action:none;user-select:none;-webkit-user-select:none}' +
    '#momo-roam .walker.grab{cursor:grabbing}' +
    '#momo-roam momo-mascot{display:block}' +
    '#momo-roam .flip{transform:scaleX(-1)}' +
    '#momo-roam .bubble{position:absolute;bottom:calc(100% + 4px);left:50%;transform:translateX(-50%) scale(.9);transform-origin:50% 100%;opacity:0;animation:none;' +
      'background:var(--card,#fff);color:var(--ink,#2A1A12);border:1px solid var(--line,#F1DCCF);border-radius:16px;padding:8px 12px;font:600 13px/1.35 var(--body,system-ui);' +
      'width:max-content;max-width:210px;box-shadow:0 8px 24px rgba(120,60,30,.16);transition:opacity .2s,transform .2s;pointer-events:none;text-align:center}' +
    '#momo-roam .bubble.show{opacity:1;transform:translateX(-50%) scale(1)}' +
    '#momo-roam .bubble::after{content:"";position:absolute;left:50%;bottom:-6px;width:10px;height:10px;background:inherit;border-right:1px solid var(--line,#F1DCCF);border-bottom:1px solid var(--line,#F1DCCF);transform:translateX(-50%) rotate(45deg)}' +
    '#momo-roam .chip{position:absolute;top:-6px;right:-10px;width:28px;height:28px;border-radius:50%;border:1px solid var(--line,#F1DCCF);background:var(--card,#fff);color:var(--ink-2,#6B5548);' +
      'display:grid;place-items:center;cursor:pointer;box-shadow:0 2px 8px rgba(120,60,30,.15);padding:0;opacity:.85}' +
    '#momo-roam .chip:hover{opacity:1}#momo-roam .chip svg{width:15px;height:15px}' +
    '@media (max-width:640px){#momo-roam .bubble{max-width:170px;font-size:12px}}';
  var style = document.createElement("style"); style.textContent = css; document.head.appendChild(style);

  var SPEAKER_ON = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M11 5 6 9H3v6h3l5 4z"/><path d="M15.5 8.5a5 5 0 0 1 0 7M18.5 5.5a9 9 0 0 1 0 13"/></svg>';
  var SPEAKER_OFF = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M11 5 6 9H3v6h3l5 4z"/><path d="m16 9 5 6M21 9l-5 6"/></svg>';

  function start() {
    var root = document.createElement("div");
    root.id = "momo-roam";
    root.innerHTML = '<div class="walker"><div class="bubble" role="status" aria-live="polite"></div>' +
      '<momo-mascot no-tap label="Momo — tap me, or pick me up"></momo-mascot>' +
      '<button class="chip" type="button"></button></div>';
    document.body.appendChild(root);
    var walker = root.querySelector(".walker"), momo = root.querySelector("momo-mascot");
    var bubble = root.querySelector(".bubble"), chip = root.querySelector(".chip");
    var S = window.MomoSound || { on: false, set: function () {}, play: function () {} };

    var size = innerWidth < 640 ? 60 : 76;
    momo.setAttribute("size", size);
    var floor = 10;                                    // px above the bottom edge
    var x = reduced ? 14 : -size, y = 0;               // y: height above the floor
    var vx = 0, vy = 0;
    var state = reduced ? "idle" : "walk";
    var target = reduced ? x : Math.min(innerWidth * 0.18, 160);
    var until = 0, facing = 1, lastTouch = performance.now(), lastSaid = 0, phase = 0;
    var SPEED = 46;                                    // px/s — the app's 38 dp/s on a typical screen

    function maxX() { return Math.max(8, innerWidth - size - 8); }
    function setChip() {
      chip.innerHTML = S.on ? SPEAKER_ON : SPEAKER_OFF;
      chip.setAttribute("aria-label", S.on ? "Momo ki awaaz band karo" : "Momo ki awaaz chalu karo");
      chip.title = S.on ? "Sound on" : "Sound off";
    }
    setChip();
    document.addEventListener("momo-sound", setChip);
    chip.addEventListener("pointerdown", function (e) { e.stopPropagation(); });
    chip.addEventListener("click", function (e) {
      e.stopPropagation();
      S.set(!S.on); setChip();
      if (S.on) { S.play("hello"); say("Awaaz chalu! 🔊"); momo.react("happy", 900); }
    });

    // ---- speech
    var hideT = 0;
    function say(text, ms) {
      if (!text) return;
      bubble.textContent = text; bubble.classList.add("show");
      lastSaid = performance.now();
      clearTimeout(hideT); hideT = setTimeout(function () { bubble.classList.remove("show"); }, ms || 3200);
    }
    var lines = {
      hello: ["Namaste! Main Momo hoon 👋", "Hi! Mujhe tap karo 😄"],
      hero: ["Bolo, kya karna hai? 🎤", "WhatsApp, Spotify, Zepto… sab chala leta hoon!"],
      features: ["Yeh sab main kar sakta hoon! 💪", "Gaana bhi, order bhi, message bhi 🎵"],
      steps: ["Bas bolo — baaki main dekh lunga"],
      safety: ["Paise se pehle hamesha poochhunga 🙏", "Banking apps me main khud band ho jaata hoon"],
      langs: ["Apni bhasha me bolo, main samjhunga 🇮🇳"],
      pricing: ["Pehla din bilkul free! 🎉", "Gold sabse popular hai ✨"],
      faq: ["Kuch poochna hai? Jawab yahin hain 👇"],
      doc: ["Aapka data, aapke rules 🔒", "Koi sawaal? Support page dekho"],
      tap: ["Hehe, gudgudi hoti hai! 😆", "Aur ek baar? 😄", "Mujhe utha ke dekho!"],
      thrown: ["Uff! Chakkar aa gaye 😵‍💫", "Dheere se yaar! 😅"],
      wake: ["Haan haan, jaag gaya! 😳"],
      drop: ["Ouch! 🙃"],
    };
    function pick(arr) { return arr[Math.floor(Math.random() * arr.length)]; }

    // Which part of the page is on screen?
    var current = null;
    if ("IntersectionObserver" in window) {
      var io = new IntersectionObserver(function (es) {
        es.forEach(function (e) { if (e.isIntersecting) current = e.target.getAttribute("data-momo"); });
      }, { rootMargin: "-40% 0px -40% 0px" });
      document.querySelectorAll("[data-momo]").forEach(function (el) { io.observe(el); });
    }
    var lastTopic = null;
    setInterval(function () {
      if (state === "held" || state === "fall" || state === "sleep" || reduced) return;
      if (current && current !== lastTopic && performance.now() - lastSaid > 9000 && lines[current]) {
        lastTopic = current; say(pick(lines[current]));
      }
    }, 1200);

    // ---- touch: tap / drag / throw
    var down = null, moves = [];
    walker.addEventListener("pointerdown", function (e) {
      if (e.button !== undefined && e.button !== 0) return;
      walker.setPointerCapture(e.pointerId);
      down = { x: e.clientX, y: e.clientY, dx: e.clientX - x, dy: (innerHeight - floor - y) - e.clientY, dragging: false };
      moves = [{ t: performance.now(), x: e.clientX, y: e.clientY }];
      lastTouch = performance.now();
    });
    walker.addEventListener("pointermove", function (e) {
      if (!down) return;
      moves.push({ t: performance.now(), x: e.clientX, y: e.clientY }); if (moves.length > 6) moves.shift();
      if (!down.dragging && Math.hypot(e.clientX - down.x, e.clientY - down.y) > 6) {
        down.dragging = true; state = "held"; walker.classList.add("grab");
        momo.walking = false; momo.react("held"); bubble.classList.remove("show");
        S.play("whoosh");
      }
      if (down.dragging) {
        x = Math.max(-size / 3, Math.min(innerWidth - size * 2 / 3, e.clientX - down.dx));
        y = Math.max(0, innerHeight - floor - e.clientY - down.dy);
      }
    });
    function release(e) {
      if (!down) return;
      var wasDrag = down.dragging; down = null; walker.classList.remove("grab");
      if (!wasDrag) {                                   // a tap
        if (state === "sleep") { state = "idle"; until = performance.now() + 1500; momo.setAttribute("mood", "idle"); momo.hop("jump"); S.play("boing"); say(pick(lines.wake)); return; }
        momo.giggle();
        if (Math.random() < 0.6) say(pick(lines.tap), 2200);
        state = "idle"; until = performance.now() + 1800; momo.walking = false;
        return;
      }
      var a = moves[0], b = moves[moves.length - 1], dt = Math.max(16, b.t - a.t) / 1000;
      vx = Math.max(-1800, Math.min(1800, (b.x - a.x) / dt));
      vy = Math.max(-1800, Math.min(1800, -(b.y - a.y) / dt));
      state = "fall";
      momo.react("held");
    }
    walker.addEventListener("pointerup", release);
    walker.addEventListener("pointercancel", release);

    // ---- life
    function chooseNext(now) {
      if (now - lastTouch > 45000 && state !== "sleep") {            // nobody played with him: nap
        state = "sleep"; momo.walking = false; momo.react(null); momo.setAttribute("mood", "sleeping"); S.play("yawn");
        return;
      }
      var r = Math.random();
      if (r < 0.55) {
        state = "walk";
        var span = maxX();
        target = Math.max(8, Math.min(span, x + (Math.random() < 0.5 ? -1 : 1) * (80 + Math.random() * span * 0.45)));
      } else if (r < 0.7) {
        state = "idle"; until = now + 2200; momo.react("yawn", 1600); S.play("yawn");
      } else {
        state = "idle"; until = now + 2500 + Math.random() * 3500;
      }
    }

    var last = performance.now();
    function frame(now) {
      var dt = Math.min(0.05, (now - last) / 1000); last = now;
      if (state === "walk") {
        var dir = target > x ? 1 : -1;
        if (dir !== facing) { facing = dir; momo.classList.toggle("flip", facing < 0); momo._flip = facing < 0; }
        momo.walking = true;
        x += dir * SPEED * dt; phase += dt;
        if ((dir > 0 && x >= target) || (dir < 0 && x <= target)) {
          x = target; momo.walking = false; state = "idle"; until = now + 1500 + Math.random() * 2500;
          if (performance.now() - lastSaid > 15000 && Math.random() < 0.3) say(pick(lines[current] || lines.hello));
        }
      } else if (state === "fall") {
        vy -= 2400 * dt; x += vx * dt; y += vy * dt;
        if (x < 0) { x = 0; vx = -vx * 0.4; } if (x > maxX()) { x = maxX(); vx = -vx * 0.4; }
        var top = innerHeight - floor - size - 8; if (y > top) { y = top; vy = -Math.abs(vy) * 0.3; }   // bonk the ceiling
        if (y <= 0) {
          var hard = Math.abs(vy) > 1100 || Math.abs(vx) > 900;
          y = 0; vx = 0; vy = 0;
          S.play("thud"); momo.hop("squash");
          if (hard) { setTimeout(function () { S.play("dizzy"); }, 250); momo.react("dizzy", 1900); say(pick(lines.thrown)); until = now + 2400; }
          else { momo.react(null); if (Math.random() < 0.5) say(pick(lines.drop), 1500); until = now + 1200; }
          state = "idle";
        }
      } else if (state === "idle" && now > until && !reduced) {
        chooseNext(now);
      }
      if (state !== "held" && state !== "fall") y = 0;
      x = Math.max(-size, Math.min(maxX(), x));
      var bob = state === "walk" ? -Math.abs(Math.sin(phase * Math.PI * 4)) * 3 : 0;
      walker.style.transform = "translate(" + x.toFixed(1) + "px," + (-(floor + y) + bob).toFixed(1) + "px)";
      requestAnimationFrame(frame);
    }
    requestAnimationFrame(frame);

    // Wake when the visitor comes close.
    addEventListener("pointermove", function (e) {
      if (state !== "sleep") { if (Math.abs(e.clientX - (x + size / 2)) < 140 && e.clientY > innerHeight - 220) lastTouch = performance.now(); return; }
      if (Math.abs(e.clientX - (x + size / 2)) < 90 && e.clientY > innerHeight - 160) {
        state = "idle"; until = performance.now() + 1500; lastTouch = performance.now();
        momo.setAttribute("mood", "idle"); momo.hop("jump"); say(pick(lines.wake));
      }
    }, { passive: true });
    addEventListener("resize", function () {
      size = innerWidth < 640 ? 60 : 76; momo.setAttribute("size", size);
      x = Math.min(x, maxX());
    });

    // Walk in and say hello.
    momo.setAttribute("mood", "waving");
    setTimeout(function () { momo.setAttribute("mood", "idle"); }, 2600);
    setTimeout(function () { say(pick(lines.hello)); }, reduced ? 400 : 1600);
  }

  // Footer switch: hide / bring back the walking Momo.
  function label() {
    document.querySelectorAll("[data-momo-toggle]").forEach(function (b) {
      b.textContent = hidden ? "Momo ko wapas bulao" : "Momo ko chhupao";
    });
  }
  document.addEventListener("click", function (e) {
    var t = e.target.closest && e.target.closest("[data-momo-toggle]");
    if (!t) return;
    hidden = !hidden;
    try { localStorage.setItem("momo-hidden", hidden ? "1" : "0"); } catch (x) {}
    var el = document.getElementById("momo-roam");
    if (hidden && el) el.style.display = "none";
    if (!hidden) { if (el) el.style.display = ""; else go(); }
    label();
  });
  function go() {
    if (customElements.get("momo-mascot")) start();
    else customElements.whenDefined("momo-mascot").then(start);
  }
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", label); else label();
  if (!hidden) go();
})();

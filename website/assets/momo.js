/*
 * Momo for the web — the SAME Momo as the app (app/src/main/java/site/bhavishya/agent/ui/momo/Momo.kt): identical
 * paths, colours, faces and sounds (res/raw/momo_*.ogg → assets/sounds/*.mp3). One component used everywhere:
 *   <momo-mascot size="64" mood="idle|waving|listening|done|sleeping" label="…"></momo-mascot>
 * Eyes follow the pointer, he blinks, hover = happy, tap = giggle + hop + hearts (+ sound when sound is on).
 * el.react("held"|"dizzy"|"giggle"|"happy"|"yawn", ms) shows an app reaction for a while.
 * window.MomoSound: { on, set(on), play(name) } — off until the visitor turns it on (browsers block autoplay anyway).
 */
(function () {
  if (customElements.get("momo-mascot")) return;

  // ---------------------------------------------------------------- sound (shared)
  var NAMES = ["hello", "giggle", "boing", "thud", "yawn", "whoosh", "pop", "dizzy"];
  var bank = {};
  var Sound = {
    on: false,
    set: function (on) {
      Sound.on = !!on;
      try { localStorage.setItem("momo-sound", on ? "1" : "0"); } catch (e) {}
      document.dispatchEvent(new CustomEvent("momo-sound", { detail: Sound.on }));
    },
    play: function (name) {
      if (!Sound.on || NAMES.indexOf(name) < 0) return;
      try {
        var a = bank[name] || (bank[name] = new Audio("/assets/sounds/" + name + ".mp3"));
        var c = a.paused ? a : a.cloneNode();
        c.volume = 0.6; c.currentTime = 0;
        var p = c.play(); if (p && p.catch) p.catch(function () {});
      } catch (e) {}
    },
  };
  try { Sound.on = localStorage.getItem("momo-sound") === "1"; } catch (e) {}
  window.MomoSound = Sound;

  // ---------------------------------------------------------------- drawing (Momo.kt)
  var INK = "#2B1B2E";
  var BODY = "M60 26 C70 26 76 33 80 38 C95 44 106 58 106 77 C106 96 86 105 60 105 C34 105 14 96 14 77 C14 58 25 44 40 38 C44 33 50 26 60 26 Z";
  var PLEATS = ["M60 29 C55 37 49 41 40 43", "M60 29 C58 38 55 44 50 48", "M60 29 C62 38 65 44 70 48", "M60 29 C65 37 71 41 80 43"];
  var P = {
    smile: "M54 83 Q60 89 66 83",
    happyEyes: "M42 75 Q47 69 52 75 M68 75 Q73 69 78 75",
    sleepEyes: "M42 74 Q47 78 52 74 M68 74 Q73 78 78 74",
    blinkEyes: "M42.5 74 L51.5 74 M68.5 74 L77.5 74",
    squeezeEyes: "M43 70 L51 74.5 L43 79 M77 70 L69 74.5 L77 79",
    swirl: "M47 74 a1.6 1.6 0 1 1 1.6 1.6 a3.2 3.2 0 1 1 -3.2 -3.2 a4.8 4.8 0 1 1 4.8 4.8 M73 74 a1.6 1.6 0 1 1 1.6 1.6 a3.2 3.2 0 1 1 -3.2 -3.2 a4.8 4.8 0 1 1 4.8 4.8",
    grin: "M52.5 82.5 Q60 95 67.5 82.5 Z",
    tongue: "M56 88.5 Q60 91.5 64 88.5 Z",
    worry: "M53 87 Q57 83 60 86 Q63 89 67 85",
    arm: "M98 74 C104 70 108 64 109 57",
    heart: "M0 0 c0 -4 5 -5 6 -1 c1 -4 6 -3 6 1 c0 4 -6 7 -6 7 s-6 -3 -6 -7 z",
    star: "M0 -6 L1.6 -1.6 L6 0 L1.6 1.6 L0 6 L-1.6 1.6 L-6 0 L-1.6 -1.6 Z",
    zz: "M92 22 H101 L92 32 H101 M104 8 H110 L104 15 H110",
    listen: "M8 66 Q3 76 8 86 M1 60 Q-6 76 1 92 M112 66 Q117 76 112 86 M119 60 Q126 76 119 92",
  };
  var uid = 0;
  var all = new Set();
  var pointer = null;
  addEventListener("pointermove", function (e) { pointer = { x: e.clientX, y: e.clientY }; all.forEach(function (m) { m._look(); }); }, { passive: true });
  var reduced = matchMedia("(prefers-reduced-motion: reduce)").matches;

  function svg(id) {
    var g = "m" + id;
    return '' +
      '<svg viewBox="-8 -4 136 124" part="svg" aria-hidden="true">' +
      '<defs>' +
      '<radialGradient id="' + g + 'b" cx="46" cy="50" r="80" gradientUnits="userSpaceOnUse"><stop offset="0" stop-color="#FFFDF6"/><stop offset=".55" stop-color="#FCEBD0"/><stop offset=".85" stop-color="#F2D3A8"/><stop offset="1" stop-color="#E5BE8C"/></radialGradient>' +
      '<linearGradient id="' + g + 'v" x1="0" y1="26" x2="0" y2="106" gradientUnits="userSpaceOnUse"><stop offset=".65" stop-color="#C98F55" stop-opacity="0"/><stop offset="1" stop-color="#C98F55" stop-opacity=".25"/></linearGradient>' +
      '<radialGradient id="' + g + 's" cx="60" cy="108" r="38" gradientUnits="userSpaceOnUse"><stop offset="0" stop-color="#6B4A2B" stop-opacity=".18"/><stop offset="1" stop-color="#6B4A2B" stop-opacity="0"/></radialGradient>' +
      '<radialGradient id="' + g + 'k" cx="58" cy="24" r="9" gradientUnits="userSpaceOnUse"><stop offset="0" stop-color="#FFF4E2"/><stop offset="1" stop-color="#EFCFA2"/></radialGradient>' +
      '<radialGradient id="' + g + 'c"><stop offset="0" stop-color="#FF9E80" stop-opacity=".55"/><stop offset="1" stop-color="#FF9E80" stop-opacity="0"/></radialGradient>' +
      '<radialGradient id="' + g + 'e" cx=".5" cy=".62" r=".6"><stop offset="0" stop-color="#4A3048"/><stop offset="1" stop-color="' + INK + '"/></radialGradient>' +
      '<radialGradient id="' + g + 'h" cx="34" cy="60" r="12" gradientUnits="userSpaceOnUse"><stop offset="0" stop-color="#fff" stop-opacity=".85"/><stop offset="1" stop-color="#fff" stop-opacity="0"/></radialGradient>' +
      '<clipPath id="' + g + 'clip"><path d="' + BODY + '"/></clipPath>' +
      '</defs>' +
      '<ellipse class="shadow" cx="60" cy="108" rx="40" ry="6" fill="url(#' + g + 's)"/>' +
      '<g class="hop">' +
      // feet: kick while held (app: kicking feet when held or flying), step while walking
      '<g class="feet" style="display:none"><ellipse class="foot l" cx="47" cy="104" rx="7" ry="5" fill="#EFD5B2" stroke="#D9AE7C" stroke-width="1"/><ellipse class="foot r" cx="73" cy="104" rx="7" ry="5" fill="#EFD5B2" stroke="#D9AE7C" stroke-width="1"/></g>' +
      '<g class="arm" style="display:none"><path d="' + P.arm + '" stroke="#E6CBA6" stroke-width="9" fill="none" stroke-linecap="round"/><path d="' + P.arm + '" stroke="#FBEBD3" stroke-width="6.5" fill="none" stroke-linecap="round"/><circle cx="109" cy="56" r="5.2" fill="#FBEBD3" stroke="#E6CBA6" stroke-width="1.4"/></g>' +
      '<path d="' + BODY + '" fill="url(#' + g + 'b)"/>' +
      '<path d="' + BODY + '" fill="url(#' + g + 'v)"/>' +
      '<path d="' + BODY + '" fill="none" stroke="#D9AE7C" stroke-width="1.4"/>' +
      '<path d="' + BODY + '" fill="none" stroke="#fff" stroke-opacity=".35" stroke-width="5" clip-path="url(#' + g + 'clip)"/>' +
      PLEATS.map(function (d) {
        return '<path d="' + d + '" fill="none" stroke="#D7AF7F" stroke-width="2.4" stroke-linecap="round"/>' +
          '<path d="' + d + '" transform="translate(-1.2 1)" fill="none" stroke="#fff" stroke-opacity=".55" stroke-width="1.2" stroke-linecap="round"/>';
      }).join("") +
      '<ellipse cx="60" cy="25.75" rx="6.5" ry="4.75" fill="url(#' + g + 'k)" stroke="#D7AF7F" stroke-width="1.3"/>' +
      '<g transform="rotate(-25 34 60)"><ellipse cx="34" cy="60.5" rx="12" ry="6.5" fill="url(#' + g + 'h)"/><ellipse cx="33" cy="59" rx="4" ry="2" fill="#fff" fill-opacity=".9"/></g>' +
      '<ellipse cx="38" cy="82" rx="8.7" ry="5" fill="url(#' + g + 'c)"/><ellipse cx="82" cy="82" rx="8.7" ry="5" fill="url(#' + g + 'c)"/>' +
      '<g class="eyes-open">' +
        [47, 73].map(function (x) {
          return '<g class="eye"><ellipse cx="' + x + '" cy="74" rx="5" ry="5.6" fill="url(#' + g + 'e)"/>' +
            '<circle cx="' + (x + 1.6) + '" cy="71.8" r="1.9" fill="#fff"/><circle cx="' + (x - 1.7) + '" cy="76.2" r=".9" fill="#fff" fill-opacity=".8"/></g>';
        }).join("") +
      '</g>' +
      '<path class="eyes-line" d="" fill="none" stroke="' + INK + '" stroke-width="3" stroke-linecap="round" stroke-linejoin="round" style="display:none"/>' +
      '<path class="mouth-line" d="' + P.smile + '" fill="none" stroke="' + INK + '" stroke-width="2.6" stroke-linecap="round"/>' +
      '<g class="mouth-grin" style="display:none"><path d="' + P.grin + '" fill="' + INK + '"/><path d="' + P.tongue + '" fill="#FF8A73"/></g>' +
      '<ellipse class="mouth-o" cx="60" cy="85" rx="3.2" ry="3.8" fill="' + INK + '" style="display:none"/>' +
      '<ellipse class="mouth-yawn" cx="60" cy="87" rx="5" ry="6" fill="' + INK + '" style="display:none"/>' +
      '<path class="mouth-worry" d="' + P.worry + '" fill="none" stroke="' + INK + '" stroke-width="2.4" stroke-linecap="round" style="display:none"/>' +
      '<path class="listen" d="' + P.listen + '" fill="none" stroke="#F26B4F" stroke-width="2.4" stroke-linecap="round" style="display:none"/>' +
      '<path class="zz" d="' + P.zz + '" fill="none" stroke="#9A8FB8" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" style="display:none"/>' +
      '</g>' +
      '<g class="stars" style="display:none">' + [[60, 2], [42, 26], [78, 26]].map(function (o) {
        return '<path d="' + P.star + '" transform="translate(' + o[0] + ' ' + o[1] + ')" fill="#FFC24B"/>';
      }).join("") + '</g>' +
      '<g class="hearts"></g>' +
      '</svg>';
  }

  var CSS = ':host{display:inline-block;width:var(--size,64px);height:var(--size,64px);cursor:pointer;-webkit-tap-highlight-color:transparent;touch-action:manipulation;outline:none}' +
    ':host(:focus-visible){outline:3px solid #F08A4B;outline-offset:2px;border-radius:50%}' +
    'svg{width:100%;height:100%;overflow:visible;display:block}' +
    '.hop{transform-origin:60px 105px;transition:transform .25s cubic-bezier(.2,0,0,1)}' +
    ':host(:hover) .hop{transform:scale(1.03,.97)}' +
    '.hop.jump{animation:jump .55s cubic-bezier(.2,0,0,1)}' +
    '@keyframes jump{0%{transform:scale(1.08,.9)}35%{transform:translateY(-16px) scale(.94,1.06)}70%{transform:translateY(0) scale(1.06,.94)}100%{transform:none}}' +
    '.hop.squash{animation:squash .4s cubic-bezier(.2,0,0,1)}' +
    '@keyframes squash{0%{transform:scale(1.25,.72)}60%{transform:scale(.95,1.06)}100%{transform:none}}' +
    '.eyes-open{transition:transform .12s ease-out}' +
    '.arm{transform-origin:98px 76px;animation:wave 1.1s ease-in-out infinite}' +
    '@keyframes wave{0%,100%{transform:rotate(-14deg)}50%{transform:rotate(16deg)}}' +
    '.idle .hop{animation:breathe 3.6s ease-in-out infinite}' +
    '@keyframes breathe{0%,100%{transform:none}50%{transform:scale(1.015,.985)}}' +
    '.walking .foot{transform-box:fill-box;transform-origin:center}' +
    '.walking .foot.l{animation:step .5s ease-in-out infinite}.walking .foot.r{animation:step .5s ease-in-out infinite reverse}' +
    '@keyframes step{0%,100%{transform:translateY(0)}50%{transform:translateY(-4px)}}' +
    '.held .foot{transform-box:fill-box;transform-origin:50% 0}.held .foot.l{animation:kick .25s ease-in-out infinite alternate}.held .foot.r{animation:kick .25s ease-in-out infinite alternate-reverse}' +
    '@keyframes kick{from{transform:rotate(-25deg)}to{transform:rotate(25deg)}}' +
    '.stars{transform-origin:60px 16px;animation:spin 1s linear infinite}@keyframes spin{to{transform:rotate(360deg)}}' +
    '.zz{animation:zz 2.4s ease-in-out infinite}@keyframes zz{0%,100%{opacity:.2;transform:translateY(2px)}50%{opacity:1;transform:translateY(-3px)}}' +
    '.listen{animation:pulse 1.2s ease-in-out infinite}@keyframes pulse{50%{opacity:.35}}' +
    '.heart{animation:rise 1.1s ease-out forwards}@keyframes rise{from{opacity:1;transform:translateY(0) scale(.6)}to{opacity:0;transform:translateY(-22px) scale(1)}}' +
    '@media (prefers-reduced-motion:reduce){.hop,.arm,.idle .hop,.listen,.heart,.foot,.stars,.zz{animation:none!important;transition:none}}';

  class MomoMascot extends HTMLElement {
    static get observedAttributes() { return ["size", "mood"]; }
    constructor() {
      super();
      this._id = ++uid;
      var root = this.attachShadow({ mode: "open" });
      root.innerHTML = "<style>" + CSS + "</style>" + svg(this._id);
      var q = function (s) { return root.querySelector(s); };
      this._svg = q("svg"); this._hop = q(".hop"); this._eyes = q(".eyes-open"); this._line = q(".eyes-line");
      this._mouth = q(".mouth-line"); this._grin = q(".mouth-grin"); this._o = q(".mouth-o"); this._yawn = q(".mouth-yawn");
      this._worry = q(".mouth-worry"); this._arm = q(".arm"); this._listen = q(".listen"); this._zz = q(".zz");
      this._stars = q(".stars"); this._feet = q(".feet"); this._hearts = q(".hearts");
      this._react = null;
      var self = this;
      this.addEventListener("pointerenter", function () { if (!self._react) self._face("happy"); });
      this.addEventListener("pointerleave", function () { if (!self._react) self._face(); });
      this.addEventListener("click", function () { if (!self.hasAttribute("no-tap")) self.giggle(); });
      this.addEventListener("keydown", function (e) { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); self.giggle(); } });
    }
    connectedCallback() {
      this.style.setProperty("--size", (this.getAttribute("size") || 64) + "px");
      var label = this.getAttribute("label");
      if (label) { this.setAttribute("role", "button"); this.setAttribute("aria-label", label); if (!this.hasAttribute("tabindex")) this.tabIndex = 0; }
      else this.setAttribute("aria-hidden", "true");
      all.add(this);
      this._face();
      this._blinkLoop();
    }
    disconnectedCallback() { all.delete(this); clearTimeout(this._bt); }
    attributeChangedCallback(n, o, v) {
      if (n === "size") this.style.setProperty("--size", (v || 64) + "px");
      if (n === "mood" && this.isConnected) this._face();
    }
    get mood() { return this.getAttribute("mood") || "idle"; }
    set walking(on) { this._walking = !!on; this._face(); }

    /** Faces from Momo.kt (moods + reactions). */
    _face(kind) {
      var m = this.mood, k = kind || this._react || m;
      var line = null, mouth = "smile";
      if (k === "happy" || k === "done" || k === "waving") line = P.happyEyes;
      if (k === "happy") mouth = "grin";
      if (k === "giggle") { line = P.squeezeEyes; mouth = "grin"; }
      if (k === "held") { line = P.squeezeEyes; mouth = "o"; }
      if (k === "dizzy") { line = P.swirl; mouth = "worry"; }
      if (k === "sleeping" || k === "yawn") line = P.sleepEyes;
      if (k === "yawn") mouth = "yawn";
      if (k === "blink") line = P.blinkEyes;
      if (k === "listening") mouth = "o";
      var show = function (el, on) { el.style.display = on ? "" : "none"; };
      show(this._eyes, !line); show(this._line, !!line);
      if (line) { this._line.setAttribute("d", line); this._line.setAttribute("stroke-width", k === "dizzy" ? "2" : "3"); }
      show(this._mouth, mouth === "smile"); show(this._grin, mouth === "grin"); show(this._o, mouth === "o");
      show(this._yawn, mouth === "yawn"); show(this._worry, mouth === "worry");
      show(this._arm, m === "waving" && !this._react);
      show(this._listen, m === "listening");
      show(this._zz, k === "sleeping");
      show(this._stars, k === "dizzy");
      show(this._feet, k === "held" || !!this._walking);
      this._svg.classList.toggle("idle", m === "idle" && !this._react && !this._walking && !reduced);
      this._svg.classList.toggle("held", k === "held");
      this._svg.classList.toggle("walking", !!this._walking && k !== "held");
    }
    _look() {
      if (!pointer || reduced) return;
      var r = this.getBoundingClientRect();
      if (!r.width) return;
      var dx = (pointer.x - (r.left + r.width / 2)) / (innerWidth / 2);
      var dy = (pointer.y - (r.top + r.height * 0.62)) / (innerHeight / 2);
      dx = Math.max(-1, Math.min(1, dx * 1.6)); dy = Math.max(-1, Math.min(1, dy * 1.6));
      if (this._flip) dx = -dx;
      this._eyes.setAttribute("transform", "translate(" + (dx * 2.2).toFixed(2) + " " + (dy * 2).toFixed(2) + ")");
    }
    _blinkLoop() {
      var self = this;
      clearTimeout(this._bt);
      if (reduced) return;
      this._bt = setTimeout(function () {
        if (!self._react && self.mood !== "sleeping" && self._eyes.style.display !== "none") {
          self._face("blink");
          setTimeout(function () { if (!self._react) self._face(); }, 140);
        }
        self._blinkLoop();
      }, 2600 + Math.random() * 3200);
    }
    /** Show an app reaction ("held", "dizzy", "giggle", "happy", "yawn") for [ms] (0 = until react(null)). */
    react(kind, ms) {
      var self = this;
      clearTimeout(this._rt);
      this._react = kind || null; this._face();
      if (kind && ms) this._rt = setTimeout(function () { self._react = null; self._face(); }, ms);
    }
    hop(kind) {
      this._hop.classList.remove("jump", "squash"); void this._hop.getBBox(); this._hop.classList.add(kind || "jump");
    }
    /** Tap: giggle, hop, three hearts — the app's Pet/Giggle reaction. */
    giggle() {
      var self = this;
      Sound.play(Math.random() < 0.5 ? "giggle" : "hello");
      this.react("giggle", 1100);
      this.hop("jump");
      if (!reduced) {
        this._hearts.innerHTML = [[88, 34], [22, 40], [70, 10]].map(function (o, i) {
          return '<g transform="translate(' + o[0] + ' ' + o[1] + ')"><path class="heart" style="animation-delay:' + i * 0.12 +
            's;transform-box:fill-box;transform-origin:center" d="' + P.heart + '" fill="#FF6F8B"/></g>';
        }).join("");
        clearTimeout(this._ht);
        this._ht = setTimeout(function () { self._hearts.innerHTML = ""; }, 1300);
      }
    }
  }
  customElements.define("momo-mascot", MomoMascot);
})();

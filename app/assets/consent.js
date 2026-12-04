(function () {
  if (window.__bastionConsent) return;
  window.__bastionConsent = 1;
  // Known consent pop-ups: press their "reject" / "only necessary" button.
  var SEL = [
    '#onetrust-reject-all-handler', '.ot-pc-refuse-all-handler',
    '#didomi-notice-disagree-button', '.didomi-continue-without-agreeing',
    '#CybotCookiebotDialogBodyButtonDecline', '#CybotCookiebotDialogBodyLevelButtonLevelOptinDeclineAll',
    '.fc-cta-do-not-consent', '#truste-consent-required', '.iubenda-cs-reject-btn', '.cm-btn-decline',
    '.cmplz-deny', '.cky-btn-reject', '.osano-cm-denyAll', '.cc-deny', '#axeptio_btn_dismiss',
    'button[data-cookiefirst-action="reject"]', '.moove-gdpr-infobar-reject-btn', '#cookie_action_close_header_reject',
    '[data-testid="uc-deny-all-button"]', 'ytm-consent-bump-v2-renderer button[aria-label^="Reject"]',
    'tp-yt-paper-dialog ytd-consent-bump-v2-lightbox button[aria-label^="Reject"]'
  ];
  var REJECT = /^\s*(reject all|reject|decline all|decline|refuse all|deny all|only necessary|necessary only|use necessary cookies only|only essential|essential only|essential cookies only|accept essential( cookies)?( only)?|accept necessary( cookies)?( only)?|allow necessary( cookies)?( only)?|save my preferences|save preferences|confirm my choices|confirm choices|continue without accepting|rifiuta tutto|rifiuta|alle ablehnen|ablehnen|tout refuser|refuser|rechazar todo|rechazar|rejeitar tudo|alles afwijzen|weigeren|odrzuć wszystko)\s*$/i;
  var consentHost = /^consent\.(youtube|google)\.|^consent\.yahoo\.|^guce\.|^myprivacy\.|(^|\.)youtube\.com$/.test(location.hostname);
  var done = false, tries = 0;
  function texts(el) { return [(el.textContent || '').trim(), (el.value || '').trim(), (el.getAttribute('aria-label') || '').trim()]; }
  function isReject(el) {
    var t = texts(el);
    for (var k = 0; k < t.length; k++) if (t[k] && t[k].length < 40 && REJECT.test(t[k])) return true;
    return /^reject the use of cookies/i.test(t[2]);
  }
  // Pop-up libraries that can be answered directly, even when the pop-up has no "reject" button
  function apiReject() {
    try {
      if (window.OneTrust && typeof OneTrust.RejectAll === 'function' && document.getElementById('onetrust-consent-sdk')) { OneTrust.RejectAll(); return true; }
      if (window.Cookiebot && typeof Cookiebot.submitCustomConsent === 'function' && document.getElementById('CybotCookiebotDialog')) { Cookiebot.submitCustomConsent(false, false, false); return true; }
      if (window.Didomi && typeof Didomi.setUserDisagreeToAll === 'function' && document.getElementById('didomi-host')) { Didomi.setUserDisagreeToAll(); return true; }
      if (window.UC_UI && typeof UC_UI.denyAllConsents === 'function' && document.getElementById('usercentrics-root')) { UC_UI.denyAllConsents(); return true; }
    } catch (e) {}
    return false;
  }
  // Answered: now hide whatever is left of the pop-up (until then it stays visible, so you can answer it)
  function markDone() {
    done = true;
    document.documentElement.classList.add('tern-cmp-ok');
    setTimeout(function () { document.documentElement.classList.add('tern-cmp-ok'); }, 1500);
  }
  function tryReject() {
    if (done || tries++ > 40) return;
    if (apiReject()) { markDone(); return; }
    for (var i = 0; i < SEL.length; i++) {
      var b = document.querySelector(SEL[i]);
      if (b) { b.click(); markDone(); return; }
    }
    // Google / YouTube / Yahoo full-page consent: the "Reject all" form button
    if (consentHost || document.querySelector('form[action*="consent"], [id*="consent" i] button, [class*="consent" i] button, [id*="cookie" i] button, [class*="cookie" i] button')) {
      var btns = document.querySelectorAll('button, input[type=submit], [role=button]');
      for (var j = 0; j < btns.length; j++) {
        if (isReject(btns[j]) && (consentHost || btns[j].closest('[id*="consent" i],[class*="consent" i],[id*="cookie" i],[class*="cookie" i],form[action*="consent"],ytm-consent-bump-v2-renderer,ytd-consent-bump-v2-lightbox'))) {
          btns[j].click(); markDone(); return;
        }
      }
    }
  }
  tryReject();
  if (done) return;
  var pending = false;
  var mo = new MutationObserver(function () {
    if (pending || done) return;
    pending = true;
    setTimeout(function () { pending = false; tryReject(); if (done) mo.disconnect(); }, 300);
  });
  mo.observe(document.documentElement, { childList: true, subtree: true });
  setTimeout(function () { mo.disconnect(); }, 15000);
})();

// Cookie pop-ups we hide (or reject) can leave their dimmed backdrop behind: a see-through layer over the whole
// page that greys it out and swallows every tap. Find such layers and remove them, and undo the scroll lock.
(function () {
  if (window.__ternUnblock) return;
  window.__ternUnblock = 1;
  var CONSENT = '[id*="cookie" i],[class*="cookie" i],[id*="consent" i],[class*="consent" i],[id*="gdpr" i],[class*="gdpr" i],[id*="onetrust" i],[id^="sp_message" i],[class*="cmp" i],[id*="cmp" i],[id*="didomi" i],[id*="usercentrics" i],[class*="privacy" i]';
  function alphaOf(c) {
    var m = /rgba?\(([^)]+)\)/.exec(c || '');
    if (!m) return c && c !== 'transparent' ? 1 : 0;
    var p = m[1].split(/[ ,\/]+/).filter(Boolean);
    return p.length > 3 ? parseFloat(p[3]) : 1;
  }
  function visible(el) {
    var s = getComputedStyle(el);
    return s.display !== 'none' && s.visibility !== 'hidden' && parseFloat(s.opacity) > 0.02;
  }
  function backdrop(el) {
    var s = getComputedStyle(el);
    if (s.position !== 'fixed' && s.position !== 'absolute') return false;
    if (!visible(el)) return false;
    var r = el.getBoundingClientRect();
    if (r.width < innerWidth * 0.9 || r.height < innerHeight * 0.85 || r.top > 10 || r.left > 10) return false;
    if ((el.innerText || '').trim().length > 30) return false;          // real content, not a scrim
    if (el.querySelector('img,video,iframe,canvas,svg,input,button')) return false;
    var a = alphaOf(s.backgroundColor), op = parseFloat(s.opacity);
    var dim = (a > 0.05 && a < 0.97) || (op < 0.97 && a > 0) || (s.backdropFilter && s.backdropFilter !== 'none');
    return dim;
  }
  // Only clean up what's left over while the page loads. Once you start using the page, its own pop-ups
  // (filters, menus, sign-in boxes) are yours: touching them could break how the site closes them.
  var touched = false;
  ['pointerdown', 'touchstart', 'keydown'].forEach(function (ev) { addEventListener(ev, function () { touched = true; }, { capture: true, passive: true }); });
  function run() {
    if (touched) return;
    try {
      // only on pages that had (or still have, hidden) a consent pop-up
      var c = document.querySelectorAll(CONSENT), shown = false, any = c.length > 0;
      for (var i = 0; i < c.length && i < 60; i++) { var r = c[i].getBoundingClientRect(); if (visible(c[i]) && r.height > 60 && r.width > 200) { shown = true; break; } }
      if (shown) return;
      var cands = document.querySelectorAll('body > *, body > * > *, body > * > * > *');
      var fixed = 0;
      for (var j = 0; j < cands.length && j < 1500; j++) {
        var el = cands[j];
        if (!backdrop(el)) continue;
        // an orphaned backdrop has nothing on top of it: wherever you'd tap, you hit the backdrop itself
        // (a real pop-up would sit above it). Pages that had a consent box get the benefit of the doubt.
        var orphan = true, pts = [[0.5, 0.5], [0.5, 0.3], [0.5, 0.7], [0.3, 0.5], [0.7, 0.5]];
        for (var q = 0; q < pts.length; q++) {
          var hit = document.elementFromPoint(innerWidth * pts[q][0], innerHeight * pts[q][1]);
          if (hit && hit !== el && !el.contains(hit)) { orphan = false; break; }
        }
        if (orphan) { el.style.setProperty('display', 'none', 'important'); fixed++; }
      }
      if (!fixed) return;
      [document.documentElement, document.body].forEach(function (e) {
        if (!e) return;
        var s = getComputedStyle(e);
        if (s.overflow === 'hidden' || s.overflowY === 'hidden') e.style.setProperty('overflow', 'auto', 'important');
        if (s.pointerEvents === 'none') e.style.setProperty('pointer-events', 'auto', 'important');
        if (e === document.body && s.position === 'fixed') e.style.setProperty('position', 'static', 'important');
      });
      // content made "inert" while the pop-up was open
      var inert = document.querySelectorAll('body > [inert], body > [aria-hidden="true"][inert]');
      for (var k = 0; k < inert.length; k++) inert[k].removeAttribute('inert');
    } catch (e) {}
  }
  [600, 1500, 3000, 6000].forEach(function (t) { setTimeout(run, t); });
  var pending = false;
  var mo = new MutationObserver(function () {
    if (pending) return;
    pending = true;
    setTimeout(function () { pending = false; run(); }, 400);
  });
  mo.observe(document.documentElement, { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'style'] });
  setTimeout(function () { mo.disconnect(); }, 15000);
})();

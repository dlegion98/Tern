(function () {
  if (window.__bastionAAB) return;
  window.__bastionAAB = 1;
  // "Ad blocker detected" walls: find the pop-up by what it says, remove it and its backdrop, undo the blur/scroll lock.
  var AB = /(ad[\s\-]?block(er|ing)?|blocc\w*\s+(degli\s+|della\s+|di\s+)?(pubblicit|annunc)|werbeblocker|bloqueur\s+de\s+pub|bloqueador\s+de\s+anuncios|content\s+blocker)/i;
  var ASK = /(rilevat|detect|erkannt|d[ée]tect|detectad|disattiv|disabl|turn(ing)?\s+off|whitelist|allow\s?list|esclusion|deaktivier|d[ée]sactiv|desactiv|pause|support\s+us|sostien|unterst[üu]tz|soutenez)/i;
  var removed = 0;

  function big(el) {
    var r = el.getBoundingClientRect();
    return r.width >= innerWidth * 0.85 && r.height >= innerHeight * 0.6;
  }
  function floating(el) {
    var s = getComputedStyle(el);
    return (s.position === 'fixed' || s.position === 'sticky' || (s.position === 'absolute' && parseInt(s.zIndex, 10) > 100));
  }
  function unlock() {
    [document.documentElement, document.body].forEach(function (e) {
      if (!e) return;
      e.style.setProperty('overflow', 'auto', 'important');
      e.style.removeProperty('position');
      ['modal-open', 'no-scroll', 'noscroll', 'overflow-hidden', 'stop-scrolling', 'adblock-active'].forEach(function (c) { e.classList.remove(c); });
    });
    // un-blur the page that was dimmed behind the pop-up
    var kids = document.body ? document.body.querySelectorAll('body > *, body > * > *') : [];
    for (var i = 0; i < kids.length; i++) {
      var f = getComputedStyle(kids[i]).filter;
      if (f && f.indexOf('blur') >= 0) kids[i].style.setProperty('filter', 'none', 'important');
    }
  }
  function check(el) {
    if (!el.isConnected) return;
    var t = el.textContent;
    if (!t || t.length > 1800 || !AB.test(t) || !ASK.test(t)) return;
    // climb to the outermost floating container of this message
    var box = null, cur = el;
    while (cur && cur !== document.body && cur !== document.documentElement) {
      if (floating(cur)) box = cur;
      cur = cur.parentElement;
    }
    if (!box) {
      // not floating: only remove if it covers the screen (an interstitial)
      if (!big(el)) return;
      box = el;
    }
    var parent = box.parentElement;
    box.remove();
    removed++;
    // full-screen dim layers left behind
    if (parent) {
      var sibs = parent.children;
      for (var j = sibs.length - 1; j >= 0; j--) {
        var s = sibs[j];
        if (floating(s) && big(s) && (s.textContent || '').trim().length < 40) s.remove();
      }
    }
    unlock();
  }
  var SELS = 'div,section,aside,dialog,[role=dialog]';
  function scan(root) {
    root = root || document.body || document.documentElement;
    // cheap first: skip whole subtrees that can't contain the message
    var all = root.textContent;
    if (!all || !AB.test(all)) return;
    if (root.matches && root.matches(SELS)) check(root);
    var nodes = root.querySelectorAll(SELS);
    for (var i = 0; i < nodes.length; i++) check(nodes[i]);
  }
  function run(root) { try { scan(root); } catch (e) {} }
  run();
  // After that, only look at what changed (new or re-styled elements), not the whole page every time:
  // a full rescan on busy pages (carousels, live feeds) used to cost a lot of CPU.
  var queue = [], pending = false;
  function flush() {
    pending = false;
    var q = queue; queue = [];
    var seen = new Set();
    for (var i = 0; i < q.length && i < 200; i++) {
      var n = q[i];
      if (seen.has(n)) continue;
      seen.add(n);
      run(n);
    }
  }
  var mo = new MutationObserver(function (recs) {
    for (var i = 0; i < recs.length; i++) {
      var r = recs[i];
      if (r.type === 'attributes') { if (r.target.nodeType === 1) queue.push(r.target); }
      else for (var k = 0; k < r.addedNodes.length; k++) { var a = r.addedNodes[k]; if (a.nodeType === 1) queue.push((a.parentElement && a.parentElement.closest(SELS)) || a); }
    }
    if (queue.length > 600) queue = queue.slice(-600);
    if (!pending && queue.length) { pending = true; setTimeout(flush, 250); }
  });
  mo.observe(document.documentElement, { childList: true, subtree: true, attributes: true, attributeFilter: ['style', 'class'] });
  setTimeout(function () { run(); }, 1500);
  setTimeout(function () { run(); }, 4000);
  setTimeout(function () { mo.disconnect(); }, 30000);
})();

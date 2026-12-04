// The toolbar floats over the bottom of the page. Lift the site's own bottom bars, buttons and chat bubbles
// above it, and add room at the end of the page so the last content can scroll clear of it.
(function (H) {
  window.__ternBarH = H;
  function bigPanel(el) {
    var found = null;
    for (var p = el; p && p !== document.body && p !== document.documentElement; p = p.parentElement) {
      var cs = getComputedStyle(p);
      if (cs.position !== 'fixed') continue;
      var r = p.getBoundingClientRect();
      if (r.height >= innerHeight * 0.55 && r.bottom >= innerHeight - 4) found = p;
    }
    return found;
  }
  function shrink(p, h, again) {
    if (!again) {
      p.setAttribute('data-tern-shrink', '1');
      p.setAttribute('data-tern-ob', p.style.getPropertyValue('bottom') || '');
      p.setAttribute('data-tern-oh', p.style.getPropertyValue('height') || '');
      p.setAttribute('data-tern-omh', p.style.getPropertyValue('max-height') || '');
    }
    var put = function (k, v) { if (v) p.style.setProperty(k, v); else p.style.removeProperty(k); };
    put('bottom', p.getAttribute('data-tern-ob'));
    put('height', p.getAttribute('data-tern-oh'));
    put('max-height', p.getAttribute('data-tern-omh'));
    if (!h) return;
    var r = p.getBoundingClientRect();
    if (r.height < 10) return;                       // closed / hidden right now
    p.style.setProperty('bottom', h + 'px', 'important');
    r = p.getBoundingClientRect();
    if (r.bottom > innerHeight - h + 2) {            // height set explicitly (100vh / 100%): cap it
      var nh = Math.max(120, innerHeight - h - Math.max(0, r.top));
      p.style.setProperty('height', nh + 'px', 'important');
      p.style.setProperty('max-height', nh + 'px', 'important');
    }
  }
  if (!window.__ternLift) {
    window.__ternLift = function () {
      var h = window.__ternBarH || 0;
      try {
        var st = document.getElementById('__tern_pad');
        if (!st) { st = document.createElement('style'); st.id = '__tern_pad'; (document.head || document.documentElement).appendChild(st); }
        st.textContent = h ? 'html::after{content:"";display:block;height:' + h + 'px;pointer-events:none}' : '';
        // full-height panels (filters, menus, side sheets) end above the bar instead, so everything inside them,
        // including their own "Show results" button, can scroll into view
        var shr = document.querySelectorAll('[data-tern-shrink]');
        for (var x = 0; x < shr.length; x++) shrink(shr[x], h, true);
        // already lifted: keep them in step with the bar's height
        var done = document.querySelectorAll('[data-tern-lift]');
        for (var i = 0; i < done.length; i++) {
          var o = parseFloat(done[i].getAttribute('data-tern-lift')) || 0;
          done[i].style.setProperty('bottom', (o + h) + 'px', 'important');
        }
        if (!h) return;
        // find what sits on the bottom edge (sample along it) and lift fixed / sticky things anchored there
        var seen = [], ys = [innerHeight - 3, innerHeight - Math.max(4, h * 0.6)];
        for (var k = 1; k < 16; k++) {
          var stack = document.elementsFromPoint(innerWidth * (k % 8 + 0.5) / 8, ys[k < 8 ? 0 : 1]);
          for (var j = 0; j < stack.length; j++) {
            var el = stack[j];
            var panel = bigPanel(el);
            if (panel) { if (!panel.hasAttribute('data-tern-shrink')) shrink(panel, h, false); continue; }
            while (el && el !== document.body && el !== document.documentElement) {
              if (seen.indexOf(el) < 0) {
                seen.push(el);
                var cs = getComputedStyle(el);
                if ((cs.position === 'fixed' || cs.position === 'sticky') && !el.hasAttribute('data-tern-lift')) {
                  var r = el.getBoundingClientRect();
                  if (r.bottom > innerHeight - h && r.top > innerHeight * 0.35 && r.height < innerHeight * 0.6) {
                    var b = parseFloat(cs.bottom) || 0;
                    el.setAttribute('data-tern-lift', b);
                    el.style.setProperty('bottom', (b + h) + 'px', 'important');
                  }
                  break;
                }
              }
              el = el.parentElement;
            }
          }
        }
      } catch (e) {}
    };
    // a frame Shield blocked: hide it and the floating box it lived in (a chat window, an ad overlay…)
    addEventListener('message', function (e) {
      if (e.data !== '__tern_blocked_frame') return;
      var fr = document.querySelectorAll('iframe');
      for (var i = 0; i < fr.length; i++) {
        if (fr[i].contentWindow !== e.source) continue;
        var el = fr[i], box = null;
        while (el && el !== document.body) {
          var cs = getComputedStyle(el);
          if ((cs.position === 'fixed' || cs.position === 'absolute') && (el.innerText || '').trim().length < 80) box = el;
          if (cs.position === 'fixed') break;
          el = el.parentElement;
        }
        (box || fr[i]).style.setProperty('display', 'none', 'important');
        window.__ternUnstick && window.__ternUnstick(true);
      }
    });
    // "Unstick this page": remove whatever invisible or empty layer covers the page and undo scroll locks
    window.__ternUnstick = function (quiet) {
      var n = 0;
      try {
        var pts = [[0.5, 0.5], [0.5, 0.3], [0.5, 0.7], [0.3, 0.5], [0.7, 0.5]];
        for (var q = 0; q < pts.length; q++) {
          var el = document.elementFromPoint(innerWidth * pts[q][0], innerHeight * pts[q][1]), top = null;
          while (el && el !== document.body && el !== document.documentElement) {
            var cs = getComputedStyle(el), r = el.getBoundingClientRect();
            if ((cs.position === 'fixed' || cs.position === 'absolute') && r.width > innerWidth * 0.6 && r.height > innerHeight * 0.5) top = el;
            el = el.parentElement;
          }
          if (top && !quiet) { top.style.setProperty('display', 'none', 'important'); n++; }
        }
        [document.documentElement, document.body].forEach(function (e) {
          if (!e) return;
          var s = getComputedStyle(e);
          if (s.overflow === 'hidden' || s.overflowY === 'hidden') { e.style.setProperty('overflow', 'auto', 'important'); n++; }
          if (s.pointerEvents === 'none') { e.style.setProperty('pointer-events', 'auto', 'important'); n++; }
          if (s.touchAction === 'none') { e.style.setProperty('touch-action', 'auto', 'important'); n++; }
          if (e === document.body && s.position === 'fixed') { e.style.setProperty('position', 'static', 'important'); n++; }
        });
        var inert = document.querySelectorAll('[inert]');
        for (var k = 0; k < inert.length; k++) { inert[k].removeAttribute('inert'); n++; }
      } catch (e) {}
      return n;
    };
    var pend = false;
    var mo = new MutationObserver(function (recs) {
      if (pend) return;
      var ours = true;   // ignore the style changes Tern itself just made
      for (var i = 0; i < recs.length; i++) {
        var t = recs[i].target;
        if (recs[i].type !== 'attributes' || !(t.hasAttribute && (t.hasAttribute('data-tern-lift') || t.hasAttribute('data-tern-shrink')))) { ours = false; break; }
      }
      if (ours) return;
      pend = true;
      setTimeout(function () { pend = false; window.__ternLift(); }, 700);
    });
    mo.observe(document.documentElement, { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'style', 'open', 'aria-hidden'] });
    
    addEventListener('resize', function () { window.__ternLift(); });
    [800, 2500, 6000].forEach(function (t) { setTimeout(function () { window.__ternLift(); }, t); });
  }
  window.__ternLift();
})

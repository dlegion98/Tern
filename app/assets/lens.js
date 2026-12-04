/* Tern page tools inspired by Lens: smart-button detection, Inspect (font, colours, contrast, size),
   forms that survive reloads, and Copy as Markdown. Each tool is a function on window.__tern. */
(function () {
  if (window.__tern) return;
  var T = window.__tern = {};

  // ---------------------------------------------------------------- what this page could use
  T.detect = function () {
    var ps = document.querySelectorAll('article p, main p, p'), n = 0;
    for (var i = 0; i < ps.length && i < 300; i++) if ((ps[i].innerText || '').length > 120) n++;
    var v = document.querySelector('video');
    var lang = (document.documentElement.getAttribute('lang') || '').slice(0, 2).toLowerCase();
    return JSON.stringify({ article: n >= 4, lang: lang, video: !!(v && (v.duration > 20 || v.readyState === 0)) });
  };

  // ---------------------------------------------------------------- Inspect: tap anything
  function lum(c) {
    var m = c.match(/[\d.]+/g); if (!m) return 1;
    var r = [m[0], m[1], m[2]].map(function (v) { v = v / 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); });
    return 0.2126 * r[0] + 0.7152 * r[1] + 0.0722 * r[2];
  }
  function bgOf(el) {
    while (el && el !== document.documentElement) {
      var b = getComputedStyle(el).backgroundColor;
      if (b && !/rgba\(0, 0, 0, 0\)|transparent/.test(b)) return b;
      el = el.parentElement;
    }
    return 'rgb(255, 255, 255)';
  }
  function hex(c) {
    var m = c.match(/[\d.]+/g); if (!m) return c;
    return '#' + [0, 1, 2].map(function (i) { return ('0' + (+m[i]).toString(16)).slice(-2); }).join('').toUpperCase();
  }
  T.inspect = function () {
    if (T.inspecting) return;
    T.inspecting = true;
    var box = document.createElement('div'), card = document.createElement('div');
    box.style.cssText = 'position:fixed;pointer-events:none;z-index:2147483646;border:2px solid #2a7cf0;background:rgba(42,124,240,.12);border-radius:4px;display:none';
    card.style.cssText = 'position:fixed;left:12px;right:12px;bottom:16px;z-index:2147483647;background:#111;color:#f2f2f3;font:13px/1.5 system-ui,sans-serif;padding:14px 16px;border-radius:18px;box-shadow:0 8px 30px rgba(0,0,0,.35)';
    card.innerHTML = '<b style="font-size:15px">Inspect</b><div id="__ti">Tap any text or element on the page.</div><button id="__td" style="margin-top:10px;background:#2a7cf0;color:#fff;border:0;border-radius:14px;padding:7px 16px;font:600 13px system-ui">Done</button>';
    document.documentElement.appendChild(box);
    document.documentElement.appendChild(card);
    function done() { T.inspecting = false; box.remove(); card.remove(); document.removeEventListener('click', pick, true); }
    card.querySelector('#__td').addEventListener('click', function (e) { e.stopPropagation(); done(); });
    function pick(e) {
      if (card.contains(e.target)) return;
      e.preventDefault(); e.stopPropagation();
      var el = e.target, s = getComputedStyle(el), r = el.getBoundingClientRect();
      box.style.display = 'block';
      box.style.left = r.left + 'px'; box.style.top = r.top + 'px'; box.style.width = r.width + 'px'; box.style.height = r.height + 'px';
      var fg = s.color, bg = bgOf(el), L1 = lum(fg), L2 = lum(bg);
      var ratio = (Math.max(L1, L2) + 0.05) / (Math.min(L1, L2) + 0.05);
      var grade = ratio >= 7 ? 'AAA' : ratio >= 4.5 ? 'AA' : ratio >= 3 ? 'AA large text only' : 'Fails';
      var family = s.fontFamily.split(',')[0].replace(/["']/g, '');
      var sw = function (c) { return '<span style="display:inline-block;width:12px;height:12px;border-radius:4px;vertical-align:-1px;margin-right:4px;border:1px solid #555;background:' + c + '"></span>'; };
      card.querySelector('#__ti').innerHTML =
        '<div><b>Font</b> ' + family + ' · ' + s.fontSize + ' · weight ' + s.fontWeight + ' · line ' + s.lineHeight + '</div>' +
        '<div><b>Text</b> ' + sw(fg) + hex(fg) + ' &nbsp; <b>Background</b> ' + sw(bg) + hex(bg) + '</div>' +
        '<div><b>Contrast</b> ' + ratio.toFixed(2) + ':1 · ' + grade + '</div>' +
        '<div><b>Size</b> ' + Math.round(r.width) + ' × ' + Math.round(r.height) + ' · &lt;' + el.tagName.toLowerCase() + '&gt;</div>';
    }
    document.addEventListener('click', pick, true);
  };

  // ---------------------------------------------------------------- forms that survive a reload or crash
  T.forms = function () {
    try {
      var key = '__tern_forms:' + location.pathname, saved = JSON.parse(localStorage.getItem(key) || 'null');
      function skip(el) {
        var t = (el.type || '').toLowerCase(), ac = (el.getAttribute('autocomplete') || '').toLowerCase();
        return /password|hidden|file|submit|button|checkbox|radio/.test(t) || /^cc-|one-time-code/.test(ac) || /card|cvc|cvv|iban|ssn/i.test(el.name || el.id || '');
      }
      function fields() { return Array.prototype.slice.call(document.querySelectorAll('input,textarea')).filter(function (e) { return !skip(e); }); }
      function id(el, i) { return el.name ? 'n:' + el.name : el.id ? 'i:' + el.id : 'x:' + i; }
      if (saved && Date.now() - saved.t < 2 * 3600 * 1000) {
        var restored = 0;
        fields().forEach(function (el, i) {
          var v = saved.f[id(el, i)];
          if (v && !el.value) { el.value = v; el.dispatchEvent(new Event('input', { bubbles: true })); restored++; }
        });
        if (restored) T.restored = restored;
      }
      var timer;
      document.addEventListener('input', function (e) {
        if (!e.isTrusted || !e.target || skip(e.target)) return;
        if (!T.dirty) { T.dirty = true; try { BastionAF.typing(true); } catch (x) {} }
        clearTimeout(timer);
        timer = setTimeout(function () {
          var f = {}, any = false;
          fields().forEach(function (el, i) { if (el.value && el.value.length < 5000) { f[id(el, i)] = el.value; any = true; } });
          if (any) localStorage.setItem(key, JSON.stringify({ t: Date.now(), f: f }));
        }, 400);
      }, true);
      document.addEventListener('submit', function () { localStorage.removeItem(key); T.dirty = false; try { BastionAF.typing(false); } catch (x) {} }, true);
    } catch (e) {}
    return T.restored || 0;
  };

  // ---------------------------------------------------------------- Copy as Markdown
  T.markdown = function (html, title, url) {
    var doc = new DOMParser().parseFromString('<div>' + html + '</div>', 'text/html');
    function abs(u) { try { return new URL(u, url).href; } catch (e) { return u; } }
    function inline(n) {
      var out = '';
      n.childNodes.forEach(function (c) {
        if (c.nodeType === 3) { out += c.textContent.replace(/\s+/g, ' '); return; }
        if (c.nodeType !== 1) return;
        var t = c.tagName.toLowerCase(), inner = inline(c);
        if (t === 'a') out += inner.trim() ? '[' + inner.trim() + '](' + abs(c.getAttribute('href') || '') + ')' : '';
        else if (t === 'strong' || t === 'b') out += inner.trim() ? '**' + inner.trim() + '**' : '';
        else if (t === 'em' || t === 'i') out += inner.trim() ? '*' + inner.trim() + '*' : '';
        else if (t === 'code') out += '`' + c.textContent + '`';
        else if (t === 'br') out += '  \n';
        else if (t === 'img') out += '![' + (c.getAttribute('alt') || '') + '](' + abs(c.getAttribute('src') || '') + ')';
        else out += inner;
      });
      return out;
    }
    function block(n, depth) {
      var out = '';
      n.childNodes.forEach(function (c) {
        if (c.nodeType === 3) { var tx = c.textContent.trim(); if (tx) out += tx + '\n\n'; return; }
        if (c.nodeType !== 1) return;
        var t = c.tagName.toLowerCase();
        if (/^h[1-6]$/.test(t)) out += '#'.repeat(+t[1]) + ' ' + inline(c).trim() + '\n\n';
        else if (t === 'p') { var p = inline(c).trim(); if (p) out += p + '\n\n'; }
        else if (t === 'ul' || t === 'ol') {
          var k = 1;
          Array.prototype.forEach.call(c.children, function (li) {
            if (li.tagName.toLowerCase() !== 'li') return;
            out += '  '.repeat(depth) + (t === 'ol' ? (k++) + '. ' : '- ') + inline(li).trim() + '\n';
          });
          out += '\n';
        }
        else if (t === 'blockquote') out += block(c, depth).trim().split('\n').map(function (l) { return '> ' + l; }).join('\n') + '\n\n';
        else if (t === 'pre') out += '```\n' + c.textContent.replace(/\n$/, '') + '\n```\n\n';
        else if (t === 'img') out += inline({ childNodes: [c] }) + '\n\n';
        else if (t === 'hr') out += '---\n\n';
        else if (t === 'figure') { out += block(c, depth); }
        else if (t === 'figcaption') out += '*' + inline(c).trim() + '*\n\n';
        else out += block(c, depth);
      });
      return out;
    }
    var body = block(doc.body.firstChild, 0).replace(/\n{3,}/g, '\n\n').trim();
    return '# ' + title + '\n\n' + 'Source: <' + url + '>\n\n' + body + '\n';
  };
})();

(function () {
  if (window.__bastionAF) return;
  window.__bastionAF = 1;
  if (window.top !== window) return; // only the main page is filled
  function all(sel, root) { return Array.prototype.slice.call((root || document).querySelectorAll(sel)); }
  function shown(el) {
    if (!el || el.disabled || el.readOnly) return false;
    var r = el.getBoundingClientRect();
    if (r.width < 2 || r.height < 2) return false;
    var s = getComputedStyle(el);
    return s.visibility !== 'hidden' && s.display !== 'none' && s.opacity !== '0';
  }
  function pwFields(root) { return all('input[type=password]', root).filter(shown); }
  function textLike(i) { return /^(text|email|tel|search|)$/i.test(i.type || '') && shown(i); }
  /** The username box that goes with a password box: the closest text box before it. */
  function userFor(pw) {
    var scope = pw.form || document;
    var ins = all('input', scope).filter(textLike);
    var cand = null;
    for (var i = 0; i < ins.length; i++) if (ins[i].compareDocumentPosition(pw) & Node.DOCUMENT_POSITION_FOLLOWING) cand = ins[i];
    if (!cand) {
      var named = all('input[autocomplete=username],input[type=email],input[name*=user i],input[name*=email i],input[id*=user i],input[id*=email i]').filter(shown);
      cand = named[0] || null;
    }
    return cand;
  }
  var valueSetter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
  var taSetter = Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value').set;
  function set(el, v) {
    if (!el || v == null) return;
    filling = true;
    try { el.focus(); } catch (e) {}
    (el.tagName === 'TEXTAREA' ? taSetter : valueSetter).call(el, String(v));
    el.dispatchEvent(new Event('input', { bubbles: true }));
    el.dispatchEvent(new Event('change', { bubbles: true }));
    el.dispatchEvent(new KeyboardEvent('keyup', { bubbles: true }));
    filling = false;
  }
  function labelOf(el) {
    var t = '';
    try { if (el.labels && el.labels[0]) t = el.labels[0].textContent; } catch (e) {}
    var lb = el.getAttribute('aria-labelledby');
    if (lb) { var e2 = document.getElementById(lb); if (e2) t += ' ' + e2.textContent; }
    return t;
  }
  function describe(el) {
    return ((el.name || '') + ' ' + (el.id || '') + ' ' + (el.placeholder || '') + ' ' + (el.getAttribute('aria-label') || '') + ' ' + labelOf(el)).toLowerCase();
  }
  var AC = {
    'name': 'name', 'given-name': 'given', 'additional-name': null, 'family-name': 'family', 'email': 'email', 'tel': 'tel', 'tel-national': 'tel',
    'street-address': 'street', 'address-line1': 'line1', 'address-line2': 'line2', 'address-level2': 'city', 'address-level1': 'region',
    'postal-code': 'postcode', 'country': 'country', 'country-name': 'countryName', 'organization': 'org',
    'cc-name': 'ccName', 'cc-number': 'ccNumber', 'cc-exp': 'ccExp', 'cc-exp-month': 'ccMonth', 'cc-exp-year': 'ccYear', 'cc-csc': null, 'cc-type': null
  };
  var RULES = [
    [/card.?(number|no\b|num)|cc.?num|cardnumber|kartennummer|numero.?carta/, 'ccNumber'],
    [/name.{0,12}card|card.?holder|cardholder|cc.?name|name on card/, 'ccName'],
    [/(exp|expiry|expiration).{0,8}(month|mm\b)|cc.?month|exp.?m\b/, 'ccMonth'],
    [/(exp|expiry|expiration).{0,8}(year|yy)|cc.?year|exp.?y\b/, 'ccYear'],
    [/expir|exp.?date|mm.?\/?.?yy|valid.?thru/, 'ccExp'],
    [/cvc|cvv|security.?code|csc/, null],
    [/first.?name|given.?name|forename|fname/, 'given'],
    [/last.?name|surname|family.?name|lname/, 'family'],
    [/full.?name|^\s*name\b|your.?name|\bname\b/, 'name'],
    [/e-?mail/, 'email'],
    [/phone|mobile|\btel\b|telephone/, 'tel'],
    [/address.?(line)?.?2|apartment|\bflat\b|suite|\bapt\b|unit/, 'line2'],
    [/address|street|line.?1|house/, 'line1'],
    [/post.?code|postal|zip/, 'postcode'],
    [/\bcity\b|\btown\b|locality/, 'city'],
    [/county|\bstate\b|province|region/, 'region'],
    [/country/, 'countryName'],
    [/company|organi[sz]ation|business/, 'org']
  ];
  function keyOf(el) {
    if (el.type === 'password' || el.type === 'hidden' || el.type === 'checkbox' || el.type === 'radio' || el.type === 'submit') return null;
    var ac = (el.getAttribute('autocomplete') || '').toLowerCase().replace(/section-\S+\s+/, '').replace(/^(shipping|billing)\s+/, '').trim();
    if (ac in AC) return AC[ac];
    var d = describe(el);
    for (var i = 0; i < RULES.length; i++) if (RULES[i][0].test(d)) return RULES[i][1];
    return null;
  }
  function kindOf(el) {
    if (!(el instanceof HTMLInputElement) && !(el instanceof HTMLSelectElement) && !(el instanceof HTMLTextAreaElement)) return null;
    if (el.type === 'password') {
      var ac = (el.getAttribute('autocomplete') || '').toLowerCase();
      var d = describe(el);
      var isNew = ac === 'new-password' || /new|confirm|repeat|create|choose/.test(d) || (el.form && pwFields(el.form).length > 1);
      return isNew ? 'newpw' : 'pw';
    }
    var k = keyOf(el);
    if (k && /^cc/.test(k)) return 'card';
    var ac2 = (el.getAttribute('autocomplete') || '').toLowerCase();
    if (/username/.test(ac2)) return 'user';
    var pws = pwFields(el.form || document);
    if (pws.length && textLike(el) && userFor(pws[0]) === el) return 'user';
    if (k) return 'address';
    return null;
  }
  var lastKind = null, filling = false;
  document.addEventListener('focusin', function (e) {
    if (filling) return;
    var k = kindOf(e.target);
    lastKind = k;
    try { BastionAF.focus(k || '', location.href); } catch (x) {}
  }, true);

  window.__bastionFillLogin = function (u, p) {
    var a = document.activeElement;
    var pws = pwFields();
    var pw = a && a.type === 'password' ? a : pws[0];
    if (pw) {
      var uf = userFor(pw);
      if (uf && u) set(uf, u);
      set(pw, p);
    } else if (a && a.tagName === 'INPUT' && u) {
      set(a, u); // username-first sign-in pages (password comes on the next step)
    }
    return !!(pw || a);
  };
  window.__bastionFillNewPw = function (p) {
    var a = document.activeElement;
    var scope = (a && a.form) || document;
    pwFields(scope).forEach(function (f) { if ((f.getAttribute('autocomplete') || '') !== 'current-password') set(f, p); });
  };
  window.__bastionFillProfile = function (prof) {
    var a = document.activeElement;
    var scope = (a && a.form) || document;
    var n = 0;
    all('input,select,textarea', scope).forEach(function (el) {
      if (!shown(el)) return;
      var k = keyOf(el);
      if (!k) return;
      var v = prof[k];
      if ((v == null || v === '') && k === 'name' && (prof.given || prof.family)) v = ((prof.given || '') + ' ' + (prof.family || '')).trim();
      if ((v == null || v === '') && k === 'street') v = [prof.line1, prof.line2].filter(Boolean).join('\n');
      if ((v == null || v === '') && k === 'line1' && prof.street) v = prof.street.split('\n')[0];
      if ((v == null || v === '') && k === 'given' && prof.name) v = prof.name.split(' ')[0];
      if ((v == null || v === '') && k === 'family' && prof.name) v = prof.name.split(' ').slice(1).join(' ');
      if ((v == null || v === '') && k === 'country' && prof.countryName) v = prof.countryName;
      if ((v == null || v === '') && k === 'ccExp' && prof.ccMonth) v = ('0' + prof.ccMonth).slice(-2) + '/' + String(prof.ccYear || '').slice(-2);
      if (v == null || v === '') return;
      if (el.tagName === 'SELECT') pick(el, v, k);
      else set(el, k === 'ccNumber' ? String(v).replace(/\s/g, '') : v);
      n++;
    });
    return n;
  };
  function pick(sel, v, k) {
    var want = String(v).toLowerCase();
    var alts = [want];
    if (k === 'ccMonth') alts = [String(+v), ('0' + v).slice(-2)];
    if (k === 'ccYear') alts = [String(v), String(v).slice(-2)];
    for (var i = 0; i < sel.options.length; i++) {
      var o = sel.options[i], ov = o.value.toLowerCase(), ot = o.text.toLowerCase().trim();
      for (var j = 0; j < alts.length; j++) {
        if (ov === alts[j] || ot === alts[j] || (want.length > 3 && ot.indexOf(want) === 0)) {
          sel.selectedIndex = i;
          sel.dispatchEvent(new Event('change', { bubbles: true }));
          return;
        }
      }
    }
  }

  // Offer to save a password after a sign-in or sign-up
  var sent = '';
  function capture(scope) {
    var pws = all('input[type=password]', scope || document).filter(function (p) { return p.value; });
    if (!pws.length) return;
    var pw = pws[pws.length - 1].value;
    var uf = userFor(pws[0]);
    var u = uf ? uf.value : '';
    var key = u + '\u0000' + pw;
    if (key === sent) return;
    sent = key;
    try { BastionAF.submitted(u, pw, location.href, pws.length > 1 || /new-password/.test(pws[0].getAttribute('autocomplete') || '')); } catch (x) {}
  }
  document.addEventListener('submit', function (e) { capture(e.target); }, true);
  document.addEventListener('click', function (e) {
    var b = e.target && e.target.closest && e.target.closest('button,input[type=submit],input[type=button],[role=button],a');
    if (!b) return;
    if (pwFields().some(function (p) { return p.value; })) {
      var f = b.form || (b.closest && b.closest('form'));
      setTimeout(function () { capture(f); }, 0);
    }
  }, true);
  document.addEventListener('keydown', function (e) {
    if (e.key === 'Enter' && e.target && e.target.type === 'password') capture(e.target.form);
  }, true);
  window.addEventListener('pagehide', function () { capture(); }, true);
})();

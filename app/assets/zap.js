(function () {
  if (window.__bastionZapOff) return;
  var hl = null;
  function sel(el) {
    var parts = [];
    while (el && el.nodeType === 1 && el !== document.body && el !== document.documentElement && parts.length < 5) {
      var s = el.tagName.toLowerCase();
      if (el.id && /^[A-Za-z][\w-]*$/.test(el.id)) { parts.unshift(s + '#' + el.id); break; }
      var cls = [].slice.call(el.classList || []).filter(function (c) { return /^[A-Za-z_][\w-]*$/.test(c) && c.length < 40; }).slice(0, 2);
      if (cls.length) s += '.' + cls.join('.');
      else if (el.parentNode) s += ':nth-child(' + ([].indexOf.call(el.parentNode.children, el) + 1) + ')';
      parts.unshift(s);
      el = el.parentNode;
    }
    return parts.join(' > ');
  }
  function onClick(e) {
    e.preventDefault(); e.stopPropagation();
    var el = e.target;
    if (!el || el === document.body || el === document.documentElement) return;
    var s = sel(el);
    el.style.setProperty('display', 'none', 'important');
    try { BastionBoost.zap(s); } catch (x) {}
  }
  function onTouch(e) {
    if (hl) hl.style.outline = hl.__bo || '';
    hl = e.target;
    hl.__bo = hl.style.outline;
    hl.style.outline = '3px solid #7CF2B0';
  }
  document.addEventListener('click', onClick, true);
  document.addEventListener('touchstart', onTouch, { capture: true, passive: true });
  window.__bastionZapOff = function () {
    document.removeEventListener('click', onClick, true);
    document.removeEventListener('touchstart', onTouch, true);
    if (hl) hl.style.outline = hl.__bo || '';
    delete window.__bastionZapOff;
  };
})();

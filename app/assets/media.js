(function (BG) {
  if (window.__bastionMedia) return;
  window.__bastionMedia = 1;
  function playing() {
    var m = document.querySelectorAll('video,audio');
    for (var i = 0; i < m.length; i++) if (!m[i].paused && !m[i].ended && m[i].readyState > 1 && !m[i].muted && m[i].volume > 0) return true; // muted previews (e.g. Google results) don't count
    return false;
  }
  var last = null;
  function report() {
    var p = playing();
    if (p === last) return;
    last = p;
    try { BastionMedia.state(p, document.title || ''); } catch (e) {}
  }
  ['play', 'playing', 'pause', 'ended', 'emptied', 'volumechange'].forEach(function (t) {
    document.addEventListener(t, function () { setTimeout(report, 60); }, true);
  });
  window.__bastionToggle = function () {
    var m = document.querySelectorAll('video,audio'), pick = null;
    for (var i = 0; i < m.length; i++) if (!m[i].paused) { pick = m[i]; break; }
    if (pick) { pick.pause(); return; }
    for (var j = 0; j < m.length; j++) if (m[j].currentTime > 0 || m[j].readyState > 1) { pick = m[j]; break; }
    if (pick) { var p = pick.play(); if (p && p.catch) p.catch(function () {}); }
  };
  window.__bastionPauseAll = function () {
    document.querySelectorAll('video,audio').forEach(function (m) { try { m.pause(); } catch (e) {} });
  };
  if (!BG) return;
  // Keep media playing when the app is in the background (sites pause when they think the page is hidden).
  try {
    var d = Document.prototype;
    Object.defineProperty(d, 'hidden', { get: function () { return false; }, configurable: true });
    Object.defineProperty(d, 'visibilityState', { get: function () { return 'visible'; }, configurable: true });
    Object.defineProperty(d, 'webkitHidden', { get: function () { return false; }, configurable: true });
    Object.defineProperty(d, 'webkitVisibilityState', { get: function () { return 'visible'; }, configurable: true });
    ['visibilitychange', 'webkitvisibilitychange'].forEach(function (t) {
      window.addEventListener(t, function (e) { e.stopImmediatePropagation(); }, true);
      document.addEventListener(t, function (e) { e.stopImmediatePropagation(); }, true);
    });
  } catch (e) {}
})

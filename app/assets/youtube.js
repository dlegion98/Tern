(function () {
  if (window.__bastionYt) return;
  window.__bastionYt = 1;
  var st = document.createElement('style');
  st.textContent = 'ytm-promoted-sparkles-web-renderer,ytm-companion-ad-renderer,ytd-ad-slot-renderer,ytd-in-feed-ad-layout-renderer,ytm-promoted-video-renderer,'
    + '.ytd-player-legacy-desktop-watch-ads-renderer,#player-ads,ytd-banner-promo-renderer,ytm-ad-slot-renderer,.ytp-ad-overlay-container,ad-slot-renderer,'
    + 'ytd-rich-item-renderer:has(ytd-ad-slot-renderer),ytm-rich-item-renderer:has(ad-slot-renderer){display:none!important}';
  (document.head || document.documentElement).appendChild(st);
  setInterval(function () {
    try {
      var skip = document.querySelector('.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-skip-ad-button,.ytm-skip-ad-button,button[class*="skip-ad"]');
      if (skip) skip.click();
      var player = document.querySelector('.ad-showing, .ad-interrupting');
      var v = document.querySelector('video');
      if (player && v) {
        v.muted = true;
        if (isFinite(v.duration) && v.duration > 0) v.currentTime = Math.max(v.currentTime, v.duration - 0.1);
        v.playbackRate = 16;
      } else if (v && v.playbackRate === 16) {
        v.playbackRate = 1;
        v.muted = false;
      }
    } catch (e) {}
  }, 400);
})();

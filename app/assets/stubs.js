// Shield blocked a site's analytics scripts. Sites often call them from their own buttons
// ("Show results", "Close"), and a call to a missing script throws an error that stops the site's code
// half way, e.g. before it unlocks scrolling. Give every missing tracker a harmless stand-in.
(function () {
  if (window.__ternStubs) return;
  window.__ternStubs = 1;
  var noop;
  noop = new Proxy(function () {}, {
    get: function (t, k) {
      if (k === 'then') return undefined;                       // not a promise
      if (k === Symbol.toPrimitive) return function () { return ''; };
      if (k === 'toString') return function () { return ''; };
      if (k === 'length') return 0;
      if (k === 'push') return function () { return 0; };
      return noop;
    },
    apply: function () { return noop; },
    construct: function () { return noop; },
    set: function () { return true; }
  });
  var names = ['ga', 'gtag', 'analytics', '_satellite', 'utag', 'fbq', '_fbq', 'hj', 'mixpanel', 'amplitude', 'optimizely',
    '_hsq', 'clarity', 'ttq', 'snaptr', 'pintrk', 'twq', 'uetq', 'lintrk', 'heap', 'posthog', 'rudderanalytics', 'NREUM',
    'newrelic', 'dtrum', 'DD_RUM', 'LogRocket', 'FS', 'QSI', 'Kameleoon', 'kameleoonQueue', '_vwo_code', 'VWO', 'ABTasty',
    's_gi', 'pendo', 'gaGlobal', 'google_tag_manager', 'criteo_q', 'obApi', '_tfa', 'tealium', 'ttd_dom_ready'];
  function fill() {
    for (var i = 0; i < names.length; i++) {
      var n = names[i];
      try { if (typeof window[n] === 'undefined') window[n] = noop; } catch (e) {}
    }
    if (!window.dataLayer) window.dataLayer = [];
    if (!window._gaq) window._gaq = [];
    if (!window._paq) window._paq = [];
  }
  // wait for the page's own scripts to load (or be blocked) so a real tracker is never replaced
  setTimeout(fill, 1200);
  setTimeout(fill, 5000);
})();

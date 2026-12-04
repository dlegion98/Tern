(function (FP, GPC, SEED) {
  if (window.__bastionPrivacy) return;
  window.__bastionPrivacy = 1;
  // Deterministic per site and session: the same reading every time, but different on every site.
  function gen() { var s = SEED; return function () { s = (s * 1103515245 + 12345) & 0x7fffffff; return s; }; }
  function def(proto, name, value) {
    try { Object.defineProperty(proto, name, { get: function () { return value; }, configurable: true }); } catch (e) {}
  }
  if (GPC) {
    def(Navigator.prototype, 'globalPrivacyControl', true);
    def(Navigator.prototype, 'doNotTrack', '1');
  }
  if (!FP) return;
  try {
    // Canvas: give each site a slightly different, stable-per-session reading so it can't be used as an ID.
    var getImageData = CanvasRenderingContext2D.prototype.getImageData;
    var noisy = function (d) { var rnd = gen(); for (var i = (rnd() % 7) * 4; i < d.data.length; i += 4 * (37 + rnd() % 23)) d.data[i] ^= 1; return d; };
    CanvasRenderingContext2D.prototype.getImageData = function () { return noisy(getImageData.apply(this, arguments)); };
    function copy(canvas) {
      var c = document.createElement('canvas');
      c.width = canvas.width; c.height = canvas.height;
      var x = c.getContext('2d');
      x.drawImage(canvas, 0, 0);
      if (c.width && c.height) x.putImageData(noisy(getImageData.call(x, 0, 0, c.width, c.height)), 0, 0);
      return c;
    }
    var toDataURL = HTMLCanvasElement.prototype.toDataURL;
    HTMLCanvasElement.prototype.toDataURL = function () {
      try { if (this.width * this.height > 0 && this.width * this.height < 4e6 && this.getContext('2d')) return toDataURL.apply(copy(this), arguments); } catch (e) {}
      return toDataURL.apply(this, arguments);
    };
    var toBlob = HTMLCanvasElement.prototype.toBlob;
    HTMLCanvasElement.prototype.toBlob = function () {
      try { if (this.width * this.height > 0 && this.width * this.height < 4e6 && this.getContext('2d')) return toBlob.apply(copy(this), arguments); } catch (e) {}
      return toBlob.apply(this, arguments);
    };
    // Audio fingerprinting
    var gcd = AudioBuffer.prototype.getChannelData;
    AudioBuffer.prototype.getChannelData = function () {
      var r = gcd.apply(this, arguments);
      if (!r.__bx) { r.__bx = 1; var rnd = gen(); for (var i = rnd() % 100; i < r.length; i += 100 + rnd() % 100) r[i] += ((rnd() & 1) ? 1 : -1) * 1e-7; }
      return r;
    };
    // Hardware details commonly used for fingerprinting
    def(Navigator.prototype, 'hardwareConcurrency', 4 + 2 * (SEED % 3));
    if ('deviceMemory' in navigator) def(Navigator.prototype, 'deviceMemory', 8);
    // WebGL vendor / renderer
    [window.WebGLRenderingContext, window.WebGL2RenderingContext].forEach(function (C) {
      if (!C) return;
      var gp = C.prototype.getParameter;
      C.prototype.getParameter = function (p) {
        if (p === 37445) return 'Google Inc.';
        if (p === 37446) return 'ANGLE (Generic GPU)';
        return gp.apply(this, arguments);
      };
    });
  } catch (e) {}
})

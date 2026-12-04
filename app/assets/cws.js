(function () {
  if (window.__bastionCws) return;
  window.__bastionCws = true;
  function fix() {
    var buttons = document.querySelectorAll('button, [role="button"]');
    for (var i = 0; i < buttons.length; i++) {
      var b = buttons[i];
      var t = (b.textContent || '').trim();
      if (/^(Add to Chrome|Remove from Chrome|Add to Tern|Remove from Tern|Add to Bastion|Remove from Bastion)$/.test(t) && !b.__bastion) {
        b.__bastion = true;
        b.disabled = false;
        b.removeAttribute('disabled');
        b.removeAttribute('aria-disabled');
        b.style.pointerEvents = 'auto';
        b.style.opacity = '1';
        b.addEventListener('click', function (e) {
          e.preventDefault(); e.stopPropagation(); e.stopImmediatePropagation();
          try { BastionStore.install(); } catch (x) {}
        }, true);
      }
      if (b.__bastion) {
        var label = BastionStore.isInstalled() ? 'Remove from Tern' : 'Add to Tern';
        var leaf = b.querySelector('span') || b;
        var spans = b.querySelectorAll('span');
        for (var k = 0; k < spans.length; k++) if (/Chrome|Tern|Bastion/.test(spans[k].textContent) && spans[k].children.length === 0) leaf = spans[k];
        if (leaf.textContent !== label) leaf.textContent = label;
      }
    }
  }
  fix();
  new MutationObserver(function () { fix(); }).observe(document.documentElement, { childList: true, subtree: true });
})();

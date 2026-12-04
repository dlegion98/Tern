function (ctx) {
  // ctx: { id, kind: 'content'|'background'|'popup'|'page'|'offscreen', token, messages, manifest, B, tabId, frameUrl }
  var B = ctx.B, id = ctx.id, tok = ctx.token, kind = ctx.kind, manifest = ctx.manifest || {};
  var hub = window.__bastionExtHub || (window.__bastionExtHub = { cbs: {}, n: 0, ext: {} });
  if (hub.ext[id] && hub.ext[id].api && hub.ext[id].kind === kind) return hub.ext[id].api;
  if (!hub.__cb) {
    hub.__cb = function (cbId, res, err) {
      var f = hub.cbs[cbId];
      if (!f) return;
      delete hub.cbs[cbId];
      f(res, err);
    };
  }
  var api;
  function call(method, args) {
    return new Promise(function (resolve, reject) {
      var cbId = 'c' + (++hub.n) + '_' + Math.random().toString(36).slice(2);
      hub.cbs[cbId] = function (res, err) { if (err) reject(new Error(err)); else resolve(res); };
      try {
        B.call(tok, id, method, JSON.stringify(args === undefined ? null : args), cbId);
      } catch (e) {
        delete hub.cbs[cbId];
        reject(e);
      }
    });
  }
  function done(p, cb) {
    if (typeof cb === 'function') {
      p.then(function (r) { cb(r); }, function (e) {
        api.runtime.lastError = { message: e && e.message || String(e) };
        try { cb(); } finally { api.runtime.lastError = undefined; }
      });
      return undefined;
    }
    return p;
  }
  function lastFn(args) {
    var a = [].slice.call(args);
    var cb = typeof a[a.length - 1] === 'function' ? a.pop() : null;
    return { args: a, cb: cb };
  }
  function method(name, map) {
    return function () {
      var x = lastFn(arguments);
      var payload = map ? map.apply(null, x.args) : x.args;
      return done(call(name, payload), x.cb);
    };
  }
  function value(v) {
    return function () { var x = lastFn(arguments); return done(Promise.resolve(typeof v === 'function' ? v.apply(null, x.args) : v), x.cb); };
  }
  var events = {};
  function ev(name) {
    var l = [];
    var e = {
      addListener: function (f) { if (typeof f === 'function' && l.indexOf(f) < 0) l.push(f); },
      removeListener: function (f) { var i = l.indexOf(f); if (i >= 0) l.splice(i, 1); },
      hasListener: function (f) { return l.indexOf(f) >= 0; },
      hasListeners: function () { return l.length > 0; },
      _l: l,
      _fire: function () {
        var args = arguments, out = [];
        l.slice().forEach(function (f) { try { out.push(f.apply(null, args)); } catch (err) { console.error(err); } });
        return out;
      }
    };
    if (name) events[name] = e;
    return e;
  }
  function msg(key, subs) {
    var m = (ctx.messages || {})[String(key || '').toLowerCase()];
    if (!m) {
      if (key === '@@extension_id') return id;
      if (key === '@@ui_locale') return navigator.language.replace('-', '_');
      if (key === '@@bidi_dir') return 'ltr';
      return '';
    }
    var s = m.message || '';
    if (subs != null) {
      if (!Array.isArray(subs)) subs = [subs];
      for (var i = 0; i < subs.length; i++) s = s.split('$' + (i + 1)).join(String(subs[i]));
    }
    if (m.placeholders) {
      Object.keys(m.placeholders).forEach(function (p) {
        var c = m.placeholders[p].content || '';
        for (var i = 0; subs && i < subs.length; i++) c = c.split('$' + (i + 1)).join(String(subs[i]));
        s = s.split(new RegExp('\\$' + p + '\\$', 'gi')).join(c);
      });
    }
    return s.replace(/\$\$/g, '$');
  }
  var base = 'https://' + id + '.bastion-ext.invalid/';
  function getURL(p) { p = String(p || ''); if (/^[a-z]+:/i.test(p)) return p; return base + p.replace(/^\//, ''); }

  // ---------- storage (shared with every context of this extension) ----------
  var storageChanged = ev('storage.onChanged');
  function area(name) {
    var areaChanged = ev('storage.' + name + '.onChanged');
    function all() { try { return JSON.parse(B.storageGet(tok, id, name) || '{}'); } catch (e) { return {}; } }
    function save(o, changes) { B.storageSet(tok, id, name, JSON.stringify(o), JSON.stringify(changes)); }
    function clone(v) { return v === undefined ? undefined : JSON.parse(JSON.stringify(v)); }
    return {
      QUOTA_BYTES: 10485760,
      get: function (keys, cb) {
        if (typeof keys === 'function') { cb = keys; keys = null; }
        var a = all(), r = {};
        if (keys == null) r = a;
        else if (typeof keys === 'string') { if (keys in a) r[keys] = a[keys]; }
        else if (Array.isArray(keys)) keys.forEach(function (k) { if (k in a) r[k] = a[k]; });
        else for (var k in keys) r[k] = (k in a) ? a[k] : keys[k];
        return done(Promise.resolve(r), cb);
      },
      set: function (items, cb) {
        var a = all(), ch = {};
        for (var k in items) { var nv = clone(items[k]); ch[k] = { oldValue: a[k], newValue: nv }; a[k] = nv; }
        save(a, ch);
        return done(Promise.resolve(), cb);
      },
      remove: function (keys, cb) {
        var a = all(), ch = {};
        if (!Array.isArray(keys)) keys = [keys];
        keys.forEach(function (k) { if (k in a) { ch[k] = { oldValue: a[k] }; delete a[k]; } });
        save(a, ch);
        return done(Promise.resolve(), cb);
      },
      clear: function (cb) {
        var a = all(), ch = {};
        for (var k in a) ch[k] = { oldValue: a[k] };
        save({}, ch);
        return done(Promise.resolve(), cb);
      },
      getBytesInUse: function (k, cb) { if (typeof k === 'function') cb = k; return done(Promise.resolve(JSON.stringify(all()).length), cb); },
      getKeys: function (cb) { return done(Promise.resolve(Object.keys(all())), cb); },
      setAccessLevel: value(undefined),
      onChanged: areaChanged
    };
  }

  // ---------- messaging ----------
  var onMessage = ev('runtime.onMessage'), onConnect = ev('runtime.onConnect');
  var onMessageExternal = ev(), onConnectExternal = ev();
  var ports = {};
  function makePort(portId, name, sender) {
    var p = {
      name: name || '',
      sender: sender,
      onMessage: ev(),
      onDisconnect: ev(),
      postMessage: function (m) {
        if (!ports[portId]) throw new Error('Attempting to use a disconnected port object');
        call('port.post', { portId: portId, msg: m === undefined ? null : m });
      },
      disconnect: function () {
        if (!ports[portId]) return;
        delete ports[portId];
        call('port.disconnect', { portId: portId });
      }
    };
    ports[portId] = p;
    return p;
  }
  function newPortId() { return 'p' + Date.now().toString(36) + Math.random().toString(36).slice(2); }
  function connect(a, b) {
    var info = (typeof a === 'object' && a) ? a : (b || {});
    var portId = newPortId();
    var p = makePort(portId, info.name, undefined);
    call('port.connect', { portId: portId, name: info.name || '' });
    return p;
  }
  function sendMessage() {
    var x = lastFn(arguments), a = x.args;
    // sendMessage([extensionId], message, [options])
    var message = (a.length >= 2 && (a[0] === id || a[0] == null || /^[a-p]{32}$/.test(String(a[0])))) ? a[1] : a[0];
    return done(call('runtime.sendMessage', { msg: message === undefined ? null : message }), x.cb);
  }
  hub.ext[id] = hub.ext[id] || {};
  var me = hub.ext[id];
  me.dispatchMessage = function (message, sender, replyId) {
    var responded = false, async = false, any = onMessage._l.length > 0;
    function sendResponse(r) {
      if (responded) return;
      responded = true;
      call('message.reply', { replyId: replyId, response: r === undefined ? null : r });
    }
    onMessage._l.slice().forEach(function (f) {
      var r;
      try { r = f(message, sender, sendResponse); } catch (e) { console.error(e); }
      if (r === true) async = true;
      else if (r && typeof r.then === 'function') {
        async = true;
        r.then(function (v) { sendResponse(v); }, function () { sendResponse(undefined); });
      }
    });
    if (!responded && !async) call('message.noReply', { replyId: replyId, had: any });
  };
  me.portEvent = function (portId, type, payload, name, sender) {
    if (type === 'connect') {
      var p = makePort(portId, name, sender);
      onConnect._fire(p);
    } else if (type === 'message') {
      var p2 = ports[portId];
      if (p2) p2.onMessage._fire(payload, p2);
    } else if (type === 'disconnect') {
      var p3 = ports[portId];
      if (p3) { delete ports[portId]; p3.onDisconnect._fire(p3); }
    }
  };
  me.fire = function (name, args) {
    var e = events[name];
    if (e) e._fire.apply(null, args || []);
    if (name === 'storage.changed') {
      var changes = args[0], areaName = args[1];
      storageChanged._fire(changes, areaName);
      var ae = events['storage.' + areaName + '.onChanged'];
      if (ae) ae._fire(changes);
    }
  };

  var privileged = kind !== 'content';
  var runtime = {
    id: id,
    getURL: getURL,
    getManifest: function () { return manifest; },
    sendMessage: sendMessage,
    connect: connect,
    onMessage: onMessage,
    onConnect: onConnect,
    onMessageExternal: onMessageExternal,
    onConnectExternal: onConnectExternal,
    onInstalled: ev('runtime.onInstalled'),
    onStartup: ev('runtime.onStartup'),
    onSuspend: ev(),
    onUpdateAvailable: ev(),
    lastError: undefined,
    getPlatformInfo: value({ os: 'android', arch: 'arm64', nacl_arch: 'arm' }),
    openOptionsPage: method('runtime.openOptionsPage'),
    setUninstallURL: value(undefined),
    requestUpdateCheck: value({ status: 'no_update' }),
    reload: method('runtime.reload'),
    getContexts: method('runtime.getContexts', function (f) { return f || {}; }),
    getBackgroundPage: value(null),
    PlatformOs: { ANDROID: 'android' },
    OnInstalledReason: { INSTALL: 'install', UPDATE: 'update', CHROME_UPDATE: 'chrome_update' }
  };
  if (kind === 'content') {
    delete runtime.getBackgroundPage;
    delete runtime.openOptionsPage;
  }

  var chrome = {
    runtime: runtime,
    storage: {
      local: area('local'), sync: area('sync'), session: area('session'), managed: area('managed'),
      onChanged: storageChanged
    },
    i18n: {
      getMessage: msg,
      getUILanguage: function () { return navigator.language; },
      getAcceptLanguages: value(function () { return navigator.languages || [navigator.language]; }),
      detectLanguage: value({ isReliable: false, languages: [] })
    },
    extension: {
      getURL: getURL,
      inIncognitoContext: false,
      getBackgroundPage: function () { return null; },
      getViews: function () { return []; },
      isAllowedIncognitoAccess: value(false),
      isAllowedFileSchemeAccess: value(false)
    }
  };

  if (privileged) {
    function tabEv(n) { return ev(n); }
    chrome.tabs = {
      TAB_ID_NONE: -1,
      query: method('tabs.query', function (q) { return q || {}; }),
      get: method('tabs.get', function (tabId) { return { tabId: tabId }; }),
      getCurrent: method('tabs.getCurrent'),
      create: method('tabs.create', function (p) { p = p || {}; if (p.url) p.url = getURL(p.url); return p; }),
      update: function () {
        var x = lastFn(arguments), a = x.args;
        var tabId = typeof a[0] === 'number' ? a[0] : null, props = typeof a[0] === 'number' ? a[1] : a[0];
        props = props || {};
        if (props.url) props.url = getURL(props.url);
        return done(call('tabs.update', { tabId: tabId, props: props }), x.cb);
      },
      remove: method('tabs.remove', function (ids) { return { ids: Array.isArray(ids) ? ids : [ids] }; }),
      reload: method('tabs.reload', function (tabId) { return { tabId: typeof tabId === 'number' ? tabId : null }; }),
      sendMessage: function () {
        var x = lastFn(arguments), a = x.args;
        return done(call('tabs.sendMessage', { tabId: a[0], msg: a[1] === undefined ? null : a[1] }), x.cb);
      },
      connect: function (tabId, info) {
        var portId = newPortId();
        var p = makePort(portId, info && info.name, undefined);
        call('port.connect', { portId: portId, name: (info && info.name) || '', tabId: tabId });
        return p;
      },
      executeScript: function () {
        var x = lastFn(arguments), a = x.args;
        var tabId = typeof a[0] === 'number' ? a[0] : null, d = typeof a[0] === 'number' ? a[1] : a[0];
        return done(call('scripting.executeScript', { target: { tabId: tabId }, files: d.file ? [d.file] : null, code: d.code || null }).then(function (r) {
          return (r || []).map(function (x) { return x.result; });
        }), x.cb);
      },
      insertCSS: function () {
        var x = lastFn(arguments), a = x.args;
        var tabId = typeof a[0] === 'number' ? a[0] : null, d = typeof a[0] === 'number' ? a[1] : a[0];
        return done(call('scripting.insertCSS', { target: { tabId: tabId }, files: d.file ? [d.file] : null, css: d.code || null }), x.cb);
      },
      captureVisibleTab: function () { var x = lastFn(arguments); return done(Promise.reject(new Error('Capturing tabs is not supported in Tern')), x.cb); },
      detectLanguage: value('und'),
      getZoom: value(1), setZoom: value(undefined), discard: value(undefined),
      highlight: value(undefined), move: value(undefined), duplicate: method('tabs.duplicate', function (t) { return { tabId: t }; }),
      group: value(-1), ungroup: value(undefined),
      onCreated: tabEv('tabs.onCreated'), onUpdated: tabEv('tabs.onUpdated'), onRemoved: tabEv('tabs.onRemoved'),
      onActivated: tabEv('tabs.onActivated'), onHighlighted: ev(), onMoved: ev(), onReplaced: ev(), onAttached: ev(), onDetached: ev(), onZoomChange: ev()
    };
    var win = { id: 1, focused: true, top: 0, left: 0, width: screen.width, height: screen.height, incognito: false, type: 'normal', state: 'normal', alwaysOnTop: false };
    chrome.windows = {
      WINDOW_ID_NONE: -1, WINDOW_ID_CURRENT: -2,
      get: value(win), getCurrent: value(win), getLastFocused: value(win), getAll: value([win]),
      create: method('windows.create', function (p) { p = p || {}; var u = Array.isArray(p.url) ? p.url[0] : p.url; return { url: u ? getURL(u) : null }; }),
      update: value(win), remove: value(undefined),
      onCreated: ev(), onRemoved: ev(), onFocusChanged: ev(), onBoundsChanged: ev()
    };
    chrome.scripting = {
      executeScript: function (inj, cb) {
        var payload = { target: inj.target || {}, files: inj.files || null, world: inj.world || 'ISOLATED' };
        if (inj.func || inj.function) {
          var f = inj.func || inj.function;
          payload.func = f.toString();
          payload.args = inj.args || [];
        }
        return done(call('scripting.executeScript', payload), cb);
      },
      insertCSS: function (inj, cb) { return done(call('scripting.insertCSS', { target: inj.target || {}, files: inj.files || null, css: inj.css || null }), cb); },
      removeCSS: method('scripting.removeCSS', function (inj) { return inj; }),
      registerContentScripts: method('scripting.registerContentScripts', function (s) { return { scripts: s }; }),
      updateContentScripts: method('scripting.updateContentScripts', function (s) { return { scripts: s }; }),
      unregisterContentScripts: method('scripting.unregisterContentScripts', function (f) { return f || {}; }),
      getRegisteredContentScripts: method('scripting.getRegisteredContentScripts', function (f) { return f || {}; }),
      ExecutionWorld: { ISOLATED: 'ISOLATED', MAIN: 'MAIN' }
    };
    var actionApi = {
      setBadgeText: method('action.set', function (d) { return { key: 'badge', value: d.text || '', tabId: d.tabId }; }),
      getBadgeText: method('action.get', function (d) { return { key: 'badge', tabId: d && d.tabId }; }),
      setBadgeBackgroundColor: method('action.set', function (d) { return { key: 'badgeColor', value: d.color, tabId: d.tabId }; }),
      getBadgeBackgroundColor: value([0, 0, 0, 255]),
      setBadgeTextColor: value(undefined), getBadgeTextColor: value([255, 255, 255, 255]),
      setTitle: method('action.set', function (d) { return { key: 'title', value: d.title, tabId: d.tabId }; }),
      getTitle: method('action.get', function (d) { return { key: 'title', tabId: d && d.tabId }; }),
      setPopup: method('action.set', function (d) { return { key: 'popup', value: d.popup, tabId: d.tabId }; }),
      getPopup: method('action.get', function (d) { return { key: 'popup', tabId: d && d.tabId }; }),
      setIcon: method('action.set', function (d) { return { key: 'icon', value: typeof d.path === 'string' ? d.path : (d.path ? d.path[Object.keys(d.path).pop()] : null), tabId: d.tabId }; }),
      enable: value(undefined), disable: value(undefined), isEnabled: value(true),
      openPopup: method('action.openPopup'),
      getUserSettings: value({ isOnToolbar: true }),
      onClicked: ev('action.onClicked')
    };
    chrome.action = actionApi;
    chrome.browserAction = actionApi;
    chrome.pageAction = { show: value(undefined), hide: value(undefined), setTitle: actionApi.setTitle, setIcon: actionApi.setIcon, setPopup: actionApi.setPopup, onClicked: actionApi.onClicked };
    var menuClicked = ev('contextMenus.onClicked');
    var menus = {
      create: function (p, cb) {
        var mid = p.id || ('m' + Math.random().toString(36).slice(2));
        var o = {}; for (var k in p) if (k !== 'onclick') o[k] = p[k];
        o.id = mid;
        if (typeof p.onclick === 'function') menuClicked.addListener(function (info, tab) { if (info.menuItemId === mid) p.onclick(info, tab); });
        call('menus.create', o).then(function () { if (cb) cb(); });
        return mid;
      },
      update: method('menus.update', function (mid, p) { return { id: mid, props: p }; }),
      remove: method('menus.remove', function (mid) { return { id: mid }; }),
      removeAll: method('menus.removeAll'),
      onClicked: menuClicked,
      ContextType: { ALL: 'all', PAGE: 'page', LINK: 'link', IMAGE: 'image', SELECTION: 'selection' }
    };
    chrome.contextMenus = menus;
    chrome.menus = menus;
    chrome.alarms = (function () {
      var alarms = {}, onAlarm = ev('alarms.onAlarm');
      function schedule(name) {
        var a = alarms[name];
        if (!a) return;
        clearTimeout(a.t);
        a.t = setTimeout(function () {
          onAlarm._fire({ name: name, scheduledTime: a.scheduledTime, periodInMinutes: a.periodInMinutes });
          if (a.periodInMinutes) { a.scheduledTime = Date.now() + a.periodInMinutes * 60000; schedule(name); }
          else delete alarms[name];
        }, Math.max(0, a.scheduledTime - Date.now()));
      }
      function pub(a, n) { return { name: n, scheduledTime: a.scheduledTime, periodInMinutes: a.periodInMinutes }; }
      return {
        create: function (name, info, cb) {
          if (typeof name === 'object') { cb = info; info = name; name = ''; }
          info = info || {};
          var when = info.when || (Date.now() + (info.delayInMinutes != null ? info.delayInMinutes : (info.periodInMinutes || 0)) * 60000);
          if (alarms[name]) clearTimeout(alarms[name].t);
          alarms[name] = { scheduledTime: when, periodInMinutes: info.periodInMinutes };
          schedule(name);
          return done(Promise.resolve(), cb);
        },
        get: function (name, cb) { if (typeof name === 'function') { cb = name; name = ''; } var a = alarms[name || '']; return done(Promise.resolve(a ? pub(a, name || '') : undefined), cb); },
        getAll: function (cb) { return done(Promise.resolve(Object.keys(alarms).map(function (n) { return pub(alarms[n], n); })), cb); },
        clear: function (name, cb) { if (typeof name === 'function') { cb = name; name = ''; } var had = !!alarms[name || '']; if (had) { clearTimeout(alarms[name || ''].t); delete alarms[name || '']; } return done(Promise.resolve(had), cb); },
        clearAll: function (cb) { Object.keys(alarms).forEach(function (n) { clearTimeout(alarms[n].t); }); alarms = {}; return done(Promise.resolve(true), cb); },
        onAlarm: onAlarm
      };
    })();
    chrome.notifications = {
      create: function () {
        var x = lastFn(arguments), a = x.args;
        var nid = typeof a[0] === 'string' ? a[0] : ('n' + Date.now());
        var opts = typeof a[0] === 'string' ? a[1] : a[0];
        return done(call('notifications.create', { id: nid, title: opts && opts.title, message: opts && opts.message }).then(function () { return nid; }), x.cb);
      },
      clear: value(true), update: value(true), getAll: value({}), getPermissionLevel: value('granted'),
      onClicked: ev(), onClosed: ev(), onButtonClicked: ev(), onShowSettings: ev()
    };
    chrome.permissions = {
      contains: value(true), request: value(true), remove: value(true),
      getAll: value(function () { return { permissions: manifest.permissions || [], origins: (manifest.host_permissions || []).concat(manifest.optional_host_permissions || []) }; }),
      onAdded: ev(), onRemoved: ev()
    };
    chrome.cookies = {
      get: method('cookies.get', function (d) { return d; }),
      getAll: method('cookies.getAll', function (d) { return d || {}; }),
      set: method('cookies.set', function (d) { return d; }),
      remove: method('cookies.remove', function (d) { return d; }),
      getAllCookieStores: value([{ id: '0', tabIds: [] }]),
      onChanged: ev()
    };
    chrome.downloads = {
      download: method('downloads.download', function (d) { return d; }),
      search: value([]), cancel: value(undefined), open: value(undefined), show: value(undefined), erase: value([]),
      onCreated: ev(), onChanged: ev(), onErased: ev(), onDeterminingFilename: ev()
    };
    chrome.declarativeNetRequest = {
      MAX_NUMBER_OF_STATIC_RULESETS: 100, MAX_NUMBER_OF_ENABLED_STATIC_RULESETS: 50,
      GUARANTEED_MINIMUM_STATIC_RULES: 30000, MAX_NUMBER_OF_DYNAMIC_RULES: 30000, MAX_NUMBER_OF_DYNAMIC_AND_SESSION_RULES: 30000,
      MAX_NUMBER_OF_SESSION_RULES: 5000, MAX_NUMBER_OF_UNSAFE_DYNAMIC_RULES: 5000, MAX_NUMBER_OF_UNSAFE_SESSION_RULES: 5000,
      MAX_NUMBER_OF_REGEX_RULES: 1000, MAX_GETMATCHEDRULES_CALLS_PER_INTERVAL: 20, GETMATCHEDRULES_QUOTA_INTERVAL: 10,
      DYNAMIC_RULESET_ID: '_dynamic', SESSION_RULESET_ID: '_session',
      updateDynamicRules: method('dnr.updateDynamicRules', function (o) { return o || {}; }),
      getDynamicRules: method('dnr.getDynamicRules', function (f) { return f || {}; }),
      updateSessionRules: method('dnr.updateSessionRules', function (o) { return o || {}; }),
      getSessionRules: method('dnr.getSessionRules', function (f) { return f || {}; }),
      updateEnabledRulesets: method('dnr.updateEnabledRulesets', function (o) { return o || {}; }),
      getEnabledRulesets: method('dnr.getEnabledRulesets'),
      updateStaticRules: method('dnr.updateStaticRules', function (o) { return o || {}; }),
      getDisabledRuleIds: value([]),
      getAvailableStaticRuleCount: value(300000),
      getMatchedRules: value({ rulesMatchedInfo: [] }),
      isRegexSupported: value({ isSupported: true }),
      setExtensionActionOptions: value(undefined),
      testMatchOutcome: value({ matchedRules: [] }),
      onRuleMatchedDebug: ev()
    };
    var nav = {}; ['onBeforeNavigate', 'onCommitted', 'onDOMContentLoaded', 'onCompleted', 'onErrorOccurred', 'onHistoryStateUpdated', 'onReferenceFragmentUpdated', 'onCreatedNavigationTarget', 'onTabReplaced'].forEach(function (n) { nav[n] = ev('webNavigation.' + n); });
    nav.getFrame = method('webNavigation.getFrame', function (d) { return d; });
    nav.getAllFrames = method('webNavigation.getAllFrames', function (d) { return d; });
    chrome.webNavigation = nav;
    var wr = {}; ['onBeforeRequest', 'onBeforeSendHeaders', 'onSendHeaders', 'onHeadersReceived', 'onAuthRequired', 'onResponseStarted', 'onBeforeRedirect', 'onCompleted', 'onErrorOccurred'].forEach(function (n) { wr[n] = ev(); });
    wr.handlerBehaviorChanged = value(undefined);
    wr.MAX_HANDLER_BEHAVIOR_CHANGED_CALLS_PER_10_MINUTES = 20;
    chrome.webRequest = wr;
    chrome.offscreen = {
      createDocument: method('offscreen.create', function (p) { return { url: getURL(p.url) }; }),
      closeDocument: method('offscreen.close'),
      hasDocument: method('offscreen.has'),
      Reason: { DOM_PARSER: 'DOM_PARSER', CLIPBOARD: 'CLIPBOARD', AUDIO_PLAYBACK: 'AUDIO_PLAYBACK', BLOBS: 'BLOBS', DOM_SCRAPING: 'DOM_SCRAPING', LOCAL_STORAGE: 'LOCAL_STORAGE', WORKERS: 'WORKERS', MATCH_MEDIA: 'MATCH_MEDIA', IFRAME_SCRIPTING: 'IFRAME_SCRIPTING', TESTING: 'TESTING', USER_MEDIA: 'USER_MEDIA', DISPLAY_MEDIA: 'DISPLAY_MEDIA', WEB_RTC: 'WEB_RTC', GEOLOCATION: 'GEOLOCATION', BATTERY_STATUS: 'BATTERY_STATUS' }
    };
    chrome.sidePanel = {
      open: method('sidePanel.open', function (o) { return o || {}; }),
      setOptions: method('sidePanel.setOptions', function (o) { return o || {}; }),
      getOptions: value(function () { var p = manifest.side_panel; return { enabled: true, path: p && p.default_path }; }),
      setPanelBehavior: value(undefined), getPanelBehavior: value({ openPanelOnActionClick: false })
    };
    chrome.commands = { getAll: value([]), onCommand: ev() };
    chrome.management = {
      getSelf: value({ id: id, name: manifest.name, version: manifest.version, enabled: true, installType: 'normal', type: 'extension', mayDisable: true }),
      getAll: value([]), get: value(undefined), onEnabled: ev(), onDisabled: ev(), onInstalled: ev(), onUninstalled: ev()
    };
    chrome.idle = { queryState: value('active'), setDetectionInterval: function () {}, onStateChanged: ev() };
    chrome.history = { search: value([]), getVisits: value([]), addUrl: value(undefined), deleteUrl: value(undefined), deleteAll: value(undefined), onVisited: ev(), onVisitRemoved: ev() };
    chrome.bookmarks = { getTree: value([]), search: value([]), get: value([]), getChildren: value([]), create: value({}), remove: value(undefined), onCreated: ev(), onRemoved: ev(), onChanged: ev() };
    chrome.topSites = { get: value([]) };
    chrome.tts = {
      speak: method('tts.speak', function (text, o) { return { text: text, rate: o && o.rate }; }),
      stop: method('tts.stop'), isSpeaking: value(false), getVoices: value([]), onEvent: ev()
    };
    chrome.fontSettings = { getFontList: value([]) };
    chrome.privacy = { network: {}, services: {}, websites: {} };
    chrome.proxy = { settings: { get: value({ value: {} }), set: value(undefined), clear: value(undefined) } };
    chrome.contentSettings = {};
    chrome.search = { query: method('search.query', function (q) { return q; }) };
    chrome.userScripts = { register: value(undefined), getScripts: value([]), unregister: value(undefined), configureWorld: value(undefined) };
    chrome.instanceID = { getID: value(id) };
    chrome.gcm = { register: value(''), onMessage: ev() };
    chrome.system = { display: { getInfo: value([]) }, cpu: { getInfo: value({ numOfProcessors: navigator.hardwareConcurrency || 4 }) }, memory: { getInfo: value({ capacity: 4e9, availableCapacity: 2e9 }) } };

    // Extension pages can read any site (with host permission), just like in Chrome.
    var nativeFetch = window.fetch ? window.fetch.bind(window) : null;
    if (nativeFetch && !window.__bastionFetchPatched) {
      window.__bastionFetchPatched = true;
      window.fetch = function (input, init) {
        var url = typeof input === 'string' ? input : (input && input.url) || String(input);
        var abs;
        try { abs = new URL(url, location.href); } catch (e) { return nativeFetch(input, init); }
        if (abs.origin === location.origin || !/^https?:$/.test(abs.protocol)) return nativeFetch(input, init);
        init = init || {};
        var method = (init.method || (input && input.method) || 'GET').toUpperCase();
        var headers = {};
        var h = init.headers || (input && input.headers);
        if (h) {
          if (typeof h.forEach === 'function') h.forEach(function (v, k) { headers[k] = v; });
          else for (var k in h) headers[k] = h[k];
        }
        var body = init.body;
        var bodyP;
        if (body == null) bodyP = Promise.resolve(null);
        else if (typeof body === 'string') bodyP = Promise.resolve(btoa(unescape(encodeURIComponent(body))));
        else if (body instanceof URLSearchParams) { if (!headers['content-type'] && !headers['Content-Type']) headers['Content-Type'] = 'application/x-www-form-urlencoded;charset=UTF-8'; bodyP = Promise.resolve(btoa(body.toString())); }
        else bodyP = new Response(body).arrayBuffer().then(function (ab) {
          var b = '', u = new Uint8Array(ab);
          for (var i = 0; i < u.length; i += 0x8000) b += String.fromCharCode.apply(null, u.subarray(i, i + 0x8000));
          return btoa(b);
        });
        return bodyP.then(function (b64) {
          return call('net.fetch', { url: abs.href, method: method, headers: headers, body: b64, credentials: init.credentials || 'same-origin' });
        }).then(function (r) {
          var bin = atob(r.body || ''), u = new Uint8Array(bin.length);
          for (var i = 0; i < bin.length; i++) u[i] = bin.charCodeAt(i);
          var nullBody = r.status === 204 || r.status === 304 || method === 'HEAD';
          var resp = new Response(nullBody ? null : u, { status: r.status || 200, statusText: r.statusText || '', headers: r.headers || {} });
          try { Object.defineProperty(resp, 'url', { value: r.url || abs.href }); } catch (e) {}
          return resp;
        }, function (e) { throw new TypeError('Failed to fetch: ' + e.message); });
      };
    }
  }
  api = chrome;
  me.api = chrome;
  me.kind = kind;
  return chrome;
}

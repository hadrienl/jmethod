/* J-Method : connexion par l'ENT. Branche la page mobile officielle de Pronote sur l'app et rend le jeton mobile. */
(function () {
  'use strict';
  if (window.top !== window) return;
  var cfg = window.__JM_ENT;
  if (!cfg || cfg.version !== 1 || typeof cfg.nonce !== 'string' || cfg.nonce.length < 16 ||
      typeof cfg.uuid !== 'string' || !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(cfg.uuid) ||
      typeof cfg.allowedOrigin !== 'string') return;
  var nonce = cfg.nonce;
  var uuid = cfg.uuid;
  var allowedOrigin = cfg.allowedOrigin;
  delete window.__JM_ENT;

  // Seules les pages mobiles Élève et Parent de l'origine Pronote attendue : rien n'est défini ni lu ailleurs (ENT, ÉduConnect).
  function trusted() {
    return location.protocol === 'https:' && location.origin === allowedOrigin &&
      /\.index-education\.net$/i.test(location.hostname) && /\/mobile\.(?:eleve|parent)\.html$/i.test(location.pathname);
  }
  if (!trusted()) return;
  if (window.__JM_ENT_HOOK && window.__JM_ENT_HOOK.nonce === nonce) return;

  var stopped = false;
  var interval;
  var started = Date.now();
  var hooked = false;

  function stop() {
    if (stopped) return;
    stopped = true;
    clearInterval(interval);
  }
  window.__JM_ENT_HOOK = { nonce: nonce, stop: stop };

  function send(type, extra) {
    if (stopped || !trusted()) return;
    var message = Object.assign({ version: 1, nonce: nonce, type: type, origin: location.origin, url: location.origin + location.pathname }, extra || {});
    try {
      if (window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.jmethodEnt) window.webkit.messageHandlers.jmethodEnt.postMessage(message);
      else if (window.JMethodEnt && typeof window.JMethodEnt.postMessage === 'function') window.JMethodEnt.postMessage(JSON.stringify(message));
      else if (window.chrome && window.chrome.webview && typeof window.chrome.webview.postMessage === 'function') window.chrome.webview.postMessage(JSON.stringify(message));
    } catch (_) { stop(); }
  }

  // Point d'entrée prévu par la page officielle pour une application : la page l'appelle en préparant sa connexion.
  // Le mode « validation appli mobile » lui fait demander un jeton mobile, exposé ensuite dans `window.loginState`.
  window.hookAccesDepuisAppli = function () {
    try {
      this.passerEnModeValidationAppliMobile('', uuid);
      if (!hooked) { hooked = true; send('progress', { stage: 'hooked' }); }
    } catch (_) { send('error', { code: 'AUTOMATION_FAILED' }); stop(); }
  };

  function valid(value, min, max) {
    return typeof value === 'string' && value.length >= min && value.length <= max && !/[\u0000-\u001f\u007f]/.test(value);
  }

  // Page « Identification impossible » : l'ENT a reconnu l'utilisateur, mais Pronote n'a pas de compte à son nom dans cet espace
  // (souvent un parent dans l'espace Élève). La page propose un formulaire envoyé à l'établissement : l'app la remplace.
  function accountNotFound() {
    var body = document.body;
    if (!body) return false;
    var text = (body.textContent || '').replace(/\s+/g, ' ');
    return text.indexOf('Identification impossible') !== -1 && /pas r\u00e9ussi \u00e0 vous identifier/i.test(text);
  }

  function tick() {
    if (stopped) return;
    if (!trusted()) { stop(); return; }
    if (Date.now() - started > 600000) { send('error', { code: 'LOGIN_TIMEOUT' }); stop(); return; }
    if (accountNotFound()) { send('error', { code: 'ACCOUNT_NOT_FOUND' }); stop(); return; }
    var state;
    try { state = window.loginState; } catch (_) { state = null; }
    if (!state || typeof state !== 'object') return;
    if (state.status === 0) {
      var login = state.login;
      var token = state.mdp;
      try { delete window.loginState; } catch (_) { window.loginState = undefined; }
      if (valid(login, 1, 256) && valid(token, 16, 512)) send('token', { login: login, token: token });
      else send('error', { code: 'AUTOMATION_FAILED' });
      stop();
    } else if (state.status === 1) {
      // Refus affiché par la page : l'utilisateur peut corriger et réessayer, la tentative continue.
      try { delete window.loginState; } catch (_) { window.loginState = undefined; }
      send('error', { code: 'ENT_LOGIN_FAILED' });
    }
  }
  interval = setInterval(tick, 500);
})();

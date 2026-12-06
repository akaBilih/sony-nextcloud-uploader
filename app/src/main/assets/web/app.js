/* Nextcloud Sync phone page. Plain JS, no libraries. Talks only to the camera that served it. */
(function () {
  'use strict';

  // --- text -----------------------------------------------------------------------------------------------
  var ES = {
    loginTitle: 'Escribe el PIN', loginHint: 'Es el número de 6 cifras que muestra la cámara.', loginBtn: 'Entrar',
    plainHttp: 'Esta página va sin cifrar por tu Wi-Fi. Configura las contraseñas en una red de confianza.',
    tabStatus: 'Estado', tabAccounts: 'Cuentas', tabRules: 'Reglas',
    titleStatus: 'Estado', titleAccounts: 'Cuentas', titleRules: 'Reglas',
    connected: 'Conectado', offline: 'Sin conexión',
    tUploaded: 'Subidas', tPending: 'Pendientes', tFailed: 'Fallos',
    wifiTitle: 'Velocidad del Wi-Fi', wifiHelp: 'Descarga 20 MB de la cámara sin cifrado y sin leer la tarjeta: el máximo que da el Wi-Fi.',
    wifiTest: 'Probar velocidad del Wi-Fi', wifiTesting: 'Midiendo…', wifiFailed: 'La prueba no ha terminado',
    activity: 'Actividad', downloadLog: 'Descargar registro completo', problems: 'Falta por configurar',
    sStarting: 'Leyendo la tarjeta', sNotConfigured: 'Falta configurar', sNothing: 'Todo subido', sReady: 'Listo para subir',
    sWaitingWifi: 'Encendiendo el Wi-Fi', sConnecting: 'Conectando', sUploading: 'Subiendo', sPaused: 'En pausa',
    sDone: 'Subida terminada', sStopped: 'Parada', sError: 'Parada por un error',
    nOfM: '{0} de {1} foto|{0} de {1} fotos', pending: '{0} foto · {1}|{0} fotos · {1}', leftAbout: 'quedan {0}', pausing: 'pausando al acabar esta foto',
    upload: 'Subir', pause: 'Pausar', resume: 'Reanudar', stop: 'Parar',
    serversTitle: 'Servidores', addAccount: '+ Añadir cuenta en este servidor', oneAccount: '{0} cuenta', nAccounts: '{0} cuentas', addServer: 'Añadir servidor', edit: 'Editar', accOn: 'Activada', accOff: 'Desactivada',
    accOnMsg: 'Cuenta activada: vuelve a salir en la cámara', accOffMsg: 'Cuenta desactivada: no sale en la cámara y sus reglas no se usan (no se borra nada)',
    passSaved: 'contraseña guardada (cifrada)', passMissing: 'falta la contraseña',
    serverName: 'Nombre', serverUrl: 'Dirección de Nextcloud (https://…)',
    accName: 'Etiqueta de la cuenta (opcional)', accNameHint: 'Es lo que sale en la cámara al elegir quién sube. Vacía = el usuario de Nextcloud.',
    accUser: 'Usuario de Nextcloud', accPass: 'Contraseña de aplicación de Nextcloud',
    accPassHint: 'No es tu contraseña normal: créala en Nextcloud → Ajustes personales → Seguridad. Se guarda cifrada en la cámara y no se vuelve a mostrar.',
    accLogin: 'Inicio de sesión de Nextcloud en este servidor', accNc: 'Nextcloud: {0}',
    accountsHint: 'Cada cuenta es una persona que usa la cámara: en la cámara eliges quién sube, y cada cuenta tiene sus reglas (pestaña Reglas).',
    addAccountPill: 'Nueva cuenta', confirmDelAccount: '¿Borrar la cuenta «{0}» y sus reglas? (en Nextcloud no se borra nada)',
    accPassKeep: 'Guardada · vacía = no cambiar',
    test: 'Probar conexión', save: 'Guardar', cancel: 'Cancelar', del: 'Borrar',
    testing: 'Probando…', testOk: 'TLS OK', saved: 'Guardado',
    rulesTitle: 'Orden de prioridad', rulesHint: 'Cada foto va a la primera regla que encaje, de arriba abajo.',
    ruleName: 'Nombre', from: 'Desde', to: 'Hasta', toHint: 'Vacío = sigue abierta (también fotos futuras)',
    kinds: 'Tipos', account: 'Cuenta', folder: 'Carpeta destino', enabled: 'Activa', video: 'Vídeo',
    pendingN: '{0} pendiente|{0} pendientes', open: 'abierta', anyDate: 'cualquier fecha', newRule: 'Nueva regla',
    noServers: 'Aún no hay servidores. Pulsa + para añadir tu Nextcloud.', noRules: 'Aún no hay reglas. Pulsa + para crear una.',
    needAccount: 'Primero añade una cuenta.', confirmDel: '¿Borrar?',
    rulesOf: 'Reglas de {0}', profilesTitle: 'Perfiles', addProfile: '+ Añadir perfil',
    profilesHint: '¿Usa la cámara más de una persona? Cada perfil tiene sus propias reglas; en la cámara se elige quién eres al abrir la app. Servidores y cuentas son comunes.',
    profileName: 'Nombre del perfil', oneRule: '{0} regla', nRules: '{0} reglas', inUse: 'en uso en la cámara',
    confirmDelProfile: '¿Borrar el perfil «{0}» y su regla?|¿Borrar el perfil «{0}» y sus {1} reglas?', lastProfile: 'Tiene que quedar al menos un perfil.',
    switchedTo: 'La cámara usa ahora la cuenta {0}', newProfile: 'Nuevo perfil', me: 'Yo',
    reviewTitle: 'Revisar fotos', reviewHint: 'Toca una foto para que no se suba (RAW y JPG van juntos). En la tarjeta no se borra ni se cambia nada.',
    filesPending: '{0} archivo pendiente|{0} archivos pendientes', photosNotUp: '{0} foto sin subir|{0} fotos sin subir',
    reviewEmpty: 'No hay nada pendiente que revisar.', photosN: '{0} foto|{0} fotos', dayNotUp: '{0} sin subir',
    dayVeto: 'Ninguna de este día', dayAllow: 'Subir todo el día', noUpload: 'No subir', sNothingVetoed: 'Nada pendiente',
    batteryLow: '{0} ¿Subir igualmente?', pluggedIn: 'Enchufada', min: '{0} min', hmin: '{0} h {1} min', sec: '{0} s',
    err: {
      wrong_pin: 'PIN incorrecto. Te quedan {0} intentos.', locked: 'Demasiados intentos. Espera {0} s.',
      internal_full: 'Memoria interna llena: no se ha guardado.', unauthorized: 'La sesión ha caducado: vuelve a escribir el PIN.', busy: 'Hay una subida en marcha.', unknown_profile: 'Esa cuenta ya no existe.',
      not_configured: 'Falta configurar: {m}', nothing_to_do: 'No hay nada que subir.', no_card: 'No hay tarjeta.',
      battery_critical: 'Batería demasiado baja: carga la cámara.', clock_wrong: 'El reloj de la cámara está mal: {m}',
      not_running: 'No hay ninguna subida en marcha.', invalid_config: 'No se puede guardar: {m}',
      password_needed: 'Escribe la contraseña de aplicación.', https_required: 'La dirección debe empezar por https://',
      unknown_account: 'Cuenta desconocida.', no_wifi: 'La cámara no está en el Wi-Fi.',
      auth: 'Nextcloud rechaza el usuario o la contraseña.', certificate: 'Certificado rechazado: {m}',
      network: 'No se puede conectar: {m}', server_busy: 'La cámara está ocupada, reintenta.', network_down: 'No se puede hablar con la cámara.'
    }
  };
  var EN = {
    loginTitle: 'Type the PIN', loginHint: 'The 6-digit number shown on the camera.', loginBtn: 'Log in',
    plainHttp: 'This page is not encrypted on your Wi-Fi. Set passwords on a network you trust.',
    tabStatus: 'Status', tabAccounts: 'Accounts', tabRules: 'Rules',
    titleStatus: 'Status', titleAccounts: 'Accounts', titleRules: 'Rules',
    connected: 'Connected', offline: 'Offline',
    tUploaded: 'Uploaded', tPending: 'Pending', tFailed: 'Failed',
    wifiTitle: 'Wi-Fi speed', wifiHelp: 'Downloads 20 MB from the camera with no encryption and no card read: the most the Wi-Fi gives.',
    wifiTest: 'Test the Wi-Fi speed', wifiTesting: 'Measuring…', wifiFailed: 'The test did not finish',
    activity: 'Activity', downloadLog: 'Download the full log', problems: 'Still to set up',
    sStarting: 'Reading the card', sNotConfigured: 'Set up first', sNothing: 'All uploaded', sReady: 'Ready to upload',
    sWaitingWifi: 'Turning on Wi-Fi', sConnecting: 'Connecting', sUploading: 'Uploading', sPaused: 'Paused',
    sDone: 'Upload finished', sStopped: 'Stopped', sError: 'Stopped on an error',
    nOfM: '{0} of {1} photo|{0} of {1} photos', pending: '{0} photo · {1}|{0} photos · {1}', leftAbout: 'about {0} left', pausing: 'pausing after this photo',
    upload: 'Upload', pause: 'Pause', resume: 'Resume', stop: 'Stop',
    serversTitle: 'Servers', addAccount: '+ Add an account on this server', oneAccount: '{0} account', nAccounts: '{0} accounts', addServer: 'Add server', edit: 'Edit', accOn: 'On', accOff: 'Off',
    accOnMsg: 'Account on: shown on the camera again', accOffMsg: 'Account off: not shown on the camera and its rules are not used (nothing deleted)',
    passSaved: 'password saved (encrypted)', passMissing: 'password missing',
    serverName: 'Name', serverUrl: 'Nextcloud address (https://…)',
    accName: 'Account label (optional)', accNameHint: 'What the camera shows when you choose who uploads. Empty = the Nextcloud user.',
    accUser: 'Nextcloud user', accPass: 'Nextcloud app password',
    accPassHint: 'Not your normal password: create one in Nextcloud → Personal settings → Security. Stored encrypted on the camera and never shown again.',
    accLogin: 'Nextcloud login on this server', accNc: 'Nextcloud: {0}',
    accountsHint: 'Each account is someone who uses the camera: on the camera you choose who uploads, and each account has its own rules (Rules tab).',
    addAccountPill: 'New account', confirmDelAccount: 'Delete account "{0}" and its rules? (nothing is deleted in Nextcloud)',
    accPassKeep: 'Saved · empty = keep',
    test: 'Test connection', save: 'Save', cancel: 'Cancel', del: 'Delete',
    testing: 'Testing…', testOk: 'TLS OK', saved: 'Saved',
    rulesTitle: 'Priority order', rulesHint: 'Each photo goes to the first rule that matches, top to bottom.',
    ruleName: 'Name', from: 'From', to: 'To', toHint: 'Empty = stays open (future photos too)',
    kinds: 'Types', account: 'Account', folder: 'Destination folder', enabled: 'Enabled', video: 'Video',
    pendingN: '{0} pending', open: 'open', anyDate: 'any date', newRule: 'New rule',
    noServers: 'No servers yet. Press + to add your Nextcloud.', noRules: 'No rules yet. Press + to add one.',
    needAccount: 'Add an account first.', confirmDel: 'Delete?',
    rulesOf: 'Rules of {0}', profilesTitle: 'Profiles', addProfile: '+ Add profile',
    profilesHint: 'More than one person uses the camera? Each profile has its own rules; the camera asks who you are when the app opens. Servers and accounts are shared.',
    profileName: 'Profile name', oneRule: '{0} rule', nRules: '{0} rules', inUse: 'in use on the camera',
    confirmDelProfile: 'Delete profile "{0}" and its rule?|Delete profile "{0}" and its {1} rules?', lastProfile: 'At least one profile must remain.',
    switchedTo: 'The camera now uses account {0}', newProfile: 'New profile', me: 'Me',
    reviewTitle: 'Review photos', reviewHint: 'Tap a photo so it is not uploaded (RAW and JPG go together). Nothing on the card is deleted or changed.',
    filesPending: '{0} file pending|{0} files pending', photosNotUp: '{0} photo not uploaded|{0} photos not uploaded',
    reviewEmpty: 'Nothing pending to review.', photosN: '{0} photo|{0} photos', dayNotUp: '{0} not uploaded',
    dayVeto: 'None of this day', dayAllow: 'Upload the whole day', noUpload: "Don't upload", sNothingVetoed: 'Nothing to upload',
    batteryLow: '{0} Upload anyway?', pluggedIn: 'Plugged in', min: '{0} min', hmin: '{0} h {1} min', sec: '{0} s',
    err: {
      wrong_pin: 'Wrong PIN. {0} attempts left.', locked: 'Too many attempts. Wait {0} s.',
      internal_full: 'Internal memory full: not saved.', unauthorized: 'Session expired: type the PIN again.', busy: 'An upload is running.', unknown_profile: 'That account no longer exists.',
      not_configured: 'Set up first: {m}', nothing_to_do: 'Nothing to upload.', no_card: 'No memory card.',
      battery_critical: 'Battery too low: charge the camera.', clock_wrong: 'Camera clock is wrong: {m}',
      not_running: 'No upload is running.', invalid_config: 'Cannot save: {m}',
      password_needed: 'Type the app password.', https_required: 'The address must start with https://',
      unknown_account: 'Unknown account.', no_wifi: 'The camera is not on Wi-Fi.',
      auth: 'Nextcloud refused the user or password.', certificate: 'Certificate rejected: {m}',
      network: 'Cannot connect: {m}', server_busy: 'The camera is busy, try again.', network_down: 'Cannot reach the camera.'
    }
  };
  var T = /^es/i.test(navigator.language || '') ? ES : EN;
  document.documentElement.lang = T === ES ? 'es' : 'en';

  // "one|other": the form for count n (the same rule in Spanish and English), filled with the arguments after n
  function plf(s, n) {
    var forms = s.split("|");
    var args = Array.prototype.slice.call(arguments, 2);
    args.unshift(forms[n === 1 || forms.length === 1 ? 0 : 1]);
    return fmt.apply(null, args);
  }
  // the same, with n as {0}
  function pl(s, n) {
    var args = Array.prototype.slice.call(arguments, 2);
    return plf.apply(null, [s, n, n].concat(args));
  }
  function fmt(s) {
    var args = Array.prototype.slice.call(arguments, 1);
    return s.replace(/\{(\d)\}/g, function (m, i) { return args[i]; });
  }
  // Messages the camera builds in English (setup problems, refusals), in Spanish when the page is.
  var ES_MSG = [
    [/^no server configured$/, 'falta añadir un servidor'],
    [/^no account configured$/, 'falta añadir una cuenta'],
    [/^no rule configured$/, 'falta crear una regla'],
    [/^no account enabled$/, 'no hay ninguna cuenta activada'],
    [/^account (.*?) has no rule$/, 'la cuenta $1 no tiene ninguna regla'],
    [/^an upload is running: stop it first$/, 'hay una subida en marcha: párala primero'],
    [/^server (.*?): (.*)$/, 'servidor $1: $2'],
    [/^account (.*?): its server is missing$/, 'cuenta $1: su servidor no existe'],
    [/^account (.*?): user is empty$/, 'cuenta $1: falta el usuario'],
    [/^account (.*?): app password not set$/, 'cuenta $1: falta la contraseña de aplicación'],
    [/^account (.*?): the stored app password cannot be read.*$/, 'cuenta $1: no se puede leer la contraseña guardada; escríbela otra vez'],
    [/^rule (.*?): its account is missing$/, 'regla $1: su cuenta no existe'],
    [/^rule (.*?): start date is after the end date$/, 'regla $1: la fecha de inicio es posterior a la de fin'],
    [/^rule (.*?): no kind of file selected$/, 'regla $1: no hay ningún tipo de archivo marcado'],
    [/^rule (.*?): (start|end) date must look like (.*)$/, 'regla $1: la fecha debe tener la forma $3'],
    [/^rule (.*?): unknown \{token\} in the folder \(allowed: (.*)\)$/, 'regla $1: pieza desconocida en la carpeta (válidas: $2)'],
    [/^an upload is already running$/, 'ya hay una subida en marcha'],
    [/^still reading the card$/, 'todavía está leyendo la tarjeta'],
    [/^no memory card$/, 'no hay tarjeta'],
    [/^nothing to upload$/, 'no hay nada que subir'],
    [/^no upload is running$/, 'no hay ninguna subida en marcha'],
    [/^battery at (\d+) %: charge the camera first$/, 'batería al $1 %: carga la cámara primero'],
    [/^battery at (\d+) %: start anyway\?$/, 'batería al $1 %.'],
    [/^Nextcloud refused the user or app password$/, 'Nextcloud rechaza el usuario o la contraseña de aplicación'],
    [/^the camera is not on Wi-Fi$/, 'la cámara no está conectada al Wi-Fi'],
    [/^(\d+) files locked in Nextcloud: next upload$/, '$1 archivos bloqueados en Nextcloud: se reintentarán en la próxima subida'],
    [/^Wi-Fi lost: not back within (\d+) s$/, 'Se perdió el Wi-Fi: no volvió en $1 s']
  ];
  function tr(text) {
    if (!text || T !== ES) return text || '';
    for (var i = 0; i < ES_MSG.length; i++)
      if (ES_MSG[i][0].test(text)) return text.replace(ES_MSG[i][0], ES_MSG[i][1]);
    return text;
  }
  function errText(body) {
    var e = T.err[body && body.code] || '{m}';
    return e.replace('{m}', tr(body && body.error))
      .replace('{0}', body && (body.attemptsLeft != null ? body.attemptsLeft : body.retryAfter));
  }
  var nf1 = new Intl.NumberFormat(T === ES ? 'es-ES' : 'en-US', {maximumFractionDigits: 1, minimumFractionDigits: 1});
  var nf0 = new Intl.NumberFormat(T === ES ? 'es-ES' : 'en-US', {maximumFractionDigits: 0});
  function mb(b) { var m = b / 1048576; return (m >= 10 ? nf0.format(m) : nf1.format(m)) + ' MB'; }
  function dur(s) {
    if (s < 60) return fmt(T.sec, Math.max(1, s));
    var m = Math.ceil(s / 60);
    return m < 60 ? fmt(T.min, m) : fmt(T.hmin, Math.floor(m / 60), m % 60);
  }
  function dmy(d) { return d ? d.slice(8) + '-' + d.slice(5, 7) + '-' + d.slice(0, 4) : ''; }

  // --- DOM helpers (textContent only: names come from the user) ---------------------------------------------
  function $(id) { return document.getElementById(id); }
  function el(tag, props, kids) {
    var e = document.createElement(tag);
    if (props) for (var k in props) {
      if (k === 'text') e.textContent = props[k];
      else if (k === 'cls') e.className = props[k];
      else if (k.slice(0, 2) === 'on') e.addEventListener(k.slice(2), props[k]);
      else e.setAttribute(k, props[k]);
    }
    (kids || []).forEach(function (c) { if (c) e.appendChild(typeof c === 'string' ? document.createTextNode(c) : c); });
    return e;
  }
  function clear(e) { while (e.firstChild) e.removeChild(e.firstChild); }
  var ICONS = {
    server: 'M4 5h16v6H4zM4 13h16v6H4zM8 8h.01M8 16h.01',
    plus: 'M12 5v14M5 12h14'
  };
  function icon(name, cls) {
    var ns = 'http://www.w3.org/2000/svg';
    var svg = document.createElementNS(ns, 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('class', 'icon ' + (cls || ''));
    svg.setAttribute('aria-hidden', 'true');
    var p = document.createElementNS(ns, 'path');
    p.setAttribute('d', ICONS[name]);
    svg.appendChild(p);
    return svg;
  }
  var toastTimer;
  function toast(msg) {
    var t = $('toast');
    t.textContent = msg;
    t.classList.remove('hidden');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { t.classList.add('hidden'); }, 3500);
  }
  Array.prototype.forEach.call(document.querySelectorAll('[data-t]'), function (n) { n.textContent = T[n.getAttribute('data-t')]; });

  // --- API ------------------------------------------------------------------------------------------------
  function api(method, path, body) {
    var opt = {method: method, credentials: 'same-origin', headers: {}};
    if (method !== 'GET') {
      opt.headers['Content-Type'] = 'application/json';
      opt.body = JSON.stringify(body || {});
    }
    return fetch(path, opt).then(function (r) {
      return r.text().then(function (t) {
        var j = {};
        try { j = t ? JSON.parse(t) : {}; } catch (e) { j = {error: t}; }
        setOnline(true);
        if (r.status === 401 && path !== '/api/login') showLogin();
        if (!r.ok) { j.status = r.status; throw j; }
        return j;
      });
    }, function () {
      setOnline(false);
      throw {code: 'network_down'};
    });
  }
  function setOnline(on) {
    var p = $('conn');
    p.textContent = on ? T.connected : T.offline;
    p.className = 'pill ' + (on ? 'ok' : '');
  }
  $('device').textContent = 'RX100 V · ' + location.hostname;

  // --- state ----------------------------------------------------------------------------------------------
  var tab = 'status';
  var status = null;
  var config = null;
  var editing = null; // {type:'server'|'account'|'rule', id, isNew}
  var testResults = {}; // serverId -> pill text
  var pollTimer = null;
  var lastCounts = null;

  function showLogin() {
    stopPoll();
    ['tab-status', 'tab-accounts', 'tab-rules', 'tabs', 'profile-bar'].forEach(function (i) { $(i).classList.add('hidden'); });
    $('login').classList.remove('hidden');
    $('title').textContent = 'Nextcloud Sync';
    setTimeout(function () { $('pin').focus(); }, 50);
  }
  function showApp() {
    $('login').classList.add('hidden');
    $('tabs').classList.remove('hidden');
    selectTab(tab);
    loadConfig();
  }

  $('login-form').addEventListener('submit', function (ev) {
    ev.preventDefault();
    $('login-error').textContent = '';
    api('POST', '/api/login', {pin: $('pin').value.replace(/\s/g, '')}).then(function () {
      $('pin').value = '';
      showApp();
    }, function (e) { $('login-error').textContent = errText(e); });
  });

  Array.prototype.forEach.call(document.querySelectorAll('.tabs button'), function (b) {
    b.addEventListener('click', function () { selectTab(b.getAttribute('data-tab')); });
  });
  function selectTab(t) {
    tab = t;
    editing = null;
    Array.prototype.forEach.call(document.querySelectorAll('.tabs button'), function (b) {
      b.classList.toggle('active', b.getAttribute('data-tab') === t);
    });
    ['status', 'accounts', 'rules'].forEach(function (n) { $('tab-' + n).classList.toggle('hidden', n !== t); });
    $('title').textContent = t === 'status' ? T.titleStatus : t === 'accounts' ? T.titleAccounts : T.titleRules;
    renderProfileBar();
    if (t === 'status') poll(); else { stopPoll(); renderConfig(); schedule(10000); }
  }

  // --- who uses the camera: the accounts (the camera calls them profiles internally) ---------------------------
  function profile(id) { return config.profiles.filter(function (p) { return p.id === id; })[0]; }
  function activeProfile() { return config && (profile(config.activeProfile) || config.profiles[0]); }
  function profileColor(p) { return 'pc' + (Math.max(0, config.profiles.indexOf(p)) % 6); }
  function pn(p) { return p.name || '?'; }
  function initial(name) { return (name || '?').charAt(0).toUpperCase(); }
  function rulesOf(p) { return config.rules.filter(function (r) { return p && r.profileId === p.id; }); }

  // The pills: who uses the camera (the accounts), on Estado and Reglas, with "+ Nueva cuenta"
  function renderProfileBar() {
    var bar = $('profile-bar');
    var show = config && config.profiles.length > 0 && tab !== 'accounts' && $('login').classList.contains('hidden');
    bar.classList.toggle('hidden', !show);
    if (!show) return;
    var act = activeProfile();
    var key = config.profiles.map(function (p) { return p.id + ':' + p.name; }).join('|') + '>' + act.id;
    if (bar.getAttribute('data-key') === key) return;
    bar.setAttribute('data-key', key);
    clear(bar);
    config.profiles.forEach(function (p) {
      bar.appendChild(el('button', {cls: 'ppill' + (p === act ? ' on' : ''), 'aria-pressed': String(p === act),
        onclick: function () { if (p !== activeProfile()) useProfile(p); }}, [
        el('span', {cls: 'pav ' + profileColor(p), text: initial(pn(p))}),
        el('span', {cls: 'pname', text: pn(p)})]));
    });
    bar.appendChild(el('button', {cls: 'ppill add', onclick: newAccount}, [icon('plus', 'padd'), el('span', {cls: 'pname', text: T.addAccountPill})]));
  }

  // "+ Nueva cuenta": the account form on the first server (or a new server when there is none)
  function newAccount() {
    selectTab('accounts');
    editing = config.servers.length ? {type: 'account', id: null, isNew: true, serverId: config.servers[0].id}
      : {type: 'server', id: null, isNew: true};
    renderAccounts();
    setTimeout(function () { var f = document.querySelector('#servers .form input'); if (f) { f.scrollIntoView({block: 'center'}); f.focus(); } }, 250);
  }
  function newIdIn(c, prefix) {
    var used = {};
    ['servers', 'accounts', 'rules'].forEach(function (k) { c[k].forEach(function (x) { if (x.id) used[x.id] = 1; }); });
    for (var n = 1; ; n++) if (!used[prefix + n]) return prefix + n;
  }

  function useProfile(p) {
    api('POST', '/api/profile/active', {id: p.id}).then(function () {
      editing = null;
      toast(fmt(T.switchedTo, pn(p)));
      return loadConfig().then(poll);
    }, function (e) { toast(errText(e)); });
  }


  // --- polling (2 s on Estado; 10 s elsewhere; none while the page is hidden) -----------------------------
  function stopPoll() { clearTimeout(pollTimer); pollTimer = null; }
  function schedule(ms) { stopPoll(); if (!document.hidden) pollTimer = setTimeout(poll, ms); }
  function poll() {
    api('GET', '/api/status').then(function (s) {
      status = s;
      // The profile was changed on the camera (or by another phone): reload what the tabs show
      if (config && s.profile && s.profile.id && s.profile.id !== config.activeProfile && !editing) loadConfig();
      renderStatus();
      var counts = JSON.stringify(s.pending.byRule);
      if (tab === 'rules' && !editing && counts !== lastCounts) renderRules();
      lastCounts = counts;
      schedule(tab === 'status' ? 2000 : 10000);
    }, function (e) { if (e.status !== 401) schedule(5000); });
  }
  document.addEventListener('visibilitychange', function () {
    if (document.hidden) stopPoll(); else if ($('login').classList.contains('hidden')) poll();
  });

  // --- Estado ---------------------------------------------------------------------------------------------
  var LABELS = {starting: 'sStarting', not_configured: 'sNotConfigured', nothing_to_do: 'sNothing', ready: 'sReady',
    waiting_wifi: 'sWaitingWifi', connecting: 'sConnecting', uploading: 'sUploading', paused: 'sPaused',
    done: 'sDone', stopped: 'sStopped', error: 'sError'};

  function renderStatus() {
    var s = status;
    if (!s) return;
    // Which version the camera runs (0.8.4): tells an old app from an old page
    Array.prototype.forEach.call(document.querySelectorAll('.app-version'), function (p) { p.textContent = 'Nextcloud Sync ' + (s.version || ''); });
    var run = s.run, busy = s.busy;
    var label = $('st-label');
    label.textContent = s.state === 'nothing_to_do' && s.pending.vetoed ? T.sNothingVetoed : T[LABELS[s.state]] || s.state;
    label.className = 'label' + (s.state === 'error' || s.state === 'not_configured' ? ' amber' : '');
    if (busy || s.state === 'done' || s.state === 'stopped' || s.state === 'error') {
      var idx = Math.max(run.doneFiles, run.current ? run.current.index : 0);
      $('st-count').textContent = plf(T.nOfM, run.files, idx, run.files);
      var sent = run.doneBytes + (run.current ? run.current.sent : 0);
      $('st-bar').style.width = (run.bytes > 0 ? Math.min(100, sent * 100 / run.bytes) : 0) + '%';
      var sp = [];
      if (run.bytesPerSecond > 0) sp.push(nf1.format(run.bytesPerSecond / 1048576) + ' MB/s');
      if (run.pausing) sp.push(T.pausing);
      else if (run.etaSeconds >= 0 && s.state === 'uploading') sp.push(fmt(T.leftAbout, dur(run.etaSeconds)));
      $('st-speed').textContent = sp.join(' · ');
      $('st-file').textContent = run.current ? run.current.name + ' → /' + run.current.remote.replace(/[^/]*$/, '') : '';
    } else {
      $('st-count').textContent = s.pending.files ? pl(T.pending, s.pending.files, mb(s.pending.bytes)) : s.pending.vetoed ? T.sNothingVetoed : T.sNothing;
      $('st-bar').style.width = '0%';
      $('st-speed').textContent = s.state === 'not_configured' ? tr(s.message) : '';
      $('st-file').textContent = '';
    }
    $('st-error').textContent = tr(s.error);
    $('t-up').textContent = run.uploaded;
    $('t-pend').textContent = busy ? Math.max(0, run.files - run.doneFiles) : s.pending.files;
    $('t-fail').textContent = run.failed + run.conflicts;
    renderReviewSummary();

    // Rebuild the buttons only when they change: replacing them every poll can swallow a tap.
    var paused = s.state === 'paused' || run.pausing;
    var canStart = (s.state === 'ready' || s.state === 'done' || s.state === 'stopped' || s.state === 'error') && s.pending.files > 0;
    var key = busy ? (paused ? 'resume' : 'pause') : canStart ? 'start' : '';
    var b = $('st-buttons');
    if (b.getAttribute('data-key') !== key) {
    b.setAttribute('data-key', key);
    clear(b);
    if (busy) {
      b.appendChild(el('button', {cls: 'btn dark', text: paused ? T.resume : T.pause,
        onclick: function () { action(paused ? 'resume' : 'pause'); }}));
      b.appendChild(el('button', {cls: 'btn', text: T.stop, onclick: function () { action('stop'); }}));
    } else if (canStart) {
      b.appendChild(el('button', {cls: 'btn primary', text: T.upload, onclick: function () { action('start'); }}));
    }
    }

    var log = $('log');
    clear(log);
    s.logTail.slice(-8).forEach(function (line) {
      var m = /^(\d\d:\d\d)(:\d\d)? (.*)$/.exec(line);
      log.appendChild(el('li', null, [el('time', {text: m ? m[1] : ''}), el('span', {text: m ? m[3] : line})]));
    });
    var probs = config ? config.problems : [];
    $('problems-card').classList.toggle('hidden', !probs.length);
    clear($('problems'));
    probs.forEach(function (p) { $('problems').appendChild(el('li', {text: tr(p)})); });

    var pill = $('conn');
    if (s.battery && s.battery.percent != null)
      pill.textContent = T.connected + ' · ' + (s.battery.charging ? '⚡ ' + T.pluggedIn + ' · ' : '') + s.battery.percent + ' %';
  }

  function action(what, force) {
    api('POST', '/api/upload/' + what, force ? {force: true} : {}).then(poll, function (e) {
      if (e.code === 'battery_low') {
        if (confirm(fmt(T.batteryLow, tr(e.error)))) action(what, true);
      } else toast(errText(e));
    });
  }

  // --- Revisar fotos (vetoes) ------------------------------------------------------------------------------
  var review = null;      // {days:[{day,shots,vetoed}], shots:[{id,name,day,kinds,bytes,vetoed,thumb}]}
  var reviewDay = null;
  var reviewOpen = false;
  var reviewKey = null;   // pending files + vetoed: reload the review when it changes
  var dayFmt = new Intl.DateTimeFormat(T === ES ? 'es-ES' : 'en-GB', {weekday: 'short', day: 'numeric', month: 'short', timeZone: 'UTC'});
  function dayLabel(d) { try { return dayFmt.format(new Date(d + 'T00:00:00Z')); } catch (e) { return d; } }
  function thumbUrl(id) { return window.__thumbUrl ? window.__thumbUrl(id) : '/api/thumb?id=' + encodeURIComponent(id); }

  $('review-toggle').addEventListener('click', function () {
    reviewOpen = !reviewOpen;
    $('review-toggle').setAttribute('aria-expanded', String(reviewOpen));
    $('review-card').classList.toggle('open', reviewOpen);
    $('review-body').classList.toggle('hidden', !reviewOpen);
    if (reviewOpen) loadReview();
  });
  $('review-day-all').addEventListener('click', function () {
    if (!review) return;
    var shots = review.shots.filter(function (s) { return s.day === reviewDay; });
    var all = shots.every(function (s) { return s.vetoed; });
    setVeto(shots.map(function (s) { return s.id; }), !all);
  });

  function loadReview() {
    return api('GET', '/api/review').then(function (r) { review = r; renderReview(); }, function (e) { toast(errText(e)); });
  }
  function setVeto(ids, veto) {
    if (!ids.length) return;
    // show it at once; the camera's answer confirms it
    review.shots.forEach(function (s) { if (ids.indexOf(s.id) >= 0) s.vetoed = veto; });
    renderReview();
    api('POST', '/api/veto', {ids: ids, veto: veto}).then(function () { loadReview(); poll(); },
      function (e) { toast(errText(e)); loadReview(); });
  }
  function renderReviewSummary() {
    var s = status;
    if (!s) return;
    var v = s.pending.vetoed || 0;
    $('review-sum').textContent = pl(T.filesPending, s.pending.files) + (v ? ' · ' + pl(T.photosNotUp, v) : '');
    $('review-card').classList.toggle('hidden', !s.pending.files && !v);
    var key = s.pending.files + '/' + v + '/' + s.pending.bytes;
    if (reviewOpen && reviewKey !== null && key !== reviewKey && !s.busy) loadReview();
    reviewKey = key;
  }
  function renderReview() {
    if (!review) return;
    var days = $('review-days'), grid = $('review-grid');
    clear(days);
    clear(grid);
    if (!review.shots.length) {
      grid.appendChild(el('p', {cls: 'muted small', text: T.reviewEmpty}));
      $('review-day-sum').textContent = '';
      $('review-day-all').classList.add('hidden');
      return;
    }
    var known = review.days.some(function (d) { return d.day === reviewDay; });
    if (!known) reviewDay = review.days[review.days.length - 1].day; // the most recent day
    review.days.forEach(function (d) {
      var on = d.day === reviewDay;
      var b = el('button', {cls: 'daypill' + (on ? ' on' : '') + (d.vetoed ? ' some' : ''), 'aria-pressed': String(on),
        onclick: function () { reviewDay = d.day; renderReview(); }},
        [el('span', {text: dayLabel(d.day)}), el('span', {cls: 'n', text: String(d.shots)})]);
      days.appendChild(b);
    });
    var shots = review.shots.filter(function (s) { return s.day === reviewDay; });
    var vetoed = shots.filter(function (s) { return s.vetoed; }).length;
    $('review-day-sum').textContent = pl(T.photosN, shots.length) + ' · ' + pl(T.dayNotUp, vetoed);
    var all = $('review-day-all');
    all.classList.remove('hidden');
    all.textContent = vetoed === shots.length ? T.dayAllow : T.dayVeto;
    shots.forEach(function (s) {
      var media = s.thumb
        ? el('img', {src: thumbUrl(s.id), alt: s.name, loading: 'lazy', decoding: 'async'})
        : el('span', {cls: 'video', text: T.video});
      var kids = [el('span', {cls: 'frame'}, [media,
        s.kinds.indexOf('+') >= 0 ? el('span', {cls: 'pair', text: 'RAW+JPG'}) : null,
        s.vetoed ? el('span', {cls: 'band', text: '× ' + T.noUpload}) : null]),
        el('span', {cls: 'cap', text: s.name + ' · ' + mb(s.bytes)})];
      grid.appendChild(el('button', {cls: 'shot' + (s.vetoed ? ' vetoed' : ''), 'aria-pressed': String(s.vetoed),
        title: s.name + ' (' + s.kinds + ')', onclick: function () { setVeto([s.id], !s.vetoed); }}, kids));
    });
  }

  // --- config ---------------------------------------------------------------------------------------------
  function loadConfig() {
    return api('GET', '/api/config').then(function (c) { config = c; renderConfig(); if (status) renderStatus(); });
  }
  function renderConfig() {
    if (!config) return;
    if (tab === 'accounts') renderAccounts();
    if (tab === 'rules') renderRules();
    renderProfileBar();
  }
  function copy(o) { return JSON.parse(JSON.stringify(o)); }
  function save(next, okMsg) {
    var body = copy(next);
    return api('PUT', '/api/config', body).then(function (r) {
      editing = null;
      toast(okMsg || T.saved);
      return loadConfig().then(function () { return r; });
    }, function (e) { toast(errText(e)); throw e; });
  }
  function host(url) { return url.replace(/^https?:\/\//, '').replace(/\/.*$/, ''); }
  function server(id) { return config.servers.filter(function (s) { return s.id === id; })[0]; }
  function account(id) { return config.accounts.filter(function (a) { return a.id === id; })[0]; }
  function strip(c) { // what PUT expects: no apppassSet; keep the rest
    c.accounts.forEach(function (a) { delete a.apppassSet; });
    delete c.problems; delete c.tokens; delete c.kinds; delete c.activeProfile;
    return c;
  }

  // --- Servidores y cuentas ---------------------------------------------------------------------------------
  // Wi-Fi ceiling (0.7.9): the camera streams generated bytes over plain HTTP; MB/s as the phone receives them
  $('wifi-test').addEventListener('click', function () {
    var b = $('wifi-test'), out = $('wifi-result');
    b.disabled = true;
    out.textContent = T.wifiTesting;
    var t0 = Date.now();
    fetch('/api/speed?mb=20', {credentials: 'same-origin'}).then(function (r) {
      if (!r.ok) throw r.status;
      return r.arrayBuffer();
    }).then(function (buf) {
      var s = Math.max(0.001, (Date.now() - t0) / 1000), mb = buf.byteLength / 1048576;
      out.textContent = mb.toFixed(1) + ' MB / ' + s.toFixed(1) + ' s = ' + (mb / s).toFixed(2) + ' MB/s';
    }, function () {
      out.textContent = T.wifiFailed;
    }).then(function () { b.disabled = false; });
  });
  $('add-server').addEventListener('click', function () { editing = {type: 'server', id: null, isNew: true}; renderAccounts(); });

  function renderAccounts() {
    var box = $('servers');
    clear(box);
    if (editing && editing.type === 'server' && editing.isNew) box.appendChild(serverForm(null));
    if (!config.servers.length && !editing) box.appendChild(el('p', {cls: 'muted', text: T.noServers}));
    config.servers.forEach(function (s) {
      if (editing && editing.type === 'server' && editing.id === s.id) { box.appendChild(serverForm(s)); return; }
      var card = el('section', {cls: 'card server'});
      var pill = testResults[s.id];
      var accs = config.accounts.filter(function (a) { return a.serverId === s.id; });
      card.appendChild(el('div', {cls: 'server-head'}, [
        icon('server', 'server-icon'),
        el('div', {cls: 'server-text'}, [
          el('div', {cls: 'server-name', text: s.name}),
          el('div', {cls: 'server-host', text: host(s.url)})]),
        el('div', {cls: 'server-side'}, [
          pill ? el('span', {cls: 'pill ' + (pill.ok ? 'ok' : 'amber'), text: pill.text}) : null,
          el('button', {cls: 'btn small', text: T.edit, onclick: function () { editing = {type: 'server', id: s.id}; renderAccounts(); }})])
      ]));
      var list = el('div', {cls: 'acc-list'});
      list.appendChild(el('div', {cls: 'acc-label', text: fmt(accs.length === 1 ? T.oneAccount : T.nAccounts, accs.length)}));
      accs.forEach(function (a) {
        if (editing && editing.type === 'account' && editing.id === a.id) { list.appendChild(accountForm(s, a)); return; }
        var on = a.enabled !== false;
        list.appendChild(el('div', {cls: 'acc' + (on ? '' : ' acc-off')}, [
          el('div', {cls: 'avatar', text: (a.name || a.user || '?').charAt(0).toUpperCase()}),
          el('div', {cls: 'acc-text'}, [
            el('div', {cls: 'who', text: a.name}),
            el('div', {cls: 'acc-meta'}, [fmt(T.accNc, a.user) + ' · ',
              el('span', {cls: a.apppassSet ? '' : 'amber', text: a.apppassSet ? T.passSaved : T.passMissing})]),
            // 0.8.4: switch an account off without deleting it (hidden on the camera, its rules unused). Under the
            // name, so it stays visible on a narrow phone
            el('button', {cls: 'toggle small' + (on ? ' on' : ''), text: on ? T.accOn : T.accOff, onclick: function () {
              var c = strip(copy(config));
              c.accounts.forEach(function (x) { if (x.id === a.id) x.enabled = !on; });
              save(c, on ? T.accOffMsg : T.accOnMsg);
            }})]),
          el('button', {cls: 'linkbtn', text: T.edit, onclick: function () { editing = {type: 'account', id: a.id}; renderAccounts(); }})
        ]));
      });
      if (editing && editing.type === 'account' && editing.isNew && editing.serverId === s.id) list.appendChild(accountForm(s, null));
      else list.appendChild(el('button', {cls: 'acc-add', onclick: function () { editing = {type: 'account', id: null, isNew: true, serverId: s.id}; renderAccounts(); }},
        [icon('plus', 'acc-add-icon'), T.addAccount.replace(/^\+\s*/, '')]));
      card.appendChild(list);
      box.appendChild(card);
    });
  }

  function field(label, input, hint) {
    return el('div', null, [el('label', {text: label}), input, hint ? el('div', {cls: 'hint', text: hint}) : null]);
  }

  function serverForm(s) {
    var name = el('input', {value: s ? s.name : '', placeholder: 'Casa'});
    var url = el('input', {value: s ? s.url : 'https://', type: 'url', autocapitalize: 'off', autocorrect: 'off', spellcheck: 'false', cls: 'mono'});
    var card = el('section', {cls: 'card edit form'}, [field(T.serverName, name), field(T.serverUrl, url)]);
    var buttons = el('div', {cls: 'buttons'});
    if (s) buttons.appendChild(el('button', {cls: 'btn danger', text: T.del, onclick: function () {
      if (!confirm(T.confirmDel)) return;
      var c = strip(copy(config));
      c.servers = c.servers.filter(function (x) { return x.id !== s.id; });
      save(c);
    }}));
    buttons.appendChild(el('button', {cls: 'btn', text: T.cancel, onclick: function () { editing = null; renderAccounts(); }}));
    buttons.appendChild(el('button', {cls: 'btn primary', text: T.save, onclick: function () {
      var c = strip(copy(config));
      if (s) { var x = c.servers.filter(function (y) { return y.id === s.id; })[0]; x.name = name.value.trim(); x.url = url.value.trim(); }
      else c.servers.push({name: name.value.trim(), url: url.value.trim()});
      save(c);
    }}));
    card.appendChild(buttons);
    return card;
  }

  function accountForm(s, a) {
    var user = el('input', {value: a ? a.user : '', autocapitalize: 'off', autocorrect: 'off', spellcheck: 'false'});
    var name = el('input', {value: a && a.name !== a.user ? a.name : '', placeholder: a ? a.user : ''});
    user.addEventListener('input', function () { name.placeholder = user.value.trim(); });
    var pass = el('input', {type: 'password', autocomplete: 'new-password', placeholder: a && a.apppassSet ? T.accPassKeep : ''});
    var result = el('p', {cls: 'error'});
    var card = el('div', {cls: 'card edit form'}, [el('div', {cls: 'label', text: T.accLogin}), field(T.accUser, user),
      field(T.accPass, pass, T.accPassHint), field(T.accName, name, T.accNameHint), result]);
    var buttons = el('div', {cls: 'buttons'});
    if (a) buttons.appendChild(el('button', {cls: 'btn danger', text: T.del, onclick: function () {
      if (!confirm(fmt(T.confirmDelAccount, a.name || a.user))) return;
      var c = strip(copy(config));
      c.accounts = c.accounts.filter(function (x) { return x.id !== a.id; });
      c.rules = c.rules.filter(function (x) { return x.accountId !== a.id; });
      save(c);
    }}));
    var testBtn = el('button', {cls: 'btn', text: T.test, onclick: function () {
      testBtn.disabled = true;
      testBtn.textContent = T.testing;
      result.textContent = '';
      api('POST', '/api/test-connection', {accountId: a ? a.id : '', url: s.url, user: user.value.trim(), apppass: pass.value})
        .then(function (r) {
          if (r.ok) {
            testResults[s.id] = {ok: true, text: (/TLS ?v?1\.\d/.exec(r.tls || '') || ['TLS'])[0].replace(/TLS ?v?/, 'TLS ') + ' OK'};
            result.className = 'ok small';
            result.textContent = (r.tls || T.testOk) + ' · ' + r.ms + ' ms';
          } else {
            testResults[s.id] = {ok: false, text: '✕'};
            result.className = 'error';
            result.textContent = errText(r);
          }
        }, function (e) { result.className = 'error'; result.textContent = errText(e); })
        .then(function () { testBtn.disabled = false; testBtn.textContent = T.test; });
    }});
    buttons.appendChild(testBtn);
    buttons.appendChild(el('button', {cls: 'btn', text: T.cancel, onclick: function () { editing = null; renderAccounts(); }}));
    buttons.appendChild(el('button', {cls: 'btn primary', text: T.save, onclick: function () {
      var c = strip(copy(config));
      var x = a ? c.accounts.filter(function (y) { return y.id === a.id; })[0] : {id: newIdIn(c, 'a'), serverId: s.id};
      x.name = name.value.trim();
      x.user = user.value.trim();
      if (pass.value) x.apppass = pass.value;
      if (!a) c.accounts.push(x);
      pass.value = '';
      save(c);
    }}));
    card.appendChild(buttons);
    return card;
  }

  // --- Reglas ---------------------------------------------------------------------------------------------
  $('add-rule').addEventListener('click', function () {
    if (!config.accounts.length) { toast(T.needAccount); return; }
    editing = {type: 'rule', id: null, isNew: true};
    renderRules();
  });

  function pendingFor(id) {
    if (!status) return null;
    var c = status.pending.byRule.filter(function (r) { return r.id === id; })[0];
    return c ? c.files : 0;
  }

  function renderRules() {
    var box = $('rules');
    clear(box);
    var act = activeProfile();
    var mine = rulesOf(act);
    $('rules-title').textContent = act ? fmt(T.rulesOf, pn(act)) : T.rulesTitle;
    if (editing && editing.type === 'rule' && editing.isNew) box.appendChild(ruleForm(null));
    if (!mine.length && !(editing && editing.type === 'rule' && editing.isNew)) box.appendChild(el('p', {cls: 'muted', text: T.noRules}));
    mine.forEach(function (r, i) {
      if (editing && editing.type === 'rule' && editing.id === r.id) { box.appendChild(ruleForm(r)); return; }
      var a = account(r.accountId), s = a && server(a.serverId);
      var range = !r.dateFrom && !r.dateTo ? T.anyDate : dmy(r.dateFrom) + ' → ' + (r.dateTo ? dmy(r.dateTo) : T.open);
      var kinds = r.kinds.map(function (k) { return k === 'VIDEO' ? T.video : k; }).join(', ');
      var p = pendingFor(r.id);
      var up = el('button', {cls: 'btn small', text: '↑', 'aria-label': 'up', onclick: function () { move(i, -1); }});
      var down = el('button', {cls: 'btn small', text: '↓', 'aria-label': 'down', onclick: function () { move(i, 1); }});
      if (i === 0) up.disabled = true;
      if (i === mine.length - 1) down.disabled = true;
      box.appendChild(el('section', {cls: 'card rule-card' + (r.enabled ? '' : ' off')}, [
        el('div', {cls: 'n', text: String(i + 1)}),
        el('div', {cls: 'body'}, [
          el('div', {cls: 'title', text: r.name}),
          el('div', {cls: 'meta', text: range + ' · ' + kinds}),
          el('div', {cls: 'meta', text: (s ? s.name : '?') + ' / ' + (a ? a.name : '?') + (p != null ? ' · ' + pl(T.pendingN, p) : '')}),
          el('div', {cls: 'meta mono', text: r.folder})
        ]),
        el('div', {cls: 'side'}, [
          el('button', {cls: 'btn small', text: T.edit, onclick: function () { editing = {type: 'rule', id: r.id}; renderRules(); }}),
          el('div', {cls: 'order'}, [up, down])
        ])
      ]));
    });
  }

  // Moves the i-th rule of the active profile past its neighbour in that profile (other profiles keep their places)
  function move(i, d) {
    var c = strip(copy(config));
    var pid = activeProfile().id;
    var idx = [];
    c.rules.forEach(function (r, k) { if (r.profileId === pid) idx.push(k); });
    var a = idx[i], b = idx[i + d];
    if (a == null || b == null) return;
    var t = c.rules[a]; c.rules[a] = c.rules[b]; c.rules[b] = t;
    save(c);
  }

  function expand(t, day, kind) {
    return t.replace(/\{yyyy-MM-dd\}/g, day).replace(/\{yyyy\}/g, day.slice(0, 4)).replace(/\{yy\}/g, day.slice(2, 4))
      .replace(/\{MM\}/g, day.slice(5, 7)).replace(/\{dd\}/g, day.slice(8, 10)).replace(/\{kind\}/g, kind);
  }

  function ruleForm(r) {
    var today = new Date();
    var iso = today.getFullYear() + '-' + ('0' + (today.getMonth() + 1)).slice(-2) + '-' + ('0' + today.getDate()).slice(-2);
    var name = el('input', {value: r ? r.name : T.newRule});
    var from = el('input', {type: 'date', value: r ? r.dateFrom : iso});
    var to = el('input', {type: 'date', value: r ? r.dateTo : ''});
    var kinds = {};
    (r ? r.kinds : config.kinds).forEach(function (k) { kinds[k] = true; });
    var toggles = el('div', {cls: 'toggles'});
    config.kinds.forEach(function (k) {
      var b = el('button', {cls: 'toggle' + (kinds[k] ? ' on' : ''), type: 'button', text: k === 'VIDEO' ? T.video : k,
        onclick: function () { kinds[k] = !kinds[k]; b.classList.toggle('on', kinds[k]); updateExample(); }});
      toggles.appendChild(b);
    });
    var folder = el('input', {cls: 'mono', value: r ? r.folder : '/Fotos/{yyyy}/{yyyy-MM-dd}', autocapitalize: 'off', autocorrect: 'off', spellcheck: 'false'});
    var example = el('div', {cls: 'example'});
    var enabled = el('input', {type: 'checkbox'});
    enabled.checked = r ? r.enabled : true;
    function updateExample() {
      var day = from.value || iso;
      var kind = kinds.ARW ? 'ARW' : kinds.JPG ? 'JPG' : 'VIDEO';
      var file = kind === 'VIDEO' ? 'C0001.MP4' : 'DSC00047.' + kind;
      var path = expand(folder.value, day, kind).replace(/\/+$/, '');
      example.textContent = file + ' → ' + (path.charAt(0) === '/' ? '' : '/') + path + '/';
    }
    folder.addEventListener('input', updateExample);
    from.addEventListener('change', updateExample);
    updateExample();
    var card = el('section', {cls: 'card edit form'}, [
      field(T.ruleName, name),
      el('div', {cls: 'two'}, [field(T.from, from), field(T.to, to)]),
      el('div', {cls: 'hint', text: T.toHint}),
      el('label', {text: T.kinds}), toggles,
      field(T.folder, folder, config.tokens.join(' ')), example,
      el('label', {cls: 'check'}, [enabled, T.enabled])
    ]);
    var buttons = el('div', {cls: 'buttons'});
    if (r) buttons.appendChild(el('button', {cls: 'btn danger', text: T.del, onclick: function () {
      if (!confirm(T.confirmDel)) return;
      var c = strip(copy(config));
      c.rules = c.rules.filter(function (x) { return x.id !== r.id; });
      save(c);
    }}));
    buttons.appendChild(el('button', {cls: 'btn', text: T.cancel, onclick: function () { editing = null; renderRules(); }}));
    buttons.appendChild(el('button', {cls: 'btn primary', text: T.save, onclick: function () {
      var c = strip(copy(config));
      var x = r ? c.rules.filter(function (y) { return y.id === r.id; })[0] : {};
      x.name = name.value.trim();
      x.dateFrom = from.value;
      x.dateTo = to.value;
      x.kinds = config.kinds.filter(function (k) { return kinds[k]; });
      x.folder = folder.value.trim();
      x.enabled = enabled.checked;
      if (!r) { x.accountId = activeProfile().id; c.rules.push(x); }
      save(c);
    }}));
    card.appendChild(buttons);
    return card;
  }

  // Hide the bottom tab bar while a field is being edited, so the phone keyboard cannot push it over the form.
  document.addEventListener('focusin', function (ev) {
    if (/^(INPUT|SELECT|TEXTAREA)$/.test(ev.target.tagName) && ev.target.type !== 'checkbox') document.body.classList.add('typing');
  });
  document.addEventListener('focusout', function () {
    setTimeout(function () {
      var a = document.activeElement;
      if (!a || !/^(INPUT|SELECT|TEXTAREA)$/.test(a.tagName)) document.body.classList.remove('typing');
    }, 50);
  });
  // Keep-alive (0.8.2): status polling does not count as use (a page forgotten on Estado must not keep the camera's
  // Wi-Fi on), so while someone is touching or typing on the page, tell the camera every 10 s that it is in use.
  var lastActivity = Date.now();
  ['input', 'keydown', 'touchstart', 'click', 'scroll'].forEach(function (e) {
    document.addEventListener(e, function () { lastActivity = Date.now(); }, {passive: true, capture: true});
  });
  setInterval(function () {
    if (Date.now() - lastActivity < 60000 && $('login').classList.contains('hidden')) api('GET', '/api/ping').then(null, function () {});
  }, 10000);

  // --- start ----------------------------------------------------------------------------------------------
  setOnline(true);
  api('GET', '/api/session').then(function (s) { if (s.authenticated) showApp(); else showLogin(); }, showLogin);
})();

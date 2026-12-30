'use strict';
/* Modo VR (tela dividida + giroscópio) e controle PS4 do Mundo de Blocos.
   Carregado pelo app QuestVR depois do jogo; usa as variáveis globais dele sem alterá-lo. */
(function () {
  var cfg = { lens: 63, dist: 1, offsetY: 0, fov: 100, ipd: 64, look: 0, sens: 1, invertY: 0, quality: 2,
    hud: 100, swapSticks: 0, deadzone: 15, fps: 0, dynRes: 1, confirm: 0 };
  Object.assign(cfg, window.APP_CFG || {});
  var EYE_TAN = Math.tan(cfg.fov * Math.PI / 360), SCREEN_TO_LENS = 42, IPD = cfg.ipd / 1000;
  var Q = Math.max(0, Math.min(4, Math.round(cfg.quality)));
  var VR = window.VR = { active: true };

  /* ---------- giroscópio ---------- */
  var orient = null, lastAlpha = 0, gotAbsolute = false, lastMotionT = 0, sensor = '';
  function onOrient(e, absolute) {
    if (e.beta === null && e.gamma === null && e.alpha === null) return;
    if (gotAbsolute && !absolute) return;
    if (absolute) gotAbsolute = true;
    if (e.alpha !== null && e.alpha !== undefined) lastAlpha = e.alpha;
    orient = { alpha: (e.alpha === null || e.alpha === undefined) ? lastAlpha : e.alpha, beta: e.beta || 0, gamma: e.gamma || 0 };
    sensor = 'orientacao';
  }
  addEventListener('deviceorientationabsolute', function (e) { onOrient(e, true); });
  addEventListener('deviceorientation', function (e) { onOrient(e, false); });
  addEventListener('devicemotion', function (e) { // só para aparelhos sem o evento de orientação
    var rr = e.rotationRate;
    if (!rr || sensor === 'orientacao' || (rr.alpha === null && rr.beta === null && rr.gamma === null)) return;
    var now = performance.now(), dt = lastMotionT ? Math.min(0.1, (now - lastMotionT) / 1000) : 0;
    lastMotionT = now;
    if (!orient) orient = { alpha: 0, beta: 90, gamma: 0 };
    orient.alpha = (orient.alpha - (rr.alpha || 0) * dt + 360) % 360;
    orient.beta += (rr.beta || 0) * dt; orient.gamma += (rr.gamma || 0) * dt;
  });
  var zee = new THREE.Vector3(0, 0, 1), eul = new THREE.Euler(), q0 = new THREE.Quaternion();
  var q1 = new THREE.Quaternion(-Math.SQRT1_2, 0, 0, Math.SQRT1_2);
  var headQ = new THREE.Quaternion(), tmpQ = new THREE.Quaternion(), headE = new THREE.Euler(0, 0, 0, 'YXZ');
  var headReady = false, turn = 0, tilt = 0, needRecenter = true;
  function readHead() {
    if (!orient) return false;
    var r = Math.PI / 180, angle = (screen.orientation ? screen.orientation.angle : window.orientation || 0) * r;
    eul.set(orient.beta * r, orient.alpha * r, -orient.gamma * r, 'YXZ');
    tmpQ.setFromEuler(eul).multiply(q1).multiply(q0.setFromAxisAngle(zee, -angle));
    if (!headReady) { headQ.copy(tmpQ); headReady = true; } else headQ.slerp(tmpQ, 0.55);
    headE.setFromQuaternion(headQ, 'YXZ');
    return true;
  }
  function useGyro() { return cfg.look !== 2 && !!orient; }
  function recenter(quiet) {
    headReady = false;
    if (!readHead()) { needRecenter = true; return; }
    turn = player.yaw - headE.y; tilt = 0; needRecenter = false;
    if (!quiet) toast('🎯 Visão centralizada');
  }
  VR.recenter = recenter;
  function applyHead() {
    if (!useGyro() || !readHead()) return;
    if (needRecenter) recenter(true);
    player.yaw = headE.y + turn;
    player.pitch = Math.max(-1.55, Math.min(1.55, headE.x + tilt));
  }
  var baseUpdatePlayer = updatePlayer;
  updatePlayer = function (dt) { applyHead(); baseUpdatePlayer(dt); };

  /* ---------- desempenho ---------- */
  // Menos tempo por quadro gerando terreno = menos engasgo com dois olhos para desenhar.
  var baseUpdateChunks = updateChunks;
  updateChunks = function (x, z, dt, budget) { return baseUpdateChunks(x, z, dt, budget || (Q >= 3 ? 7 : 4)); };
  SETTINGS.quality = Q === 0 ? 'leve' : Q < 3 ? 'media' : 'alta';
  SETTINGS.renderChunks = [4, 4, 6, 8, 12][Q];
  var baseApplySettings = applySettings;
  function ratio() { return Math.min(window.devicePixelRatio || 1, Q < 2 ? 1.5 : 2.25); }
  applySettings = function () {
    baseApplySettings();
    renderer.setPixelRatio(ratio()); renderer.setSize(innerWidth, innerHeight);
  };
  applySettings();
  openSignEditor = function () { toast('Placas não têm teclado no VR.'); };

  /* ---------- menus e inventário: espelho dos elementos da página ---------- */
  var css = document.createElement('style');
  css.textContent = 'body.vr #hud,body.vr #touchUI,body.vr #heldView,body.vr #handView,body.vr #shieldView,' +
    'body.vr #vignette,body.vr #hurt,body.vr #underwater,body.vr #inlava,body.vr #itemTip,body.vr #cursorStack,' +
    'body.vr #debugF3{opacity:0!important;pointer-events:none!important}' +
    'body.vr .overlay{opacity:0!important;pointer-events:none!important;position:fixed!important;left:0!important;' +
    'top:0!important;right:auto!important;bottom:auto!important;width:640px!important;height:640px!important;overflow:auto!important;justify-content:safe center!important}' +
    'body.vr .overlay .panel{width:630px!important;max-width:630px!important;max-height:none!important;overflow:visible!important;' +
    'box-sizing:border-box!important;flex:none!important}' +
    'body.vr .overlay #catGrid,body.vr .overlay #recipeList{max-height:none!important;overflow:visible!important}' +
    'body.vr .overlay *{animation:none!important;transition:none!important}' +
    'body.vr .floatBlock,body.vr #btnExport,body.vr #btnImport,body.vr #btnExport2{display:none!important}';
  document.head.appendChild(css);
  document.body.classList.add('vr');

  function overlay() {
    for (var i = 0; i < SCREENS.length; i++) {
      var el = $(SCREENS[i]);
      if (el && !el.classList.contains('hidden')) return el;
    }
    return null;
  }
  function visible(el) { return el.getClientRects().length > 0 && el.offsetWidth > 0; }
  function items(root) {
    return Array.prototype.filter.call(root.querySelectorAll('button,.islot,.invItem'), visible);
  }
  var focus = 0, openId = '';
  function syncFocus(root, list) {
    if (root.id !== openId) {
      openId = root.id;
      var first = root.querySelector('#btnContinue,#btnResume,#btnRespawn') || root.querySelector('#btnPlay') ||
        root.querySelector('.islot.hot');
      focus = Math.max(0, list.indexOf(first));
      if (list[focus]) list[focus].scrollIntoView({ block: 'center' });
    }
    focus = Math.max(0, Math.min(list.length - 1, focus));
  }
  function center(el) { var r = el.getBoundingClientRect(); return [r.left + r.width / 2, r.top + r.height / 2]; }
  function move(dx, dy) {
    var root = overlay(); if (!root) return;
    var list = items(root); syncFocus(root, list);
    if (!list.length) return;
    var from = center(list[focus]), best = -1, score = 1e9;
    list.forEach(function (el, i) {
      if (i === focus) return;
      var c = center(el), x = c[0] - from[0], y = c[1] - from[1];
      var along = x * dx + y * dy, across = Math.abs(x * dy) + Math.abs(y * dx);
      if (along < 6) return;
      var s = along + across * 2.5;
      if (s < score) { score = s; best = i; }
    });
    if (best >= 0) { focus = best; list[best].scrollIntoView({ block: 'nearest' }); sPop(); }
  }
  function press(el, button) {
    if (!el || el.disabled) return;
    if (el.classList.contains('islot') && el.id !== 'craftResult') {
      var c = center(el), o = { bubbles: true, cancelable: true, button: button, clientX: c[0], clientY: c[1], pointerType: 'mouse' };
      el.dispatchEvent(new PointerEvent('pointerdown', o));
      dispatchEvent(new PointerEvent('pointerup', o));
    } else el.click();
  }
  function confirm(button) {
    var root = overlay(); if (!root) return;
    var list = items(root); syncFocus(root, list);
    press(list[focus], button || 0);
  }
  function backOut() {
    var root = overlay(); if (!root) return;
    if (G.state === 'inv') closeInv();
    else if (G.state === 'paused') startPlay();
    else if (root.id === 'newWorld') $('btnNewBack').click();
    else if (root.id === 'how') $('btnHowBack').click();
  }
  function nextTab(step) {
    if (G.state !== 'inv') return;
    var tabs = ['tabInv', 'tabCraft', 'tabFurnace', 'tabChest', 'tabEnchant'];
    var i = tabs.indexOf(tabs.filter(function (id) { return $(id).classList.contains('sel'); })[0]);
    $(tabs[(i + step + tabs.length) % tabs.length]).click();
    openId = ''; // volta o foco para a aba nova
  }

  /* ---------- desenho do painel (HUD e menus) ---------- */
  var SIZE = 640;
  var cv = document.createElement('canvas'); cv.width = cv.height = SIZE;
  var g = cv.getContext('2d');
  var uiTex = new THREE.CanvasTexture(cv); uiTex.minFilter = THREE.LinearFilter; uiTex.generateMipmaps = false;
  var uiScene = new THREE.Scene();
  var uiCam = new THREE.PerspectiveCamera(cfg.fov, 1, .05, 10);
  var plane = new THREE.Mesh(new THREE.PlaneGeometry(2, 2),
    new THREE.MeshBasicMaterial({ map: uiTex, transparent: true, depthTest: false, depthWrite: false, fog: false }));
  plane.position.z = -1.6; uiScene.add(plane);
  var images = {};
  function image(src) {
    if (!images[src]) { images[src] = new Image(); images[src].src = src; }
    return images[src];
  }
  function drawImg(src, x, y, w, h) {
    var im = image(src);
    if (im.complete && im.naturalWidth) { g.imageSmoothingEnabled = false; g.drawImage(im, x, y, w, h); }
  }
  function text(s, x, y, size, color, align, max) {
    g.font = '800 ' + size + 'px sans-serif'; g.textAlign = align || 'center'; g.textBaseline = 'middle';
    g.lineWidth = Math.max(3, size / 5); g.lineJoin = 'round'; g.strokeStyle = 'rgba(0,0,0,.8)';
    g.strokeText(s, x, y, max); g.fillStyle = color || '#fff'; g.fillText(s, x, y, max);
  }
  function rect(x, y, w, h, fill, line, width) {
    g.fillStyle = fill; g.fillRect(x, y, w, h);
    if (line) { g.strokeStyle = line; g.lineWidth = width || 2; g.strokeRect(x, y, w, h); }
  }
  function label(el) {
    if (!el) return '';
    var recipe = el.closest('.recipe');
    if (recipe) return recipe.querySelector('.info').textContent;
    var img = el.querySelector('img');
    return el.title || (el.classList.contains('islot') || el.classList.contains('invItem') ? (img ? img.alt : 'vazio') : el.textContent.trim());
  }
  function drawMenu(root) {
    var list = items(root); syncFocus(root, list);
    rect(0, 0, SIZE, SIZE, 'rgba(14,18,28,.86)', '#4a5570', 4);
    g.save(); g.beginPath(); g.rect(4, 4, SIZE - 8, SIZE - 70); g.clip();
    var head = root.querySelector('.ptitle,h1');
    if (head && visible(head)) { var hr = head.getBoundingClientRect(); text(head.innerText.replace(/\s+/g, ' ').trim(), SIZE / 2, Math.max(30, hr.top + hr.height / 2), 34, '#ffd27a', 'center', 600); }
    Array.prototype.forEach.call(root.querySelectorAll('.flabel,.settingsHead,#deathMsg,#chestHint,#enchantInfo'), function (el) {
      if (!visible(el)) return;
      var r = el.getBoundingClientRect(); text(el.textContent.trim(), r.left, r.top + r.height / 2, 14, '#aab6cc', 'left', r.width);
    });
    list.forEach(function (el, i) {
      var recipe = el.closest('.recipe'), box = (recipe || el).getBoundingClientRect(), sel = i === focus;
      if (box.bottom < 0 || box.top > SIZE) return;
      var x = box.left, y = box.top, w = box.width, h = box.height;
      var slot = el.classList.contains('islot') || el.classList.contains('invItem');
      rect(x, y, w, h, sel ? '#5a6fb8' : slot ? '#2b3040' : el.disabled ? '#2a2d36' : el.classList.contains('sel') ? '#3f7d46' : '#3a4256',
        sel ? '#ffd24a' : '#141824', sel ? 4 : 2);
      var img = (recipe || el).querySelector('img');
      if (recipe) {
        if (img) drawImg(img.src, x + 4, y + 4, h - 8, h - 8);
        text(recipe.querySelector('.info b').textContent, x + h + 4, y + h / 2, 15, el.disabled ? '#888' : '#fff', 'left', w - h - 12);
      } else if (slot) {
        var side = Math.min(w, h) - 8;
        if (img) drawImg(img.src, x + (w - side) / 2, y + 4, side, side);
        var n = el.querySelector('.cnt'), ghost = el.querySelector('.ghost');
        if (n) text(n.textContent, x + w - 4, y + h - 9, 14, '#fff', 'right');
        if (ghost) text(ghost.textContent, x + w / 2, y + h / 2, 18);
      } else text(el.textContent.trim(), x + w / 2, y + h / 2, 17, el.disabled ? '#888' : '#fff', 'center', w - 8);
    });
    if (G.cursor && list[focus]) {
      var c = center(list[focus]);
      drawImg(itemIcon(G.cursor.t), c[0] - 4, c[1] - 30, 34, 34);
      if (G.cursor.n > 1) text(G.cursor.n, c[0] + 30, c[1] - 2, 15);
    }
    g.restore();
    text(label(list[focus]), SIZE / 2, SIZE - 46, 19, '#ffd27a', 'center', 610);
    var help = G.state === 'inv' ? '✕ pegar/soltar  □ metade  L1/R1 abas  ○ fechar' : '✕ escolher   ○ voltar';
    text(pad() ? help : 'toque na tela para escolher', SIZE / 2, SIZE - 20, 15, '#aab6cc', 'center', 610);
  }
  function drawHud() {
    var t = $('toast');
    if (t.style.opacity === '1') text(t.textContent, SIZE / 2, 190, 17, '#fff', 'center', 470);
    if (cfg.fps) text(Math.round(G.fps) + ' FPS', SIZE / 2, 120, 16, '#8ce99a');
    g.strokeStyle = '#fff'; g.lineWidth = 2; g.beginPath();
    g.moveTo(SIZE / 2 - 9, SIZE / 2); g.lineTo(SIZE / 2 + 9, SIZE / 2); g.moveTo(SIZE / 2, SIZE / 2 - 9); g.lineTo(SIZE / 2, SIZE / 2 + 9); g.stroke();
    if (G.showMap) g.drawImage($('minimap'), 430, 135, 80, 80);
    text(clockLabel(), 135, 150, 14, '#fff', 'left', 190);
    text(Math.floor(player.pos.x) + ', ' + Math.floor(player.pos.y) + ', ' + Math.floor(player.pos.z), 135, 170, 14, '#c6cede', 'left');
    if (G.mode === 'survival') {
      for (var i = 0; i < 10; i++) {
        rect(146 + i * 15, 462, 12, 12, G.health >= i * 2 + 2 ? '#e8413a' : G.health === i * 2 + 1 ? '#a0524e' : '#2a2a2a', '#000');
        rect(346 + i * 15, 462, 12, 12, G.hunger >= i * 2 + 2 ? '#d99a42' : G.hunger === i * 2 + 1 ? '#8a7350' : '#2a2a2a', '#000');
      }
      if (G.air < 20) text('AR ' + Math.ceil(G.air), 470, 447, 14, '#8fd3ff');
      if (G.xpLevel > 0) text(G.xpLevel, SIZE / 2, 454, 17, '#9dff57');
    }
    for (var s = 0; s < 9; s++) {
      var x = 140 + s * 40, st = G.slots ? G.slots[s] : null;
      rect(x, 480, 38, 38, 'rgba(20,20,20,.65)', s === G.sel ? '#fff' : '#666', s === G.sel ? 3 : 1);
      if (st) { drawImg(itemIcon(st.t), x + 4, 484, 30, 30); if (st.n > 1) text(st.n, x + 37, 510, 12, '#fff', 'right'); }
    }
    var held = G.slots && G.slots[G.sel];
    if (held) {
      text(itemInfo(held.t).name, SIZE / 2, 536, 14, '#ddd', 'center', 300);
      var swing = typeof swingT === 'number' && swingT > 0 ? Math.sin(swingT * Math.PI) : 0;
      drawImg(itemIcon(held.t), 430 - swing * 50, 385 + swing * 30, 70, 70);
    }
    if ($('hurt').style.opacity === '1') rect(90, 90, 460, 460, 'rgba(255,0,0,.22)');
  }
  var lastDraw = 0;
  function updateUi(now) {
    var root = overlay();
    if (now - lastDraw < (root ? 66 : 90)) return;
    lastDraw = now;
    g.clearRect(0, 0, SIZE, SIZE);
    if (root) drawMenu(root); else { openId = ''; drawHud(); }
    uiTex.needsUpdate = true;
  }

  /* ---------- controle PS4 ---------- */
  var BTN = { CROSS: 0, CIRCLE: 1, SQUARE: 2, TRIANGLE: 3, L1: 4, R1: 5, L2: 6, R2: 7, SHARE: 8, OPTIONS: 9, L3: 10, R3: 11, UP: 12, DOWN: 13, LEFT: 14, RIGHT: 15 };
  var prev = [], moving = false, repeatT = 0;
  function pad() {
    var list = navigator.getGamepads ? navigator.getGamepads() : [];
    for (var i = 0; i < list.length; i++) if (list[i] && list[i].connected) return list[i];
    return null;
  }
  function axis(v) { return Math.abs(v || 0) < cfg.deadzone / 100 ? 0 : v; }
  function key(type, code) { dispatchEvent(new KeyboardEvent(type, { code: code })); }
  function releaseAll() {
    mouseL = mouseR = false; joyVec = { x: 0, y: 0 };
    ['Space', 'KeyC', 'KeyX', 'KeyR', 'ShiftLeft'].forEach(function (c) { keys[c] = false; });
  }
  function pollPad(dt) {
    var p = pad();
    if (!p) { if (prev.length) { prev = []; releaseAll(); } return; }
    var now = p.buttons.map(function (b) { return b.pressed || b.value > 0.4; });
    function down(i) { return now[i] && !prev[i]; }
    function up(i) { return !now[i] && prev[i]; }
    var l = cfg.swapSticks ? 2 : 0, r = 2 - l;
    var x = axis(p.axes[l]), y = axis(p.axes[l + 1]);
    var yes = cfg.confirm === 1 ? BTN.CIRCLE : BTN.CROSS, no = cfg.confirm === 1 ? BTN.CROSS : BTN.CIRCLE;

    if (now[BTN.SHARE]) { // calibração das lentes e modo da câmera
      if (down(BTN.LEFT)) cfg.lens = Math.max(54, cfg.lens - 1);
      if (down(BTN.RIGHT)) cfg.lens = Math.min(74, cfg.lens + 1);
      if (down(BTN.UP)) cfg.dist = Math.min(1.6, cfg.dist + 0.1);
      if (down(BTN.DOWN)) cfg.dist = Math.max(0, cfg.dist - 0.1);
      if (down(BTN.TRIANGLE)) { cfg.look = (cfg.look + 1) % 3; needRecenter = true; toast('Câmera: ' + ['giroscópio + controle', 'só giroscópio', 'só controle'][cfg.look]); }
    } else if (overlay()) {
      releaseAll();
      repeatT -= dt;
      var dx = now[BTN.LEFT] ? -1 : now[BTN.RIGHT] ? 1 : Math.abs(x) > 0.6 ? Math.sign(x) : 0;
      var dy = now[BTN.UP] ? -1 : now[BTN.DOWN] ? 1 : Math.abs(y) > 0.6 ? Math.sign(y) : 0;
      if (!dx && !dy) repeatT = 0;
      else if (repeatT <= 0) { move(dy ? 0 : dx, dy); repeatT = 0.22; }
      if (down(yes)) confirm(0);
      else if (down(BTN.SQUARE) && G.state === 'inv') confirm(2);
      else if (down(no)) backOut();
      else if (down(BTN.OPTIONS)) backOut();
      if (down(BTN.L1)) nextTab(-1);
      if (down(BTN.R1)) nextTab(1);
    } else if (G.state === 'playing') {
      if (x || y) { joyVec = { x: x, y: y }; moving = true; }
      else if (moving) { joyVec = { x: 0, y: 0 }; moving = false; }
      var rx = axis(p.axes[r]), ry = axis(p.axes[r + 1]), speed = 2.8 * cfg.sens * dt;
      if (useGyro()) {
        if (cfg.look === 0) { turn -= rx * speed; tilt = Math.max(-1.2, Math.min(1.2, tilt - (cfg.invertY ? -ry : ry) * speed * 0.6)); }
      } else {
        player.yaw -= rx * speed;
        player.pitch = Math.max(-1.55, Math.min(1.55, player.pitch - (cfg.invertY ? -ry : ry) * speed * 0.7));
      }
      if (down(BTN.R2)) { audio(); if (!tryAttackMob()) mouseL = true; }
      if (up(BTN.R2)) mouseL = false;
      if (down(BTN.L2)) { mouseR = true; placeCd = 0; }
      if (up(BTN.L2)) { mouseR = false; releaseBow(); }
      if (down(BTN.L1)) selectSlot((G.sel + 8) % 9);
      if (down(BTN.R1)) selectSlot((G.sel + 1) % 9);
      if (down(BTN.CROSS)) key('keydown', 'Space');
      if (up(BTN.CROSS)) key('keyup', 'Space');
      if (down(BTN.CIRCLE)) { key('keydown', 'KeyC'); key('keydown', 'KeyX'); }
      if (up(BTN.CIRCLE)) { key('keyup', 'KeyC'); key('keyup', 'KeyX'); }
      if (down(BTN.SQUARE)) openInv();
      if (down(BTN.TRIANGLE)) { if (G.mode === 'creative') toggleFly(); else keys.KeyR = true; }
      if (up(BTN.TRIANGLE)) keys.KeyR = false;
      if (down(BTN.L3)) keys.ShiftLeft = !keys.ShiftLeft;
      if (down(BTN.R3) || down(BTN.LEFT)) recenter();
      if (down(BTN.UP)) { G.showMap = !G.showMap; drawMinimap(); }
      if (down(BTN.DOWN)) key('keydown', 'KeyQ');
      if (down(BTN.OPTIONS)) pauseGame();
    }
    prev = now;
  }

  /* Sem controle: tocar na tela escolhe no menu; segurar quebra o bloco. */
  addEventListener('pointerdown', function (e) {
    if (!e.isTrusted) return;
    audio();
    if (overlay()) confirm(0); else if (G.state === 'playing' && !tryAttackMob()) mouseL = true;
  }, true);
  ['pointerup', 'pointercancel'].forEach(function (n) {
    addEventListener(n, function (e) { if (e.isTrusted) mouseL = false; }, true);
  });

  /* ---------- estéreo + distorção das lentes ---------- */
  var targets = null, scale = 1, frames = 0, since = 0;
  var lensScene = new THREE.Scene(), lensCam = new THREE.OrthographicCamera(-1, 1, 1, -1, 0, 1);
  var lensMat = new THREE.ShaderMaterial({
    uniforms: { map: { value: null }, view: { value: new THREE.Vector2() }, center: { value: new THREE.Vector2() }, k: { value: new THREE.Vector2() }, scale: { value: 1 } },
    vertexShader: 'varying vec2 vUv; void main(){ vUv = uv; gl_Position = vec4(position.xy, 0.0, 1.0); }',
    fragmentShader: 'uniform sampler2D map; uniform vec2 view; uniform vec2 center; uniform vec2 k; uniform float scale; varying vec2 vUv;' +
      'void main(){ vec2 p = (vUv * view - center) / ' + SCREEN_TO_LENS.toFixed(1) + '; float r2 = dot(p, p);' +
      ' vec2 t = 0.5 + p * (1.0 + k.x * r2 + k.y * r2 * r2) / ' + (2 * EYE_TAN).toFixed(3) + ';' +
      ' if (t.x < 0.0 || t.x > 1.0 || t.y < 0.0 || t.y > 1.0) { gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0); return; }' +
      ' gl_FragColor = texture2D(map, t * scale); }',
    depthTest: false, depthWrite: false
  });
  lensScene.add(new THREE.Mesh(new THREE.PlaneGeometry(2, 2), lensMat));
  var size = new THREE.Vector2(), basePos = new THREE.Vector3(), baseRot = new THREE.Euler(), right = new THREE.Vector3();
  var draw = renderer.render.bind(renderer);
  function dropTargets() { if (targets) { targets.forEach(function (t) { t.dispose(); }); targets = null; } }
  addEventListener('resize', dropTargets);
  function makeTargets() {
    renderer.getDrawingBufferSize(size);
    var s = Math.min(2048, renderer.capabilities.maxTextureSize, Math.round(size.y * [0.65, 0.75, 0.9, 1, 1.2][Q]));
    targets = [0, 1].map(function () { return new THREE.WebGLRenderTarget(s, s); });
    scale = 1;
  }
  // Resolução dinâmica: diminui quando a cena pesa e volta quando sobra folga.
  function autoResolution(now) {
    frames++;
    if (now - since < 700) return;
    var rate = frames * 1000 / (now - since); frames = 0; since = now;
    if (!cfg.dynRes) scale = 1;
    else if (rate < 42) scale = Math.max(0.55, scale - 0.1);
    else if (rate > 55) scale = Math.min(1, scale + 0.05);
  }
  var lastT = 0;
  function stereo() {
    var now = performance.now(), dt = Math.min(0.05, lastT ? (now - lastT) / 1000 : 0.016); lastT = now;
    pollPad(dt);
    if (!targets) makeTargets();
    autoResolution(now);
    updateUi(now);

    basePos.copy(camera.position); baseRot.copy(camera.rotation);
    var fov = camera.fov, aspect = camera.aspect, order = camera.rotation.order;
    var inGame = G.state === 'playing';
    // No menu o jogo gira a câmera sozinho; no VR quem manda é a cabeça.
    if (!inGame) camera.position.set(player.pos.x, player.pos.y + 1.62, player.pos.z);
    camera.rotation.order = 'YXZ';
    if (useGyro() && readHead()) {
      if (inGame) camera.rotation.z += headE.z;
      else camera.rotation.set(headE.x + tilt, headE.y + turn, headE.z);
    } else if (!inGame) camera.rotation.set(player.pitch, player.yaw, 0);
    camera.fov = 2 * Math.atan(EYE_TAN * (G.spyglass ? 0.3 : 1)) * 180 / Math.PI; camera.aspect = 1; camera.updateProjectionMatrix();

    var eyePos = camera.position.clone();
    right.set(1, 0, 0).applyQuaternion(camera.quaternion);
    var auto = renderer.autoClear;
    plane.scale.setScalar(cfg.hud / 100 * 1.3);
    for (var i = 0; i < 2; i++) {
      var shift = (i ? 0.5 : -0.5) * IPD, t = targets[i], s = Math.round(t.width * scale);
      t.viewport.set(0, 0, s, s); t.scissor.set(0, 0, s, s); t.scissorTest = true;
      camera.position.copy(eyePos).addScaledVector(right, shift);
      renderer.setRenderTarget(t);
      renderer.autoClear = true;
      draw(scene, camera);
      renderer.autoClear = false;
      renderer.clearDepth();
      uiCam.position.x = shift;
      draw(uiScene, uiCam);
      scene.autoUpdate = false; // o segundo olho reaproveita as posições já calculadas
    }
    scene.autoUpdate = true;
    renderer.autoClear = auto;
    camera.position.copy(basePos); camera.rotation.copy(baseRot); camera.rotation.order = order;
    camera.fov = fov; camera.aspect = aspect; camera.updateProjectionMatrix();

    renderer.setRenderTarget(null);
    renderer.getSize(size);
    var halfMm = size.x / 150 * 25.4 / 2, hMm = size.y / 150 * 25.4;
    renderer.setScissorTest(true);
    for (var e = 0; e < 2; e++) {
      renderer.setViewport(e * size.x / 2, 0, size.x / 2, size.y);
      renderer.setScissor(e * size.x / 2, 0, size.x / 2, size.y);
      lensMat.uniforms.map.value = targets[e].texture;
      lensMat.uniforms.scale.value = scale;
      lensMat.uniforms.view.value.set(halfMm, hMm);
      lensMat.uniforms.center.value.set(e ? cfg.lens / 2 : halfMm - cfg.lens / 2, hMm / 2 + cfg.offsetY);
      lensMat.uniforms.k.value.set(0.34 * cfg.dist, 0.55 * cfg.dist);
      draw(lensScene, lensCam);
    }
    renderer.setScissorTest(false);
    renderer.setViewport(0, 0, size.x, size.y);
  }
  renderer.render = function (s, c) { if (s === scene && c === camera) stereo(); else draw(s, c); };
  if (navigator.wakeLock) navigator.wakeLock.request('screen').catch(function () {});
  VR.debug = { move: move, confirm: confirm, overlay: overlay };
})();

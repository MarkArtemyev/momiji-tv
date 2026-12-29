(() => {
  'use strict';
  const $ = selector => document.querySelector(selector);
  const controls = $('#controls'), pad = $('#pad'), field = $('#text'), slider = $('#timeline');
  let token = '', queue = [], busy = false, timer = 0, statusTimer = 0, polling = false;
  let player = false, duration = 0, scrubbing = false, recognizer = null;
  const compact = matchMedia('(max-width: 760px)');
  function status(text, warning = false) {
    $('#status').textContent = text;
    $('#status').classList.toggle('warn', warning);
  }
  async function post(path, data) {
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), 5000);
    try {
      return await fetch(path, { method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(data), signal: controller.signal, cache: 'no-store', credentials: 'omit' });
    } finally { clearTimeout(timeout); }
  }
  function mode(value) {
    controls.dataset.mode = value;
    controls.querySelectorAll('[data-mode]').forEach(button => {
      button.setAttribute('aria-pressed', String(button.dataset.mode === value));
    });
    if (value === 'search') field.focus();
  }
  controls.querySelectorAll('[data-mode]').forEach(button => button.addEventListener('click', () => mode(button.dataset.mode)));
  mode('keys');
  function time(ms) {
    const sec = Math.floor(ms / 1000), min = Math.floor(sec / 60), hour = Math.floor(min / 60);
    return (hour ? hour + ':' + String(min % 60).padStart(2, '0') : min) + ':' + String(sec % 60).padStart(2, '0');
  }
  function update(state) {
    const native = state.screen === 'player';
    if (native !== player) {
      player = native;
      scrubbing = false;
      mode('keys');
      if (recognizer) recognizer.abort();
    }
    status(native ? 'Плеер на ТВ' : 'Браузер на ТВ');
    $('#progress').hidden = !native || !state.seekable;
    $('#tracks').hidden = !native;
    $('#episode').hidden = !native || !state.next;
    $('#player-tip').hidden = !native;
    $('#text-form').hidden = native;
    $('[data-mode=search]').hidden = native;
    $('#home').textContent = native ? 'К сайту' : 'Главная';
    $('#menu').textContent = native ? 'Видео' : 'Меню';
    $('#play').textContent = native ? (state.playing ? 'Пауза' : 'Пуск') : '▶ / Ⅱ';
    $('#play').disabled = native && !state.ready;
    for (const command of ['seek_back', 'seek_forward']) {
      $('[data-command=' + command + ']').disabled = native && (!state.ready || !state.seekable);
    }
    for (const command of ['audio', 'quality', 'subtitles', 'speed']) {
      $('[data-command=' + command + ']').disabled = native && (!state.ready || (command !== 'speed' && !state[command]));
    }
    if (native && state.seekable && !scrubbing) {
      duration = state.duration;
      slider.value = String(Math.round(1000 * state.position / duration));
      $('#elapsed').textContent = time(state.position);
      $('#duration').textContent = time(duration);
      slider.setAttribute('aria-valuetext', time(state.position) + ' из ' + time(duration));
    }
  }
  async function poll() {
    if (polling || !token || document.hidden) return;
    const session = token;
    polling = true;
    try {
      const r = await post('/status', { token: session });
      if (token !== session) return;
      if (r.status === 401) disconnect('Подключись заново');
      else if (r.status === 409) status('Открой Momiji на ТВ', true);
      else if (r.ok) {
        const state = await r.json();
        if (session === token) update(state);
      }
    } catch (_) { if (session === token) status('Нет связи с ТВ', true); }
    finally { polling = false; }
  }
  $('#pair').addEventListener('submit', async e => {
    e.preventDefault();
    const submit = $('#pair button');
    submit.disabled = true;
    $('#error').textContent = '';
    try {
      const r = await post('/pair', { code: $('#code').value });
      if (!r.ok) {
        $('#error').textContent = r.status === 429 ? 'Подожди 30 секунд и попробуй снова.' : 'Проверь код или запроси новый на телевизоре.';
        return;
      }
      token = (await r.json()).token;
      $('#code').value = '';
      $('#pairing').hidden = true;
      controls.hidden = false;
      $('main').classList.add('connected');
      update({ screen: 'browser' });
      if (!compact.matches) pad.focus({ preventScroll: true });
      timer = setInterval(flush, 45);
      statusTimer = setInterval(poll, 1500);
      poll();
    } catch (_) { $('#error').textContent = 'Не удалось подключиться. Проверь сеть и открой пульт на ТВ.'; }
    finally { submit.disabled = false; }
  });
  function enqueue(event) {
    if (!token) return;
    const last = queue[queue.length - 1];
    if (event.type === 'move' && last && last.type === 'move') queue[queue.length - 1] = event;
    else if (queue.length < 80) queue.push(event);
  }
  async function flush() {
    if (busy || !token || !queue.length) return;
    const session = token;
    busy = true;
    // Stay within the endpoint's 32 KiB byte budget even when pasting Unicode.
    const events = [];
    let size = 0;
    while (events.length < 20 && queue.length) {
      const bytes = new Blob([JSON.stringify(queue[0])]).size + 1;
      if (size + bytes > 32000) break;
      size += bytes;
      events.push(queue.shift());
    }
    try {
      const r = await post('/input', { token: session, events });
      if (token !== session) return;
      if (r.status === 401) disconnect('Подключись заново');
      else if (r.status === 409) status('Открой Momiji на ТВ', true);
      else if (!r.ok) status('Соединение занято', true);
      else if (events.some(e => e.type === 'command' || e.type === 'seek')) setTimeout(poll, 330);
    } catch (_) { if (token === session) status('Нет связи с ТВ', true); }
    finally { busy = false; }
  }
  slider.addEventListener('input', () => {
    scrubbing = true;
    const elapsed = time(duration * Number(slider.value) / 1000);
    $('#elapsed').textContent = elapsed;
    slider.setAttribute('aria-valuetext', elapsed + ' из ' + time(duration));
  });
  slider.addEventListener('change', () => {
    scrubbing = false;
    enqueue({ type: 'seek', fraction: Number(slider.value) / 1000 });
  });
  slider.addEventListener('pointercancel', () => { scrubbing = false; });
  function point(e) {
    const r = pad.getBoundingClientRect();
    return { x: Math.max(0, Math.min(1, (e.clientX - r.left) / r.width)), y: Math.max(0, Math.min(1, (e.clientY - r.top) / r.height)) };
  }
  let start = null, dragged = false;
  pad.addEventListener('pointerdown', e => {
    pad.focus({ preventScroll: true });
    start = { x: e.clientX, y: e.clientY };
    dragged = false;
    if (e.pointerType !== 'mouse') pad.setPointerCapture(e.pointerId);
  });
  pad.addEventListener('pointermove', e => {
    if (start && Math.hypot(e.clientX - start.x, e.clientY - start.y) > 7) dragged = true;
    enqueue({ type: 'move', ...point(e) });
  });
  pad.addEventListener('pointerup', () => { start = null; });
  pad.addEventListener('pointercancel', () => { dragged = true; start = null; });
  pad.addEventListener('click', e => {
    if (dragged) return;
    enqueue({ type: 'move', ...point(e) });
    enqueue({ type: 'click' });
  });
  pad.addEventListener('contextmenu', e => { e.preventDefault(); enqueue({ type: 'command', command: 'menu' }); });
  pad.addEventListener('wheel', e => { e.preventDefault(); enqueue({ type: 'scroll', x: e.deltaX / 100, y: e.deltaY / 100 }); }, { passive: false });
  pad.addEventListener('keydown', e => {
    if (e.ctrlKey || e.metaKey || e.altKey || e.isComposing) return;
    if (['ArrowLeft','ArrowRight','ArrowUp','ArrowDown','Enter','Escape','Backspace','Tab','Delete','Home','End'].includes(e.key)) {
      e.preventDefault(); enqueue({ type: 'key', key: e.key, shift: e.shiftKey });
    } else if (e.key.length === 1) { e.preventDefault(); enqueue({ type: 'text', text: e.key }); }
  });
  pad.addEventListener('paste', e => {
    const text = e.clipboardData.getData('text/plain');
    if (text) { e.preventDefault(); enqueue({ type: 'text', text: text.slice(0, 4096) }); }
  });
  controls.querySelectorAll('[data-command]').forEach(b => b.addEventListener('click', () => enqueue({ type: 'command', command: b.dataset.command })));
  controls.querySelectorAll('[data-key]').forEach(b => b.addEventListener('click', () => enqueue({ type: 'key', key: b.dataset.key })));
  controls.querySelectorAll('[data-scroll]').forEach(b => b.addEventListener('click', () => enqueue({ type: 'scroll', x: 0, y: Number(b.dataset.scroll) })));
  $('#text-form').addEventListener('submit', e => {
    e.preventDefault();
    if (!player && field.value) enqueue({ type: 'text', text: field.value.slice(0, 4096) });
  });
  $('#open-url').addEventListener('click', () => {
    const text = field.value.trim().slice(0, 4096);
    if (!player && text) enqueue({ type: 'open', text });
  });
  // A normal LAN HTTP page may not have microphone access. Never fall back to a
  // cloud recognizer or transmit a recording. The user reviews the transcript first.
  const Speech = window.SpeechRecognition || window.webkitSpeechRecognition;
  const voice = $('#voice'), note = $('#speech-note');
  if (window.isSecureContext && Speech && 'processLocally' in Speech.prototype) {
    voice.hidden = false;
    note.textContent = 'Диктовка на этом устройстве. Перед отправкой проверь текст.';
    voice.addEventListener('click', () => {
      if (recognizer) { recognizer.stop(); return; }
      try {
        const speech = new Speech();
        speech.processLocally = true;
        speech.lang = 'ru-RU';
        speech.onresult = event => {
          if (recognizer !== speech || !token || player) return;
          field.value = event.results[0][0].transcript.slice(0, 4096);
          note.textContent = 'Проверь запрос и нажми «Открыть / найти».';
        };
        speech.onerror = () => { note.textContent = 'Диктовка недоступна. Введи текст или используй микрофон клавиатуры.'; };
        speech.onend = () => { if (recognizer === speech) recognizer = null; voice.textContent = 'Диктовать'; };
        speech.start();
        recognizer = speech;
        voice.textContent = 'Остановить';
      } catch (_) { note.textContent = 'Введи запрос или используй микрофон клавиатуры.'; field.focus(); }
    });
  } else if (!compact.matches) note.hidden = true;
  function disconnect(message) {
    token = ''; queue = []; clearInterval(timer); clearInterval(statusTimer);
    if (recognizer) recognizer.abort();
    field.value = ''; $('#code').value = '';
    controls.hidden = true; $('#pairing').hidden = false;
    $('main').classList.remove('connected');
    status(message);
    mode('keys');
  }
  $('#disconnect').addEventListener('click', () => {
    const session = token;
    disconnect('Отключён');
    post('/disconnect', { token: session }).catch(() => {});
  });
  document.addEventListener('visibilitychange', () => {
    if (document.hidden) {
      queue = [];
      if (recognizer) recognizer.abort();
    } else poll();
  });
})();

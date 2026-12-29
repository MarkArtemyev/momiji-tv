(() => {
  const $ = (s) => document.querySelector(s);

  const DAYS = ['воскресенье', 'понедельник', 'вторник', 'среда', 'четверг', 'пятница', 'суббота'];
  const MONTHS = ['января', 'февраля', 'марта', 'апреля', 'мая', 'июня', 'июля', 'августа', 'сентября', 'октября', 'ноября', 'декабря'];
  const LEAF_COLORS = ['#e2513a', '#ff7a3d', '#ffb347', '#c73a3a', '#f08a3c', '#d94a2b', '#ffcf6b'];
  const DIRS = { ArrowLeft: 'left', ArrowRight: 'right', ArrowUp: 'up', ArrowDown: 'down' };

  let data = null;
  let current = null;
  let modal = null;
  let held = null;
  let editing = false;
  let signature = '';
  let pointerMode = false;

  const host = (u) => {
    try { return new URL(u).hostname.replace(/^www\./, ''); } catch (e) { return u; }
  };
  const hue = (s) => {
    let h = 0;
    for (const c of s) h = (h * 31 + c.charCodeAt(0)) % 360;
    return h;
  };
  const cmd = (name, params) => {
    location.href = 'momiji://' + name + (params ? '?' + new URLSearchParams(params) : '');
  };
  const afterLoad = (fn) => {
    if (document.readyState === 'complete') fn();
    else addEventListener('load', fn, { once: true });
  };

  function clock() {
    const d = new Date();
    const h = d.getHours();
    $('#time').textContent = String(h).padStart(2, '0') + ':' + String(d.getMinutes()).padStart(2, '0');
    $('#date').textContent = DAYS[d.getDay()] + ', ' + d.getDate() + ' ' + MONTHS[d.getMonth()];
    const [ru, jp] = h < 5 ? ['Доброй ночи', '秋の夜']
      : h < 12 ? ['Доброе утро', '秋の朝']
      : h < 18 ? ['Добрый день', '秋の昼']
      : ['Добрый вечер', '秋の夕暮れ'];
    $('#greet .ru').textContent = ru;
    $('#greet .jp').textContent = jp;
  }

  function leaves() {
    const box = $('#leaves');
    for (let i = 0; i < 14; i++) {
      const el = document.createElement('div');
      el.className = 'leaf';
      const size = 16 + Math.random() * 22;
      const fall = 10 + Math.random() * 10;
      el.style.left = (Math.random() * 100).toFixed(1) + '%';
      el.style.width = el.style.height = size.toFixed(0) + 'px';
      el.style.animationDuration = fall.toFixed(1) + 's';
      el.style.animationDelay = (-Math.random() * fall).toFixed(1) + 's';
      el.style.opacity = (0.7 + Math.random() * 0.3).toFixed(2);
      el.style.setProperty('--drift', (Math.random() * 160 - 80).toFixed(0) + 'px');
      el.innerHTML = '<svg viewBox="0 0 100 100"><use href="#leaf" fill="' + LEAF_COLORS[i % LEAF_COLORS.length] + '"/></svg>';
      el.firstChild.style.animationDuration = (3 + Math.random() * 4).toFixed(1) + 's';
      box.appendChild(el);
    }
  }

  const rnd = (min, max) => min + Math.random() * (max - min);
  const still = () => {
    const c = document.documentElement.classList;
    return document.hidden || c.contains('reduce-motion') || c.contains('page-hidden');
  };
  const once = (el) => el.addEventListener('animationend', (e) => { if (e.target === el) el.remove(); });

  function every(min, max, fn) {
    setTimeout(() => {
      if (!still()) fn();
      every(min, max, fn);
    }, rnd(min, max) * 1000);
  }

  function sparks() {
    const box = $('#sparks');
    for (let i = 0; i < 18; i++) {
      const el = document.createElement('div');
      el.className = 'spark';
      const size = rnd(5, 14);
      const time = rnd(9, 17);
      el.style.left = (i % 3 ? rnd(45, 98) : rnd(4, 60)).toFixed(1) + '%';
      el.style.top = rnd(48, 100).toFixed(1) + '%';
      el.style.width = el.style.height = size.toFixed(0) + 'px';
      el.style.animationDuration = time.toFixed(1) + 's';
      el.style.animationDelay = (-rnd(0, time)).toFixed(1) + 's';
      el.style.setProperty('--sway', rnd(-40, 40).toFixed(0) + 'px');
      el.innerHTML = '<i></i>';
      el.firstChild.style.animationDuration = rnd(1.2, 2.8).toFixed(1) + 's';
      box.appendChild(el);
    }
  }

  function gust() {
    const box = $('#leaves');
    const count = 5 + Math.floor(Math.random() * 4);
    for (let i = 0; i < count; i++) {
      const el = document.createElement('div');
      el.className = 'gust';
      el.style.left = rnd(70, 98).toFixed(1) + '%';
      el.style.top = rnd(0, 32).toFixed(1) + '%';
      el.style.width = el.style.height = rnd(14, 34).toFixed(0) + 'px';
      el.style.animationDuration = rnd(5, 8).toFixed(1) + 's';
      el.style.animationDelay = (i * 0.18 + rnd(0, 0.3)).toFixed(2) + 's';
      el.style.setProperty('--dx', rnd(-105, -55).toFixed(0) + 'vw');
      el.style.setProperty('--dy', rnd(30, 75).toFixed(0) + 'vh');
      el.innerHTML = '<svg viewBox="0 0 100 100"><use href="#leaf" fill="' + LEAF_COLORS[Math.floor(Math.random() * LEAF_COLORS.length)] + '"/></svg>';
      el.firstChild.style.animationDuration = rnd(1.1, 2.2).toFixed(1) + 's';
      once(el);
      box.appendChild(el);
    }
  }

  function birds() {
    const box = $('#birds');
    const count = 3 + Math.floor(Math.random() * 3);
    const top = rnd(10, 30);
    const time = rnd(24, 32);
    const rise = rnd(-12, 4);
    for (let i = 0; i < count; i++) {
      const el = document.createElement('div');
      el.className = 'bird';
      const scale = i ? rnd(0.65, 0.9) : 1;
      el.style.top = (top + (i ? rnd(-4, 5) : 0)).toFixed(1) + '%';
      el.style.width = (22 * scale).toFixed(0) + 'px';
      el.style.height = (10 * scale).toFixed(0) + 'px';
      el.style.animationDuration = time.toFixed(1) + 's';
      el.style.animationDelay = (i * rnd(0.5, 1.1)).toFixed(2) + 's';
      el.style.setProperty('--bob', rnd(-3, 3).toFixed(1) + 'vh');
      el.style.setProperty('--rise', (rise + rnd(-2, 2)).toFixed(1) + 'vh');
      el.innerHTML = '<svg viewBox="0 0 40 16"><path d="M0 9Q9 1 20 9Q31 1 40 9Q31 5 20 13Q9 5 0 9Z"/></svg>';
      el.firstChild.style.animationDuration = rnd(0.38, 0.55).toFixed(2) + 's';
      once(el);
      box.appendChild(el);
    }
  }

  function shortcut(t, recent) {
    const b = document.createElement('button');
    b.className = recent ? 'nav chip' : 'nav tile';
    b.dataset.key = (recent ? 'r:' : 't:') + t.url;
    const label = (t.title || '').trim() || host(t.url);
    // Keep the host names of favorites and recent pages on this device.
    if (!recent) {
      const ico = document.createElement('span');
      ico.className = 'ico';
      ico.setAttribute('aria-hidden', 'true');
      ico.style.setProperty('--h', hue(host(t.url)));
      ico.textContent = (Array.from(label)[0] || '?').toUpperCase();
      b.appendChild(ico);
    }
    const name = document.createElement('span');
    name.className = 'name';
    name.textContent = label;
    b.appendChild(name);
    b._go = () => {
      if (!editing) { location.href = t.url; return; }
      const where = recent ? 'из недавних' : 'с главной';
      ask('Убрать «' + label + '» ' + where + '?', 'Убрать',
        () => cmd(recent ? 'forget' : 'remove', { url: t.url }));
    };
    return b;
  }

  function setEditing(value) {
    editing = value;
    $('main').classList.toggle('editing', value);
    $('#edit').textContent = value ? 'Готово' : 'Изменить';
    $('#edit').setAttribute('aria-pressed', String(value));
    document.querySelectorAll('[data-key]').forEach(el => {
      if (value) el.setAttribute('aria-label', 'Убрать ' + el.querySelector('.name').textContent);
      else el.removeAttribute('aria-label');
    });
  }

  function render(d) {
    const nextSignature = JSON.stringify(d);
    if (signature === nextSignature) return;
    signature = nextSignature;
    // A refresh can switch the active profile. Never apply a pending removal to new data.
    if (modal === $('#confirm')) back();
    document.documentElement.classList.toggle('reduce-motion', !!d.reducedMotion);
    data = d;
    const keep = current && current.dataset.key;
    const row = keep && current.parentElement;
    const index = row ? [...row.children].indexOf(current) : -1;
    const grid = $('#tiles');
    grid.replaceChildren(...d.tiles.map(t => shortcut(t, false)));
    const available = d.historyAvailable !== false;
    const remember = d.rememberRecent !== false;
    const recent = available && remember ? d.recent || [] : [];
    $('#recent').replaceChildren(...recent.map(t => shortcut(t, true)));
    $('#recentWrap').hidden = recent.length === 0;
    $('#resume').hidden = !available || !remember || !d.resume;
    $('#resume span').textContent = $('#resume').hidden ? '' : d.resume.title || host(d.resume.url);
    $('#history').disabled = !available;
    $('#history').textContent = !available ? 'История · нет связи с Home' :
      remember ? 'История' : 'История выключена';
    $('#historyHelp').textContent = (remember
      ? 'Сохраняются недавние сайты и вкладки. При отключении старые записи будут скрыты.'
      : 'Новые сайты и вкладки не сохраняются. При включении старые записи снова появятся.') +
      ' Входы на сайты остаются общими для всех профилей.';
    $('#remember').textContent = remember ? 'Отключить' : 'Включить';
    $('#engine').textContent = 'Поиск: ' + (d.engine === 'yandex' ? 'Яндекс' : 'Google');
    $('#edit').hidden = !d.tiles.length && !recent.length;
    setEditing(editing && !$('#edit').hidden);

    if (modal && !available) {
      modal.hidden = true;
      modal = null;
    }
    let next = current;
    if (row) {
      next = [...row.children].find(el => el.dataset.key === keep) ||
        row.children[Math.min(index, row.children.length - 1)] || $('#edit');
    }
    focus(next && next.isConnected && !next.disabled && next.offsetParent ? next : $('#search'));
  }

  function focus(el) {
    if (!el) return;
    if (current) current.classList.remove('focus', 'press');
    current = el;
    if (pointerMode) return;
    el.classList.add('focus');
    el.focus({ preventScroll: true });
    el.scrollIntoView({ block: 'nearest', inline: 'nearest' });
  }

  function setInputMode(mode) {
    const pointer = mode === 'pointer';
    if (pointerMode === pointer) {
      if (!pointer && current && current.isConnected && document.activeElement !== current) focus(current);
      return;
    }
    pointerMode = pointer;
    held = null;
    document.documentElement.classList.toggle('pointer-input', pointer);
    document.querySelectorAll('.nav.focus,.nav.press').forEach(el => el.classList.remove('focus', 'press'));
    if (pointer) {
      if (document.activeElement && document.activeElement.matches('.nav')) document.activeElement.blur();
    } else {
      focus(current && current.isConnected ? current : (modal || $('main')).querySelector('.nav:not(:disabled):not([hidden])'));
    }
  }

  function move(dir) {
    const scope = modal || $('main');
    const list = [...scope.querySelectorAll('.nav:not(:disabled)')].filter((e) => e.offsetParent !== null);
    if (!current || !list.includes(current)) {
      focus(list[0]);
      return;
    }
    // A focus animation scales a button around its center. Compare unscaled edges so
    // the search bar never overlaps its neighbor in the D-pad model on wide TVs.
    const bounds = el => {
      const r = el.getBoundingClientRect();
      const x = (r.width - el.offsetWidth) / 2, y = (r.height - el.offsetHeight) / 2;
      return { left: r.left + x, right: r.right - x, top: r.top + y, bottom: r.bottom - y };
    };
    const a = bounds(current);
    let best = null;
    let score = Infinity;
    for (const el of list) {
      if (el === current) continue;
      const b = bounds(el);
      let gap;
      let cross;
      let off;
      if (dir === 'left' || dir === 'right') {
        gap = dir === 'left' ? a.left - b.right : b.left - a.right;
        cross = Math.max(0, b.top - a.bottom, a.top - b.bottom);
        off = Math.abs((b.top + b.bottom) / 2 - (a.top + a.bottom) / 2);
      } else {
        gap = dir === 'up' ? a.top - b.bottom : b.top - a.bottom;
        cross = Math.max(0, b.left - a.right, a.left - b.right);
        off = Math.abs((b.left + b.right) / 2 - (a.left + a.right) / 2);
      }
      if (gap < -4) continue;
      const s = gap + cross * 3 + off * 0.05;
      if (s < score) {
        score = s;
        best = el;
      }
    }
    if (best) focus(best);
  }

  function ask(message, action, accept) {
    const origin = current;
    const previous = modal;
    if (previous) previous.hidden = true;
    modal = $('#confirm');
    $('#confirmText').textContent = message;
    $('#yes').textContent = action;
    modal.hidden = false;
    $('#yes')._go = () => {
      $('#no')._go();
      accept();
    };
    $('#no')._go = () => {
      modal.hidden = true;
      modal = previous;
      if (previous) previous.hidden = false;
      focus(origin);
      $('#yes')._go = $('#no')._go = null;
    };
    focus($('#no'));
  }

  function back() {
    if (modal === $('#confirm')) $('#no')._go();
    else if (modal) $('#done')._go();
    else if (editing) { setEditing(false); focus($('#edit')); }
    else return false;
    return true;
  }

  addEventListener('keydown', (e) => {
    if (e.key === 'Escape' && back()) e.preventDefault();
    if (DIRS[e.key] || e.key === 'Enter' || e.key === ' ' || e.key === 'Tab') setInputMode('keys');
    if (e.key === 'Tab') {
      e.preventDefault();
      const list = [...(modal || $('main')).querySelectorAll('.nav:not(:disabled)')].filter(el => el.offsetParent !== null);
      if (list.length) {
        const index = list.indexOf(current), step = e.shiftKey ? -1 : 1;
        focus(list[(index + step + list.length) % list.length]);
      }
      return;
    }
    if (DIRS[e.key]) {
      e.preventDefault();
      if (!held) move(DIRS[e.key]);
      return;
    }
    if (e.key !== 'Enter' && e.key !== ' ') return;
    e.preventDefault();
    if (!held && !e.repeat && current) {
      held = { target: current, start: e.timeStamp };
      current.classList.add('press');
    }
  });

  addEventListener('keyup', (e) => {
    if (e.key !== 'Enter' && e.key !== ' ') return;
    e.preventDefault();
    const press = held;
    held = null;
    if (current) current.classList.remove('press');
    if (!press || press.target !== current) return;
    // Wait for key-up so the remote doesn't send its repeats to the native toolbar.
    if (e.timeStamp - press.start >= 550) {
      if (!modal) cmd('menu');
    } else if (current._go) current._go();
  });

  addEventListener('blur', () => {
    if (held) held.target.classList.remove('press');
    held = null;
  });
  $('#menu')._go = () => cmd('menu');
  $('#resume')._go = () => cmd('resume');
  $('#edit')._go = () => {
    setEditing(!editing);
    if (editing) focus($('[data-key]'));
  };
  $('#history')._go = () => {
    modal = $('#historyDialog');
    modal.hidden = false;
    focus($('#remember'));
  };
  $('#done')._go = () => {
    $('#historyDialog').hidden = true;
    modal = null;
    focus($('#history'));
  };
  $('#remember')._go = () => cmd('remember', { enabled: data.rememberRecent === false ? 1 : 0 });
  $('#clear')._go = () => ask('Удалить все недавние сайты и сохранённые вкладки? Входы на сайты сохранятся.',
    'Очистить', () => { $('#done')._go(); cmd('clear-recent'); });
  $('#search')._go = () => cmd('search');
  $('#voice')._go = () => cmd('voice');
  $('#engine')._go = () => cmd('engine');
  $('#agent')._go = () => cmd('agent');
  $('#remote')._go = () => cmd('remote');
  addEventListener('click', e => {
    const el = e.target.closest('.nav');
    if (el && !el.disabled && el._go && (!modal || modal.contains(el))) {
      setInputMode('pointer'); focus(el); el._go();
    }
  });
  addEventListener('pointermove', e => {
    // Chromium may refresh hover hit testing under a stationary mouse as the layout changes.
    if (e.movementX || e.movementY || e.buttons) setInputMode('pointer');
  }, { passive: true });
  addEventListener('pointerdown', () => setInputMode('pointer'), { passive: true });
  addEventListener('focusin', e => {
    if (!pointerMode && e.target.matches('.nav') && current !== e.target) focus(e.target);
  });

  window.momiji = {
    render,
    setInputMode,
    setActive(active) { document.documentElement.classList.toggle('page-hidden', !active); },
    back,
  };

  clock();
  setInterval(clock, 15000);
  leaves();
  sparks();
  focus($('#search'));
  setTimeout(() => { if (!still()) gust(); }, 3500);
  every(16, 32, gust);

  afterLoad(() => {
    const art = new Image();
    art.onload = () => {
      $('#art').style.backgroundImage = 'url(art.jpg)';
      $('#scene').classList.add('art');
      setTimeout(() => { if (!still()) birds(); }, 6000);
      every(45, 75, birds);
    };
    art.src = 'art.jpg';
  });

  if (location.protocol === 'file:' || location.hostname === 'localhost' || location.hostname === '127.0.0.1') {
    render({
      engine: 'google',
      tiles: [
        { title: 'YouTube', url: 'https://www.youtube.com/' },
        { title: 'VK Видео', url: 'https://vkvideo.ru/' },
        { title: 'Rutube', url: 'https://rutube.ru/' },
        { title: 'Twitch', url: 'https://www.twitch.tv/' },
        { title: 'Shikimori', url: 'https://shikimori.io/' },
        { title: 'Яндекс', url: 'https://ya.ru/' },
        { title: 'Google', url: 'https://www.google.com/' },
        { title: 'Википедия', url: 'https://ru.wikipedia.org/' },
        { title: 'Reddit', url: 'https://www.reddit.com/' },
        { title: 'Pinterest', url: 'https://www.pinterest.com/' },
        { title: 'Пикабу', url: 'https://pikabu.ru/' },
        { title: 'Дзен', url: 'https://dzen.ru/' },
      ],
      recent: [
        { title: 'Аниме осени 2026', url: 'https://shikimori.io/animes' },
        { title: 'Lo-fi радио', url: 'https://www.youtube.com/' },
      ],
    });
  }
})();

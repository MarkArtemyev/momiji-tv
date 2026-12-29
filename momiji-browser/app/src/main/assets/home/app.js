(() => {
  const $ = (s) => document.querySelector(s);

  const DAYS = ['воскресенье', 'понедельник', 'вторник', 'среда', 'четверг', 'пятница', 'суббота'];
  const MONTHS = ['января', 'февраля', 'марта', 'апреля', 'мая', 'июня', 'июля', 'августа', 'сентября', 'октября', 'ноября', 'декабря'];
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
  function clock() {
    const d = new Date();
    const h = d.getHours();
    $('#time').textContent = String(h).padStart(2, '0') + ':' + String(d.getMinutes()).padStart(2, '0');
    $('#weekday').textContent = DAYS[d.getDay()];
    $('#date').textContent = d.getDate() + ' ' + MONTHS[d.getMonth()];
    $('#greet').textContent = h < 5 ? 'Доброй ночи' : h < 12 ? 'Доброе утро'
      : h < 18 ? 'Добрый день' : 'Добрый вечер';
  }

  function shortcut(t, recent) {
    const b = document.createElement('button');
    b.className = recent ? 'nav chip' : 'nav tile';
    b.dataset.key = (recent ? 'r:' : 't:') + t.url;
    const label = (t.title || '').trim() || host(t.url);
    // Keep the host names of favorites and recent pages on this device.
    const ico = document.createElement('span');
    ico.className = 'ico';
    ico.setAttribute('aria-hidden', 'true');
    const key = host(t.url);
    const mark = window.momijiBrand(key);
    if (mark) ico.appendChild(mark);
    else {
      ico.classList.add('letter');
      ico.style.setProperty('--h', hue(key));
      ico.textContent = (Array.from(label)[0] || '?').toUpperCase();
    }
    b.appendChild(ico);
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
    $('#edit span').textContent = value ? 'Готово' : 'Изменить';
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
    window.winterScene.sync();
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
    $('main').classList.toggle('no-recent', !recent.length);
    $('#resume').hidden = !available || !remember || !d.resume;
    $('#resume span').textContent = $('#resume').hidden ? '' : d.resume.title || host(d.resume.url);
    $('#history').disabled = !available;
    $('#history span').textContent = !available ? 'История · нет связи с Home' :
      remember ? 'История' : 'История выключена';
    $('#historyHelp').textContent = (remember
      ? 'Сохраняются недавние сайты и вкладки. При отключении старые записи будут скрыты.'
      : 'Новые сайты и вкладки не сохраняются. При включении старые записи снова появятся.') +
      ' Входы на сайты остаются общими для всех профилей.';
    $('#remember').textContent = remember ? 'Отключить' : 'Включить';
    $('#engine span').textContent = 'Поиск: ' + (d.engine === 'yandex' ? 'Яндекс' : 'Google');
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

  // The landscape opens only on request. A wake-up gesture never opens a site.
  let landscape = false;
  let wakeKey = null;
  function showScene(value) {
    landscape = value;
    document.documentElement.classList.toggle('landscape', value);
    if (value) {
      $('main').setAttribute('aria-hidden', 'true');
      if (current) current.blur();
    } else {
      $('main').removeAttribute('aria-hidden');
      focus($('#landscape'));
    }
  }

  function back() {
    if (landscape) { showScene(false); return true; }
    if (modal === $('#confirm')) $('#no')._go();
    else if (modal) $('#done')._go();
    else if (editing) { setEditing(false); focus($('#edit')); }
    else return false;
    return true;
  }

  addEventListener('keydown', (e) => {
    if (landscape || (wakeKey === e.key && e.repeat)) {
      e.preventDefault();
      wakeKey = e.key;
      if (landscape) showScene(false);
      return;
    }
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
    if (e.key === wakeKey) { e.preventDefault(); wakeKey = null; return; }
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
    wakeKey = null;
    if (held) held.target.classList.remove('press');
    held = null;
  });
  $('#landscape')._go = () => showScene(true);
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
    if (landscape) { e.preventDefault(); showScene(false); return; }
    const el = e.target.closest('.nav');
    if (el && !el.disabled && el._go && (!modal || modal.contains(el))) {
      setInputMode('pointer'); focus(el); el._go();
    }
  });
  addEventListener('pointermove', e => {
    // Chromium may refresh hover hit testing under a stationary mouse as the layout changes.
    if (!landscape && (e.movementX || e.movementY || e.buttons)) setInputMode('pointer');
  }, { passive: true });
  addEventListener('pointerdown', () => setInputMode('pointer'), { passive: true });
  addEventListener('focusin', e => {
    if (!pointerMode && e.target.matches('.nav') && current !== e.target) focus(e.target);
  });

  window.momiji = {
    render,
    setInputMode,
    setActive(active) {
      document.documentElement.classList.toggle('page-hidden', !active);
      window.winterScene.sync();
    },
    back,
  };

  clock();
  setInterval(clock, 15000);
  focus($('#search'));
  // File previews use only the shipped favorites. Browsing history is supplied by Android.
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
      recent: [],
    });
  }
})();

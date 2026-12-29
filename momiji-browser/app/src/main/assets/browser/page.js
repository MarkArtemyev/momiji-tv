(() => {
  'use strict';
  if (!/^https?:$/.test(location.protocol) || location.hostname === 'appassets.androidplatform.net' || window.__momijiPage) return;
  const selector = 'a[href],button,input:not([type="hidden"]),textarea,select,[role="button"],[role="link"],[tabindex="0"],video,iframe';
  const id = Math.random().toString(36).slice(2);
  let enabled = false, pointerMode = false, selected = null, candidates = [], dirty = true, scanned = 0, lastMove = 0;
  let geometry = [], geometryAt = 0, geometryRow = null, layoutDirty = true, toolbarSelection = null;
  let mediaNodes = [], audioNodes = [], frameNodes = [], mediaDirty = true;
  const observed = new WeakSet(), encrypted = new WeakSet(), observations = new WeakMap();
  const mediaRoots = new Set([document]), walkers = new WeakMap();
  let chosen = null, lastSample = 0;
  const frames = new Map();
  const editable = e => e && (e.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(e.tagName));
  const visible = e => {
    const r = e.getBoundingClientRect();
    return r.width > 3 && r.height > 3 && r.bottom > 0 && r.right > 0 && r.top < innerHeight && r.left < innerWidth &&
      !e.disabled && e.getAttribute('aria-hidden') !== 'true' && getComputedStyle(e).visibility !== 'hidden';
  };
  function style() {
    if (document.getElementById('momiji-focus-style') || !document.documentElement) return;
    const s = document.createElement('style'); s.id = 'momiji-focus-style';
    s.textContent = '[data-momiji-focus]{outline:3px solid #bbe5ff!important;outline-offset:3px!important;box-shadow:0 0 0 7px #071327de!important}' +
      'html[data-momiji-input="pointer"] :focus-visible:not(input):not(textarea):not(select):not([contenteditable]){outline:none!important}';
    document.documentElement.appendChild(s);
  }
  function setPointer(pointer) {
    if (pointerMode !== pointer) lastMove = 0;
    pointerMode = pointer;
    if (document.documentElement) document.documentElement.dataset.momijiInput = pointer ? 'pointer' : 'keys';
    if (pointer && selected) { selected.removeAttribute('data-momiji-focus'); selected = null; }
  }
  function choose(e) {
    if (selected && selected !== e) selected.removeAttribute('data-momiji-focus');
    selected = e; style(); e.setAttribute('data-momiji-focus', '');
    e.focus({ preventScroll: true });
    e.scrollIntoView({ block: 'nearest', inline: 'nearest', behavior: 'instant' });
  }
  function horizontalRow(element) {
    for (let row = element && element.parentElement; row && row !== document.body && row !== document.documentElement; row = row.parentElement) {
      if (row.clientWidth && row.scrollWidth > row.clientWidth + 1 &&
          /^(auto|scroll|hidden)$/.test(getComputedStyle(row).overflowX)) return row;
    }
    return null;
  }
  function move(dir) {
    const now = performance.now();
    if (now - lastMove < 85) return true;
    lastMove = now;
    // Cache the candidate list; measure rectangles only when a key is pressed.
    if ((dirty && now - scanned > 250) || !candidates.length || now - scanned > 2000) {
      candidates = Array.from(document.querySelectorAll(selector)).slice(0, 2500);
      dirty = false; scanned = now;
      layoutDirty = true;
    }
    const active = document.activeElement;
    if (editable(active)) return false;
    const horizontal = dir === 'left' || dir === 'right';
    // A full-width carousel's next card can start just beyond the screen. Include it only
    // while navigating this row, so up/down can't jump to a distant off-screen item.
    const row = horizontal ? horizontalRow(active === document.body ? selected : active) : null;
    if (layoutDirty || row !== geometryRow || now - geometryAt > 250) {
      geometry = [];
      for (const e of candidates) {
        const r = e.getBoundingClientRect();
        if (r.width > 3 && r.height > 3 && r.bottom > 0 && r.top < innerHeight &&
          ((r.right > 0 && r.left < innerWidth) || (row && row.contains(e) && r.right > -innerWidth && r.left < 2 * innerWidth)) &&
          !e.disabled && e.getAttribute('aria-hidden') !== 'true' && getComputedStyle(e).visibility !== 'hidden') geometry.push({ e, r });
      }
      layoutDirty = false; geometryAt = now; geometryRow = row;
    }
    const list = geometry.map(item => item.e);
    const current = list.includes(active) ? active : list.includes(selected) ? selected : null;
    if (!current) { if (list[0]) choose(list[0]); return !!list.length; }
    const a = geometry.find(item => item.e === current).r, ax = (a.left + a.right) / 2, ay = (a.top + a.bottom) / 2;
    let best = null, score = Infinity, inRow = false;
    for (const { e, r: b } of geometry) {
      if (e === current || current.contains(e) || e.contains(current)) continue;
      const dx = (b.left + b.right) / 2 - ax, dy = (b.top + b.bottom) / 2 - ay;
      const main = dir === 'left' ? -dx : dir === 'right' ? dx : dir === 'up' ? -dy : dy;
      if (main <= 2) continue;
      const cross = horizontal ? Math.max(0, b.top - a.bottom, a.top - b.bottom) : Math.max(0, b.left - a.right, a.left - b.right);
      const off = horizontal ? Math.abs(dy) : Math.abs(dx);
      const s = main + cross * 4 + off * .12;
      const sameRow = !!row && !cross && row.contains(e);
      if ((sameRow && !inRow) || (sameRow === inRow && s < score)) {
        best = e; score = s; inRow = sameRow;
      }
    }
    if (best) choose(best);
    else if (row) row.scrollBy({ left: row.clientWidth * (dir === 'left' ? -.7 : .7), behavior: 'instant' });
    else window.scrollBy({ left: dir === 'left' ? -innerWidth * .7 : dir === 'right' ? innerWidth * .7 : 0,
      top: dir === 'up' ? -innerHeight * .65 : dir === 'down' ? innerHeight * .65 : 0, behavior: 'instant' });
    return true;
  }
  function watchRoot(root) {
    if (observed.has(root)) return;
    observed.add(root);
    root.addEventListener('encrypted', e => encrypted.add(e.target), true);
    root.addEventListener('emptied', e => encrypted.delete(e.target), true);
  }
  function discoverHost(node) {
    if (node.shadowRoot && mediaRoots.size < 128) mediaRoots.add(node.shadowRoot);
  }
  // Attaching an open root to an existing host does not trigger a document mutation.
  // Discover roots on the normal poll and on user actions, without patching attachShadow.
  function refreshMedia(force = false) {
    if (!mediaDirty && !force) return;
    mediaNodes = []; audioNodes = []; frameNodes = [];
    // Scan ordinary players with a native selector. Spend a bounded number of JS
    // visits on potential shadow hosts, continuing from the last poll in long feeds.
    let budget = 2400;
    for (const root of mediaRoots) {
      if (root.host && !root.host.isConnected) { mediaRoots.delete(root); continue; }
      watchRoot(root);
      for (const node of root.querySelectorAll('video,audio,iframe')) {
        if (node.tagName === 'VIDEO') mediaNodes.push(node);
        else if (node.tagName === 'AUDIO') audioNodes.push(node);
        else if (node.tagName === 'IFRAME') frameNodes.push(node);
      }
      if (root.elementsFromPoint) {
        const center = root.elementsFromPoint(innerWidth / 2, innerHeight / 2);
        for (const el of center) discoverHost(el);
      }
      let walker = walkers.get(root);
      if (!walker || !walker.currentNode.isConnected) {
        walker = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT);
        walkers.set(root, walker);
      }
      for (let i = 0; i < 1400 && budget > 0; i++, budget--) {
        const el = walker.nextNode();
        if (!el) { walkers.delete(root); break; }
        discoverHost(el);
      }
    }
    mediaDirty = false;
    if (chosen && !chosen.node.isConnected) chosen = null;
  }
  function selectVideo(v) {
    chosen = { node: v, source: selectedSource(v).url, at: performance.now() };
  }
  function recentlySelected(v, source) {
    if (!chosen || chosen.node !== v || performance.now() - chosen.at > 12000) return false;
    // A real play button can assign the URL after the click. Bind only once.
    if (!chosen.source && performance.now() - chosen.at < 3000) chosen.source = source;
    if (chosen.source === source) return true;
    chosen = null;
    return false;
  }
  function localMedia(action, v) {
    if (action === 'pause_all') {
      refreshMedia(true);
      for (const node of mediaNodes.concat(audioNodes)) { try { node.pause(); } catch (_) {} }
      broadcast({ type: 'pause_all' });
      return true;
    }
    if (!v) { const first = localReport().items[0]; v = first && first.node; }
    if (!v) return false;
    try {
      if (action === 'play_pause') { if (v.paused) v.play().catch(() => {}); else v.pause(); }
      else if (action === 'play') v.play().catch(() => {});
      else if (action === 'pause') v.pause();
      else if (action === 'seek_back' || action === 'seek_forward') {
        if (!v.seekable.length) return false;
        const start = v.seekable.start(0), end = v.seekable.end(v.seekable.length - 1);
        v.currentTime = Math.max(start, Math.min(end, v.currentTime + (action === 'seek_forward' ? 10 : -10)));
      } else return false;
      selectVideo(v);
      return true;
    } catch (_) { return false; }
  }
  function validSource(s) {
    if (typeof s !== 'string' || s.length > 8192 || !/^https?:\/\//i.test(s)) return false;
    try { const url = new URL(s); return !url.username && !url.password; } catch (_) { return false; }
  }
  function timestamp(value, source) {
    if (!value || !Number.isFinite(value.position) || !Number.isFinite(value.duration) ||
        value.position < 0 || value.duration <= 0 || value.duration >= 604800) return null;
    return { position: value.position, duration: value.duration, source: validSource(source) ? source : '' };
  }
  function manifestType(value) {
    if (typeof value !== 'string') return '';
    switch (value.split(';', 1)[0].trim().toLowerCase()) {
      case 'application/dash+xml': return 'application/dash+xml';
      case 'application/vnd.apple.mpegurl': case 'application/x-mpegurl':
      case 'audio/mpegurl': case 'audio/x-mpegurl': return 'application/x-mpegURL';
      default: return '';
    }
  }
  // Only the selected source can supply a type. Do not apply the first alternative's
  // HLS declaration to a progressive file the browser actually chose.
  function selectedSource(v) {
    const nodes = v.querySelectorAll('source[src]');
    const url = v.currentSrc || v.src || (nodes.length === 1 ? nodes[0].src : '');
    for (const node of nodes) if (node.src === url) return { url, mime: node.type };
    return { url, mime: v.getAttribute('type') || '' };
  }
  const preview = /(?:^|[\s\/._-])(?:ads?|advert(?:s|ising|isement)?|pre-?roll|mid-?roll|post-?roll|preview[s]?|teaser[s]?|trailer[s]?|thumb(?:nail)?s?|sprites?|promo|video-background|background-video)(?=$|[\s\/._-])/i;
  function previewURL(url) {
    if (!validSource(url)) return false;
    const u = new URL(url);
    return preview.test(u.hostname + u.pathname) || /[?&](?:type|kind|mode)=(?:ad|preview|teaser|trailer|thumbnail)(&|$)/i.test(u.search);
  }
  function parentOf(node) { return node.parentElement || node.getRootNode().host; }
  function markedPreview(node) {
    for (let i = 0; node && node !== document.body && i < 4; i++, node = parentOf(node)) {
      if (preview.test(node.id + ' ' + node.getAttribute('class'))) return true;
    }
    return false;
  }
  // Compare the visible piece of a player, not the size of a cropped carousel slide
  // or the total pixel count claimed by a small embedded frame.
  function visibleArea(node) {
    if (!node.isConnected || !visible(node)) return 0;
    const r = node.getBoundingClientRect();
    let left = Math.max(r.left, 0), right = Math.min(r.right, innerWidth);
    let topEdge = Math.max(r.top, 0), bottom = Math.min(r.bottom, innerHeight);
    for (let el = node; el; el = parentOf(el)) {
      const css = getComputedStyle(el);
      if (css.opacity === '0' || css.display === 'none' || el.getAttribute('aria-hidden') === 'true') return 0;
      if (el === node || (css.overflowX === 'visible' && css.overflowY === 'visible')) continue;
      const box = el.getBoundingClientRect();
      if (css.overflowX !== 'visible') { left = Math.max(left, box.left); right = Math.min(right, box.right); }
      if (css.overflowY !== 'visible') { topEdge = Math.max(topEdge, box.top); bottom = Math.min(bottom, box.bottom); }
    }
    if (right - left < 4 || bottom - topEdge < 4) return 0;
    return (right - left) * (bottom - topEdge) / (innerWidth * innerHeight);
  }
  function rank(item) {
    const long = item.duration >= 300;
    const explicit = item.userSelected || item.fullscreen;
    const background = !explicit && ((!long && item.area < .012) ||
      (item.loop && item.muted && (item.autoplay || item.area < .05)));
    const suppressed = item.preview || background;
    item.eligible = !item.protected && !suppressed && !item.unsupported;
    item.confident = item.eligible && !item.ended && item.area >= .12 &&
      ((item.playing && long && !item.loop) || (explicit && (!item.duration || item.duration >= 90)));
    item.score = Math.max(1, Math.round(100 * Math.sqrt(item.area) +
      (item.playing ? 24 : 0) + (long ? 30 : item.duration >= 90 ? 9 : 0) +
      (item.userSelected ? 42 : 0) + (item.fullscreen ? 60 : 0) -
      (item.muted ? 3 : 0) - (item.loop && !long ? 12 : 0) -
      (item.ended ? 35 : 0) - (suppressed ? 65 : 0) - (item.area < .012 ? 40 : 0)));
    return item;
  }
  function localReport() {
    refreshMedia(true);
    const items = [], excluded = new Set();
    let playing = false, hasProtected = false;
    for (const v of mediaNodes) {
      const area = visibleArea(v);
      const secure = !!v.mediaKeys || encrypted.has(v);
      if (secure) hasProtected = true;
      const input = selectedSource(v);
      const source = !secure && validSource(input.url) ? input.url : '';
      const type = manifestType(input.mime);
      const audio = !type && (/^audio\//i.test(input.mime) || /\.(?:mp3|ogg|m4a|flac|wav|aac)(?:[?#]|$)/i.test(source));
      const preview = audio || previewURL(source) || markedPreview(v);
      if (source && preview) excluded.add(source);
      if (!area || (!input.url && !v.srcObject && !v.readyState && !secure)) continue;
      // Do not offer an older episode's manifest after a blob URL changes in place.
      const previous = observations.get(v);
      if (!secure && input.url.startsWith('blob:')) {
        if (!previous || previous.url !== input.url) observations.set(v, { url: input.url, after: lastSample });
      } else observations.delete(v);
      const root = v.getRootNode(), full = root.fullscreenElement || document.fullscreenElement;
      const item = rank({
        source, type, area, preview, protected: secure, unsupported: !!v.srcObject,
        position: Number.isFinite(v.currentTime) && v.currentTime >= 0 ? v.currentTime : 0,
        duration: Number.isFinite(v.duration) && v.duration > 0 ? v.duration : 0,
        playing: !v.paused && !v.ended && v.readyState >= 2,
        ended: v.ended, muted: v.muted || v.volume === 0, loop: v.loop, autoplay: v.autoplay,
        fullscreen: !!(full && full !== document.body && full !== document.documentElement && full.contains(v)),
        userSelected: recentlySelected(v, input.url)
      });
      playing = playing || item.playing;
      if (!item.eligible && source) excluded.add(source);
      items.push({ item, node: v });
    }
    lastSample = performance.now();
    items.sort((a, b) => b.item.score - a.item.score);
    return { items, playing, excluded, hasProtected };
  }
  // Resource Timing is passive. Ignore unsupported engines, unrelated pages, failed
  // requests and entries without an exact manifest MIME. Never probe a URL here.
  function manifestHints(item, report) {
    if (!item || !item.eligible) return [];
    const hints = new Map();
    if (item.source && item.type) hints.set(item.source, item.type);
    const blob = observations.get(report.items[0].node);
    if (!item.type && performance.getEntriesByType && !report.hasProtected &&
        (item.source || (blob && report.items.filter(row => row.item.eligible).length === 1))) {
      const entries = performance.getEntriesByType('resource');
      for (let i = entries.length - 1; i >= Math.max(0, entries.length - 256) && hints.size < 8; i--) {
        const entry = entries[i], type = manifestType(entry.contentType);
        if (!type || (entry.responseStatus && (entry.responseStatus < 200 || entry.responseStatus >= 300))) continue;
        if ((item.source && entry.name !== item.source) || !validSource(entry.name) || previewURL(entry.name)) continue;
        if (!item.source && (entry.startTime < blob.after || performance.now() - entry.startTime > 60000)) continue;
        hints.set(entry.name, type);
        if (item.source) { item.type = type; break; }
      }
    }
    return Array.from(hints, ([url, type]) => ({ url, type }));
  }
  function broadcast(data) {
    refreshMedia();
    frameNodes.forEach(f => {
      if (!visible(f)) return;
      const message = { __momiji: true, ...data };
      // The top frame measures the outer iframe itself. Carry through the relative
      // area of deeper embeds, which may be cross-origin and invisible to the top.
      if (data.type === 'poll' && window !== top) {
        message.scale = visibleArea(f) * (Number.isFinite(data.scale) ? data.scale : 1);
      }
      try { f.contentWindow.postMessage(message, '*'); } catch (_) {}
    });
  }
  // A detached frame can still have a cached report. Keep nested players only while their
  // outer frame belongs to this document. Cross-origin WindowProxy exposes parent and closed.
  function outerFrame(source) {
    try {
      for (let i = 0; source && i < 16 && !source.closed; i++) {
        if (source.parent === window) return source;
        if (source === source.parent) break;
        source = source.parent;
      }
    } catch (_) {}
    return null;
  }
  function appendFrames(report) {
    const now = Date.now();
    for (const [key, f] of frames) {
      const outer = outerFrame(f.source);
      const el = outer && frameNodes.find(frame => frame.isConnected && frame.contentWindow === outer);
      if (!el || now - f.at > 4500) { frames.delete(key); continue; }
      const area = visibleArea(el);
      if (!area) continue;
      const preview = markedPreview(el) || previewURL(el.src);
      report.playing = report.playing || f.playing;
      for (const url of f.excluded) report.excluded.add(url);
      for (const child of f.items) {
        const item = rank({ ...child, area: child.area * area, preview: child.preview || preview });
        if (!item.eligible && item.source) report.excluded.add(item.source);
        report.items.push({ item, frame: f });
      }
    }
    report.items.sort((a, b) => b.item.score - a.item.score);
    return report;
  }
  addEventListener('load', e => {
    if (e.target.tagName !== 'IFRAME') return;
    for (const [key, f] of frames) if (outerFrame(f.source) === e.target.contentWindow) frames.delete(key);
  }, true);
  function publicItem(item) {
    return item.eligible ? item : { ...item, source: '', type: '' };
  }
  function summarize(report) {
    const first = report.items[0];
    const primary = first ? publicItem(first.item) : null;
    if (primary && !primary.userSelected && !primary.fullscreen && report.items.slice(1).some(({ item }) =>
      item.eligible && item.playing && item.area >= primary.area * .72 && item.score >= primary.score - 12)) {
      primary.confident = false;
    }
    const playback = primary && primary.eligible ? timestamp(primary, primary.source) : null;
    const sources = new Set(), positions = [];
    for (const { item } of report.items) {
      if (!item.eligible || !item.source || sources.has(item.source)) continue;
      report.excluded.delete(item.source);
      if (sources.size === 12) continue;
      sources.add(item.source);
      const point = timestamp(item, item.source);
      if (point) positions.push(point);
    }
    const hints = first && first.frame ? first.frame.hints : manifestHints(primary, report);
    return { id, playing: report.playing, sources: Array.from(sources), positions, playback,
      primary, score: primary ? primary.score : 0,
      hints: primary && primary.eligible ? hints.filter(h => !report.excluded.has(h.url)) : [],
      excluded: Array.from(report.excluded).slice(0, 32) };
  }
  // Read a bounded subset of the current document. No catalog, API key or external search.
  const unwanted = /(?:^|[\s:|—–.,!?\-()[\]])(?:трейлер|тизер|анонс|реклама|обзор|реакция|рецензия|короткий ролик|trailer|teaser|review|reaction|recap|promo|highlights|behind the scenes|official music video)(?=$|[\s:|—–.,!?\-()[\]])/iu;
  const clean = (s, limit = 160) => typeof s === 'string' ? s.slice(0, limit * 2).replace(/[\u0000-\u001f\u007f\u202a-\u202e\u2066-\u2069]/g, ' ').replace(/\s+/g, ' ').trim().slice(0, limit) : '';
  const meta = key => clean(document.querySelector('meta[property="' + key + '"],meta[name="' + key + '"]')?.content, 1024);
  function number(value, max) {
    const n = Number(value);
    return Number.isInteger(n) && n >= 1 && n <= max ? n : 0;
  }
  function filmNode() {
    let budget = 140000, count = 0;
    const scripts = document.querySelectorAll('script[type="application/ld+json"]');
    for (let i = 0; i < Math.min(8, scripts.length); i++) {
      const raw = scripts[i].textContent;
      if (!raw || raw.length > budget) continue;
      budget -= raw.length;
      try {
        const doc = JSON.parse(raw);
        const nodes = Array.isArray(doc) ? doc : [doc, ...(Array.isArray(doc?.['@graph']) ? doc['@graph'].slice(0, 32) : [])];
        for (const entry of nodes) {
          if (++count > 48) return {};
          const obj = entry?.mainEntity?.['@type'] ? entry.mainEntity : entry;
          const types = [].concat(obj?.['@type'] || []);
          if (types.some(t => /^(Movie|TVEpisode|Episode|TVSeries)$/i.test(t))) return obj;
        }
      } catch (_) {}
    }
    return {};
  }
  function episodeNumbers(title) {
    const pair = title.match(/\bS(\d{1,3})[ ._-]*E(\d{1,5})\b/i) || title.match(/\b(\d{1,3})x(\d{1,5})\b/i);
    const season = pair?.[1] || title.match(/(\d{1,3})\s*сезон[\s,.:–—-]+\d+\s*серия/i)?.[1] ||
      title.match(/(?:сезон|season)\s*[:№#]?\s*(\d{1,3})/i)?.[1] || title.match(/(\d{1,3})\s*сезон/i)?.[1];
    const episode = pair?.[2] || title.match(/(?:серия|эпизод|episode)\s*[:№#]?\s*(\d{1,5})/i)?.[1] || title.match(/(\d{1,5})\s*серия/i)?.[1];
    return { season: number(season, 999), episode: number(episode, 99999) };
  }
  function nextEpisode(series, season, episode) {
    if (!series || !episode) return '';
    const anchors = document.querySelectorAll('a[rel~="next"][href],a[data-next-episode][href],a.next-episode[href],a[aria-label][href],a[title][href],a[href]');
    for (let i = 0; i < Math.min(300, anchors.length); i++) {
      const a = anchors[i];
      const label = clean([a.title, a.getAttribute('aria-label'), a.textContent].join(' '));
      if (!/следующ(?:ая|ую)\s+(?:сери[юя]|эпизод)|следующий эпизод|next episode/i.test(label) &&
          !a.matches('[data-next-episode],.next-episode')) continue;
      try {
        const u = new URL(a.href);
        if (u.origin !== location.origin || u.username || u.password || u.href.length > 4096 ||
            u.href.split('#')[0] === location.href.split('#')[0]) continue;
        const ids = episodeNumbers(label);
        const ep = number(u.searchParams.get('episode') || u.searchParams.get('ep'), 99999) || ids.episode;
        const s = number(u.searchParams.get('season'), 999) || ids.season;
        if ((ep && ep !== episode + 1) || (season && s && s !== season)) continue;
        return u.href;
      } catch (_) {}
    }
    return '';
  }
  let currentCover = null, coverUrl = '', coverData = '';
  function cover(src, encode) {
    if (!src) return '';
    let u;
    try { u = new URL(src, document.baseURI); } catch (_) { return ''; }
    if (!validSource(u.href)) return '';
    if (coverUrl !== u.href) {
      coverUrl = u.href;
      coverData = '';
      currentCover = null;
      for (let i = 0; i < Math.min(120, document.images.length); i++) {
        const img = document.images[i];
        if ((img.currentSrc || img.src) === u.href) { currentCover = img; break; }
      }
      // Reuse a public image already on the page. Never fetch arbitrary third-party URLs.
      if (!currentCover && u.origin === location.origin) {
        currentCover = new Image();
        currentCover.referrerPolicy = 'no-referrer';
        currentCover.src = u.href;
      }
    }
    if (!encode || !currentCover || !currentCover.complete) return '';
    if (coverData) return coverData;
    try {
      const w = currentCover.naturalWidth, h = currentCover.naturalHeight;
      if (w < 96 || h < 96 || w * h > 16777216 || w / h > 3 || h / w > 3) return '';
      const scale = Math.min(1, 720 / w, 600 / h);
      const c = document.createElement('canvas');
      c.width = Math.round(w * scale); c.height = Math.round(h * scale);
      c.getContext('2d').drawImage(currentCover, 0, 0, c.width, c.height);
      for (const quality of [.8, .55, .36]) {
        const data = c.toDataURL('image/jpeg', quality);
        if (data.length <= 86000) return (coverData = data);
      }
    } catch (_) {} // Cross-origin images without canvas access remain on the site.
    return '';
  }
  let parsed = null, parsedAt = -Infinity, parsedKey = '';
  function details(encode = true, source = '') {
    const key = location.href + '\n' + document.title + '\n' + source;
    if (!parsed || key !== parsedKey || encode || performance.now() - parsedAt > 12000) {
      const obj = filmNode();
      const title = clean(obj.name) || clean(meta('og:title')) || clean(document.title);
      const pageTitle = clean(document.title);
      const parts = episodeNumbers(pageTitle + ' ' + title);
      const season = number(obj.partOfSeason?.seasonNumber || obj.seasonNumber, 999) || parts.season;
      const episode = number(obj.episodeNumber, 99999) || parts.episode;
      const show = obj.partOfSeries || obj.partOfSeason?.partOfSeries || obj.partOfTVSeries;
      const marker = /(?:\bS\d+\s*E\d+|\b\d+x\d+|(?:сезон|серия|эпизод|season|episode)\s*\d+|\d+\s*(?:сезон|серия))/i;
      const titled = [pageTitle, title].find(t => marker.test(t)) || '';
      const series = clean(show?.name || show, 100) || (episode ? clean(titled.split(marker)[0].replace(/[\s,·|:—–\-(]+$/, ''), 100) : '');
      const year = clean(obj.datePublished || meta('video:release_date')).match(/^(18\d{2}|19\d{2}|20\d{2})/)?.[0] || '';
      const genre = clean(Array.isArray(obj.genre) ? obj.genre.slice(0, 3).filter(g => typeof g === 'string').join(' · ') : obj.genre || meta('video:tag'), 70);
      const img = Array.isArray(obj.image) ? obj.image[0] : obj.image;
      const video = mediaNodes.find(v => selectedSource(v).url === source);
      const poster = clean(img?.url || img?.contentUrl || img, 2048) || meta('og:image') || video?.poster || '';
      const exclude = unwanted.test(pageTitle) || unwanted.test(title) || /\/(?:shorts|reels|trailers|teasers|previews|reviews)(?:\/|$)/i.test(location.pathname);
      parsed = { title, series, season, episode, genre, year, poster, exclude,
        description: clean(obj.description || meta('og:description') || meta('description'), 340),
        next: exclude ? '' : nextEpisode(series, season, episode) };
      parsedKey = key; parsedAt = performance.now();
    }
    const { poster, ...fields } = parsed;
    return { ...fields, art: cover(poster, encode) };
  }
  function state(handoff = false) {
    // Remeasure before applying any limit: a large player can follow many thumbnails.
    const own = localReport();
    broadcast({ type: 'poll' });
    const { playing, sources, playback, positions, primary, hints, excluded } = summarize(appendFrames(own));
    // Never interpolate a URL learned by the native catalog into this script.
    const cinema = primary?.eligible && primary.duration >= 300 ? details(handoff, primary.source) : null;
    if (cinema?.exclude) primary.confident = false;
    if (handoff) return { playback, positions, sources, primary, hints, excluded, cinema };
    return { playing, hasMedia: mediaNodes.length > 0 || frameNodes.length > 0, sources, playback, primary, hints, excluded, cinema };
  }
  function media(action) {
    if (action === 'pause_all') return localMedia(action);
    const first = appendFrames(localReport()).items[0];
    if (!first) return false;
    if (first.frame) { first.frame.source.postMessage({ __momiji: true, type: 'media', action }, '*'); return true; }
    return localMedia(action, first.node);
  }
  function configure(config) {
    enabled = !!config.focus;
    if (config.toolbar && enabled && selected) toolbarSelection = selected;
    if (typeof config.pointer === 'boolean') setPointer(config.pointer);
    if (!config.toolbar && toolbarSelection) {
      const previous = toolbarSelection;
      toolbarSelection = null;
      if (enabled && !pointerMode && previous.isConnected && previous === document.activeElement && visible(previous)) {
        selected = previous;
        previous.setAttribute('data-momiji-focus', '');
      }
    }
    if (!enabled && selected) { selected.removeAttribute('data-momiji-focus'); selected = null; }
    broadcast({ type: 'config', config });
  }
  function type(text) {
    text = String(text).slice(0, 4096);
    let field = document.activeElement;
    while (field && field.shadowRoot && field.shadowRoot.activeElement) field = field.shadowRoot.activeElement;
    if (field && field.tagName === 'IFRAME') {
      const known = Array.from(frames.values()).some(f => f.source === field.contentWindow && Date.now() - f.at < 4500);
      if (known) field.contentWindow.postMessage({ __momiji: true, type: 'text', text }, '*');
      return known;
    }
    if (!editable(field) || field.tagName === 'SELECT' || field.disabled || field.readOnly) return false;
    if (field.isContentEditable) return document.execCommand('insertText', false, text);
    const value = field.value, start = field.selectionStart === null ? value.length : field.selectionStart;
    const end = field.selectionEnd === null ? start : field.selectionEnd;
    const prototype = field.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
    Object.getOwnPropertyDescriptor(prototype, 'value').set.call(field, value.slice(0, start) + text + value.slice(end));
    try { field.setSelectionRange(start + text.length, start + text.length); } catch (_) {}
    field.dispatchEvent(new InputEvent('input', { bubbles: true, composed: true, inputType: 'insertText', data: text }));
    return true;
  }
  // Frame reports are page input. Limit their size, discard claims about confidence
  // and score, and rank them again using the visible outer frame's geometry.
  function frameItem(p) {
    if (!p || !Number.isFinite(p.area) || p.area <= 0) return null;
    const source = !p.protected && validSource(p.source) ? p.source : '';
    return {
      source, type: manifestType(p.type), area: Math.min(p.area, 1),
      preview: p.preview === true || previewURL(source), protected: !!p.protected, unsupported: !!p.unsupported,
      position: Number.isFinite(p.position) && p.position >= 0 ? p.position : 0,
      duration: Number.isFinite(p.duration) && p.duration > 0 ? p.duration : 0,
      playing: p.playing === true, ended: p.ended === true, muted: p.muted === true, loop: p.loop === true,
      autoplay: p.autoplay === true, fullscreen: p.fullscreen === true, userSelected: p.userSelected === true
    };
  }
  function trimFrames() {
    if (frames.size <= 32) return;
    let least, low = Infinity;
    for (const [key, frame] of frames) {
      const outer = outerFrame(frame.source);
      const host = outer && frameNodes.find(el => el.contentWindow === outer);
      const area = host && frame.items.length ? visibleArea(host) : 0;
      const score = area ? Math.max(...frame.items.map(item => rank({ ...item, area: item.area * area }).score)) : 0;
      if (score < low) { least = key; low = score; }
      if (!score) break;
    }
    frames.delete(least);
  }
  addEventListener('message', e => {
    const d = e.data; if (!d || d.__momiji !== true) return;
    if (d.type === 'report' && e.source !== window && typeof d.id === 'string' && outerFrame(e.source)) {
      for (const [key, f] of frames) if (f.source === e.source && key !== d.id) frames.delete(key);
      if (!Array.isArray(d.items)) return;
      const items = d.items.slice(0, 12).map(frameItem).filter(Boolean);
      const excluded = Array.isArray(d.excluded) ? d.excluded.slice(0, 32).filter(validSource) : [];
      const hints = Array.isArray(d.hints) ? d.hints.slice(0, 8)
        .filter(h => h && validSource(h.url) && manifestType(h.type) && !previewURL(h.url))
        .map(h => ({ url: h.url, type: manifestType(h.type) })) : [];
      if (frames.size < 32 || frames.has(d.id) || items.length) {
        frames.set(d.id, { source: e.source, at: Date.now(), playing: d.playing === true, items, excluded, hints });
        trimFrames();
      }
    } else if (e.source === parent && window !== top) {
      if (d.type === 'poll') {
        const own = localReport();
        const message = { __momiji: true, type: 'report', ...summarize(own),
          items: own.items.slice(0, 12).map(row => publicItem(row.item)) };
        // Never expose a resource-timing URL to a cross-origin embedding page.
        const send = target => {
          let sameOrigin = false;
          try { sameOrigin = target.location.origin === location.origin; } catch (_) {}
          const payload = { ...message };
          if (!sameOrigin) payload.hints = message.hints.filter(h => message.sources.includes(h.url));
          if (target === top && Number.isFinite(d.scale)) {
            payload.items = message.items.map(item => ({ ...item, area: item.area * d.scale }));
          }
          target.postMessage(payload, sameOrigin ? location.origin : '*');
        };
        send(top); if (parent !== top) send(parent); broadcast(d);
      }
      else if (d.type === 'config') configure(d.config || {});
      else if (d.type === 'pause_all') localMedia('pause_all');
      else if (d.type === 'text' && typeof d.text === 'string') type(d.text);
    }
    // Only the top frame routes playback commands to the selected video frame.
    if (d.type === 'media' && e.source === top && window !== top) localMedia(d.action);
  });
  addEventListener('keydown', e => {
    if (!enabled || editable(e.target) || e.altKey || e.ctrlKey || e.metaKey) return;
    if (e.key.startsWith('Arrow') || e.key === 'Enter' || e.key === ' ' || e.key === 'Tab') setPointer(false);
    const dirs = { ArrowLeft: 'left', ArrowRight: 'right', ArrowUp: 'up', ArrowDown: 'down' };
    if (dirs[e.key] && move(dirs[e.key])) { e.preventDefault(); e.stopImmediatePropagation(); }
    else if ((e.key === 'Enter' || e.key === ' ') && selected && document.activeElement === selected) {
      e.preventDefault(); e.stopImmediatePropagation();
    }
  }, true);
  addEventListener('keyup', e => {
    if (!enabled || editable(e.target) || !selected || document.activeElement !== selected) return;
    if (e.key === 'Enter' || e.key === ' ') {
      e.preventDefault(); e.stopImmediatePropagation();
      if (selected.tagName === 'VIDEO') localMedia('play_pause', selected);
      else selected.click();
    }
  }, true);
  const observe = () => {
    if (!document.documentElement) return;
    dirty = true; layoutDirty = true; mediaDirty = true;
    style(); setPointer(pointerMode);
    new MutationObserver(() => { dirty = true; layoutDirty = true; mediaDirty = true; })
      .observe(document.documentElement, { childList: true, subtree: true, attributes: true,
        attributeFilter: ['style', 'class', 'hidden', 'disabled', 'aria-hidden', 'tabindex', 'role', 'href', 'type', 'src'] });
  };
  if (document.documentElement) observe(); else addEventListener('DOMContentLoaded', observe, { once: true });
  const invalidateLayout = () => { layoutDirty = true; };
  addEventListener('scroll', invalidateLayout, { capture: true, passive: true });
  addEventListener('resize', invalidateLayout, { passive: true });
  addEventListener('pointermove', e => {
    if (e.pointerType !== 'mouse' || e.movementX || e.movementY) setPointer(true);
  }, { passive: true });
  addEventListener('pointerdown', () => setPointer(true), { passive: true });
  watchRoot(document);
  addEventListener('click', e => {
    if (!e.isTrusted) return;
    const path = e.composedPath();
    const video = path.find(el => el.tagName === 'VIDEO');
    if (video) { selectVideo(video); return; }
    const control = path.find(el => el.matches && el.matches('button,[role="button"],input[type="button"]'));
    if (!control || !visible(control) ||
        !/(?:^|[^a-z])(?:play|pause|resume)(?![a-z])|смотр|воспроиз|играть|продолжить|пауза/i.test([
          control.id, control.className, control.getAttribute('aria-label'), control.title,
          control.textContent.slice(0, 80)].join(' '))) return;
    for (let el = control.parentNode; el && el !== document.documentElement; el = parentOf(el)) {
      const videos = el.querySelectorAll('video');
      if (!videos.length) continue;
      if (videos.length === 1 && visibleArea(videos[0])) selectVideo(videos[0]);
      break;
    }
  }, true);
  window.__momijiPage = { move, configure, state, media, type, details, pauseAll: () => localMedia('pause_all') };
})();

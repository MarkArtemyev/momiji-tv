(() => {
  'use strict';
  if (!/^https?:$/.test(location.protocol) || location.hostname === 'appassets.androidplatform.net' || window.__momijiPage) return;
  const selector = 'a[href],button,input:not([type="hidden"]),textarea,select,[role="button"],[role="link"],[tabindex="0"],video,iframe';
  const id = Math.random().toString(36).slice(2);
  let enabled = false, pointerMode = false, selected = null, candidates = [], dirty = true, scanned = 0, lastMove = 0;
  let geometry = [], geometryAt = 0, geometryRow = null, layoutDirty = true, toolbarSelection = null;
  let mediaNodes = [], frameNodes = [], mediaDirty = true, mediaState = null, mediaAt = 0;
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
    s.textContent = '[data-momiji-focus]{outline:3px solid #ffb347!important;outline-offset:3px!important;box-shadow:0 0 0 5px #1b102099!important}' +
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
  function refreshMedia() {
    if (!mediaDirty) return;
    mediaNodes = Array.from(document.querySelectorAll('video')).slice(0, 64);
    frameNodes = Array.from(document.querySelectorAll('iframe')).slice(0, 32);
    mediaDirty = false;
  }
  function video() {
    refreshMedia();
    let best = null, score = -1;
    for (const v of mediaNodes) {
      if (!visible(v)) continue;
      const r = v.getBoundingClientRect(), next = (v.paused ? 0 : 1e8) + r.width * r.height;
      if (next > score) { best = v; score = next; }
    }
    return best;
  }
  function localMedia(action) {
    if (action === 'pause_all') {
      document.querySelectorAll('video,audio').forEach(v => v.pause());
      broadcast({ type: 'pause_all' });
      return true;
    }
    const v = video(); if (!v) return false;
    try {
      if (action === 'play_pause') { if (v.paused) v.play().catch(() => {}); else v.pause(); }
      else if (action === 'play') v.play().catch(() => {});
      else if (action === 'pause') v.pause();
      else if (action === 'seek_back' || action === 'seek_forward') {
        if (!v.seekable.length) return false;
        const start = v.seekable.start(0), end = v.seekable.end(v.seekable.length - 1);
        v.currentTime = Math.max(start, Math.min(end, v.currentTime + (action === 'seek_forward' ? 10 : -10)));
      } else return false;
      return true;
    } catch (_) { return false; }
  }
  const validSource = s => typeof s === 'string' && s.length <= 8192 && /^https?:\/\//i.test(s);
  function timestamp(value, source) {
    if (!value || !Number.isFinite(value.position) || !Number.isFinite(value.duration) ||
        value.position < 0 || value.duration <= 0 || value.duration >= 604800) return null;
    return { position: value.position, duration: value.duration, source: validSource(source) ? source : '' };
  }
  function report() {
    const now = performance.now();
    if (mediaState && !mediaDirty && now - mediaAt < 500) return mediaState;
    refreshMedia();
    let playing = false, score = 0, playback = null; const sources = [], positions = [];
    for (const v of mediaNodes) {
      if (!visible(v)) continue;
      const r = v.getBoundingClientRect();
      playing = playing || (!v.paused && !v.ended && v.readyState >= 2);
      const next = (v.paused ? 0 : 1e8) + r.width * r.height;
      const src = v.currentSrc || v.src;
      const point = timestamp({ position: v.currentTime, duration: v.duration }, src);
      if (next > score) {
        score = next;
        playback = point;
      }
      if (sources.length < 8 && validSource(src)) {
        sources.push(src);
        if (point) positions.push(point);
      }
    }
    mediaAt = now;
    return mediaState = { id, playing, score, sources, playback, positions };
  }
  function broadcast(data) {
    refreshMedia();
    frameNodes.forEach(f => {
      if (visible(f)) { try { f.contentWindow.postMessage({ __momiji: true, ...data }, '*'); } catch (_) {} }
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
  function liveFrames() {
    refreshMedia();
    const now = Date.now(), result = [];
    for (const [key, f] of frames) {
      const outer = outerFrame(f.source);
      const el = outer && frameNodes.find(frame => frame.isConnected && frame.contentWindow === outer);
      if (!el || now - f.at > 4500) frames.delete(key);
      else if (visible(el)) result.push(f);
    }
    return result;
  }
  addEventListener('load', e => {
    if (e.target.tagName !== 'IFRAME') return;
    for (const [key, f] of frames) if (outerFrame(f.source) === e.target.contentWindow) frames.delete(key);
  }, true);
  function state(handoff = false) {
    if (handoff) { mediaState = null; mediaDirty = true; }
    broadcast({ type: 'poll' });
    const own = report(), positions = own.positions.slice();
    let playing = own.playing, sources = own.sources.slice(), score = own.score, playback = own.playback;
    for (const f of liveFrames()) {
      playing = playing || f.playing; sources.push(...f.sources);
      positions.push(...f.positions);
      if (f.score > score) { score = f.score; playback = f.playback; }
    }
    // Only return the page's own data. The native catalog may have learned about a signed
    // stream from a different frame. Never interpolate that URL into page script.
    if (handoff) return { playback, positions: positions.slice(0, 12) };
    return { playing, hasMedia: mediaNodes.length > 0 || frameNodes.length > 0, sources: [...new Set(sources)].slice(0, 12), playback };
  }
  function media(action) {
    const own = report();
    let best = null;
    for (const f of liveFrames()) if (f.score > (best ? best.score : own.score)) best = f;
    if (best) { best.source.postMessage({ __momiji: true, type: 'media', action }, '*'); return true; }
    return localMedia(action);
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
  addEventListener('message', e => {
    const d = e.data; if (!d || d.__momiji !== true) return;
    if (d.type === 'report' && e.source !== window && typeof d.id === 'string' && outerFrame(e.source)) {
      for (const [key, f] of frames) if (f.source === e.source && key !== d.id) frames.delete(key);
      const sources = Array.isArray(d.sources) ? d.sources.filter(validSource).slice(0, 8) : [];
      const positions = Array.isArray(d.positions) ? d.positions.slice(0, 8)
        .map(p => timestamp(p, p && p.source)).filter(p => p && sources.includes(p.source)) : [];
      if (frames.size < 32 || frames.has(d.id)) frames.set(d.id, { source: e.source, at: Date.now(), playing: d.playing === true,
        score: Math.max(0, Math.min(2e8, Number(d.score) || 0)),
        playback: timestamp(d.playback, d.playback && d.playback.source), sources, positions });
    } else if (e.source === parent && window !== top) {
      if (d.type === 'poll') {
        const message = { __momiji: true, type: 'report', ...report() };
        top.postMessage(message, '*'); if (parent !== top) parent.postMessage(message, '*'); broadcast(d);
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
      if (selected.tagName === 'VIDEO') localMedia('play_pause');
      else selected.click();
    }
  }, true);
  const observe = () => {
    if (!document.documentElement) return;
    dirty = true; layoutDirty = true; mediaDirty = true; mediaState = null;
    style(); setPointer(pointerMode);
    new MutationObserver(() => { dirty = true; layoutDirty = true; mediaDirty = true; mediaState = null; })
      .observe(document.documentElement, { childList: true, subtree: true, attributes: true,
        attributeFilter: ['style', 'class', 'hidden', 'disabled', 'aria-hidden', 'tabindex', 'role', 'href', 'type', 'src'] });
  };
  if (document.documentElement) observe(); else addEventListener('DOMContentLoaded', observe, { once: true });
  const invalidateLayout = () => { layoutDirty = true; mediaState = null; };
  addEventListener('scroll', invalidateLayout, { capture: true, passive: true });
  addEventListener('resize', invalidateLayout, { passive: true });
  addEventListener('pointermove', e => {
    if (e.pointerType !== 'mouse' || e.movementX || e.movementY) setPointer(true);
  }, { passive: true });
  addEventListener('pointerdown', () => setPointer(true), { passive: true });
  for (const event of ['play', 'pause', 'ended', 'loadedmetadata', 'loadeddata', 'emptied']) {
    addEventListener(event, () => { mediaState = null; }, true);
  }
  window.__momijiPage = { move, configure, state, media, type, pauseAll: () => localMedia('pause_all') };
})();

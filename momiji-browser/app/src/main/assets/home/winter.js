(() => {
  'use strict';
  const scene = document.getElementById('scene');
  const art = document.getElementById('winter');
  const showArt = () => { if (art.naturalWidth) scene.classList.add('art'); };
  if (art.complete) showArt();
  else art.addEventListener('load', showArt, { once: true });

  const canvas = document.getElementById('snow');
  const ctx = canvas.getContext('2d', { alpha: true });
  const motion = matchMedia('(prefers-reduced-motion: reduce)');
  const root = document.documentElement.classList;
  const random = (a, b) => a + Math.random() * (b - a);
  const tau = 2 * Math.PI;
  // A small texture atlas keeps the soft foreground flakes independent of display resolution.
  function sprite(stops) {
    const tile = document.createElement('canvas');
    tile.width = tile.height = 32;
    const paint = tile.getContext('2d');
    const gradient = paint.createRadialGradient(16,16,0,16,16,16);
    for (const [at, color] of stops) gradient.addColorStop(at, color);
    paint.fillStyle = gradient;
    paint.fillRect(0,0,32,32);
    return tile;
  }

  let atlas, flakes;
  let frame = 0, then = 0, t = 0;
  let w = 0, h = 0, unit = 1, originX = 0, originY = 0;

  function resize() {
    const scale = Math.min(1.25, devicePixelRatio || 1, 1440 / innerWidth, 810 / innerHeight);
    w = canvas.width = Math.round(innerWidth * scale);
    h = canvas.height = Math.round(innerHeight * scale);
    const bounds = art.getBoundingClientRect();
    unit = bounds.width / 1672;
    originX = bounds.left; originY = bounds.top;
    // Coordinates for local highlights are in the artwork's space, even under cover cropping.
    ctx.setTransform(w / innerWidth, 0, 0, h / innerHeight, 0, 0);
  }

  function prepare() {
    atlas = [
      sprite([[0,'#fff'],[.50,'#f1fbff'],[.82,'#ccf0ffad'],[1,'#c4e4ff00']]),
      sprite([[0,'#fff'],[.2,'#edf6ffed'],[.45,'#eff6ffab'],[.78,'#c5ddff38'],[1,'#bddeff00']]),
      sprite([[0,'#fff3cf'],[.38,'#ffb767cd'],[1,'#ff9a4500']])
    ];
    flakes = Array.from({length: 182}, (_, i) => {
      const z = i < 94 ? random(.1, .36) : i < 160 ? random(.39,.7) : random(.75,1);
      return {
        x: Math.random(), y: Math.random(), z,
        size: (1.6 + z * 3.6 + z ** 5 * 12) * random(.78,1.45),
        alpha: random(.49,.96) * (z > .72 ? .68 : 1),
        speed: (.014 + .070 * z) * random(.7,1.34),
        phase: random(0,tau), turn: random(.39, 1.1),
        sprite: atlas[z < .52 ? 0 : 1]
      };
    });
  }

  function lights() {
    ctx.save();
    ctx.translate(originX, originY);
    ctx.scale(unit,unit);
    // Reflections break into little ribbons below the bridge.
    for (let i = 0; i < 32; i++) {
      const phase = i * 17.33;
      const y = 724 + (i * 37 % 104);
      const x = 880 - .48 * (y - 728) + Math.sin(phase) * (22 + (y - 722) * .24);
      const alpha = Math.sin(phase + t * 2.6 + Math.sin(.65 * t + i));
      if (alpha < 0) continue;
      ctx.globalAlpha = alpha * .61;
      ctx.drawImage(atlas[2], x + Math.sin(t + i) * 6, y, 8 + 18 * alpha, 2.4 + alpha);
    }
    // A brief wisp of warm breath, just beyond the fox's muzzle.
    const breath = (t % 5.6) / 2.45;
    if (breath < 1) {
      for (let k = 0; k < 4; k++) {
        const age = breath - k * .085;
        if (age <= 0) continue;
        const size = 13 + 85 * age;
        ctx.globalAlpha = .17 * Math.sin(Math.PI * Math.sqrt(age));
        ctx.drawImage(atlas[1], 1215 - 117 * age - size / 2, 294 - 55 * age - size * .25 + 5 * Math.sin(k), size, size * .54);
      }
    }
    // Occasional falling star, restricted to open sky.
    const p = ((t + 12.4) % 19.3) / 1.28;
    if (p < 1) {
      const x = 843 - p * 305, y = 33 + p * 109;
      ctx.globalAlpha = Math.sin(p * Math.PI) * .78;
      ctx.translate(x, y);
      ctx.rotate(-.342);
      const trail = ctx.createLinearGradient(0,0,108,0);
      trail.addColorStop(0, '#f7ffff'); trail.addColorStop(1,'#b8eaff00');
      ctx.fillStyle = trail;
      ctx.fillRect(0, 0, 108, 1.6);
      ctx.drawImage(atlas[1], -5,-5,11,11);
    }
    ctx.restore();
  }

  function paint(now) {
    frame = requestAnimationFrame(paint);
    if (then && now - then < 32) return;
    const dt = then ? Math.min(.085, (now - then) / 1000) : 0;
    then = now;
    t += dt;
    ctx.clearRect(0,0,innerWidth,innerHeight);
    if (scene.classList.contains('art')) lights();
    const gust = -.012 + .011 * Math.sin(.46 * t) + .006 * Math.sin(.74 * t);
    const full = root.contains('landscape');
    for (const f of flakes) {
      const angle = f.phase + t * f.turn;
      const sway = Math.cos(angle);
      f.x = (f.x + dt * (gust + .015 * sway) * (.42 + f.z) + 1) % 1;
      f.y = (f.y + dt * f.speed * (1 + .12 * Math.sin(angle))) % 1;
      const x = f.x * (innerWidth + 48) - 24;
      const y = f.y * (innerHeight + 48) - 24;
      const size = Math.max(1.3, unit * f.size * (1 + .12 * sway));
      const depth = full ? 1 : .77 + .23 * Math.min(1, Math.max(0, (f.x - .32) * 4));
      ctx.globalAlpha = f.alpha * depth * (.88 + .12 * Math.sin(angle * 1.6));
      ctx.drawImage(f.sprite, x, y, size, size * (1.1 + .1 * sway));
    }
    ctx.globalAlpha = 1;
  }

  function sync() {
    if (!ctx) return;
    if (document.hidden || motion.matches || root.contains('page-hidden') || root.contains('reduce-motion')) {
      if (frame) cancelAnimationFrame(frame);
      frame = then = 0;
      ctx.clearRect(0,0,innerWidth,innerHeight);
      return;
    }
    if (!frame) {
      if (!flakes) prepare();
      resize();
      frame = requestAnimationFrame(paint);
    }
  }

  window.winterScene = { sync };
  addEventListener('resize', () => { if (frame) resize(); });
  document.addEventListener('visibilitychange', sync);
  if (motion.addEventListener) motion.addEventListener('change', sync);
  else motion.addListener(sync);
  addEventListener('pageshow', sync);
  sync();
})();

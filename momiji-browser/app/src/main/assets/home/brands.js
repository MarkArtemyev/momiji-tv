(() => {
  'use strict';
  // Hand-drawn at a common optical size. No site title, URL or remote markup goes into the SVG.
  const marks = {
    'youtube.com': `
      <path fill="#ff0033" d="M24 7C18 7 9 7.2 5.9 8.2A6.6 6.6 0 0 0 1.4 13C.6 16 .5 20 .5 24s.1 8 1 11a6.6 6.6 0 0 0 4.4 4.8C9 40.8 18 41 24 41s15-.2 18.1-1.2a6.6 6.6 0 0 0 4.5-4.8c.8-3 .9-7 .9-11s-.1-8-1-11a6.6 6.6 0 0 0-4.4-4.8C39 7.2 30 7 24 7Z"/>
      <path fill="#fff" d="M19 16.5 32.5 24 19 31.5Z"/>`,
    'vkvideo.ru': `
      <rect x="1" y="2" width="46" height="44" rx="13" fill="#0077ff"/>
      <path fill="#ff3347" d="M17 2h17c8.5 0 13 4.5 13 13v18c0 8.5-4.5 13-13 13H17c-4-7-5-14-5-22S13 9 17 2Z"/>
      <path fill="#fff" d="M20 15.5q0-2.8 2.6-1.4l14 8.2q2.8 1.7 0 3.4l-14 8.2Q20 35.3 20 32.5Z"/>`,
    'rutube.ru': `
      <rect x="1" y="1" width="46" height="46" rx="12" fill="#111925" stroke="#4a5260" stroke-width=".8"/>
      <path fill="#fff" fill-rule="evenodd" d="M9 13h17q10 0 10 8c0 4.4-2 6.8-6 7.8l8 7.2h-8.5l-7.1-6.8H15V36H9Zm6 5.2V24h10q4.6 0 4.6-3T25 18.2Z"/>
      <circle cx="37.5" cy="10.5" r="4.6" fill="#ff2340"/>`,
    'twitch.tv': `
      <path fill="#9146ff" d="M11 2h34v24L32 39h-9l-8 8v-8H4V9Z"/>
      <path fill="#fff" d="M13 6h28v18l-7 7h-8l-7 7v-7h-6Z"/>
      <path fill="#9146ff" d="M22 12h4v11h-4zm9 0h4v11h-4z"/>`,
    'shikimori.io': `
      <circle cx="24" cy="24" r="22.5" fill="#f4f7ff"/>
      <path fill="#202b3c" d="M15.8 9.5c4.2.4 7.6 2 10.6 4.8L23 18.4a40 40 0 0 0-9-6.6ZM10.2 18q7 .6 11.3 4.4l-3 4q-4.9-4-9.8-6ZM12 33c10.6-1.4 20.4-9.9 26-19l2 2c-4 10.3-12.2 18.7-24.7 23Z"/>`,
    'ya.ru': `
      <circle cx="24" cy="24" r="23" fill="#ff2d12"/>
      <path fill="#fff" d="M32.5 8.8V39H27V13.3h-2.6c-4.1 0-6 1.9-6 5.1 0 3 1.6 4.4 4.4 6.3l2.7 1.8L17.6 39h-6.3l7.4-11.2c-3.8-2.6-6-5.4-6-9.2 0-6.1 4.4-9.8 11.6-9.8Z"/>`,
    'google.com': `
      <path fill="#ea4335" d="M3.4 13.8A23 23 0 0 1 39.7 7.3l-6.6 6.5A13.7 13.7 0 0 0 11 19.7Z"/>
      <path fill="#fbbc04" d="M3.5 34.5a23 23 0 0 1 0-20.9l7.6 5.9a14 14 0 0 0 0 9Z"/>
      <path fill="#34a853" d="M3.4 34.2 11 28.3C13 34 18 38 24.2 38q5.5 0 9.2-3.3l7.4 5.7A23 23 0 0 1 3.4 34.2Z"/>
      <path fill="#4285f4" d="M24 20h22.1a30 30 0 0 1 .4 5c0 6.4-2.1 11.8-6 15.6l-7.4-5.8a11 11 0 0 0 4-6H24Z"/>`,
    'wikipedia.org': `
      <path fill="#fff" d="M.5 10H14v1.8h-1.7c-1.6 0-2 .8-1.3 2.4l8.4 18.4 3.7-7.9-5-10.9c-.7-1.5-1.4-2-3.1-2V10h10v1.8c-2 0-2.4.8-1.8 2.2l2.6 5.7 2.5-5.6c.7-1.6.2-2.3-1.9-2.3V10h8v1.8c-1.9 0-2.7.6-3.7 2.6l-3.7 7.9 4.6 10.3 7.5-17.5c1-2.4.4-3.3-3.1-3.3V10h11.5v1.8c-2.7 0-3.9.9-5.2 3.6L32 39h-2l-5.7-11.9L18.7 39h-2L5 14c-.8-1.8-1.9-2.2-4.5-2.2Z"/>`,
    'reddit.com': `
      <circle cx="24" cy="24" r="23" fill="#ff4500"/>
      <path fill="none" stroke="#fff" stroke-width="2.1" stroke-linejoin="round" d="m24 19 2.4-10 7.6 1.8"/>
      <g fill="#fff">
        <circle cx="35" cy="11" r="3.3"/>
        <circle cx="10.6" cy="23.2" r="4.4"/>
        <circle cx="37.4" cy="23.2" r="4.4"/>
        <ellipse cx="24" cy="27.3" rx="15.5" ry="11.1"/>
      </g>
      <g fill="#ff4500"><circle cx="17.8" cy="26" r="2.7"/><circle cx="30.2" cy="26" r="2.7"/></g>
      <path fill="none" stroke="#ff4500" stroke-width="1.8" stroke-linecap="round" d="M18.6 32q5.4 4.1 10.8 0"/>`,
    'pinterest.com': `
      <circle cx="24" cy="24" r="23" fill="#e60023"/>
      <path fill="#fff" d="M15.5 45.4c-.3-3.7-.1-6.4.7-9.9l2.6-11.2c-.4-1-.8-2.4-.8-3.9 0-3.6 1.9-6.3 4.7-6.3 2.2 0 3.2 1.6 3.2 3.5 0 2.3-1.5 6.4-2.2 9.4-.6 2.6 1.3 4.5 3.9 4.5 4.7 0 7.5-6.3 7.5-12.3 0-5-3.7-8.8-10-8.8-7.1 0-11.6 5.3-11.6 11.1 0 2 .7 4 1.9 5.4.5.6.4 1.2-.1 2.9-.2.7-.7.9-1.3.6-3.9-1.6-5.5-5.6-5.5-9.7C8.5 13.2 15.2 6 25.7 6c8.8 0 14.9 6 14.9 13.5 0 9.3-5.1 16.2-12.6 16.2-2.6 0-5-1.3-5.9-3l-1.5 6.1q-1.3 4.5-3.7 7Z"/>`,
    'pikabu.ru': `
      <circle cx="24" cy="24" r="23" fill="#79bd40"/>
      <g transform="rotate(-18 24 24)">
        <path fill="#b76a28" d="M9 20h30l-4 16c-1.6 5-20.4 5-22 0Z"/>
        <path fill="#ffba45" d="M11 23h26l-3.6 12q-9.4 4-18.8 0Z"/>
        <path fill="none" stroke="#e68829" stroke-width="2.8" d="m17 22 2 14m5-14v15m7-15-2 14"/>
        <path fill="#f38732" d="M8 20c0-5.4 7.5-10 16-10s16 4.6 16 10-32 7-32 0Z"/>
        <ellipse fill="#ffdb72" cx="24" cy="18" rx="15.7" ry="6.4"/>
        <path fill="#fff0a3" d="M10 17c2-5 8-7.7 14-7.7S36 12 38 17c-7-2.5-21-2.5-28 0Z"/>
        <circle fill="#ea4322" cx="25" cy="11" r="4"/>
        <circle fill="#ffa279" cx="24" cy="10" r="1.2"/>
      </g>`,
    'dzen.ru': `
      <path fill="#fff" d="M23 1C7 1 1 7 1 23c17-.7 21.3-5 22-22Zm2 0c.7 17 5 21.3 22 22C47 7 41 1 25 1ZM1 25c0 16 6 22 22 22-.7-17-5-21.3-22-22Zm46 0c-17 .7-21.3 5-22 22 16 0 22-6 22-22Z"/>`,
  };
  const aliases = {
    'yandex.ru': 'ya.ru',
    'ru.wikipedia.org': 'wikipedia.org',
    'shikimori.one': 'shikimori.io',
  };

  window.momijiBrand = host => {
    if (typeof host !== 'string') return null;
    const name = host.toLowerCase().replace(/^www\./, '').replace(/\.$/, '');
    const paths = marks[aliases[name] || name];
    if (typeof paths !== 'string') return null;
    const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    svg.setAttribute('viewBox', '0 0 48 48');
    svg.setAttribute('width', '48');
    svg.setAttribute('height', '48');
    svg.setAttribute('aria-hidden', 'true');
    svg.setAttribute('focusable', 'false');
    svg.innerHTML = paths;
    return svg;
  };
})();

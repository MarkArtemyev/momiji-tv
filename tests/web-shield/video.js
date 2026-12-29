// Chromium supplies the actual layout, shadow trees, input and cross-origin frame messages.
// Supply deterministic media metadata instead of downloading or decoding a feature film.
'use strict';
const assert = require('node:assert/strict');
const path = require('node:path');

function installFixtures() {
    window.addPlayer = (options = {}, parent = document.body) => {
        const video = document.createElement('video');
        video.id = options.id || 'series';
        video.preload = 'none';
        video.style.cssText = 'position:absolute;top:0;left:0;width:900px;height:506px;' + (options.css || '');
        video.muted = !!options.muted;
        video.autoplay = !!options.autoplay;
        video.loop = !!options.loop;
        const values = { duration: 2700, currentTime: 501.25, currentSrc: 'https://film.test/series.mp4',
            paused: false, readyState: 4, videoWidth: 1920, videoHeight: 1080, ...options.media };
        for (const [key, value] of Object.entries(values)) {
            Object.defineProperty(video, key, { value, writable: true, configurable: true });
        }
        if (options.source) video.append(Object.assign(document.createElement('source'), options.source));
        video.pause = () => { video.paused = true; video.dispatchEvent(new Event('pause')); };
        video.play = async () => { video.paused = false; video.dispatchEvent(new Event('play')); };
        parent.appendChild(video);
        return video;
    };
    window.addPreview = (number = 0) => window.addPlayer({
        id: 'preview' + number, muted: true, autoplay: true, loop: true,
        css: 'left:' + number * 110 + 'px;top:590px;width:106px;height:70px',
        media: { duration: 12, currentTime: 1, currentSrc: 'https://film.test/preview-' + number + '.mp4' },
    });
}

module.exports = async function videoChecks(browser, test) {
    const context = await browser.newContext({ viewport: { width: 1280, height: 720 }, offline: true });
    await context.addInitScript({ path: path.join(__dirname, '../../momiji-browser/app/src/main/assets/browser/page.js') });
    await context.addInitScript(installFixtures);
    await context.route('**/*', route => {
        const url = route.request().url();
        if (url === 'https://film.test/watch' || url === 'https://player.test/embed') {
            return route.fulfill({ contentType: 'text/html', body: '<!doctype html><body style="margin:0"></body>' });
        }
        return route.abort();
    });
    const page = await context.newPage();
    const errors = [];
    page.on('pageerror', error => errors.push(error.message));
    const scenario = (name, action) => test(name, async () => {
        await page.goto('https://film.test/watch');
        await action();
        assert.deepEqual(errors.splice(0), []);
    });
    const state = (handoff = false) => page.evaluate(flag => window.__momijiPage.state(flag), handoff);
    const series = 'https://film.test/series.mp4';

    await scenario('hidden_and_offscreen_players_do_not_outrank_visible_series', async () => {
        await page.evaluate(() => {
            ['display:none', 'visibility:hidden', 'opacity:0', 'top:850px'].forEach((style, i) => {
                addPlayer({ id: 'hidden' + i, css: 'width:1280px;height:720px;' + style,
                    media: { currentSrc: 'https://film.test/hidden-' + i + '.mp4' } });
            });
            addPlayer();
        });
        const report = await state();
        assert.equal(report.primary.source, series);
        assert.deepEqual(report.sources, [series]);
        assert.equal(report.primary.confident, true);
        assert.equal(report.primary.userSelected, false);
    });

    await scenario('series_after_ten_autoplay_thumbnails_keeps_its_position', async () => {
        await page.evaluate(() => {
            for (let i = 0; i < 10; i++) addPreview(i);
            addPlayer({ muted: true });
        });
        const report = await state();
        assert.equal(report.primary.source, series);
        assert.ok(report.sources.includes(series));
        assert.ok(report.primary.confident && report.primary.playing && report.primary.eligible);
        const handoff = await state(true);
        assert.equal(handoff.primary.source, series);
        assert.equal(handoff.positions.find(p => p.source === series)?.position, 501.25);
    });

    await scenario('unnamed_loop_does_not_steal_play_from_a_paused_episode', async () => {
        await page.evaluate(() => {
            addPlayer({ id: 'loop', muted: true, loop: true, autoplay: true,
                css: 'top:540px;width:300px;height:160px',
                media: { currentSrc: 'https://film.test/217.mp4', duration: 22, currentTime: 5 } });
            addPlayer({ media: { paused: true } });
        });
        const report = await state();
        assert.equal(report.primary.source, series);
        assert.equal(report.primary.playing, false);
        assert.equal(report.primary.confident, false);
        assert.equal(await page.evaluate(() => window.__momijiPage.media('play')), true);
        assert.equal(await page.locator('#series').evaluate(v => v.paused), false);
    });

    await scenario('two_equal_players_need_an_explicit_choice', async () => {
        await page.evaluate(() => {
            addPlayer({ css: 'width:600px;height:340px' });
            addPlayer({ id: 'second', css: 'left:640px;width:600px;height:340px',
                media: { currentSrc: 'https://film.test/other.mp4' } });
            document.querySelector('#second').click(); // Scripted activation is not a viewer choice.
        });
        assert.equal((await state()).primary.confident, false);
        await page.mouse.click(900, 170);
        const picked = await state();
        assert.equal(picked.primary.source, 'https://film.test/other.mp4');
        assert.ok(picked.primary.confident && picked.primary.userSelected);
    });

    await scenario('previews_and_prerolls_cannot_trigger_native_playback', async () => {
        for (const kind of ['preview', 'teaser', 'preroll']) {
            const url = 'https://film.test/' + kind + '.mp4';
            await page.evaluate(({ kind, url }) => {
                document.body.replaceChildren();
                addPlayer({ id: kind, muted: true, autoplay: true, loop: kind === 'preview',
                    media: { currentSrc: url, duration: 18, currentTime: 3 } });
            }, { kind, url });
            const report = await state();
            assert.ok(!report.primary?.confident, kind);
            assert.ok(!report.sources.includes(url), kind);
            assert.ok(report.excluded.includes(url), kind);
        }
    });

    await scenario('open_shadow_player_gets_controls_instead_of_looping_thumbnail', async () => {
        await page.evaluate(() => {
            addPreview();
            const host = document.body.appendChild(document.createElement('div'));
            window.__momijiPage.state(); // Warm the media cache before the player appears.
            addPlayer({}, host.attachShadow({ mode: 'open' }));
        });
        await page.waitForFunction(url => window.__momijiPage.state().primary?.source === url, series, { timeout: 5000 });
        assert.equal(await page.evaluate(() => window.__momijiPage.media('pause')), true);
        assert.equal(await page.locator('#series').evaluate(v => v.paused), true);
        assert.equal(await page.locator('#preview0').evaluate(v => v.paused), false);
    });

    await scenario('episode_replacement_drops_previous_source_and_time', async () => {
        await page.evaluate(() => addPlayer());
        await page.mouse.click(400, 200);
        assert.equal((await state()).primary.source, series);
        await page.evaluate(() => {
            const v = document.querySelector('video');
            v.currentSrc = 'https://film.test/next.mp4';
            v.currentTime = 17;
            v.dispatchEvent(new Event('loadedmetadata'));
        });
        const next = await state();
        assert.equal(next.primary.source, 'https://film.test/next.mp4');
        assert.equal(next.primary.position, 17);
        assert.equal(next.primary.userSelected, false);
        assert.ok(!next.sources.includes(series));
        await page.evaluate(() => {
            document.querySelector('video').remove();
            addPlayer({ media: { currentSrc: 'https://film.test/final.mp4', currentTime: 6 } });
        });
        const last = await state(true);
        assert.equal(last.primary.source, 'https://film.test/final.mp4');
        assert.deepEqual(last.positions.map(p => p.position), [6]);
    });

    await scenario('cross_origin_movie_wins_over_preview_until_frame_disappears', async () => {
        await page.evaluate(() => {
            addPreview();
            const frame = document.createElement('iframe');
            frame.src = 'https://player.test/embed';
            frame.style.cssText = 'width:920px;height:540px;border:0';
            document.body.append(frame);
        });
        const frame = await (await page.waitForSelector('iframe')).contentFrame();
        await frame.waitForURL('https://player.test/embed');
        await frame.evaluate(() => addPlayer());
        await page.waitForFunction(url => window.__momijiPage.state().primary?.source === url, series, { timeout: 5000 });
        const top = await state();
        assert.ok(top.primary.confident && top.primary.area >= .12 && top.primary.area <= .55);
        assert.equal((await state(true)).primary.source, series);
        await page.evaluate(() => window.__momijiPage.media('pause'));
        await frame.waitForFunction(() => document.querySelector('video').paused, null, { timeout: 3000 });
        assert.equal(await page.locator('#preview0').evaluate(v => v.paused), false);
        await page.evaluate(() => document.querySelector('iframe').remove());
        const removed = await state();
        assert.ok(!removed.primary?.confident && !removed.sources.includes(series));
    });

    await scenario('blob_player_stays_on_page_without_reusing_preview_url', async () => {
        await page.evaluate(() => {
            addPreview();
            addPlayer({ media: { currentSrc: URL.createObjectURL(new Blob([], { type: 'video/mp4' })) } });
        });
        const report = await state();
        assert.equal(report.primary.source, '');
        assert.deepEqual(report.sources, []);
        assert.equal(report.playback.position, 501.25);
        assert.equal(report.playback.source, '');
    });

    await scenario('live_canvas_stream_can_pause_but_is_never_a_native_file', async () => {
        // Exercise Chromium's own playback state and pause() with a local, silent video track.
        await page.evaluate(() => {
            const canvas = document.createElement('canvas');
            const video = document.body.appendChild(document.createElement('video'));
            video.style.cssText = 'width:900px;height:506px';
            video.muted = true;
            video.srcObject = canvas.captureStream(10);
            video.play().catch(error => { video.dataset.error = error.message; });
            canvas.getContext('2d').fillRect(0, 0, 200, 100);
        });
        await page.waitForFunction(() => document.querySelector('video').readyState >= 2, null, { timeout: 5000 });
        const report = await state();
        assert.ok(report.primary.playing && !report.primary.eligible && !report.primary.confident);
        assert.deepEqual(report.sources, []);
        assert.equal(await page.evaluate(() => window.__momijiPage.media('pause')), true);
        assert.equal(await page.locator('video').evaluate(v => v.paused), true);
    });

    await scenario('protected_players_withhold_their_source_on_both_paths', async () => {
        for (const signal of ['mediaKeys', 'encrypted']) {
            await page.evaluate(signal => {
                document.body.replaceChildren();
                const player = addPlayer({ media: signal === 'mediaKeys' ? { mediaKeys: {} } : {} });
                if (signal === 'encrypted') player.dispatchEvent(new Event('encrypted'));
            }, signal);
            for (const handoff of [false, true]) {
                const report = await state(handoff);
                assert.equal(report.primary.protected, true, signal);
                assert.equal(report.primary.eligible, false, signal);
                assert.ok(!JSON.stringify(report).includes(series), signal);
            }
        }
    });

    await scenario('typed_sources_identify_extensionless_hls_and_dash', async () => {
        for (const [mime, type] of [['application/vnd.apple.mpegurl', 'application/x-mpegURL'], ['application/dash+xml', 'application/dash+xml']]) {
            const url = 'https://film.test/stream?id=' + encodeURIComponent(mime);
            await page.evaluate(({ url, mime }) => {
                document.body.replaceChildren();
                addPlayer({ source: { src: url, type: mime }, media: { currentSrc: '' } });
            }, { url, mime });
            const report = await state();
            assert.equal(report.primary.source, url);
            assert.equal(report.primary.type, type);
            assert.ok(report.hints.some(h => h.url === url && h.type === type));
        }
        await page.evaluate(() => {
            document.body.replaceChildren();
            addPlayer({ source: { src: '/unused', type: 'application/vnd.apple.mpegurl' } });
        });
        const selected = await state();
        assert.equal(selected.primary.source, series);
        assert.equal(selected.primary.type, '');
        assert.deepEqual(selected.hints, []);
    });

    await scenario('movie_metadata_series_next_link_and_site_cover', async () => {
        await page.evaluate(() => {
            addPlayer();
            const ld = document.createElement('script');
            ld.type = 'application/ld+json';
            ld.textContent = JSON.stringify({'@graph': [{'@type':'TVEpisode', name:'Снег', partOfSeries:{name:'Север'},
                episodeNumber:3,partOfSeason:{seasonNumber:2},datePublished:'2024-04-12',genre:['Драма','Детектив'],
                description:'Лёд на реке.'}]});
            document.head.append(ld);
            document.body.insertAdjacentHTML('beforeend', '<a href="/watch?episode=4&season=2">Следующая серия</a>');
        });
        const {cinema} = await state(true);
        assert.equal(cinema.series, 'Север');
        assert.equal(cinema.year, '2024');
        assert.equal(cinema.season, 2);
        assert.equal(cinema.episode, 3);
        assert.equal(cinema.genre, 'Драма · Детектив');
        assert.equal(cinema.next, 'https://film.test/watch?episode=4&season=2');
        await page.evaluate(() => { document.querySelector('a').href = 'https://else.test/redirect'; });
        assert.equal((await state(true)).cinema.next,'');
    });

    await scenario('review_and_trailer_do_not_trigger_movie_prompts', async () => {
        await page.evaluate(() => addPlayer());
        for (const title of ['Вечер — трейлер', 'Обзор фильма', 'Series | review', 'Teaser: North']) {
            await page.evaluate(t => { document.title=t; }, title);
            const report = await state();
            assert.equal(report.primary.confident,false,title);
            assert.equal(report.cinema.exclude,true);
        }
    });

    await scenario('episode_change_replaces_metadata_and_does_not_reuse_poster', async () => {
        await page.evaluate(() => { document.title = 'Лёд S02E07'; addPlayer(); });
        const first = (await state(true)).cinema;
        assert.equal(first.series,'Лёд');
        assert.equal(first.episode,7);
        await page.evaluate(() => { document.title='Горы 3 сезон 8 серия'; });
        const next = (await state(true)).cinema;
        assert.equal(next.series,'Горы');
        assert.equal(next.season,3);
        assert.equal(next.episode,8);
        assert.equal(next.art,'');
    });

    await context.close();
};

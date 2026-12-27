// The score player. page.js loads this, and alphaTab with it, once someone asks for the player.
{
  const here = 'player/';
  // When each eighth note starts in the recording, in milliseconds, two bars to a line. It's played by a person, so they
  // aren't quite even.
  const EIGHTHS = [
    30, 390, 734, 1069, 1400, 1757, 2076, 2398, 2757, 3090, 3421, 3746, 4054, 4431, 4764, 5083,
    5394, 5791, 6128, 6446, 6780, 7115, 7454, 7798, 8150, 8464, 8795, 9128, 9443, 9794, 10120, 10435,
    10789, 11127, 11474, 11810, 12133, 12451, 12799, 13113, 13444, 13766, 14097, 14422, 14773, 15113, 15448, 15769,
    16115, 16446, 16766, 17083, 17422, 17760, 18080, 18413, 18755, 19079, 19423, 19736, 20058, 20394, 20730, 21053,
    21430, 21774, 22108, 22440, 22749, 23097, 23462, 23833, 24129, 24453, 24794, 25090, 25444, 25813, 26154, 26454,
    26801, 27151, 27482, 27802, 28130, 28458, 28785, 29106, 29434, 29759, 30114, 30412, 30757, 31094, 31417, 31751,
    32092, 32440, 32745, 33066, 33391, 33710, 34027, 34365, 34702, 35043, 35360, 35684, 36031, 36357, 36678, 37073,
    37378, 37713, 38041, 38373, 38714, 39052, 39367, 39688, 40012, 40344, 40657, 41001, 41329, 41656, 41975, 42308,
  ], END = 42638;
  const picture = document.querySelector('#sheet picture');
  const $ = (id) => document.getElementById(id);
  const box = $('player'), sheet = document.createElement('div'), play = $('p-play'), say = $('p-say'), seek = $('p-seek'), clock = $('p-clock');
  const loopThis = $('p-loop'), looped = $('p-looped'), less = $('p-less'), more = $('p-more'), bars = $('p-bars');
  const marks = document.createElement('div');
  marks.className = 'marks';
  const line = document.createElement('div');
  line.className = 'line';

  $('sheet').append(sheet);

  const api = new alphaTab.AlphaTabApi(sheet, {
    core: { scriptFile: new URL(`${here}alphaTab.min.js`, location.href).href, smuflFontSources: new Map([[alphaTab.FontFileFormat.Woff2, new URL(`${here}Bravura.woff2`, location.href).href]]), enableLazyLoading: false },
    display: {
      scale: innerWidth < 760 ? 0.8 : 1.15,
      barsPerRow: innerWidth < 760 ? 2 : 4,
      resources: {
        mainGlyphColor: '#f4f2f0', secondaryGlyphColor: '#f4f2f066', staffLineColor: '#5a5862', barSeparatorColor: '#5a5862',
        barNumberColor: '#8d8a96', scoreInfoColor: '#f4f2f0', tablatureFont: '600 13px Inter, sans-serif', barNumberFont: '400 11px Inter, sans-serif', markerFont: '600 14px Inter, sans-serif', effectFont: '400 12px Inter, sans-serif',
      },
    },
    notation: { elements: new Map(['ScoreTitle', 'ScoreSubTitle', 'ScoreArtist', 'ScoreAlbum', 'ScoreWords', 'ScoreMusic', 'ScoreCopyright', 'GuitarTuning', 'TrackNames', 'EffectDynamics'].map((k) => [alphaTab.NotationElement[k], false])) },
    player: { playerMode: 'EnabledBackingTrack', enableUserInteraction: false, enableElementHighlighting: false, scrollMode: 'Off' },
  });
  // Tab alone has stems and beams of its own. Under notes it doesn't need them.
  function view(name) {
    api.settings.display.staveProfile = { tab: alphaTab.StaveProfile.Tab, both: alphaTab.StaveProfile.ScoreTab, notes: alphaTab.StaveProfile.Score }[name];
    api.settings.notation.rhythmMode = alphaTab.TabRhythmMode[name === 'tab' ? 'ShowWithBars' : 'Hidden'];
    api.updateSettings();
  }
  for (const r of box.querySelectorAll('[name=p-view]')) {
    if (r.checked) view(r.value);
    r.addEventListener('change', () => {
      drop(false);
      view(r.value);
      if (score) api.render();
    });
  }
  let score = null, ready = false, wanted = true, playing = false, loop = null, dragging = false;

  let picking = null; // The bars being dragged over, before they become the loop.
  const show = () => {
    const wait = wanted && !ready, count = loop && loop[1] - loop[0] + 1, shown = picking || loop;
    play.classList.toggle('on', playing || wait);
    play.classList.toggle('wait', wait);
    play.setAttribute('aria-label', playing || wait ? 'Pause' : 'Play');
    seek.disabled = !ready;
    say.textContent = ready ? 'Tap a bar to go there. Hold one and drag to loop.' : wait ? 'Loading…' : 'Press play to start.';
    loopThis.hidden = !ready || !!loop;
    looped.hidden = !loop;
    if (loop) {
      bars.textContent = count === 1 ? '1 bar' : `${count} bars`;
      less.disabled = count === 1;
      more.disabled = loop[1] === score.masterBars.length - 1;
    }
    [...marks.children].forEach((b, i) => b.classList.toggle('in', !!shown && i >= shown[0] && i <= shown[1]));
  };

  const starts = (i) => score.masterBars[i].start;
  const ends = (i) => starts(i) + score.masterBars[i].calculateDuration();
  const barAt = (tick) => Math.max(0, score.masterBars.findLastIndex((bar) => bar.start <= tick));

  // As in the app, the loop stays when you go somewhere else. From before it, the song plays into it. From after it,
  // the song plays on to its end. alphaTab would go straight back to the loop, so it only hears of the loop when it's ahead.
  function go(tick) {
    const ahead = loop && tick < ends(loop[1]);
    if (ahead) {
      const range = new alphaTab.synth.PlaybackRange();
      range.startTick = starts(loop[0]);
      range.endTick = ends(loop[1]);
      api.playbackRange = range;
    } else api.playbackRange = null;
    api.isLooping = true;
    api.tickPosition = tick;
  }
  function setLoop(next, tick = api.tickPosition) {
    loop = next;
    go(tick);
    show();
  }
  function keep([a, z]) {
    const now = api.tickPosition;
    setLoop([a, z], now >= starts(a) && now < ends(z) ? now : starts(a));
  }
  loopThis.addEventListener('click', () => { const i = barAt(api.tickPosition); setLoop([i, i]); });
  less.addEventListener('click', () => setLoop([loop[0], loop[1] - 1]));
  more.addEventListener('click', () => setLoop([loop[0], loop[1] + 1]));
  $('p-stop').addEventListener('click', () => setLoop(null));

  // Each bar is a button laid over the score. Tapping one goes there. Holding one and dragging loops the bars in between.
  // A mouse can drag straight away. A finger holds first, as in the app, because moving at once scrolls the page.
  const HOLD_MS = 400, SLOP = 8, EDGE = 56;
  function mark() {
    marks.replaceChildren(...api.boundsLookup.staffSystems.flatMap((s) => s.bars).map((bar, i) => {
      const b = document.createElement('button'), r = bar.realBounds;
      b.style.cssText = `left:${r.x}px;top:${r.y}px;width:${r.w}px;height:${r.h}px`;
      b.setAttribute('aria-label', `Go to bar ${i + 1}`);
      b.addEventListener('click', () => { if (ready && !dragged) go(starts(i)); });
      return b;
    }));
    places = findPlaces();
    sheet.append(marks, line);
    draw();
    show();
  }
  // The line that follows the song. alphaTab has its own, but it moves in steps and trails the sound. This one is put where
  // the sound is on every frame.
  const STEP = 480, FRAME_MS = 16; // An eighth note in alphaTab's ticks, and how long a frame takes to be seen.
  let places = [], heard = null; // Where each eighth note is drawn, and where alphaTab last said the computer sound was.
  function findPlaces() {
    const all = [];
    api.boundsLookup.staffSystems.forEach((system, row) => {
      for (const bar of system.bars) {
        const { y, h, x, w } = bar.visualBounds;
        for (const beat of bar.bars[0].beats) all.push({ tick: beat.beat.absolutePlaybackStart, x: beat.onNotesX, end: x + w, y, h, row });
      }
    });
    // The line runs on to the next note, or to the end of the row.
    all.forEach((p, i) => { if (all[i + 1]?.row === p.row) p.end = all[i + 1].x; });
    return all;
  }
  // Browsers only move an audio element's currentTime on now and then, so a reading can be old. The newest one of the last
  // half second is the one that's furthest ahead of a steady clock, so the line goes by that.
  let readings = [], pace = 0;
  function songMs(audio) {
    const now = performance.now(), read = audio.currentTime * 1000, rate = audio.playbackRate;
    if (!playing || audio.paused) { readings = []; return read; }
    const ahead = read - now * rate, last = readings.at(-1);
    // It has jumped, as at the end of a loop, or changed speed.
    if (rate !== pace || (last && Math.abs(ahead - last.ahead) > 150)) readings = [];
    pace = rate;
    readings.push({ now, ahead });
    while (readings[0].now < now - 500) readings.shift();
    return Math.max(...readings.map((r) => r.ahead)) + (now + FRAME_MS) * rate;
  }
  function tickNow() {
    const audio = api.player.output?.audioElement, now = performance.now();
    if (audio) {
      const ms = songMs(audio);
      const i = Math.max(0, EIGHTHS.findLastIndex((start) => start <= ms));
      const next = EIGHTHS[i + 1] ?? END;
      return (i + Math.min(1, Math.max(0, (ms - EIGHTHS[i]) / (next - EIGHTHS[i])))) * STEP;
    }
    if (!heard) return api.tickPosition;
    return heard.tick + (playing ? Math.min(now - heard.when, 200) + FRAME_MS : 0) * score.tempo * 960 / 60000 * api.playbackSpeed;
  }
  // The score can be taller than the screen, so the page moves to the next row, but only for someone who can see this one.
  let row = 0;
  function reach(next, last) {
    const top = 64, bottom = box.querySelector('.deck').getBoundingClientRect().top - 8, all = sheet.getBoundingClientRect().top;
    const sees = (p) => p && all + p.y + p.h > top && all + p.y < bottom;
    if (!sees(last)) return;
    if (all + next.y < top || all + next.y + next.h > bottom) scrollBy({ top: all + next.y - top - 24 });
  }
  function draw() {
    if (!places.length) return;
    let tick = ready ? tickNow() : 0;
    // It mustn't show past the end of a loop while the sound goes back.
    const range = api.playbackRange;
    if (range && playing && tick >= range.endTick) tick = range.endTick - 1;
    const p = places[Math.max(0, places.findLastIndex((place) => place.tick <= tick))];
    const x = p.x + (p.end - p.x) * Math.min(1, Math.max(0, tick - p.tick) / STEP);
    if (p.row !== row) {
      if (playing && !press) reach(p, places.find((place) => place.row === row));
      row = p.row;
    }
    line.style.height = `${p.h}px`;
    line.style.transform = `translate(${x}px, ${p.y}px)`;
  }
  function follow() {
    draw();
    if (playing) requestAnimationFrame(follow);
  }

  // The bar under a point, or the nearest one. Lines count first, so that dragging past the end of a line stays on it.
  function barNear(x, y) {
    const off = (v, from, to) => Math.max(from - v, 0, v - to);
    let best = 0, least = Infinity;
    [...marks.children].forEach((b, i) => {
      const r = b.getBoundingClientRect(), far = off(y, r.top, r.bottom) * 1000 + off(x, r.left, r.right);
      if (far < least) [best, least] = [i, far];
    });
    return best;
  }
  let press = null, dragged = false;
  function drag() {
    const i = barNear(press.x, press.y), next = [Math.min(i, press.bar), Math.max(i, press.bar)];
    if (picking && picking[0] === next[0] && picking[1] === next[1]) return;
    if (press.touch) navigator.vibrate?.(picking ? 5 : 15);
    picking = next;
    show();
  }
  function hold() {
    if (!press || picking) return;
    clearTimeout(press.timer);
    dragged = true;
    marks.setPointerCapture(press.id);
    drag();
    // Near the top or bottom of the screen, the page moves to reach more bars.
    const step = () => {
      if (!press) return;
      const top = 56 + EDGE, bottom = box.querySelector('.deck').getBoundingClientRect().top - EDGE;
      const over = press.y < top ? press.y - top : Math.max(0, press.y - bottom), all = marks.getBoundingClientRect();
      if ((over < 0 && all.top < top) || (over > 0 && all.bottom > bottom + EDGE)) {
        scrollBy({ top: Math.max(-EDGE, Math.min(EDGE, over)) / 8, behavior: 'instant' });
        drag();
      }
      requestAnimationFrame(step);
    };
    requestAnimationFrame(step);
  }
  function drop(kept) {
    if (!press) return;
    clearTimeout(press.timer);
    press = null;
    const bars = picking;
    picking = null;
    if (bars && kept) keep(bars);
    else show();
  }
  marks.addEventListener('pointerdown', (e) => {
    dragged = false;
    if (!ready || !e.isPrimary || e.button) return;
    press = { id: e.pointerId, bar: barNear(e.clientX, e.clientY), x: e.clientX, y: e.clientY, fromX: e.clientX, fromY: e.clientY, touch: e.pointerType !== 'mouse' };
    press.timer = setTimeout(hold, HOLD_MS);
  });
  addEventListener('pointermove', (e) => {
    if (e.pointerId !== press?.id) return;
    [press.x, press.y] = [e.clientX, e.clientY];
    if (picking) return drag();
    if (Math.hypot(e.clientX - press.fromX, e.clientY - press.fromY) < SLOP) return;
    if (press.touch) drop(false);
    else hold();
  });
  addEventListener('pointerup', (e) => { if (e.pointerId === press?.id) drop(true); });
  addEventListener('pointercancel', (e) => { if (e.pointerId === press?.id) drop(false); });
  addEventListener('keydown', (e) => { if (e.key === 'Escape') drop(false); });
  // Once a finger has picked a bar up, the page mustn't scroll with it or open a menu.
  marks.addEventListener('touchmove', (e) => { if (picking) e.preventDefault(); }, { passive: false });
  marks.addEventListener('contextmenu', (e) => { if (press?.touch) e.preventDefault(); });

  play.addEventListener('click', () => {
    if (!ready) { wanted = !wanted; return show(); }
    api.playPause();
  });
  const time = (ms) => `${Math.floor(ms / 60000)}:${String(Math.floor(ms / 1000) % 60).padStart(2, '0')}`;
  api.playerPositionChanged.on((e) => {
    heard = { tick: e.currentTick, when: performance.now() };
    if (!playing) draw();
    // Back at the start of the song, so the loop is ahead again.
    if (loop && !api.playbackRange && e.currentTick < ends(loop[1])) go(e.currentTick);
    if (dragging) return;
    seek.max = e.endTick;
    seek.value = e.currentTick;
    seek.style.setProperty('--at', `${e.currentTick / e.endTick * 100}%`);
    // alphaTab's time is stretched by the speed. This is the place in the song.
    clock.textContent = time(e.currentTime * api.playbackSpeed);
    seek.setAttribute('aria-valuetext', clock.textContent);
  });
  seek.addEventListener('input', () => { dragging = true; seek.style.setProperty('--at', `${seek.value / seek.max * 100}%`); });
  seek.addEventListener('change', () => {
    dragging = false;
    go(+seek.value);
  });
  for (const r of box.querySelectorAll('[name=p-speed]')) r.addEventListener('change', () => { api.playbackSpeed = r.value / 100; });
  for (const r of box.querySelectorAll('[name=p-sound]')) r.addEventListener('change', () => {
    wanted = playing;
    ready = false;
    const was = api.tickPosition, speed = api.playbackSpeed, kept = loop;
    api.pause();
    api.settings.player.playerMode = r.value === 'synth' ? alphaTab.PlayerMode.EnabledSynthesizer : alphaTab.PlayerMode.EnabledBackingTrack;
    again = () => { api.playbackSpeed = speed; setLoop(kept, was); };
    api.updateSettings();
    api.loadMidiForScore();
    needSounds();
    show();
  });
  let again = null;
  function needSounds() {
    if (api.actualPlayerMode === alphaTab.PlayerMode.EnabledSynthesizer) api.loadSoundFontFromUrl(`${here}sonivox.sf3`, false);
  }

  api.playerReady.on(async () => {
    // alphaTab says it's ready before it has handed the recording to the browser, and playing it that early does nothing.
    const audio = api.player.output?.audioElement;
    if (audio) while (audio.readyState < 3) await new Promise((done) => setTimeout(done, 30));
    ready = true;
    again?.();
    again = null;
    api.isLooping = true;
    if (wanted) api.play();
    wanted = false;
    show();
  });
  api.playerStateChanged.on((e) => {
    const was = playing;
    playing = e.state === 1;
    if (playing && !was) requestAnimationFrame(follow);
    if (playing) document.dispatchEvent(new CustomEvent('sound', { detail: play }));
    show();
  });
  document.addEventListener('sound', (e) => { if (e.detail !== play) api.pause(); }); // The loop at the top has started.
  api.postRenderFinished.on(() => { picture.remove(); mark(); });
  api.error.on((e) => { console.error(e); say.textContent = 'Your browser can’t play this.'; });
  document.addEventListener('visibilitychange', () => { if (document.hidden) api.pause(); });

  (async () => {
    show();
    const get = async (file) => {
      const answer = await fetch(here + file);
      if (!answer.ok) throw Error(`${file}: ${answer.status}`);
      return new Uint8Array(await answer.arrayBuffer());
    };
    const [tab, recording] = await Promise.all(['canon.alphatex', 'canon.mp3'].map(get));
    score = alphaTab.importer.ScoreLoader.loadAlphaTex(new TextDecoder().decode(tab), api.settings);
    score.backingTrack = new alphaTab.model.BackingTrack();
    score.backingTrack.rawAudioFile = recording;
    score.applyFlatSyncPoints(EIGHTHS.map((ms, i) => ({ barIndex: i >> 3, barPosition: i % 8 / 8, barOccurence: 0, millisecondOffset: ms })));
    api.renderScore(score, [0]);
    needSounds();
  })().catch((e) => { console.error(e); say.textContent = 'That didn’t load. Check your connection and reload the page.'; });
}

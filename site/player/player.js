// The score player. page.js loads this, and alphaTab with it, once someone asks for the player.
{
  const here = 'player/';
  // When each half bar starts in the recording, in milliseconds. The player isn't a machine, so they aren't quite even.
  const HALVES = [30, 1400, 2758, 4056, 5396, 6781, 8151, 9443, 10789, 12133, 13445, 14774, 16115, 17424, 18757, 20060, 21430, 22751, 24135, 25447, 26802, 28132, 29435, 30758, 32094, 33391, 34703, 36032, 37379, 38714, 40012, 41329];
  const picture = document.querySelector('#sheet picture');
  const $ = (id) => document.getElementById(id);
  const box = $('player'), sheet = document.createElement('div'), play = $('p-play'), say = $('p-say'), seek = $('p-seek'), clock = $('p-clock');
  const loopThis = $('p-loop'), looped = $('p-looped'), less = $('p-less'), more = $('p-more'), bars = $('p-bars');
  const marks = document.createElement('div');
  marks.className = 'marks';

  $('sheet').append(sheet);

  const api = new alphaTab.AlphaTabApi(sheet, {
    core: { scriptFile: new URL(`${here}alphaTab.min.js`, location.href).href, smuflFontSources: new Map([[alphaTab.FontFileFormat.Woff2, new URL(`${here}Bravura.woff2`, location.href).href]]), enableLazyLoading: false },
    display: {
      staveProfile: 'Tab',
      scale: innerWidth < 760 ? 0.8 : 1.15,
      barsPerRow: innerWidth < 760 ? 2 : 4,
      resources: {
        mainGlyphColor: '#f4f2f0', secondaryGlyphColor: '#f4f2f066', staffLineColor: '#5a5862', barSeparatorColor: '#5a5862',
        barNumberColor: '#8d8a96', scoreInfoColor: '#f4f2f0', tablatureFont: '600 13px Inter, sans-serif', barNumberFont: '400 11px Inter, sans-serif', markerFont: '600 14px Inter, sans-serif', effectFont: '400 12px Inter, sans-serif',
      },
    },
    notation: { rhythmMode: 'ShowWithBars', elements: new Map(['ScoreTitle', 'ScoreSubTitle', 'ScoreArtist', 'ScoreAlbum', 'ScoreWords', 'ScoreMusic', 'ScoreCopyright', 'GuitarTuning', 'TrackNames', 'EffectDynamics'].map((k) => [alphaTab.NotationElement[k], false])) },
    player: { playerMode: 'EnabledBackingTrack', enableUserInteraction: false, enableElementHighlighting: false, scrollMode: 'Off' },
  });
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
    sheet.append(marks);
    show();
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
    playing = e.state === 1;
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
    score.applyFlatSyncPoints(HALVES.map((ms, i) => ({ barIndex: i >> 1, barPosition: i % 2 / 2, barOccurence: 0, millisecondOffset: ms })));
    api.renderScore(score, [0]);
    needSounds();
  })().catch((e) => { console.error(e); say.textContent = 'That didn’t load. Check your connection and reload the page.'; });
}

// The score player. page.js loads this, and alphaTab with it, once someone asks for the player.
{
  const here = 'player/';
  // When each half bar starts in the recording, in milliseconds. The player isn't a machine, so they aren't quite even.
  const HALVES = [30, 1400, 2758, 4056, 5396, 6781, 8151, 9443, 10789, 12133, 13445, 14774, 16115, 17424, 18757, 20060, 21430, 22751, 24135, 25447, 26802, 28132, 29435, 30758, 32094, 33391, 34703, 36032, 37379, 38714, 40012, 41329];
  const picture = document.querySelector('#sheet picture');
  const $ = (id) => document.getElementById(id);
  const box = $('player'), sheet = document.createElement('div'), play = $('p-play'), say = $('p-say'), all = $('p-all'), seek = $('p-seek'), clock = $('p-clock');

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

  const status = () => {
    if (!ready) return wanted ? 'Loading…' : 'Press play to start.';
    if (!loop) return 'Tap a bar to loop it.';
    return loop[0] === loop[1] ? `Looping bar ${loop[0] + 1}. Tap another bar to loop up to it.` : `Looping bars ${loop[0] + 1} to ${loop[1] + 1}.`;
  };
  const show = () => {
    play.classList.toggle('on', playing || (wanted && !ready));
    play.classList.toggle('wait', wanted && !ready);
    play.setAttribute('aria-label', playing || (wanted && !ready) ? 'Pause' : 'Play');
    seek.disabled = !ready;
    say.textContent = status();
    all.hidden = !loop;
    for (const [i, b] of [...marks.children].entries()) b.setAttribute('aria-pressed', !!loop && i >= loop[0] && i <= loop[1]);
  };

  // Each bar is a button laid over the score, so that it works by touch and keyboard as well as by mouse.
  const marks = document.createElement('div');
  marks.className = 'marks';
  function mark() {
    const bars = api.boundsLookup.staffSystems.flatMap((s) => s.bars);
    marks.replaceChildren(...bars.map((bar, i) => {
      const b = document.createElement('button'), r = bar.realBounds;
      b.style.cssText = `left:${r.x}px;top:${r.y}px;width:${r.w}px;height:${r.h}px`;
      b.setAttribute('aria-label', `Bar ${i + 1}`);
      b.addEventListener('click', () => pick(i));
      return b;
    }));
    sheet.append(marks);
    show();
  }
  const starts = (i) => score.masterBars[i].start;
  const ends = (i) => starts(i) + score.masterBars[i].calculateDuration();
  function setLoop(next) {
    loop = next;
    api.playbackRange = null;
    if (loop) {
      const range = new alphaTab.synth.PlaybackRange();
      range.startTick = starts(loop[0]);
      range.endTick = ends(loop[1]);
      const at = api.tickPosition;
      api.playbackRange = range;
      if (at < range.startTick || at >= range.endTick) api.tickPosition = range.startTick;
    }
    api.isLooping = true;
    show();
  }
  function pick(i) {
    const inside = loop && i >= loop[0] && i <= loop[1];
    if (loop && loop[0] === loop[1] && inside) return setLoop(null);
    setLoop(!loop || inside ? [i, i] : [Math.min(i, loop[0]), Math.max(i, loop[1])]);
  }
  all.addEventListener('click', () => setLoop(null));

  play.addEventListener('click', () => {
    if (!ready) { wanted = !wanted; return show(); }
    api.playPause();
  });
  const time = (ms) => `${Math.floor(ms / 60000)}:${String(Math.floor(ms / 1000) % 60).padStart(2, '0')}`;
  api.playerPositionChanged.on((e) => {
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
    const t = +seek.value;
    if (loop && (t < starts(loop[0]) || t >= ends(loop[1]))) setLoop(null);
    api.tickPosition = t;
  });
  for (const r of box.querySelectorAll('[name=p-speed]')) r.addEventListener('change', () => { api.playbackSpeed = r.value / 100; });
  for (const r of box.querySelectorAll('[name=p-sound]')) r.addEventListener('change', () => {
    wanted = playing;
    ready = false;
    const was = api.tickPosition, speed = api.playbackSpeed, kept = loop;
    api.pause();
    api.settings.player.playerMode = r.value === 'synth' ? alphaTab.PlayerMode.EnabledSynthesizer : alphaTab.PlayerMode.EnabledBackingTrack;
    again = () => { api.playbackSpeed = speed; setLoop(kept); api.tickPosition = was; };
    api.updateSettings();
    api.loadMidiForScore();
    needSounds();
    show();
  });
  let again = null, sounds = false;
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

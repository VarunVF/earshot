// The bar gets slimmer once the page has moved. "#top" needs no id: browsers take it to mean the top of the page.
{
  const bar = document.querySelector('.bar');
  const slim = () => bar.classList.toggle('top', !bar.classList.toggle('slim', scrollY > 24));
  addEventListener('scroll', slim, { passive: true });
  slim();
}

// The practice loop: four bars of "Harbour Steps", the app's own test song. A step is an eighth note, and a beat is two.
{
  const TEMPO = 116;
  const STEPS = 32;
  const OPEN = [64, 59, 55, 50, 45, 40]; // MIDI notes of the open strings, high E first.
  const $ = (id) => document.getElementById(id);
  const tab = $('tab');
  const systems = [...tab.querySelectorAll('.system')];
  const regions = systems.map((s) => s.querySelector('.region'));
  const notes = [...tab.querySelectorAll('.measure span')];
  const midi = notes.map((n) => OPEN[+n.style.getPropertyValue('--s')] + +n.textContent);
  const head = tab.querySelector('.head');
  const from = $('from'), to = $('to'), play = $('play'), say = $('say');

  let loop = [0, 16];
  let speed = 100;
  let sound = null; // The AudioContext, made on the first press.
  let latency = 0; // How far what you hear is behind the sound's own clock.
  let playing = false;
  let starting = null; // The start that's waiting for the sound, so that a second press can call it off.
  let timer = 0;
  let next = null; // The step to schedule next, and when.
  let heard = []; // What's been scheduled, for drawing the playhead.
  let repeats = 0;
  let lit = null;

  // On a phone the four bars wrap onto two lines, so places are worked out from where each line is.
  let box = [];
  const measure = () => {
    const at = tab.getBoundingClientRect();
    box = systems.map((s) => {
      const r = s.getBoundingClientRect();
      return { x: r.left - at.left, y: r.top - at.top, w: r.width, h: r.height };
    });
    draw();
  };
  const place = (step, isEnd) => {
    const line = step > 16 || (step === 16 && !isEnd) ? 1 : 0;
    const b = box[line];
    return `translate(${b.x + (step - line * 16) / 16 * b.w}px, ${b.y}px)`;
  };
  const beatAt = (e) => {
    const at = tab.getBoundingClientRect();
    const x = e.clientX - at.left, y = e.clientY - at.top;
    const off = (v, start, size) => Math.max(start - v, 0, v - start - size);
    const line = box.map((b) => off(x, b.x, b.w) + off(y, b.y, b.h)).reduce((best, d, i, all) => (d < all[best] ? i : best), 0);
    const b = box[line];
    return line * 8 + Math.round(Math.min(1, Math.max(0, (x - b.x) / b.w)) * 8);
  };

  const words = (beat) => `bar ${Math.floor(beat / 4) + 1}, beat ${beat % 4 + 1}`;
  function draw() {
    regions.forEach((r, i) => {
      const a = Math.max(loop[0], i * 16), z = Math.min(loop[1], i * 16 + 16);
      r.hidden = z <= a;
      r.style.left = `${(a - i * 16) / 16 * 100}%`;
      r.style.width = `${(z - a) / 16 * 100}%`;
    });
    notes.forEach((n, i) => n.classList.toggle('in', i >= loop[0] && i < loop[1]));
    from.style.transform = place(loop[0], false);
    to.style.transform = place(loop[1], true);
    from.setAttribute('aria-valuenow', loop[0] / 2);
    to.setAttribute('aria-valuenow', loop[1] / 2);
    from.setAttribute('aria-valuetext', words(loop[0] / 2));
    to.setAttribute('aria-valuetext', `end of ${words(loop[1] / 2 - 1)}`);
    if (!playing) head.style.transform = place(loop[0], false);
  }
  function setLoop(a, z) {
    if (a === loop[0] && z === loop[1]) return;
    loop = [a, z];
    repeats = 0;
    draw();
  }

  // A plucked string (Karplus-Strong): a burst of noise going round a delay as long as one wave of the note.
  function pluck(note) {
    const rate = 44100, hz = 440 * 2 ** ((note - 69) / 12);
    const buffer = new AudioBuffer({ length: rate * 1.8, sampleRate: rate }), out = buffer.getChannelData(0);
    const wave = rate / hz - 0.5, whole = Math.floor(wave), part = wave - whole;
    let last = 0;
    for (let i = 0; i < out.length; i++) {
      if (i <= whole) out[i] = last = last * 0.45 + (Math.random() * 2 - 1) * 0.55;
      else {
        const a = out[i - whole] * (1 - part) + (out[i - whole - 1] || 0) * part;
        const b = (out[i - whole - 1] || 0) * (1 - part) + (out[i - whole - 2] || 0) * part;
        out[i] = (a + b) * 0.4985;
      }
    }
    for (let i = 0; i < 2000; i++) out[out.length - 1 - i] *= i / 2000;
    return buffer;
  }
  // They take a moment to make, so that's done one at a time once the page has loaded, not when play is pressed.
  const plucks = new Map();
  const pitches = [...new Set(midi)];
  const breathe = (ms = 0) => new Promise((done) => setTimeout(done, ms));
  async function tune() {
    for (const n of pitches) {
      if (plucks.has(n)) continue;
      plucks.set(n, pluck(n));
      await breathe();
    }
  }
  let ringing = new Set();
  function sing(step, when, long) {
    const source = sound.createBufferSource(), gain = sound.createGain();
    source.buffer = plucks.get(midi[step]);
    gain.gain.setValueAtTime(step % 8 === 0 ? 0.38 : 0.265, when); // About as loud as the score player further down.
    gain.gain.setTargetAtTime(0, when + long * 4, 0.12); // Strings ring over each other, as in an arpeggio.
    source.connect(gain).connect(sound.destination);
    source.start(when);
    source.stop(when + long * 4 + 0.8);
    ringing.add(gain);
    source.onended = () => ringing.delete(gain);
  }

  function schedule() {
    while (next.when < sound.currentTime + 0.12) {
      if (next.step >= loop[1] || next.step < loop[0]) {
        if (next.step === loop[1]) repeats++;
        next.step = loop[0];
        latency = sound.outputLatency || 0;
      }
      const long = 60 / TEMPO / 2 / (speed / 100);
      sing(next.step, next.when, long);
      heard.push({ step: next.step, when: next.when, long, repeats });
      next = { step: next.step + 1, when: next.when + long };
    }
  }
  function frame() {
    if (!playing) return;
    const now = sound.currentTime - latency;
    while (heard.length > 1 && heard[1].when <= now) heard.shift();
    const h = heard[0];
    if (h && h.when <= now) {
      head.style.transform = place(Math.min(h.step + (now - h.when) / h.long, h.step + 0.999), false);
      if (lit !== notes[h.step] || h.fresh === undefined) {
        lit?.classList.remove('now');
        lit = notes[h.step];
        lit.classList.add('now');
        h.fresh = false;
      }
      const text = h.repeats ? `Repeat ${h.repeats + 1}` : 'Looping. Try it slower.';
      if (say.textContent !== text) say.textContent = text;
    }
    requestAnimationFrame(frame);
  }

  // Opening the sound can take a browser seconds the first time, Firefox above all, so the button answers first.
  async function start() {
    document.dispatchEvent(new CustomEvent('sound', { detail: play }));
    const mine = starting = {};
    play.classList.add('on', 'wait');
    play.setAttribute('aria-label', 'Stop');
    say.textContent = 'Starting the sound…';
    await breathe(30); // Long enough for that to be drawn.
    if (starting !== mine) return;
    sound ??= new AudioContext();
    await Promise.all([sound.resume(), tune()]);
    if (starting !== mine) return;
    starting = null;
    playing = true;
    repeats = 0;
    heard = [];
    latency = sound.outputLatency || 0;
    next = { step: loop[0], when: sound.currentTime + 0.08 };
    play.classList.remove('wait');
    say.setAttribute('aria-live', 'off'); // Or every repeat would be read out over the music.
    schedule();
    timer = setInterval(schedule, 25);
    requestAnimationFrame(frame);
  }
  function stop() {
    if (!playing && !starting) return;
    playing = false;
    starting = null;
    clearInterval(timer);
    for (const gain of ringing) {
      gain.gain.cancelScheduledValues(0);
      gain.gain.setTargetAtTime(0, sound.currentTime, 0.03);
    }
    lit?.classList.remove('now');
    lit = null;
    play.classList.remove('on', 'wait');
    play.setAttribute('aria-label', 'Play the loop');
    say.textContent = 'Tap a bar to loop it, or drag the ends.';
    draw();
  }

  play.addEventListener('click', () => {
    if (playing || starting) return stop();
    start().catch(() => {
      stop();
      say.textContent = 'Your browser can’t play this.';
    });
  });
  document.addEventListener('visibilitychange', () => { if (document.hidden) stop(); });
  document.addEventListener('sound', (e) => { if (e.detail !== play) stop(); }); // The score player has started.
  document.querySelectorAll('[name=speed]').forEach((r) => {
    if (r.checked) speed = +r.value; // Browsers may keep the choice when the page is reloaded.
    r.addEventListener('change', () => { speed = +r.value; });
  });

  tab.addEventListener('click', (e) => {
    if (e.target.closest('.grip')) return;
    const bars = [...tab.querySelectorAll('.measure')];
    const bar = bars.indexOf(e.target.closest('.measure'));
    if (bar >= 0) setLoop(bar * 8, bar * 8 + 8);
  });
  for (const grip of [from, to]) {
    const move = (beat) => {
      if (grip === from) setLoop(Math.max(0, Math.min(beat * 2, loop[1] - 2)), loop[1]);
      else setLoop(loop[0], Math.min(STEPS, Math.max(beat * 2, loop[0] + 2)));
    };
    grip.addEventListener('pointerdown', (e) => { grip.setPointerCapture(e.pointerId); });
    grip.addEventListener('pointermove', (e) => { if (grip.hasPointerCapture(e.pointerId)) move(beatAt(e)); });
    grip.addEventListener('keydown', (e) => {
      const by = { ArrowLeft: -1, ArrowDown: -1, ArrowRight: 1, ArrowUp: 1, PageDown: -4, PageUp: 4, Home: -16, End: 16 }[e.key];
      if (!by) return;
      e.preventDefault();
      move(loop[grip === from ? 0 : 1] / 2 + by);
    });
  }

  from.setAttribute('aria-valuemax', 15);
  to.setAttribute('aria-valuemin', 1);
  for (const el of [head, from, to, document.querySelector('.controls')]) el.hidden = false;
  new ResizeObserver(measure).observe(tab);
  measure();
  if (document.readyState === 'complete') tune();
  else addEventListener('load', tune);
}

// The score player further down. It's a big download, so nothing of it is fetched until someone presses play.
{
  const deck = document.querySelector('.deck'), play = document.getElementById('p-play'), say = document.getElementById('p-say');
  deck.hidden = false;
  const add = (src) => new Promise((done, failed) => {
    document.head.append(Object.assign(document.createElement('script'), { src, onload: done, onerror: failed }));
  });
  play.addEventListener('click', async () => {
    play.classList.add('on', 'wait');
    say.textContent = 'Loading…';
    try {
      await add('player/alphaTab.min.js');
      await add('player/player.js');
    } catch {
      play.classList.remove('on', 'wait');
      say.textContent = 'That didn’t load. Check your connection and reload the page.';
    }
  }, { once: true });
}

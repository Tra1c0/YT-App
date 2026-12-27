/* Draws the day as a record. Angle is time within the four-bar loop (one turn per loop), every ring
   is one finished activity, and the marks are the notes that are played. */
(function (root) {
  'use strict';

  const TAU = Math.PI * 2;
  const NEEDLE = -Math.PI / 5; // where the pickup sits, up and to the right
  const LABEL = 0.31;
  const INNER = 0.36;
  const OUTER = 0.955;

  function disc(canvas, size) {
    const dpr = Math.min(3, root.devicePixelRatio || 1);
    const px = Math.round(size * dpr);
    if (canvas.width !== px || canvas.height !== px) {
      canvas.width = px;
      canvas.height = px;
    }
    const g = canvas.getContext('2d');
    g.setTransform(dpr, 0, 0, dpr, 0, 0);
    g.clearRect(0, 0, size, size);
    return g;
  }

  function wax(g, c, r) {
    g.fillStyle = '#09070f';
    g.beginPath();
    g.arc(c, c, r, 0, TAU);
    g.fill();
    g.lineWidth = 0.6;
    for (let k = INNER; k < OUTER; k += 0.018) {
      g.strokeStyle = 'rgba(200,192,255,0.07)';
      g.beginPath();
      g.arc(c, c, r * k, 0, TAU);
      g.stroke();
    }
    g.strokeStyle = 'rgba(200,192,255,0.22)';
    g.lineWidth = 1;
    g.beginPath();
    g.arc(c, c, r - 0.5, 0, TAU);
    g.stroke();
  }

  /* Light on vinyl stays put while the disc turns underneath. */
  function sheen(g, c, r) {
    if (!g.createConicGradient) return;
    const grad = g.createConicGradient(-0.9, c, c);
    const stops = [[0, 0], [0.07, 0.11], [0.14, 0], [0.5, 0], [0.57, 0.09], [0.64, 0], [1, 0]];
    for (const [at, a] of stops) grad.addColorStop(at, `rgba(210,205,255,${a})`);
    g.fillStyle = grad;
    g.beginPath();
    g.arc(c, c, r * OUTER, 0, TAU);
    g.arc(c, c, r * INNER, TAU, 0, true);
    g.fill();
  }

  function hexA(hex, a) {
    const n = parseInt(hex.slice(1), 16);
    return `rgba(${n >> 16},${(n >> 8) & 255},${n & 255},${a})`;
  }

  function band(g, c, r, b, index, count, phase, reveal, ghost) {
    const slots = Math.max(3, count);
    const width = (OUTER - INNER) / slots;
    const r0 = r * (INNER + index * width + width * 0.08);
    const r1 = r * (INNER + (index + 1) * width - width * 0.08);
    const mid = (r0 + r1) / 2;
    const span = r1 - r0;
    const turn = phase === null ? 0 : phase;
    const shown = reveal * TAU;
    const start = NEEDLE - turn * TAU;

    g.strokeStyle = hexA(b.ink, 0.1 + 0.1 * b.strength);
    g.lineWidth = span;
    g.beginPath();
    g.arc(c, c, mid, start, start + shown);
    g.stroke();

    g.lineCap = 'round';
    for (const n of b.notes) {
      const cut = n.at <= reveal;
      if (!cut && !ghost) continue;
      const lit = b.live !== false && phase !== null && ((phase - n.at + 1) % 1) < Math.max(n.len, 0.025);
      const radius = r0 + span * (0.12 + 0.76 * n.height);
      const thick = Math.max(1.3, span * (n.kind === 'hat' || n.kind === 'click' ? 0.09 : n.kind === 'kick' ? 0.3 : 0.18) * (0.5 + n.vel * 0.5));
      const a0 = start + n.at * TAU;
      const long = n.kind === 'hat' ? 0.004 : Math.max(0.008, n.len * 0.82);
      g.strokeStyle = lit ? '#ffffff' : hexA(b.ink, cut ? 0.5 + 0.5 * b.strength : 0.2);
      g.lineWidth = lit ? thick * 1.35 : thick;
      if (lit) {
        g.shadowColor = b.ink;
        g.shadowBlur = 12;
      }
      g.beginPath();
      g.arc(c, c, radius, a0, a0 + long * TAU);
      g.stroke();
      g.shadowBlur = 0;
    }
    g.lineCap = 'butt';
  }

  function label(g, c, r, text, phase) {
    const lr = r * LABEL;
    g.save();
    g.translate(c, c);
    g.rotate(phase === null ? 0 : -phase * TAU);
    g.fillStyle = '#f2eefc';
    g.beginPath();
    g.arc(0, 0, lr, 0, TAU);
    g.fill();
    g.strokeStyle = '#ffc94a';
    g.lineWidth = Math.max(2, lr * 0.09);
    g.beginPath();
    g.arc(0, 0, lr * 0.86, 0, TAU);
    g.stroke();
    if (text && lr > 18) {
      g.fillStyle = '#17133a';
      g.textAlign = 'center';
      g.textBaseline = 'middle';
      g.font = `900 ${Math.round(lr * 0.62)}px "Big Shoulders Display", "Arial Narrow", sans-serif`;
      g.fillText(text.big, 0, -lr * 0.34);
      g.font = `700 ${Math.max(9, Math.round(lr * 0.19))}px "Atkinson Hyperlegible", sans-serif`;
      g.fillText(text.small, 0, lr * 0.38);
    }
    g.fillStyle = '#09070f';
    g.beginPath();
    g.arc(0, 0, Math.max(1.5, lr * 0.07), 0, TAU);
    g.fill();
    g.restore();
  }

  function arm(g, c, r, down) {
    const tip = { x: c + Math.cos(NEEDLE) * r * (down ? 0.82 : 1.04), y: c + Math.sin(NEEDLE) * r * (down ? 0.82 : 1.04) };
    const pivot = { x: c + r * 0.95, y: c - r * 0.93 };
    g.strokeStyle = '#cfcaf0';
    g.lineWidth = Math.max(2, r * 0.022);
    g.lineCap = 'round';
    g.lineJoin = 'round';
    g.beginPath();
    g.moveTo(pivot.x, pivot.y);
    g.lineTo(pivot.x - r * 0.04, pivot.y + r * 0.22);
    g.lineTo(tip.x, tip.y);
    g.stroke();
    g.fillStyle = '#cfcaf0';
    g.beginPath();
    g.arc(pivot.x, pivot.y, r * 0.06, 0, TAU);
    g.fill();
    g.fillStyle = '#ffc94a';
    g.beginPath();
    g.arc(tip.x, tip.y, Math.max(2.5, r * 0.035), 0, TAU);
    g.fill();
    g.lineCap = 'butt';
  }

  /* opts: size (css px), bands, phase (0..1 while playing, else null), label, arm, reveal (0..1 for the newest ring), ghost (preview what is not cut yet) */
  function draw(canvas, opts) {
    const size = opts.size;
    const g = disc(canvas, size);
    const c = size / 2;
    const r = size / 2 - 1;
    const bands = opts.bands || [];
    wax(g, c, r);
    const count = bands.length;
    bands.forEach((b, i) => band(g, c, r, b, i, count, opts.phase, i === count - 1 && opts.reveal !== undefined ? opts.reveal : 1, opts.ghost));
    sheen(g, c, r);
    label(g, c, r, opts.label, opts.phase);
    if (opts.arm !== undefined) arm(g, c, r, opts.arm);
  }

  root.AuftaktRecord = { draw };
})(typeof window !== 'undefined' ? window : globalThis);

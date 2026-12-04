/* A 540 × 960 album sleeve. The print and screen use the same drawing. */
globalThis.RecapPoster = (() => {
  const TAU = Math.PI * 2;
  // Paper, ink and two spot colours for each chapter.
  const editions = {
    cover: ['#271741', '#fff1d2', '#ff775a', '#e3ff75'],
    time: ['#d9efaa', '#182b35', '#3756d1', '#ff966f'],
    first: ['#ffbd91', '#321d39', '#ff5546', '#f3e5ac'],
    track: ['#1b3853', '#fff4d9', '#ff935e', '#afdeef'],
    artist: ['#f5a6bf', '#37203e', '#ae3a66', '#f8e689'],
    opener: ['#ffda67', '#2c304b', '#ff725a', '#4163b3'],
    pair: ['#ccd4ff', '#282652', '#7550d6', '#ff804d'],
    clock: ['#24203f', '#fcebd8', '#b599ff', '#f4be5f'],
    peak: ['#ff805f', '#30233b', '#822d67', '#ffd878'],
    return: ['#cbb5f2', '#33213a', '#e05255', '#fbe4b7'],
    finds: ['#166253', '#fff3ce', '#bef377', '#ff9869'],
    twilight: ['#392b63', '#fff1ce', '#fb9c86', '#b0c9ee'],
    album: ['#f3d9ac', '#423137', '#ed754c', '#5d8683'],
    seasons: ['#f4bca1', '#382333', '#9475d8', '#ce593e'],
    calendar: ['#e7e1ca', '#243c39', '#43836f', '#ea7757'],
    setlist: ['#332f66', '#fff1c8', '#fdb386', '#b2cf86'],
    final: ['#351d32', '#fff0d4', '#ff8960', '#e6c6ff']
  };
  const clamp = (n, min, max) => Math.min(max, Math.max(min, n));
  function mix(a, b, t) {
    const channel = (i) =>
      Math.round(parseInt(a.slice(i, i + 2), 16) * (1 - t) + parseInt(b.slice(i, i + 2), 16) * t);
    return 'rgb(' + [1, 3, 5].map(channel).join(',') + ')';
  }
  function font(ctx, size, weight = 700, serif = false) {
    ctx.font = weight + ' ' + size + 'px ' + (serif ? 'Georgia, serif' : 'RecapSans, Arial, sans-serif');
  }
  function words(ctx, text, width) {
    const lines = [];
    let line = '';
    for (const word of String(text).split(/\s+/)) {
      const next = line ? line + ' ' + word : word;
      if (line && ctx.measureText(next).width > width) {
        lines.push(line);
        line = '';
      }
      if (ctx.measureText(word).width <= width) {
        line = line ? line + ' ' + word : word;
        continue;
      }
      for (const ch of word) {
        if (line && ctx.measureText(line + ch).width > width) {
          lines.push(line);
          line = '';
        }
        line += ch;
      }
    }
    if (line) lines.push(line);
    return lines;
  }
  function fit(ctx, text, x, y, width, height, max, min, options = {}) {
    let size = max,
      lines,
      leading;
    for (; ; size -= 2) {
      font(ctx, size, options.weight || 750, options.serif);
      lines = words(ctx, text, width);
      leading = size * (options.leading || 1.05);
      if (lines.length * leading <= height || size <= min) break;
    }
    const limit = Math.max(1, Math.floor(height / leading));
    if (lines.length > limit) {
      lines = lines.slice(0, limit);
      let last = lines[limit - 1];
      while (last && ctx.measureText(last + '…').width > width) last = last.slice(0, -1);
      lines[limit - 1] = last + '…';
    }
    ctx.textBaseline = 'top';
    lines.forEach((s, i) => ctx.fillText(s, x, y + i * leading, width));
    return lines.length * leading;
  }
  function path(ctx, points, color) {
    ctx.fillStyle = color;
    ctx.beginPath();
    points.forEach(([x, y], i) => (i ? ctx.lineTo(x, y) : ctx.moveTo(x, y)));
    ctx.closePath();
    ctx.fill();
  }
  function circle(ctx, x, y, r, color) {
    ctx.fillStyle = color;
    ctx.beginPath();
    ctx.arc(x, y, r, 0, TAU);
    ctx.fill();
  }
  function line(ctx, x1, y1, x2, y2, color, width = 1) {
    ctx.strokeStyle = color;
    ctx.lineWidth = width;
    ctx.beginPath();
    ctx.moveTo(x1, y1);
    ctx.lineTo(x2, y2);
    ctx.stroke();
  }
  function disc(ctx, x, y, r, p, angle) {
    ctx.save();
    ctx.translate(x, y);
    ctx.rotate(angle);
    const shine = ctx.createLinearGradient(-r, -r, r, r);
    [
      [0, p[1]],
      [0.17, p[2]],
      [0.34, p[0]],
      [0.52, p[2]],
      [0.68, p[1]],
      [0.8, p[0]],
      [1, p[2]]
    ].forEach(([s, c]) => shine.addColorStop(s, c));
    circle(ctx, 0, 0, r, shine);
    for (let i = 8; i < r; i += 4) {
      ctx.strokeStyle = mix(p[0], p[2], 0.32);
      ctx.lineWidth = 0.85;
      ctx.beginPath();
      ctx.arc(0, 0, i, 0, TAU);
      ctx.stroke();
    }
    circle(ctx, 0, 0, r * 0.32, p[3]);
    circle(ctx, 0, 0, r * 0.055, p[0]);
    ctx.restore();
  }
  // An accordion-folded disc in perspective. Every facet has its own reflected colour.
  function bloom(ctx, x, y, r, p, turn, folds) {
    ctx.save();
    ctx.translate(x, y);
    ctx.rotate(-0.27 + turn * 0.09);
    const project = (a, rad, z) => [Math.cos(a) * rad + z * 0.32, Math.sin(a) * rad * 0.78 - z * 0.52];
    for (let i = 0; i < folds * 2; i++) {
      const a = (i * Math.PI) / folds + turn,
        b = a + Math.PI / folds;
      const raised = i % 2 === 0,
        ro = r * (raised ? 1 : 0.79),
        rn = r * (raised ? 0.79 : 1);
      const head = project(a, ro, raised ? 42 : -16),
        tail = project(b, rn, raised ? -16 : 42);
      const inner = project(a + 0.3, r * 0.25, 22),
        next = project(b + 0.3, r * 0.25, 22);
      const shade = ctx.createLinearGradient(...inner, ...head);
      shade.addColorStop(0, raised ? p[0] : p[2]);
      shade.addColorStop(0.52, raised ? p[2] : mix(p[2], p[0], 0.4));
      shade.addColorStop(1, raised ? p[3] : p[2]);
      path(ctx, [inner, head, tail, next], shade);
      line(ctx, ...inner, ...head, mix(p[2], p[3], raised ? 0.64 : 0.2), 1.2);
    }
    ctx.restore();
  }
  function ribbon(ctx, p, t, seed) {
    for (let i = 0; i < 98; i++) {
      const a = i / 97,
        u = (a * 1.72 + t * 0.1 + seed) * TAU,
        y = 286 + a * 320,
        x = 274 + Math.sin(u) * 112;
      const w = Math.cos(u) * 158;
      const shade = ctx.createLinearGradient(x - 165, y, x + 165, y);
      shade.addColorStop(0, p[2]);
      shade.addColorStop(0.45, p[3]);
      shade.addColorStop(1, p[1]);
      path(
        ctx,
        [
          [x - w, y - 42],
          [x + w, y + 32],
          [x + w + 2, y + 39],
          [x - w + 2, y - 35]
        ],
        shade
      );
    }
  }
  function cassette(ctx, p, t) {
    ctx.save();
    ctx.translate(281, 473);
    ctx.rotate(-0.14 + t * 0.06);
    ctx.fillStyle = p[1];
    ctx.fillRect(-224, -131, 448, 262);
    ctx.fillStyle = p[3];
    ctx.fillRect(-202, -109, 404, 174);
    for (let i = 0; i < 5; i++) line(ctx, -191, -88 + i * 8, 191, -88 + i * 8, p[2], 3);
    ctx.fillStyle = p[0];
    ctx.fillRect(-134, -30, 268, 69);
    for (const x of [-105, 105]) {
      circle(ctx, x, 4, 36, p[1]);
      circle(ctx, x, 4, 23, p[2]);
      for (let k = 0; k < 6; k++) {
        const a = (k * TAU) / 6 + t;
        circle(ctx, x + Math.cos(a) * 14, 4 + Math.sin(a) * 14, 3, p[3]);
      }
    }
    for (const x of [-200, 200]) for (const y of [-112, 112]) circle(ctx, x, y, 4, p[0]);
    path(
      ctx,
      [
        [-128, 128],
        [-98, 77],
        [103, 77],
        [130, 128]
      ],
      p[2]
    );
    ctx.restore();
  }
  function art(ctx, s, p, t, seed) {
    const r = seed % 7,
      phase = (seed % 43) / 43;
    switch (s.kind) {
      case 'cover':
        bloom(ctx, 285, 453, 278, p, phase + t * 0.32, 20 + r);
        break;
      case 'time':
        ribbon(ctx, p, t, phase);
        break;
      case 'first':
        cassette(ctx, p, t);
        break;
      case 'track':
        disc(ctx, 253, 451, 187, p, -0.7 + t * 0.24);
        break;
      case 'artist':
        for (let i = Math.min(5, s.values.length - 1); i >= 0; i--) {
          const share = s.values[i] / s.values[0];
          disc(ctx, 454 + i * 37 + (1 - t) * 28, 270 - i * 12, 65 + share * 82, p, i * 0.56 + t * 0.14);
        }
        break;
      case 'opener':
        for (let i = 16; i >= 0; i--) {
          const y = 537 - i * (5 + 1.6 * t);
          ctx.fillStyle = i % 2 ? p[3] : p[2];
          ctx.beginPath();
          ctx.arc(270, y, 161, Math.PI, TAU);
          ctx.fill();
        }
        for (let i = 0; i < 8; i++) line(ctx, 60, 533 + i * 10, 480, 533 + i * 10, p[1], 1.6);
        break;
      case 'pair':
        for (const [x, y, a] of [
          [167, 443, -0.22],
          [344, 512, 0.18]
        ]) {
          ctx.save();
          ctx.translate(x, y);
          ctx.rotate(a * t);
          ctx.fillStyle = x < 200 ? p[2] : p[1];
          ctx.fillRect(-120, -120, 240, 240);
          disc(ctx, 0, 0, 99, p, a + t * 0.16);
          ctx.restore();
        }
        break;
      case 'clock': {
        const max = Math.max(1, ...s.values);
        circle(ctx, 270, 465, 170, p[2]);
        circle(ctx, 270, 465, 164, p[0]);
        for (let i = 0; i < 24; i++) {
          const a = (i / 24 - 0.25) * TAU,
            len = 32 + ((100 * s.values[i]) / max) * t;
          line(
            ctx,
            270 + Math.cos(a) * (164 - len),
            465 + Math.sin(a) * (164 - len),
            270 + Math.cos(a) * 178,
            465 + Math.sin(a) * 178,
            i === s.values.indexOf(max) ? p[3] : p[2],
            8
          );
        }
        circle(ctx, 270, 465, 19, p[3]);
        break;
      }
      case 'peak': {
        const max = Math.max(1, ...s.values);
        for (let i = 0; i < 12; i++) {
          const x = 14 + i * 42,
            y = 550 - Math.max(0.09, s.values[i] / max) * 205 * t;
          path(
            ctx,
            [
              [x - 32, 610],
              [x + 40, y],
              [x + 67, 610]
            ],
            p[3]
          );
          path(
            ctx,
            [
              [x + 40, y],
              [x + 108, 610],
              [x + 67, 610]
            ],
            mix(p[1], p[2], i / 13)
          );
        }
        break;
      }
      case 'return':
        for (let i = 0; i < 10; i++) {
          ctx.strokeStyle = mix(p[1], p[2], i / 10);
          ctx.lineWidth = 9;
          ctx.beginPath();
          ctx.ellipse(255, 468, 68 + i * 16, 50 + i * 12, -0.4, 0, TAU);
          ctx.stroke();
        }
        circle(ctx, 240 + Math.cos(t + phase) * 135, 477 - Math.sin(t + phase) * 98, 47, p[3]);
        break;
      case 'finds':
        for (let i = 0; i < 15; i++) {
          const x = 76 + (i % 5) * 94,
            y = 340 + Math.floor(i / 5) * 103;
          bloom(ctx, x, y, 40 + ((i + r) % 4) * 3, p, phase + i * 0.21 + t * 0.12, 5 + ((i + r) % 5));
        }
        break;
      case 'twilight': {
        const g = ctx.createLinearGradient(0, 280, 0, 640);
        g.addColorStop(0, p[2]);
        g.addColorStop(1, p[3]);
        circle(ctx, 269, 463, 163, g);
        circle(ctx, 202 + (1 - t) * 58, 398, 117, p[0]);
        for (let i = 0; i < 12; i++) line(ctx, 53, 516 + i * 9, 489, 516 + i * 9, p[0], 2 + i * 0.38);
        break;
      }
      case 'album':
        for (let i = 6; i >= 0; i--) {
          ctx.save();
          ctx.translate(249 + i * 14, 466 - i * 8);
          ctx.rotate(-0.08 * i + 0.08 * t);
          ctx.fillStyle = i % 2 ? p[1] : p[2];
          ctx.fillRect(-137, -137, 274, 274);
          if (!i) {
            disc(ctx, 0, 0, 113, p, 0.2);
            ctx.fillStyle = p[3];
            ctx.fillRect(-137, 103, 274, 34);
          }
          ctx.restore();
        }
        break;
      case 'seasons':
        for (let i = 0; i < 4; i++) {
          if (!s.values.includes(i)) {
            circle(ctx, 175 + (i % 2) * 180, 385 + Math.floor(i / 2) * 165, 55, p[1]);
            continue;
          }
          bloom(ctx, 175 + (i % 2) * 180, 385 + Math.floor(i / 2) * 165, 90, p, i + t * 0.2, 6 + i * 2);
        }
        break;
      case 'calendar': {
        const marked = new Set(s.values),
          leap = new Date(s.year, 1, 29).getMonth() === 1;
        for (let i = 0; i < (leap ? 366 : 365); i++) {
          const x = 48 + (i % 24) * 19.25,
            y = 322 + Math.floor(i / 24) * 18.8;
          circle(
            ctx,
            x,
            y,
            marked.has(i) ? 2.5 + 4.2 * clamp(t * 2 - i / 365, 0, 1) : 2.5,
            marked.has(i) ? (i % 7 === 0 ? p[3] : p[2]) : mix(p[0], p[1], 0.34)
          );
        }
        break;
      }
    }
  }
  function print(canvas, report, index, progress = 1) {
    const ctx = canvas.getContext('2d'),
      s = report.slides[index],
      p = editions[s.kind];
    const t = 1 - Math.pow(1 - clamp(progress, 0, 1), 3);
    ctx.setTransform(canvas.width / 540, 0, 0, canvas.height / 960, 0, 0);
    ctx.fillStyle = p[0];
    ctx.fillRect(0, 0, 540, 960);
    ctx.fillStyle = p[1];
    ctx.textBaseline = 'top';
    font(ctx, 24, 800);
    ctx.fillText('PAIN', 35, 32);
    font(ctx, 17, 600);
    ctx.textAlign = 'right';
    ctx.fillText(report.year + '  /  ' + String(index + 1).padStart(2, '0'), 505, 38);
    ctx.textAlign = 'left';
    line(ctx, 35, 72, 505, 72, mix(p[0], p[1], 0.5));
    if (s.kind === 'cover') {
      fit(ctx, s.note, 34, 101, 460, 100, 53, 28);
      art(ctx, s, p, t, report.seed);
      ctx.fillStyle = p[1];
      fit(ctx, s.headline, 24, 672 + (1 - t) * 38, 492, 174, 166, 96, { weight: 850, leading: 0.98 });
    } else if (s.kind === 'artist') {
      art(ctx, s, p, t, report.seed);
      ctx.fillStyle = p[1];
      fit(ctx, s.label, 35, 114, 270, 125, 43, 26, { serif: true });
      line(ctx, 36, 477, 504, 477, p[1], 1.5);
      const used = fit(ctx, s.headline, 31, 506 + (1 - t) * 20, 474, 217, 91, 32, {
        serif: true,
        leading: 1.04
      });
      fit(ctx, s.note, 36, Math.max(710, 539 + used), 461, 103, 30, 20, { weight: 550 });
    } else if (s.kind === 'setlist' || s.kind === 'final') {
      const final = s.kind === 'final';
      fit(ctx, final ? s.note : s.headline, 34, 105, 464, 124, final ? 55 : 69, 34);
      if (final) {
        bloom(ctx, 272, 357, 133, p, 0.22 + t * 0.2, 19);
        ctx.fillStyle = p[1];
      } else {
        ctx.fillStyle = p[3];
        fit(ctx, s.note, 36, 250, 460, 50, 22, 18);
      }
      let y = final ? 492 : 308;
      const step = final ? 96 : 107;
      for (const [i, row] of s.values.entries()) {
        const offset = (1 - t) * (i + 1) * 8;
        line(ctx, 36, y - 14, 504, y - 14, mix(p[0], p[1], 0.48), 1);
        ctx.fillStyle = p[3];
        font(ctx, 17, 650);
        if (final) {
          ctx.fillText(row[0], 36, y);
          ctx.fillStyle = p[1];
          fit(ctx, row[1], 35 + offset, y + 26, 466, 55, 34, 20);
        } else {
          ctx.fillText(String(i + 1).padStart(2, '0'), 36, y);
          ctx.fillStyle = p[1];
          fit(ctx, row[0], 83 + offset, y - 2, 410, 52, 30, 17);
          ctx.fillStyle = p[3];
          fit(ctx, [row[1], row[2]].filter(Boolean).join(' · '), 83, y + 54, 412, 27, 17, 14);
        }
        y += step;
      }
    } else {
      const dataLead = ['time', 'clock', 'calendar'].includes(s.kind);
      if (dataLead) {
        fit(ctx, s.label, 35, 104, 465, 86, 42, 26);
        art(ctx, { ...s, year: report.year }, p, t, report.seed);
        ctx.fillStyle = p[1];
        fit(ctx, s.headline, 32, 656 + (1 - t) * 22, 478, 130, 94, 42);
      } else {
        fit(ctx, s.label, 35, 100, 467, 135, 54, 30, {
          serif: ['artist', 'return', 'album'].includes(s.kind),
          weight: 700
        });
        art(ctx, s, p, t, report.seed);
        ctx.fillStyle = p[1];
        fit(ctx, s.headline, 32, 654 + (1 - t) * 22, 476, 137, 62, 24);
      }
      ctx.fillStyle = p[1];
      fit(ctx, s.note, 36, 808, 466, 73, 23, 17, { weight: 500, leading: 1.16 });
    }
    line(ctx, 35, 900, 505, 900, mix(p[0], p[1], 0.55));
    ctx.fillStyle = p[1];
    font(ctx, 17, 650);
    ctx.fillText(s.label, 35, 920, 360);
    // Sleeve registration marks double as story progress in the exported print.
    const spacing = 6;
    for (let i = 0; i < report.slides.length; i++) {
      ctx.fillStyle = i <= index ? p[1] : mix(p[0], p[1], 0.3);
      ctx.fillRect(505 - (report.slides.length - i) * spacing, 925, 3, i === index ? 13 : 7);
    }
  }
  return { print };
})();

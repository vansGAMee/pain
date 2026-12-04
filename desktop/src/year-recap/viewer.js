(() => {
  'use strict';
  const el = (id) => document.getElementById(id);
  const canvas = el('poster'),
    list = el('chapters');
  let report,
    index = 0,
    frame = 0,
    options = {},
    worker = null,
    saving = false,
    ready = false,
    serial = 0;
  let swipe;
  const text = (ru, en) => (options.lang === 'ru' ? ru : en);
  const allowed = () => YearRecap.season(Date.now()) && (!report || new Date().getFullYear() === report.year);
  function close() {
    if (options.close) options.close();
    else globalThis.RecapNative?.close();
  }
  function message(value) {
    el('message').textContent = value;
    el('message').hidden = false;
    canvas.hidden = true;
    document.querySelector('footer').hidden = true;
  }
  function navigate(to, animate = true) {
    if (!allowed()) return close();
    if (!ready || to < 0 || to >= report.slides.length) return;
    cancelAnimationFrame(frame);
    index = to;
    const slide = report.slides[index];
    el('message').hidden = true;
    canvas.hidden = false;
    document.querySelector('footer').hidden = false;
    el('back').disabled = index === 0;
    el('next').disabled = index === report.slides.length - 1;
    el('position').textContent = index + 1 + ' / ' + report.slides.length;
    const content = [slide.label, slide.headline, slide.note];
    if (slide.kind === 'final' || slide.kind === 'setlist')
      content.push(...slide.values.map((row) => row.join(' · ')));
    canvas.setAttribute('aria-label', content.join('. '));
    for (const [i, button] of [...list.children].entries())
      button.setAttribute('aria-current', String(i === index));
    list.children[index]?.scrollIntoView({ block: 'nearest' });
    const reduced = options.reduced || matchMedia('(prefers-reduced-motion: reduce)').matches;
    const start = performance.now();
    function draw(now) {
      const t = reduced || !animate ? 1 : Math.min(1, (now - start) / 1050);
      RecapPoster.print(canvas, report, index, t);
      if (t < 1) frame = requestAnimationFrame(draw);
    }
    draw(start);
  }
  async function save() {
    if (!allowed()) return close();
    if (!ready || saving) return;
    saving = true;
    el('save').disabled = true;
    const print = document.createElement('canvas'),
      slide = index;
    try {
      print.width = 1080;
      print.height = 1920;
      RecapPoster.print(print, report, slide, 1);
      const filename =
        'PAIN-' +
        report.year +
        '-' +
        String(slide + 1).padStart(2, '0') +
        '-' +
        report.slides[slide].kind +
        '.png';
      if (globalThis.RecapNative) {
        RecapNative.save(print.toDataURL('image/png').split(',')[1], filename);
      } else {
        const blob = await new Promise((resolve, reject) =>
          print.toBlob((b) => (b ? resolve(b) : reject(Error())), 'image/png')
        );
        if (!allowed()) return close();
        const url = URL.createObjectURL(blob),
          a = document.createElement('a');
        a.href = url;
        a.download = filename;
        document.body.append(a);
        a.click();
        a.remove();
        setTimeout(() => URL.revokeObjectURL(url), 30000);
      }
    } catch (_) {
      el('announcement').textContent = text('Не удалось сохранить PNG.', 'Could not save PNG.');
      el('save').textContent = text('Повторить сохранение', 'Retry save');
    } finally {
      saving = false;
      el('save').disabled = false;
      print.width = 1;
      print.height = 1;
    }
  }
  function controls() {
    document.documentElement.lang = options.lang;
    for (const [key, val] of Object.entries(options.colors || {}))
      if (['text', 'surface', 'mark'].includes(key))
        document.documentElement.style.setProperty('--' + key, val);
    el('heading').textContent = text('Итоги года', 'Year in music') + ' · ' + new Date().getFullYear();
    el('save').textContent = text('Сохранить PNG', 'Save PNG');
    for (const [id, ru, en] of [
      ['close', 'Закрыть', 'Close'],
      ['back', 'Предыдущий слайд', 'Previous slide'],
      ['next', 'Следующий слайд', 'Next slide'],
      ['chapters', 'Главы', 'Chapters']
    ])
      el(id).setAttribute('aria-label', text(ru, en));
  }
  function display(result) {
    if (!allowed()) return close();
    report = result;
    if (!report.slides.length)
      return message(
        text(
          'Здесь появятся итоги, когда в истории будет музыка за этот год.',
          'Your recap appears here once you have listening history for this year.'
        )
      );
    list.replaceChildren(
      ...report.slides.map((s, i) => {
        const b = document.createElement('button'),
          n = document.createElement('small');
        b.type = 'button';
        n.textContent = String(i + 1).padStart(2, '0');
        n.setAttribute('aria-hidden', 'true');
        b.append(n, document.createTextNode(s.label));
        b.onclick = () => navigate(i);
        return b;
      })
    );
    const run = serial;
    document.fonts.ready.then(() => {
      if (run === serial) {
        ready = true;
        navigate(0);
      }
    });
  }
  function start(tracks, stats, settings) {
    options = settings;
    const run = ++serial;
    controls();
    if (!allowed()) return close();
    message(text('Собираем твою историю…', 'Putting your year together…'));
    const now = Date.now();
    const local = () => {
      try {
        display(YearRecap.build(tracks, stats, options.lang, now));
      } catch (_) {
        message(
          text(
            'Не удалось прочитать историю. Открой итоги ещё раз.',
            'Could not read your history. Reopen your recap to retry.'
          )
        );
      }
    };
    try {
      worker = new Worker('worker.js');
      worker.onmessage = (e) => {
        worker.terminate();
        worker = null;
        if (run !== serial) return;
        if (e.data.error) local();
        else display(e.data.report);
      };
      worker.onerror = (e) => {
        e.preventDefault();
        worker?.terminate();
        worker = null;
        if (run === serial) local();
      };
      worker.postMessage({ tracks, stats, lang: options.lang, now });
    } catch (_) {
      local();
    }
  }
  el('save').onclick = save;
  el('back').onclick = () => navigate(index - 1);
  el('next').onclick = () => navigate(index + 1);
  el('close').onclick = close;
  document.addEventListener('keydown', (e) => {
    if (e.altKey || e.ctrlKey || e.metaKey) return;
    if (e.key === 'Escape') {
      e.preventDefault();
      close();
    } else if (['ArrowRight', 'ArrowLeft', 'Home', 'End'].includes(e.key) && ready) {
      e.preventDefault();
      navigate(
        e.key === 'Home'
          ? 0
          : e.key === 'End'
            ? report.slides.length - 1
            : index + (e.key === 'ArrowRight' ? 1 : -1)
      );
    }
  });
  el('stage').addEventListener(
    'touchstart',
    (e) => {
      const f = e.touches[0];
      swipe = [f.clientX, f.clientY];
    },
    { passive: true }
  );
  el('stage').addEventListener(
    'touchend',
    (e) => {
      if (!swipe) return;
      const f = e.changedTouches[0],
        dx = f.clientX - swipe[0],
        dy = f.clientY - swipe[1];
      swipe = null;
      if (Math.abs(dx) > 45 && Math.abs(dx) > Math.abs(dy) * 1.5) navigate(index + (dx < 0 ? 1 : -1));
    },
    { passive: true }
  );
  addEventListener('pagehide', () => {
    serial++;
    ready = false;
    worker?.terminate();
    cancelAnimationFrame(frame);
  });
  globalThis.RecapViewer = {
    start,
    fail(lang) {
      options = { lang };
      controls();
      message(text('Не удалось прочитать историю.', 'Could not read listening history.'));
    }
  };
  canvas.hidden = true;
  document.querySelector('footer').hidden = true;
  if (globalThis.RecapNative) RecapNative.ready();
})();

globalThis.YearRecapEntry = {
  init(snapshot) {
    const buttons = [...document.querySelectorAll('[data-recap-open]')];
    const toggle = document.getElementById('recapEnabled'),
      key = 'pain_year_recap_enabled';
    let dialog, timer;
    const available = () => new Date().getMonth() === 11 && localStorage.getItem(key) !== 'false';
    function refresh() {
      toggle.checked = localStorage.getItem(key) !== 'false';
      const visible = available();
      for (const button of buttons) button.hidden = !visible;
      if (!visible) dialog?.close();
      clearTimeout(timer);
      const now = new Date(),
        midnight = new Date(now.getFullYear(), now.getMonth(), now.getDate() + 1);
      timer = setTimeout(refresh, midnight - now + 20);
    }
    function open() {
      if (!available() || dialog) return;
      const data = snapshot(),
        label = data.lang === 'ru' ? 'Итоги года' : 'Year in music';
      dialog = document.createElement('dialog');
      dialog.id = 'recapDialog';
      dialog.setAttribute('aria-label', label);
      const frame = document.createElement('iframe');
      frame.title = label;
      const view = dialog;
      view.addEventListener(
        'close',
        () => {
          view.remove();
          if (dialog === view) dialog = null;
        },
        { once: true }
      );
      frame.onload = () => {
        if (dialog !== view || !available()) {
          view.close();
          return;
        }
        const style = getComputedStyle(document.documentElement);
        const color = (name) => style.getPropertyValue(name).trim();
        frame.contentWindow.RecapViewer.start(data.tracks, data.stats, {
          lang: data.lang,
          reduced: data.reduced,
          colors: { surface: color('--card-bg'), text: color('--ink'), mark: color('--accent') },
          close: () => view.close()
        });
        frame.contentWindow.focus();
      };
      frame.src = '/year-recap/index.html';
      view.append(frame);
      document.body.append(view);
      view.showModal();
    }
    for (const button of buttons) button.addEventListener('click', open);
    toggle.addEventListener('change', () => {
      localStorage.setItem(key, String(toggle.checked));
      refresh();
    });
    window.addEventListener('storage', (e) => {
      if (e.key === key || e.key === null) refresh();
    });
    document.addEventListener('visibilitychange', () => {
      if (!document.hidden) refresh();
    });
    window.addEventListener('focus', refresh);
    refresh();
  }
};

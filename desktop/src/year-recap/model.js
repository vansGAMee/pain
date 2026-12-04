/* Each chapter describes saved listening in the user's local calendar year. */
(function (root, factory) {
  if (typeof module === 'object' && module.exports)
    module.exports = factory(require('../listening-insights'));
  else root.YearRecap = factory(root.ListeningInsights);
})(globalThis, (Insights) => {
  const dayMs = 86400000;
  const season = (at) => new Date(at).getMonth() === 11;
  const count = (map, key, amount = 1) => map.set(key, (map.get(key) || 0) + amount);
  const ranked = (map) => [...map].sort((a, b) => b[1] - a[1]);
  const ordinal = (dateKey) => Date.parse(dateKey + 'T00:00:00Z') / dayMs;

  function build(tracks, stats, lang = 'ru', now = Date.now()) {
    const ru = lang === 'ru',
      tr = (r, e) => (ru ? r : e);
    const date = new Date(now),
      year = date.getFullYear(),
      start = new Date(year, 0, 1).getTime();
    const locale = ru ? 'ru-RU' : 'en-US';
    const number = (value) => value.toLocaleString(locale);
    const dateLabel = (at) => new Date(at).toLocaleDateString(locale, { day: 'numeric', month: 'long' });
    const minutes = (ms) =>
      ms < 60000
        ? tr('меньше минуты', 'under a minute')
        : number(Math.round(ms / 60000)) + tr(' мин', ' min');
    const library = new Map(
      tracks.filter((track) => track?.id != null).map((track) => [String(track.id), track])
    );
    const title = (id) => library.get(id)?.title || tr('Трек вне фонотеки', 'Track outside your library');
    const artist = (id) => library.get(id)?.artist || '';
    const namedArtist = (id) => {
      const name = String(artist(id)).trim();
      return /^(unknown( artist)?|неизвестный исполнитель|<unknown>)$/i.test(name) ? '' : name;
    };
    const details = Insights.build(tracks, stats, now);
    const days = [...details.days]
      .filter(([key]) => key.startsWith(year + '-'))
      .sort((a, b) => a[0].localeCompare(b[0]));
    const slides = [];
    const add = (kind, label, headline, note, values = []) =>
      slides.push({ kind, label, headline, note, values });
    if (!days.length) return { year, slides };

    const total = days.reduce((sum, [, ms]) => sum + ms, 0);
    const times = new Map(),
      artists = new Map(),
      albums = new Map(),
      months = Array(12).fill(0),
      hours = Array(24).fill(0);
    for (const [key, ms] of days) {
      months[Number(key.slice(5, 7)) - 1] += ms;
      details.dayHours.get(key).forEach((value, i) => (hours[i] += value));
      for (const [id, time] of details.trackDays.get(key)) {
        count(times, id, time);
        if (namedArtist(id)) count(artists, namedArtist(id), time);
        const album = library.get(id)?.album?.trim();
        if (album && !/^(без альбома|unknown( album)?|<unknown>)$/i.test(album))
          count(albums, JSON.stringify([namedArtist(id), album]), time);
      }
    }
    const plays = details.plays.filter(
      (p) =>
        p.started >= start &&
        details.playTime.get(JSON.stringify([p.track, p.started])) >=
          Math.min(30000, Math.max(1000, (Number(p.duration || library.get(p.track)?.duration) || 60000) / 2))
    );
    const tracksByTime = ranked(times),
      [lead, leadMs] = tracksByTime[0];
    add('cover', tr('Обложка', 'Cover'), String(year), tr('Твой год в музыке', 'Your year in music'), months);
    add(
      'time',
      tr('Время с музыкой', 'Listening time'),
      minutes(total),
      tr(
        'Столько музыки прозвучало в твоей истории за год.',
        'Time spent listening in your saved history this year.'
      ),
      months
    );
    if (plays.length) {
      const first = plays[0];
      add(
        'first',
        tr('Первый трек года', 'First track of the year'),
        title(first.track),
        [
          artist(first.track),
          dateLabel(first.started),
          tr('первое прослушивание года в истории', 'first recorded listen this year')
        ]
          .filter(Boolean)
          .join(' · ')
      );
    }
    add(
      'track',
      tr('Трек года', 'Track of the year'),
      title(lead),
      [artist(lead), minutes(leadMs), tr('больше всего времени за год', 'most listening time this year')]
        .filter(Boolean)
        .join(' · ')
    );
    if (artists.size) {
      const [name, time] = ranked(artists)[0];
      add(
        'artist',
        tr('Артист года', 'Artist of the year'),
        name,
        tr('Время прослушивания за год — ', 'You spent ') + minutes(time) + tr('.', ' with this artist.'),
        ranked(artists)
          .slice(0, 6)
          .map((row) => row[1])
      );
    }
    const firstOfDay = new Map(),
      firstHeard = new Map(),
      previousDay = new Map(),
      openers = new Map(),
      pairs = new Map(),
      dayDiscoveries = new Map();
    const dayParts = new Map(),
      seasons = new Map();
    const sequence = new Map(details.plays.map((play, i) => [play, i]));
    const lastSlice = new Map();
    for (const slice of stats.slices || []) {
      if (
        !Number.isFinite(slice?.at) ||
        !Number.isFinite(slice.ms) ||
        slice.ms <= 0 ||
        slice.ms > 7 * dayMs ||
        slice.at > now
      )
        continue;
      const id = String(slice.play);
      lastSlice.set(id, Math.max(lastSlice.get(id) || 0, Math.min(now, slice.at + slice.ms)));
    }
    let previous = null,
      comeback = null;
    for (const p of plays) {
      const id = p.track,
        d = new Date(p.started),
        key = Insights.dayKey(p.started);
      if (!firstOfDay.has(key)) {
        firstOfDay.set(key, id);
        count(openers, id);
      }
      if (!firstHeard.has(id)) {
        firstHeard.set(id, key);
        count(dayDiscoveries, key);
      }
      const gap = ordinal(key) - ordinal(previousDay.get(id) || key);
      if (gap >= 7 && (!comeback || gap > comeback.gap)) comeback = { id, gap, at: p.started };
      previousDay.set(id, key);
      const seasonIndex = Math.floor(((d.getMonth() + 1) % 12) / 3);
      if (!seasons.has(id)) seasons.set(id, new Set());
      seasons.get(id).add(seasonIndex);
      if (!dayParts.has(id)) dayParts.set(id, new Set());
      dayParts.get(id).add(d.getHours() < 6 ? 'night' : d.getHours() < 12 ? 'morning' : 'other');
      if (previous && previous.track !== id && sequence.get(p) === sequence.get(previous) + 1) {
        const ids = previous.syncAliases?.ids || [previous.id];
        const last = ids.reduce((end, id) => Math.max(end, lastSlice.get(String(id)) || 0), 0);
        const pause = p.started - (last || previous.started + previous.heard);
        if (pause >= -4000 && pause <= 600000) count(pairs, JSON.stringify([previous.track, id]));
      }
      previous = p;
    }
    const opener = ranked(openers)[0];
    if (opener && opener[1] >= 2)
      add(
        'opener',
        tr('С чего начинался день', 'The daily opener'),
        title(opener[0]),
        tr(
          'Дней, когда этот трек звучал первым в истории: ',
          'Days this track opened your listening history: '
        ) +
          number(opener[1]) +
          '.'
      );
    const pair = ranked(pairs)[0];
    if (pair && pair[1] >= 2) {
      const [one, two] = JSON.parse(pair[0]);
      add(
        'pair',
        tr('Та самая связка', 'Back to back'),
        title(one) + ' → ' + title(two),
        tr(
          'Столько раз эти треки шли подряд с перерывом до десяти минут: ',
          'Times these tracks played in this order within ten minutes: '
        ) +
          number(pair[1]) +
          '.'
      );
    }
    const hour = hours.indexOf(Math.max(...hours));
    add(
      'clock',
      tr('Твой час', 'Your hour'),
      String(hour).padStart(2, '0') + ':00',
      tr(
        'Самый музыкальный час. За год в этот час набралось ',
        'Your busiest hour for music. Listening time in this hour added up to '
      ) +
        minutes(hours[hour]) +
        '.',
      hours
    );
    const peak = ranked(new Map(days))[0],
      peakDate = new Date(peak[0] + 'T12:00:00');
    add(
      'peak',
      tr('День на максимуме', 'Peak day'),
      dateLabel(peakDate),
      minutes(peak[1]) +
        tr(' музыки за один день. Твой рекорд в этом году.', ' of music in one day. Your record this year.'),
      months
    );
    if (comeback)
      add(
        'return',
        tr('Возвращение', 'Comeback'),
        title(comeback.id),
        tr('Дней между двумя прослушиваниями: ', 'Days between two listens: ') +
          number(comeback.gap) +
          '. ' +
          dateLabel(comeback.at) +
          tr(' трек снова зазвучал.', ' marked its return.')
      );
    const discovery = ranked(dayDiscoveries)[0];
    if (discovery && discovery[1] >= 2)
      add(
        'finds',
        tr('День находок', 'Day of discoveries'),
        dateLabel(new Date(discovery[0] + 'T12:00:00')),
        tr(
          'Треков, впервые прозвучавших в твоей истории этого года: ',
          'Tracks making their first appearance in this year’s history: '
        ) +
          number(discovery[1]) +
          '.',
        [discovery[1]]
      );
    const crossover = tracksByTime.find(
      ([id]) => dayParts.get(id)?.has('morning') && dayParts.get(id).has('night')
    );
    if (crossover)
      add(
        'twilight',
        tr('Ночью и утром', 'Night and morning'),
        title(crossover[0]),
        tr(
          'Эта запись звучала и глубокой ночью, и утром.',
          'You heard this recording both after midnight and in the morning.'
        )
      );
    if (albums.size) {
      const [key, time] = ranked(albums)[0],
        [name, album] = JSON.parse(key);
      add(
        'album',
        tr('Альбом года', 'Album of the year'),
        album,
        [name, minutes(time), tr('твой самый слушаемый альбом по времени', 'your most played album by time')]
          .filter(Boolean)
          .join(' · ')
      );
    }
    const seasonal = tracksByTime.find(([id]) => seasons.get(id)?.size >= 3);
    if (seasonal)
      add(
        'seasons',
        tr('Сквозь сезоны', 'Through the seasons'),
        title(seasonal[0]),
        seasons.get(seasonal[0]).size === 4
          ? tr(
              'Этот трек есть в истории всех четырёх сезонов.',
              'This track appears in all four seasons of your history.'
            )
          : tr('Этот трек звучал в трёх сезонах года.', 'This track appears in three seasons of your year.'),
        [...seasons.get(seasonal[0])]
      );
    add(
      'calendar',
      tr('Дни с музыкой', 'Days with music'),
      number(days.length),
      tr(
        'Столько дней отмечено музыкой. Каждая цветная точка — день с прослушиваниями.',
        'Days with music. Each coloured dot marks a day you listened.'
      ),
      days.map(([key]) => ordinal(key) - ordinal(year + '-01-01'))
    );
    if (tracksByTime.length >= 2)
      add(
        'setlist',
        tr('Твой сет-лист', 'Your set list'),
        tr('Верхние строчки', 'Your top tracks'),
        tr('Треки по времени прослушивания', 'Tracks by listening time'),
        tracksByTime.slice(0, 5).map(([id, ms]) => [title(id), artist(id), minutes(ms)])
      );
    add(
      'final',
      tr('Итоговый постер', 'Year poster'),
      String(year),
      tr('Моя музыка в цифрах', 'My music in numbers'),
      [
        [tr('Время с музыкой', 'Listening time'), minutes(total)],
        [tr('Трек года', 'Track of the year'), title(lead)],
        ...(artists.size ? [[tr('Артист года', 'Artist of the year'), ranked(artists)[0][0]]] : []),
        [tr('Дни с музыкой', 'Days with music'), number(days.length)]
      ]
    );
    let seed = year;
    for (const c of lead + ':' + days.length + ':' + plays.length)
      seed = (Math.imul(seed, 31) + c.charCodeAt(0)) >>> 0;
    return { year, seed, slides };
  }
  return { season, build };
});

const test = require('node:test');
const assert = require('node:assert/strict');
const { build, season } = require('../src/year-recap/model');
const { tracks, history } = require('./year-recap-fixture.cjs');
const now = new Date(2026, 11, 3, 12).getTime();

test('recap follows local December including midnight at both boundaries', () => {
  for (const [month, day, hour, expected] of [
    [10, 30, 23, false],
    [11, 1, 0, true],
    [11, 31, 23, true],
    [12, 1, 0, false]
  ]) {
    assert.equal(season(new Date(2026, month, day, hour)), expected);
  }
});

test('chapters reflect individual patterns and synchronized copies count once', () => {
  const stats = history(2026);
  const original = build(tracks, stats, 'ru', now);
  stats.plays.unshift({ ...stats.plays[0], id: 'copy-from-phone' });
  const report = build(tracks, stats, 'ru', now);
  assert.deepEqual(report, original);
  const slides = Object.fromEntries(report.slides.map((s) => [s.kind, s]));
  assert.equal(Object.keys(slides).length, 17);
  assert.equal(slides.time.headline, '75 мин');
  assert.equal(slides.opener.headline, tracks[0].title);
  assert.match(slides.pair.note, /5\./);
  assert.equal(slides.artist.headline, tracks[0].artist);
  assert.equal(slides.seasons.values.length, 4);
  assert.deepEqual(
    slides.setlist.values.map((row) => row[0]),
    tracks.map((t) => t.title)
  );
  assert.equal(slides.twilight.headline, tracks[0].title);
});

test('only elapsed time inside the year survives; titles can be absent', () => {
  const midnight = new Date(2026, 0, 1).getTime();
  const stats = {
    plays: [
      { track: 'gone', id: 'old', started: midnight - 30000, heard: 90000 },
      { track: 'later', id: 'later', started: now + 60000, heard: 360000 }
    ]
  };
  const slides = build([], stats, 'en', now).slides;
  assert.equal(slides.find((s) => s.kind === 'time').headline, '1 min');
  assert.equal(slides.find((s) => s.kind === 'track').headline, 'Track outside your library');
  assert.ok(
    !slides.some((s) =>
      ['first', 'opener', 'artist', 'setlist', 'pair', 'album', 'seasons', 'return'].includes(s.kind)
    )
  );
  assert.deepEqual(build(tracks, { plays: [] }, 'en', now).slides, []);
});

test('pair chapters follow adjacent plays, including the end of a paused listen', () => {
  const start = new Date(2026, 1, 1, 10).getTime();
  const stats = { plays: [], slices: [] };
  for (let day = 0; day < 2; day++) {
    const at = start + day * 86400000;
    stats.plays.push(
      { id: 'a' + day, track: 'a', started: at, heard: 60000 },
      { id: 'b' + day, track: 'b', started: at + 1260000, heard: 60000 }
    );
    stats.slices.push({ play: 'a' + day, at, ms: 30000 }, { play: 'a' + day, at: at + 1200000, ms: 30000 });
  }
  assert.ok(build(tracks, stats, 'en', now).slides.some((s) => s.kind === 'pair'));
  stats.plays.push({ id: 'skip', track: 'c', started: start + 1240000, heard: 1000 });
  assert.ok(!build(tracks, stats, 'en', now).slides.some((s) => s.kind === 'pair'));
});

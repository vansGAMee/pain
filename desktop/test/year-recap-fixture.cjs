const tracks = [
  ['a', 'Свет в окнах', 'Северный порт', 'После полуночи'],
  ['b', 'Тёплый воздух', 'Ночная линия', 'Вдоль реки'],
  ['c', 'Белый шум', 'Северный порт', 'После полуночи'],
  ['d', 'Море внутри', 'Море внутри', 'Линия воды'],
  ['e', 'Август', 'Контуры', 'Письма домой']
].map(([id, title, artist, album]) => ({ id, title, artist, album, duration: 180000 }));
function history(year) {
  const plays = [];
  for (const month of [0, 2, 6, 9, 11]) {
    const start = new Date(year, month, 1, month === 0 ? 2 : 8).getTime();
    for (const [i, track] of tracks.entries()) {
      plays.push({
        id: month + '-' + i,
        track: track.id,
        started: start + i * 182000,
        heard: track.duration,
        duration: track.duration,
        finished: 1
      });
    }
  }
  return { plays, slices: [] };
}
module.exports = { tracks, history };

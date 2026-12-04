importScripts('../listening-records.js', '../listening-insights.js', 'model.js');
self.onmessage = ({ data }) => {
  try {
    self.postMessage({ report: YearRecap.build(data.tracks, data.stats, data.lang, data.now) });
  } catch (_) {
    self.postMessage({ error: true });
  }
};

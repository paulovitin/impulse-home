// These source checks complement the debug receiver test in test-vehicle-command-contract.
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';

const media = /\b(?:title|artist|album|uri|url|query|videoId|signature|path|remoteArtUrl|artKey|imageUrl)\b/;
const sensitive = {
  TripRecorder: /\b(?:startMs|summary|setting|stop|value|exportJson)\b/,
  TripMapRenderer: /\bstartMs\b/,
  TripMapWorker: /\b(?:trip\.startMs|start\.label|end\.label)\b/,
  MediaNowPlaying: media,
  MediaCenterSource: media,
  CarPlaySource: media,
  MediaNotificationListener: media,
  LyricsFetcher: /\b(?:title|artist|album|track|query|url)\b/,
  ReverseGeocoder: /\b(?:latitude|longitude|lat|lon|url|getMessage)\b/,
  TripExportLink: /\b(?:token|host|stem|clientIp)\b/,
};
const failures = [];
for (const [name, pattern] of Object.entries(sensitive)) {
  const source = readFileSync(new URL('../app/src/main/java/com/havalh6/viewer/' + name + '.java', import.meta.url), 'utf8');
  for (const [call] of source.matchAll(/\bLog\.\w+\([\s\S]*?\);/g)) {
    const args = call.replace(/"(?:[^"\\]|\\.)*"/g, '""');
    if (pattern.test(args)) failures.push(name + ' ' + args);
  }
}
assert.deepEqual(failures, [], 'private data in logs');

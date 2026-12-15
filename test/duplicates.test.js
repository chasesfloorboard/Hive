const test = require('node:test');
const assert = require('node:assert/strict');
const { normalise, findDuplicates } = require('../app/renderer/duplicates');

test('normalise ignores case, accents, version notes and featured artists', () => {
  assert.equal(normalise('Héllo (Remastered 2011)'), 'hello');
  assert.equal(normalise('Song [Deluxe Edition]'), 'song');
  assert.equal(normalise('Track feat. Somebody'), 'track');
  assert.equal(normalise('Rock & Roll'), 'rock and roll');
  assert.equal(normalise('Live (Remastered)', { ignoreVersions: false }), 'live remastered');
});

test('groups copies, keeps different lengths apart, ranks the best copy first', () => {
  const tracks = [
    { path: '/a.mp3', artist: 'Band', title: 'Song', duration: 200, bitrate: 128000, codec: 'MPEG 1 Layer 3' },
    { path: '/b.flac', artist: 'band', title: 'Song (Remastered)', duration: 201, bitrate: 900000, codec: 'FLAC' },
    { path: '/c.mp3', artist: 'Band', title: 'Song', duration: 199, bitrate: 320000, codec: 'MPEG 1 Layer 3' },
    { path: '/live.mp3', artist: 'Band', title: 'Song', duration: 320 },
    { path: '/other.mp3', artist: 'Band', title: 'Other', duration: 200 }
  ];
  const groups = findDuplicates(tracks, { toleranceSeconds: 3 });
  assert.equal(groups.length, 1);
  assert.deepEqual(groups[0].map(t => t.path), ['/b.flac', '/c.mp3', '/a.mp3']);
  assert.equal(findDuplicates(tracks, { toleranceSeconds: 0 })[0].length, 4, 'tolerance 0 ignores length');
  assert.equal(findDuplicates(tracks, { matchAlbum: true, toleranceSeconds: 3 }).length, 1);
});

test('only songs of the same length are copies, and lengths never chain', () => {
  const t = (path, duration) => ({ path, artist: 'Band', title: 'Song', duration });
  // Default: within 1 s.
  assert.deepEqual(findDuplicates([t('/a', 200), t('/b', 200.6), t('/c', 203)]).map(g => g.length), [2]);
  // 36 s, 39 s, 42 s are three different songs, even at a 3 s tolerance: each is measured against the group's first.
  assert.deepEqual(findDuplicates([t('/a', 36), t('/b', 39), t('/c', 42)], { toleranceSeconds: 3 }).map(g => g.map(x => x.path)), [['/a', '/b']]);
});

test("an album's different tracks with one title are never copies, but a second copy of one of them is", () => {
  // The Microphones, The Glow Pt. 2: several tracks called "Window", some of nearly the same length.
  const w = (path, track, duration, extra = {}) => ({ path, artist: 'The Microphones', album: 'The Glow Pt. 2', title: 'Window', track, duration, ...extra });
  const album = [w('/07.flac', 7, 56), w('/08.flac', 8, 75), w('/09.flac', 9, 42), w('/10.flac', 10, 36), w('/13.flac', 13, 39), w('/12.flac', 12, 60), w('/14.flac', 14, 56)];
  assert.deepEqual(findDuplicates(album, { toleranceSeconds: 10 }), []);
  assert.deepEqual(findDuplicates(album, { toleranceSeconds: 0 }), []);
  // A real extra copy of track 7 (same album, same track number, same length) is still found.
  const groups = findDuplicates([...album, w('/copy/07.mp3', 7, 56.4)]);
  assert.deepEqual(groups.map(g => g.map(x => x.path).sort()), [['/07.flac', '/copy/07.mp3']]);
  // So is the same song on another album (a compilation) when the lengths match.
  assert.equal(findDuplicates([...album, { path: '/best-of/window.mp3', artist: 'The Microphones', album: 'Best Of', title: 'Window', duration: 42.3 }]).length, 1);
});

test('one file listed twice is never its own duplicate', () => {
  const song = { artist: 'Band', title: 'Song', duration: 200 };
  // The same path twice, or written another way.
  assert.deepEqual(findDuplicates([{ ...song, path: '/m/a.flac' }, { ...song, path: '/m//a.flac' }]), []);
  assert.deepEqual(findDuplicates([{ ...song, path: 'C:\\Music\\a.flac' }, { ...song, path: 'c:/music/a.flac' }]), []);
  // One file reached through two library folders: same size, modified and change time.
  const file = { fileSize: 1234, fileMtimeMs: 1000, fileCtimeMs: 2000 };
  assert.deepEqual(findDuplicates([{ ...song, ...file, path: '/m/a.flac' }, { ...song, ...file, path: '/m/link/a.flac' }]), []);
  // A real copy has a change time of its own, so it is still found.
  const groups = findDuplicates([{ ...song, ...file, path: '/m/a.flac' }, { ...song, ...file, fileCtimeMs: 3000, path: '/backup/a.flac' }]);
  assert.equal(groups.length, 1);
  assert.equal(groups[0].length, 2);
});

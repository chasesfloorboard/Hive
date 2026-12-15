'use strict';
// Hive "Find duplicates" (MusicBee: Tools > Find duplicates). Pure
// grouping and keep-best ranking; the renderer shows the groups. Loaded as a
// plain script (window.HiveDuplicates) and via require() by tests.
(function (root) {
  const VERSION_NOISE = /\s*[([](?:\d{4}\s+)?(?:remaster(?:ed)?|re-?master(?:ed)?|deluxe|bonus track|explicit|clean|album version|single version|mono|stereo)(?:\s+(?:version|edition|\d{4}))*[)\]]\s*/gi;

  function normalise(text, { ignoreVersions = true } = {}) {
    let s = String(text || '').toLowerCase().normalize('NFKD').replace(/[\u0300-\u036f]/g, '');
    if (ignoreVersions) s = s.replace(VERSION_NOISE, ' ');
    s = s.replace(/\s*(?:feat\.?|ft\.?|featuring)\s.+$/, ''); // "feat." credits
    return s.replace(/&/g, 'and').replace(/[^a-z0-9]+/g, ' ').trim();
  }

  const LOSSLESS = /^(flac|alac|ape|wavpack|wv|wav|aiff?|pcm|tta|dsd)/i;
  function qualityScore(t) {
    const codec = String(t?.codec || t?.path || '').toLowerCase();
    const lossless = LOSSLESS.test(String(t?.codec || '')) || /\.(flac|wav|aiff?|ape|wv|alac)$/i.test(String(t?.path || ''));
    return [lossless ? 1 : 0, Number(t?.bitDepth || 0), Number(t?.bitrate || 0), Number(t?.sampleRate || 0), Number(t?.playCount || 0), Number(t?.rating || 0), -codec.length];
  }
  function compareQuality(a, b) {
    const x = qualityScore(a), y = qualityScore(b);
    for (let i = 0; i < x.length; i++) if (x[i] !== y[i]) return y[i] - x[i];
    return String(a?.path || '').localeCompare(String(b?.path || ''));
  }

  // Different tracks of one album that happen to share a title (The Microphones'
  // "The Glow Pt. 2" has seven tracks called "Window"): the same album and
  // album artist, but a different disc/track number. Never copies of each other.
  function trackNo(t) {
    const n = Number(t?.track) || 0;
    return n > 0 ? `${Number(t?.disk || t?.disc) || 1}-${n}` : '';
  }
  function albumSiblings(a, b, ignoreVersions) {
    const na = normalise(a?.album, { ignoreVersions });
    if (!na || na !== normalise(b?.album, { ignoreVersions })) return false;
    if (normalise(a?.albumArtist || a?.artist, { ignoreVersions }) !== normalise(b?.albumArtist || b?.artist, { ignoreVersions })) return false;
    const x = trackNo(a), y = trackNo(b);
    return !!x && !!y && x !== y;
  }

  // One file listed twice is not a duplicate of itself: the same path written
  // two ways (slashes, Windows letter case, Unicode form), or one file reached
  // through two library folders (a folder inside another, a link). Two paths to
  // one file share its size, modified time and change time; a real copy has a
  // change time of its own. Listing the second as an "extra copy" would put the
  // song in the review playlist against itself, and "Delete extra copies" would
  // delete the only copy.
  function pathKey(p) {
    let s = String(p || '').normalize('NFC').replace(/\\/g, '/').replace(/\/{2,}/g, '/').replace(/\/+$/, '');
    if (/^[a-z]:\//i.test(s)) s = s.toLowerCase();
    return s;
  }
  function fileKey(t) {
    const size = Number(t?.fileSize) || 0, mtime = Number(t?.fileMtimeMs) || 0, ctime = Number(t?.fileCtimeMs) || 0;
    return size > 0 && mtime > 0 && ctime > 0 ? `${size}:${mtime}:${ctime}` : '';
  }
  function distinctFiles(tracks) {
    const paths = new Set(), files = new Set(), out = [];
    for (const t of tracks || []) {
      if (!t?.path) continue;
      const p = pathKey(t.path), f = fileKey(t);
      if (paths.has(p) || (f && files.has(f))) continue;
      paths.add(p); if (f) files.add(f);
      out.push(t);
    }
    return out;
  }

  // Groups of 2+ tracks that look like the same recording: same artist and
  // title, and the same length -- every copy within `toleranceSeconds` of the
  // group's first (no chaining 0:36 -> 0:39 -> 0:42 into one group), so a
  // live take or an extended mix stays apart. Tracks of one album with
  // different track numbers are never grouped. Each group is sorted
  // best-quality first.
  function findDuplicates(tracks, { matchAlbum = false, ignoreVersions = true, toleranceSeconds = 1 } = {}) {
    const buckets = new Map();
    for (const t of distinctFiles(tracks)) {
      const title = normalise(t.title, { ignoreVersions });
      if (!title) continue;
      const key = [normalise(t.artist || t.albumArtist, { ignoreVersions }), title, matchAlbum ? normalise(t.album, { ignoreVersions }) : ''].join('\u0000');
      if (!buckets.has(key)) buckets.set(key, []);
      buckets.get(key).push(t);
    }
    const groups = [];
    for (const list of buckets.values()) {
      if (list.length < 2) continue;
      // Split by duration so different versions with one title stay apart.
      const sorted = list.slice().sort((a, b) => Number(a.duration || 0) - Number(b.duration || 0));
      const clusters = [];
      for (const cur of sorted) {
        const home = clusters.find(c => {
          const first = c[0];
          const known = Number(first.duration) > 0 && Number(cur.duration) > 0;
          if (toleranceSeconds && known && Math.abs(Number(cur.duration) - Number(first.duration)) > toleranceSeconds) return false;
          return !c.some(t => albumSiblings(t, cur, ignoreVersions));
        });
        if (home) home.push(cur); else clusters.push([cur]);
      }
      for (const c of clusters) if (c.length > 1) groups.push(c.slice().sort(compareQuality));
    }
    return groups.sort((a, b) => String(a[0].artist || '').localeCompare(String(b[0].artist || ''), undefined, { sensitivity: 'base' }) || String(a[0].title || '').localeCompare(String(b[0].title || ''), undefined, { sensitivity: 'base' }));
  }

  const api = { normalise, compareQuality, findDuplicates, distinctFiles };
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.HiveDuplicates = api;
})(typeof window !== 'undefined' ? window : globalThis);

// Tarane site: the live listener count and the APK download link.
(function () {
  'use strict';
  var STATS = 'https://jam.gettarane.workers.dev/stats';
  var RELEASES = 'https://api.github.com/repos/manish0467/tarane/releases?per_page=15';

  function plural(n, one, many) { return n + ' ' + (n === 1 ? one : many); }

  // Live numbers. `listening` arrives with the app's listening ping; until then only rooms are known.
  fetch(STATS, { cache: 'no-store' })
    .then(function (r) { if (!r.ok) throw new Error(r.status); return r.json(); })
    .then(function (s) {
      var live = s.live || {};
      var rooms = live.rooms || 0;
      var inRooms = live.listeners || 0;
      var listening = typeof live.listening === 'number' ? live.listening : null;

      if (listening !== null && listening > 0) {
        document.getElementById('now-text').textContent = plural(listening, 'person', 'people') + ' listening now';
        document.getElementById('now').hidden = false;
      }
      document.getElementById('live').textContent = rooms > 0
        ? 'Right now: ' + plural(rooms, 'room', 'rooms') + ' open, with ' + plural(inRooms, 'person', 'people') + ' in them.'
        : 'No rooms are open right now. Start one and be the first.';
    })
    .catch(function () {
      document.getElementById('live').textContent = 'The room count isn’t available right now.';
    });

  // Point both download buttons at the newest release that has an Android APK.
  fetch(RELEASES, { headers: { Accept: 'application/vnd.github+json' } })
    .then(function (r) { if (!r.ok) throw new Error(r.status); return r.json(); })
    .then(function (list) {
      for (var i = 0; i < list.length; i++) {
        var assets = list[i].assets || [];
        var apk = assets.filter(function (a) { return /android-universal\.apk$/.test(a.name); })[0] ||
                  assets.filter(function (a) { return /\.apk$/.test(a.name); })[0];
        if (!apk) continue;
        ['download', 'download-2'].forEach(function (id) { document.getElementById(id).href = apk.browser_download_url; });
        var mb = Math.round(apk.size / 1048576);
        var version = String(list[i].tag_name || '').replace(/^v/, '');
        document.getElementById('file').textContent = 'Version ' + version + ', ' + mb + ' MB, Android 8.0 or newer.';
        var notes = document.getElementById('notes');
        if (list[i].html_url) { notes.href = list[i].html_url; notes.hidden = false; }
        return;
      }
    })
    .catch(function () { /* the buttons keep pointing at the releases page */ });

  // Copy the signing fingerprint.
  Array.prototype.forEach.call(document.querySelectorAll('.copy'), function (button) {
    button.addEventListener('click', function () {
      var text = document.getElementById(button.getAttribute('data-copy')).textContent;
      navigator.clipboard.writeText(text).then(function () {
        button.textContent = 'Copied';
        setTimeout(function () { button.textContent = 'Copy'; }, 1600);
      });
    });
  });
})();

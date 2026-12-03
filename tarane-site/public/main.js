// Tarane site: the live listener count and the latest release.
(function () {
  'use strict';
  var STATS = 'https://jam.gettarane.workers.dev/stats';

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

  // The newest release, from this site's own server: version and size by the button, notes below.
  fetch('/api/latest', { cache: 'no-store' })
    .then(function (r) { if (!r.ok) throw new Error(r.status); return r.json(); })
    .then(function (release) {
      if (!release || !release.version) return;
      var size = release.size ? ', ' + Math.round(release.size / 1048576) + ' MB' : '';
      document.getElementById('file').textContent = 'Version ' + release.version + size + ', Android 8.0 or newer.';
      var notes = (release.notes || []).filter(function (line) { return line.length > 2; });
      if (!notes.length) return;
      var list = document.getElementById('new-list');
      notes.forEach(function (line) {
        var item = document.createElement('li');
        item.textContent = line.replace(/^[-*•]\s*/, '');
        list.appendChild(item);
      });
      document.getElementById('new-title').textContent = "What's new in " + release.version;
      document.getElementById('new').hidden = false;
      document.getElementById('notes').hidden = false;
    })
    .catch(function () { /* the buttons still download the latest APK */ });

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

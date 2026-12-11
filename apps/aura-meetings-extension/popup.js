'use strict';

const $ = (id) => document.getElementById(id);
const MEET_ORIGIN = 'https://meet.google.com/*';
const DEFAULT_SETTINGS = { autoCapture: true, joinMuted: true, selfName: '' };

const pad = (n) => String(n).padStart(2, '0');
const hms = (ms) => {
  const d = new Date(ms);
  return `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
};
const hm = (ms) => hms(ms).slice(0, 5);
const ago = (ms) => {
  const m = Math.round((Date.now() - ms) / 60000);
  return m < 1 ? 'just now' : m < 60 ? `${m} min` : `${Math.floor(m / 60)} h ${m % 60} min`;
};

// Build DOM nodes safely: transcript text comes from other meeting participants.
function el(tag, props = {}, ...children) {
  const node = document.createElement(tag);
  for (const [k, v] of Object.entries(props)) {
    if (k === 'class') node.className = v;
    else if (k.startsWith('on')) node.addEventListener(k.slice(2), v);
    else node.setAttribute(k, v);
  }
  for (const c of children.flat()) {
    if (c === null || c === undefined || c === false) continue;
    node.append(c instanceof Node ? c : document.createTextNode(String(c)));
  }
  return node;
}

async function bg(msg) {
  const res = await chrome.runtime.sendMessage(msg);
  if (!res || !res.ok) throw new Error((res && res.error) || 'No response from the extension');
  return res;
}

function showErr(id, message) {
  $(id).textContent = message;
  $(id).classList.toggle('hidden', !message);
}

// ---------- rendering ----------
async function render() {
  const s = await chrome.storage.local.get(['auth', 'settings', 'sessions', 'outbox', 'history']);
  const auth = s.auth || {};
  const signedIn = !!auth.token;
  $('auth-box').classList.toggle('hidden', signedIn && !auth.expired);
  $('main-box').classList.toggle('hidden', !signedIn || !!auth.expired);
  if (auth.serverUrl) $('srv-url').value = auth.serverUrl;
  if (auth.user && auth.user.email && !$('login-email').value) $('login-email').value = auth.user.email;
  if (auth.expired) showErr('auth-err', 'Your session expired. Sign in again to sync waiting transcripts.');
  if (!signedIn || auth.expired) return;

  $('srv-label').textContent = auth.serverUrl || '';
  $('user-label').textContent = (auth.user && (auth.user.full_name || auth.user.email)) || '';

  const settings = { ...DEFAULT_SETTINGS, ...(s.settings || {}) };
  $('set-auto').checked = settings.autoCapture;
  $('set-muted').checked = settings.joinMuted;
  if (document.activeElement !== $('set-name')) {
    $('set-name').value = settings.selfName;
    $('set-name').placeholder = (auth.user && auth.user.full_name) || 'Your name';
  }

  renderLive(Object.values(s.sessions || {}));
  renderQueue(s.outbox || []);
  renderHistory(s.history || []);
}

const liveSpeakerFilter = new Map();

function buildSpeakerTranscript(lines, selectedSpeaker, onSelect) {
  const counts = new Map();
  for (const l of lines) {
    const who = l.speaker || 'Unknown speaker';
    counts.set(who, (counts.get(who) || 0) + 1);
  }
  const speakers = [...counts.keys()];
  const box = el('div', { class: 'transcript' });
  const renderLines = (who) => {
    const filtered = who ? lines.filter((l) => (l.speaker || 'Unknown speaker') === who) : lines;
    const nodes = filtered.length
      ? filtered.map((l) => el('div', {}, el('span', { class: 'ln-time' }, l.time || hms(l.t)), ' ', el('span', { class: 'ln-who' }, l.speaker || 'Unknown speaker'), ': ', l.text))
      : [el('span', { class: 'sub' }, 'Waiting for someone to speak… (captions must be on)')];
    box.replaceChildren(...nodes);
    box.scrollTop = box.scrollHeight;
  };

  let chips = null;
  if (speakers.length > 0) {
    const chipRow = el('div', { class: 'speaker-chips' });
    const updateChips = (active) => {
      chipRow.replaceChildren(
        el('button', {
          class: `speaker-chip${!active ? ' active' : ''}`,
          onclick: () => { onSelect(null); updateChips(null); renderLines(null); },
        }, `All (${lines.length})`),
        ...speakers.map((sp) => el('button', {
          class: `speaker-chip${active === sp ? ' active' : ''}`,
          onclick: () => {
            const next = active === sp ? null : sp;
            onSelect(next);
            updateChips(next);
            renderLines(next);
          },
        }, `${sp} (${counts.get(sp)})`)),
      );
    };
    updateChips(selectedSpeaker);
    chips = chipRow;
  }
  renderLines(selectedSpeaker);
  return { chips, box };
}

function renderLive(sessions) {
  const box = $('live-list');
  box.replaceChildren();
  $('status-sub').textContent = sessions.length
    ? `Transcribing ${sessions.length} meeting${sessions.length > 1 ? 's' : ''}`
    : 'Google Meet → Daily Diary → Brain';
  for (const sess of sessions) {
    const recent = sess.lines.slice(-40);
    const activeSpeaker = liveSpeakerFilter.get(sess.id) || null;
    const { chips, box: transcript } = buildSpeakerTranscript(
      recent,
      activeSpeaker,
      (sp) => { if (sp) liveSpeakerFilter.set(sess.id, sp); else liveSpeakerFilter.delete(sess.id); },
    );
    box.append(
      el('div', { class: 'card live' },
        el('div', { class: 'live-head' },
          el('div', {},
            el('div', { class: 'live-title' }, el('span', { class: 'dot' }), sess.title),
            el('div', { class: 'sub' },
              `Since ${hm(sess.startedAt)} · ${sess.totalLines} lines · ${sess.speakers.length} speaker${sess.speakers.length === 1 ? '' : 's'}`,
              sess.part > 1 ? ` · part ${sess.part}` : '')),
          el('button', {
            class: 'btn-accent',
            onclick: async (e) => {
              e.target.disabled = true;
              e.target.textContent = 'Sending…';
              await bg({ type: 'END_SESSION', tabId: sess.tabId }).catch(() => {});
            },
          }, 'End & send to Diary')),
        chips,
        transcript));
    transcript.scrollTop = transcript.scrollHeight;
  }
}

function renderQueue(outbox) {
  $('queue-box').classList.toggle('hidden', !outbox.length);
  if (!outbox.length) return;
  $('queue-title').textContent = `${outbox.length} meeting${outbox.length > 1 ? 's' : ''} waiting to sync`;
  $('queue-list').replaceChildren(...outbox.map((j) =>
    el('div', { class: 'q-item' },
      el('div', {}, el('strong', {}, j.title), ` · ${j.date} ${hm(j.start)}-${hm(j.end)} · ${j.lines.length} lines`),
      el('div', { class: 'sub' }, j.stage === 'transcript' ? 'Next: save transcript to Brain' : 'Transcript saved ✓ · Next: Daily Diary summary'),
      j.error ? el('div', { class: 'q-err' }, j.error) : null)));
}

function renderHistory(history) {
  const list = $('history-list');
  if (!history.length) {
    list.replaceChildren(el('div', { class: 'sub' }, 'Nothing yet. Meetings appear here once the Daily Diary has summarised them.'));
    return;
  }
  list.replaceChildren(...history.map((h) =>
    el('div', { class: 'item' },
      el('strong', {}, h.title, h.part > 1 ? ` (part ${h.part})` : ''),
      el('div', { class: 'sub' }, `${h.date} ${h.slot} · ${h.lineCount} lines · ${h.participants.join(', ')}`),
      h.summary ? el('div', { class: 'summary' }, h.summary) : null,
      el('div', { class: 'sub' }, `Saved to Brain ${ago(h.syncedAt)} ago · ${h.savedItems} item${h.savedItems === 1 ? '' : 's'} created`))));
}

async function loadBrainTranscripts() {
  const list = $('brain-list');
  list.replaceChildren(el('div', { class: 'sub' }, 'Loading…'));
  try {
    const { data } = await bg({ type: 'API', path: '/api/apps/records?app_id=aura_meetings' });
    const allRecs = data.records || [];
    const summaries = allRecs.filter((r) => r.record_type === 'meeting_summary');
    const transcripts = allRecs.filter((r) => r.record_type === 'transcript');
    if (!summaries.length && !transcripts.length) {
      list.replaceChildren(el('div', { class: 'sub' }, 'No meetings stored yet.'));
      return;
    }
    const items = [];
    const usedTranscripts = new Set();
    for (const s of summaries) {
      let sp = {};
      try { sp = JSON.parse(s.payload_json || '{}'); } catch { /* keep empty */ }
      const slotKey = `${sp.due_date || ''}|${sp.hour_slot || ''}`;
      const match = transcripts.find((t) => {
        if (usedTranscripts.has(t.id)) return false;
        let tp = {};
        try { tp = JSON.parse(t.payload_json || '{}'); } catch { return false; }
        return sp.due_date && `${tp.due_date || ''}|${tp.hour_slot || ''}` === slotKey;
      });
      let tp = {};
      if (match) {
        usedTranscripts.add(match.id);
        try { tp = JSON.parse(match.payload_json || '{}'); } catch { /* keep empty */ }
      }
      const rawLines = tp.transcript || [];
      let body = null;
      if (rawLines.length) {
        let activeSp = null;
        const { chips, box: transcriptBox } = buildSpeakerTranscript(rawLines, null, (sp) => { activeSp = sp; });
        body = el('div', { class: 'hidden' }, chips, transcriptBox);
      }
      const participants = (sp.participants && sp.participants.length ? sp.participants : tp.participants) || [];
      items.push(el('div', { class: 'item' },
        el('strong', {}, tp.meeting_title || s.title),
        el('div', { class: 'sub' }, `${sp.due_date || ''} ${sp.hour_slot || ''}${participants.length ? ' · ' + participants.join(', ') : ''}`),
        sp.summary || s.summary ? el('div', { class: 'summary' }, sp.summary || s.summary) : null,
        body ? el('button', { class: 'link', onclick: () => body.classList.toggle('hidden') }, `Tap speaker / transcript (${tp.line_count || rawLines.length} lines)`) : null,
        body));
    }
    for (const r of transcripts) {
      if (usedTranscripts.has(r.id)) continue;
      let p = {};
      try { p = JSON.parse(r.payload_json || '{}'); } catch { /* keep empty */ }
      const rawLines = p.transcript || [];
      const { chips, box: transcriptBox } = buildSpeakerTranscript(rawLines, null, () => {});
      const body = el('div', { class: 'hidden' }, chips, transcriptBox);
      items.push(el('div', { class: 'item' },
        el('strong', {}, p.meeting_title || r.title),
        el('div', { class: 'sub' }, `${p.due_date || ''} ${p.hour_slot || ''} · ${(p.participants || []).join(', ')}`),
        el('button', { class: 'link', onclick: () => body.classList.toggle('hidden') }, `Tap speaker / transcript (${p.line_count || rawLines.length} lines)`),
        body));
    }
    list.replaceChildren(...items);
  } catch (e) {
    list.replaceChildren(el('div', { class: 'err' }, e.message));
  }
}

// ---------- current tab ----------
async function checkCurrentTab() {
  const [tab] = await chrome.tabs.query({ active: true, currentWindow: true }).catch(() => []);
  if (!tab || !/^https:\/\/meet\.google\.com\/[a-z]{3}-[a-z]{4}-[a-z]{3}/i.test(tab.url || '')) return;
  const status = await chrome.tabs.sendMessage(tab.id, { type: 'GET_STATUS' }).catch(() => null);
  if (!status || status.capturing) return;
  const btn = $('btn-this-tab');
  btn.classList.remove('hidden');
  btn.onclick = async () => {
    const r = await chrome.tabs.sendMessage(tab.id, { type: 'START_CAPTURE' }).catch(() => null);
    btn.textContent = r && r.inCall ? 'Transcribing this meeting ✓' : 'Will start transcribing when you join the call';
    btn.disabled = true;
  };
}

async function checkPermissions() {
  const ok = await chrome.permissions.contains({ origins: [MEET_ORIGIN] }).catch(() => true);
  $('perm-banner').classList.toggle('hidden', ok);
}

// ---------- actions ----------
$('btn-login').onclick = async () => {
  showErr('auth-err', '');
  let url;
  try {
    url = new URL($('srv-url').value.trim());
  } catch {
    showErr('auth-err', 'Enter a valid server URL, e.g. http://127.0.0.1:10000');
    return;
  }
  const serverUrl = url.origin;
  // Must run first, inside the click, to count as a user gesture. Already-granted
  // origins (localhost, the Render URL, Meet) return immediately without a prompt.
  // Match patterns cannot carry a port; a port-less pattern covers every port.
  await chrome.permissions.request({ origins: [`${url.protocol}//${url.hostname}/*`, MEET_ORIGIN] }).catch(() => false);

  const email = $('login-email').value.trim();
  const password = $('login-pass').value;
  if (!email || !password) {
    showErr('auth-err', 'Enter your email and password.');
    return;
  }
  $('btn-login').disabled = true;
  try {
    await chrome.storage.local.set({ auth: { serverUrl } });
    const { data } = await bg({ type: 'API', path: '/api/auth/login', method: 'POST', body: { email, password } });
    await chrome.storage.local.set({ auth: { serverUrl, token: data.token, user: data.user, expired: false } });
    $('login-pass').value = '';
    bg({ type: 'SYNC_NOW' }).catch(() => {});
    await render();
    checkPermissions();
  } catch (e) {
    showErr('auth-err', e.message);
  } finally {
    $('btn-login').disabled = false;
  }
};

$('btn-relogin').onclick = async () => {
  const { auth } = await chrome.storage.local.get('auth');
  await chrome.storage.local.set({ auth: { ...auth, expired: true } });
};

$('btn-logout').onclick = async () => {
  const { auth } = await chrome.storage.local.get('auth');
  await chrome.storage.local.set({ auth: { serverUrl: auth && auth.serverUrl, user: auth && auth.user } });
};

$('btn-grant').onclick = async () => {
  await chrome.permissions.request({ origins: [MEET_ORIGIN] }).catch(() => false);
  checkPermissions();
};

$('btn-join').onclick = async () => {
  showErr('join-err', '');
  try {
    await bg({ type: 'JOIN_MEETING', url: $('meet-url').value, title: $('meet-title').value });
    $('meet-url').value = '';
    $('meet-title').value = '';
  } catch (e) {
    showErr('join-err', e.message);
  }
};

$('btn-sync').onclick = () => bg({ type: 'SYNC_NOW' }).catch(() => {});
$('btn-load-brain').onclick = loadBrainTranscripts;

$('btn-ask').onclick = async () => {
  const message = $('ask-q').value.trim();
  if (!message) return;
  $('ask-reply').textContent = 'Asking AURA…';
  try {
    const { askConvId = 0 } = await chrome.storage.local.get('askConvId');
    const body = { source_app: 'aura_meetings', message, local_time: hm(Date.now()) };
    if (askConvId > 0) body.conversation_id = askConvId;
    const { data } = await bg({
      type: 'API',
      path: '/api/brain/chat',
      method: 'POST',
      body,
    });
    if (data && data.conversation_id > 0) {
      await chrome.storage.local.set({ askConvId: data.conversation_id });
    }
    $('ask-reply').textContent = data.reply || '(no reply)';
  } catch (e) {
    $('ask-reply').textContent = `Error: ${e.message}`;
  }
};
$('ask-q').addEventListener('keydown', (e) => { if (e.key === 'Enter') $('btn-ask').click(); });

async function saveSettings() {
  await chrome.storage.local.set({
    settings: { autoCapture: $('set-auto').checked, joinMuted: $('set-muted').checked, selfName: $('set-name').value.trim() },
  });
}
$('set-auto').onchange = saveSettings;
$('set-muted').onchange = saveSettings;
$('set-name').onchange = saveSettings;

document.querySelectorAll('.tab').forEach((btn) => {
  btn.onclick = () => {
    document.querySelectorAll('.tab').forEach((b) => b.classList.toggle('active', b === btn));
    document.querySelectorAll('.panel').forEach((p) => p.classList.toggle('active', p.id === `tab-${btn.dataset.tab}`));
  };
});

chrome.storage.onChanged.addListener((_changes, area) => {
  if (area === 'local') render();
});

render().then(() => {
  checkPermissions();
  checkCurrentTab();
});

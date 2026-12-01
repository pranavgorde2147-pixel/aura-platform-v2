const $ = (id) => document.getElementById(id);
let recognition = null;

async function getAuth() {
  return new Promise((resolve) => chrome.storage.local.get(['token', 'serverUrl', 'email', 'activeSession'], resolve));
}

async function api(path, opts = {}) {
  const { token, serverUrl } = await getAuth();
  const base = (serverUrl || 'https://aura-server1a-core.onrender.com').replace(/\/$/, '');
  const headers = { 'Content-Type': 'application/json', 'X-Aura-Client-App': 'aura_meetings', ...(opts.headers || {}) };
  if (token) headers['Authorization'] = `Bearer ${token}`;
  const res = await fetch(base + path, { ...opts, headers });
  const json = await res.json().catch(() => ({ ok: false, error: { message: `HTTP ${res.status}` } }));
  if (!res.ok || !json.ok) throw new Error(json?.error?.message || `Error ${res.status}`);
  return json.data;
}

function renderSession(session) {
  if (session?.recording) {
    $('btn-start-meet').classList.add('hidden');
    $('btn-stop-sync').classList.remove('hidden');
    $('meet-title').value = session.title || '';
    $('status-sub').textContent = `Listening: ${session.title || 'Active Meeting'}`;
  } else {
    $('btn-start-meet').classList.remove('hidden');
    $('btn-stop-sync').classList.add('hidden');
    $('status-sub').textContent = 'Autonomous Meeting Listener & Briefer';
  }
  const lines = session?.lines || [];
  $('live-transcript').textContent = lines.length ? lines.join('\n') : 'No active meeting lines yet.';
}

async function init() {
  const { token, serverUrl, email, activeSession } = await getAuth();
  if (serverUrl) $('srv-url').value = serverUrl;
  if (token) {
    $('auth-box').classList.add('hidden');
    $('main-box').classList.remove('hidden');
    $('user-label').textContent = email || 'Connected';
    renderSession(activeSession);
    loadMeetings();
  }
}

$('btn-login').onclick = async () => {
  $('auth-err').classList.add('hidden');
  const serverUrl = $('srv-url').value.trim().replace(/\/$/, '');
  const email = $('login-email').value.trim();
  const password = $('login-pass').value;
  try {
    await chrome.storage.local.set({ serverUrl });
    const data = await api('/api/auth/login', {
      method: 'POST',
      body: JSON.stringify({ email, password }),
    });
    await chrome.storage.local.set({ token: data.token, email });
    init();
  } catch (e) {
    $('auth-err').textContent = e.message;
    $('auth-err').classList.remove('hidden');
  }
};

$('btn-logout').onclick = async () => {
  await chrome.storage.local.remove(['token', 'email']);
  $('main-box').classList.add('hidden');
  $('auth-box').classList.remove('hidden');
};

document.querySelectorAll('.tab').forEach((btn) => {
  btn.onclick = () => {
    document.querySelectorAll('.tab').forEach((b) => b.classList.toggle('active', b === btn));
    document.querySelectorAll('.panel').forEach((p) => p.classList.toggle('active', p.id === `tab-${btn.dataset.tab}`));
    if (btn.dataset.tab === 'timeline') loadMeetings();
  };
});

$('btn-start-meet').onclick = async () => {
  const title = $('meet-title').value.trim() || `Meeting ${new Date().toLocaleTimeString().slice(0, 5)}`;
  const session = {
    recording: true,
    title,
    date: new Date().toISOString().slice(0, 10),
    startTime: new Date().toTimeString().slice(0, 5),
    lines: [`[${new Date().toTimeString().slice(0, 5)}] Session started: ${title}`],
  };
  await chrome.storage.local.set({ activeSession: session });
  renderSession(session);
};

$('btn-add-line').onclick = async () => {
  const txt = $('manual-line').value.trim();
  if (!txt) return;
  const { activeSession } = await getAuth();
  const session = activeSession || { recording: true, title: $('meet-title').value.trim() || 'Meeting', date: new Date().toISOString().slice(0, 10), startTime: new Date().toTimeString().slice(0, 5), lines: [] };
  session.lines.push(`[${new Date().toTimeString().slice(0, 5)}] Note: ${txt}`);
  $('manual-line').value = '';
  await chrome.storage.local.set({ activeSession: session });
  renderSession(session);
};

$('btn-mic-listen').onclick = () => {
  const SR = window.SpeechRecognition || window.webkitSpeechRecognition;
  if (!SR) {
    $('live-transcript').textContent += '\n[Mic speech API unavailable in popup; use Google Meet captions or manual note.]';
    return;
  }
  if (recognition) { recognition.stop(); recognition = null; $('btn-mic-listen').textContent = 'Mic Speech'; return; }
  recognition = new SR();
  recognition.continuous = true;
  recognition.lang = 'en-US';
  recognition.onresult = async (ev) => {
    const chunk = ev.results[ev.results.length - 1][0].transcript.trim();
    if (!chunk) return;
    const { activeSession } = await getAuth();
    const session = activeSession || { recording: true, title: $('meet-title').value.trim() || 'Meeting', date: new Date().toISOString().slice(0, 10), startTime: new Date().toTimeString().slice(0, 5), lines: [] };
    session.lines.push(`[${new Date().toTimeString().slice(0, 5)}] Mic: ${chunk}`);
    await chrome.storage.local.set({ activeSession: session });
    renderSession(session);
  };
  recognition.start();
  $('btn-mic-listen').textContent = 'Stop Mic';
};

$('btn-stop-sync').onclick = async () => {
  if (recognition) { recognition.stop(); recognition = null; }
  const { activeSession } = await getAuth();
  if (!activeSession) return;
  $('status-sub').textContent = 'Syncing & summarizing meeting to AURA...';
  try {
    const content = `Meeting Title: ${activeSession.title}\nTimeline Transcript:\n${(activeSession.lines || []).join('\n')}`;
    await api('/api/apps/ingest', {
      method: 'POST',
      body: JSON.stringify({
        source_app: 'aura_meetings',
        date: activeSession.date,
        hour_slot: `${activeSession.startTime}-${new Date().toTimeString().slice(0, 5)}`,
        content,
      }),
    });
    await chrome.storage.local.remove('activeSession');
    renderSession(null);
    loadMeetings();
  } catch (e) {
    $('status-sub').textContent = `Sync error: ${e.message}`;
  }
};

async function loadMeetings() {
  try {
    const data = await api('/api/apps/records?app_id=aura_meetings');
    const recs = data.records || [];
    $('meetings-list').innerHTML = recs.map((r) => {
      let p = {};
      try { p = JSON.parse(r.payload_json || '{}'); } catch {}
      return `<div class="item">
        <strong>${r.title}</strong>
        <div class="sub">${p.due_date || r.created_at} ${p.start_time || ''}</div>
        <div style="margin-top:4px;">${p.details || p.summary || r.payload_json}</div>
      </div>`;
    }).join('') || '<div class="sub">No meetings stored yet.</div>';
  } catch {}
}

$('btn-refresh-meets').onclick = loadMeetings;

$('btn-ask-brief').onclick = async () => {
  const q = $('brief-q').value.trim();
  if (!q) return;
  $('brief-reply').textContent = 'Asking AURA about your meetings...';
  try {
    const res = await api('/api/brain/chat', {
      method: 'POST',
      body: JSON.stringify({
        source_app: 'aura_meetings',
        message: q,
        local_time: new Date().toTimeString().slice(0, 5),
      }),
    });
    $('brief-reply').textContent = res.reply;
  } catch (e) {
    $('brief-reply').textContent = `Error: ${e.message}`;
  }
};

chrome.storage.onChanged.addListener((changes) => {
  if (changes.activeSession) renderSession(changes.activeSession.newValue);
});

init();

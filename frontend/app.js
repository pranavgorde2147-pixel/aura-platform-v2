const state = {
  token: localStorage.getItem('aura_token') || '',
  user: null,
  brain: null,
  isRegister: false,
  conversationId: 0,
  pendingConfirmToken: '',
  inspectedBrainId: '',
};

const $ = (id) => document.getElementById(id);

function toast(msg, isErr = false) {
  const el = $('toast');
  el.textContent = msg;
  el.style.borderColor = isErr ? '#ef5350' : '#5b8cff';
  el.classList.remove('hidden');
  setTimeout(() => el.classList.add('hidden'), 3600);
}

async function api(path, opts = {}) {
  const headers = opts.headers ? { ...opts.headers } : {};
  if (state.token) headers['Authorization'] = `Bearer ${state.token}`;
  if (!(opts.body instanceof FormData) && opts.body && !headers['Content-Type']) {
    headers['Content-Type'] = 'application/json';
  }
  let res;
  for (let attempt = 0; attempt < 4; attempt++) {
    try {
      res = await fetch(path, { ...opts, headers });
      if ((res.status === 502 || res.status === 503 || res.status === 504) && attempt < 3) {
        await new Promise((r) => setTimeout(r, 2000 * (attempt + 1)));
        continue;
      }
      break;
    } catch (e) {
      if (attempt < 3) {
        await new Promise((r) => setTimeout(r, 2000 * (attempt + 1)));
        continue;
      }
      throw e;
    }
  }
  const json = await res.json().catch(() => ({ ok: false, error: { message: `HTTP ${res.status}` } }));
  if (!res.ok || !json.ok) {
    throw new Error(json?.error?.message || `Request failed (${res.status})`);
  }
  return json.data;
}

function escapeHtml(s) {
  return String(s ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;');
}

// Auth
$('tab-login').onclick = () => {
  state.isRegister = false;
  $('tab-login').classList.add('active');
  $('tab-register').classList.remove('active');
  $('register-fields').classList.add('hidden');
  $('auth-submit').textContent = 'Sign In to AURA';
};

$('tab-register').onclick = () => {
  state.isRegister = true;
  $('tab-register').classList.add('active');
  $('tab-login').classList.remove('active');
  $('register-fields').classList.remove('hidden');
  $('auth-submit').textContent = 'Create Account & Provision Brain';
};

$('auth-form').onsubmit = async (e) => {
  e.preventDefault();
  $('auth-error').classList.add('hidden');
  try {
    const email = $('auth-email').value.trim();
    const password = $('auth-password').value;
    let data;
    if (state.isRegister) {
      data = await api('/api/auth/register', {
        method: 'POST',
        body: JSON.stringify({
          full_name: $('auth-name').value.trim(),
          email,
          password,
          role: $('auth-admin').checked ? 'admin' : 'user',
          client_app: 'aura_core',
        }),
      });
      toast(`Provisioned isolated Brain ${data.brain.brain_id}`);
    } else {
      data = await api('/api/auth/login', {
        method: 'POST',
        body: JSON.stringify({ email, password }),
      });
    }
    state.token = data.token;
    localStorage.setItem('aura_token', state.token);
    await bootApp();
  } catch (err) {
    $('auth-error').textContent = err.message;
    $('auth-error').classList.remove('hidden');
  }
};

$('btn-logout').onclick = () => {
  state.token = '';
  localStorage.removeItem('aura_token');
  $('app-shell').classList.add('hidden');
  $('auth-view').classList.remove('hidden');
};

// Navigation
const viewMeta = {
  home: ['AURA Home', 'Apps are doors. The Personal Brain is the destination.'],
  brain: ['Personal Brain', 'Conversational AI, Memory Explorer, Preferences & Knowledge Graph'],
  vault: ['My Vault', 'Manage private documents, categories, backups & version recovery'],
  apps: ['Applications', 'Connected AURA applications sharing one permission-controlled Brain'],
  oop: ['OOP Architecture (Presentation)', 'C++17 Abstraction, Inheritance, Polymorphism, Encapsulation, RAII & Composition'],
  settings: ['AI Settings', 'External AI provider configuration (AES-256-GCM encrypted)'],
  account: ['Account & Security', 'Ownership verification, export & explicit Brain deletion'],
};

document.querySelectorAll('.nav-btn').forEach((btn) => {
  btn.onclick = () => switchView(btn.dataset.view);
});

async function switchView(name) {
  document.querySelectorAll('.nav-btn').forEach((b) => b.classList.toggle('active', b.dataset.view === name));
  document.querySelectorAll('.view').forEach((v) => v.classList.toggle('active', v.id === `view-${name}`));
  const [title, sub] = viewMeta[name] || ['AURA', ''];
  $('view-title').textContent = title;
  $('view-subtitle').textContent = sub;

  if (name === 'home') await loadHome();
  else if (name === 'brain') await Promise.all([loadMemories(), loadPreferences(), loadRelationships()]);
  else if (name === 'vault') await Promise.all([loadDocuments(), loadVersions()]);
  else if (name === 'apps') await Promise.all([loadApps(), loadAppRecords()]);
  else if (name === 'oop') loadOopView();
  else if (name === 'settings') await loadAiSettings();
  else if (name === 'account') await loadAccount();
}

async function bootApp() {
  try {
    const me = await api('/api/auth/me');
    state.user = me.user;
    state.brain = me.brain;
    state.inspectedBrainId = me.brain.brain_id;
    $('auth-view').classList.add('hidden');
    $('app-shell').classList.remove('hidden');
    $('nav-brain-id').textContent = me.brain.brain_id;
    $('nav-user-info').textContent = `${me.user.full_name} (${me.user.role})`;
    $('badge-ai-identity').textContent = `AI: ${me.brain.ai_identity}`;
    await switchView('home');
  } catch {
    $('app-shell').classList.add('hidden');
    $('auth-view').classList.remove('hidden');
  }
}

async function loadHome() {
  const [sum, tl, apps] = await Promise.all([
    api('/api/brain/summary'),
    api('/api/brain/timeline?limit=8'),
    api('/api/apps'),
  ]);
  $('home-stats').innerHTML = [
    ['Memories', sum.counts.memories],
    ['Preferences', sum.counts.preferences],
    ['Documents', sum.counts.documents],
    ['App Records', sum.counts.application_records],
  ].map(([k, v]) => `<div class="stat-box"><div class="muted">${k}</div><div class="stat-val">${v}</div></div>`).join('');

  $('home-timeline').innerHTML = (tl.timeline || []).map((e) => `
    <div class="record-item">
      <div class="record-head"><strong>${escapeHtml(e.title)}</strong><span class="pill subtle">${escapeHtml(e.source_app)}</span></div>
      <div class="muted">${escapeHtml(e.description)}</div>
      <div class="muted" style="font-size:0.75rem;margin-top:4px;">${escapeHtml(e.event_time)}</div>
    </div>
  `).join('') || '<div class="muted">No timeline events yet.</div>';

  $('home-apps').innerHTML = (apps.applications || []).map((a) => `
    <div class="app-chip">
      <strong>${escapeHtml(a.name)}</strong>
      <div class="muted" style="font-size:0.82rem;margin-top:4px;">${escapeHtml(a.description)}</div>
    </div>
  `).join('');
}

// Chat
async function sendBrainChat(msgText, previewOnly = false) {
  if (!msgText) return;
  let bubble = null;
  let textNode = null;
  if (!previewOnly) {
    appendChatBubble('user', msgText);
    const box = $('chat-messages');
    bubble = document.createElement('div');
    bubble.className = 'msg assistant';
    textNode = document.createElement('div');
    textNode.textContent = 'Thinking...';
    bubble.appendChild(textNode);
    box.appendChild(bubble);
    box.scrollTop = box.scrollHeight;
  }
  try {
    const resp = await fetch('/api/brain/chat/stream', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        ...(state.token ? { Authorization: `Bearer ${state.token}` } : {}),
      },
      body: JSON.stringify({
        message: msgText,
        conversation_id: state.conversationId,
        source_app: 'aura_home',
        local_time: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', hour12: false }),
      }),
    });
    if (!resp.ok || !resp.body) {
      const errJson = await resp.json().catch(() => ({}));
      throw new Error(errJson?.error?.message || `HTTP ${resp.status}`);
    }
    const reader = resp.body.getReader();
    const decoder = new TextDecoder();
    let fullReply = '';
    let finalMeta = {};
    let buffer = '';
    if (textNode) textNode.textContent = '';
    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });
      const parts = buffer.split('\n\n');
      buffer = parts.pop() || '';
      for (const part of parts) {
        if (!part.startsWith('data: ')) continue;
        const evt = JSON.parse(part.slice(6));
        if (evt.delta) {
          fullReply += evt.delta;
          if (previewOnly) $('home-chat-result').textContent = fullReply;
          else if (textNode) {
            textNode.textContent = fullReply;
            $('chat-messages').scrollTop = $('chat-messages').scrollHeight;
          }
        }
        if (evt.done) finalMeta = evt;
      }
    }
    state.conversationId = finalMeta.conversation_id || state.conversationId;
    if (previewOnly && !fullReply) $('home-chat-result').textContent = finalMeta.reply || '';
    if (bubble) {
      const tools = finalMeta.tool_executions || [];
      const audit = finalMeta.audit_trail || [];
      if (tools.length > 0 || audit.length > 0) {
        const metaDiv = document.createElement('div');
        metaDiv.className = 'msg-tools';
        const parts = [];
        if (tools.length) parts.push('Tools: ' + tools.map((x) => `${x.tool}(${x.ok ? 'verified' : x.confirmation_required ? 'confirm' : 'err'})`).join(', '));
        if (audit.length) parts.push('Brain Audit: ' + audit.map((a) => `${a.table}:${a.count}`).join(' • '));
        metaDiv.textContent = parts.join(' | ');
        bubble.appendChild(metaDiv);
      }
    }
    if (finalMeta.pending_confirmation && finalMeta.pending_confirmation.confirmation_token) {
      state.pendingConfirmToken = finalMeta.pending_confirmation.confirmation_token;
      $('pending-confirm-text').textContent = finalMeta.pending_confirmation.message;
      $('pending-confirm-box').classList.remove('hidden');
    }
    await Promise.all([loadMemories(), loadPreferences()]);
  } catch (err) {
    if (previewOnly) $('home-chat-result').textContent = `Error: ${err.message}`;
    else if (textNode) textNode.textContent = `Error: ${err.message}`;
    else appendChatBubble('assistant', `Error: ${err.message}`);
  }
}

function appendChatBubble(role, text, tools = []) {
  const box = $('chat-messages');
  const div = document.createElement('div');
  div.className = `msg ${role}`;
  div.textContent = text;
  if (tools.length > 0) {
    const t = document.createElement('div');
    t.className = 'msg-tools';
    t.textContent = 'Tools: ' + tools.map((x) => `${x.tool}(${x.ok ? 'verified' : x.confirmation_required ? 'confirm' : 'err'})`).join(', ');
    div.appendChild(t);
  }
  box.appendChild(div);
  box.scrollTop = box.scrollHeight;
}

$('home-chat-send').onclick = () => sendBrainChat($('home-chat-input').value.trim(), true);
$('brain-chat-send').onclick = () => {
  const val = $('brain-chat-input').value.trim();
  $('brain-chat-input').value = '';
  sendBrainChat(val, false);
};

$('btn-confirm-yes').onclick = async () => {
  if (!state.pendingConfirmToken) return;
  try {
    await api('/api/brain/chat/confirm', {
      method: 'POST',
      body: JSON.stringify({ confirmation_token: state.pendingConfirmToken }),
    });
    toast('Deletion confirmed, executed, and verified in SQLite');
    appendChatBubble('assistant', 'Confirmed and verified: record deleted from your Brain database.');
    state.pendingConfirmToken = '';
    $('pending-confirm-box').classList.add('hidden');
    await Promise.all([loadMemories(), loadPreferences()]);
  } catch (err) {
    toast(err.message, true);
  }
};

$('btn-confirm-no').onclick = () => {
  state.pendingConfirmToken = '';
  $('pending-confirm-box').classList.add('hidden');
  appendChatBubble('assistant', 'Deletion cancelled. No changes were made.');
};

// Memories & Preferences
$('btn-new-memory').onclick = () => $('memory-form').classList.toggle('hidden');
$('btn-save-memory').onclick = async () => {
  try {
    await api('/api/brain/memories', {
      method: 'POST',
      body: JSON.stringify({
        title: $('mem-title').value.trim(),
        content: $('mem-content').value.trim(),
        category: $('mem-category').value.trim() || 'General',
        memory_type: $('mem-type').value,
      }),
    });
    $('mem-title').value = '';
    $('mem-content').value = '';
    $('memory-form').classList.add('hidden');
    toast('Memory saved & verified');
    await loadMemories();
  } catch (err) { toast(err.message, true); }
};

$('btn-mem-search').onclick = loadMemories;
async function loadMemories() {
  const q = encodeURIComponent($('mem-search').value.trim());
  const t = encodeURIComponent($('mem-type-filter').value);
  const data = await api(`/api/brain/memories?q=${q}&memory_type=${t}`);
  $('memories-list').innerHTML = (data.memories || []).map((m) => `
    <div class="record-item">
      <div class="record-head">
        <span class="record-title">#${m.id} ${escapeHtml(m.title)}</span>
        <span class="pill subtle">${escapeHtml(m.category)} &bull; ${escapeHtml(m.memory_type)}</span>
      </div>
      <div>${escapeHtml(m.content)}</div>
      <div class="filter-row" style="margin-top:8px;margin-bottom:0;">
        <span class="muted" style="font-size:0.78rem;">Source: ${escapeHtml(m.source_app)} &bull; v${m.version}</span>
        <button class="btn-ghost" onclick="editMemoryPrompt(${m.id}, '${escapeHtml(m.content).replace(/'/g, "\\'")}')">Edit</button>
        <button class="btn-danger" onclick="deleteMemory(${m.id})">Delete</button>
      </div>
    </div>
  `).join('') || '<div class="muted">No memories found.</div>';
}

window.editMemoryPrompt = async (id, oldContent) => {
  const next = prompt('Edit memory content:', oldContent);
  if (next === null) return;
  try {
    await api(`/api/brain/memories/${id}`, { method: 'PUT', body: JSON.stringify({ content: next }) });
    toast('Memory updated');
    await loadMemories();
  } catch (err) { toast(err.message, true); }
};

window.deleteMemory = async (id) => {
  if (!confirm(`Delete memory #${id}?`)) return;
  try {
    await api(`/api/brain/memories/${id}`, { method: 'DELETE' });
    toast('Memory deleted');
    await loadMemories();
  } catch (err) { toast(err.message, true); }
};

$('btn-add-pref').onclick = () => $('pref-form').classList.toggle('hidden');
$('btn-save-pref').onclick = async () => {
  try {
    await api('/api/brain/preferences', {
      method: 'POST',
      body: JSON.stringify({
        preference_key: $('pref-key').value.trim(),
        preference_value: $('pref-val').value.trim(),
        category: $('pref-cat').value.trim() || 'General',
      }),
    });
    $('pref-form').classList.add('hidden');
    toast('Preference saved');
    await loadPreferences();
  } catch (err) { toast(err.message, true); }
};

async function loadPreferences() {
  const data = await api('/api/brain/preferences');
  $('preferences-list').innerHTML = (data.preferences || []).map((p) => `
    <div class="record-item">
      <div class="record-head">
        <strong>${escapeHtml(p.preference_key)}</strong>
        <span class="pill subtle">${escapeHtml(p.category)}</span>
      </div>
      <div>Value: <code>${escapeHtml(p.preference_value)}</code></div>
    </div>
  `).join('') || '<div class="muted">No preferences stored.</div>';
}

async function loadRelationships() {
  const data = await api('/api/brain/relationships');
  $('relationships-list').innerHTML = (data.relationships || []).map((r) => `
    <div class="record-item">
      <strong>${escapeHtml(r.source_title)}</strong> &mdash;[${escapeHtml(r.relation_type)}]&rarr; <strong>${escapeHtml(r.target_title)}</strong>
    </div>
  `).join('') || '<div class="muted">No linked knowledge relationships yet.</div>';
}

// Vault Documents
$('upload-form').onsubmit = async (e) => {
  e.preventDefault();
  const file = $('upload-file').files[0];
  if (!file) return;
  const fd = new FormData();
  fd.append('file', file);
  fd.append('category', $('upload-category').value.trim() || 'General');
  fd.append('media_type', $('upload-media-type').value);
  try {
    await api('/api/vault/documents', { method: 'POST', body: fd });
    $('upload-file').value = '';
    toast('File uploaded to isolated Brain storage');
    await Promise.all([loadDocuments(), loadVersions()]);
  } catch (err) { toast(err.message, true); }
};

async function loadDocuments() {
  const data = await api('/api/vault/documents');
  $('documents-list').innerHTML = (data.documents || []).map((d) => `
    <div class="record-item">
      <div class="record-head">
        <strong>#${d.id} ${escapeHtml(d.filename)}</strong>
        <span class="pill subtle">${escapeHtml(d.category)} &bull; ${d.size_bytes} B</span>
      </div>
      <div class="muted">Path: <code>${escapeHtml(d.storage_rel_path)}</code></div>
      <div class="btn-group" style="margin-top:8px;">
        <a class="btn-secondary" href="/api/vault/documents/${d.id}/download?token=${encodeURIComponent(state.token)}" target="_blank">Download</a>
        <button class="btn-ghost" onclick="moveDoc(${d.id})">Move/Rename</button>
        <button class="btn-danger" onclick="deleteDoc(${d.id})">Delete</button>
      </div>
    </div>
  `).join('') || '<div class="muted">No files in your Vault yet.</div>';
}

$('special-upload-form').onsubmit = async (e) => {
  e.preventDefault();
  const file = $('special-file').files[0];
  if (!file) return;
  const fd = new FormData();
  fd.append('file', file);
  fd.append('doc_label', $('special-label').value.trim());
  fd.append('doc_details', $('special-details').value.trim());
  try {
    await api('/api/vault/special-documents', {
      method: 'POST',
      headers: { 'X-Aura-Client-App': 'aura_core' },
      body: fd,
    });
    $('special-file').value = '';
    $('special-label').value = '';
    $('special-details').value = '';
    toast('Saved to Special Document Vault (AURA Core Exclusive)');
    await Promise.all([loadDocuments(), loadVersions()]);
  } catch (err) { toast(err.message, true); }
};

window.moveDoc = async (id) => {
  const cat = prompt('New category name (e.g. Finance):');
  if (!cat) return;
  try {
    await api(`/api/vault/documents/${id}`, { method: 'PUT', body: JSON.stringify({ category: cat }) });
    toast('Document category updated');
    await loadDocuments();
  } catch (err) { toast(err.message, true); }
};

window.deleteDoc = async (id) => {
  if (!confirm(`Delete document #${id}?`)) return;
  try {
    await api(`/api/vault/documents/${id}`, { method: 'DELETE' });
    toast('Document deleted');
    await loadDocuments();
  } catch (err) { toast(err.message, true); }
};

async function loadVersions() {
  const data = await api('/api/vault/versions');
  $('versions-list').innerHTML = (data.versions || []).map((v) => `
    <div class="record-item">
      <div class="record-head">
        <strong>${escapeHtml(v.target_table)} #${v.target_record_id} (v${v.version_number})</strong>
        <button class="btn-secondary" onclick="restoreVersion(${v.id})">Restore</button>
      </div>
      <div class="muted">Changed by ${escapeHtml(v.changed_by)} at ${escapeHtml(v.created_at)}</div>
    </div>
  `).join('') || '<div class="muted">No version history yet.</div>';
}

window.restoreVersion = async (vid) => {
  try {
    await api(`/api/vault/versions/${vid}/restore`, { method: 'POST' });
    toast('Restored version snapshot');
    await Promise.all([loadMemories(), loadPreferences(), loadVersions()]);
  } catch (err) { toast(err.message, true); }
};

$('btn-vault-export').onclick = async () => {
  const data = await api('/api/vault/export', { method: 'POST' });
  const blob = new Blob([JSON.stringify(data.bundle, null, 2)], { type: 'application/json' });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = data.export_file || 'aura_vault_export.json';
  a.click();
  toast('Vault exported');
};

$('btn-vault-backup').onclick = async () => {
  const data = await api('/api/vault/backup', { method: 'POST' });
  toast(`SQLite backup created: ${data.backup_file}`);
};

if ($('btn-e2ee-backup')) {
  $('btn-e2ee-backup').onclick = async () => {
    const passphrase = $('e2ee-pass').value;
    if (!passphrase || passphrase.length < 6) { toast('Enter a passphrase (min 6 chars)', true); return; }
    try {
      const data = await api('/api/brain/backup/encrypted', {
        method: 'POST',
        body: JSON.stringify({ passphrase }),
      });
      const blob = new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = data.backup_file || 'brain_e2ee.aurabak';
      a.click();
      toast(`E2EE Backup downloaded (${data.size_bytes} bytes, AES-256-GCM)`);
    } catch (err) { toast(err.message, true); }
  };
}

if ($('btn-e2ee-restore')) {
  $('btn-e2ee-restore').onclick = async () => {
    const passphrase = $('e2ee-pass').value;
    const file = $('e2ee-file').files[0];
    if (!passphrase || passphrase.length < 6 || !file) { toast('Provide passphrase & .aurabak file', true); return; }
    try {
      const raw = JSON.parse(await file.text());
      const res = await api('/api/brain/restore/encrypted', {
        method: 'POST',
        body: JSON.stringify({ passphrase, encrypted_payload: raw.encrypted_payload || '' }),
      });
      toast(`Brain restored (${res.size_bytes} bytes)! Reloading...`);
      await Promise.all([loadMemories(), loadPreferences(), loadAppRecords()]);
    } catch (err) { toast(err.message, true); }
  };
}

// Applications
$('app-record-form').onsubmit = async (e) => {
  e.preventDefault();
  try {
    await api('/api/apps/records', {
      method: 'POST',
      body: JSON.stringify({
        app_id: $('app-select').value,
        record_type: 'entry',
        title: $('app-rec-title').value.trim(),
        category: $('app-rec-cat').value.trim() || 'General',
        summary: $('app-rec-summary').value.trim(),
        payload: { summary: $('app-rec-summary').value.trim() },
      }),
    });
    $('app-rec-title').value = '';
    $('app-rec-summary').value = '';
    toast('App record contributed to Personal Brain & Timeline');
    await loadAppRecords();
  } catch (err) { toast(err.message, true); }
};

async function loadApps() {
  const data = await api('/api/apps');
  $('apps-registry-list').innerHTML = (data.applications || []).map((a) => `
    <div class="record-item">
      <div class="record-head"><strong>${escapeHtml(a.name)}</strong><span class="pill subtle">${escapeHtml(a.category)}</span></div>
      <div class="muted">${escapeHtml(a.description)}</div>
    </div>
  `).join('');
}

const calState = {
  year: new Date().getFullYear(),
  month: new Date().getMonth(),
  selectedDate: new Date().toISOString().slice(0, 10),
  records: [],
};

function parsePayload(r) {
  try { return JSON.parse(r.payload_json || '{}'); } catch { return {}; }
}

function renderCalendar() {
  const names = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
  $('cal-month-label').textContent = `${names[calState.month]} ${calState.year}`;
  const firstDay = new Date(calState.year, calState.month, 1).getDay();
  const daysInMonth = new Date(calState.year, calState.month + 1, 0).getDate();
  const todayStr = new Date().toISOString().slice(0, 10);

  const byDate = {};
  for (const r of calState.records) {
    const p = parsePayload(r);
    if (p.due_date) {
      byDate[p.due_date] = byDate[p.due_date] || [];
      byDate[p.due_date].push({ ...r, payload: p });
    }
  }

  let html = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'].map((d) => `<div class="cal-head">${d}</div>`).join('');
  for (let i = 0; i < firstDay; i++) html += '<div></div>';
  for (let day = 1; day <= daysInMonth; day++) {
    const m = String(calState.month + 1).padStart(2, '0');
    const dd = String(day).padStart(2, '0');
    const dateStr = `${calState.year}-${m}-${dd}`;
    const items = byDate[dateStr] || [];
    const cls = ['cal-day', dateStr === todayStr ? 'today' : '', dateStr === calState.selectedDate ? 'selected' : ''].join(' ');
    html += `<div class="${cls}" onclick="selectCalDay('${dateStr}')">
      <span>${day}</span>
      ${items.length ? `<span class="cal-dot">${items.length} item${items.length > 1 ? 's' : ''}</span>` : ''}
    </div>`;
  }
  $('cal-grid').innerHTML = html;

  const dayItems = (byDate[calState.selectedDate] || []).slice().sort((a, b) =>
    (a.payload.start_time || '').localeCompare(b.payload.start_time || '')
  );
  const diaryItems = dayItems.filter((x) => x.app_id === 'aura_diary');
  const schedItems = dayItems.filter((x) => x.app_id !== 'aura_diary');
  let agendaHtml = '';
  if (diaryItems.length) {
    agendaHtml += `<strong>Hourly Daily Diary (${calState.selectedDate}):</strong><br/>` + diaryItems.map((x) => {
      const kps = Array.isArray(x.payload.key_points) ? ` — Key points: ${x.payload.key_points.map(escapeHtml).join('; ')}` : '';
      return `&bull; <code>${escapeHtml(x.payload.hour_slot || x.payload.start_time || 'Hour')}</code> <strong>${escapeHtml(x.title)}</strong>: ${escapeHtml(x.payload.summary || x.payload.details || '')}${kps}`;
    }).join('<br/>') + '<br/><br/>';
  }
  if (schedItems.length) {
    agendaHtml += `<strong>Events, Tasks &amp; Alerts (${calState.selectedDate}):</strong><br/>` + schedItems.map((x) =>
      `&bull; [${escapeHtml(x.app_id)}] <strong>${escapeHtml(x.title)}</strong> ${x.payload.start_time ? '@ ' + escapeHtml(x.payload.start_time) : ''} (${escapeHtml(x.payload.status || 'scheduled')})`
    ).join('<br/>');
  }
  $('cal-day-agenda').innerHTML = agendaHtml || `No diary entries, events, or tasks for ${calState.selectedDate}.`;
}

window.selectCalDay = (dateStr) => {
  calState.selectedDate = dateStr;
  renderCalendar();
};

$('cal-prev').onclick = () => {
  calState.month--;
  if (calState.month < 0) { calState.month = 11; calState.year--; }
  renderCalendar();
};

$('cal-next').onclick = () => {
  calState.month++;
  if (calState.month > 11) { calState.month = 0; calState.year++; }
  renderCalendar();
};

async function runPlanner(horizon) {
  $('cal-day-agenda').textContent = `AURA AI is framing your ${horizon} schedule...`;
  try {
    const res = await api('/api/apps/plan-schedule', {
      method: 'POST',
      body: JSON.stringify({ horizon, goal: $('plan-goal').value.trim() }),
    });
    toast(`Framed ${horizon} schedule (${(res.tool_executions || []).length} items created)!`);
    await loadAppRecords();
    $('cal-day-agenda').textContent = res.summary || 'Schedule updated in Dynamic Calendar, Tasks & Notification Hub.';
  } catch (err) {
    $('cal-day-agenda').textContent = `Error: ${err.message}`;
    toast(err.message, true);
  }
}

$('btn-plan-tomorrow').onclick = () => runPlanner('tomorrow');
$('btn-plan-month').onclick = () => runPlanner('next_month');

window.completeAppRecord = async (id) => {
  try {
    await api(`/api/apps/records/${id}`, { method: 'PUT', body: JSON.stringify({ status: 'completed' }) });
    toast('Marked completed');
    await loadAppRecords();
  } catch (err) { toast(err.message, true); }
};

window.deleteAppRecord = async (id) => {
  try {
    await api(`/api/apps/records/${id}`, { method: 'DELETE' });
    toast('Removed record');
    await loadAppRecords();
  } catch (err) { toast(err.message, true); }
};

async function loadAppRecords() {
  const data = await api('/api/apps/records');
  const records = data.records || [];
  calState.records = records;
  renderCalendar();

  const notifs = records.filter((r) => r.app_id === 'aura_notifications' || r.app_id === 'aura_tasks');
  $('notification-hub-list').innerHTML = notifs.map((r) => {
    const p = parsePayload(r);
    return `
      <div class="record-item">
        <div class="record-head">
          <strong>${escapeHtml(r.title)}</strong>
          <span class="pill">${escapeHtml((p.priority || 'normal').toUpperCase())} &bull; ${escapeHtml(p.status || 'pending')}</span>
        </div>
        <div class="muted">${p.due_date ? `Due: <code>${escapeHtml(p.due_date)}</code> ${escapeHtml(p.start_time || '')} &bull; ` : ''}${escapeHtml(p.details || r.payload_json)}</div>
        <div class="btn-group" style="margin-top:8px;">
          <button class="btn-secondary" onclick="completeAppRecord(${r.id})">Mark Done</button>
          <button class="btn-ghost" onclick="deleteAppRecord(${r.id})">Dismiss</button>
        </div>
      </div>
    `;
  }).join('') || '<div class="muted">No automated alerts or tasks yet.</div>';

  $('app-records-list').innerHTML = records.map((r) => {
    const p = parsePayload(r);
    return `
      <div class="record-item">
        <div class="record-head"><strong>${escapeHtml(r.title)}</strong><span class="pill subtle">${escapeHtml(r.app_id)} &bull; ${escapeHtml(p.due_date || r.record_type)}</span></div>
        <div class="muted">${escapeHtml(r.payload_json)}</div>
      </div>
    `;
  }).join('') || '<div class="muted">No app records yet.</div>';

  renderMeetingsList(records.filter((r) => r.app_id === 'aura_meetings'));
  renderWebNotebooks(records.filter((r) => r.app_id === 'aura_notebooks'));
}

function renderWebNotebooks(nbRecords) {
  const sel = $('nb-select');
  if (!sel) return;
  const nbs = nbRecords.filter((r) => r.record_type === 'notebook').map((r) => {
    const p = parsePayload(r);
    return { id: p.notebook_id || '', title: r.title || 'Notebook' };
  }).filter((n) => n.id);
  sel.innerHTML = nbs.length
    ? nbs.map((n) => `<option value="${escapeHtml(n.id)}">${escapeHtml(n.title)}</option>`).join('')
    : '<option value="">No notebooks yet</option>';
}

if ($('btn-briefing')) {
  $('btn-briefing').onclick = async () => {
    $('briefing-result').textContent = 'Generating proactive cross-app briefing...';
    try {
      const res = await api('/api/brain/briefing');
      $('briefing-result').textContent = res.briefing || 'No briefing generated.';
    } catch (err) {
      $('briefing-result').textContent = `Error: ${err.message}`;
    }
  };
}

if ($('btn-nb-create')) {
  $('btn-nb-create').onclick = async () => {
    const title = $('nb-name').value.trim();
    const env = $('nb-env').value.trim();
    if (!title) return;
    const nbId = 'nb_' + Math.random().toString(16).slice(2, 12);
    try {
      await api('/api/apps/records', {
        method: 'POST',
        body: JSON.stringify({
          app_id: 'aura_notebooks',
          record_type: 'notebook',
          category: 'Notebooks',
          title,
          summary: env || 'Isolated notebook environment',
          payload: { notebook_id: nbId, environment_prompt: env, source_app: 'aura_home' },
        }),
      });
      $('nb-name').value = '';
      $('nb-env').value = '';
      toast(`Created notebook: ${title}`);
      await loadAppRecords();
    } catch (err) { toast(err.message, true); }
  };
}

if ($('btn-nb-upload')) {
  $('btn-nb-upload').onclick = async () => {
    const nbId = $('nb-select').value;
    const file = $('nb-file').files[0];
    if (!nbId || !file) { toast('Select a notebook and file first', true); return; }
    $('nb-status').textContent = `Converting ${file.name}...`;
    const fd = new FormData();
    fd.append('notebook_id', nbId);
    fd.append('source_app', 'aura_home');
    fd.append('file', file);
    try {
      const res = await api('/api/notebooks/extract', { method: 'POST', body: fd });
      $('nb-status').textContent = `Extracted ${res.char_count} chars from ${res.filename} and saved to notebook!`;
      await loadAppRecords();
    } catch (err) { $('nb-status').textContent = `Error: ${err.message}`; }
  };
}

if ($('btn-nb-study')) {
  $('btn-nb-study').onclick = async () => {
    const nbId = $('nb-select').value;
    if (!nbId) { toast('Select a notebook first', true); return; }
    $('nb-status').textContent = 'Generating flashcards & quiz into AURA Study...';
    try {
      const res = await api('/api/notebooks/generate-study', {
        method: 'POST',
        body: JSON.stringify({ notebook_id: nbId }),
      });
      const cards = res.cards || [];
      $('nb-status').textContent = `Generated ${cards.length} flashcards for ${res.notebook_title} and saved to AURA Study!`;
    } catch (err) { $('nb-status').textContent = `Error: ${err.message}`; }
  };
}

function renderMeetingsList(meetingRecords) {
  const box = $('meetings-list');
  if (!box) return;
  const parsed = meetingRecords.map((r) => {
    const p = parsePayload(r);
    const transcriptLines = Array.isArray(p.transcript)
      ? p.transcript.map((l) => `[${l.time || ''}] ${l.speaker || 'Speaker'}: ${l.text || ''}`).join('\n')
      : '';
    return {
      id: r.id,
      recordType: r.record_type || 'meeting_summary',
      title: p.meeting_title || r.title || 'Untitled Meeting',
      summary: p.summary || r.summary || '',
      dueDate: p.due_date || '',
      hourSlot: p.hour_slot || '',
      participants: Array.isArray(p.participants) ? p.participants : [],
      keyPoints: Array.isArray(p.key_points) ? p.key_points : [],
      actionItems: Array.isArray(p.action_items) ? p.action_items : [],
      decisions: Array.isArray(p.decisions) ? p.decisions : [],
      transcriptText: transcriptLines,
    };
  });

  const summaries = parsed.filter((m) => m.recordType === 'meeting_summary');
  const transcripts = parsed.filter((m) => m.recordType === 'transcript');
  const used = new Set();

  const merged = summaries.map((s) => {
    const key = `${s.dueDate}|${s.hourSlot}`;
    const match = transcripts.find((t) => !used.has(t.id) && s.dueDate && `${t.dueDate}|${t.hourSlot}` === key);
    if (!match) return s;
    used.add(match.id);
    return {
      ...s,
      participants: s.participants.length ? s.participants : match.participants,
      transcriptText: s.transcriptText || match.transcriptText,
    };
  });

  const transcriptOnly = transcripts.filter((t) => !used.has(t.id));
  const all = [...merged, ...transcriptOnly];

  if (!all.length) {
    box.innerHTML = '<div class="muted">No meetings captured yet. Use the AURA Meetings Chrome Extension to join or transcribe a Google Meet.</div>';
    return;
  }

  box.innerHTML = all.map((m) => {
    const bullets = (label, items) => items.length
      ? `<div style="margin-top:6px;"><strong>${label}:</strong><ul style="margin:4px 0 0 18px;">${items.map((x) => `<li>${escapeHtml(x)}</li>`).join('')}</ul></div>`
      : '';
    return `
      <div class="record-item">
        <div class="record-head">
          <strong>${escapeHtml(m.title)}</strong>
          <span class="pill">${escapeHtml(m.recordType === 'meeting_summary' ? 'AI SUMMARY' : 'TRANSCRIPT')} &bull; ${escapeHtml(m.dueDate)} ${escapeHtml(m.hourSlot)}</span>
        </div>
        ${m.participants.length ? `<div class="muted" style="margin-top:4px;">Participants: ${escapeHtml(m.participants.join(', '))}</div>` : ''}
        ${m.summary ? `<div style="margin-top:6px;">${escapeHtml(m.summary)}</div>` : ''}
        ${bullets('Key Points', m.keyPoints)}
        ${bullets('Decisions', m.decisions)}
        ${bullets('Action Items', m.actionItems)}
        ${m.transcriptText ? `<details style="margin-top:8px;"><summary class="muted" style="cursor:pointer;">Show Verbatim Transcript</summary><pre style="white-space:pre-wrap;font-size:12px;margin-top:6px;max-height:220px;overflow:auto;">${escapeHtml(m.transcriptText)}</pre></details>` : ''}
      </div>
    `;
  }).join('');
}

if ($('btn-meetings-refresh')) {
  $('btn-meetings-refresh').onclick = () => loadAppRecords();
}

if ($('btn-meeting-ask')) {
  $('btn-meeting-ask').onclick = async () => {
    const q = $('meeting-question').value.trim();
    if (!q) return;
    $('meeting-reply').textContent = 'Searching your meeting summaries & transcripts in Brain...';
    try {
      const res = await api('/api/brain/chat', {
        method: 'POST',
        body: JSON.stringify({
          message: q,
          source_app: 'aura_meetings',
          conversation_id: state.meetingConvId || 0,
          local_time: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', hour12: false }),
        }),
      });
      state.meetingConvId = res.conversation_id || state.meetingConvId;
      $('meeting-reply').textContent = res.reply;
    } catch (err) {
      $('meeting-reply').textContent = `Error: ${err.message}`;
    }
  };
}

$('btn-health-log').onclick = async () => {
  const hType = $('health-type').value;
  const hVal = $('health-value').value.trim();
  const hTime = $('health-time').value.trim();
  if (!hVal) return;
  const today = new Date().toISOString().slice(0, 10);
  try {
    await api('/api/apps/records', {
      method: 'POST',
      body: JSON.stringify({
        app_id: 'aura_health',
        record_type: hType,
        title: `${hType.replace('_', ' ').toUpperCase()}: ${hVal}`,
        category: 'Health',
        summary: `${hType}: ${hVal}${hTime ? ' at ' + hTime : ''}`,
        payload: {
          metric_type: hType,
          value: hVal,
          due_date: today,
          start_time: hTime || undefined,
          status: 'logged',
          details: `${hType}: ${hVal}${hTime ? ' @ ' + hTime : ''}`,
        },
      }),
    });
    if (hType === 'medicine') {
      await api('/api/apps/records', {
        method: 'POST',
        body: JSON.stringify({
          app_id: 'aura_notifications',
          record_type: 'alert',
          title: `Medicine Reminder: ${hVal}`,
          category: 'Health',
          summary: `Take ${hVal}${hTime ? ' at ' + hTime : ''}`,
          payload: {
            due_date: today,
            start_time: hTime || '09:00',
            priority: 'high',
            status: 'unread',
            source: 'aura_health',
            details: `Medicine schedule: ${hVal}`,
          },
        }),
      });
    }
    $('health-value').value = '';
    $('health-time').value = '';
    toast(hType === 'medicine' ? 'Medicine logged & Notification Hub alert created!' : 'Health record saved to Brain!');
    await loadAppRecords();
  } catch (err) { toast(err.message, true); }
};

$('btn-doctor-ask').onclick = async () => {
  const q = $('doctor-question').value.trim();
  if (!q) return;
  $('doctor-reply').textContent = 'Consulting your Brain health & medical records...';
  try {
    const res = await api('/api/brain/chat', {
      method: 'POST',
      body: JSON.stringify({
        message: q,
        source_app: 'aura_health',
        conversation_id: state.doctorConvId || 0,
        local_time: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', hour12: false }),
      }),
    });
    state.doctorConvId = res.conversation_id || state.doctorConvId;
    $('doctor-reply').textContent = res.reply;
  } catch (err) {
    $('doctor-reply').textContent = `Error: ${err.message}`;
  }
};

$('btn-ingest-send').onclick = async () => {
  const text = $('ingest-text').value.trim();
  if (!text) return;
  const dateVal = $('ingest-date').value.trim() || new Date().toISOString().slice(0, 10);
  const hourVal = $('ingest-hour').value.trim() || `${String(new Date().getHours()).padStart(2, '0')}:00-${String(new Date().getHours()).padStart(2, '0')}:59`;
  $('ingest-result').textContent = `Summarizing ${hourVal} on ${dateVal} & extracting tasks/alerts...`;
  try {
    const res = await api('/api/apps/ingest', {
      method: 'POST',
      body: JSON.stringify({ source_app: 'aura_diary', date: dateVal, hour_slot: hourVal, content: text }),
    });
    const tools = (res.tool_executions || []).map((t) => t.tool).join(', ');
    $('ingest-result').textContent = `${res.summary || 'Saved!'} [Tools: ${tools}]`;
    $('ingest-text').value = '';
    calState.selectedDate = dateVal;
    toast('Hourly Diary, Calendar, Tasks & Notification Hub updated!');
    await loadAppRecords();
  } catch (err) {
    $('ingest-result').textContent = `Error: ${err.message}`;
    toast(err.message, true);
  }
};

$('btn-diary-manual').onclick = async () => {
  const text = $('ingest-text').value.trim();
  if (!text) return;
  const dateVal = $('ingest-date').value.trim() || new Date().toISOString().slice(0, 10);
  const hourVal = $('ingest-hour').value.trim() || `${String(new Date().getHours()).padStart(2, '0')}:00`;
  try {
    await api('/api/apps/records', {
      method: 'POST',
      body: JSON.stringify({
        app_id: 'aura_diary',
        record_type: 'manual_entry',
        title: `Personal Note (${hourVal})`,
        category: 'Diary',
        summary: text,
        payload: {
          due_date: dateVal,
          start_time: hourVal.slice(0, 5),
          hour_slot: hourVal,
          summary: text,
          status: 'logged',
        },
      }),
    });
    $('ingest-text').value = '';
    calState.selectedDate = dateVal;
    toast(`Personal diary note saved for ${dateVal} (${hourVal})`);
    await loadAppRecords();
  } catch (err) { toast(err.message, true); }
};

// Settings & Account
const providerDefaults = {
  openai: 'gpt-4o-mini',
  groq: 'llama-3.3-70b-versatile',
  gemini: 'gemini-2.0-flash',
  anthropic: 'claude-3-5-sonnet-latest',
  openai_compatible: 'gpt-4o-mini',
};

$('ai-provider').onchange = () => {
  const p = $('ai-provider').value;
  $('ai-model').value = providerDefaults[p] || 'gpt-4o-mini';
  if (p !== 'openai_compatible') $('ai-base-url').value = '';
};

async function loadAiSettings() {
  const s = await api('/api/settings/ai-provider');
  $('ai-provider').value = s.provider || 'openai';
  $('ai-model').value = s.model || 'gpt-4o-mini';
  $('ai-base-url').value = s.base_url || '';
  $('ai-key-status').textContent = s.configured ? 'Status: Encrypted API key stored' : 'Status: No API key configured';
}

$('ai-settings-form').onsubmit = async (e) => {
  e.preventDefault();
  try {
    const res = await api('/api/settings/ai-provider', {
      method: 'PUT',
      body: JSON.stringify({
        provider: $('ai-provider').value,
        model: $('ai-model').value.trim(),
        base_url: $('ai-base-url').value.trim(),
        api_key: $('ai-api-key').value.trim(),
      }),
    });
    $('ai-api-key').value = '';
    $('ai-key-status').textContent = res.configured ? 'Status: Encrypted API key stored' : 'Status: Saved without key';
    toast('AI provider configuration encrypted & saved');
  } catch (err) { toast(err.message, true); }
};

async function loadAccount() {
  const sum = await api('/api/brain/summary');
  $('account-details').innerHTML = `
    <div class="record-item"><strong>User ID:</strong> <code>${escapeHtml(state.user.user_id)}</code></div>
    <div class="record-item"><strong>Email:</strong> ${escapeHtml(state.user.email)}</div>
    <div class="record-item"><strong>Role:</strong> ${escapeHtml(state.user.role)}</div>
    <div class="record-item"><strong>Brain ID:</strong> <code>${escapeHtml(state.brain.brain_id)}</code></div>
    <div class="record-item"><strong>Brain Directory:</strong> <code>${escapeHtml(sum.directory)}</code></div>
  `;
}

$('btn-delete-brain').onclick = async () => {
  const phrase = $('delete-brain-phrase').value.trim();
  try {
    await api('/api/account/brain', {
      method: 'DELETE',
      body: JSON.stringify({ confirm_phrase: phrase }),
    });
    toast('Brain and user account permanently deleted');
    $('btn-logout').click();
  } catch (err) { toast(err.message, true); }
};

// OOP ARCHITECTURE PRESENTATION
const oopPillars = [
  {
    id: 'abstraction',
    label: '1. Abstraction',
    file: 'server-2/include/server2/ai_provider.hpp',
    summary: 'Pure virtual interface IAIProvider hides vendor-specific HTTP/JSON details behind one uniform chat() contract.',
    code: `class IAIProvider {
 public:
  virtual ~IAIProvider() = default;
  virtual ProviderResult chat(const ProviderConfig& cfg,
                              const std::vector<ChatMessage>& messages,
                              const nlohmann::json& tool_schemas) = 0;
};`
  },
  {
    id: 'inheritance',
    label: '2. Inheritance',
    file: 'server-2/src/ai_provider.cpp & apps/aura-daily-diary/.../DiaryVoiceService.kt',
    summary: 'OpenAIProvider, GeminiProvider, and AnthropicProvider inherit from IAIProvider. In Android, DiaryVoiceService inherits from Service and MainActivity inherits from ComponentActivity.',
    code: `class OpenAIProvider final : public IAIProvider { ... };
class GeminiProvider final : public IAIProvider { ... };
class AnthropicProvider final : public IAIProvider { ... };`
  },
  {
    id: 'polymorphism',
    label: '3. Polymorphism & Factory',
    file: 'server-2/src/ai_provider.cpp',
    summary: 'create_provider(name) returns std::unique_ptr<IAIProvider>. Calling provider->chat(...) dynamically dispatches the right provider implementation at runtime via vtable.',
    code: `std::unique_ptr<IAIProvider> create_provider(const std::string& provider_name) {
  if (provider_name == "gemini") return std::make_unique<GeminiProvider>();
  if (provider_name == "anthropic") return std::make_unique<AnthropicProvider>();
  return std::make_unique<OpenAIProvider>();
}`
  },
  {
    id: 'encapsulation',
    label: '4. Encapsulation',
    file: 'server-1/platform_db.hpp, server-3/brain_db.hpp, server-3/brain_manager.hpp',
    summary: 'Internal database handles (PGconn*, sqlite3*), mutexes, and encryption state are kept private; callers interact only through validated public methods.',
    code: `class BrainDb {
 public:
  bool open(const std::string& path);
  SqliteResult query(const std::string& sql);
 private:
  sqlite3* db_ = nullptr;
  std::mutex mu_;
};`
  },
  {
    id: 'raii',
    label: '5. RAII & Smart Pointers',
    file: 'common/src/http_client.cpp, server-2/src/ai_provider.cpp, server-3/src/brain_db.cpp',
    summary: 'Resources (libcurl global init, SQLite/Postgres connections, mutex locks, provider objects) are acquired in constructors and automatically released in destructors / unique_ptr.',
    code: `struct CurlGlobalInit {
  CurlGlobalInit() { curl_global_init(CURL_GLOBAL_DEFAULT); }
  ~CurlGlobalInit() { curl_global_cleanup(); }
};`
  },
  {
    id: 'composition',
    label: '6. Composition (Has-A)',
    file: 'server-1/app.hpp, server-2/app.hpp, server-3/app.hpp',
    summary: 'Each microservice class composes specialized helper objects instead of monolithic inheritance: Server2App has BrainClient + ToolExecutor; Server3App has BrainManager + DatabaseInspector.',
    code: `class Server3App {
 private:
  BrainManager brain_manager_;
  DatabaseInspector inspector_;
  httplib::Server server_;
};`
  }
];

function renderOopPillar(pillar) {
  $('oop-pillar-detail').innerHTML = `
    <div class="record-item">
      <div style="display:flex;justify-content:space-between;align-items:center;gap:8px;flex-wrap:wrap;">
        <strong>${escapeHtml(pillar.label)}</strong>
        <span class="pill subtle"><code>${escapeHtml(pillar.file)}</code></span>
      </div>
      <p style="margin:8px 0;">${escapeHtml(pillar.summary)}</p>
      <pre style="padding:12px;border-radius:10px;background:#0a0f18;border:1px solid #22304a;color:#e8eefc;font-size:12px;overflow-x:auto;">${escapeHtml(pillar.code)}</pre>
    </div>
  `;
}

function loadOopView() {
  const btnWrap = $('oop-pillars-buttons');
  btnWrap.innerHTML = '';
  oopPillars.forEach((p, idx) => {
    const b = document.createElement('button');
    b.type = 'button';
    b.className = idx === 0 ? 'btn-primary' : 'btn-secondary';
    b.textContent = p.label;
    b.onclick = () => {
      btnWrap.querySelectorAll('button').forEach((x) => (x.className = 'btn-secondary'));
      b.className = 'btn-primary';
      renderOopPillar(p);
    };
    btnWrap.appendChild(b);
  });
  renderOopPillar(oopPillars[0]);

  const classMap = [
    ['common/ :: HttpClient, Logger, Config, AuthContext', 'Shared reusable C++ utility & value-object layer across all 3 servers.'],
    ['server-1/ :: Server1App -> PlatformDb', 'API Gateway, JWT auth, RBAC permissions, PostgreSQL/SQLite platform registry.'],
    ['server-2/ :: Server2App -> IAIProvider, ToolExecutor, BrainClient', 'Polymorphic AI orchestration & tool-call confirmation engine.'],
    ['server-3/ :: Server3App -> BrainManager, BrainDb, DatabaseInspector', 'Isolated per-user SQLite Brain storage, transactions & metadata introspection.'],
    ['apps/ :: MainActivity, DiaryVoiceService, *Client', '7 Jetpack Compose Android apps using inheritance, encapsulation & data classes.']
  ];
  $('oop-class-map').innerHTML = classMap.map(([cls, desc]) => `
    <div class="record-item">
      <strong><code>${escapeHtml(cls)}</code></strong>
      <div class="muted">${escapeHtml(desc)}</div>
    </div>
  `).join('');

  const runSim = () => {
    const p = $('oop-sim-provider').value;
    const cls = p === 'gemini' ? 'GeminiProvider' : p === 'anthropic' ? 'AnthropicProvider' : 'OpenAIProvider';
    const endpoint = p === 'gemini'
      ? 'generativelanguage.googleapis.com/v1beta/models/{model}:generateContent'
      : p === 'anthropic'
        ? 'api.anthropic.com/v1/messages'
        : 'api.openai.com/v1/chat/completions';
    $('oop-sim-output').textContent =
`1. Server2App receives /internal/ai/chat (provider = "${p}")
2. Calls factory: std::unique_ptr<IAIProvider> ai = create_provider("${p}");
3. Factory allocates: std::make_unique<${cls}>()
4. Virtual call: ai->chat(cfg, messages, tool_schemas)
5. vtable resolves -> ${cls}::chat(...) override
6. Adapter formats payload for ${endpoint}
7. Returns uniform ProviderResult{ok, assistant_text, tool_calls}
8. Scope exits -> ~unique_ptr() safely destroys ${cls} (RAII)`;
  };
  $('btn-oop-simulate').onclick = runSim;
  runSim();
}

if (state.token) bootApp();

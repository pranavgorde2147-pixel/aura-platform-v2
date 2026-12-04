/*
 * AURA Meetings Agent: background worker (Chrome service worker / Firefox event page).
 *
 * Owns all persistent state in chrome.storage.local:
 *   auth          { serverUrl, token, user, expired }
 *   settings      { autoCapture, joinMuted, selfName }
 *   sessions      { [tabId]: live meeting being transcribed }
 *   pendingJoins  { [tabId]: { title, at } } tabs opened by "Join & transcribe"
 *   outbox        [ jobs waiting to reach AURA ]
 *   history       [ meetings already summarised by the Daily Diary ]
 *
 * When a meeting ends (or every hour for long meetings) its lines become an outbox job:
 *   1. POST /api/apps/records : the verbatim speaker-attributed transcript, stored in the
 *      Brain as an `aura_meetings` record (+ linked memory) for future reference.
 *   2. POST /api/apps/ingest  : the same transcript sent to the Daily Diary pipeline
 *      (source_app "aura_diary"), which summarises it into a diary entry + memory and
 *      extracts tasks, calendar events and alerts.
 * Failed steps are retried with backoff, so nothing is lost while offline or before an
 * AI provider key is configured.
 */
'use strict';

const DEFAULT_SERVER = 'https://aura-server1a-core.onrender.com';
const DEFAULT_SETTINGS = { autoCapture: true, joinMuted: true, selfName: '' };
const SEGMENT_MS = 60 * 60 * 1000; // matches the Daily Diary's hourly entries
const STALE_MS = 3 * 60 * 1000; // content script heartbeats every 20s
const PENDING_JOIN_TTL_MS = 10 * 60 * 1000;
const MAX_HISTORY = 30;
const CLIENT_APP = 'aura_meetings';

// ---------- time formatting (local time of this computer) ----------
const pad = (n) => String(n).padStart(2, '0');
const hm = (ms) => {
  const d = new Date(ms);
  return `${pad(d.getHours())}:${pad(d.getMinutes())}`;
};
const hms = (ms) => `${hm(ms)}:${pad(new Date(ms).getSeconds())}`;
const ymd = (ms) => {
  const d = new Date(ms);
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
};

// ---------- serialized storage mutations ----------
let chain = Promise.resolve();
function locked(fn) {
  const run = chain.then(() => fn());
  chain = run.catch(() => {});
  return run;
}

function mutate(fn) {
  return locked(async () => {
    const s = await chrome.storage.local.get(['sessions', 'outbox', 'history', 'pendingJoins']);
    s.sessions = s.sessions || {};
    s.outbox = s.outbox || [];
    s.history = s.history || [];
    s.pendingJoins = s.pendingJoins || {};
    const result = await fn(s);
    await chrome.storage.local.set(s);
    return result;
  });
}

async function getSettings() {
  const { settings } = await chrome.storage.local.get('settings');
  return { ...DEFAULT_SETTINGS, ...(settings || {}) };
}

// ---------- AURA API ----------
async function api(path, { method = 'GET', body, auth } = {}) {
  const a = auth || (await chrome.storage.local.get('auth')).auth || {};
  const base = (a.serverUrl || DEFAULT_SERVER).replace(/\/+$/, '');
  const headers = { 'X-Aura-Client-App': CLIENT_APP };
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (a.token) headers.Authorization = `Bearer ${a.token}`;
  let res;
  for (let attempt = 0; attempt < 4; attempt++) {
    try {
      res = await fetch(base + path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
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
      const err = new Error(`Can't reach the AURA server at ${base}. Is it running?`);
      err.code = 'NETWORK';
      throw err;
    }
  }
  const json = await res.json().catch(() => null);
  if (!res.ok || !json || !json.ok) {
    const err = new Error((json && json.error && json.error.message) || `HTTP ${res.status}`);
    err.status = res.status;
    err.code = json && json.error && json.error.code;
    throw err;
  }
  return json.data;
}

// ---------- sessions ----------
function newSession(tabId, meetCode, title, now) {
  return {
    id: `mtg_${now.toString(36)}_${Math.random().toString(36).slice(2, 7)}`,
    tabId,
    meetCode,
    title: title || `Google Meet ${meetCode}`,
    userTitle: '',
    startedAt: now,
    segmentStart: now,
    part: 1,
    lines: [],
    totalLines: 0,
    speakers: [],
    lastSeen: now,
  };
}

// Move a session's buffered lines into an outbox job.
function cutSegment(s, sess, now, final) {
  if (!sess.lines.length) return;
  const lines = sess.lines;
  const start = Math.min(sess.segmentStart, lines[0].t);
  const end = Math.max(lines[lines.length - 1].t, final ? sess.lastSeen : 0);
  const participants = [...new Set(lines.map((l) => l.speaker))];
  s.outbox.push({
    id: `job_${now.toString(36)}_${Math.random().toString(36).slice(2, 7)}`,
    sessionId: sess.id,
    title: sess.title,
    meetCode: sess.meetCode,
    part: sess.part,
    date: ymd(start),
    start,
    end,
    lines,
    participants,
    stage: 'transcript',
    attempts: 0,
    nextAt: 0,
    error: null,
    recordId: null,
  });
  sess.lines = [];
  sess.part += 1;
  sess.segmentStart = now;
}

async function startSession(tabId, meetCode, title) {
  const now = Date.now();
  await mutate((s) => {
    const key = String(tabId);
    const pj = s.pendingJoins[key];
    let sess = s.sessions[key];
    if (sess && sess.meetCode !== meetCode) {
      cutSegment(s, sess, now, true);
      sess = null;
    }
    if (!sess) sess = s.sessions[key] = newSession(tabId, meetCode, title, now);
    if (pj && pj.title) sess.userTitle = pj.title;
    if (sess.userTitle) sess.title = sess.userTitle;
    else if (title) sess.title = title;
    sess.lastSeen = now;
    delete s.pendingJoins[key];
  });
  await refreshBadge();
}

async function appendLines(tabId, meetCode, title, lines) {
  const now = Date.now();
  await mutate((s) => {
    const key = String(tabId);
    let sess = s.sessions[key];
    if (!sess || sess.meetCode !== meetCode) {
      if (sess) cutSegment(s, sess, now, true);
      sess = s.sessions[key] = newSession(tabId, meetCode, title, now);
    }
    if (!sess.userTitle && title) sess.title = title;
    sess.lastSeen = now;
    for (const l of lines || []) {
      if (!l || !l.text) continue;
      const speaker = String(l.speaker || 'Unknown speaker').slice(0, 120);
      const text = String(l.text).slice(0, 5000);
      const last = sess.lines[sess.lines.length - 1];
      if (last && last.speaker === speaker && last.text === text) continue;
      sess.lines.push({ t: Number(l.t) || now, speaker, text });
      sess.totalLines += 1;
      if (!sess.speakers.includes(speaker)) sess.speakers.push(speaker);
    }
  });
}

async function endSession(tabId) {
  const key = String(tabId);
  const ended = await mutate((s) => {
    const sess = s.sessions[key];
    delete s.pendingJoins[key];
    if (!sess) return false;
    cutSegment(s, sess, Date.now(), true);
    delete s.sessions[key];
    return true;
  });
  if (ended) {
    await refreshBadge();
    processOutbox(true);
  }
}

// ---------- outbox ----------
function transcriptText(job) {
  const header = [
    `Google Meet transcript: ${job.title}${job.part > 1 ? ` (part ${job.part})` : ''}`,
    `Meeting code: ${job.meetCode}`,
    `Date: ${job.date}, ${hm(job.start)}-${hm(job.end)} (local time)`,
    `Participants: ${job.participants.join(', ')}`,
    '',
  ];
  return header.concat(job.lines.map((l) => `[${hms(l.t)}] ${l.speaker}: ${l.text}`)).join('\n');
}

function transcriptRecord(job) {
  const slot = `${hm(job.start)}-${hm(job.end)}`;
  return {
    app_id: 'aura_meetings',
    record_type: 'transcript',
    category: 'Meetings',
    title: `Meeting transcript: ${job.title} (${job.date} ${slot})`,
    summary: transcriptText(job),
    payload: {
      due_date: job.date,
      start_time: hm(job.start),
      end_time: hm(job.end),
      hour_slot: slot,
      meeting_title: job.title,
      meet_code: job.meetCode,
      part: job.part,
      participants: job.participants,
      line_count: job.lines.length,
      source: 'google_meet',
      status: 'logged',
      transcript: job.lines.map((l) => ({ time: hms(l.t), speaker: l.speaker, text: l.text })),
    },
  };
}

function diaryIngest(job) {
  return {
    source_app: 'aura_diary',
    content_kind: 'meeting_transcript',
    date: job.date,
    hour_slot: `${hm(job.start)}-${hm(job.end)}`,
    content: transcriptText(job),
  };
}

function describeError(e, job) {
  if (e.code === 'AI_PROVIDER_NOT_CONFIGURED') {
    return 'Transcript is saved in your Brain. The Daily Diary summary is waiting for an AI provider key: add one in AURA Core → AI Settings.';
  }
  const step = job.stage === 'transcript' ? 'Saving transcript' : 'Daily Diary summary';
  return `${step} failed: ${e.message}`;
}

async function updateJob(id, fn) {
  await mutate((s) => {
    const job = s.outbox.find((j) => j.id === id);
    if (job) fn(job);
  });
}

let processing = false;
async function processOutbox(force) {
  if (processing) return;
  processing = true;
  try {
    const { auth } = await chrome.storage.local.get('auth');
    if (!auth || !auth.token || auth.expired) return;
    const { outbox = [] } = await chrome.storage.local.get('outbox');
    for (const job of outbox) {
      if (!force && job.nextAt > Date.now()) continue;
      if ((await runJob(auth, job)) === 'auth') break;
    }
  } finally {
    processing = false;
    await refreshBadge();
  }
}

async function runJob(auth, job) {
  try {
    if (job.stage === 'transcript') {
      const data = await api('/api/apps/records', { method: 'POST', body: transcriptRecord(job), auth });
      const recordId = (data && data.record && data.record.id) || (data && data.id) || null;
      await updateJob(job.id, (j) => Object.assign(j, { stage: 'ingest', recordId, attempts: 0, error: null }));
      job.stage = 'ingest';
    }
    const data = await api('/api/apps/ingest', { method: 'POST', body: diaryIngest(job), auth });
    await mutate((s) => {
      s.outbox = s.outbox.filter((j) => j.id !== job.id);
      s.history.unshift({
        id: job.id,
        title: job.title,
        part: job.part,
        date: job.date,
        slot: `${hm(job.start)}-${hm(job.end)}`,
        participants: job.participants,
        lineCount: job.lines.length,
        summary: (data && data.summary) || '',
        savedItems: ((data && data.tool_executions) || []).filter((t) => t.ok).length,
        syncedAt: Date.now(),
      });
      s.history = s.history.slice(0, MAX_HISTORY);
    });
    return 'ok';
  } catch (e) {
    if (e.status === 401) {
      await chrome.storage.local.set({ auth: { ...auth, expired: true } });
      return 'auth';
    }
    await updateJob(job.id, (j) => {
      j.attempts += 1;
      j.nextAt = Date.now() + Math.min(30, 2 ** j.attempts) * 60 * 1000;
      j.error = describeError(e, j);
    });
    return 'error';
  }
}

// ---------- periodic work ----------
async function tick() {
  const now = Date.now();
  const staleTabs = [];
  await mutate((s) => {
    for (const [key, sess] of Object.entries(s.sessions)) {
      if (now - sess.lastSeen > STALE_MS) staleTabs.push(key);
      else if (now - sess.segmentStart >= SEGMENT_MS) cutSegment(s, sess, now, false);
    }
    for (const [key, pj] of Object.entries(s.pendingJoins)) {
      if (now - pj.at > PENDING_JOIN_TTL_MS) delete s.pendingJoins[key];
    }
  });
  for (const key of staleTabs) await endSession(key);
  await processOutbox(false);
}

async function refreshBadge() {
  const { sessions = {}, outbox = [] } = await chrome.storage.local.get(['sessions', 'outbox']);
  const live = Object.keys(sessions).length;
  const text = live ? 'REC' : outbox.length ? String(outbox.length) : '';
  await chrome.action.setBadgeText({ text });
  await chrome.action.setBadgeBackgroundColor({ color: live ? '#ef5350' : '#f59e0b' });
}

// ---------- join a meeting ----------
function normalizeMeetUrl(input) {
  const raw = String(input || '').trim();
  const code = raw.match(/^([a-z]{3}-[a-z]{4}-[a-z]{3})$/i);
  if (code) return `https://meet.google.com/${code[1].toLowerCase()}`;
  let url;
  try {
    url = new URL(/^https?:\/\//i.test(raw) ? raw : `https://${raw}`);
  } catch {
    return null;
  }
  if (url.hostname !== 'meet.google.com') return null;
  url.protocol = 'https:';
  return url.toString();
}

async function joinMeeting(input, title) {
  const url = normalizeMeetUrl(input);
  if (!url) throw new Error('Paste a Google Meet link (https://meet.google.com/abc-defg-hij) or a meeting code.');
  const tab = await chrome.tabs.create({ url, active: true });
  await mutate((s) => {
    s.pendingJoins[String(tab.id)] = { title: String(title || '').trim(), at: Date.now() };
  });
  return { tabId: tab.id };
}

// ---------- messages ----------
async function handle(msg, sender) {
  const tabId = sender.tab && sender.tab.id;
  switch (msg.type) {
    case 'GET_CONTEXT': {
      const [settings, data] = await Promise.all([getSettings(), chrome.storage.local.get(['auth', 'pendingJoins', 'sessions'])]);
      const key = String(tabId);
      const pj = data.pendingJoins && data.pendingJoins[key];
      const freshJoin = !!pj && Date.now() - pj.at < PENDING_JOIN_TTL_MS;
      const existing = data.sessions && data.sessions[key] && data.sessions[key].meetCode === msg.meetCode;
      const auth = data.auth || {};
      return {
        ok: true,
        autoJoin: freshJoin,
        capture: settings.autoCapture || freshJoin || !!existing,
        joinMuted: settings.joinMuted,
        selfName: settings.selfName || (auth.user && auth.user.full_name) || '',
        loggedIn: !!auth.token && !auth.expired,
      };
    }
    case 'SESSION_START':
      await startSession(tabId, msg.meetCode, msg.title);
      return { ok: true };
    case 'CAPTION_LINES':
      await appendLines(tabId, msg.meetCode, msg.title, msg.lines);
      return { ok: true };
    case 'SESSION_END':
      await endSession(tabId);
      return { ok: true };

    // From the popup
    case 'JOIN_MEETING':
      return { ok: true, ...(await joinMeeting(msg.url, msg.title)) };
    case 'END_SESSION': {
      // Ask the tab to stop first so it flushes its last words, then make sure the
      // session is closed even if the tab could not be reached.
      await chrome.tabs.sendMessage(msg.tabId, { type: 'STOP_CAPTURE' }).catch(() => null);
      await endSession(msg.tabId);
      return { ok: true };
    }
    case 'SYNC_NOW':
      await processOutbox(true);
      return { ok: true };
    case 'API':
      return { ok: true, data: await api(msg.path, { method: msg.method, body: msg.body }) };
    default:
      return { ok: false, error: `Unknown message ${msg.type}` };
  }
}

chrome.runtime.onMessage.addListener((msg, sender, sendResponse) => {
  handle(msg || {}, sender).then(sendResponse, (e) => sendResponse({ ok: false, error: e.message || String(e), code: e.code }));
  return true;
});

chrome.tabs.onRemoved.addListener((tabId) => {
  endSession(tabId);
});

chrome.alarms.onAlarm.addListener((alarm) => {
  if (alarm.name === 'aura-tick') tick();
});

chrome.alarms.get('aura-tick').then((a) => {
  if (!a) chrome.alarms.create('aura-tick', { periodInMinutes: 1 });
});
refreshBadge();

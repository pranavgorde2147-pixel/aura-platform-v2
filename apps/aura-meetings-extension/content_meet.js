/*
 * AURA Meetings Agent: Google Meet content script.
 *
 * 1. Auto-join: when the popup opened this tab via "Join & transcribe", turn the mic and
 *    camera off and press "Join now" / "Ask to join". It joins as the signed-in Google user.
 * 2. Turn on Meet's live captions. Captions carry the speaker's name, so they are the
 *    source of "who said what".
 * 3. Read the caption blocks, turn them into finished timestamped lines (caption_tracker.js)
 *    and hand them to the background worker, which stores them and syncs to AURA.
 *
 * Meet's markup is obfuscated and changes over time, so every lookup has a semantic
 * (aria-label / text) path first and known class names only as a fallback.
 */
(() => {
  'use strict';
  if (window.__auraMeetAgent) return;
  window.__auraMeetAgent = true;

  const { CaptionTracker } = window.AuraCaptionTracker;

  const MEET_CODE_RE = /^\/([a-z]{3}-[a-z]{4}-[a-z]{3})(?:[/?#]|$)/i;
  const CAPTION_LABEL_RE = /caption|subt[ií]tulo|sous-titre|untertitel|legenda|sottotitol|ondertitel|napisy|altyaz|字幕|자막|субтитр/i;
  const REGION_FALLBACKS = ['[jsname="dsyhDe"]', '.iOzk7', '.a4cQT', '.vNKgIf'];
  const BLOCK_SELECTORS = '.nMcdL, .TBMuR';
  const NAME_SELECTORS = '.NWpY1d, .zs7s8d, .KcIKyf';
  const TEXT_SELECTORS = '.ygicle, .iTTPOb, .bh44bd';
  const SELF_LABEL_RE = /^(you|vous|tú|tu|você|du|sie|jij|ty|voi)$/i;

  const LOOP_MS = 1000;
  const CAPTION_SCAN_MS = 400;
  const PUSH_EVERY_MS = 2000;
  const HEARTBEAT_MS = 20000;
  const AUTO_JOIN_WINDOW_MS = 120000;

  const tracker = new CaptionTracker();
  const state = {
    meetCode: null,
    ctx: null,
    ctxFetchedAt: 0,
    inCall: false,
    leaveMisses: 0,
    joinWindowStart: 0,
    mutedAt: 0,
    capturing: false,
    stoppedByUser: false,
    captionsOn: false,
    captionsEverOn: false,
    captureStartedAt: 0,
    captionTries: 0,
    lastCaptionTry: 0,
    pending: [],
    sending: false,
    lastPush: 0,
    lineCount: 0,
    speakers: new Set(),
    invalidated: false,
    loopBusy: false,
  };

  // ---------- messaging ----------
  async function send(msg) {
    if (state.invalidated) return null;
    try {
      return await chrome.runtime.sendMessage(msg);
    } catch (e) {
      if (/context invalidated|receiving end does not exist/i.test(String(e && e.message))) {
        state.invalidated = /context invalidated/i.test(String(e.message));
      }
      return null;
    }
  }

  // ---------- DOM helpers ----------
  const clean = (s) => String(s || '').replace(/\s+/g, ' ').trim();
  const isVisible = (el) => !!el && el.isConnected && el.getClientRects().length > 0;
  const allButtons = () => document.querySelectorAll('button, [role="button"]');

  function findButtonByText(re) {
    for (const b of allButtons()) if (re.test(clean(b.innerText)) && isVisible(b)) return b;
    return null;
  }

  function findButtonByLabel(re) {
    for (const b of allButtons()) {
      const label = b.getAttribute('aria-label') || b.getAttribute('data-tooltip') || '';
      if (label && re.test(label) && isVisible(b)) return b;
    }
    return null;
  }

  const isDisabled = (b) => b.disabled || b.getAttribute('aria-disabled') === 'true';

  function currentMeetCode() {
    const m = location.pathname.match(MEET_CODE_RE);
    return m ? m[1].toLowerCase() : null;
  }

  function meetingTitle() {
    const el = document.querySelector('[data-meeting-title]');
    const fromAttr = el && clean(el.getAttribute('data-meeting-title'));
    if (fromAttr) return fromAttr;
    const t = clean(document.title.replace(/^(google\s+)?meet\s*[-–:]\s*/i, ''));
    if (!t || /^(google\s+)?meet$/i.test(t) || /^[a-z]{3}-[a-z]{4}-[a-z]{3}$/i.test(t)) return '';
    return t;
  }

  function isInCall() {
    if (findButtonByLabel(/leave call|leave meeting|end call|hang up/i)) return true;
    for (const icon of document.querySelectorAll('button i, button span[aria-hidden="true"]')) {
      if (icon.textContent === 'call_end' && isVisible(icon)) return true;
    }
    return false;
  }

  // ---------- auto-join ----------
  function fillGuestName(name) {
    if (!name) return;
    const input = document.querySelector('input[type="text"][aria-label*="name" i], input[type="text"][placeholder*="name" i]');
    if (!input || input.value || !isVisible(input)) return;
    const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
    setter.call(input, name);
    input.dispatchEvent(new Event('input', { bubbles: true }));
  }

  function tryAutoJoin(now) {
    const ctx = state.ctx || {};
    const skipDevices = findButtonByText(/^continue without (microphone|camera|mic)/i);
    if (skipDevices) skipDevices.click();

    if (!state.mutedAt) {
      if (ctx.joinMuted !== false) {
        for (const b of allButtons()) {
          const label = b.getAttribute('aria-label') || '';
          if (/^turn off (microphone|camera)/i.test(label) && isVisible(b)) b.click();
        }
      }
      fillGuestName(ctx.selfName);
      state.mutedAt = now;
      return; // give Meet a moment to apply the toggles before joining
    }
    if (now - state.mutedAt < 1500) return;

    const join = findButtonByText(/^(join now|ask to join|join anyway)$/i);
    if (join && !isDisabled(join)) join.click();
  }

  // ---------- captions ----------
  function captionRegion() {
    for (const r of document.querySelectorAll('[role="region"][aria-label]')) {
      if (CAPTION_LABEL_RE.test(r.getAttribute('aria-label'))) return r;
    }
    for (const sel of REGION_FALLBACKS) {
      const r = document.querySelector(sel);
      if (r) return r;
    }
    return null;
  }

  function ensureCaptions(now) {
    const on = !!captionRegion() || !!findButtonByLabel(/turn off captions|hide captions/i);
    state.captionsOn = on;
    if (on) {
      state.captionsEverOn = true;
      return;
    }
    // Only switch captions on at the start. If the user turns them off later, respect
    // that and show a warning in the badge instead of fighting them.
    if (state.captionsEverOn || state.captionTries >= 4 || now - state.lastCaptionTry < 4000) return;
    state.lastCaptionTry = now;
    state.captionTries++;
    const btn = findButtonByLabel(/turn on captions|show captions/i);
    if (btn) {
      btn.click();
    } else if (state.captionTries <= 2) {
      // Meet's keyboard shortcut for captions (ignored by some Meet builds).
      document.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'c', code: 'KeyC', keyCode: 67, which: 67, bubbles: true }));
    }
  }

  function captionBlocks(region) {
    const known = region.querySelectorAll(BLOCK_SELECTORS);
    if (known.length) return [...known];
    // Each caption block shows the speaker's avatar: climb from the avatar to the
    // smallest ancestor that holds both the name and the spoken text.
    const blocks = new Set();
    for (const img of region.querySelectorAll('img')) {
      let node = img.parentElement;
      while (node && node !== region && (node.innerText || '').split('\n').filter((l) => l.trim()).length < 2) {
        node = node.parentElement;
      }
      if (node && node !== region) blocks.add(node);
    }
    return [...blocks];
  }

  function resolveSpeaker(name) {
    const n = clean(name);
    if (!n) return '';
    if (SELF_LABEL_RE.test(n)) return (state.ctx && state.ctx.selfName) || 'You';
    return n;
  }

  function parseBlock(block) {
    let speaker = clean(
      block.querySelector(NAME_SELECTORS)?.innerText ||
      block.getAttribute('data-sender-name') ||
      block.querySelector('[data-sender-name]')?.getAttribute('data-sender-name') ||
      block.querySelector('img[alt]')?.getAttribute('alt')
    );
    let text = clean(block.querySelector(TEXT_SELECTORS)?.innerText);
    if (!speaker || !text) {
      const lines = (block.innerText || '').split('\n').map(clean).filter(Boolean);
      if (lines.length < 2) return null;
      speaker = speaker || lines[0];
      text = text || lines.slice(1).join(' ');
    }
    return text ? { speaker: resolveSpeaker(speaker), text } : null;
  }

  function queueLines(lines) {
    for (const l of lines) {
      state.pending.push(l);
      state.lineCount++;
      state.speakers.add(l.speaker);
    }
  }

  function scanCaptions() {
    if (!state.capturing) return;
    const now = Date.now();
    const region = captionRegion();
    let live = null;
    if (region) {
      live = new Set();
      for (const block of captionBlocks(region)) {
        const parsed = parseBlock(block);
        if (!parsed) continue;
        live.add(block);
        queueLines(tracker.observe(block, parsed.speaker, parsed.text, now));
      }
    }
    queueLines(tracker.tick(now, live));
  }

  async function pushPending(force) {
    const now = Date.now();
    if (state.sending) return;
    const due = force || state.pending.length >= 10 || (state.pending.length && now - state.lastPush >= PUSH_EVERY_MS) || now - state.lastPush >= HEARTBEAT_MS;
    if (!due) return;
    state.sending = true;
    const batch = state.pending.slice();
    try {
      const res = await send({ type: 'CAPTION_LINES', meetCode: state.meetCode, title: meetingTitle(), lines: batch });
      if (res && res.ok) {
        state.pending.splice(0, batch.length);
        state.lastPush = now;
      }
    } finally {
      state.sending = false;
    }
  }

  // ---------- capture lifecycle ----------
  async function startCapture() {
    if (state.capturing) return;
    state.capturing = true;
    state.stoppedByUser = false;
    state.captureStartedAt = Date.now();
    state.captionTries = 0;
    state.captionsEverOn = false;
    await send({ type: 'SESSION_START', meetCode: state.meetCode, title: meetingTitle() });
  }

  async function stopCapture(reason) {
    if (!state.capturing) return;
    queueLines(tracker.flushAll(Date.now()));
    state.capturing = false;
    while (state.sending) await new Promise((r) => setTimeout(r, 50));
    await pushPending(true);
    await send({ type: 'SESSION_END', meetCode: state.meetCode, reason });
  }

  // ---------- main loop ----------
  async function refreshContext(now) {
    state.ctx = (await send({ type: 'GET_CONTEXT', meetCode: state.meetCode })) || state.ctx;
    state.ctxFetchedAt = now;
  }

  async function loop() {
    if (state.loopBusy) return;
    state.loopBusy = true;
    try {
      const now = Date.now();
      const code = currentMeetCode();
      if (code !== state.meetCode) {
        if (state.capturing) await stopCapture('navigated');
        Object.assign(state, { meetCode: code, ctx: null, inCall: false, leaveMisses: 0, joinWindowStart: now, mutedAt: 0, stoppedByUser: false });
        if (code) await refreshContext(now);
      }
      if (!code) return;

      if (!state.capturing && now - state.ctxFetchedAt > 3000) await refreshContext(now);

      if (isInCall()) {
        state.leaveMisses = 0;
        if (!state.inCall) state.inCall = true;
        if (!state.capturing && !state.stoppedByUser && state.ctx && state.ctx.capture) await startCapture();
      } else if (state.inCall && ++state.leaveMisses >= 3) {
        state.inCall = false;
        await stopCapture('left_call');
      } else if (!state.inCall && state.ctx && state.ctx.autoJoin && now - state.joinWindowStart < AUTO_JOIN_WINDOW_MS) {
        tryAutoJoin(now);
      }

      if (state.capturing) {
        ensureCaptions(now);
        await pushPending(false);
      }
    } finally {
      state.loopBusy = false;
      renderBadge();
    }
  }

  // ---------- in-page indicator ----------
  let badgeHost = null;
  let badgeText = null;
  let lastBadge = '';

  function renderBadge() {
    let msg = '';
    let tone = 'rec';
    if (state.invalidated) {
      msg = 'AURA extension was updated. Reload this tab to keep transcribing.';
      tone = 'warn';
    } else if (state.capturing) {
      if (!state.captionsOn && Date.now() - state.captureStartedAt > 6000) {
        msg = 'AURA: turn on captions (CC) so I can transcribe';
        tone = 'warn';
      } else {
        msg = `AURA is transcribing · ${state.lineCount} lines · ${state.speakers.size} speaker${state.speakers.size === 1 ? '' : 's'}`;
        if (state.ctx && !state.ctx.loggedIn) msg += ' · sign in to sync';
      }
    }
    const key = msg + tone;
    if (key === lastBadge) return;
    lastBadge = key;

    if (!msg) {
      if (badgeHost) badgeHost.style.display = 'none';
      return;
    }
    if (!badgeHost) {
      badgeHost = document.createElement('div');
      badgeHost.style.cssText = 'position:fixed;left:16px;bottom:88px;z-index:2147483647;';
      const shadow = badgeHost.attachShadow({ mode: 'closed' });
      shadow.innerHTML = `
        <style>
          .b{display:flex;align-items:center;gap:8px;font:500 12px/1.2 system-ui,sans-serif;color:#e8eefc;
             background:rgba(11,15,23,.92);border:1px solid #253047;border-radius:999px;padding:6px 8px 6px 10px;
             box-shadow:0 4px 14px rgba(0,0,0,.35)}
          .d{width:8px;height:8px;border-radius:50%;background:#ef5350;animation:p 1.6s infinite}
          .b.warn .d{background:#ffb74d;animation:none}
          @keyframes p{50%{opacity:.35}}
          button{font:600 11px system-ui,sans-serif;color:#93a3c3;background:transparent;border:1px solid #253047;
                 border-radius:999px;padding:3px 8px;cursor:pointer}
          button:hover{color:#e8eefc}
        </style>
        <div class="b"><span class="d"></span><span class="t"></span><button type="button">Stop</button></div>`;
      badgeText = shadow.querySelector('.t');
      shadow.querySelector('button').addEventListener('click', () => {
        state.stoppedByUser = true;
        stopCapture('stopped_in_page');
      });
      document.documentElement.appendChild(badgeHost);
    }
    badgeHost.style.display = '';
    badgeText.textContent = msg;
    badgeText.parentElement.className = `b ${tone}`;
    badgeText.nextElementSibling.style.display = state.capturing ? '' : 'none';
  }

  // ---------- messages from popup / background ----------
  chrome.runtime.onMessage.addListener((msg, _sender, sendResponse) => {
    if (msg.type === 'START_CAPTURE') {
      state.stoppedByUser = false;
      state.ctx = { ...(state.ctx || {}), capture: true };
      (state.inCall ? startCapture() : Promise.resolve()).then(() => sendResponse({ ok: true, inCall: state.inCall }));
      return true;
    }
    if (msg.type === 'STOP_CAPTURE') {
      state.stoppedByUser = true;
      stopCapture('stopped_from_popup').then(() => sendResponse({ ok: true }));
      return true;
    }
    if (msg.type === 'GET_STATUS') {
      sendResponse({ ok: true, meetCode: state.meetCode, inCall: state.inCall, capturing: state.capturing, captionsOn: state.captionsOn, lineCount: state.lineCount });
    }
    return false;
  });

  // Keep already-finished lines if the tab is closed or reloaded. The background worker
  // ends the session itself when the tab closes or goes quiet.
  window.addEventListener('pagehide', () => {
    if (!state.capturing) return;
    queueLines(tracker.flushAll(Date.now()));
    if (state.pending.length) send({ type: 'CAPTION_LINES', meetCode: state.meetCode, title: meetingTitle(), lines: state.pending.splice(0) });
  });

  setInterval(loop, LOOP_MS);
  setInterval(scanCaptions, CAPTION_SCAN_MS);
  loop();
})();

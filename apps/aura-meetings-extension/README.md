# AURA Meetings Agent (Chrome & Firefox extension)

Joins your Google Meet calls and writes down **who said what, and when**, using Meet's live captions.
When the meeting ends, it sends the transcript to the **AURA Daily Diary**, which summarises it and stores
it in your Personal Brain for later questions such as "What did Rahul agree to on Tuesday?"

```
Google Meet captions ──► extension ──► POST /api/apps/records  (verbatim transcript → Brain, app "aura_meetings")
  "Priya: …"                        └► POST /api/apps/ingest   (source_app "aura_diary": Daily Diary summary,
                                                                 memory, tasks, calendar events, alerts)
```

## Install

The AURA server must be running (`bash scripts/start_local.sh`, then open http://localhost:10000) and you need
an AURA account. Create one in AURA Core.

**Chrome / Edge / Brave**
1. Open `chrome://extensions` and turn on **Developer mode**.
2. Click **Load unpacked** and pick this folder (`apps/aura-meetings-extension`).

**Firefox (128 or newer)**
1. Open `about:debugging#/runtime/this-firefox`.
2. Click **Load Temporary Add-on…** and pick `manifest.json` in this folder.
   Temporary add-ons are removed when Firefox restarts. To install it permanently, sign it through
   addons.mozilla.org (it can stay unlisted).
3. If the popup shows "needs access to Google Meet", click **Grant access**.

Reload any Meet tab that was already open before you installed the extension.

## Use

1. Click the extension icon and sign in with your AURA email and password.
   The server URL defaults to `http://127.0.0.1:10000`; use your Render URL for a deployed server.
2. **Join & transcribe**: paste a Meet link or code (and optionally a title). The extension opens Meet,
   turns your mic and camera off, presses **Join now** / **Ask to join**, and turns captions on.
   It joins as the Google account signed in to that browser. It cannot join as a separate bot.
3. Meetings you join yourself are transcribed too, if **Settings → Transcribe every Google Meet I join** is on.
   Or click **Transcribe the Meet in this tab** in the popup.
4. A small "AURA is transcribing" pill appears in the Meet tab, with a **Stop** button.
5. When you leave the call (or click **End & send to Diary**), the transcript is sent to AURA. Meetings longer
   than an hour are sent in hourly parts, matching the Daily Diary's hourly entries.
6. **Meetings** shows the Diary summaries and the stored transcripts. **Ask AURA** answers questions from your Brain.

The Daily Diary summary needs an AI provider key (AURA Core → AI Settings). Until you add one, the transcript is
still saved in the Brain, and the summary step waits in the popup and retries automatically.
Transcripts also wait locally if the server is unreachable or your sign-in has expired.

## How it works

| File | Role |
|---|---|
| `content_meet.js` | Runs on meet.google.com: auto-join, turning captions on, reading caption blocks, in-page indicator |
| `caption_tracker.js` | Turns Meet's constantly-rewritten caption text into finished `[time] Speaker: text` lines (handles growth, recogniser corrections and trimmed long turns) |
| `background.js` | Stores sessions, cuts hourly parts, and syncs to AURA through a retrying outbox |
| `popup.*` | Sign-in, Join & transcribe, live transcript, sync queue, history, Ask AURA, settings |

Each line's time is when that person started speaking, in your computer's local time. Your own lines show as
"You" in Meet; the extension replaces that with your AURA name (or the name in Settings).

## Limits

- **Captions must be on.** The extension turns them on automatically; if you turn them off, the pill warns you.
  The transcript's quality is that of Meet's captions, in the caption language chosen in Meet.
- **Meet's page structure changes without notice.** Selectors are semantic first (aria-labels, button text),
  with class-name fallbacks, but an update to Meet can still break caption reading or auto-join.
  If captions are visible but no lines appear, check `content_meet.js` first.
- Auto-join matches English button labels ("Join now", "Ask to join"). With Meet in another language,
  join manually; transcription still works.
- **Tell participants they are being transcribed.** Recording conversations without consent is illegal in some places.

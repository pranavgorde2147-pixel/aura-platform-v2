/*
 * AURA caption tracker: pure logic with no DOM access, so it is unit-testable in Node.
 *
 * Google Meet shows live captions as one block per speaker turn. A block's text keeps
 * changing while the person talks: words are appended, the speech recogniser revises
 * the last few words, and long turns get trimmed from the top. This module turns
 * those changing snapshots into finished lines of the form
 *   { t: <ms when the person started this stretch of speech>, speaker, text }
 * A line is emitted once the speaker pauses (IDLE_MS), the block disappears, or a
 * single stretch runs longer than MAX_SEGMENT_MS.
 */
(function (root) {
  'use strict';

  const IDLE_MS = 2500;
  const MAX_SEGMENT_MS = 45000;
  const HOLD_BACK_WORDS = 3; // words still likely to be revised when we force-emit mid-speech
  const MIN_OVERLAP_WORDS = 3;

  const splitWords = (text) => String(text || '').split(/\s+/).filter(Boolean);
  const norm = (w) => w.toLowerCase().replace(/[^\p{L}\p{N}']/gu, '');
  const same = (a, b) => norm(a) === norm(b);

  class Utterance {
    constructor(speaker, now) {
      this.speaker = speaker;
      this.committed = []; // words that scrolled out of the visible caption block
      this.visible = []; // words currently shown in the block
      this.emitted = 0; // how many words of committed+visible were already emitted
      this.segStart = null;
      this.lastChange = now;
    }

    words() {
      return this.committed.concat(this.visible);
    }

    update(text, now) {
      const next = splitWords(text);
      if (!next.length) return;
      const prev = this.visible;
      if (prev.length === next.length && prev.every((w, i) => w === next[i])) return;

      if (!prev.length) {
        this.visible = next;
      } else {
        let prefix = 0;
        while (prefix < prev.length && prefix < next.length && same(prev[prefix], next[prefix])) prefix++;
        const shorter = Math.min(prev.length, next.length);
        if (prefix >= Math.max(1, Math.floor(shorter / 2))) {
          // Growth or a revision of recent words: the new snapshot replaces the old one.
          this.visible = next;
        } else {
          const dropped = this.findTrim(prev, next);
          // Trimmed from the top: keep the words that scrolled away. Otherwise the block
          // now holds unrelated text, so the whole previous snapshot is kept.
          this.committed.push(...prev.slice(0, dropped === -1 ? prev.length : dropped));
          this.visible = next;
        }
      }

      const total = this.committed.length + this.visible.length;
      if (this.emitted > total) this.emitted = total;
      this.lastChange = now;
      if (this.segStart === null) this.segStart = now;
    }

    // If `next` is `prev` with its first d words removed (and maybe more words appended),
    // return d. Compares up to 6 words so a revised tail does not break the match.
    findTrim(prev, next) {
      for (let d = 1; d < prev.length; d++) {
        const m = Math.min(6, prev.length - d, next.length);
        if (m < MIN_OVERLAP_WORDS) return -1;
        let ok = true;
        for (let i = 0; i < m; i++) {
          if (!same(prev[d + i], next[i])) {
            ok = false;
            break;
          }
        }
        if (ok) return d;
      }
      return -1;
    }

    take(upTo, now) {
      const all = this.words();
      const text = all.slice(this.emitted, upTo).join(' ').trim();
      const line = text ? { t: this.segStart ?? now, speaker: this.speaker, text } : null;
      this.emitted = upTo;
      // Forget already-emitted committed words so memory stays bounded in long turns.
      const drop = Math.min(this.committed.length, this.emitted);
      this.committed.splice(0, drop);
      this.emitted -= drop;
      return line;
    }

    poll(now, force) {
      const total = this.committed.length + this.visible.length;
      if (total <= this.emitted) return null;
      if (force || now - this.lastChange >= IDLE_MS) {
        const line = this.take(total, now);
        this.segStart = null;
        return line;
      }
      if (this.segStart !== null && now - this.segStart >= MAX_SEGMENT_MS && total - HOLD_BACK_WORDS > this.emitted) {
        const line = this.take(total - HOLD_BACK_WORDS, now);
        this.segStart = now;
        return line;
      }
      return null;
    }
  }

  class CaptionTracker {
    constructor() {
      this.utts = new Map();
    }

    // Feed the current snapshot of one caption block. `key` identifies the block
    // (the DOM element in the browser). Returns any lines finished as a result.
    observe(key, speaker, text, now) {
      const out = [];
      let u = this.utts.get(key);
      if (u && speaker && u.speaker !== speaker) {
        const line = u.poll(now, true);
        if (line) out.push(line);
        u = null;
      }
      if (!u) {
        u = new Utterance(speaker || 'Unknown speaker', now);
        this.utts.set(key, u);
      }
      u.update(text, now);
      return out;
    }

    // Emit lines for blocks that went quiet. `liveKeys` (a Set) lists blocks still on
    // screen; any other block is finished and flushed. Pass null when unknown.
    tick(now, liveKeys) {
      const out = [];
      for (const [key, u] of this.utts) {
        const gone = liveKeys && !liveKeys.has(key);
        const line = u.poll(now, gone);
        if (line) out.push(line);
        if (gone) this.utts.delete(key);
      }
      return out.sort((a, b) => a.t - b.t);
    }

    flushAll(now) {
      const out = [];
      for (const u of this.utts.values()) {
        const line = u.poll(now, true);
        if (line) out.push(line);
      }
      this.utts.clear();
      return out.sort((a, b) => a.t - b.t);
    }
  }

  const api = { CaptionTracker, IDLE_MS, MAX_SEGMENT_MS };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  else root.AuraCaptionTracker = api;
})(typeof self !== 'undefined' ? self : this);

chrome.runtime.onMessage.addListener((msg, sender, sendResponse) => {
  if (msg.type === 'MEET_CAPTION') {
    chrome.storage.local.get(['activeSession'], (res) => {
      const session = res.activeSession;
      if (!session || !session.recording) return;
      const line = `[${msg.time}] ${msg.speaker || 'Speaker'}: ${msg.text}`;
      const lines = session.lines || [];
      if (lines[lines.length - 1] !== line) {
        lines.push(line);
        session.lines = lines;
        chrome.storage.local.set({ activeSession: session });
      }
    });
  }
  sendResponse({ ok: true });
});

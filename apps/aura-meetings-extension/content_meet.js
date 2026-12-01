(() => {
  let lastText = '';
  const observer = new MutationObserver(() => {
    const captionNodes = document.querySelectorAll('[jsname="tgaKEf"], .a4cQT, .iOzk7');
    if (!captionNodes.length) return;
    const latest = captionNodes[captionNodes.length - 1]?.innerText?.trim();
    if (!latest || latest === lastText || latest.length < 3) return;
    lastText = latest;
    const time = new Date().toTimeString().slice(0, 5);
    chrome.runtime.sendMessage({
      type: 'MEET_CAPTION',
      speaker: 'Meet',
      text: latest,
      time,
    }).catch(() => {});
  });
  observer.observe(document.body, { childList: true, subtree: true, characterData: true });
})();

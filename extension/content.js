// XのDM画面を読み、パネルに渡す。送信ボタンには触れない。
(() => {
  if (globalThis.__xdmLoaded) return;
  globalThis.__xdmLoaded = true;

  const MAX_MESSAGES = 30;
  let lastInserted = null;

  // チャット部分は open な Shadow DOM の中にある。外側の要素の名前はXの更新で変わるので、中身で見分ける
  const CHAT = '[data-testid="dm-container"]';
  let chatHost = null;
  function root() {
    if (!chatHost?.isConnected || !chatHost.shadowRoot.querySelector(CHAT)) {
      chatHost = [...document.querySelectorAll('*')].find((el) => el.shadowRoot?.querySelector(CHAT)) ?? null;
    }
    return chatHost?.shadowRoot ?? null;
  }
  const conversationId = () => location.pathname.match(/^\/i\/chat\/(g?\d[\d:-]*)/)?.[1] ?? null;
  const composer = () => root()?.querySelector('[data-testid="dm-composer-textarea"]') ?? null;

  // innerText では画像で描かれた絵文字が落ちるため alt も拾う
  function textOf(node) {
    let out = '';
    for (const n of node.childNodes) {
      if (n.nodeType === Node.TEXT_NODE) out += n.data;
      else if (n.nodeName === 'IMG') out += n.alt ?? '';
      else if (n.nodeName === 'BR') out += '\n';
      else out += textOf(n);
    }
    return out;
  }

  function read() {
    const conversation = conversationId();
    const r = root();
    if (!conversation || !r) return { conversation: null, name: '', messages: [] };
    const messages = [...r.querySelectorAll('[data-testid^="message-text-"]')].slice(-MAX_MESSAGES).map((el) => {
      const id = el.dataset.testid.slice('message-text-'.length);
      const row = el.closest(`[data-testid="message-${CSS.escape(id)}"]`);
      // 自分の発言は右寄せ
      const mine = !!row && getComputedStyle(row).justifyContent.includes('end');
      return { id, from: mine ? 'me' : 'them', text: textOf(el).trim() };
    }).filter((m) => m.text);
    const name = r.querySelector('[data-testid="dm-conversation-username"]')?.textContent.trim() ?? '';
    return { conversation, name, messages };
  }

  function insert({ conversation, text, overwrite }) {
    if (conversationId() !== conversation) return { ok: false, code: 'MOVED' };
    const el = composer();
    if (!el) return { ok: false, code: 'NO_COMPOSER' };
    if (el.value.trim() && el.value !== lastInserted && !overwrite) return { ok: false, code: 'DRAFT' };
    // 通常の代入だとReactが変更に気づかないことがあるので、本来のsetterとinputイベントを使う
    Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value').set.call(el, text);
    el.dispatchEvent(new InputEvent('input', { bubbles: true, composed: true }));
    if (el.value !== text) return { ok: false, code: 'REJECTED' };
    lastInserted = text;
    el.focus();
    return { ok: true };
  }

  chrome.runtime.onConnect.addListener((port) => {
    if (port.name !== 'xdm') return;
    let last = '';
    let watched = null;
    let timer = null;
    const push = () => {
      timer = null;
      // Shadow DOM の中の変化は外側の監視では届かないので、別に監視する
      const r = root();
      if (r !== watched) {
        observer.disconnect();
        observer.observe(document.body, { childList: true, subtree: true });
        if (r) observer.observe(r, { childList: true, subtree: true, characterData: true });
        watched = r;
      }
      const state = read();
      const key = JSON.stringify(state);
      if (key === last) return;
      last = key;
      port.postMessage({ type: 'state', state });
    };
    const schedule = () => { timer ??= setTimeout(push, 250); };
    const observer = new MutationObserver(schedule);
    observer.observe(document.body, { childList: true, subtree: true });
    const poll = setInterval(schedule, 1500); // URLだけが変わった場合の保険
    port.onMessage.addListener((m) => {
      if (m.type === 'insert') port.postMessage({ type: 'inserted', id: m.id, result: insert(m) });
    });
    port.onDisconnect.addListener(() => {
      observer.disconnect();
      clearInterval(poll);
      clearTimeout(timer);
    });
    push();
  });
})();

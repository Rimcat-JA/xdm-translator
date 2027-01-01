const HOST = 'com.xdm.translator';
const CYRILLIC = /\p{Script=Cyrillic}/u;
const DEFAULT_STYLE = { address: 'auto', myGender: 'unknown', theirGender: 'unknown', note: '' };
const $ = (id) => document.getElementById(id);

let state = { conversation: null, name: '', messages: [] };
let style = { ...DEFAULT_STYLE };
let model = 'sonnet';
const cache = new Map(); // メッセージID+本文 -> 訳文。パネルを閉じると消える
const busy = new Set();
const failed = new Set();
let job = 0; // 古い翻訳結果が後から表示されるのを防ぐ番号
let sourceText = ''; // 表示中の訳文の元になった日本語
let resultFor = null; // 表示中の訳文がどの会話のものか

function notice(text) {
  $('notice').textContent = text ?? '';
  $('notice').hidden = !text;
}

// ---- 中継プログラム ----
let native = null;
let seq = 0;
const waiting = new Map();

function call(type, data) {
  if (!native) {
    const port = chrome.runtime.connectNative(HOST);
    native = port;
    port.onMessage.addListener((m) => {
      const w = waiting.get(m.id);
      waiting.delete(m.id);
      if (m.ok) w?.resolve(m.result);
      else w?.reject(Object.assign(new Error(m.error), { code: m.code }));
    });
    port.onDisconnect.addListener(() => {
      const error = Object.assign(new Error(chrome.runtime.lastError?.message ?? '切断されました'), { code: 'NO_HOST' });
      native = null;
      for (const w of waiting.values()) w.reject(error);
      waiting.clear();
    });
  }
  return new Promise((resolve, reject) => {
    const id = ++seq;
    waiting.set(id, { resolve, reject });
    native.postMessage({ id, type, model, conversation: state.conversation, ...data });
  });
}

function explain(e) {
  const known = {
    NO_HOST: '中継プログラムに接続できません。インストール用スクリプト(Windowsは install.ps1、Macは install.sh)を実行したか確認してください。',
    NO_CLI: 'Claude Code CLIが見つかりません。インストールしてください。',
    NO_LOGIN: 'Claude Code CLIが未ログインです。ターミナルで claude auth login を実行してください。',
  }[e.code];
  return known ? `${known}\n(${e.message})` : `翻訳に失敗しました: ${e.message}`;
}

// ---- 受信文 ----
const keyOf = (m) => `${m.id}\n${m.text}`;
// ロシア語を含む発言だけをClaudeに送る。日本語だけの会話は送信されない
const needs = (m) => CYRILLIC.test(m.text);

function render() {
  const log = $('log');
  const atBottom = log.scrollHeight - log.scrollTop - log.clientHeight < 40;
  $('name').textContent = state.conversation ? state.name || 'DM' : 'X DM 翻訳';
  if (!state.conversation) {
    log.textContent = 'XのDMで会話を開くと、ここに訳が出ます。';
  } else {
    log.replaceChildren(...state.messages.map((m) => {
      const div = document.createElement('div');
      div.className = `msg ${m.from}`;
      const key = keyOf(m);
      if (!needs(m)) { div.textContent = m.text; return div; }
      div.textContent = cache.get(key) ?? (failed.has(key) ? '(翻訳できませんでした。クリックで再試行)' : '翻訳中…');
      if (failed.has(key)) {
        div.classList.add('failed');
        div.addEventListener('click', () => { failed.delete(key); notice(); translateIncoming(); render(); });
      }
      const src = document.createElement('small');
      src.textContent = m.text;
      div.append(src);
      return div;
    }));
  }
  if (atBottom) log.scrollTop = log.scrollHeight;
  $('translate').disabled = !state.conversation;
}

const CHUNK = 6;

async function translateChunk(todo, context) {
  try {
    const { items } = await call('incoming', { messages: todo, context });
    todo.forEach((m, i) => (items[i].text ? cache.set(keyOf(m), items[i].text) : failed.add(keyOf(m))));
  } catch (e) {
    if (e.code !== 'STALE') {
      todo.forEach((m) => failed.add(keyOf(m))); // 失敗を自動で繰り返さない
      notice(`${explain(e)}\n失敗した発言をクリックすると再試行します。`);
    }
  } finally {
    todo.forEach((m) => busy.delete(keyOf(m)));
    render();
  }
}

// 全件の完了を待たずに読めるよう、新しい発言から小分けに訳す
function translateIncoming() {
  const foreign = state.messages.filter(needs);
  const todo = foreign.filter((m) => ![cache, busy, failed].some((s) => s.has(keyOf(m))));
  todo.forEach((m) => busy.add(keyOf(m)));
  for (let end = todo.length; end > 0; end -= CHUNK) {
    const part = todo.slice(Math.max(0, end - CHUNK), end);
    const at = foreign.indexOf(part[0]);
    const context = foreign.slice(Math.max(0, at - 4), at).map(({ from, text }) => ({ from, text }));
    translateChunk(part, context);
  }
}

// ---- 送信文 ----
function clearResult() {
  job++;
  resultFor = null;
  $('result').hidden = true;
  $('translate').textContent = '翻訳してDM欄に入れる';
  resetInsert();
}

function resetInsert() {
  $('insert').textContent = 'もう一度入れる';
  delete $('insert').dataset.overwrite;
}

async function backTranslate(mine) {
  $('back').textContent = '逆翻訳中…';
  try {
    const { text } = await call('back', { text: $('ru').value });
    if (mine === job) $('back').textContent = `逆翻訳: ${text}`;
  } catch (e) {
    if (mine === job) $('back').textContent = `逆翻訳に失敗しました: ${e.message}`;
  }
}

async function translateOutgoing() {
  const text = $('input').value.trim();
  if (!text || !state.conversation) return;
  clearResult();
  const mine = job;
  const conversation = state.conversation;
  $('translate').textContent = '翻訳中…';
  try {
    const context = state.messages.filter(needs).slice(-8).map(({ from, text: t }) => ({ from, text: t }));
    const out = await call('outgoing', { text, style, context });
    if (mine !== job) return;
    notice();
    resultFor = conversation;
    sourceText = text;
    $('ru').value = out.text;
    $('result').hidden = false;
    insert();
    await backTranslate(mine);
  } catch (e) {
    if (mine === job) notice(explain(e));
  } finally {
    if (mine === job) $('translate').textContent = '翻訳してDM欄に入れる';
  }
}

let page = null;
let insertSeq = 0;
function insert() {
  if (!page || !resultFor) return notice('DMの画面につながっていません。');
  page.postMessage({ type: 'insert', id: ++insertSeq, conversation: resultFor, text: $('ru').value, overwrite: !!$('insert').dataset.overwrite });
}

function onInserted({ id, result }) {
  if (id !== insertSeq) return;
  resetInsert();
  if (result.ok) {
    notice('入力欄に入れました。内容を確認して、Xの画面で送信してください。');
    // 翻訳を待つ間に次の文を書き始めていたら消さない
    if ($('input').value.trim() === sourceText) $('input').value = '';
  } else if (result.code === 'DRAFT') {
    $('insert').textContent = '下書きを上書きして入れる';
    $('insert').dataset.overwrite = '1';
    notice('DMの入力欄に書きかけの文章があります。');
  } else {
    notice({
      MOVED: '別の会話に切り替わっているため、入れませんでした。',
      NO_COMPOSER: 'DMの入力欄が見つかりません。コピーして貼り付けてください。',
      REJECTED: '入力欄に入れられませんでした。コピーして貼り付けてください。',
    }[result.code]);
  }
}

// ---- タブとの接続 ----
let attachSeq = 0;
async function setState(next) {
  const changed = next.conversation !== state.conversation;
  state = next;
  if (changed) {
    clearResult();
    notice();
    const conversation = state.conversation;
    if (conversation) {
      const key = `style:${conversation}`;
      const saved = (await chrome.storage.local.get(key))[key];
      if (state.conversation !== conversation) return;
      style = { ...DEFAULT_STYLE, ...saved };
      document.querySelectorAll('[data-key]').forEach((el) => { el.value = style[el.dataset.key]; });
    }
  }
  render();
  translateIncoming();
}

async function attach() {
  const mine = ++attachSeq;
  page?.disconnect();
  page = null;
  const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
  if (mine !== attachSeq) return;
  // host_permissions のあるタブだけ url が見える
  if (!tab?.url?.startsWith('https://x.com/')) return setState({ conversation: null, name: '', messages: [] });
  // 拡張を入れる前から開いていたタブにも読み込む(二重読み込みは content.js 側で防ぐ)
  try { await chrome.scripting.executeScript({ target: { tabId: tab.id }, files: ['content.js'] }); } catch { return; }
  if (mine !== attachSeq) return;
  const port = chrome.tabs.connect(tab.id, { name: 'xdm' });
  page = port;
  port.onMessage.addListener((m) => {
    if (page !== port) return;
    if (m.type === 'state') setState(m.state);
    else if (m.type === 'inserted') onInserted(m);
  });
  port.onDisconnect.addListener(() => {
    void chrome.runtime.lastError;
    if (page === port) page = null;
  });
}

chrome.tabs.onActivated.addListener(attach);
chrome.tabs.onUpdated.addListener((_id, change, tab) => {
  if (tab.active && change.status === 'complete') attach();
});

// ---- 操作 ----
$('translate').addEventListener('click', translateOutgoing);
$('input').addEventListener('keydown', (e) => {
  // 日本語変換を確定するEnterでは翻訳しない
  if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) { e.preventDefault(); translateOutgoing(); }
});
$('insert').addEventListener('click', insert);
$('copy').addEventListener('click', async () => { await navigator.clipboard.writeText($('ru').value); notice('コピーしました。'); });
$('ru').addEventListener('input', resetInsert);
$('ru').addEventListener('change', () => backTranslate(job));
document.querySelectorAll('[data-key]').forEach((el) => el.addEventListener('change', () => {
  if (!state.conversation) return;
  style = { ...style, [el.dataset.key]: el.value };
  chrome.storage.local.set({ [`style:${state.conversation}`]: style });
}));
$('model').addEventListener('change', () => { model = $('model').value; chrome.storage.local.set({ model }); });

(async () => {
  const saved = await chrome.storage.local.get({ model: 'sonnet' });
  model = $('model').value = saved.model;
  render();
  attach();
})();

'use strict';
// Shared helpers, native channel, address bar and navigation.

const $ = (id) => document.getElementById(id);
const send = (c, args = {}) => window.NaveNative?.postMessage(JSON.stringify({ c, ...args }));

/** Builds DOM nodes. Page titles and URLs only ever go in as text, never as HTML. */
function el(tag, props = {}, ...children) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(props)) {
    if (key.startsWith('on')) node.addEventListener(key.slice(2), value);
    else if (key === 'class') node.className = value;
    else if (key in node && key !== 'list') node[key] = value;
    else node.setAttribute(key, value);
  }
  node.append(...children.filter((c) => c !== null && c !== undefined && c !== false));
  return node;
}

const ICONS = {
  back: 'M15 5l-7 7 7 7', forward: 'M9 5l7 7-7 7', up: 'M5 15l7-7 7 7', down: 'M5 9l7 7 7-7',
  home: 'M4 11l8-7 8 7M6 10v10h12V10', tabs: 'M5 4h14a1 1 0 011 1v14a1 1 0 01-1 1H5a1 1 0 01-1-1V5a1 1 0 011-1z',
  menu: 'M5 7h14M5 12h14M5 17h14', reload: 'M20 12a8 8 0 11-2.3-5.6M20 4v5h-5', close: 'M6 6l12 12M18 6L6 18',
  star: 'M12 4l2.4 5 5.6.8-4 3.9.9 5.5-4.9-2.6-4.9 2.6.9-5.5-4-3.9 5.6-.8z', lock: 'M6 11h12v9H6zM8.5 11V8a3.5 3.5 0 017 0v3',
  warn: 'M12 4l9 16H3zM12 10v4M12 17v.5', search: 'M11 4a7 7 0 100 14 7 7 0 000-14zM16 16l4 4', plus: 'M12 5v14M5 12h14',
  edit: 'M4 20l4-1L19 8l-3-3L5 16z', trash: 'M5 7h14M10 7V4h4v3M7 7l1 13h8l1-13', logo: 'M6 19V5l12 14V5',
};
function icon(name) {
  const ns = 'http://www.w3.org/2000/svg';
  const svg = document.createElementNS(ns, 'svg');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('aria-hidden', 'true');
  const path = document.createElementNS(ns, 'path');
  path.setAttribute('d', ICONS[name]);
  svg.append(path);
  return svg;
}
const iconButton = (name, label, onclick, cls = '') =>
  el('button', { type: 'button', class: 'icon ' + cls, 'aria-label': label, onclick }, icon(name));

let state = null;
let view = 'page';          // page | tabs | library | settings
let panelKey = '';
let lastLayout = '';
const library = { bookmarks: [], history: [], downloads: [], permissions: [] };
const activeTab = () => state.tabs.find((t) => t.id === state.active);
const engine = () => state.engines.find((e) => e.id === state.settings.engine) || state.engines[0];
const hostOf = (url) => { try { return new URL(url).hostname.replace(/^www\./, ''); } catch { return url; } };

/** Tells native where to draw the web page, or to hide it while the interface needs the screen. */
function layout() {
  const t = activeTab();
  const browsing = view === 'page' && $('sheet').hidden && $('suggest').hidden && !!t.url && !t.error;
  const next = { browsing, top: $('top').offsetHeight, bottom: $('bottom').offsetHeight };
  const key = JSON.stringify(next);
  if (key !== lastLayout) { lastLayout = key; send('layout', next); }
}

function show(name) {
  view = name;
  panelKey = '';
  if (name !== 'page') closeFind();
  $('view').classList.remove('enter');
  void $('view').offsetWidth; // restart the animation
  $('view').classList.add('enter');
  $('view').scrollTop = 0;
  render();
}

function renderChrome() {
  const t = activeTab();
  if (document.activeElement !== $('url')) $('url').value = t.url;
  const lock = $('lock');
  const name = !t.url ? 'search' : t.secure ? 'lock' : 'warn';
  lock.className = 'lead ' + (!t.url ? '' : t.secure ? 'secure' : 'insecure');
  lock.title = !t.url ? '' : t.secure ? 'Secure connection' : 'Not secure';
  if (lock.dataset.icon !== name) { lock.dataset.icon = name; lock.replaceChildren(icon(name)); }
  const reload = $('reload');
  const action = t.loading ? 'close' : 'reload';
  if (reload.dataset.icon !== action) { reload.dataset.icon = action; reload.replaceChildren(icon(action)); }
  reload.setAttribute('aria-label', t.loading ? 'Stop loading' : 'Reload');
  reload.hidden = !t.url;
  $('star').hidden = !t.url;
  $('star').classList.toggle('on', t.bookmarked);
  $('progress').style.width = (t.loading ? t.progress : 100) + '%';
  $('progress').style.opacity = t.loading ? 1 : 0;
  $('back').disabled = view === 'page' && !t.url;
  $('forward').disabled = !t.forward;
  $('count').textContent = state.tabs.length;
  $('tabs').classList.toggle('private', t.incognito);
  $('url').placeholder = t.incognito ? 'Private: search or enter address' : 'Search or enter address';
}

function applyAppearance() {
  const { theme, accent } = state.settings;
  const light = theme === 'light' || (theme === 'system' && matchMedia('(prefers-color-scheme: light)').matches);
  document.documentElement.dataset.theme = light ? 'light' : 'dark';
  document.documentElement.style.setProperty('--accent', accent);
}

// ---- address bar and suggestions (local only: keystrokes are never sent anywhere) ----
function renderSuggestions() {
  const q = $('url').value.trim().toLowerCase();
  const seen = new Set();
  const matches = [...library.bookmarks, ...library.history].filter((i) => {
    if (seen.has(i.url) || !(i.url + ' ' + i.title).toLowerCase().includes(q)) return false;
    seen.add(i.url);
    return true;
  }).slice(0, 8);
  const row = (main, sub, iconName, onclick) => el('div', { class: 'card row' }, icon(iconName),
    el('button', { type: 'button', class: 'main', onclick }, el('span', {}, main), el('span', { class: 'muted' }, sub)));
  $('suggest').replaceChildren(
    q ? row($('url').value, 'Search or open with ' + engine().name, 'search', () => go($('url').value)) : '',
    ...matches.map((i) => row(i.title || i.url, i.url, 'star', () => { closeSuggestions(); send('open', { url: i.url }); })),
  );
}
function closeSuggestions() {
  $('suggest').hidden = true;
  $('url').blur();
  if (state) { $('url').value = activeTab().url; layout(); }
}
function go(text) {
  if (!text.trim()) return;
  closeSuggestions();
  show('page');
  send('go', { text });
}
$('url').addEventListener('focus', () => {
  $('url').select();
  send('list', { what: 'bookmarks' });
  send('list', { what: 'history' });
  $('suggest').hidden = false;
  renderSuggestions();
  layout();
});
$('url').addEventListener('input', renderSuggestions);
$('address').addEventListener('submit', (e) => { e.preventDefault(); go($('url').value); });

// ---- find in page ----
function openFind() {
  $('address').hidden = true;
  $('findbar').hidden = false;
  $('findCount').textContent = '';
  $('findText').value = '';
  $('findText').focus();
}
function closeFind() {
  if ($('findbar').hidden) return;
  $('findbar').hidden = true;
  $('address').hidden = false;
  send('findEnd');
}
$('findText').addEventListener('input', () => send('find', { text: $('findText').value }));
$('findbar').addEventListener('submit', (e) => { e.preventDefault(); send('findNext', { forward: true }); });
$('findPrev').addEventListener('click', () => send('findNext', { forward: false }));
$('findClose').addEventListener('click', closeFind);

// ---- toolbar ----
$('reload').addEventListener('click', () => send(activeTab().loading ? 'stop' : 'reload'));
$('star').addEventListener('click', () => send('toggleBookmark'));
$('back').addEventListener('click', () => goBack());
$('forward').addEventListener('click', () => send('forward'));
$('home').addEventListener('click', () => { closeSuggestions(); show('page'); send('home'); });
$('tabs').addEventListener('click', () => {
  closeSuggestions();
  if (view === 'tabs') return show('page');
  send('thumbnail');
  setTimeout(() => show('tabs'), 60); // let native photograph the page before it is hidden
});

function goBack() {
  if (!$('sheet').hidden) return closeSheet();
  if (!$('suggest').hidden) return closeSuggestions();
  if (!$('findbar').hidden) return closeFind();
  if (view !== 'page') return show('page');
  send('back');
}

window.addEventListener('DOMContentLoaded', () => {
  for (const [id, name] of [['back', 'back'], ['forward', 'forward'], ['home', 'home'], ['menu', 'menu'],
    ['findPrev', 'up'], ['findNext', 'down'], ['findClose', 'close'], ['star', 'star'], ['reload', 'reload']]) $(id).append(icon(name));
  $('tabs').prepend(icon('tabs'));
  if (window.NaveNative) {
    window.NaveNative.onmessage = (event) => receive(JSON.parse(event.data));
    send('ready');
  }
});

'use strict';
// Home, tabs, library, settings, sheets, and the handler for native messages.

let libraryTab = 'bookmarks';
let query = '';

// ---- sheets ----
function openSheet(...content) {
  $('sheet').replaceChildren(...content);
  $('sheet').hidden = $('scrim').hidden = false;
  layout();
}
function closeSheet() {
  $('sheet').hidden = $('scrim').hidden = true;
  layout();
}
$('scrim').addEventListener('click', closeSheet);

/** A small form. fields: [name, label, value]. */
function formSheet(title, fields, onSave, extra) {
  const inputs = {};
  const rows = fields.map(([name, label, value]) => {
    inputs[name] = el('input', { value, autocapitalize: 'off', spellcheck: false });
    return el('label', { class: 'field' }, el('span', {}, label), inputs[name]);
  });
  openSheet(el('form', { onsubmit: (e) => {
    e.preventDefault();
    onSave(Object.fromEntries(Object.entries(inputs).map(([k, v]) => [k, v.value])));
  } }, el('h1', {}, title), ...rows,
  el('div', { class: 'actions' }, el('button', { class: 'btn primary' }, 'Save'),
    el('button', { type: 'button', class: 'btn', onclick: closeSheet }, 'Cancel'), extra)));
}

$('menu').addEventListener('click', () => {
  closeSuggestions();
  const t = activeTab();
  const item = (label, action, enabled = true) => el('button', { class: 'card tile', disabled: !enabled, onclick: () => {
    closeSheet();
    action();
  } }, el('span', {}, label));
  openSheet(el('div', { class: 'menu' },
    item('New tab', () => { show('page'); send('newTab'); }),
    item('Private tab', () => { show('page'); send('newTab', { incognito: true }); }, state.privateSupported),
    item('Reopen closed', () => { show('page'); send('restoreTab'); }, state.closed > 0),
    item('Bookmarks', () => openLibrary('bookmarks')),
    item('History', () => openLibrary('history')),
    item('Downloads', () => openLibrary('downloads')),
    item('Find in page', () => { show('page'); openFind(); }, !!t.url),
    item(t.desktop ? 'Mobile site' : 'Desktop site', () => send('desktop', { on: !t.desktop }), !!t.url),
    item('Share', () => send('share'), !!t.url),
    item('Copy link', () => send('copy'), !!t.url),
    item('Open in browser', () => send('external'), !!t.url),
    item('Settings', () => { send('list', { what: 'permissions' }); show('settings'); }),
  ));
});

// ---- home and error page ----
function homeView() {
  const t = activeTab();
  const tile = (i, removable) => el('button', {
    class: 'card tile', onclick: () => send('open', { url: i.url }),
    oncontextmenu: removable ? (e) => {
      e.preventDefault();
      openSheet(el('h1', {}, i.title), el('button', { class: 'btn danger', onclick: () => { send('deleteShortcut', { id: String(i.id) }); closeSheet(); } }, 'Remove shortcut'));
    } : () => {},
  }, el('b', {}, (i.title || hostOf(i.url)).charAt(0).toUpperCase()), el('span', {}, i.title || hostOf(i.url)));
  return [
    el('div', { class: 'hero' }, icon('logo'), el('h1', {}, 'Nave'), el('p', { class: 'muted' }, 'Browse beyond limits.')),
    t.incognito ? el('p', { class: 'card row muted' },
      'Private tab: history and site data are not kept. Your network, sites and downloaded files can still reveal activity.') : null,
    el('div', { class: 'actions' }, ...state.engines.map((e) => el('button', {
      class: 'btn' + (e.id === engine().id ? ' selected' : ''), 'aria-pressed': String(e.id === engine().id),
      onclick: () => send('set', { value: { engine: e.id } }),
    }, e.name))),
    el('h2', {}, 'Shortcuts'),
    el('div', { class: 'grid' }, ...state.shortcuts.map((s) => tile(s, true)),
      el('button', { class: 'card tile', onclick: () => formSheet('Add shortcut', [['title', 'Name', ''], ['url', 'Address', '']],
        (v) => { send('addShortcut', v); closeSheet(); }) }, el('b', {}, '+'), el('span', {}, 'Add'))),
    state.shortcuts.length ? el('p', { class: 'muted' }, 'Hold a shortcut to remove it.') : null,
    !t.incognito && state.recent.length ? el('h2', {}, 'Recent') : null,
    !t.incognito && state.recent.length ? el('div', { class: 'grid' }, ...state.recent.map((r) => tile(r, false))) : null,
  ];
}
const errorView = () => [el('div', { class: 'hero' }, icon('warn'), el('h1', {}, 'Page not loaded'),
  el('p', { class: 'muted' }, activeTab().error),
  el('div', { class: 'actions' }, el('button', { class: 'btn primary', onclick: () => send('reload') }, 'Reload'),
    el('button', { class: 'btn', onclick: () => send('back') }, 'Go back')))];

// ---- tabs ----
function tabsView() {
  return [
    el('h1', {}, 'Tabs'),
    el('div', { class: 'actions' },
      el('button', { class: 'btn primary', onclick: () => { send('newTab'); show('page'); } }, 'New tab'),
      el('button', { class: 'btn', disabled: !state.privateSupported, onclick: () => { send('newTab', { incognito: true }); show('page'); } }, 'Private tab'),
      el('button', { class: 'btn', disabled: !state.closed, onclick: () => { send('restoreTab'); show('page'); } }, 'Reopen closed')),
    el('div', { class: 'tabgrid' }, ...state.tabs.map((t) => el('article', { class: 'card tab' + (t.id === state.active ? ' active' : '') },
      el('header', {}, t.favicon ? el('img', { src: t.favicon, alt: '', width: 16, height: 16 }) : null,
        el('span', {}, (t.incognito ? 'Private · ' : '') + (t.loading ? 'Loading… ' : '') + (t.title || hostOf(t.url) || 'Home')),
        iconButton('close', 'Close tab', () => send('closeTab', { id: t.id }))),
      el('button', { class: 'preview', 'aria-label': 'Open ' + (t.title || 'Home'), onclick: () => { send('selectTab', { id: t.id }); show('page'); } },
        t.thumbnail ? el('img', { src: t.thumbnail, alt: '' }) : el('span', {}, hostOf(t.url) || 'Nave home'))))),
  ];
}

// ---- library ----
function openLibrary(name) {
  libraryTab = name;
  query = '';
  send('list', { what: name });
  show('library');
}

function libraryList() {
  const q = query.toLowerCase();
  const items = library[libraryTab].filter((i) => [i.title, i.url, i.folder].join(' ').toLowerCase().includes(q));
  if (!items.length) return [el('p', { class: 'muted' }, q ? 'No matches.' : 'Nothing here yet.')];
  const open = (url) => () => { show('page'); send('open', { url }); };
  const row = (title, sub, onclick, ...buttons) => el('div', { class: 'card row' },
    el('button', { class: 'main', onclick }, el('span', {}, title), el('span', { class: 'muted' }, sub)), ...buttons);

  if (libraryTab === 'history') {
    return items.slice(0, 300).map((i) => row(i.title || i.url, new Date(i.time).toLocaleString() + ' · ' + i.url, open(i.url),
      iconButton('trash', 'Delete entry', () => send('deleteHistory', { id: String(i.id) }))));
  }
  if (libraryTab === 'downloads') {
    const mb = (n) => (n / 1048576).toFixed(1) + ' MB';
    return items.map((i) => row(i.title,
      i.status + (i.total > 0 ? ` · ${Math.floor((i.done * 100) / i.total)}% of ${mb(i.total)}` : ''),
      () => i.status === 'done' && send('openDownload', { id: i.id }),
      iconButton('trash', 'Delete download', () => send('removeDownload', { id: i.id }))));
  }
  const edit = (i) => formSheet('Edit bookmark', [['title', 'Name', i.title], ['url', 'Address', i.url], ['folder', 'Folder', i.folder || '']],
    (v) => { send('saveBookmark', { id: String(i.id), ...v }); closeSheet(); });
  const folders = [...new Set(items.map((i) => i.folder || ''))].sort();
  return folders.flatMap((f) => [f ? el('h2', {}, f) : null,
    ...items.filter((i) => (i.folder || '') === f).map((i) => row(i.title || i.url, i.url, open(i.url),
      iconButton('edit', 'Edit bookmark', () => edit(i)),
      iconButton('trash', 'Remove bookmark', () => send('deleteBookmark', { id: String(i.id) }))))]).filter(Boolean);
}

function renderList() { $('list')?.replaceChildren(...libraryList()); }

function historyTools() {
  const HOUR = 3600000;
  const clear = (from, to = Date.now() + HOUR) => send('clearHistory', { from, to });
  const from = el('input', { type: 'date' });
  const to = el('input', { type: 'date' });
  return el('details', {}, el('summary', { class: 'btn' }, 'Clear history'),
    el('div', { class: 'actions' },
      el('button', { class: 'btn', onclick: () => clear(Date.now() - HOUR) }, 'Last hour'),
      el('button', { class: 'btn', onclick: () => clear(Date.now() - 24 * HOUR) }, 'Last 24 hours'),
      el('button', { class: 'btn', onclick: () => clear(Date.now() - 168 * HOUR) }, 'Last 7 days'),
      el('button', { class: 'btn danger', onclick: () => clear(0) }, 'All')),
    el('label', { class: 'field' }, el('span', {}, 'From'), from),
    el('label', { class: 'field' }, el('span', {}, 'To (included)'), to),
    el('button', { class: 'btn', onclick: () => from.value && to.value &&
      clear(new Date(from.value + 'T00:00').getTime(), new Date(to.value + 'T23:59:59.999').getTime()) }, 'Clear these dates'));
}

function libraryView() {
  return [
    el('h1', {}, 'Library'),
    el('div', { class: 'actions' }, ...['bookmarks', 'history', 'downloads'].map((name) => el('button', {
      class: 'btn' + (name === libraryTab ? ' selected' : ''), onclick: () => openLibrary(name),
    }, name[0].toUpperCase() + name.slice(1)))),
    el('input', { class: 'search', type: 'search', placeholder: 'Search ' + libraryTab, 'aria-label': 'Search ' + libraryTab,
      value: query, oninput: (e) => { query = e.target.value; renderList(); } }),
    libraryTab === 'history' ? historyTools() : null,
    el('div', { id: 'list' }, ...libraryList()),
  ];
}

// ---- settings ----
const set = (key, value) => send('set', { value: { [key]: value } });
const toggle = (key, label, help) => el('div', { class: 'card row' },
  el('div', { class: 'main' }, el('span', {}, label), el('span', { class: 'muted' }, help)),
  el('button', { class: 'switch', role: 'switch', 'aria-label': label, 'aria-checked': String(state.settings[key]),
    onclick: () => set(key, !state.settings[key]) }));
const areaSetting = (key, label) => el('label', { class: 'field' }, el('span', {}, label),
  el('textarea', { value: state.settings[key], spellcheck: false, onchange: (e) => set(key, e.target.value) }));

function engineSheet(e) {
  formSheet(e ? 'Edit search engine' : 'Add search engine',
    [['name', 'Name', e ? e.name : ''], ['url', 'Search address, with {query}', e ? e.url : 'https://']],
    (v) => send('saveEngine', { id: e ? e.id : '', ...v })); // stays open until native accepts it
}

function settingsView() {
  const s = state.settings;
  const choice = (key, value, label) => el('button', { class: 'btn' + (s[key] === value ? ' selected' : ''), onclick: () => set(key, value) }, label);
  const clearBoxes = {};
  const box = (name, label) => {
    clearBoxes[name] = el('input', { type: 'checkbox', checked: name !== 'permissions' });
    return el('label', { class: 'card row' }, clearBoxes[name], label);
  };
  return [
    el('h1', {}, 'Settings'),
    el('h2', {}, 'Search engine'),
    ...state.engines.map((e) => el('div', { class: 'card row' },
      el('button', { class: 'main', onclick: () => set('engine', e.id) },
        el('span', {}, e.name + (e.id === engine().id ? ' (default)' : '')), el('span', { class: 'muted' }, e.url)),
      iconButton('edit', 'Edit ' + e.name, () => engineSheet(e)),
      Object.assign(iconButton('trash', 'Delete ' + e.name, () => send('deleteEngine', { id: e.id })), { disabled: state.engines.length === 1 }))),
    el('div', { class: 'actions' }, el('button', { class: 'btn primary', onclick: () => engineSheet() }, 'Add engine'),
      el('button', { class: 'btn', onclick: () => send('restoreEngines') }, 'Restore defaults')),

    el('h2', {}, 'Homepage'),
    el('label', { class: 'field' }, el('span', {}, 'Address for new tabs (empty shows Nave home)'),
      el('input', { value: s.homepage, inputMode: 'url', onchange: (e) => set('homepage', e.target.value.trim()) })),

    el('h2', {}, 'Appearance'),
    el('div', { class: 'actions' }, choice('theme', 'dark', 'Dark'), choice('theme', 'light', 'Light'), choice('theme', 'system', 'System')),
    el('div', { class: 'actions' }, ...['#7c8cff', '#38c6d9', '#5fd39a', '#f0a04b', '#f27a9b'].map((c) => {
      const swatch = el('button', { class: 'swatch' + (s.accent === c ? ' selected' : ''), 'aria-label': 'Accent ' + c, onclick: () => set('accent', c) });
      swatch.style.background = c;
      return swatch;
    })),
    el('label', { class: 'field' }, el('span', {}, 'Custom accent (#rrggbb)'), el('input', { value: s.accent, onchange: (e) => set('accent', e.target.value.trim()) })),

    el('h2', {}, 'Privacy'),
    toggle('tracking', 'Tracking protection', 'Blocks known trackers and third-party cookies'),
    toggle('popups', 'Block popups', 'Windows a page opens without a tap'),
    toggle('javascript', 'JavaScript', 'Many sites need it'),
    areaSetting('blocked', 'Blocked domains, one per line'),
    areaSetting('filters', 'Custom filter list (domains, hosts lines or ||domain^)'),
    box('history', 'Browsing history'), box('cookies', 'Cookies and site data'), box('cache', 'Cache'), box('permissions', 'Site permissions'),
    el('button', { class: 'btn danger', onclick: () => send('clearData', Object.fromEntries(Object.entries(clearBoxes).map(([k, v]) => [k, v.checked]))) }, 'Clear browsing data'),

    el('h2', {}, 'Downloads'),
    el('p', { class: 'muted' }, "Files are saved to your device's Download folder."),
    el('button', { class: 'btn', onclick: () => openLibrary('downloads') }, 'Show downloads'),

    el('h2', {}, 'Website permissions'),
    ...(library.permissions.length ? library.permissions.map((p) => el('div', { class: 'card row' },
      el('div', { class: 'main' }, el('span', {}, p.id), el('span', { class: 'muted' }, p.allow ? 'Allowed' : 'Blocked')),
      iconButton('trash', 'Forget permission', () => send('forgetPermission', { id: p.id }))))
      : [el('p', { class: 'muted' }, 'No saved answers. Nave asks when a site needs camera, microphone or location.')]),

    el('h2', {}, 'Advanced'),
    toggle('pull', 'Pull to refresh', 'Drag down at the top of a page'),
    el('div', { class: 'actions' },
      el('button', { class: 'btn', onclick: () => send('export') }, 'Export backup'),
      el('button', { class: 'btn', onclick: () => send('import') }, 'Import backup'),
      el('button', { class: 'btn danger', onclick: () => send('reset') }, 'Reset Nave')),

    el('h2', {}, 'About'),
    el('p', { class: 'muted' }, 'Nave Browser 1.0.0. Browse beyond limits.'),
  ];
}

// ---- render and native messages ----
function render() {
  if (!state) return;
  applyAppearance();
  renderChrome();
  const t = activeTab();
  const name = view !== 'page' ? view : t.error ? 'error' : 'home';
  const views = { home: homeView, error: errorView, tabs: tabsView, library: libraryView, settings: settingsView };
  // Rebuild only when the data this panel shows has changed, so typing and scrolling survive loading updates.
  const data = {
    home: [t.incognito, state.engines, state.settings.engine, state.shortcuts, state.recent],
    error: [t.error],
    tabs: [state.active, state.closed, state.tabs.map((x) => [x.id, x.title, x.url, x.loading, x.thumbnail, x.favicon])],
    library: [libraryTab],
    settings: [state.settings, state.engines, library.permissions],
  }[name];
  const key = name + JSON.stringify(data);
  if (key !== panelKey) {
    panelKey = key;
    const scroll = $('view').scrollTop;
    $('view').replaceChildren(...views[name]().filter(Boolean));
    $('view').scrollTop = scroll;
  }
  layout();
}

function receive(message) {
  if (message.e === 'state') {
    const previous = state?.active;
    state = message;
    if (previous && previous !== state.active) closeFind();
    render();
  } else if (message.e in library) {
    library[message.e] = message.items;
    if (view === 'library') renderList();
    else if (view === 'settings') render();
    if (!$('suggest').hidden) renderSuggestions();
  } else if (message.e === 'find') {
    $('findCount').textContent = message.total ? `${message.current + 1}/${message.total}` : '0/0';
  } else if (message.e === 'engineSaved') {
    closeSheet();
  } else if (message.e === 'back') {
    goBack();
  }
}

// Download progress has no callback, so poll while the list is on screen.
setInterval(() => { if (view === 'library' && libraryTab === 'downloads' && !document.hidden) send('list', { what: 'downloads' }); }, 1000);
matchMedia('(prefers-color-scheme: light)').addEventListener('change', () => state && applyAppearance());

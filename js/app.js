import * as pdfjsLib from '../vendor/pdfjs/pdf.min.mjs';
import { nextPage, prevPage, goToPage, clampPage } from './navigation.js';
import { PdfView } from './viewer.js';
import { searchPages, nextMatch, prevMatch } from './search.js';
import { RecentFilesStore, createIndexedDbBackend } from './storage.js';
import { validatePdfFile, FileValidationError } from './fileValidation.js';
import { registerServiceWorker, initInstallPrompt, consumeSharedFile, consumeLaunchFile } from './pwa.js';

pdfjsLib.GlobalWorkerOptions.workerSrc = new URL('../vendor/pdfjs/pdf.worker.min.mjs', import.meta.url).href;

const $ = (id) => document.getElementById(id);

const els = {
  home: $('home'),
  viewer: $('viewer'),
  openBtn: $('open-btn'),
  fileInput: $('file-input'),
  dropzone: $('dropzone'),
  recentList: $('recent-list'),
  installPill: $('install-pill'),
  settingsBtn: $('settings-btn'),
  backBtn: $('back-btn'),
  filename: $('pdf-filename'),
  searchBtn: $('search-btn'),
  moreBtn: $('more-btn'),
  moreMenu: $('more-menu'),
  moreShareBtn: $('more-share-btn'),
  searchBar: $('search-bar'),
  searchInput: $('search-input'),
  searchCount: $('search-count'),
  searchPrev: $('search-prev'),
  searchNext: $('search-next'),
  searchClose: $('search-close'),
  scroll: $('pdf-scroll'),
  pagesContainer: $('pdf-pages'),
  toolbarTop: $('toolbar-top'),
  toolbarBottom: $('toolbar-bottom'),
  prevPageBtn: $('prev-page-btn'),
  nextPageBtn: $('next-page-btn'),
  pageIndicator: $('page-indicator'),
  zoomInBtn: $('zoom-in-btn'),
  zoomOutBtn: $('zoom-out-btn'),
  sheetBackdrop: $('sheet-backdrop'),
  sheet: $('settings-sheet'),
  errorToast: $('error-toast'),
};

const recentStore = new RecentFilesStore(createIndexedDbBackend(), { limit: 10 });

const state = {
  pdfDoc: null,
  currentFile: null,
  fileMeta: null,
  currentPage: 1,
  totalPages: 1,
  theme: 'system',
  keepAwake: false,
  pageTextCache: new Map(),
  searchResults: [],
  searchIndex: -1,
  wakeLock: null,
};


function showScreen(target) {
  const screens = [els.home, els.viewer];
  for (const s of screens) {
    if (s === target) {
      s.hidden = false;
      s.classList.add('is-entering');
      void s.offsetWidth;
      s.classList.remove('is-entering');
      s.classList.remove('is-leaving');
    } else if (!s.hidden) {
      s.classList.add('is-leaving');
      const onEnd = () => {
        s.hidden = true;
        s.classList.remove('is-leaving');
        s.removeEventListener('transitionend', onEnd);
      };
      s.addEventListener('transitionend', onEnd);
    }
  }
}

function showError(message) {
  els.errorToast.textContent = message;
  els.errorToast.classList.add('is-visible');
  clearTimeout(showError._t);
  showError._t = setTimeout(() => els.errorToast.classList.remove('is-visible'), 3000);
}


async function openPdfFromArrayBuffer(arrayBuffer, meta) {
  const validation = validatePdfFile(meta, arrayBuffer);
  if (!validation.valid) {
    showError(new FileValidationError(validation.reason).message);
    return;
  }

  teardownCurrentDocument();

  try {
    const loadingTask = pdfjsLib.getDocument({ data: arrayBuffer, isEvalSupported: false });
    const pdfDoc = await loadingTask.promise;
    state.pdfDoc = pdfDoc;
    state.fileMeta = meta;
    state.totalPages = pdfDoc.numPages;

    const saved = await findRecentEntry(meta.name);
    state.currentPage = clampPage((saved?.size === meta.size && saved.lastPage) || 1, state.totalPages);

    els.filename.textContent = meta.name;
    showScreen(els.viewer);
    setToolbarsVisible(true);
    await view.load(pdfDoc, state.currentPage);
    updatePageIndicator();

    await recentStore.add({
      name: meta.name,
      size: meta.size,
      lastPage: state.currentPage,
      totalPages: state.totalPages,
    });
    renderRecentList();
  } catch (err) {
    console.error(err);
    showError('This PDF could not be opened. It may be corrupted or password-protected.');
  }
}

async function findRecentEntry(name) {
  try {
    const list = await recentStore.list();
    return list.find((e) => e.name === name);
  } catch {
    return null;
  }
}

function teardownCurrentDocument() {
  clearTimeout(saveTimer);
  view.destroy();
  state.pdfDoc?.destroy();
  state.pdfDoc = null;
  state.pageTextCache.clear();
  state.searchResults = [];
  state.searchIndex = -1;
}

function updatePageIndicator() {
  els.pageIndicator.textContent = `${state.currentPage} / ${state.totalPages}`;
}

let saveTimer;
function onPage(page) {
  if (page === state.currentPage) return;
  state.currentPage = page;
  updatePageIndicator();
  clearTimeout(saveTimer);
  const { name } = state.fileMeta;
  saveTimer = setTimeout(() => recentStore.updatePosition(name, page).catch(() => {}), 400);
}

function scrollToPage(page) {
  state.currentPage = clampPage(page, state.totalPages);
  view.goTo(state.currentPage);
  updatePageIndicator();
}

function setToolbarsVisible(visible) {
  els.toolbarTop.classList.toggle('is-hidden', !visible);
  els.toolbarBottom.classList.toggle('is-hidden', !visible);
}

const view = new PdfView(els.scroll, els.pagesContainer, {
  onPage,
  onTap: () => setToolbarsVisible(els.toolbarTop.classList.contains('is-hidden')),
});

els.prevPageBtn.addEventListener('click', () => scrollToPage(prevPage(state.currentPage, state.totalPages)));
els.nextPageBtn.addEventListener('click', () => scrollToPage(nextPage(state.currentPage, state.totalPages)));
els.zoomInBtn.addEventListener('click', () => view.zoomBy(1.25));
els.zoomOutBtn.addEventListener('click', () => view.zoomBy(0.8));

document.addEventListener('keydown', (e) => {
  if (!state.pdfDoc || !(e.ctrlKey || e.metaKey)) return;
  if (e.key === '+' || e.key === '=') view.zoomBy(1.25);
  else if (e.key === '-') view.zoomBy(0.8);
  else if (e.key === '0') view.setScale(view.fitScale());
  else return;
  e.preventDefault();
});


els.searchBtn.addEventListener('click', () => {
  closeMoreMenu();
  els.searchBar.classList.add('is-open');
  els.searchInput.focus();
});

els.searchClose.addEventListener('click', (e) => {
  e.preventDefault();
  closeSearch();
});

function closeSearch() {
  els.searchInput.blur();
  els.searchBar.classList.remove('is-open');
  state.searchResults = [];
  state.searchIndex = -1;
  els.searchCount.textContent = '';
}

document.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') {
    if (els.searchBar.classList.contains('is-open')) closeSearch();
    else if (els.moreMenu.classList.contains('is-open')) closeMoreMenu();
  }
});

async function ensureAllTextExtracted() {
  for (let p = 1; p <= state.totalPages; p++) {
    if (state.pageTextCache.has(p)) continue;
    try {
      const page = await state.pdfDoc.getPage(p);
      await extractTextForPage(p, page);
    } catch {
      /* skip unreadable page */
    }
  }
}

let searchDebounce;
els.searchInput.addEventListener('input', () => {
  clearTimeout(searchDebounce);
  searchDebounce = setTimeout(runSearch, 250);
});

async function runSearch() {
  const query = els.searchInput.value;
  if (!query.trim()) {
    state.searchResults = [];
    els.searchCount.textContent = '';
    return;
  }
  await ensureAllTextExtracted();
  const pageTexts = [];
  for (let p = 1; p <= state.totalPages; p++) pageTexts[p - 1] = state.pageTextCache.get(p) || '';
  state.searchResults = searchPages(pageTexts, query);
  state.searchIndex = state.searchResults.length ? 0 : -1;
  updateSearchCount();
  if (state.searchIndex >= 0) jumpToSearchResult();
}

function updateSearchCount() {
  els.searchCount.textContent = state.searchResults.length
    ? `${state.searchIndex + 1}/${state.searchResults.length}`
    : 'No results';
}

function jumpToSearchResult() {
  const match = state.searchResults[state.searchIndex];
  if (match) scrollToPage(match.page);
}

els.searchNext.addEventListener('click', () => {
  state.searchIndex = nextMatch(state.searchResults, state.searchIndex);
  updateSearchCount();
  jumpToSearchResult();
});

els.searchPrev.addEventListener('click', () => {
  state.searchIndex = prevMatch(state.searchResults, state.searchIndex);
  updateSearchCount();
  jumpToSearchResult();
});


els.moreBtn.addEventListener('click', (e) => {
  e.stopPropagation();
  if (els.moreMenu.classList.contains('is-open')) closeMoreMenu();
  else openMoreMenu();
});

document.addEventListener('click', (e) => {
  if (!els.moreMenu.classList.contains('is-open')) return;
  if (e.target === els.moreBtn || els.moreBtn.contains(e.target)) return;
  if (els.moreMenu.contains(e.target)) return;
  closeMoreMenu();
});

function openMoreMenu() {
  els.moreShareBtn.hidden = !navigator.share;
  els.moreMenu.hidden = false;
  void els.moreMenu.offsetWidth;
  els.moreMenu.classList.add('is-open');
  els.moreBtn.setAttribute('aria-expanded', 'true');
}

function closeMoreMenu() {
  els.moreMenu.classList.remove('is-open');
  els.moreBtn.setAttribute('aria-expanded', 'false');
  setTimeout(() => {
    if (!els.moreMenu.classList.contains('is-open')) els.moreMenu.hidden = true;
  }, 180);
}

els.moreMenu.addEventListener('click', async (e) => {
  const btn = e.target.closest('button[data-action]');
  if (!btn) return;
  closeMoreMenu();
  if (btn.dataset.action === 'info') showDocumentInfo();
  else if (btn.dataset.action === 'fullscreen') toggleFullscreen();
  else if (btn.dataset.action === 'print') printDocument();
  else if (btn.dataset.action === 'share') shareDocument();
});

async function showDocumentInfo() {
  if (!state.pdfDoc || !state.fileMeta) return;
  const sizeMb = (state.fileMeta.size / (1024 * 1024)).toFixed(2);
  showError(`${state.fileMeta.name} · ${state.totalPages} pages · ${sizeMb} MB`);
}

function toggleFullscreen() {
  if (!document.fullscreenElement) {
    document.documentElement.requestFullscreen?.().catch(() => {});
  } else {
    document.exitFullscreen?.().catch(() => {});
  }
}

function printDocument() {
  window.print();
}

async function shareDocument() {
  if (!navigator.share || !state.currentFile) return;
  try {
    await navigator.share({ files: [state.currentFile], title: state.fileMeta?.name });
  } catch {
    /* user cancelled or share failed; no-op */
  }
}


els.openBtn.addEventListener('click', () => els.fileInput.click());

els.fileInput.addEventListener('change', async () => {
  const file = els.fileInput.files?.[0];
  if (!file) return;
  await loadFile(file);
  els.fileInput.value = '';
});

async function loadFile(file) {
  state.currentFile = file;
  const arrayBuffer = await file.arrayBuffer();
  await openPdfFromArrayBuffer(arrayBuffer, { name: file.name, size: file.size });
}

['dragover', 'dragenter'].forEach((evt) =>
  els.dropzone.addEventListener(evt, () => els.dropzone.classList.add('is-dragover'))
);
['dragleave', 'drop'].forEach((evt) =>
  els.dropzone.addEventListener(evt, () => els.dropzone.classList.remove('is-dragover'))
);

els.home.addEventListener('dragover', (e) => e.preventDefault());
els.home.addEventListener('drop', async (e) => {
  e.preventDefault();
  const file = e.dataTransfer?.files?.[0];
  if (file) await loadFile(file);
});

els.backBtn.addEventListener('click', () => {
  closeMoreMenu();
  closeSearch();
  teardownCurrentDocument();
  showScreen(els.home);
  renderRecentList();
});


async function renderRecentList() {
  const list = await recentStore.list().catch(() => []);
  els.recentList.innerHTML = '';
  for (const entry of list) {
    const btn = document.createElement('button');
    btn.className = 'recent-item';
    btn.type = 'button';
    btn.innerHTML = `<span class="name">${escapeHtml(entry.name)}</span><span class="page-info">p.${entry.lastPage}/${entry.totalPages}</span>`;
    btn.addEventListener('click', () => {
      showError('Reopen this file from where you saved it — the app only remembers your reading position, not the file itself.');
    });
    els.recentList.appendChild(btn);
  }
}

function escapeHtml(s) {
  const d = document.createElement('div');
  d.textContent = s;
  return d.innerHTML;
}


els.settingsBtn.addEventListener('click', openSettings);
els.sheetBackdrop.addEventListener('click', closeSettings);

function openSettings() {
  els.sheetBackdrop.hidden = false;
  els.sheet.hidden = false;
  void els.sheet.offsetWidth;
  els.sheetBackdrop.classList.add('is-open');
  els.sheet.classList.add('is-open');
}

function closeSettings() {
  els.sheetBackdrop.classList.remove('is-open');
  els.sheet.classList.remove('is-open');
  setTimeout(() => {
    els.sheetBackdrop.hidden = true;
    els.sheet.hidden = true;
  }, 180);
}

document.querySelectorAll('.segmented').forEach((group) => {
  const setting = group.dataset.setting;
  group.addEventListener('click', (e) => {
    const btn = e.target.closest('button');
    if (!btn) return;
    group.querySelectorAll('button').forEach((b) => b.setAttribute('aria-pressed', 'false'));
    btn.setAttribute('aria-pressed', 'true');
    applySetting(setting, btn.dataset.value);
  });
});

function applySetting(setting, value) {
  if (setting === 'theme') {
    state.theme = value;
    document.documentElement.dataset.theme = value === 'system' ? '' : value;
    if (value === 'system') delete document.documentElement.dataset.theme;
  } else if (setting === 'zoomMode') {
    view.setMode(value);
  } else if (setting === 'keepAwake') {
    state.keepAwake = value === 'on';
    toggleWakeLock(state.keepAwake);
  }
}

async function toggleWakeLock(on) {
  try {
    if (on && 'wakeLock' in navigator) {
      state.wakeLock = await navigator.wakeLock.request('screen');
    } else if (!on && state.wakeLock) {
      await state.wakeLock.release();
      state.wakeLock = null;
    }
  } catch {
    /* wake lock not available; ignore */
  }
}


async function boot() {
  registerServiceWorker();
  initInstallPrompt(els.installPill);
  renderRecentList();

  const sharedFile = await consumeSharedFile();
  if (sharedFile) {
    await loadFile(sharedFile);
    return;
  }
  const launchFile = await consumeLaunchFile();
  if (launchFile) {
    await loadFile(launchFile);
  }
}

boot();

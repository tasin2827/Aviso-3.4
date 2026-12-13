// Pure Vanilla JS Content Script for Aviso.bz (Bulletproof Bottom-Up YouTube & Surfing Scanner)

(function initAvisoContentScript() {
  if (window.__avisoContentScriptLoaded) return;
  window.__avisoContentScriptLoaded = true;

  let keepAlivePort = null;
  let lastClickedContext = null;
  const stuckCounts = Object.create(null);

  let tabKeepAliveAudio = null;
  let tabKeepAliveBlobUrl = null;
  let tabKeepAliveCtx = null;
  let tabKeepAliveOsc = null;
  let tabKeepAliveRunning = false;

  function createTabSilentWavUrl() {
    if (tabKeepAliveBlobUrl) return tabKeepAliveBlobUrl;
    const sampleRate = 8000;
    const numSamples = sampleRate;
    const buffer = new ArrayBuffer(44 + numSamples * 2);
    const view = new DataView(buffer);
    function writeStr(off, s) {
      for (let i = 0; i < s.length; i += 1) view.setUint8(off + i, s.charCodeAt(i));
    }
    writeStr(0, 'RIFF');
    view.setUint32(4, 36 + numSamples * 2, true);
    writeStr(8, 'WAVE');
    writeStr(12, 'fmt ');
    view.setUint32(16, 16, true);
    view.setUint16(20, 1, true);
    view.setUint16(22, 1, true);
    view.setUint32(24, sampleRate, true);
    view.setUint32(28, sampleRate * 2, true);
    view.setUint16(32, 2, true);
    view.setUint16(34, 16, true);
    writeStr(36, 'data');
    view.setUint32(40, numSamples * 2, true);
    tabKeepAliveBlobUrl = URL.createObjectURL(new Blob([buffer], { type: 'audio/wav' }));
    return tabKeepAliveBlobUrl;
  }

  function startTabAudioKeepAlive() {
    tabKeepAliveRunning = true;
    try {
      if (!tabKeepAliveAudio) {
        tabKeepAliveAudio = document.createElement('audio');
        tabKeepAliveAudio.id = 'aviso-pro-tab-keepalive';
        tabKeepAliveAudio.loop = true;
        tabKeepAliveAudio.style.display = 'none';
        (document.body || document.documentElement).appendChild(tabKeepAliveAudio);
      }
      const url = createTabSilentWavUrl();
      if (tabKeepAliveAudio.src !== url) tabKeepAliveAudio.src = url;
      tabKeepAliveAudio.muted = false;
      tabKeepAliveAudio.volume = 0.01;
      if (tabKeepAliveAudio.paused) {
        tabKeepAliveAudio.play().catch(function () {});
      }
    } catch (_e) {}
    try {
      const Ctx = window.AudioContext || window.webkitAudioContext;
      if (Ctx) {
        if (!tabKeepAliveCtx) {
          tabKeepAliveCtx = new Ctx();
        }
        if (tabKeepAliveCtx.state === 'suspended') {
          tabKeepAliveCtx.resume().catch(function () {});
        }
        if (!tabKeepAliveOsc) {
          const osc = tabKeepAliveCtx.createOscillator();
          const gain = tabKeepAliveCtx.createGain();
          osc.frequency.value = 1;
          gain.gain.value = 0.0001;
          osc.connect(gain);
          gain.connect(tabKeepAliveCtx.destination);
          osc.start();
          tabKeepAliveOsc = osc;
        }
      }
    } catch (_eAudio) {}
    try {
      if ('mediaSession' in navigator) {
        navigator.mediaSession.metadata = new MediaMetadata({
          title: 'Aviso Pro Automation',
          artist: 'Active Background Engine',
        });
        navigator.mediaSession.playbackState = 'playing';
        try { navigator.mediaSession.setActionHandler('play', function () {}); } catch (_h1) {}
        try { navigator.mediaSession.setActionHandler('pause', function () {}); } catch (_h2) {}
      }
    } catch (_e2) {}
  }

  function stopTabAudioKeepAlive() {
    tabKeepAliveRunning = false;
    try {
      if (tabKeepAliveAudio) {
        tabKeepAliveAudio.pause();
        tabKeepAliveAudio.removeAttribute('src');
        if (typeof tabKeepAliveAudio.load === 'function') tabKeepAliveAudio.load();
        if (tabKeepAliveAudio.parentNode) tabKeepAliveAudio.parentNode.removeChild(tabKeepAliveAudio);
        tabKeepAliveAudio = null;
      }
    } catch (_e) {}
    try {
      if (tabKeepAliveOsc) {
        tabKeepAliveOsc.stop();
        tabKeepAliveOsc.disconnect();
        tabKeepAliveOsc = null;
      }
      if (tabKeepAliveCtx) {
        tabKeepAliveCtx.close().catch(function () {});
        tabKeepAliveCtx = null;
      }
    } catch (_eAudio) {}
    try {
      if ('mediaSession' in navigator) {
        navigator.mediaSession.playbackState = 'none';
      }
    } catch (_e2) {}
  }

  try {
    chrome.storage.local.get(['aviso_running'], function (res) {
      if (res && res.aviso_running) {
        startTabAudioKeepAlive();
      }
    });
    chrome.storage.onChanged.addListener(function (changes) {
      if (changes && changes.aviso_running) {
        if (changes.aviso_running.newValue) {
          startTabAudioKeepAlive();
        } else {
          stopTabAudioKeepAlive();
        }
      }
    });
    document.addEventListener(
      'pointerdown',
      function () {
        if (tabKeepAliveRunning) startTabAudioKeepAlive();
      },
      { passive: true, capture: true }
    );
  } catch (_e) {}

  function connectKeepAlive() {
    try {
      keepAlivePort = chrome.runtime.connect({ name: 'keepAlive' });
      keepAlivePort.onDisconnect.addListener(function () {
        keepAlivePort = null;
        setTimeout(connectKeepAlive, 2500);
      });
    } catch (_e) {
      keepAlivePort = null;
    }
  }

  connectKeepAlive();
  setInterval(function () {
    if (keepAlivePort) {
      try {
        keepAlivePort.postMessage({ type: 'ping' });
      } catch (_e) {
        connectKeepAlive();
      }
    }
  }, 15000);

  function isVisible(el) {
    if (!el || !el.getBoundingClientRect) return false;
    const rect = el.getBoundingClientRect();
    if (rect.width <= 1 || rect.height <= 1) return false;
    const style = window.getComputedStyle(el);
    return style.display !== 'none' && style.visibility !== 'hidden' && style.opacity !== '0';
  }

  function clickOnce(el) {
    if (!el) return false;
    if (tabKeepAliveRunning) startTabAudioKeepAlive();
    try {
      el.scrollIntoView({ block: 'center', inline: 'nearest' });
    } catch (_e) {
      try {
        el.scrollIntoView();
      } catch (_e2) {}
    }
    try {
      if (typeof el.click === 'function') {
        el.click();
        return true;
      }
    } catch (_e) {}
    try {
      el.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, view: window }));
      return true;
    } catch (_e) {
      return false;
    }
  }

  function readBalanceText() {
    const selectors = [
      '#new-money-ballans',
      '.money-ballans',
      '.main-balance',
      '[class*="ballans"]',
      '[id*="ballans"]',
    ];
    for (let i = 0; i < selectors.length; i += 1) {
      const el = document.querySelector(selectors[i]);
      if (el && el.innerText) {
        const m = el.innerText.match(/(\d+(?:[.,]\d+)?)\s*(?:руб|₽|rub)?/i);
        if (m) return m[1].replace(',', '.') + ' ₽';
      }
    }
    const sidebarText = (document.body && document.body.innerText) || '';
    const match = sidebarText.match(/(\d+(?:[.,]\d+)?)\s*руб\.\s*\n?\s*Основной счет/i);
    return match ? match[1].replace(',', '.') + ' ₽' : null;
  }

  function parseSecondsFromText(text, fallback) {
    const m = String(text || '').match(/(\d+)\s*(?:сек|sec)/i);
    if (m) {
      const val = parseInt(m[1], 10);
      if (val >= 1 && val <= 600) return val;
    }
    return fallback;
  }

  function findButtonMatching(regexList, rootEl, allowRefuse) {
    const scope = rootEl || document;
    const candidates = scope.querySelectorAll(
      'a, button, input[type="button"], input[type="submit"], [role="button"], .btn, div.btn, span.btn, span[onclick], div[onclick], span.button, div.button'
    );
    for (let i = 0; i < candidates.length; i += 1) {
      const el = candidates[i];
      if (!isVisible(el)) continue;
      if (el.dataset && el.dataset.avisoClicked === '1') continue;
      const txt = (el.innerText || el.value || el.textContent || '').replace(/\s+/g, ' ').trim();
      if (!txt || txt.length > 90) continue;
      if (!allowRefuse && /отказаться|refuse|жалоба|report|скрыть|hide|инструкция|instruction/i.test(txt)) {
        continue;
      }
      for (let r = 0; r < regexList.length; r += 1) {
        if (regexList[r].test(txt)) {
          return el;
        }
      }
    }
    return null;
  }

  function findActiveLikeConfirmButton() {
    return findButtonMatching([
      /подтвердить\s+лайк/i,
      /confirm\s+like/i,
    ]);
  }

  function findActiveConfirmButton() {
    return findButtonMatching([
      /подтвердить\s+просмотр/i,
      /confirm\s+view(?:ing)?/i,
      /подтвердить\s+лайк/i,
      /confirm\s+like/i,
      /подтвердить\s+выполнение/i,
      /^подтвердить$/i,
      /^проверить$/i,
    ]);
  }

  function findRefuseButton(rootEl) {
    return findButtonMatching([/отказаться\s+от\s+выполнения/i, /\brefuse\b/i, /^отказаться$/i], rootEl, true);
  }

  function clickConfirmExactlyOnce(btn) {
    if (!btn) return false;
    if (tabKeepAliveRunning) startTabAudioKeepAlive();
    btn.dataset.avisoClicked = '1';
    try {
      btn.scrollIntoView({ block: 'center', inline: 'nearest' });
    } catch (_e) {}
    if (typeof btn.click === 'function') {
      btn.click();
      return true;
    }
    return false;
  }

  function findOptionalStartButton() {
    return findButtonMatching([
      /начать\s+просмотр/i,
      /приступить\s+к\s+просмотру/i,
      /start\s+viewing/i,
      /start\s+watching/i,
    ]);
  }

  function readRemainingCountdownOnAviso() {
    const text = (document.body && document.body.innerText) || '';
    const m = text.match(/(?:осталось|left|remaining)\s*:?\s*(\d+)\s*(?:сек|sec)/i);
    return m ? parseInt(m[1], 10) : null;
  }

  function hasGreenCompletionBanner() {
    const text = ((document.body && document.body.innerText) || '').toLowerCase();
    return text.indexOf('задача выполнена') !== -1 || text.indexOf('task completed') !== -1;
  }

  function readWatchVideoBadgeCount() {
    const els = document.querySelectorAll('a, button, span, div, li, td');
    for (let i = 0; i < els.length; i += 1) {
      const el = els[i];
      if (!isVisible(el)) continue;
      const txt = (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
      if (!txt || txt.length > 60) continue;
      const m = txt.match(/^(?:просмотр\s+видео|watch\s+video|watch\s+the\s+video)\s*[:(\[]?\s*(\d+)\s*[)\]]?$/i);
      if (m) {
        return parseInt(m[1], 10);
      }
      if (/^(?:просмотр\s+видео|watch\s+video)$/i.test(txt)) {
        const badge =
          (el.parentElement && el.parentElement.querySelector('.badge, .badge-success, [class*="green"], [class*="count"]')) ||
          el.querySelector('.badge, .badge-success, [class*="green"], [class*="count"]');
        if (badge && isVisible(badge)) {
          const bTxt = (badge.innerText || '').trim();
          if (/^\d+$/.test(bTxt)) {
            return parseInt(bTxt, 10);
          }
        }
      }
    }
    return null;
  }

  function recoverFromAviso404(preferSurf) {
    const bodyText = ((document.body && document.body.innerText) || '').toLowerCase();
    const is404 =
      bodyText.indexOf('404') !== -1 &&
      (bodyText.indexOf('страница не найдена') !== -1 ||
        bodyText.indexOf('not found') !== -1 ||
        bodyText.indexOf('перейдите на главную') !== -1);
    if (!is404) return { redirected: false };

    if (preferSurf) {
      const surfLink =
        document.querySelector('a[href*="tasks-surf"]') ||
        findButtonMatching([/^серфинг(?:\s*\d+)?$/i, /^surfing(?:\s*\d+)?$/i]);
      if (surfLink && isVisible(surfLink)) {
        clickOnce(surfLink);
        return { redirected: true, reason: '404_clicked_surf' };
      }
      window.location.href = 'https://aviso.bz/tasks-surf';
      return { redirected: true, reason: '404_forced_surf_url' };
    }

    const ytSideLinks = document.querySelectorAll('a[href*="tasks-youtube"], nav a, aside a, .sidebar a, .left-menu a, a, div[onclick], span[onclick]');
    for (let i = 0; i < ytSideLinks.length; i += 1) {
      const el = ytSideLinks[i];
      if (!isVisible(el)) continue;
      const href = (el.getAttribute('href') || '').toLowerCase();
      const txt = (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
      if (href.indexOf('tasks-youtube') !== -1 || /^youtube(?:\s*\d+)?$/i.test(txt)) {
        clickOnce(el);
        return { redirected: true, reason: '404_clicked_youtube' };
      }
    }
    window.location.href = 'https://aviso.bz/tasks-youtube';
    return { redirected: true, reason: '404_forced_url' };
  }

  function ensureYouTubeAllTab() {
    const recovered404 = recoverFromAviso404(false);
    if (recovered404.redirected) {
      return recovered404;
    }

    const url = window.location.href.toLowerCase();
    if (url.indexOf('tab=lik') !== -1 || url.indexOf('tab=sub') !== -1 || url.indexOf('tab=exp') !== -1) {
      const allBtn = findButtonMatching([/^все$/i, /^all$/i]);
      if (allBtn) {
        clickOnce(allBtn);
        return { redirected: true, reason: 'switched_to_all_tab' };
      }
      window.location.href = 'https://aviso.bz/tasks-youtube';
      return { redirected: true, reason: 'forced_tasks_youtube_url' };
    }

    const activeFilteredTab = document.querySelector(
      'a[href*="tab=lik"].active, a[href*="tab=sub"].active, .active a[href*="tab=lik"], .active a[href*="tab=sub"]'
    );
    if (activeFilteredTab) {
      const allTabLink = findButtonMatching([/^все$/i, /^all$/i]);
      if (allTabLink) {
        clickOnce(allTabLink);
        return { redirected: true, reason: 'activated_all_tab' };
      }
      window.location.href = 'https://aviso.bz/tasks-youtube';
      return { redirected: true, reason: 'forced_all_url' };
    }

    return { redirected: false };
  }

  function isLeafSubtitleMatch(el, subtitleTokens) {
    if (!isVisible(el)) return false;
    const txt = (el.innerText || '').replace(/\s+/g, ' ').trim().toLowerCase();
    if (!txt || txt.length > 90) return false;

    let matched = false;
    for (let i = 0; i < subtitleTokens.length; i += 1) {
      if (txt.indexOf(subtitleTokens[i]) !== -1) {
        matched = true;
        break;
      }
    }
    if (!matched) return false;

    // Ensure we start from the innermost leaf element matching the subtitle
    const children = el.children || [];
    for (let c = 0; c < children.length; c += 1) {
      const cTxt = (children[c].innerText || '').replace(/\s+/g, ' ').trim().toLowerCase();
      for (let t = 0; t < subtitleTokens.length; t += 1) {
        if (cTxt.indexOf(subtitleTokens[t]) !== -1) {
          return false;
        }
      }
    }
    return true;
  }

  function findSmallestRowContainer(subtitleEl, excludedWords) {
    let cur = subtitleEl.parentElement;
    for (let level = 1; level <= 5 && cur; level += 1) {
      const tag = cur.tagName;
      if (tag === 'TR' || tag === 'DIV') {
        const rect = cur.getBoundingClientRect();
        if (rect.height >= 24 && rect.height <= 240 && rect.width >= 150) {
          const rowText = (cur.innerText || '').replace(/\s+/g, ' ').trim();
          const low = rowText.toLowerCase();
          if (/(\d+)\s*(?:сек|sec)/i.test(rowText)) {
            let hasExcluded = false;
            for (let i = 0; i < excludedWords.length; i += 1) {
              if (low.indexOf(excludedWords[i]) !== -1) {
                hasExcluded = true;
                break;
              }
            }
            if (!hasExcluded) {
              return cur;
            }
          }
        }
      }
      cur = cur.parentElement;
    }
    return null;
  }

  function findTopLineBlueLink(row, subtitleEl, subtitleTokens) {
    const rowRect = row.getBoundingClientRect();
    const subRect = subtitleEl.getBoundingClientRect();
    const candidates = Array.from(row.querySelectorAll('a, span[onclick], div[onclick], [onclick]'));

    let best = null;
    let bestScore = -Infinity;

    for (let i = 0; i < candidates.length; i += 1) {
      const cand = candidates[i];
      if (!isVisible(cand)) continue;
      if (cand === subtitleEl || cand.contains(subtitleEl)) continue;

      const txt = (cand.innerText || cand.textContent || '').replace(/\s+/g, ' ').trim();
      if (!txt) continue; // Ignore icon-only elements (thumbnail/arrows)
      if (/^(?:↓|↑|×|✕|!|\?|x)$/i.test(txt)) continue;
      if (/инструкция|жалоба|скрыть|закрыть|подтвердить|отказаться|проверить|instruction|report|hide|refuse/i.test(txt)) {
        continue;
      }

      const cRect = cand.getBoundingClientRect();
      const strictlyAboveSubtitle = cRect.bottom <= subRect.top + 6;
      const lowTxt = txt.toLowerCase();
      let isSubtitleItself = false;
      for (let t = 0; t < subtitleTokens.length; t += 1) {
        if (lowTxt === subtitleTokens[t]) {
          isSubtitleItself = true;
          break;
        }
      }
      if (isSubtitleItself && !strictlyAboveSubtitle) continue;
      // Never click the small right-side icons (report / hide / expand)
      if (cRect.left > rowRect.left + rowRect.width * 0.78) continue;

      let score = 0;
      const centerY = cRect.top + cRect.height * 0.5;
      if (centerY <= subRect.top + 4) {
        score += 200; // Positioned directly above subtitle
      }
      if (cRect.bottom <= subRect.bottom + 4) {
        score += 50;
      }
      if (cRect.left >= subRect.left - 35) {
        score += 30;
      }
      if (cand.tagName === 'A' || cand.hasAttribute('onclick')) {
        score += 20;
      }
      score -= Math.abs(subRect.top - cRect.bottom) * 0.4;

      if (score > bestScore) {
        bestScore = score;
        best = cand;
      }
    }

    return best;
  }

  function scanYouTubeVideoRowsBottomUp() {
    const subtitleTokens = ['просмотр видеоролика', 'watch the video'];
    const excludedWords = [
      'осталось',
      'left:',
      'отказаться',
      'refuse',
      'задача выполнена',
      'task completed',
      'поставить лайк',
      'подписаться',
    ];

    const allEls = document.querySelectorAll('span, div, td, p, small, b, strong');
    const seenRows = new Set();
    const watchRows = [];

    for (let i = 0; i < allEls.length; i += 1) {
      const subEl = allEls[i];
      if (!isLeafSubtitleMatch(subEl, subtitleTokens)) continue;

      const row = findSmallestRowContainer(subEl, excludedWords);
      if (!row || seenRows.has(row)) continue;
      if (row.dataset && row.dataset.avisoDone === '1') continue;
      seenRows.add(row);

      const link = findTopLineBlueLink(row, subEl, subtitleTokens);
      if (!link) continue;

      const rowText = (row.innerText || '').replace(/\s+/g, ' ').trim();
      const title = (link.innerText || link.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 80);
      watchRows.push({
        row: row,
        subtitleEl: subEl,
        link: link,
        tariffSeconds: parseSecondsFromText(rowText, 15),
        title: title || 'Video',
      });
    }

    return watchRows;
  }

  function isExactLikeSubtitleMatch(el) {
    if (!isVisible(el)) return false;
    const txt = (el.innerText || '').replace(/\s+/g, ' ').trim().toLowerCase();
    if (txt !== 'поставить лайк' && txt !== 'like it') return false;
    if (el.closest && el.closest('.tabs, .nav-tabs, [role="tablist"], .tasks-nav, .filter')) {
      return false;
    }
    const children = el.children || [];
    for (let c = 0; c < children.length; c += 1) {
      const cTxt = (children[c].innerText || '').replace(/\s+/g, ' ').trim().toLowerCase();
      if (cTxt === 'поставить лайк' || cTxt === 'like it') {
        return false;
      }
    }
    return true;
  }

  function findSmallestLikeRowContainer(subtitleEl) {
    const excludedWords = [
      'просмотр видеоролика',
      'watch the video',
      'просмотр видео',
      'подписаться',
      'subscribe',
      'задача выполнена',
      'task completed',
      'отказаться',
      'refuse',
      'осталось',
      'left:',
    ];
    let cur = subtitleEl.parentElement;
    for (let level = 1; level <= 5 && cur; level += 1) {
      const tag = cur.tagName;
      if (tag === 'TR' || tag === 'DIV') {
        const rect = cur.getBoundingClientRect();
        if (rect.height >= 24 && rect.height <= 240 && rect.width >= 150) {
          const low = ((cur.innerText || '') + '').replace(/\s+/g, ' ').trim().toLowerCase();
          let hasExcluded = false;
          for (let i = 0; i < excludedWords.length; i += 1) {
            if (low.indexOf(excludedWords[i]) !== -1) {
              hasExcluded = true;
              break;
            }
          }
          if (!hasExcluded) {
            return cur;
          }
        }
      }
      cur = cur.parentElement;
    }
    return null;
  }

  function scanYouTubeLikeRowsBottomUp() {
    const subtitleTokens = ['поставить лайк', 'like it'];
    const allEls = document.querySelectorAll('span, div, td, p, small, b, strong');
    const seenRows = new Set();
    const likeRows = [];

    for (let i = 0; i < allEls.length; i += 1) {
      const subEl = allEls[i];
      if (!isExactLikeSubtitleMatch(subEl)) continue;

      const row = findSmallestLikeRowContainer(subEl);
      if (!row || seenRows.has(row)) continue;
      if (row.dataset && row.dataset.avisoDone === '1') continue;
      seenRows.add(row);

      const link = findTopLineBlueLink(row, subEl, subtitleTokens);
      if (!link) continue;

      const title = (link.innerText || link.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 80);
      likeRows.push({
        row: row,
        subtitleEl: subEl,
        link: link,
        title: title || 'Like Video',
      });
    }

    return likeRows;
  }

  function scanSurfingRowsBottomUp() {
    const subtitleTokens = ['просмотр сайта', 'view website', 'view site'];
    const excludedWords = [
      'осталось',
      'left:',
      'отказаться',
      'refuse',
      'задача выполнена',
      'task completed',
      'статические ссылки',
      'static links',
      'просмотр видеоролика',
      'поставить лайк',
      'подписаться',
    ];

    const allEls = document.querySelectorAll('span, div, td, p, small, b, strong');
    const seenRows = new Set();
    const surfRows = [];

    for (let i = 0; i < allEls.length; i += 1) {
      const subEl = allEls[i];
      if (!isLeafSubtitleMatch(subEl, subtitleTokens)) continue;

      const row = findSmallestRowContainer(subEl, excludedWords);
      if (!row || seenRows.has(row)) continue;
      if (row.dataset && row.dataset.avisoDone === '1') continue;
      seenRows.add(row);

      const link = findTopLineBlueLink(row, subEl, subtitleTokens);
      if (!link) continue;

      const rowText = (row.innerText || '').replace(/\s+/g, ' ').trim();
      const title = (link.innerText || link.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 80);
      surfRows.push({
        row: row,
        subtitleEl: subEl,
        link: link,
        tariffSeconds: parseSecondsFromText(rowText, 15),
        title: title || 'Website',
      });
    }

    return surfRows;
  }

  function checkOrphanOrStuckTask() {
    const balance = readBalanceText();
    const orphanLikeConfirm = findActiveLikeConfirmButton();
    if (orphanLikeConfirm) {
      orphanLikeConfirm.dataset.avisoClicked = '1';
      clickOnce(orphanLikeConfirm);
      return {
        handled: true,
        result: { action: 'CONFIRMED_ORPHAN', orphanKind: 'like', balance: balance },
      };
    }

    const orphanConfirm = findActiveConfirmButton();
    if (orphanConfirm) {
      orphanConfirm.dataset.avisoClicked = '1';
      clickOnce(orphanConfirm);
      return {
        handled: true,
        result: { action: 'CONFIRMED_ORPHAN', orphanKind: 'watch', balance: balance },
      };
    }

    const continueBtn = findButtonMatching([/продолжить\s+просмотр/i, /continue\s+viewing/i]);
    if (continueBtn) {
      const row = continueBtn.closest('tr, div') || document.body;
      const rowText = (row.innerText || '').replace(/\s+/g, ' ').trim();
      const key = row.id || rowText.slice(0, 80);
      stuckCounts[key] = (stuckCounts[key] || 0) + 1;

      if (stuckCounts[key] >= 2) {
        const refuseBtn = findRefuseButton(row) || findRefuseButton();
        if (refuseBtn) {
          refuseBtn.dataset.avisoClicked = '1';
          clickOnce(refuseBtn);
          delete stuckCounts[key];
          return {
            handled: true,
            result: { action: 'REFUSED_STUCK', balance: balance },
          };
        }
      }

      continueBtn.dataset.avisoClicked = '1';
      clickOnce(continueBtn);
      return {
        handled: true,
        continueTask: true,
        tariffSeconds: parseSecondsFromText(rowText, 15),
        row: row,
        link: continueBtn,
        balance: balance,
      };
    }

    return { handled: false, balance: balance };
  }

  function parseIntermediateRequiredSeconds(rootEl) {
    const scopeText = (((rootEl && rootEl.innerText) || (document.body && document.body.innerText) || '') + '')
      .replace(/\s+/g, ' ')
      .trim();
    if (!scopeText) return 0;
    const ctxMin = scopeText.match(
      /(?:for\s+at\s+least|at\s+least|не\s+менее|минимум(?:\s+на)?)\s+(\d+(?:[.,]\d+)?)\s*(?:minutes?|mins?|мин(?:ут[аыу]?)?)\b/i
    );
    if (ctxMin) {
      const mVal = parseFloat(ctxMin[1].replace(',', '.'));
      if (mVal > 0 && mVal <= 120) return Math.round(mVal * 60);
    }
    const ctxSec = scopeText.match(
      /(?:for\s+at\s+least|at\s+least|не\s+менее|минимум(?:\s+на)?)\s+(\d+)\s*(?:seconds?|secs?|сек(?:унд[аыу]?)?)\b/i
    );
    if (ctxSec) {
      const sVal = parseInt(ctxSec[1], 10);
      if (sVal > 0 && sVal <= 7200) return sVal;
    }
    const anyMin = scopeText.match(/\b(\d+(?:[.,]\d+)?)\s*(?:minutes?|mins?|минуты|минуту|минута|минут)\b/i);
    if (anyMin) {
      const mVal2 = parseFloat(anyMin[1].replace(',', '.'));
      if (mVal2 > 0 && mVal2 <= 120) return Math.round(mVal2 * 60);
    }
    return 0;
  }

  function verifyClickProgression(startUrl, maxMs) {
    return new Promise(function (resolve) {
      const startedAt = Date.now();
      const timer = setInterval(function () {
        if (window.location.href !== startUrl) {
          clearInterval(timer);
          resolve({ verified: true, clickedStart: false, requiredSeconds: 0, reason: 'url_changed' });
          return;
        }
        const startBtn = findOptionalStartButton();
        if (startBtn) {
          const cardEl =
            startBtn.closest('.modal, .popup, .dialog, [role="dialog"], form, tr, div') || document.body;
          const reqSec = parseIntermediateRequiredSeconds(cardEl) || parseIntermediateRequiredSeconds(document.body);
          startBtn.dataset.avisoClicked = '1';
          clickOnce(startBtn);
          clearInterval(timer);
          resolve({ verified: true, clickedStart: true, requiredSeconds: reqSec, reason: 'clicked_start_btn' });
          return;
        }
        if (readRemainingCountdownOnAviso() !== null) {
          clearInterval(timer);
          resolve({ verified: true, clickedStart: false, requiredSeconds: 0, reason: 'countdown_visible' });
          return;
        }
        if (Date.now() - startedAt >= maxMs) {
          clearInterval(timer);
          resolve({ verified: false, clickedStart: false, requiredSeconds: 0, reason: 'no_inline_change' });
        }
      }, 100);
    });
  }

  function triggerSingleFallbackClick() {
    if (!lastClickedContext || !lastClickedContext.link) {
      return { clicked: false };
    }
    const { link, row } = lastClickedContext;
    const altLink =
      (link.hasAttribute && link.hasAttribute('onclick') ? link : null) ||
      (row ? row.querySelector('a[onclick], a[href]') : null) ||
      link;

    if (altLink && !altLink.dataset.avisoFallbackClicked) {
      altLink.dataset.avisoFallbackClicked = '1';
      clickOnce(altLink);
      return { clicked: true };
    }
    return { clicked: false };
  }

  chrome.runtime.onMessage.addListener(function (msg, _sender, sendResponse) {
    if (!msg || typeof msg !== 'object') return false;

    if (msg.type === 'AVISO_PING') {
      sendResponse({ ok: true, url: window.location.href, balance: readBalanceText() });
      return true;
    }

    if (msg.type === 'SCAN_OR_START_YT') {
      const tabResult = ensureYouTubeAllTab();
      if (tabResult.redirected) {
        sendResponse({ redirected: true, reason: tabResult.reason, balance: readBalanceText() });
        return true;
      }

      const orphanOrStuck = checkOrphanOrStuckTask();
      if (orphanOrStuck.handled && orphanOrStuck.result) {
        sendResponse(orphanOrStuck.result);
        return true;
      }
      if (orphanOrStuck.handled && orphanOrStuck.continueTask) {
        const startUrl = window.location.href;
        lastClickedContext = { row: orphanOrStuck.row, link: orphanOrStuck.link };
        verifyClickProgression(startUrl, 800).then(function (ver) {
          sendResponse({
            action: 'STARTED_WATCH',
            watchCount: 1,
            tariffSeconds: orphanOrStuck.tariffSeconds,
            title: 'Continued Video',
            verifiedInline: ver.verified,
            clickedStart: ver.clickedStart,
            balance: orphanOrStuck.balance,
          });
        });
        return true;
      }

      const watchRows = scanYouTubeVideoRowsBottomUp();
      const watchCount = watchRows.length;
      const likeRows = scanYouTubeLikeRowsBottomUp();
      const likeCount = likeRows.length;
      const badgeCount = readWatchVideoBadgeCount();
      const balance = readBalanceText();

      if (msg.scanOnly) {
        sendResponse({
          action: 'SCANNED',
          watchCount: watchCount,
          likeCount: likeCount,
          badgeCount: badgeCount,
          balance: balance,
        });
        return true;
      }

      if (watchCount > 0) {
        const chosen = watchRows[0];
        chosen.row.dataset.avisoDone = '1';
        lastClickedContext = { row: chosen.row, link: chosen.link };
        const startUrl = window.location.href;

        clickOnce(chosen.link);
        verifyClickProgression(startUrl, 1200).then(function (ver) {
          sendResponse({
            action: 'STARTED_WATCH',
            watchCount: watchCount,
            likeCount: likeCount,
            badgeCount: badgeCount,
            tariffSeconds: ver.requiredSeconds > 0 ? Math.max(chosen.tariffSeconds, ver.requiredSeconds) : chosen.tariffSeconds,
            title: chosen.title,
            verifiedInline: ver.verified,
            clickedStart: ver.clickedStart,
            balance: balance,
          });
        });
        return true;
      }

      if (likeCount > 0 && !msg.watchOnly) {
        const chosenLike = likeRows[0];
        chosenLike.row.dataset.avisoDone = '1';
        lastClickedContext = { row: chosenLike.row, link: chosenLike.link };
        clickOnce(chosenLike.link);
        sendResponse({
          action: 'STARTED_LIKE',
          watchCount: 0,
          likeCount: likeCount,
          badgeCount: badgeCount,
          title: chosenLike.title,
          balance: balance,
        });
        return true;
      }

      sendResponse({
        action: 'NONE_AVAILABLE',
        watchCount: 0,
        likeCount: likeCount,
        badgeCount: badgeCount,
        balance: balance,
      });
      return true;
    }

    if (msg.type === 'SCAN_OR_START_SURF') {
      const recoveredSurf404 = recoverFromAviso404(true);
      if (recoveredSurf404.redirected) {
        sendResponse({ redirected: true, reason: recoveredSurf404.reason, balance: readBalanceText() });
        return true;
      }

      const orphanOrStuck = checkOrphanOrStuckTask();
      if (orphanOrStuck.handled && orphanOrStuck.result) {
        sendResponse(orphanOrStuck.result);
        return true;
      }
      if (orphanOrStuck.handled && orphanOrStuck.continueTask) {
        const startUrl = window.location.href;
        lastClickedContext = { row: orphanOrStuck.row, link: orphanOrStuck.link };
        verifyClickProgression(startUrl, 800).then(function (ver) {
          sendResponse({
            action: 'STARTED_SURF',
            surfCount: 1,
            tariffSeconds: orphanOrStuck.tariffSeconds,
            title: 'Continued Site',
            verifiedInline: ver.verified,
            clickedStart: ver.clickedStart,
            balance: orphanOrStuck.balance,
          });
        });
        return true;
      }

      const surfRows = scanSurfingRowsBottomUp();
      const surfCount = surfRows.length;
      const balance = readBalanceText();

      if (surfCount === 0) {
        sendResponse({ action: 'NONE_AVAILABLE', surfCount: 0, balance: balance });
        return true;
      }

      const chosen = surfRows[0];
      chosen.row.dataset.avisoDone = '1';
      lastClickedContext = { row: chosen.row, link: chosen.link };
      const startUrl = window.location.href;

      clickOnce(chosen.link);
      verifyClickProgression(startUrl, 800).then(function (ver) {
        sendResponse({
          action: 'STARTED_SURF',
          surfCount: surfCount,
          tariffSeconds: chosen.tariffSeconds,
          title: chosen.title,
          verifiedInline: ver.verified,
          clickedStart: ver.clickedStart,
          balance: balance,
        });
      });
      return true;
    }

    if (msg.type === 'FALLBACK_CLICK_LINK') {
      const res = triggerSingleFallbackClick();
      if (!res.clicked) {
        sendResponse({ clicked: false, verifiedInline: false });
        return true;
      }
      const startUrl = window.location.href;
      verifyClickProgression(startUrl, 800).then(function (ver) {
        sendResponse({ clicked: true, verifiedInline: ver.verified, clickedStart: ver.clickedStart });
      });
      return true;
    }

    if (msg.type === 'TRY_CLICK_CONFIRM_ONCE') {
      if (hasGreenCompletionBanner()) {
        sendResponse({ clicked: true, completed: true, balance: readBalanceText() });
        return true;
      }
      if (msg.likeOnly) {
        const likeBtn = findActiveLikeConfirmButton();
        if (likeBtn) {
          clickConfirmExactlyOnce(likeBtn);
          sendResponse({ clicked: true, balance: readBalanceText() });
          return true;
        }
        sendResponse({ clicked: false, waiting: false, remainingSec: null });
        return true;
      }
      const rem = readRemainingCountdownOnAviso();
      if (rem !== null && rem > 0) {
        sendResponse({ clicked: false, waiting: true, remainingSec: rem });
        return true;
      }
      const btn = findActiveConfirmButton();
      if (btn) {
        clickConfirmExactlyOnce(btn);
        sendResponse({ clicked: true, balance: readBalanceText() });
        return true;
      }
      sendResponse({ clicked: false, waiting: false, remainingSec: null });
      return true;
    }

    if (msg.type === 'CHECK_CONFIRM_COMPLETION') {
      sendResponse({
        completed: hasGreenCompletionBanner(),
        balance: readBalanceText(),
      });
      return true;
    }

    if (msg.type === 'REFUSE_ACTIVE_TASK') {
      const refuseBtn = findRefuseButton();
      if (refuseBtn) {
        refuseBtn.dataset.avisoClicked = '1';
        clickOnce(refuseBtn);
        sendResponse({ refused: true });
        return true;
      }
      sendResponse({ refused: false });
      return true;
    }

    if (msg.type === 'START_TAB_KEEPALIVE') {
      startTabAudioKeepAlive();
      sendResponse({ ok: true });
      return true;
    }

    if (msg.type === 'STOP_TAB_KEEPALIVE') {
      stopTabAudioKeepAlive();
      sendResponse({ ok: true });
      return true;
    }

    return false;
  });
})();

// Pure Vanilla JS Content Script for Aviso.bz (YouTube & Surfing DOM Scanner + Clicker)

(function initAvisoContentScript() {
  if (window.__avisoContentScriptLoaded) return;
  window.__avisoContentScriptLoaded = true;

  let keepAlivePort = null;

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

  function dispatchRealClick(el) {
    if (!el) return false;
    try {
      el.scrollIntoView({ behavior: 'instant', block: 'center', inline: 'center' });
    } catch (_e) {}
    const rect = el.getBoundingClientRect();
    const cx = rect.left + rect.width / 2;
    const cy = rect.top + rect.height / 2;
    ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click'].forEach(function (evName) {
      try {
        const EvCtor = evName.indexOf('pointer') === 0 ? PointerEvent : MouseEvent;
        el.dispatchEvent(
          new EvCtor(evName, {
            bubbles: true,
            cancelable: true,
            view: window,
            clientX: cx,
            clientY: cy,
            button: 0,
          })
        );
      } catch (_e) {
        if (evName === 'click' && typeof el.click === 'function') {
          el.click();
        }
      }
    });
    return true;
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

  function findButtonMatching(regexList, rootEl) {
    const scope = rootEl || document;
    const candidates = scope.querySelectorAll('a, button, input[type="button"], input[type="submit"], span.button, div.button');
    for (let i = 0; i < candidates.length; i += 1) {
      const el = candidates[i];
      if (!isVisible(el)) continue;
      if (el.dataset && el.dataset.avisoClicked === '1') continue;
      const txt = (el.innerText || el.value || el.textContent || '').replace(/\s+/g, ' ').trim();
      if (!txt || txt.length > 80) continue;
      for (let r = 0; r < regexList.length; r += 1) {
        if (regexList[r].test(txt)) {
          return el;
        }
      }
    }
    return null;
  }

  function findActiveConfirmButton() {
    return findButtonMatching([
      /подтвердить\s+просмотр/i,
      /confirm\s+viewing/i,
      /подтвердить\s+выполнение/i,
      /^подтвердить$/i,
      /^проверить$/i,
    ]);
  }

  function readRemainingCountdownOnAviso() {
    const text = (document.body && document.body.innerText) || '';
    const m = text.match(/(?:осталось|remaining)\s*:?\s*(\d+)\s*(?:сек|sec)/i);
    return m ? parseInt(m[1], 10) : null;
  }

  function ensureYouTubeAllTab() {
    const bodyText = ((document.body && document.body.innerText) || '').toLowerCase();
    if (bodyText.indexOf('404') !== -1 && (bodyText.indexOf('страница не найдена') !== -1 || bodyText.indexOf('not found') !== -1)) {
      const ytNav = findButtonMatching([/^youtube$/i]);
      if (ytNav) {
        dispatchRealClick(ytNav);
        return { redirected: true, reason: '404' };
      }
    }

    const url = window.location.href.toLowerCase();
    if (url.indexOf('tab=lik') !== -1 || url.indexOf('tab=sub') !== -1) {
      const allBtn = findButtonMatching([/^все$/i, /^all$/i]);
      if (allBtn) {
        dispatchRealClick(allBtn);
        return { redirected: true, reason: 'switched_to_all_tab' };
      }
      window.location.href = 'https://aviso.bz/tasks-youtube';
      return { redirected: true, reason: 'forced_tasks_youtube_url' };
    }

    const allTabLink = findButtonMatching([/^все$/i, /^all$/i]);
    if (allTabLink && allTabLink.className && allTabLink.className.toLowerCase().indexOf('active') === -1) {
      const parent = allTabLink.parentElement;
      if (parent && parent.className && parent.className.toLowerCase().indexOf('active') === -1) {
        // Click All only if another tab link looks active
        const likActive = document.querySelector('a[href*="tab=lik"].active, a[href*="tab=sub"].active');
        if (likActive) {
          dispatchRealClick(allTabLink);
          return { redirected: true, reason: 'activated_all_tab' };
        }
      }
    }

    return { redirected: false };
  }

  function scanYouTubeRows() {
    const rows = Array.from(document.querySelectorAll('tr, .task-item, div[id^="ads_"], div[class*="work-serf"], div[class*="task"]'));
    const watchRows = [];
    const likeRows = [];
    const seenWatchEls = new Set();
    const seenLikeEls = new Set();

    rows.forEach(function (row) {
      if (!isVisible(row)) return;
      if (row.dataset && row.dataset.avisoDone === '1') return;
      const text = (row.innerText || '').replace(/\s+/g, ' ').trim();
      if (!text || text.length > 600) return;

      const isSub = /подписаться на канал|subscribe to/i.test(text);
      if (isSub) return;

      const isWatch = /просмотр видеоролика|watch the video/i.test(text);
      const isLike = /поставить лайк|like it/i.test(text);

      if (isWatch && !isLike) {
        const link = row.querySelector('a[onclick], a.go-link-youtube, a[href*="youtube"], a[href*="youtu.be"], span.go-link-youtube, a');
        if (link && isVisible(link) && !seenWatchEls.has(link)) {
          const linkText = (link.innerText || '').trim();
          if (!/инструкция|жалоба|скрыть|закрыть|подтвердить/i.test(linkText)) {
            seenWatchEls.add(link);
            watchRows.push({
              row: row,
              link: link,
              tariffSeconds: parseSecondsFromText(text, 15),
              title: linkText.slice(0, 60),
            });
          }
        }
      } else if (isLike && !isWatch) {
        const link = row.querySelector('a[onclick], a.go-link-youtube, a[href*="youtube"], span.go-link-youtube, a');
        if (link && isVisible(link) && !seenLikeEls.has(link)) {
          const linkText = (link.innerText || '').trim();
          if (!/инструкция|жалоба|скрыть|закрыть|подтвердить/i.test(linkText)) {
            seenLikeEls.add(link);
            likeRows.push({
              row: row,
              link: link,
              title: linkText.slice(0, 60),
            });
          }
        }
      }
    });

    return { watchRows: watchRows, likeRows: likeRows };
  }

  function waitForAndClickOptionalStart(regexList, maxMs) {
    return new Promise(function (resolve) {
      const startTime = Date.now();
      const timer = setInterval(function () {
        const btn = findButtonMatching(regexList);
        if (btn) {
          clearInterval(timer);
          btn.dataset.avisoClicked = '1';
          dispatchRealClick(btn);
          resolve(true);
          return;
        }
        if (Date.now() - startTime >= maxMs) {
          clearInterval(timer);
          resolve(false);
        }
      }, 130);
    });
  }

  function scanSurfingRows() {
    const rows = Array.from(document.querySelectorAll('tr, .task-item, div[id^="ads_"], div[class*="work-serf"]'));
    const surfRows = [];
    const seenLinks = new Set();

    rows.forEach(function (row) {
      if (!isVisible(row)) return;
      if (row.dataset && row.dataset.avisoDone === '1') return;

      // Skip Static links section strictly
      const prevSection = row.closest('table, div');
      const fullText = (row.innerText || '').replace(/\s+/g, ' ').trim();
      if (!fullText || fullText.length > 600) return;
      if (/статические ссылки|static links/i.test(fullText)) return;
      if (prevSection && /статические ссылки/i.test((prevSection.innerText || '').slice(0, 120))) {
        return;
      }

      if (/просмотр сайта|view website|серфинг|перейти на сайт/i.test(fullText) || /\d+\s*(?:сек|sec)/i.test(fullText)) {
        // Confirm it is not YouTube or static links
        if (/просмотр видеоролика|поставить лайк|статические ссылки/i.test(fullText)) return;
        const link = row.querySelector('a[onclick], a.go-link-surf, a[href*="surf"], a[href*="http"], a');
        if (link && isVisible(link) && !seenLinks.has(link)) {
          const linkText = (link.innerText || '').trim();
          if (linkText && !/инструкция|жалоба|скрыть|подтвердить/i.test(linkText)) {
            seenLinks.add(link);
            surfRows.push({
              row: row,
              link: link,
              tariffSeconds: parseSecondsFromText(fullText, 15),
              title: linkText.slice(0, 60),
            });
          }
        }
      }
    });

    return surfRows;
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

      // Check orphan Confirm button first!
      const orphanConfirm = findActiveConfirmButton();
      if (orphanConfirm) {
        orphanConfirm.dataset.avisoClicked = '1';
        dispatchRealClick(orphanConfirm);
        sendResponse({
          action: 'CONFIRMED_ORPHAN',
          balance: readBalanceText(),
        });
        return true;
      }

      const scanned = scanYouTubeRows();
      const watchCount = scanned.watchRows.length;
      const likeCount = scanned.likeRows.length;
      const balance = readBalanceText();

      if (msg.scanOnly) {
        sendResponse({
          action: 'SCANNED',
          watchCount: watchCount,
          likeCount: likeCount,
          balance: balance,
        });
        return true;
      }

      // Priority 1: Watch Video whenever watchCount > 0 (unless explicitly told otherwise)
      if (watchCount > 0) {
        const chosen = scanned.watchRows[0];
        chosen.row.dataset.avisoDone = '1';
        dispatchRealClick(chosen.link);
        waitForAndClickOptionalStart([/начать\s+просмотр/i, /start\s+viewing/i, /start\s+watching/i], 2400).then(
          function (clickedStart) {
            sendResponse({
              action: 'STARTED_WATCH',
              watchCount: watchCount,
              likeCount: likeCount,
              tariffSeconds: chosen.tariffSeconds,
              title: chosen.title,
              clickedStart: clickedStart,
              balance: balance,
            });
          }
        );
        return true;
      }

      // Priority 2: Like ONLY when watchCount == 0
      if (msg.allowLike && likeCount > 0) {
        const chosenLike = scanned.likeRows[0];
        chosenLike.row.dataset.avisoDone = '1';
        dispatchRealClick(chosenLike.link);
        waitForAndClickOptionalStart([/начать\s+выполнение/i, /поставить\s+лайк/i, /start/i], 2400).then(
          function (clickedStart) {
            sendResponse({
              action: 'STARTED_LIKE',
              watchCount: watchCount,
              likeCount: likeCount,
              title: chosenLike.title,
              clickedStart: clickedStart,
              balance: balance,
            });
          }
        );
        return true;
      }

      sendResponse({
        action: 'NONE_AVAILABLE',
        watchCount: watchCount,
        likeCount: likeCount,
        balance: balance,
      });
      return true;
    }

    if (msg.type === 'TRY_CLICK_CONFIRM_ONCE') {
      const rem = readRemainingCountdownOnAviso();
      if (rem !== null && rem > 0) {
        sendResponse({ clicked: false, waiting: true, remainingSec: rem });
        return true;
      }
      const btn = findActiveConfirmButton();
      if (btn) {
        btn.dataset.avisoClicked = '1';
        dispatchRealClick(btn);
        sendResponse({ clicked: true, balance: readBalanceText() });
        return true;
      }
      sendResponse({ clicked: false, waiting: false, remainingSec: null });
      return true;
    }

    if (msg.type === 'SCAN_OR_START_SURF') {
      const orphanConfirm = findActiveConfirmButton();
      if (orphanConfirm) {
        orphanConfirm.dataset.avisoClicked = '1';
        dispatchRealClick(orphanConfirm);
        sendResponse({ action: 'CONFIRMED_ORPHAN', balance: readBalanceText() });
        return true;
      }

      const surfRows = scanSurfingRows();
      if (surfRows.length === 0) {
        sendResponse({ action: 'NONE_AVAILABLE', surfCount: 0, balance: readBalanceText() });
        return true;
      }

      const chosen = surfRows[0];
      chosen.row.dataset.avisoDone = '1';
      dispatchRealClick(chosen.link);
      waitForAndClickOptionalStart([/начать\s+просмотр/i, /приступить\s+к\s+просмотру/i, /start\s+viewing/i], 1800).then(
        function () {
          sendResponse({
            action: 'STARTED_SURF',
            surfCount: surfRows.length,
            tariffSeconds: chosen.tariffSeconds,
            title: chosen.title,
            balance: readBalanceText(),
          });
        }
      );
      return true;
    }

    return false;
  });
})();

package com.example.automation

import org.json.JSONArray

object SurfingJsScripts {

  const val TASKS_SURF_URL = "https://aviso.bz/tasks-surf"

  private fun commonHelpersJs(): String =
    """
    function isVisible(el) {
      if (!el) return false;
      var view = (el.ownerDocument && el.ownerDocument.defaultView) ? el.ownerDocument.defaultView : window;
      var style = view.getComputedStyle(el);
      if (style && (style.display === 'none' || style.visibility === 'hidden' || parseFloat(style.opacity || '1') <= 0)) return false;
      var rect = el.getBoundingClientRect();
      return rect.width > 0 && rect.height > 0;
    }
    function isAfterEl(a, b) {
      return !!(a && b && typeof a.compareDocumentPosition === 'function' && (a.compareDocumentPosition(b) & 4) !== 0);
    }
    function findViewingSitesAnchor() {
      var els = document.querySelectorAll('h1, h2, h3, h4, div, span, td, th, p, b, strong');
      for (var i = 0; i < els.length; i++) {
        var el = els[i];
        var rawFast = el.textContent || '';
        if (!rawFast || rawFast.length > 72) continue;
        var raw = rawFast.replace(/\s+/g, ' ').trim().toLowerCase();
        if (!raw || raw.length > 56) continue;
        if (raw.indexOf('просмотр сайтов') < 0 && raw.indexOf('browsing websites') < 0) continue;
        if (el.querySelector('[id^="ads_"], [id^="ads-"], [id^="serf_"], [id^="start-serf"]')) continue;
        if (el.closest && el.closest('[id^="ads_"], [id^="ads-"], [id^="serf_"], [id^="start-serf"], table.work-serf')) continue;
        if (!isVisible(el)) continue;
        var txt = (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
        if (
          txt === 'просмотр сайтов' ||
          txt.indexOf('просмотр сайтов') === 0 ||
          txt === 'browsing websites' ||
          txt.indexOf('browsing websites') === 0
        ) {
          return el;
        }
      }
      return null;
    }
    function findStopSectionAnchor(viewingAnchor) {
      if (!viewingAnchor) return null;
      var stopPrefixes = [
        'статические ссылки',
        'static links',
        'баннеры',
        'banners',
        'контекстная реклама',
        'доска почета',
        'honor board',
        'подписаться на канал',
        'subscribe to channel',
        'поставить лайк',
        'просмотр видео',
        'watch the video'
      ];
      var els = document.querySelectorAll('h1, h2, h3, h4, div, span, td, th, p, b, strong');
      var earliest = null;
      for (var i = 0; i < els.length; i++) {
        var el = els[i];
        var rawFast = el.textContent || '';
        if (!rawFast || rawFast.length > 72) continue;
        var raw = rawFast.replace(/\s+/g, ' ').trim().toLowerCase();
        if (!raw || raw.length > 56) continue;
        var rawHit = false;
        for (var rp = 0; rp < stopPrefixes.length; rp++) {
          if (raw.indexOf(stopPrefixes[rp]) === 0) { rawHit = true; break; }
        }
        if (!rawHit) continue;
        if (!isAfterEl(viewingAnchor, el)) continue;
        if (el.querySelector('[id^="ads_"], [id^="ads-"], [id^="serf_"], [id^="start-serf"]')) continue;
        if (el.closest && el.closest('[id^="ads_"], [id^="ads-"], [id^="serf_"], [id^="start-serf"], table.work-serf, .sidebar, #sidebar, .left, #left, .right, #right, .right-col, .right-td, .board')) continue;
        var parentRow = el.closest ? el.closest('tr, div') : null;
        if (parentRow && parentRow !== el) {
          var pFast = (parentRow.textContent || '').toLowerCase();
          if (pFast.length <= 550 && (pFast.indexOf('просмотр сайта') >= 0 || pFast.indexOf('view website') >= 0 || pFast.indexOf('view site') >= 0 || pFast.indexOf('view the site') >= 0)) continue;
        }
        if (!isVisible(el)) continue;
        var txt = (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
        var matched = false;
        for (var p = 0; p < stopPrefixes.length; p++) {
          if (txt === stopPrefixes[p] || txt.indexOf(stopPrefixes[p]) === 0) {
            matched = true;
            break;
          }
        }
        if (matched && (!earliest || isAfterEl(el, earliest))) {
          earliest = el;
        }
      }
      return earliest;
    }
    function isInsideExcludedContainer(el) {
      if (!el || !el.closest) return false;
      return !!el.closest('.sidebar, #sidebar, .right, #right, .right-col, .right-td, .board, [class*="static"], [id*="static"], [class*="banner"], [id*="banner"], [class*="promo"], [class*="honor"]');
    }
    function isInViewingSitesSection(el, viewingAnchor, stopAnchor) {
      if (!viewingAnchor || !el) return false;
      if (!isAfterEl(viewingAnchor, el)) return false;
      if (stopAnchor && isAfterEl(stopAnchor, el)) return false;
      if (isInsideExcludedContainer(el)) return false;
      return true;
    }
    function collectSurfRows() {
      var viewingAnchor = findViewingSitesAnchor();
      var stopAnchor = viewingAnchor ? findStopSectionAnchor(viewingAnchor) : null;
      var timerRegex = /(?:^|[^\d])(\d+)\s*(?:сек(?![а-яёa-z0-9])|sec(?![а-яёa-z0-9]))/i;
      var rawRows = [];
      var rows = document.querySelectorAll('tr, div');
      for (var r = 0; r < rows.length; r++) {
        var row = rows[r];
        if (!row) continue;
        var rawFast = row.textContent || '';
        if (rawFast.length < 10 || rawFast.length > 650) continue;
        var rawLow = rawFast.toLowerCase();
        if (rawLow.indexOf('просмотр сайта') < 0 && rawLow.indexOf('view website') < 0 && rawLow.indexOf('view site') < 0 && rawLow.indexOf('view the site') < 0) continue;
        if (!timerRegex.test(rawFast)) continue;
        if (row.closest && row.closest('.sidebar, #sidebar, .left, #left, .right, #right, .right-col, .right-td, .board, nav, header, footer, [class*="static"], [id*="static"], [class*="banner"], [id*="banner"], [class*="promo"], [class*="honor"], .msg-box, [id*="message"]')) continue;
        if (viewingAnchor && !isInViewingSitesSection(row, viewingAnchor, stopAnchor)) continue;
        if (!isVisible(row)) continue;
        var rRect = row.getBoundingClientRect();
        if (rRect.width < 150 || rRect.height < 28 || rRect.height > 220) continue;
        if (!row.querySelector('a, span[onclick], div[onclick], span[class], button')) continue;
        var rText = (row.innerText || '').trim();
        if (!rText || rText.length > 420) continue;
        if (!timerRegex.test(rText)) continue;
        var rLower = rText.toLowerCase();
        var rowClass = (row.className || '').toLowerCase();
        if (
          rLower.indexOf('статические ссылки') >= 0 ||
          rLower.indexOf('static links') >= 0 ||
          rLower.indexOf('подписаться на канал') >= 0 ||
          rLower.indexOf('subscribe to') >= 0 ||
          rLower.indexOf('поставить лайк') >= 0 ||
          rLower.indexOf('просмотр видео') >= 0 ||
          rLower.indexOf('watch the video') >= 0
        ) continue;
        if (
          rLower.indexOf('подтвердить просмотр') >= 0 ||
          rLower.indexOf('confirm viewing') >= 0 ||
          rLower.indexOf('просмотрено') >= 0 ||
          rLower.indexOf('задача выполнена') >= 0 ||
          rLower.indexOf('task completed') >= 0 ||
          rLower.indexOf('осталось') >= 0 ||
          rLower.indexOf('left:') >= 0 ||
          rLower.indexOf('отказаться') >= 0 ||
          rLower.indexOf('refuse') >= 0 ||
          rLower.indexOf('подождите') >= 0 ||
          rLower.indexOf('please wait') >= 0 ||
          rLower.indexOf('задание не завершено') >= 0 ||
          rLower.indexOf('проверка') >= 0 ||
          rLower.indexOf('выполняется') >= 0 ||
          rowClass.indexOf('completed') >= 0 ||
          rowClass.indexOf('success') >= 0
        ) continue;
        var hasSurfSub =
          rLower.indexOf('просмотр сайта') >= 0 ||
          rLower.indexOf('view website') >= 0 ||
          rLower.indexOf('view site') >= 0 ||
          rLower.indexOf('view the site') >= 0;
        if (!hasSurfSub) continue;
        rawRows.push(row);
      }
      var candidateRows = [];
      for (var c1 = 0; c1 < rawRows.length; c1++) {
        var rowA = rawRows[c1];
        var dropA = false;
        for (var c2 = 0; c2 < rawRows.length; c2++) {
          if (c1 === c2) continue;
          var rowB = rawRows[c2];
          var aId = rowA.id || '';
          var bId = rowB.id || '';
          if (rowA.contains(rowB)) {
            if (!(rowA.tagName === 'TR' && (aId.indexOf('ads_') === 0 || aId.indexOf('ads-') === 0 || aId.indexOf('serf_') === 0 || aId.indexOf('start-serf') === 0))) {
              dropA = true;
              break;
            }
          } else if (rowB.contains(rowA)) {
            if (rowB.tagName === 'TR' && (bId.indexOf('ads_') === 0 || bId.indexOf('ads-') === 0 || bId.indexOf('serf_') === 0 || bId.indexOf('start-serf') === 0)) {
              dropA = true;
              break;
            }
          }
        }
        if (!dropA) candidateRows.push(rowA);
      }
      return candidateRows;
    }
    function findBestTaskLinkInRow(row) {
      if (!row) return null;
      var candidates = row.querySelectorAll('a, span[onclick], div[onclick], button, span[class], div[class]');
      var subtitleEl = null;
      var allRowEls = row.querySelectorAll('span, div, a, p, small');
      for (var s = 0; s < allRowEls.length; s++) {
        var st = (allRowEls[s].innerText || allRowEls[s].textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
        if (st === 'просмотр сайта' || st === 'view website' || st === 'view site' || st === 'view the site') {
          subtitleEl = allRowEls[s];
          break;
        }
      }
      var subtitleTop = subtitleEl ? subtitleEl.getBoundingClientRect().top : 999999;

      var best = null;
      var bestScore = -1;
      for (var a = 0; a < candidates.length; a++) {
        var cand = candidates[a];
        if (!isVisible(cand)) continue;
        var ct = (cand.innerText || cand.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
        if (!ct || ct.length > 100) continue;
        if (ct.indexOf('жалоба') >= 0 || ct.indexOf('скрыть') >= 0 || ct === 'бан' || ct.indexOf('забан') >= 0 || ct.indexOf('complain') >= 0 || ct.indexOf('report') >= 0 || ct.indexOf('hide') >= 0 || ct.indexOf('инструкция') >= 0 || ct.indexOf('instruction') >= 0) continue;
        if (/^\(?[\d.,]+\s*(?:₽|руб|rub|сек|sec)\)?$/i.test(ct)) continue;
        if (/^\(\d{2}\.\d{2}\.\d{4}\)$/.test(ct)) continue;
        if (/^\(\d+\)$/.test(ct)) continue;
        if (cand.querySelectorAll('a, button').length > 0 && cand.tagName !== 'A') continue;

        var onclickAttr = (cand.getAttribute('onclick') || '').toLowerCase();
        var hrefAttr = (cand.getAttribute('href') || '').toLowerCase();
        var clsAttr = (cand.getAttribute('class') || '').toLowerCase();
        if (hrefAttr.indexOf('/wall') >= 0 || hrefAttr.indexOf('/user') >= 0 || hrefAttr.indexOf('profile') >= 0) continue;

        var isSubtitle = (ct === 'просмотр сайта' || ct === 'view website' || ct === 'view site' || ct === 'view the site');
        if (isSubtitle && cand.tagName !== 'A' && !cand.hasAttribute('onclick')) continue;

        var view = (cand.ownerDocument && cand.ownerDocument.defaultView) ? cand.ownerDocument.defaultView : window;
        var cStyle = view.getComputedStyle(cand);
        var isAboveSubtitle = cand.getBoundingClientRect().top < subtitleTop - 1;

        var score = 1;
        var isStartBtn =
          ct.indexOf('приступить к просмотру') >= 0 ||
          ct.indexOf('начать просмотр') >= 0 ||
          ct.indexOf('start viewing') >= 0 ||
          ct.indexOf('перейти к просмотру') >= 0 ||
          ct.indexOf('открыть сайт') >= 0;
        if (isStartBtn) {
          score = 500;
        } else if (
          cand.tagName === 'A' &&
          !isSubtitle &&
          (hrefAttr.indexOf('http') >= 0 || hrefAttr.indexOf('surf') >= 0 || hrefAttr.indexOf('serf') >= 0 || hrefAttr.indexOf('work-serf') >= 0 || hrefAttr.indexOf('go') >= 0 || onclickAttr.length > 0)
        ) {
          score = 115;
        } else if (
          onclickAttr.indexOf('surf') >= 0 ||
          onclickAttr.indexOf('serf') >= 0 ||
          onclickAttr.indexOf('go-link') >= 0 ||
          onclickAttr.indexOf('funcjs') >= 0 ||
          onclickAttr.indexOf('view') >= 0
        ) {
          score = 100;
        } else if (cand.tagName === 'A' && !isSubtitle && hrefAttr && hrefAttr !== '#') {
          score = 85;
        } else if (cand.tagName === 'A' && !isSubtitle) {
          score = 75;
        } else if (cand.hasAttribute('onclick') && !isSubtitle) {
          score = 70;
        } else if (cand.tagName === 'SPAN' && !isSubtitle && (clsAttr.indexOf('link') >= 0 || clsAttr.indexOf('serf') >= 0 || clsAttr.indexOf('title') >= 0 || clsAttr.indexOf('go') >= 0 || (cStyle && cStyle.cursor === 'pointer'))) {
          score = 60;
        } else if (cand.tagName === 'SPAN' && !isSubtitle && clsAttr.length > 0 && cand.children.length === 0 && ct.length >= 2) {
          score = 40;
        }

        if (!isStartBtn && isAboveSubtitle && score > 1) {
          score += 200;
        }

        if (score > bestScore) {
          bestScore = score;
          best = cand;
        }
      }
      return best;
    }
    function extractRowTitle(row) {
      var best = findBestTaskLinkInRow(row);
      if (best) {
        var t = (best.innerText || best.textContent || '').replace(/\s+/g, ' ').trim();
        if (t) return t.slice(0, 60);
      }
      return (row.innerText || '').replace(/\s+/g, ' ').trim().slice(0, 60);
    }
    function findInnermostInScope(root, needles) {
      if (!root) return null;
      var list = Array.isArray(needles) ? needles : [needles];
      var all = root.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
      var candidates = [];
      for (var i = 0; i < all.length; i++) {
        var el = all[i];
        var rawTxt = (el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
        if (!rawTxt || rawTxt.length > 140) continue;
        var matchedNeedle = null;
        for (var n = 0; n < list.length; n++) {
          if (rawTxt.indexOf(list[n]) >= 0) {
            matchedNeedle = list[n];
            break;
          }
        }
        if (!matchedNeedle) continue;
        if (!isVisible(el)) continue;
        var txt = (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
        if (!txt || txt.length > 120 || txt.indexOf(matchedNeedle) < 0) continue;
        var hasMatchingChild = false;
        var children = el.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
        for (var c = 0; c < children.length; c++) {
          var ch = children[c];
          var chRaw = (ch.textContent || ch.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
          if (chRaw && chRaw.indexOf(matchedNeedle) >= 0 && isVisible(ch) && (ch.innerText || ch.textContent || ch.value || '').toLowerCase().indexOf(matchedNeedle) >= 0) {
            hasMatchingChild = true;
            break;
          }
        }
        if (!hasMatchingChild) {
          var tag = el.tagName;
          var priority = (tag === 'BUTTON' || tag === 'A' || tag === 'INPUT' || el.getAttribute('role') === 'button' || el.hasAttribute('onclick')) ? 10 : 1;
          candidates.push({ el: el, priority: priority, len: txt.length, txt: txt });
        }
      }
      if (candidates.length === 0) return null;
      candidates.sort(function(a, b) {
        if (b.priority !== a.priority) return b.priority - a.priority;
        return a.len - b.len;
      });
      return candidates[0].el;
    }
    function clickElement(el) {
      el.scrollIntoView({ behavior: 'instant', block: 'center' });
      if (typeof el.focus === 'function') el.focus();
      try { el.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, cancelable: true })); } catch (_) {}
      try { el.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true })); } catch (_) {}
      try { el.dispatchEvent(new PointerEvent('pointerup', { bubbles: true, cancelable: true })); } catch (_) {}
      try { el.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, cancelable: true })); } catch (_) {}
      if (typeof el.click === 'function') {
        el.click();
      } else {
        try { el.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true })); } catch (_) {}
      }
    }
    """.trimIndent()

  val INSPECT_TASKS_SURF_PAGE =
    """
    (function() {
      try {
        ${commonHelpersJs()}
        var href = (window.location.href || '').toLowerCase();
        var bodyText = (document.body ? (document.body.innerText || '') : '');
        var bodyLower = bodyText.trim().toLowerCase();

        var balanceRub = -1;
        var balEl = document.querySelector('#new-money-ballans') ||
                    document.querySelector('.new-money-ballans') ||
                    document.querySelector('[id*="ballans"]') ||
                    document.querySelector('[id*="balance"]');
        if (balEl) {
          var bm = (balEl.innerText || balEl.textContent || '').replace(/\s+/g, ' ').match(/(\d+(?:[.,]\d+)?)/);
          if (bm) balanceRub = parseFloat(bm[1].replace(',', '.'));
        }
        if (balanceRub < 0) {
          var idxBal = bodyLower.indexOf('основной счет');
          if (idxBal < 0) idxBal = bodyLower.indexOf('main account');
          if (idxBal >= 0) {
            var slice = bodyText.substring(idxBal, Math.min(bodyText.length, idxBal + 120));
            var bm2 = slice.match(/(\d+(?:[.,]\d+)?)\s*(?:руб|₽|rub)/i) || slice.match(/(\d+(?:[.,]\d+)?)/);
            if (bm2) balanceRub = parseFloat(bm2[1].replace(',', '.'));
          }
        }

        var hasLoginInputs = !!document.querySelector('input[type="password"]') &&
          (href.indexOf('login') >= 0 || href.indexOf('signin') >= 0 || bodyLower.indexOf('вход в аккаунт') >= 0 || bodyLower.indexOf('авторизация') >= 0 || bodyLower.indexOf('sign in') >= 0);
        var isLoginPage = (hasLoginInputs || href.indexOf('/login') >= 0) && bodyLower.indexOf('основной счет') < 0 && bodyLower.indexOf('main account') < 0;

        var is404 = bodyLower.indexOf('страница не найдена') >= 0 ||
                  bodyLower.indexOf('page not found') >= 0 ||
                  (bodyLower.indexOf('404') >= 0 && href.indexOf('tasks-surf') < 0 && bodyLower.indexOf('выполнение серфинга') < 0 && bodyLower.indexOf('просмотр сайтов') < 0 && bodyLower.indexOf('performing surfing') < 0 && bodyLower.indexOf('browsing websites') < 0);

        var viewingAnchor = findViewingSitesAnchor();
        var stopAnchor = findStopSectionAnchor(viewingAnchor);

        var isTasksSurfPage = href.indexOf('tasks-surf') >= 0 ||
                              bodyLower.indexOf('выполнение серфинга') >= 0 ||
                              bodyLower.indexOf('просмотр сайтов') >= 0 ||
                              bodyLower.indexOf('performing surfing') >= 0 ||
                              bodyLower.indexOf('browsing websites') >= 0;

        var orphanBtn = null;
        if (viewingAnchor) {
          var allBtns = document.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
          for (var i = 0; i < allBtns.length; i++) {
            var cand = allBtns[i];
            if (!isInViewingSitesSection(cand, viewingAnchor, stopAnchor)) continue;
            var raw = (cand.textContent || cand.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (!raw || raw.length > 90) continue;
            if (raw.indexOf('подтвердить просмотр') < 0 && raw.indexOf('confirm viewing') < 0) continue;
            if (!isVisible(cand)) continue;
            var t = (cand.innerText || cand.textContent || cand.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (t.length <= 70 && (t.indexOf('подтвердить просмотр') >= 0 || t.indexOf('confirm viewing') >= 0)) {
              orphanBtn = cand;
              break;
            }
          }
        }
        if (!orphanBtn) {
          orphanBtn = findInnermostInScope(document, ['подтвердить просмотр', 'confirm viewing']);
        }
        var hasOrphanConfirm = !!orphanBtn;
        var hasTaskCompleted = bodyLower.indexOf('задача выполнена') >= 0 || bodyLower.indexOf('task completed') >= 0;

        var candidateRows = collectSurfRows();
        var hasViewingSitesSection = !!viewingAnchor || candidateRows.length > 0;
        var rowsMeta = [];
        var maxMeta = Math.min(candidateRows.length, 15);
        var tRegex = /(?:^|[^\d])(\d+)\s*(?:сек(?![а-яёa-z0-9])|sec(?![а-яёa-z0-9]))/i;
        for (var m = 0; m < maxMeta; m++) {
          var rEl = candidateRows[m];
          var rTxt = (rEl.innerText || '');
          var mSec = rTxt.match(tRegex);
          var secVal = (mSec && mSec[1]) ? parseInt(mSec[1], 10) : -1;
          rowsMeta.push({
            rowId: rEl.id || '',
            title: extractRowTitle(rEl),
            timerSec: secVal
          });
        }

        var firstTaskTimerSec = rowsMeta.length > 0 ? rowsMeta[0].timerSec : -1;
        var firstRowId = rowsMeta.length > 0 ? rowsMeta[0].rowId : '';

        return JSON.stringify({
          url: window.location.href || '',
          readyState: document.readyState || 'complete',
          isLoginPage: isLoginPage,
          is404: is404,
          isTasksSurfPage: isTasksSurfPage,
          hasViewingSitesSection: hasViewingSitesSection,
          hasOrphanConfirm: hasOrphanConfirm,
          hasTaskCompleted: hasTaskCompleted,
          tasksCount: candidateRows.length,
          firstTaskTimerSec: firstTaskTimerSec,
          firstRowId: firstRowId,
          rows: rowsMeta,
          balanceRub: balanceRub
        });
      } catch (e) {
        return JSON.stringify({ error: String(e) });
      }
    })();
    """.trimIndent()

  val NAVIGATE_SIDEBAR_TO_TASKS_SURF =
    """
    (function() {
      try {
        function isVis(el) {
          if (!el) return false;
          var st = window.getComputedStyle(el);
          if (st && (st.display === 'none' || st.visibility === 'hidden')) return false;
          var r = el.getBoundingClientRect();
          return r.width > 0 && r.height > 0;
        }
        var earnMenu = null;
        var nodes = document.querySelectorAll('div, span, a, li');
        for (var j = 0; j < nodes.length; j++) {
          var t = (nodes[j].innerText || nodes[j].textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
          if (t === 'заработать' || t === 'earn money') {
            earnMenu = nodes[j];
            break;
          }
        }
        var links = document.querySelectorAll('a');
        for (var i = 0; i < links.length; i++) {
          var a = links[i];
          var href = (a.getAttribute('href') || '').toLowerCase();
          var txt = (a.innerText || a.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
          if ((href.indexOf('tasks-surf') >= 0 || txt === 'серфинг' || txt === 'surfing') && isVis(a)) {
            a.scrollIntoView({ behavior: 'instant', block: 'center' });
            a.click();
            return 'clicked:' + (href || txt);
          }
        }
        if (earnMenu) {
          earnMenu.click();
          return 'expanded_earn';
        }
        return 'not_found';
      } catch (e) {
        return 'error:' + String(e);
      }
    })();
    """.trimIndent()

  fun clickTasksSurfTaskJs(
    targetRowId: String = "",
    skipKeys: List<String> = emptyList(),
  ): String {
    val safeTargetId = targetRowId.replace("'", "").replace("\"", "").trim()
    val skipArrayJson = JSONArray(skipKeys).toString()
    return """
      (function() {
        try {
          ${commonHelpersJs()}
          var targetRowId = '$safeTargetId';
          var skipKeys = $skipArrayJson;
          function isSkippedKey(id, title) {
            for (var s = 0; s < skipKeys.length; s++) {
              var k = skipKeys[s];
              if (!k) continue;
              if ((id && k === id) || (title && k === title)) return true;
            }
            return false;
          }

          var rows = collectSurfRows();
          var orderedRows = [];
          if (targetRowId) {
            for (var i = 0; i < rows.length; i++) {
              if ((rows[i].id || '') === targetRowId) {
                orderedRows.push(rows[i]);
                break;
              }
            }
          }
          for (var r = 0; r < rows.length; r++) {
            var candRow = rows[r];
            var cid = candRow.id || '';
            if (targetRowId && cid === targetRowId) continue;
            var cTitle = extractRowTitle(candRow);
            if (isSkippedKey(cid, cTitle)) continue;
            orderedRows.push(candRow);
          }

          var tRegex = /(?:^|[^\d])(\d+)\s*(?:сек(?![а-яёa-z0-9])|sec(?![а-яёa-z0-9]))/i;
          for (var k = 0; k < orderedRows.length; k++) {
            var row = orderedRows[k];
            var best = findBestTaskLinkInRow(row);
            if (best) {
              var rowText = (row.innerText || '');
              var mSec = rowText.match(tRegex);
              var parsedSec = (mSec && mSec[1]) ? parseInt(mSec[1], 10) : -1;
              var title = (best.innerText || best.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 60);
              clickElement(best);
              return JSON.stringify({
                clicked: true,
                text: title,
                href: best.getAttribute('href') || '',
                rowId: row.id || '',
                timerSec: parsedSec
              });
            }
          }
          return JSON.stringify({ clicked: false });
        } catch (e) {
          return JSON.stringify({ clicked: false, error: String(e) });
        }
      })();
    """.trimIndent()
  }

  val CLICK_FIRST_TASKS_SURF_TASK: String
    get() = clickTasksSurfTaskJs()

  val CHECK_TASKS_SURF_INLINE_START =
    """
    (function() {
      try {
        ${commonHelpersJs()}
        var viewingAnchor = findViewingSitesAnchor();
        var stopAnchor = findStopSectionAnchor(viewingAnchor);
        var needles = ['приступить к просмотру', 'начать просмотр', 'start viewing'];
        var all = document.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
        for (var n = 0; n < needles.length; n++) {
          var needle = needles[n];
          for (var i = 0; i < all.length; i++) {
            var el = all[i];
            var rawFast = (el.textContent || el.value || '');
            if (!rawFast || rawFast.length > 80) continue;
            if (rawFast.toLowerCase().indexOf(needle) < 0) continue;
            if (viewingAnchor && !isInViewingSitesSection(el, viewingAnchor, stopAnchor)) continue;
            if (!isVisible(el)) continue;
            var t = (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (!t || t.length > 50 || t.indexOf(needle) < 0) continue;
            if (el.querySelectorAll('button, a, span').length > 0 && el.tagName !== 'A' && el.tagName !== 'BUTTON') continue;
            clickElement(el);
            return 'clicked:' + t;
          }
        }
        return 'not_found';
      } catch (e) {
        return 'error:' + String(e);
      }
    })();
    """.trimIndent()

  fun clickConfirmInSurfMain(activeRowId: String): String {
    val safeId = activeRowId.replace("'", "").replace("\"", "").trim()
    return """
      (function() {
        try {
          ${commonHelpersJs()}
          function scanAllInteractive(root, needles, restrictToViewing) {
            if (!root) return null;
            var viewingAnchor = restrictToViewing ? findViewingSitesAnchor() : null;
            var stopAnchor = (restrictToViewing && viewingAnchor) ? findStopSectionAnchor(viewingAnchor) : null;
            if (!restrictToViewing || !viewingAnchor) {
              var el = findInnermostInScope(root, needles);
              if (el) return el;
            }
            var all = root.querySelectorAll('button, a, span, div, input[type="button"], input[type="submit"], [role="button"]');
            var best = null;
            var bestScore = -1;
            for (var i = 0; i < all.length; i++) {
              var cand = all[i];
              var rawFast = (cand.textContent || cand.value || '');
              if (!rawFast || rawFast.length > 160) continue;
              var rawLow = rawFast.toLowerCase();
              var rawHit = false;
              for (var rn = 0; rn < needles.length; rn++) {
                if (rawLow.indexOf(needles[rn]) >= 0) { rawHit = true; break; }
              }
              if (!rawHit) continue;
              if (restrictToViewing && viewingAnchor && !isInViewingSitesSection(cand, viewingAnchor, stopAnchor)) continue;
              if (!isVisible(cand)) continue;
              var t = (cand.innerText || cand.textContent || cand.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
              if (!t || t.length > 140) continue;
              var hit = false;
              for (var n = 0; n < needles.length; n++) {
                if (t.indexOf(needles[n]) >= 0) { hit = true; break; }
              }
              if (!hit) continue;
              var hasMatchingChild = false;
              var children = cand.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
              for (var c = 0; c < children.length; c++) {
                var ch = children[c];
                if (!isVisible(ch)) continue;
                var ct = (ch.innerText || ch.textContent || ch.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
                for (var cn = 0; cn < needles.length; cn++) {
                  if (ct && ct.indexOf(needles[cn]) >= 0) { hasMatchingChild = true; break; }
                }
                if (hasMatchingChild) break;
              }
              if (hasMatchingChild) continue;
              var tag = cand.tagName;
              var interactive = (tag === 'BUTTON' || tag === 'A' || tag === 'INPUT' || cand.getAttribute('role') === 'button' || cand.hasAttribute('onclick'));
              var score = (interactive ? 1000 : 100) - t.length;
              if (score > bestScore) {
                bestScore = score;
                best = cand;
              }
            }
            return best;
          }
          var rowId = '$safeId';
          var needles = ['подтвердить просмотр', 'confirm viewing'];
          var target = null;
          if (rowId) {
            var rowEl = document.getElementById(rowId);
            if (rowEl) {
              target = scanAllInteractive(rowEl, needles, false);
            }
          }
          if (!target) {
            target = scanAllInteractive(document, needles, true);
          }
          if (!target) {
            target = scanAllInteractive(document, needles, false);
          }
          if (!target) {
            var frames = document.querySelectorAll('iframe, frame');
            for (var f = 0; f < frames.length; f++) {
              try {
                var fDoc = frames[f].contentDocument || (frames[f].contentWindow && frames[f].contentWindow.document);
                target = scanAllInteractive(fDoc, needles, false);
                if (target) break;
              } catch (_) {}
            }
          }
          if (target) {
            clickElement(target);
            var rect = target.getBoundingClientRect();
            return JSON.stringify({
              clicked: true,
              text: (target.innerText || target.textContent || target.value || '').replace(/\s+/g, ' ').trim(),
              centerX: rect.left + rect.width / 2,
              centerY: rect.top + rect.height / 2,
              vw: window.innerWidth || 0,
              vh: window.innerHeight || 0
            });
          }
          return JSON.stringify({ clicked: false, text: '', centerX: 0, centerY: 0, vw: 0, vh: 0 });
        } catch (e) {
          return JSON.stringify({ clicked: false, text: String(e), centerX: 0, centerY: 0, vw: 0, vh: 0 });
        }
      })();
    """.trimIndent()
  }

  val CHECK_CONFIRM_STILL_VISIBLE =
    """
    (function() {
      try {
        ${commonHelpersJs()}
        var btn = findInnermostInScope(document, ['подтвердить просмотр', 'confirm viewing']);
        if (!btn) {
          return JSON.stringify({ visible: false, centerX: 0, centerY: 0, vw: 0, vh: 0 });
        }
        btn.scrollIntoView({ behavior: 'instant', block: 'center' });
        var rect = btn.getBoundingClientRect();
        return JSON.stringify({
          visible: true,
          centerX: rect.left + rect.width / 2,
          centerY: rect.top + rect.height / 2,
          vw: window.innerWidth || 0,
          vh: window.innerHeight || 0
        });
      } catch (e) {
        return JSON.stringify({ visible: false, centerX: 0, centerY: 0, vw: 0, vh: 0 });
      }
    })();
    """.trimIndent()
}

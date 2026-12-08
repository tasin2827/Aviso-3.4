package com.example.automation

object AvisoJsScripts {

  /**
   * Shared JS helper injected inline to find the innermost visible clickable element whose
   * own text (not merely a large outer container div) matches `needle`.
   */
  private fun findInnermostClickableJs(needle: String): String =
    """
    (function() {
      var needle = '$needle';
      function isVisible(el) {
        if (!el) return false;
        var view = (el.ownerDocument && el.ownerDocument.defaultView) ? el.ownerDocument.defaultView : window;
        var style = view.getComputedStyle(el);
        if (style && (style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0')) return false;
        var rect = el.getBoundingClientRect();
        return rect.width > 0 && rect.height > 0;
      }
      function getRawText(el) {
        return (el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
      }
      function getElText(el) {
        return (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
      }
      function findInDoc(doc) {
        if (!doc) return null;
        var all = doc.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
        var candidates = [];
        for (var i = 0; i < all.length; i++) {
          var el = all[i];
          var rawTxt = getRawText(el);
          if (!rawTxt || rawTxt.length > 140 || rawTxt.indexOf(needle) < 0) continue;
          if (!isVisible(el)) continue;
          var txt = getElText(el);
          if (!txt || txt.length > 120 || txt.indexOf(needle) < 0) continue;
          var hasMatchingChild = false;
          var children = el.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
          for (var c = 0; c < children.length; c++) {
            var ch = children[c];
            var chRaw = getRawText(ch);
            if (chRaw && chRaw.indexOf(needle) >= 0 && isVisible(ch) && getElText(ch).indexOf(needle) >= 0) {
              hasMatchingChild = true;
              break;
            }
          }
          if (!hasMatchingChild) {
            var tag = el.tagName;
            var priority = 1;
            if (tag === 'BUTTON' || tag === 'A' || tag === 'INPUT' || el.getAttribute('role') === 'button' || el.hasAttribute('onclick')) {
              priority = 10;
            }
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
      function findInDocOrFrames(doc, depth) {
        if (!doc || depth > 3) return null;
        var direct = findInDoc(doc);
        if (direct) return { el: direct, inFrame: depth > 0 };
        var frames = doc.querySelectorAll('iframe, frame');
        for (var f = 0; f < frames.length; f++) {
          try {
            var fDoc = frames[f].contentDocument || (frames[f].contentWindow && frames[f].contentWindow.document);
            var nested = findInDocOrFrames(fDoc, depth + 1);
            if (nested) return nested;
          } catch (_) {}
        }
        return null;
      }
      function clickElement(el) {
        if (!el) return false;
        var now = Date.now();
        var lastTs = el.dataset ? parseInt(el.dataset.avisoClickTs || '0', 10) : 0;
        if (lastTs > 0 && (now - lastTs) < 2500) return false;
        if (el.dataset) el.dataset.avisoClickTs = String(now);
        el.scrollIntoView({ behavior: 'instant', block: 'center' });
        if (typeof el.focus === 'function') el.focus();
        try { el.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, cancelable: true })); } catch (_) {}
        try { el.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true })); } catch (_) {}
        try { el.dispatchEvent(new PointerEvent('pointerup', { bubbles: true, cancelable: true })); } catch (_) {}
        try { el.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, cancelable: true })); } catch (_) {}
        if (typeof el.click === 'function') {
          el.click();
        } else {
          try {
            el.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true }));
          } catch (_) {}
        }
        return true;
      }
    """.trimIndent()

  /**
   * Single-pass combined YouTube scanner (<15ms):
   * 1) Checks page state (url, readyState, balance, login, 404, All-tab).
   * 2) Priority 1: Orphan Confirm ("подтвердить просмотр" / "confirm viewing" / "подтвердить лайк" / "confirm like") -> clicks ONCE immediately if autoClick=true.
   * 3) Priority 2: Already-Active Row ("осталось:", "left:", "задание не завершено", "продолжить просмотр", countdown) -> returns active info without re-clicking.
   * 4) Priority 3: Next Task Row -> strictly prioritizes Watch Video ("Просмотр видео") FIRST; Like ("Поставить лайк") ONLY when watchCount==0. If autoClick=true, clicks top-line blue link ONCE.
   */
  fun scanYouTubeCombinedJs(autoClick: Boolean = false): String =
    """
    (function() {
      try {
        var autoClick = $autoClick;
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
                  (bodyLower.indexOf('404') >= 0 && bodyLower.indexOf('просмотр видео') < 0 && bodyLower.indexOf('выполнение youtube') < 0 && bodyLower.indexOf('поставить лайк') < 0);

        var isYoutubeTasksPage = href.indexOf('tasks-youtube') >= 0 ||
                                 href.indexOf('work-youtube') >= 0 ||
                                 bodyLower.indexOf('выполнение youtube') >= 0 ||
                                 bodyLower.indexOf('просмотр видео') >= 0 ||
                                 bodyLower.indexOf('поставить лайк') >= 0 ||
                                 bodyLower.indexOf('watch the video') >= 0;

        var isWrongYoutubeTab = href.indexOf('tab=lik') >= 0 ||
                                href.indexOf('tab=sub') >= 0 ||
                                href.indexOf('tab=dor') >= 0 ||
                                (href.indexOf('tab=') >= 0 && href.indexOf('tab=all') < 0);
        var hasAllTab = false;
        var allTabActive = false;
        var otherTabActive = false;
        if (isYoutubeTasksPage && !is404 && !isLoginPage) {
          var tabLinks = document.querySelectorAll('a, span, button');
          for (var tl = 0; tl < tabLinks.length; tl++) {
            var tel = tabLinks[tl];
            if (tel.querySelector && tel.querySelector('a')) continue;
            var ttRaw = (tel.textContent || '');
            if (!ttRaw || ttRaw.length > 36) continue;
            var ttFast = ttRaw.replace(/\s+/g, ' ').trim().toLowerCase();
            var isAllTxt = ttFast === 'все' || ttFast.indexOf('все ') === 0 || ttFast.indexOf('все(') === 0 || ttFast === 'all' || ttFast.indexOf('all ') === 0 || ttFast.indexOf('all(') === 0;
            var isOtherTxt = ttFast.indexOf('подписки') === 0 || ttFast.indexOf('лайки') === 0 || ttFast.indexOf('дорогие') === 0 || ttFast.indexOf('subscriptions') === 0 || ttFast.indexOf('likes') === 0 || ttFast.indexOf('expensive') === 0;
            if (!isAllTxt && !isOtherTxt) continue;
            var tr = tel.getBoundingClientRect();
            if (tr.width <= 0 || tr.height <= 0 || tr.height > 60) continue;
            var tCls = (tel.className ? String(tel.className) : '').toLowerCase();
            var pCls = (tel.parentElement && tel.parentElement.className ? String(tel.parentElement.className) : '').toLowerCase();
            var tCs = window.getComputedStyle(tel);
            var hasBorderActive = tCs && parseFloat(tCs.borderBottomWidth || '0') >= 1.5 && tCs.borderBottomStyle !== 'none' && tCs.borderBottomColor !== 'rgba(0, 0, 0, 0)' && tCs.borderBottomColor !== 'transparent';
            var isAct = tCls.indexOf('active') >= 0 || pCls.indexOf('active') >= 0 || tCls.indexOf('cur') >= 0 || pCls.indexOf('cur') >= 0 || tCls.indexOf('select') >= 0 || pCls.indexOf('select') >= 0 || tel.getAttribute('aria-selected') === 'true' || hasBorderActive;
            if (isAllTxt) {
              hasAllTab = true;
              if (isAct || tel.tagName === 'SPAN') allTabActive = true;
            } else if (isOtherTxt) {
              if (isAct || tel.tagName === 'SPAN') otherTabActive = true;
            }
          }
          if (!isWrongYoutubeTab && hasAllTab && !allTabActive && otherTabActive) {
            isWrongYoutubeTab = true;
          }
        }

        function isVis(el) {
          if (!el) return false;
          var st = window.getComputedStyle(el);
          if (st && (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity || '1') <= 0)) return false;
          var rect = el.getBoundingClientRect();
          return rect.width > 0 && rect.height > 0;
        }
        function isEnabledVis(el) {
          if (!isVis(el) || el.disabled || el.getAttribute('aria-disabled') === 'true') return false;
          var cls = ((el.className) ? String(el.className) : '').toLowerCase();
          return cls.indexOf('disabled') < 0;
        }
        function isExcludedAction(txt, el) {
          var cls = ((el && el.className) ? String(el.className) : '').toLowerCase();
          if (txt.indexOf('жалоба') >= 0 || txt.indexOf('скрыть') >= 0 || txt.indexOf('бан') >= 0 ||
              txt.indexOf('отмен') >= 0 || txt.indexOf('complain') >= 0 || txt.indexOf('report') >= 0 ||
              txt.indexOf('hide') >= 0 || txt.indexOf('cancel') >= 0 || txt.indexOf('delete') >= 0 ||
              txt.indexOf('инструкция') >= 0 || txt.indexOf('instruction') >= 0) return true;
          return cls.indexOf('cancel') >= 0 || cls.indexOf('report') >= 0 || cls.indexOf('complain') >= 0 || cls.indexOf('del') >= 0;
        }
        function dispatchSingleClick(el, tsKey) {
          if (!el) return false;
          var now = Date.now();
          var lastTs = el.dataset ? parseInt(el.dataset[tsKey] || '0', 10) : 0;
          if (lastTs > 0 && (now - lastTs) < 2500) return false;
          if (el.dataset) el.dataset[tsKey] = String(now);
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
          return true;
        }

        // Priority 1: Orphan Confirm ("Подтвердить просмотр" / "Confirm viewing" / "Подтвердить лайк" / "Confirm like")
        var hasOrphanConfirm = false;
        var orphanConfirmType = '';
        var orphanConfirmClicked = false;
        var confirmTarget = null;
        var confirmText = '';
        var confirmRowId = '';
        var confirmNeedles = ['подтвердить просмотр', 'confirm viewing', 'подтвердить лайк', 'confirm like'];
        var allInteractive = document.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
        for (var cIdx = 0; cIdx < confirmNeedles.length && !confirmTarget; cIdx++) {
          var cNeedle = confirmNeedles[cIdx];
          var bestPrio = -1;
          var bestLen = 9999;
          for (var i = 0; i < allInteractive.length; i++) {
            var el = allInteractive[i];
            var raw = (el.textContent || el.value || '');
            if (!raw || raw.length > 130) continue;
            var rawLow = raw.replace(/\s+/g, ' ').trim().toLowerCase();
            if (rawLow.indexOf(cNeedle) < 0) continue;
            if (!isEnabledVis(el)) continue;
            var t = (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (!t || t.length > 90 || t.indexOf(cNeedle) < 0 || isExcludedAction(t, el)) continue;
            var hasChildMatch = false;
            var chs = el.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
            for (var ch = 0; ch < chs.length; ch++) {
              var ct = (chs[ch].textContent || chs[ch].value || '').toLowerCase();
              if (ct && ct.indexOf(cNeedle) >= 0 && isEnabledVis(chs[ch])) { hasChildMatch = true; break; }
            }
            if (hasChildMatch) continue;
            var tag = el.tagName;
            var prio = (tag === 'BUTTON' || tag === 'A' || tag === 'INPUT' || el.getAttribute('role') === 'button' || el.hasAttribute('onclick')) ? 10 : 1;
            if (prio > bestPrio || (prio === bestPrio && t.length < bestLen)) {
              bestPrio = prio;
              bestLen = t.length;
              confirmTarget = el;
            }
          }
        }
        if (confirmTarget) {
          hasOrphanConfirm = true;
          confirmText = (confirmTarget.innerText || confirmTarget.textContent || confirmTarget.value || '').replace(/\s+/g, ' ').trim();
          orphanConfirmType = (confirmText.toLowerCase().indexOf('лайк') >= 0 || confirmText.toLowerCase().indexOf('like') >= 0) ? 'like' : 'view';
          var cRowParent = confirmTarget.closest ? confirmTarget.closest('tr, [id^="ads_"], [id^="ads-"], div[id*="ads"]') : null;
          confirmRowId = (cRowParent && cRowParent.id) ? cRowParent.id : '';
          if (autoClick && !(confirmTarget.dataset && confirmTarget.dataset.avisoConfirmClicked === '1')) {
            if (confirmTarget.dataset) confirmTarget.dataset.avisoConfirmClicked = '1';
            confirmTarget.scrollIntoView({ behavior: 'instant', block: 'center' });
            if (typeof confirmTarget.focus === 'function') confirmTarget.focus();
            if (typeof confirmTarget.click === 'function') confirmTarget.click();
            else try { confirmTarget.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true })); } catch (_) {}
            orphanConfirmClicked = true;
          }
        }

        // Priority 2: Already-Active Row ("осталось:", "left:", "задание не завершено", "продолжить просмотр", timer)
        var hasActiveTask = false;
        var activeHasContinue = false;
        var activeLeftSec = -1;
        var activeRowId = '';
        var activeText = '';

        function isExcludedRow(row) {
          if (!row) return true;
          if (row.closest && row.closest('.sidebar, #sidebar, .left, #left, .right, #right, .right-col, .right-td, .board, nav, header, footer, .static-links, #static-links, [class*="static-link"], [id*="static-link"], [class*="banner"], [id*="banner"], [class*="honor"], .msg-box, .message-box, #message-box')) return true;
          var st = window.getComputedStyle(row);
          if (st && (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity || '1') <= 0)) return true;
          var rRect = row.getBoundingClientRect();
          if (rRect.width < 100 || rRect.height < 18 || rRect.height > 420) return true;
          if (!row.querySelector('a, [onclick], span, button')) return true;
          return false;
        }
        function parseTaskTimerSec(txt) {
          if (!txt) return -1;
          var clean = String(txt).replace(/[\u200B-\u200F\uFEFF]/g, '').replace(/\u00A0/g, ' ');
          var minMatch = clean.match(/(?:^|[^\d])(\d+)\s*(?:мин(?:ут[аы]?)?|min(?:ute)?s?)(?![а-яёa-z0-9])/i);
          var secMatch = clean.match(/(\d+)\s*(?:сек(?:унд[аы]?)?|sec(?:ond)?s?|с\.)(?![а-яёa-z0-9])/i);
          var total = 0;
          if (minMatch && minMatch[1]) total += parseInt(minMatch[1], 10) * 60;
          if (secMatch && secMatch[1]) total += parseInt(secMatch[1], 10);
          return total > 0 ? total : -1;
        }
        function countTaskSubNodes(root) {
          if (!root || !root.querySelectorAll) return 0;
          var count = 0;
          var nodes = root.querySelectorAll('span, div, p, small');
          for (var i = 0; i < nodes.length; i++) {
            var t = (nodes[i].innerText || nodes[i].textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (t === 'просмотр видеоролика' || t === 'watch the video' || t === 'поставить лайк' || t === 'like it' || t === 'put like') {
              if (isVis(nodes[i])) count++;
            }
          }
          return count;
        }
        function dedupeRows(list) {
          var out = [];
          for (var i = 0; i < list.length; i++) {
            var a = list[i];
            var dropA = false;
            if (countTaskSubNodes(a) > 1) dropA = true;
            for (var j = 0; j < list.length && !dropA; j++) {
              if (i === j) continue;
              var b = list[j];
              if (a.contains(b)) {
                var aSingleTr = a.tagName === 'TR' && countTaskSubNodes(a) <= 1;
                var aHasTimer = parseTaskTimerSec(a.innerText || '') > 0;
                var bHasTimer = parseTaskTimerSec(b.innerText || '') > 0;
                if (aSingleTr || (aHasTimer && !bHasTimer)) {
                  // Keep full task row (TR or container that owns timer) over narrower inner cell DIV
                } else {
                  dropA = true;
                  break;
                }
              } else if (b.contains(a)) {
                var bSingleTr = b.tagName === 'TR' && countTaskSubNodes(b) <= 1;
                var bTimer = parseTaskTimerSec(b.innerText || '') > 0;
                var aTimer = parseTaskTimerSec(a.innerText || '') > 0;
                if (bSingleTr || (bTimer && !aTimer)) {
                  dropA = true;
                  break;
                }
              }
            }
            if (!dropA) out.push(a);
          }
          return out;
        }
        function hasVisibleNodeText(root, needles) {
          var nodes = root.querySelectorAll('button, a, span, div, input[type="button"], input[type="submit"]');
          for (var i = 0; i < nodes.length; i++) {
            var n = nodes[i];
            var raw = (n.textContent || n.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (!raw || raw.length > 90) continue;
            var matched = false;
            for (var k = 0; k < needles.length; k++) {
              if (raw === needles[k] || raw.indexOf(needles[k]) >= 0) { matched = true; break; }
            }
            if (!matched || !isVis(n)) continue;
            var visTxt = (n.innerText || n.textContent || n.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (visTxt && visTxt.length <= 70) {
              for (var k2 = 0; k2 < needles.length; k2++) {
                if (visTxt === needles[k2] || visTxt.indexOf(needles[k2]) >= 0) return true;
              }
            }
          }
          return false;
        }

        var watchHeaderCount = 0;
        var watchHeaderMatch = bodyText.match(/просмотр\s+видео\s*\(?(\d+)\)?|watch\s+(?:the\s+)?video\s*\(?(\d+)\)?/i);
        if (watchHeaderMatch) {
          watchHeaderCount = parseInt(watchHeaderMatch[1] || watchHeaderMatch[2] || '0', 10) || 0;
        }
        var watchSubCount = 0;
        var watchDiag = '';
        var visibleWatchSubEls = [];
        var subScan = document.querySelectorAll('span, div, p, small');
        for (var ws = 0; ws < subScan.length; ws++) {
          var wse = subScan[ws];
          var wsRaw = (wse.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
          if (wsRaw === 'просмотр видеоролика' || wsRaw === 'watch the video') {
            if (isVis(wse)) {
              watchSubCount++;
              visibleWatchSubEls.push(wse);
              if (!watchDiag && watchSubCount === 1) {
                var pTr = wse.closest ? wse.closest('tr, [id^="ads_"], [id^="ads-"]') : null;
                if (pTr) {
                  var pRect = pTr.getBoundingClientRect();
                  watchDiag = pTr.tagName + '#' + (pTr.id || '') + ':len=' + (pTr.innerText || '').length + ':raw=' + (pTr.textContent || '').length + ':w=' + Math.round(pRect.width) + ':h=' + Math.round(pRect.height) + ':sec=' + parseTaskTimerSec(pTr.innerText || '');
                } else {
                  watchDiag = 'no-tr-parent';
                }
              }
            }
          }
        }

        var rawWatchRows = [];
        var rawLikeRows = [];
        var allContainers = document.querySelectorAll('tr, div');
        for (var r = 0; r < allContainers.length; r++) {
          var row = allContainers[r];
          if (row.tagName === 'DIV' && row.querySelectorAll && row.querySelectorAll('tr').length > 0) continue;
          var rawRow = row.textContent || '';
          if (rawRow.length < 8 || rawRow.length > 6000) continue;
          var rawRowLow = rawRow.toLowerCase();

          var mayBeActive =
            /осталось\s*:|осталось\s+\d+\s*(?:сек|мин)/i.test(rawRowLow) ||
            rawRowLow.indexOf('left:') >= 0 ||
            rawRowLow.indexOf('подождите') >= 0 ||
            rawRowLow.indexOf('please wait') >= 0 ||
            rawRowLow.indexOf('задание не завершено') >= 0 ||
            rawRowLow.indexOf('продолжить просмотр') >= 0 ||
            rawRowLow.indexOf('continue watching') >= 0 ||
            rawRowLow.indexOf('приступить к выполнению') >= 0 ||
            rawRowLow.indexOf('начать выполнение') >= 0 ||
            rawRowLow.indexOf('отказаться от выполнения') >= 0 ||
            rawRowLow.indexOf('refuse to perform') >= 0;

          var mayBeTask =
            rawRowLow.indexOf('просмотр видеоролика') >= 0 ||
            rawRowLow.indexOf('watch the video') >= 0 ||
            rawRowLow.indexOf('просмотр видео') >= 0 ||
            rawRowLow.indexOf('watch video') >= 0 ||
            rawRowLow.indexOf('поставить лайк') >= 0 ||
            rawRowLow.indexOf('like it') >= 0 ||
            rawRowLow.indexOf('put like') >= 0;

          if (!mayBeActive && !mayBeTask) continue;
          if (isExcludedRow(row)) continue;
          var rText = (row.innerText || '').trim();
          if (!rText || rText.length > 1400) continue;
          var rLower = rText.toLowerCase();

          var isActiveRow =
            /осталось\s*:|осталось\s+\d+\s*(?:сек|мин)/i.test(rLower) ||
            rLower.indexOf('left:') >= 0 ||
            rLower.indexOf('задание не завершено') >= 0 ||
            rLower.indexOf('продолжить просмотр') >= 0 ||
            rLower.indexOf('continue watching') >= 0 ||
            rLower.indexOf('отказаться от выполнения') >= 0 ||
            rLower.indexOf('refuse to perform') >= 0 ||
            hasVisibleNodeText(row, ['подождите', 'please wait', 'приступить к выполнению', 'начать выполнение']);

          if (!isActiveRow) {
            var rowIdStr = row.id || '';
            if (rowIdStr.indexOf('ads_') === 0 || rowIdStr.indexOf('ads-') === 0) {
              var timerEl = row.querySelector('[id*="timer"], [class*="timer"], [id*="countdown"], [class*="countdown"]');
              if (timerEl && isVis(timerEl)) {
                var tTxt = (timerEl.innerText || timerEl.textContent || '').trim();
                if (/\b\d{1,2}:\d{2}\b/.test(tTxt) || /осталось|left/i.test(tTxt)) {
                  isActiveRow = true;
                }
              }
            }
          }

          if (isActiveRow) {
            if (!hasActiveTask) {
              hasActiveTask = true;
              activeRowId = row.id || '';
              activeText = rText.replace(/\s+/g, ' ').slice(0, 80);
              activeHasContinue = rLower.indexOf('продолжить') >= 0 || rLower.indexOf('continue') >= 0;
              var mMin = rLower.match(/(\d+)\s*(?:мин(?:ут[аы]?)?|min(?:ute)?s?)/i);
              var mSec = rLower.match(/(\d+)\s*(?:сек(?:унд[аы]?)?|sec(?:ond)?s?)/i);
              if (mMin || mSec) {
                activeLeftSec = (mMin ? parseInt(mMin[1], 10) * 60 : 0) + (mSec ? parseInt(mSec[1], 10) : 0);
              } else {
                var mClk = rLower.match(/\b(\d{1,2}):(\d{2})\b/);
                if (mClk) activeLeftSec = parseInt(mClk[1], 10) * 60 + parseInt(mClk[2], 10);
              }
            }
            continue;
          }

          if (hasVisibleNodeText(row, ['подтвердить просмотр', 'confirm viewing', 'подтвердить лайк', 'confirm like', 'задача выполнена', 'task completed'])) {
            continue;
          }

          // Inspect exact subtitle nodes inside row BEFORE text-phrase exclusions (so video titles containing 'Subscribe to...' aren't skipped)
          var hasWatchSubNode = false;
          var hasLikeSubNode = false;
          var taskSubCount = 0;
          var subNodes = row.querySelectorAll('span, div, p, small');
          for (var sn = 0; sn < subNodes.length; sn++) {
            var sTxt = (subNodes[sn].innerText || subNodes[sn].textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (sTxt === 'просмотр видеоролика' || sTxt === 'watch the video' || sTxt === 'просмотр видео' || sTxt === 'watch video') {
              hasWatchSubNode = true;
              if (sTxt === 'просмотр видеоролика' || sTxt === 'watch the video') taskSubCount++;
            } else if (sTxt === 'поставить лайк' || sTxt === 'like it' || sTxt === 'put like') {
              hasLikeSubNode = true;
              taskSubCount++;
            }
          }
          if (row.tagName === 'DIV' && taskSubCount > 1) continue;
          if (!hasWatchSubNode && (
            rLower.indexOf('подписаться на канал') >= 0 ||
            rLower.indexOf('subscribe to') >= 0 ||
            rLower.indexOf('статические ссылки') >= 0 ||
            rLower.indexOf('static links') >= 0
          )) continue;

          var hasWatchPhrase = rLower.indexOf('просмотр видеоролика') >= 0 || rLower.indexOf('watch the video') >= 0 || rLower.indexOf('просмотр видео') >= 0 || rLower.indexOf('watch video') >= 0;
          var hasStrongWatchPhrase = rLower.indexOf('просмотр видеоролика') >= 0 || rLower.indexOf('watch the video') >= 0;
          var parsedRowSec = parseTaskTimerSec(rText);
          if (hasWatchSubNode || (hasStrongWatchPhrase && !hasLikeSubNode) || (hasWatchPhrase && !hasLikeSubNode && parsedRowSec > 0)) {
            rawWatchRows.push(row);
            continue;
          }

          var hasLikePhrase = rLower.indexOf('поставить лайк') >= 0 || rLower.indexOf('like it') >= 0 || rLower.indexOf('put like') >= 0;
          if ((hasLikeSubNode || (!hasWatchPhrase && hasLikePhrase)) && rLower.indexOf('просмотр сайта') < 0) {
            rawLikeRows.push(row);
          }
        }

        // Subtitle-ancestor fallback if Watch subtitles exist on screen but row filters dropped them
        if (rawWatchRows.length === 0 && visibleWatchSubEls.length > 0) {
          for (var vwIdx = 0; vwIdx < visibleWatchSubEls.length; vwIdx++) {
            var subEl = visibleWatchSubEls[vwIdx];
            var cur = subEl.parentElement;
            var matchedRow = null;
            for (var hop = 0; hop < 6 && cur && cur !== document.body; hop++) {
              if (cur.tagName === 'TR' || (cur.id && (cur.id.indexOf('ads_') === 0 || cur.id.indexOf('ads-') === 0))) {
                matchedRow = cur;
                if (cur.querySelector('a, [onclick], span[class], span')) break;
              }
              if (!matchedRow && (cur.tagName === 'DIV' || cur.tagName === 'LI') && cur.querySelector('a, [onclick]')) {
                matchedRow = cur;
              }
              cur = cur.parentElement;
            }
            if (matchedRow && !isExcludedRow(matchedRow) && countTaskSubNodes(matchedRow) <= 1 && rawWatchRows.indexOf(matchedRow) < 0) {
              var mTxt = (matchedRow.innerText || '').toLowerCase();
              if (/осталось\s*:|осталось\s+\d+/i.test(mTxt) || mTxt.indexOf('left:') >= 0 || mTxt.indexOf('подтвердить просмотр') >= 0 || mTxt.indexOf('confirm viewing') >= 0) {
                continue;
              }
              rawWatchRows.push(matchedRow);
            }
          }
        }

        var candidateRows = dedupeRows(rawWatchRows);
        var likeRows = dedupeRows(rawLikeRows);
        var firstTaskTimerSec = candidateRows.length > 0 ? parseTaskTimerSec(candidateRows[0].innerText || '') : -1;

        if (!isWrongYoutubeTab && isYoutubeTasksPage && !is404 && !isLoginPage &&
            hasAllTab && !allTabActive && candidateRows.length === 0 && !hasActiveTask && !hasOrphanConfirm &&
            likeRows.length > 0 && watchHeaderCount <= 0 && watchSubCount === 0) {
          isWrongYoutubeTab = true;
        }

        var clickedType = '';
        var clicked = false;
        var clickedText = '';
        var clickedHref = '';
        var clickedRowId = '';
        var clickedTimerSec = -1;

        if (autoClick && !hasOrphanConfirm && !hasActiveTask && isYoutubeTasksPage && !isLoginPage && !is404 && !isWrongYoutubeTab) {
          // Priority 3A: Watch Video FIRST whenever watchCount > 0
          for (var w = 0; w < candidateRows.length && !clicked; w++) {
            var wRow = candidateRows[w];
            var wTimer = parseTaskTimerSec(wRow.innerText || '');
            var subTop = 999999;
            var wSubs = wRow.querySelectorAll('span, div, p, small');
            for (var s = 0; s < wSubs.length; s++) {
              var sTxt = (wSubs[s].innerText || wSubs[s].textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
              if (sTxt === 'просмотр видеоролика' || sTxt === 'watch the video' || sTxt === 'просмотр видео' || sTxt === 'watch video') {
                var sRect = wSubs[s].getBoundingClientRect();
                if (sRect.width > 0 && sRect.height > 0 && sRect.top < subTop) subTop = sRect.top;
              }
            }
            var wCands = wRow.querySelectorAll('a, span[onclick], div[onclick], button, span[class], div[class], span[id], span');
            var bestW = null;
            var bestWScore = -1;
            for (var a = 0; a < wCands.length; a++) {
              var cand = wCands[a];
              if (!isVis(cand)) continue;
              var cRect = cand.getBoundingClientRect();
              var ct = (cand.innerText || cand.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
              if (!ct || ct.length > 100) continue;
              if (ct === 'просмотр видеоролика' || ct === 'watch the video' || ct === 'просмотр видео' || ct === 'watch video') continue;
              if (ct.indexOf('жалоба') >= 0 || ct.indexOf('скрыть') >= 0 || ct.indexOf('бан') >= 0 || ct.indexOf('complain') >= 0 || ct.indexOf('report') >= 0 || ct.indexOf('инструкция') >= 0 || ct.indexOf('instruction') >= 0) continue;
              if (/^\(?[\d.,]+\s*(?:₽|руб|rub|сек|sec)\)?$/i.test(ct) || /^\(\d+\)\s*[\d.,]+\s*(?:₽|руб|rub)/i.test(ct)) continue;
              if (/^\(\d{2}\.\d{2}\.\d{4}\)$/.test(ct) || /^\(\d+\)$/.test(ct)) continue;
              if (cand.querySelectorAll('a, button').length > 0 && cand.tagName !== 'A') continue;
              var onclickAttr = (cand.getAttribute('onclick') || '').toLowerCase();
              var hrefAttr = (cand.getAttribute('href') || '').toLowerCase();
              var clsAttr = (cand.getAttribute('class') || '').toLowerCase();
              if (hrefAttr.indexOf('/wall') >= 0 || hrefAttr.indexOf('/user') >= 0 || hrefAttr.indexOf('profile') >= 0) continue;
              var style = window.getComputedStyle(cand);
              var isAbove = cRect.top < subTop - 1;
              var score = 1;
              if (ct.indexOf('посмотреть видео') >= 0 || ct.indexOf('watch the video') >= 0 || ct.indexOf('watch video') >= 0) score = 120;
              else if (onclickAttr.indexOf('youtube') >= 0 || onclickAttr.indexOf('go-link') >= 0 || onclickAttr.indexOf('start') >= 0 || onclickAttr.indexOf('view') >= 0 || onclickAttr.indexOf('serf') >= 0 || onclickAttr.indexOf('funcjs') >= 0) score = 100;
              else if (cand.tagName === 'A' && hrefAttr && hrefAttr !== '#' && hrefAttr !== 'javascript:void(0)') score = 90;
              else if (cand.tagName === 'A' || cand.tagName === 'BUTTON' || cand.hasAttribute('onclick')) score = 80;
              else if (cand.tagName === 'SPAN' && (clsAttr.indexOf('link') >= 0 || clsAttr.indexOf('go') >= 0 || clsAttr.indexOf('title') >= 0 || clsAttr.indexOf('work') >= 0 || clsAttr.indexOf('serf') >= 0 || (style && style.cursor === 'pointer'))) score = 70;
              else if (cand.tagName === 'SPAN' && cand.children.length === 0 && ct.length >= 1) score = 50;
              if (isAbove && score > 1) score += 200;
              if (score > bestWScore) { bestWScore = score; bestW = cand; }
            }
            if (bestW && dispatchSingleClick(bestW, 'avisoTaskTs')) {
              clicked = true;
              clickedType = 'watch';
              clickedText = (bestW.innerText || bestW.textContent || '').trim().slice(0, 60);
              clickedHref = bestW.getAttribute('href') || '';
              clickedRowId = wRow.id || '';
              clickedTimerSec = wTimer > 0 ? wTimer : 15;
            }
          }

          // Priority 3B: Like ONLY when watchCount == 0
          if (!clicked && candidateRows.length === 0) {
            for (var l = 0; l < likeRows.length && !clicked; l++) {
              var lRow = likeRows[l];
              var lSubTop = 999999;
              var lSubs = lRow.querySelectorAll('span, div, p, small');
              for (var ls = 0; ls < lSubs.length; ls++) {
                var lsTxt = (lSubs[ls].innerText || lSubs[ls].textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
                if (lsTxt === 'поставить лайк' || lsTxt === 'like it' || lsTxt === 'put like') {
                  var lsRect = lSubs[ls].getBoundingClientRect();
                  if (lsRect.width > 0 && lsRect.height > 0 && (lSubTop === 999999 || lsRect.top > lSubTop)) lSubTop = lsRect.top;
                }
              }
              var lCands = lRow.querySelectorAll('a, span[onclick], div[onclick], button, span[class], div[class]');
              var bestL = null;
              var bestLScore = -1;
              var bestLTop = 999999;
              for (var la = 0; la < lCands.length; la++) {
                var lCand = lCands[la];
                if (!isVis(lCand)) continue;
                var lcRect = lCand.getBoundingClientRect();
                var lct = (lCand.innerText || lCand.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
                if (!lct || lct.length > 90) continue;
                if (lct.indexOf('жалоба') >= 0 || lct.indexOf('скрыть') >= 0 || lct.indexOf('бан') >= 0 || lct.indexOf('complain') >= 0 || lct.indexOf('report') >= 0 || lct.indexOf('инструкция') >= 0) continue;
                if (/^\(?[\d.,]+\s*(?:₽|руб|rub|сек|sec)?\)?$/.test(lct) || /^\(\d{2}\.\d{2}\.\d{4}\)$/.test(lct) || /^\(\d+\)$/.test(lct)) continue;
                if (lCand.querySelectorAll('a, button').length > 0 && lCand.tagName !== 'A') continue;
                var lOnclick = (lCand.getAttribute('onclick') || '').toLowerCase();
                var lHref = (lCand.getAttribute('href') || '').toLowerCase();
                var lCls = (lCand.getAttribute('class') || '').toLowerCase();
                if (lHref.indexOf('/wall') >= 0 || lHref.indexOf('/user') >= 0 || lHref.indexOf('profile') >= 0) continue;
                var lStyle = window.getComputedStyle(lCand);
                var lAbove = lcRect.top < lSubTop - 2;
                var lScore = 1;
                if (lOnclick.indexOf('youtube') >= 0 || lOnclick.indexOf('like') >= 0 || lOnclick.indexOf('go-link') >= 0 || lOnclick.indexOf('start') >= 0 || lOnclick.indexOf('funcjs') >= 0) lScore = 105;
                else if (lCand.tagName === 'A' && lHref && lHref !== 'javascript:void(0)' && (lHref.indexOf('youtube') >= 0 || lHref.indexOf('go') >= 0 || lHref !== '#')) lScore = 95;
                else if (lCand.tagName === 'A' || lCand.tagName === 'BUTTON' || lCand.hasAttribute('onclick')) lScore = 85;
                else if (lCand.tagName === 'SPAN' && (lCls.indexOf('link') >= 0 || lCls.indexOf('go') >= 0 || lCls.indexOf('title') >= 0 || lCls.indexOf('work') >= 0 || (lStyle && lStyle.cursor === 'pointer'))) lScore = 75;
                else if (lCand.tagName === 'SPAN' && lCls.length > 0 && lCand.children.length === 0 && lct.length >= 2) lScore = 55;
                if (lAbove && lScore > 1) lScore += 200;
                if (lScore > bestLScore || (lScore === bestLScore && lcRect.top < bestLTop)) {
                  bestLScore = lScore; bestLTop = lcRect.top; bestL = lCand;
                }
              }
              if (bestL && dispatchSingleClick(bestL, 'avisoLikeTaskClicked')) {
                clicked = true;
                clickedType = 'like';
                clickedText = (bestL.innerText || bestL.textContent || '').trim().slice(0, 60);
                clickedHref = bestL.getAttribute('href') || '';
                clickedRowId = lRow.id || '';
              }
            }
          }
        }

        return JSON.stringify({
          url: window.location.href || '',
          readyState: document.readyState || 'complete',
          isLoginPage: isLoginPage,
          is404: is404,
          isWrongYoutubeTab: isWrongYoutubeTab,
          isYoutubeTasksPage: isYoutubeTasksPage,
          hasOrphanConfirm: hasOrphanConfirm,
          orphanConfirmType: orphanConfirmType,
          orphanConfirmClicked: orphanConfirmClicked,
          confirmText: confirmText,
          confirmRowId: confirmRowId,
          hasActiveTask: hasActiveTask,
          activeHasContinue: activeHasContinue,
          activeLeftSec: activeLeftSec,
          activeRowId: activeRowId,
          activeText: activeText,
          tasksCount: candidateRows.length,
          likeTasksCount: likeRows.length,
          watchHeaderCount: watchHeaderCount,
          watchSubCount: watchSubCount,
          watchDiag: watchDiag,
          firstTaskTimerSec: firstTaskTimerSec,
          balanceRub: balanceRub,
          clicked: clicked,
          clickedType: clickedType,
          clickedText: clickedText,
          clickedHref: clickedHref,
          clickedRowId: clickedRowId,
          clickedTimerSec: clickedTimerSec
        });
      } catch (e) {
        return JSON.stringify({ error: String(e) });
      }
    })();
    """.trimIndent()

  /**
   * Inspects Tab 1 (aviso.bz/tasks-youtube) DOM and returns JSON in a single pass.
   */
  val INSPECT_MAIN_PAGE: String
    get() = scanYouTubeCombinedJs(autoClick = false)

  /**
   * Combined single-pass YouTube inspect + priority action (Orphan Confirm -> Active Task -> Watch Video -> Like).
   */
  val SCAN_AND_ACT_YOUTUBE: String
    get() = scanYouTubeCombinedJs(autoClick = true)

  /**
   * Ensures the "Все" / "All" tab is active on tasks-youtube (never ?tab=lik / ?tab=sub).
   */
  val ENSURE_YOUTUBE_ALL_TAB =
    """
    (function() {
      try {
        var links = document.querySelectorAll('a, button, span[onclick], div[onclick]');
        for (var i = 0; i < links.length; i++) {
          var a = links[i];
          var txt = (a.innerText || a.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
          var href = (a.getAttribute('href') || '').toLowerCase();
          var isAll = txt === 'все' || txt.indexOf('все ') === 0 || txt.indexOf('все(') === 0 || txt === 'all' || txt.indexOf('all ') === 0 || txt.indexOf('all(') === 0;
          if (isAll && href.indexOf('tab=lik') < 0 && href.indexOf('tab=sub') < 0 && href.indexOf('tab=dor') < 0) {
            a.scrollIntoView({ behavior: 'instant', block: 'center' });
            a.click();
            return 'clicked:' + txt;
          }
        }
        window.location.href = 'https://aviso.bz/tasks-youtube';
        return 'redirected';
      } catch (e) {
        return 'error:' + String(e);
      }
    })();
    """.trimIndent()

  /**
   * Clicks "YouTube" under "Заработать" in left sidebar on aviso.bz.
   */
  val NAVIGATE_SIDEBAR_TO_YOUTUBE =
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
        var menuNodes = document.querySelectorAll('div, span, a, li');
        for (var m = 0; m < menuNodes.length; m++) {
          var mt = (menuNodes[m].innerText || menuNodes[m].textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
          if (mt === 'заработать' || mt === 'earn money') {
            earnMenu = menuNodes[m];
            break;
          }
        }
        var links = document.querySelectorAll('a');
        for (var i = 0; i < links.length; i++) {
          var a = links[i];
          var href = (a.getAttribute('href') || '').toLowerCase();
          var txt = (a.innerText || a.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
          var isYtHref = href.indexOf('tasks-youtube') >= 0 || href.indexOf('work-youtube') >= 0;
          var isYtText = txt === 'youtube';
          if ((isYtHref || isYtText) && isVis(a)) {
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

  /**
   * Clicks the innermost visible "Подтвердить просмотр" / "Confirm viewing" button/link on Tab 1
   * (checking the active grayed row first if activeRowId is known).
   */
  fun clickConfirmViewJs(activeRowId: String = ""): String {
    val safeId = activeRowId.replace("'", "").replace("\"", "").trim()
    return """
    (function() {
      try {
        var needles = ['подтвердить просмотр', 'confirm viewing'];
        function findConfirmInRoot(root) {
          if (!root) return null;
          var all = root.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
          for (var n = 0; n < needles.length; n++) {
            var needle = needles[n];
            var best = null;
            var bestPriority = -1;
            var bestLen = 9999;
            for (var i = 0; i < all.length; i++) {
              var el = all[i];
              var rawTxt = (el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
              if (!rawTxt || rawTxt.length > 140 || rawTxt.indexOf(needle) < 0) continue;
              var style = window.getComputedStyle(el);
              if (style && (style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0')) continue;
              var rect = el.getBoundingClientRect();
              if (rect.width <= 0 || rect.height <= 0) continue;
              var txt = (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
              if (!txt || txt.length > 120 || txt.indexOf(needle) < 0) continue;
              var hasMatchingChild = false;
              var children = el.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
              for (var c = 0; c < children.length; c++) {
                var ch = children[c];
                var chRaw = (ch.textContent || ch.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
                if (!chRaw || chRaw.indexOf(needle) < 0) continue;
                var chStyle = window.getComputedStyle(ch);
                if (chStyle && (chStyle.display === 'none' || chStyle.visibility === 'hidden' || chStyle.opacity === '0')) continue;
                var chRect = ch.getBoundingClientRect();
                if (chRect.width > 0 && chRect.height > 0) {
                  hasMatchingChild = true;
                  break;
                }
              }
              if (!hasMatchingChild) {
                var tag = el.tagName;
                var prio = (tag === 'BUTTON' || tag === 'A' || tag === 'INPUT' || el.getAttribute('role') === 'button' || el.hasAttribute('onclick')) ? 10 : 1;
                if (prio > bestPriority || (prio === bestPriority && txt.length < bestLen)) {
                  bestPriority = prio;
                  bestLen = txt.length;
                  best = el;
                }
              }
            }
            if (best) return best;
          }
          return null;
        }
        var rowId = '$safeId';
        var target = null;
        if (rowId) {
          var rowEl = document.getElementById(rowId);
          if (rowEl) target = findConfirmInRoot(rowEl);
        }
        if (!target) target = findConfirmInRoot(document);
          if (target) {
            if (target.dataset && target.dataset.avisoConfirmClicked === '1') {
              return JSON.stringify({ clicked: false, text: '', centerX: 0, centerY: 0, vw: 0, vh: 0 });
            }
            if (target.dataset) target.dataset.avisoConfirmClicked = '1';
            target.scrollIntoView({ behavior: 'instant', block: 'center' });
            if (typeof target.focus === 'function') target.focus();
            if (typeof target.click === 'function') {
              target.click();
            } else {
              try { target.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true })); } catch (_) {}
            }
            var rect = target.getBoundingClientRect();
            return JSON.stringify({
              clicked: true,
              text: (target.innerText || target.textContent || target.value || '').replace(/\s+/g, ' ').trim(),
              tag: target.tagName,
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

  val CLICK_CONFIRM_VIEW: String
    get() = clickConfirmViewJs("")

  /**
   * Locates enabled "Подтвердить просмотр" / "Confirm viewing" without clicking so Kotlin can
   * dispatch a single real MotionEvent tap (or single locked el.click() if offscreen).
   */
  fun locateConfirmViewJs(activeRowId: String = ""): String {
    val safeId = activeRowId.replace("'", "").replace("\"", "").trim()
    return """
    (function() {
      try {
        window.__avisoPendingYtConfirm = null;
        var needles = ['подтвердить просмотр', 'confirm viewing', 'подтвердить лайк', 'confirm like', 'продолжить просмотр', 'continue watching'];
        function isExcludedAction(txt, el) {
          var cls = ((el && el.className) ? String(el.className) : '').toLowerCase();
          if (txt.indexOf('жалоба') >= 0 || txt.indexOf('скрыть') >= 0 || txt.indexOf('бан') >= 0 ||
              txt.indexOf('отмен') >= 0 || txt.indexOf('complain') >= 0 || txt.indexOf('report') >= 0 ||
              txt.indexOf('hide') >= 0 || txt.indexOf('cancel') >= 0 || txt.indexOf('delete') >= 0 ||
              txt.indexOf('инструкция') >= 0 || txt.indexOf('instruction') >= 0) return true;
          if (cls.indexOf('cancel') >= 0 || cls.indexOf('report') >= 0 || cls.indexOf('complain') >= 0 || cls.indexOf('del') >= 0) return true;
          return false;
        }
        function isEnabledVis(el) {
          if (!el || el.disabled) return false;
          if (el.getAttribute('aria-disabled') === 'true') return false;
          var cls = ((el.className) ? String(el.className) : '').toLowerCase();
          if (cls.indexOf('disabled') >= 0) return false;
          var view = (el.ownerDocument && el.ownerDocument.defaultView) ? el.ownerDocument.defaultView : window;
          var style = view.getComputedStyle(el);
          if (style && (style.display === 'none' || style.visibility === 'hidden' || parseFloat(style.opacity || '1') <= 0)) return false;
          var rect = el.getBoundingClientRect();
          return rect.width > 5 && rect.height > 5;
        }
        function findConfirmInRoot(root) {
          if (!root) return null;
          var all = root.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
          for (var n = 0; n < needles.length; n++) {
            var needle = needles[n];
            var best = null;
            var bestPriority = -1;
            var bestLen = 9999;
            for (var i = 0; i < all.length; i++) {
              var el = all[i];
              var rawTxt = (el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
              if (!rawTxt || rawTxt.length > 140 || rawTxt.indexOf(needle) < 0) continue;
              if (!isEnabledVis(el)) continue;
              var txt = (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
              if (!txt || txt.length > 120 || txt.indexOf(needle) < 0 || isExcludedAction(txt, el)) continue;
              var hasMatchingChild = false;
              var children = el.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
              for (var c = 0; c < children.length; c++) {
                var ch = children[c];
                var chRaw = (ch.textContent || ch.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
                if (!chRaw || chRaw.indexOf(needle) < 0) continue;
                if (isEnabledVis(ch)) { hasMatchingChild = true; break; }
              }
              if (!hasMatchingChild) {
                var tag = el.tagName;
                var prio = (tag === 'BUTTON' || tag === 'A' || tag === 'INPUT' || el.getAttribute('role') === 'button' || el.hasAttribute('onclick')) ? 10 : 1;
                if (prio > bestPriority || (prio === bestPriority && txt.length < bestLen)) {
                  bestPriority = prio;
                  bestLen = txt.length;
                  best = el;
                }
              }
            }
            if (best) return best;
          }
          return null;
        }
        var rowId = '$safeId';
        var target = null;
        var rowEl = rowId ? document.getElementById(rowId) : null;
        if (rowEl) {
          target = findConfirmInRoot(rowEl);
        }
        if (!target) {
          target = findConfirmInRoot(document);
        }
        if (target) {
          target.scrollIntoView({ behavior: 'instant', block: 'center' });
          window.__avisoPendingYtConfirm = target;
          var rect = target.getBoundingClientRect();
          var txtEval = (target.innerText || target.textContent || target.value || '').replace(/\s+/g, ' ').trim();
          var isCont = txtEval.toLowerCase().indexOf('продолжить') >= 0 || txtEval.toLowerCase().indexOf('continue') >= 0;
          return JSON.stringify({
            found: true,
            enabled: true,
            text: txtEval,
            isContinue: isCont,
            centerX: rect.left + rect.width / 2,
            centerY: rect.top + rect.height / 2,
            vw: window.innerWidth || 0,
            vh: window.innerHeight || 0
          });
        }
        return JSON.stringify({ found: false, enabled: false, text: '', isContinue: false, centerX: 0, centerY: 0, vw: 0, vh: 0 });
      } catch (e) {
        return JSON.stringify({ found: false, enabled: false, text: String(e), centerX: 0, centerY: 0, vw: 0, vh: 0 });
      }
    })();
    """.trimIndent()
  }

  val CLICK_LOCKED_YT_CONFIRM_ONCE =
    """
    (function() {
      try {
        var target = window.__avisoPendingYtConfirm;
        window.__avisoPendingYtConfirm = null;
        if (!target || (target.dataset && target.dataset.avisoConfirmClicked === '1')) {
          return 'not_found';
        }
        if (target.dataset) target.dataset.avisoConfirmClicked = '1';
        target.scrollIntoView({ behavior: 'instant', block: 'center' });
        if (typeof target.focus === 'function') target.focus();
        try { target.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, cancelable: true })); } catch (_) {}
        try { target.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true })); } catch (_) {}
        try { target.dispatchEvent(new PointerEvent('pointerup', { bubbles: true, cancelable: true })); } catch (_) {}
        try { target.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, cancelable: true })); } catch (_) {}
        if (typeof target.click === 'function') {
          target.click();
        } else {
          target.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true }));
        }
        return 'clicked:' + (target.innerText || target.textContent || target.value || '').replace(/\s+/g, ' ').trim();
      } catch (e) {
        return 'error:' + String(e);
      }
    })();
    """.trimIndent()

  val MARK_LOCKED_YT_CONFIRM_CLICKED =
    """
    (function() {
      try {
        var target = window.__avisoPendingYtConfirm;
        window.__avisoPendingYtConfirm = null;
        if (target && target.dataset) target.dataset.avisoConfirmClicked = '1';
        return 'marked';
      } catch (e) {
        return 'error';
      }
    })();
    """.trimIndent()

  /**
   * Scans aviso.bz/tasks-youtube for an active row in progress, counting down ("Осталось: X сек"),
   * continue watching, or ready to confirm.
   */
  val CHECK_YOUTUBE_ACTIVE_TASK_IN_PROGRESS =
    """
    (function() {
      try {
        function isVis(el) {
          if (!el) return false;
          var style = window.getComputedStyle(el);
          if (style && (style.display === 'none' || style.visibility === 'hidden' || parseFloat(style.opacity || '1') <= 0)) return false;
          var rect = el.getBoundingClientRect();
          return rect.width > 0 && rect.height > 0;
        }
        var confirmNeedles = ['подтвердить просмотр', 'confirm viewing', 'подтвердить лайк', 'confirm like'];
        var continueNeedles = ['продолжить просмотр', 'continue watching'];
        
        var all = document.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
        for (var i = 0; i < all.length; i++) {
          var el = all[i];
          var rawEl = (el.textContent || el.value || '');
          if (!rawEl || rawEl.length > 120) continue;
          var rawElLow = rawEl.toLowerCase();
          if (rawElLow.indexOf('подтвердить') < 0 && rawElLow.indexOf('confirm') < 0 && rawElLow.indexOf('продолжить') < 0 && rawElLow.indexOf('continue') < 0) continue;
          if (!isVis(el)) continue;
          var t = (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
          if (!t || t.length > 90) continue;
          for (var c = 0; c < confirmNeedles.length; c++) {
            if (t.indexOf(confirmNeedles[c]) >= 0) {
              var row = el.closest ? el.closest('tr, [id^="ads_"], [id^="ads-"], div[id*="ads"]') : null;
              return JSON.stringify({
                inProgress: true,
                hasConfirm: true,
                isCountdown: false,
                hasContinue: false,
                activeRowId: (row && row.id) ? row.id : '',
                activeText: t.slice(0, 80)
              });
            }
          }
          for (var cn = 0; cn < continueNeedles.length; cn++) {
            if (t.indexOf(continueNeedles[cn]) >= 0) {
              var row = el.closest ? el.closest('tr, [id^="ads_"], [id^="ads-"], div[id*="ads"]') : null;
              return JSON.stringify({
                inProgress: true,
                hasConfirm: false,
                isCountdown: true,
                hasContinue: true,
                activeRowId: (row && row.id) ? row.id : '',
                activeText: t.slice(0, 80)
              });
            }
          }
        }

        var containers = document.querySelectorAll('tr, div');
        for (var r = 0; r < containers.length; r++) {
          var cRow = containers[r];
          var rawCRow = cRow.textContent || '';
          if (rawCRow.length < 4 || rawCRow.length > 650) continue;
          var rawCRowLow = rawCRow.toLowerCase();
          if (
            rawCRowLow.indexOf('осталось') < 0 &&
            rawCRowLow.indexOf('left:') < 0 &&
            rawCRowLow.indexOf('подождите') < 0 &&
            rawCRowLow.indexOf('please wait') < 0 &&
            rawCRowLow.indexOf('задание не завершено') < 0 &&
            rawCRowLow.indexOf('проверка') < 0 &&
            rawCRowLow.indexOf('выполняется') < 0 &&
            rawCRowLow.indexOf('приступить к выполнению') < 0 &&
            rawCRowLow.indexOf('начать выполнение') < 0 &&
            rawCRowLow.indexOf('отказаться') < 0 &&
            rawCRowLow.indexOf('refuse') < 0 &&
            !/\d{1,2}:\d{2}/.test(rawCRowLow)
          ) continue;
          if (!isVis(cRow)) continue;
          var rText = (cRow.innerText || '').replace(/\s+/g, ' ').trim().toLowerCase();
          if (!rText || rText.length > 400) continue;
          var hasTimerLeft = rText.indexOf('осталось') >= 0 ||
                             rText.indexOf('left:') >= 0 ||
                             rText.indexOf('подождите') >= 0 ||
                             rText.indexOf('please wait') >= 0 ||
                             rText.indexOf('задание не завершено') >= 0 ||
                             rText.indexOf('проверка') >= 0 ||
                             rText.indexOf('выполняется') >= 0 ||
                             rText.indexOf('приступить к выполнению') >= 0 ||
                             rText.indexOf('начать выполнение') >= 0;
          var hasRefuse = rText.indexOf('отказаться') >= 0 || rText.indexOf('refuse') >= 0;
          var hasCountdownClock = /\b\d{1,2}:\d{2}\b/.test(rText);
          if (hasTimerLeft || (hasRefuse && (rText.indexOf('просмотр') >= 0 || rText.indexOf('видео') >= 0 || rText.indexOf('лайк') >= 0 || rText.indexOf('like') >= 0 || hasCountdownClock))) {
            var mMin = rText.match(/(\d+)\s*(?:мин(?:ут[аы]?)?|min(?:ute)?s?)/i);
            var mSec = rText.match(/(\d+)\s*(?:сек(?:унд[аы]?)?|sec(?:ond)?s?)/i);
            var leftSec = (mMin || mSec) ? ((mMin ? parseInt(mMin[1], 10) * 60 : 0) + (mSec ? parseInt(mSec[1], 10) : 0)) : -1;
            return JSON.stringify({
              inProgress: true,
              hasConfirm: false,
              isCountdown: true,
              hasContinue: rText.indexOf('продолжить') >= 0,
              leftSec: leftSec,
              activeRowId: cRow.id || '',
              activeText: rText.slice(0, 80)
            });
          }
        }
        var adsRows = document.querySelectorAll('tr[id^="ads_"], tr[id^="ads-"], div[id^="ads_"], div[id^="ads-"]');
        for (var a = 0; a < adsRows.length; a++) {
          var aRow = adsRows[a];
          if (!isVis(aRow)) continue;
          var timerEl = aRow.querySelector('[id*="timer"], [class*="timer"], [id*="countdown"], [class*="countdown"]');
          if (timerEl && isVis(timerEl)) {
            var tTxt = (timerEl.innerText || timerEl.textContent || '').replace(/\s+/g, ' ').trim();
            if (/\b\d{1,2}:\d{2}\b/.test(tTxt) || /\d+\s*(?:сек|sec)/i.test(tTxt)) {
              var mClock = tTxt.match(/(\d{1,2}):(\d{2})/);
              var clockSec = mClock ? (parseInt(mClock[1], 10) * 60 + parseInt(mClock[2], 10)) : -1;
              return JSON.stringify({
                inProgress: true,
                hasConfirm: false,
                isCountdown: true,
                hasContinue: false,
                leftSec: clockSec,
                activeRowId: aRow.id || '',
                activeText: tTxt.slice(0, 80)
              });
            }
          }
        }
        return JSON.stringify({ inProgress: false, hasConfirm: false, isCountdown: false, hasContinue: false, activeRowId: '', activeText: '' });
      } catch (e) {
        return JSON.stringify({ error: String(e), inProgress: false });
      }
    })();
    """.trimIndent()

  /**
   * Checks YouTube player status on Tab 2: viewer URL, video element presence, paused status, currentTime,
   * and whether the video is dead/unavailable/bot-blocked.
   */
  val CHECK_YOUTUBE_PLAYBACK_STATUS =
    """
    (function() {
      try {
        var href = window.location.href || '';
        var bodyTxt = (document.body ? (document.body.innerText || '') : '').replace(/\s+/g, ' ').trim().toLowerCase();
        
        var isDead = bodyTxt.indexOf('video unavailable') >= 0 ||
                     bodyTxt.indexOf('видео недоступно') >= 0 ||
                     bodyTxt.indexOf('private video') >= 0 ||
                     bodyTxt.indexOf('это личное видео') >= 0 ||
                     bodyTxt.indexOf('sign in to confirm you’re not a bot') >= 0 ||
                     bodyTxt.indexOf('sign in to confirm you\'re not a bot') >= 0 ||
                     bodyTxt.indexOf('подтвердите, что вы не робот') >= 0 ||
                     bodyTxt.indexOf('the video has been removed') >= 0 ||
                     bodyTxt.indexOf('видео удалено') >= 0;

        var v = document.querySelector('video');
        var hasVideo = !!v;
        var isPaused = true;
        var currentTime = 0;
        if (v) {
          v.muted = true;
          isPaused = v.paused;
          currentTime = v.currentTime || 0;
          if (isPaused) {
            try {
              var p = v.play();
              if (p && p.catch) p.catch(function(){});
            } catch (_) {}
          }
        }
        
        var playBtn = document.querySelector('.ytp-large-play-button, button[aria-label="Play"], button[aria-label="Смотреть"]');
        if (playBtn && isPaused) {
          try { playBtn.click(); } catch (_) {}
        }

        return JSON.stringify({
          url: href.slice(0, 100),
          isDead: isDead,
          hasVideo: hasVideo,
          isPaused: v ? v.paused : true,
          currentTime: currentTime,
          bodySnippet: bodyTxt.slice(0, 150)
        });
      } catch (e) {
        return JSON.stringify({ error: String(e), isDead: false, hasVideo: false, isPaused: true, currentTime: 0 });
      }
    })();
    """.trimIndent()

  /**
   * Clicks "Отказаться от выполнения" / "Refuse to perform" on the active task row.
   */
  fun clickRefuseTaskJs(activeRowId: String = ""): String {
    val safeId = activeRowId.replace("'", "").replace("\"", "").trim()
    return """
    (function() {
      try {
        var needles = ['отказаться от выполнения', 'отказаться', 'refuse to perform', 'refuse'];
        function findRefuseInRoot(root) {
          if (!root) return null;
          var els = root.querySelectorAll('a, button, span, div');
          for (var i = 0; i < els.length; i++) {
            var el = els[i];
            var t = (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (!t || t.length > 50) continue;
            for (var n = 0; n < needles.length; n++) {
              if (t === needles[n] || (t.indexOf(needles[n]) >= 0 && el.children.length === 0)) {
                return el;
              }
            }
          }
          return null;
        }
        var rowId = '$safeId';
        var target = null;
        if (rowId) {
          var rowEl = document.getElementById(rowId);
          if (rowEl) target = findRefuseInRoot(rowEl);
        }
        if (!target) target = findRefuseInRoot(document);
        if (target) {
          target.scrollIntoView({ behavior: 'instant', block: 'center' });
          if (typeof target.click === 'function') target.click();
          return 'clicked';
        }
        return 'not_found';
      } catch (e) {
        return 'error:' + String(e);
      }
    })();
    """.trimIndent()
  }

  /**
   * Clicks "продолжить просмотр" / "continue watching" on the active task row.
   */
  fun clickContinueTaskJs(activeRowId: String = ""): String {
    val safeId = activeRowId.replace("'", "").replace("\"", "").trim()
    return """
    (function() {
      try {
        var needles = ['продолжить просмотр', 'продолжить', 'continue watching', 'continue viewing'];
        function findInRoot(root) {
          if (!root) return null;
          var els = root.querySelectorAll('a, button, span, div, [role="button"]');
          for (var i = 0; i < els.length; i++) {
            var el = els[i];
            var t = (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (!t || t.length > 60) continue;
            for (var n = 0; n < needles.length; n++) {
              if (t.indexOf(needles[n]) >= 0) {
                return el;
              }
            }
          }
          return null;
        }
        var rowId = '$safeId';
        var target = null;
        if (rowId) {
          var rowEl = document.getElementById(rowId);
          if (rowEl) target = findInRoot(rowEl);
        }
        if (!target) target = findInRoot(document);
        if (target) {
          target.scrollIntoView({ behavior: 'instant', block: 'center' });
          if (typeof target.click === 'function') target.click();
          else target.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true }));
          return 'clicked:' + (target.innerText || target.textContent || '').slice(0, 50);
        }
        return 'not_found';
      } catch (e) {
        return 'error:' + String(e);
      }
    })();
    """.trimIndent()
  }

  fun getActiveRowDebugTextJs(activeRowId: String = ""): String {
    val safeId = activeRowId.replace("'", "").replace("\"", "").trim()
    return """
    (function() {
      try {
        var row = '$safeId' ? document.getElementById('$safeId') : null;
        if (!row) {
          var all = document.querySelectorAll('tr, div');
          for (var i = 0; i < all.length; i++) {
            var t = (all[i].innerText || '').replace(/\s+/g, ' ').trim();
            if (t.indexOf('осталось') >= 0 || t.indexOf('подтвердить') >= 0 || t.indexOf('отказаться') >= 0) {
              return t.slice(0, 100);
            }
          }
        }
        return row ? (row.innerText || '').replace(/\s+/g, ' ').trim().slice(0, 100) : '';
      } catch (e) {
        return '';
      }
    })();
    """.trimIndent()
  }

  val EXTRACT_INTERSTITIAL_TIMER_SEC =
    """
    (function() {
      function extractFromDoc(doc, depth) {
        if (!doc || depth > 3) return -1;
        try {
          var href = ((doc.location && doc.location.href) ? doc.location.href : (window.location.href || '')).toLowerCase();
          var bodyTxt = (doc.body ? (doc.body.innerText || '') : '').replace(/\s+/g, ' ').trim();
          var lower = bodyTxt.toLowerCase();
          var isInterstitial = href.indexOf('youtube.com/watch') < 0 && href.indexOf('youtu.be/') < 0;
          var hasPhrase = lower.indexOf('to count your view') >= 0 ||
                          lower.indexOf('at least') >= 0 ||
                          lower.indexOf('не менее') >= 0 ||
                          lower.indexOf('start watching') >= 0 ||
                          lower.indexOf('начать просмотр') >= 0 ||
                          lower.indexOf('посмотрите ролик') >= 0 ||
                          lower.indexOf('посмотрите видео') >= 0;
          if (isInterstitial || hasPhrase) {
            var snippetMatch = lower.match(/(?:at least|не менее|for|просмотр[а-я]*|осталось|left:?)\s*(\d+\s*(?:мин(?:ут[аы]?)?|min(?:ute)?s?|сек(?:унд[аы]?)?|sec(?:ond)?s?)(?:\s*\d+\s*(?:сек(?:унд[аы]?)?|sec(?:ond)?s?))?)/i);
            var targetTxt = snippetMatch ? snippetMatch[1] : (isInterstitial ? lower : '');
            if (targetTxt) {
              var minMatch = targetTxt.match(/(\d+)\s*(?:мин(?:ут[аы]?)?|min(?:ute)?s?)/i);
              var secMatch = targetTxt.match(/(\d+)\s*(?:сек(?:унд[аы]?)?|sec(?:ond)?s?)/i);
              var total = 0;
              if (minMatch && minMatch[1]) total += parseInt(minMatch[1], 10) * 60;
              if (secMatch && secMatch[1]) total += parseInt(secMatch[1], 10);
              if (total > 0 && total <= 3600) return total;
            }
          }
          var frames = doc.querySelectorAll('iframe, frame');
          for (var f = 0; f < frames.length; f++) {
            try {
              var fDoc = frames[f].contentDocument || (frames[f].contentWindow && frames[f].contentWindow.document);
              var nested = extractFromDoc(fDoc, depth + 1);
              if (nested > 0) return nested;
            } catch (_) {}
          }
        } catch (_) {}
        return -1;
      }
      return extractFromDoc(document, 0);
    })();
    """.trimIndent()

  /**
   * Locates the first uncompleted Watch Video task row (`просмотр видеоролика` / `watch the video` + timer)
   * using row geometry (28px-220px, no guessed class names) and clicks the top-line blue link ABOVE the gray subtitle.
   */
  val CLICK_FIRST_VIDEO_TASK =
    """
    (function() {
      try {
        function dispatchSingleClick(el) {
          if (!el) return false;
          var now = Date.now();
          var lastTs = el.dataset ? parseInt(el.dataset.avisoTaskTs || '0', 10) : 0;
          if (lastTs > 0 && (now - lastTs) < 2500) return false;
          if (el.dataset) el.dataset.avisoTaskTs = String(now);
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
          return true;
        }
        function isExcludedRow(row) {
          if (!row) return true;
          if (row.closest && row.closest('.sidebar, #sidebar, .left, #left, .right, #right, .right-col, .right-td, .board, nav, header, footer, .static-links, #static-links, [class*="static-link"], [id*="static-link"], [class*="banner"], [id*="banner"], [class*="honor"], .msg-box, .message-box, #message-box')) return true;
          var st = window.getComputedStyle(row);
          if (st && (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity || '1') <= 0)) return true;
          var rRect = row.getBoundingClientRect();
          if (rRect.width < 100 || rRect.height < 18 || rRect.height > 420) return true;
          if (!row.querySelector('a, [onclick], span, button')) return true;
          return false;
        }
        function isVisEl(el) {
          if (!el) return false;
          var st = window.getComputedStyle(el);
          if (st && (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity || '1') <= 0)) return false;
          var rect = el.getBoundingClientRect();
          return rect.width > 0 && rect.height > 0;
        }
        function hasVisibleNodeText(root, needles) {
          var nodes = root.querySelectorAll('button, a, span, div, input[type="button"], input[type="submit"]');
          for (var i = 0; i < nodes.length; i++) {
            var n = nodes[i];
            var raw = (n.textContent || n.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (!raw || raw.length > 90) continue;
            var matched = false;
            for (var k = 0; k < needles.length; k++) {
              if (raw === needles[k] || raw.indexOf(needles[k]) >= 0) { matched = true; break; }
            }
            if (!matched || !isVisEl(n)) continue;
            var visTxt = (n.innerText || n.textContent || n.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (visTxt && visTxt.length <= 70) {
              for (var k2 = 0; k2 < needles.length; k2++) {
                if (visTxt === needles[k2] || visTxt.indexOf(needles[k2]) >= 0) return true;
              }
            }
          }
          return false;
        }
        function parseTaskTimerSec(txt) {
          if (!txt) return -1;
          var clean = String(txt).replace(/[\u200B-\u200F\uFEFF]/g, '').replace(/\u00A0/g, ' ');
          var minMatch = clean.match(/(?:^|[^\d])(\d+)\s*(?:мин(?:ут[аы]?)?|min(?:ute)?s?)(?![а-яёa-z0-9])/i);
          var secMatch = clean.match(/(\d+)\s*(?:сек(?:унд[аы]?)?|sec(?:ond)?s?|с\.)(?![а-яёa-z0-9])/i);
          var total = 0;
          if (minMatch && minMatch[1]) total += parseInt(minMatch[1], 10) * 60;
          if (secMatch && secMatch[1]) total += parseInt(secMatch[1], 10);
          return total > 0 ? total : -1;
        }
        function countTaskSubNodes(root) {
          if (!root || !root.querySelectorAll) return 0;
          var count = 0;
          var nodes = root.querySelectorAll('span, div, p, small');
          for (var i = 0; i < nodes.length; i++) {
            var t = (nodes[i].innerText || nodes[i].textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (t === 'просмотр видеоролика' || t === 'watch the video' || t === 'поставить лайк' || t === 'like it' || t === 'put like') {
              if (isVisEl(nodes[i])) count++;
            }
          }
          return count;
        }
        function dedupeRows(list) {
          var out = [];
          for (var i = 0; i < list.length; i++) {
            var a = list[i];
            var dropA = false;
            if (countTaskSubNodes(a) > 1) dropA = true;
            for (var j = 0; j < list.length && !dropA; j++) {
              if (i === j) continue;
              var b = list[j];
              if (a.contains(b)) {
                var aSingleTr = a.tagName === 'TR' && countTaskSubNodes(a) <= 1;
                var aTimer = parseTaskTimerSec(a.innerText || '') > 0;
                var bTimer = parseTaskTimerSec(b.innerText || '') > 0;
                if (!(aSingleTr || (aTimer && !bTimer))) {
                  dropA = true;
                  break;
                }
              } else if (b.contains(a)) {
                var bSingleTr = b.tagName === 'TR' && countTaskSubNodes(b) <= 1;
                var bHasTimer = parseTaskTimerSec(b.innerText || '') > 0;
                var aHasTimer = parseTaskTimerSec(a.innerText || '') > 0;
                if (bSingleTr || (bHasTimer && !aHasTimer)) {
                  dropA = true;
                  break;
                }
              }
            }
            if (!dropA) out.push(a);
          }
          return out;
        }

        var rawWatchRows = [];
        var allContainers = document.querySelectorAll('tr, div');
        for (var r = 0; r < allContainers.length; r++) {
          var row = allContainers[r];
          if (row.tagName === 'DIV' && row.querySelectorAll && row.querySelectorAll('tr').length > 0) continue;
          var rawRow = row.textContent || '';
          if (rawRow.length < 8 || rawRow.length > 6000) continue;
          var rawRowLow = rawRow.toLowerCase();
          if (rawRowLow.indexOf('просмотр видеоролика') < 0 && rawRowLow.indexOf('watch the video') < 0 && rawRowLow.indexOf('просмотр видео') < 0 && rawRowLow.indexOf('watch video') < 0) continue;
          if (isExcludedRow(row)) continue;
          var rText = (row.innerText || '').trim();
          if (!rText || rText.length > 1400) continue;
          var rLower = rText.toLowerCase();
          if (
            rLower.indexOf('left:') >= 0 ||
            /осталось\s*:|осталось\s+\d+\s*(?:сек|мин)/i.test(rLower) ||
            rLower.indexOf('refuse to perform') >= 0 ||
            rLower.indexOf('отказаться от выполнения') >= 0 ||
            rLower.indexOf('задание не завершено') >= 0 ||
            rLower.indexOf('продолжить просмотр') >= 0 ||
            rLower.indexOf('continue watching') >= 0 ||
            hasVisibleNodeText(row, ['подтвердить просмотр', 'confirm viewing', 'подтвердить лайк', 'confirm like', 'задача выполнена', 'task completed', 'приступить к выполнению', 'начать выполнение'])
          ) continue;
          var hasWatchSubNode = false;
          var hasLikeSubNode = false;
          var taskSubCount = 0;
          var sCheck = row.querySelectorAll('span, div, p, small');
          for (var sc = 0; sc < sCheck.length; sc++) {
            var scTxt = (sCheck[sc].innerText || sCheck[sc].textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (scTxt === 'просмотр видеоролика' || scTxt === 'watch the video' || scTxt === 'просмотр видео' || scTxt === 'watch video') {
              hasWatchSubNode = true;
              if (scTxt === 'просмотр видеоролика' || scTxt === 'watch the video') taskSubCount++;
            } else if (scTxt === 'поставить лайк' || scTxt === 'like it' || scTxt === 'put like') {
              hasLikeSubNode = true;
              taskSubCount++;
            }
          }
          if (row.tagName === 'DIV' && taskSubCount > 1) continue;
          if (!hasWatchSubNode && (
            rLower.indexOf('подписаться на канал') >= 0 ||
            rLower.indexOf('subscribe to') >= 0 ||
            rLower.indexOf('статические ссылки') >= 0 ||
            rLower.indexOf('static links') >= 0
          )) continue;
          var hasWatchPhrase = rLower.indexOf('просмотр видеоролика') >= 0 || rLower.indexOf('watch the video') >= 0 || rLower.indexOf('просмотр видео') >= 0 || rLower.indexOf('watch video') >= 0;
          var hasStrongWatchPhrase = rLower.indexOf('просмотр видеоролика') >= 0 || rLower.indexOf('watch the video') >= 0;
          var parsedRowSec = parseTaskTimerSec(rText);
          if (!(hasWatchSubNode || (hasStrongWatchPhrase && !hasLikeSubNode) || (hasWatchPhrase && !hasLikeSubNode && parsedRowSec > 0))) continue;
          rawWatchRows.push(row);
        }

        if (rawWatchRows.length === 0) {
          var subNodesFallback = document.querySelectorAll('span, div, p, small');
          for (var sf = 0; sf < subNodesFallback.length; sf++) {
            var sfEl = subNodesFallback[sf];
            var sfTxt = (sfEl.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if ((sfTxt === 'просмотр видеоролика' || sfTxt === 'watch the video') && isVisEl(sfEl)) {
              var curF = sfEl.parentElement;
              var matchedRowF = null;
              for (var hop = 0; hop < 6 && curF && curF !== document.body; hop++) {
                if (curF.tagName === 'TR' || (curF.id && (curF.id.indexOf('ads_') === 0 || curF.id.indexOf('ads-') === 0))) {
                  matchedRowF = curF;
                  if (curF.querySelector('a, [onclick], span[class], span')) break;
                }
                if (!matchedRowF && (curF.tagName === 'DIV' || curF.tagName === 'LI') && curF.querySelector('a, [onclick]')) {
                  matchedRowF = curF;
                }
                curF = curF.parentElement;
              }
              if (matchedRowF && !isExcludedRow(matchedRowF) && countTaskSubNodes(matchedRowF) <= 1 && rawWatchRows.indexOf(matchedRowF) < 0) {
                var mfTxt = (matchedRowF.innerText || '').toLowerCase();
                if (/осталось\s*:|осталось\s+\d+/i.test(mfTxt) || mfTxt.indexOf('left:') >= 0 || mfTxt.indexOf('подтвердить просмотр') >= 0 || mfTxt.indexOf('confirm viewing') >= 0) {
                  continue;
                }
                rawWatchRows.push(matchedRowF);
              }
            }
          }
        }

        var watchRows = dedupeRows(rawWatchRows);
        for (var w = 0; w < watchRows.length; w++) {
          var wRow = watchRows[w];
          var wText = (wRow.innerText || '');
          var parsedTimerSec = parseTaskTimerSec(wText);

          // Locate gray subtitle inside row so we strictly prefer the top-line blue link ABOVE it
          var subtitleTop = 999999;
          var subNodes = wRow.querySelectorAll('span, div, p, small');
          for (var s = 0; s < subNodes.length; s++) {
            var sTxt = (subNodes[s].innerText || subNodes[s].textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (sTxt === 'просмотр видеоролика' || sTxt === 'watch the video') {
              var sRect = subNodes[s].getBoundingClientRect();
              if (sRect.width > 0 && sRect.height > 0 && sRect.top < subtitleTop) {
                subtitleTop = sRect.top;
              }
            }
          }

          var candidates = wRow.querySelectorAll('a, span[onclick], div[onclick], button, span[class], div[class], span[id], span');
          var best = null;
          var bestScore = -1;
          for (var a = 0; a < candidates.length; a++) {
            var cand = candidates[a];
            var style = window.getComputedStyle(cand);
            if (style && (style.display === 'none' || style.visibility === 'hidden' || parseFloat(style.opacity || '1') <= 0)) continue;
            var cRect = cand.getBoundingClientRect();
            if (cRect.width <= 0 || cRect.height <= 0) continue;
            var ct = (cand.innerText || cand.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (!ct || ct.length > 100) continue;
            if (ct === 'просмотр видеоролика' || ct === 'watch the video' || ct === 'просмотр видео' || ct === 'watch video') continue;
            if (ct.indexOf('жалоба') >= 0 || ct.indexOf('скрыть') >= 0 || ct.indexOf('бан') >= 0 || ct.indexOf('complain') >= 0 || ct.indexOf('report') >= 0 || ct.indexOf('инструкция') >= 0 || ct.indexOf('instruction') >= 0) continue;
            if (/^\(?[\d.,]+\s*(?:₽|руб|rub|сек|sec)\)?$/i.test(ct) || /^\(\d+\)\s*[\d.,]+\s*(?:₽|руб|rub)/i.test(ct)) continue;
            if (/^\(\d{2}\.\d{2}\.\d{4}\)$/.test(ct)) continue;
            if (/^\(\d+\)$/.test(ct)) continue;
            if (cand.querySelectorAll('a, button').length > 0 && cand.tagName !== 'A') continue;

            var onclickAttr = (cand.getAttribute('onclick') || '').toLowerCase();
            var hrefAttr = (cand.getAttribute('href') || '').toLowerCase();
            var clsAttr = (cand.getAttribute('class') || '').toLowerCase();
            if (hrefAttr.indexOf('/wall') >= 0 || hrefAttr.indexOf('/user') >= 0 || hrefAttr.indexOf('profile') >= 0) continue;

            var isAboveSubtitle = cRect.top < subtitleTop - 1;
            var score = 1;
            if (ct.indexOf('посмотреть видео') >= 0 || ct.indexOf('watch the video') >= 0 || ct.indexOf('watch video') >= 0 || ct.indexOf('приступить к выполнению') >= 0 || ct.indexOf('начать просмотр') >= 0 || ct.indexOf('start viewing') >= 0) {
              score = 120;
            } else if (onclickAttr.indexOf('youtube') >= 0 || onclickAttr.indexOf('go-link') >= 0 || onclickAttr.indexOf('start') >= 0 || onclickAttr.indexOf('view') >= 0 || onclickAttr.indexOf('serf') >= 0 || onclickAttr.indexOf('funcjs') >= 0) {
              score = 100;
            } else if (cand.tagName === 'A' && hrefAttr && hrefAttr !== '#' && hrefAttr !== 'javascript:void(0)') {
              score = 90;
            } else if (cand.tagName === 'A' || cand.tagName === 'BUTTON' || cand.hasAttribute('onclick')) {
              score = 80;
            } else if (cand.tagName === 'SPAN' && (clsAttr.indexOf('link') >= 0 || clsAttr.indexOf('go') >= 0 || clsAttr.indexOf('title') >= 0 || clsAttr.indexOf('work') >= 0 || clsAttr.indexOf('serf') >= 0 || style.cursor === 'pointer')) {
              score = 70;
            } else if (cand.tagName === 'SPAN' && cand.children.length === 0 && ct.length >= 1) {
              score = 50;
            }

            if (isAboveSubtitle && score > 1) {
              score += 200;
            }

            if (score > bestScore) {
              bestScore = score;
              best = cand;
            }
          }

          if (best) {
            var didClick = dispatchSingleClick(best);
            return JSON.stringify({
              clicked: didClick,
              cooldown: !didClick,
              text: (best.innerText || best.textContent || '').trim().slice(0, 60),
              href: best.getAttribute('href') || '',
              rowId: wRow.id || '',
              timerSec: parsedTimerSec > 0 ? parsedTimerSec : 15
            });
          }
        }
        return JSON.stringify({ clicked: false, watchRowsFound: watchRows.length });
      } catch (e) {
        return JSON.stringify({ clicked: false, error: String(e) });
      }
    })();
    """.trimIndent()

  /**
   * Some aviso.bz tasks reveal an inline button ("Приступить к выполнению" / "Начать просмотр" /
   * "Начать выполнение" / "Посмотреть видео") inside Tab 1 after clicking the title; clicks the
   * innermost visible button so Tab 2 opens.
   */
  val CLICK_INLINE_START_TASK: String
    get() = clickInlineStartTaskJs("")

  fun clickInlineStartTaskJs(activeRowId: String = ""): String {
    val safeId = activeRowId.replace("'", "").replace("\"", "").trim()
    return """
    (function() {
      try {
        var needles = [
          'приступить к выполнению',
          'начать выполнение',
          'start execution',
          'начать просмотр',
          'start viewing',
          'приступить к просмотру',
          'перейти к просмотру',
          'перейти к сайту'
        ];
        function findAndClickInRoot(root) {
          if (!root) return '';
          var all = root.querySelectorAll('button, a, span, div');
          for (var n = 0; n < needles.length; n++) {
            var needle = needles[n];
            for (var i = 0; i < all.length; i++) {
              var el = all[i];
              if (el.dataset && (el.dataset.avisoTaskTs || el.dataset.avisoLikeTaskClicked)) continue;
              var rawEl = (el.textContent || '');
              if (!rawEl || rawEl.length > 80 || rawEl.toLowerCase().indexOf(needle) < 0) continue;
              var st = window.getComputedStyle(el);
              if (st && (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0')) continue;
              var rect = el.getBoundingClientRect();
              if (rect.width <= 0 || rect.height <= 0) continue;
              var t = (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
              if (t === needle || (t.length <= 45 && t.indexOf(needle) >= 0 && el.querySelectorAll('a, button, span').length === 0)) {
                var now = Date.now();
                var lastTs = el.dataset ? parseInt(el.dataset.avisoInlineTs || '0', 10) : 0;
                if (lastTs > 0 && (now - lastTs) < 2500) return 'already_clicked';
                if (el.dataset) el.dataset.avisoInlineTs = String(now);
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
                return 'clicked:' + t;
              }
            }
          }
          return '';
        }
        var rowId = '$safeId';
        if (rowId) {
          var rowEl = document.getElementById(rowId);
          var rowRes = findAndClickInRoot(rowEl);
          if (rowRes) return rowRes;
        }
        var docRes = findAndClickInRoot(document);
        return docRes || 'not_found';
      } catch (e) {
        return 'error:' + String(e);
      }
    })();
    """.trimIndent()
  }

  /**
   * Conditional Page 1 on Tab 2: clicks the innermost "Начать просмотр" / "Start viewing" /
   * "Начать выполнение" / "Start execution" button (including iframes).
   */
  val CHECK_AND_CLICK_NACHAT_PROSMOTR =
    """
    (function() {
      var needles = ['начать просмотр', 'start viewing', 'начать выполнение', 'start execution'];
      function isVisible(el) {
        if (!el) return false;
        var view = (el.ownerDocument && el.ownerDocument.defaultView) ? el.ownerDocument.defaultView : window;
        var style = view.getComputedStyle(el);
        if (style && (style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0')) return false;
        var rect = el.getBoundingClientRect();
        return rect.width > 0 && rect.height > 0;
      }
      function getRawText(el) {
        return (el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
      }
      function getElText(el) {
        return (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
      }
      function findInDoc(doc) {
        if (!doc) return null;
        var all = doc.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
        for (var n = 0; n < needles.length; n++) {
          var needle = needles[n];
          var candidates = [];
          for (var i = 0; i < all.length; i++) {
            var el = all[i];
            var rawTxt = getRawText(el);
            if (!rawTxt || rawTxt.length > 140 || rawTxt.indexOf(needle) < 0) continue;
            if (!isVisible(el)) continue;
            var txt = getElText(el);
            if (!txt || txt.length > 120 || txt.indexOf(needle) < 0) continue;
            var hasMatchingChild = false;
            var children = el.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
            for (var c = 0; c < children.length; c++) {
              var ch = children[c];
              var chRaw = getRawText(ch);
              if (chRaw && chRaw.indexOf(needle) >= 0 && isVisible(ch) && getElText(ch).indexOf(needle) >= 0) {
                hasMatchingChild = true;
                break;
              }
            }
            if (!hasMatchingChild) {
              var tag = el.tagName;
              var priority = (tag === 'BUTTON' || tag === 'A' || tag === 'INPUT' || el.getAttribute('role') === 'button' || el.hasAttribute('onclick')) ? 10 : 1;
              candidates.push({ el: el, priority: priority, len: txt.length });
            }
          }
          if (candidates.length > 0) {
            candidates.sort(function(a, b) {
              if (b.priority !== a.priority) return b.priority - a.priority;
              return a.len - b.len;
            });
            return candidates[0].el;
          }
        }
        return null;
      }
      function findInDocOrFrames(doc, depth) {
        if (!doc || depth > 3) return null;
        var direct = findInDoc(doc);
        if (direct) return { el: direct, inFrame: depth > 0 };
        var frames = doc.querySelectorAll('iframe, frame');
        for (var f = 0; f < frames.length; f++) {
          try {
            var fDoc = frames[f].contentDocument || (frames[f].contentWindow && frames[f].contentWindow.document);
            var nested = findInDocOrFrames(fDoc, depth + 1);
            if (nested) return nested;
          } catch (_) {}
        }
        return null;
      }
      function clickElement(el) {
        if (!el) return false;
        var now = Date.now();
        var lastTs = el.dataset ? parseInt(el.dataset.avisoClickTs || '0', 10) : 0;
        if (lastTs > 0 && (now - lastTs) < 2500) return false;
        if (el.dataset) el.dataset.avisoClickTs = String(now);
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
        return true;
      }
      try {
        var found = findInDocOrFrames(document, 0);
        if (found && found.el) {
          var didClick = clickElement(found.el);
          if (!didClick) return 'already_clicked';
          return found.inFrame ? 'clicked_iframe' : 'clicked';
        }
        return 'not_found';
      } catch (e) {
        return 'error:' + String(e);
      }
    })();
    """.trimIndent()

  /**
   * Conditional Page 2 on Tab 2: clicks the innermost "Start Watching" button.
   */
  val CHECK_AND_CLICK_START_WATCHING =
    """
    (function() {
      var needles = ['start watching', 'начать просмотр', 'start viewing', 'смотреть', 'приступить к просмотру', 'продолжить'];
      function isVisible(el) {
        if (!el) return false;
        var view = (el.ownerDocument && el.ownerDocument.defaultView) ? el.ownerDocument.defaultView : window;
        var style = view.getComputedStyle(el);
        if (style && (style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0')) return false;
        var rect = el.getBoundingClientRect();
        return rect.width > 0 && rect.height > 0;
      }
      function getRawText(el) {
        return (el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
      }
      function getElText(el) {
        return (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
      }
      function findInDoc(doc) {
        if (!doc) return null;
        var all = doc.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
        for (var n = 0; n < needles.length; n++) {
          var needle = needles[n];
          var candidates = [];
          for (var i = 0; i < all.length; i++) {
            var el = all[i];
            var rawTxt = getRawText(el);
            if (!rawTxt || rawTxt.length > 140 || rawTxt.indexOf(needle) < 0) continue;
            if (!isVisible(el)) continue;
            var txt = getElText(el);
            if (!txt || txt.length > 120 || txt.indexOf(needle) < 0) continue;
            var hasMatchingChild = false;
            var children = el.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
            for (var c = 0; c < children.length; c++) {
              var ch = children[c];
              var chRaw = getRawText(ch);
              if (chRaw && chRaw.indexOf(needle) >= 0 && isVisible(ch) && getElText(ch).indexOf(needle) >= 0) {
                hasMatchingChild = true;
                break;
              }
            }
            if (!hasMatchingChild) {
              var tag = el.tagName;
              var priority = (tag === 'BUTTON' || tag === 'A' || tag === 'INPUT' || el.getAttribute('role') === 'button' || el.hasAttribute('onclick')) ? 10 : 1;
              candidates.push({ el: el, priority: priority, len: txt.length });
            }
          }
          if (candidates.length > 0) {
            candidates.sort(function(a, b) {
              if (b.priority !== a.priority) return b.priority - a.priority;
              return a.len - b.len;
            });
            return candidates[0].el;
          }
        }
        return null;
      }
      function findInDocOrFrames(doc, depth) {
        if (!doc || depth > 3) return null;
        var direct = findInDoc(doc);
        if (direct) return { el: direct, inFrame: depth > 0 };
        var frames = doc.querySelectorAll('iframe, frame');
        for (var f = 0; f < frames.length; f++) {
          try {
            var fDoc = frames[f].contentDocument || (frames[f].contentWindow && frames[f].contentWindow.document);
            var nested = findInDocOrFrames(fDoc, depth + 1);
            if (nested) return nested;
          } catch (_) {}
        }
        return null;
      }
      function clickElement(el) {
        if (!el) return false;
        var now = Date.now();
        var lastTs = el.dataset ? parseInt(el.dataset.avisoClickTs || '0', 10) : 0;
        if (lastTs > 0 && (now - lastTs) < 2500) return false;
        if (el.dataset) el.dataset.avisoClickTs = String(now);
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
        return true;
      }
      try {
        var found = findInDocOrFrames(document, 0);
        if (found && found.el) {
          var didClick = clickElement(found.el);
          if (!didClick) return 'already_clicked';
          return found.inFrame ? 'clicked_iframe' : 'clicked';
        }
        return 'not_found';
      } catch (e) {
        return 'error:' + String(e);
      }
    })();
    """.trimIndent()

  /**
   * Combined Post-Click Transition Watcher (<10ms per poll):
   * Simultaneously checks for "Начать просмотр" / "Start viewing" / "Начать выполнение",
   * "Start Watching", interstitial timer text, blank check, AND whether YouTube / <video>
   * has already loaded in the active tab (auto-playing muted video immediately).
   */
  val WATCH_YOUTUBE_TRANSITION_STEP =
    """
    (function() {
      try {
        var href = (window.location.href || '').toLowerCase();
        var isYouTube = href.indexOf('youtube.com') >= 0 || href.indexOf('youtu.be') >= 0;
        var bodyTxt = (document.body ? (document.body.innerText || '') : '').replace(/\s+/g, ' ').trim();
        var lower = bodyTxt.toLowerCase();

        function isVisible(el) {
          if (!el) return false;
          var view = (el.ownerDocument && el.ownerDocument.defaultView) ? el.ownerDocument.defaultView : window;
          var style = view.getComputedStyle(el);
          if (style && (style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0')) return false;
          var rect = el.getBoundingClientRect();
          return rect.width > 0 && rect.height > 0;
        }
        function getRawText(el) {
          return (el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
        }
        function getElText(el) {
          return (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
        }
        function extractTimer(doc, depth) {
          if (!doc || depth > 3) return -1;
          try {
            var dHref = ((doc.location && doc.location.href) ? doc.location.href : href).toLowerCase();
            var dTxt = (doc.body ? (doc.body.innerText || '') : '').replace(/\s+/g, ' ').trim().toLowerCase();
            var isInter = dHref.indexOf('youtube.com/watch') < 0 && dHref.indexOf('youtu.be/') < 0;
            var hasPhrase = dTxt.indexOf('to count your view') >= 0 || dTxt.indexOf('at least') >= 0 || dTxt.indexOf('не менее') >= 0 ||
                            dTxt.indexOf('start watching') >= 0 || dTxt.indexOf('начать просмотр') >= 0 || dTxt.indexOf('посмотрите ролик') >= 0;
            if (isInter || hasPhrase) {
              var m = dTxt.match(/(?:at least|не менее|for|просмотр[а-я]*|осталось|left:?)\s*(\d+\s*(?:мин(?:ут[аы]?)?|min(?:ute)?s?|сек(?:унд[аы]?)?|sec(?:ond)?s?)(?:\s*\d+\s*(?:сек(?:унд[аы]?)?|sec(?:ond)?s?))?)/i);
              var seg = m ? m[1] : (isInter ? dTxt : '');
              if (seg) {
                var mm = seg.match(/(\d+)\s*(?:мин(?:ут[аы]?)?|min(?:ute)?s?)/i);
                var sm = seg.match(/(\d+)\s*(?:сек(?:унд[аы]?)?|sec(?:ond)?s?)/i);
                var tot = (mm && mm[1] ? parseInt(mm[1], 10) * 60 : 0) + (sm && sm[1] ? parseInt(sm[1], 10) : 0);
                if (tot > 0 && tot <= 3600) return tot;
              }
            }
            var frames = doc.querySelectorAll('iframe, frame');
            for (var f = 0; f < frames.length; f++) {
              try {
                var fDoc = frames[f].contentDocument || (frames[f].contentWindow && frames[f].contentWindow.document);
                var n = extractTimer(fDoc, depth + 1);
                if (n > 0) return n;
              } catch (_) {}
            }
          } catch (_) {}
          return -1;
        }
        function inspectVideo(doc, depth) {
          var res = { hasVideo: false, playing: false };
          if (!doc || depth > 3) return res;
          try {
            var vids = doc.querySelectorAll('video');
            if (vids.length > 0) {
              res.hasVideo = true;
              for (var i = 0; i < vids.length; i++) {
                var v = vids[i];
                v.muted = true;
                if (v.paused) {
                  try { var p = v.play(); if (p && p.catch) p.catch(function(){}); } catch (_) {}
                }
                if (!v.paused) res.playing = true;
              }
            }
            var frames = doc.querySelectorAll('iframe, frame');
            for (var f = 0; f < frames.length; f++) {
              try {
                var fDoc = frames[f].contentDocument || (frames[f].contentWindow && frames[f].contentWindow.document);
                var sub = inspectVideo(fDoc, depth + 1);
                if (sub.hasVideo) res.hasVideo = true;
                if (sub.playing) res.playing = true;
              } catch (_) {}
            }
          } catch (_) {}
          return res;
        }
        var needles = isYouTube
          ? ['start watching', 'начать просмотр', 'start viewing', 'начать выполнение', 'start execution', 'приступить к просмотру']
          : ['начать просмотр', 'start viewing', 'начать выполнение', 'start execution', 'start watching', 'приступить к просмотру', 'смотреть', 'продолжить'];
        function findBtnInDoc(doc) {
          if (!doc) return null;
          var all = doc.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
          for (var n = 0; n < needles.length; n++) {
            var needle = needles[n];
            var candidates = [];
            for (var i = 0; i < all.length; i++) {
              var el = all[i];
              var rawTxt = getRawText(el);
              if (!rawTxt || rawTxt.length > 140 || rawTxt.indexOf(needle) < 0) continue;
              if (!isVisible(el)) continue;
              var txt = getElText(el);
              if (!txt || txt.length > 100 || txt.indexOf(needle) < 0) continue;
              var hasChild = false;
              var chs = el.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
              for (var c = 0; c < chs.length; c++) {
                var ch = chs[c];
                var cr = getRawText(ch);
                if (cr && cr.indexOf(needle) >= 0 && isVisible(ch) && getElText(ch).indexOf(needle) >= 0) { hasChild = true; break; }
              }
              if (!hasChild) {
                var tag = el.tagName;
                var prio = (tag === 'BUTTON' || tag === 'A' || tag === 'INPUT' || el.getAttribute('role') === 'button' || el.hasAttribute('onclick')) ? 10 : 1;
                candidates.push({ el: el, priority: prio, len: txt.length, txt: txt });
              }
            }
            if (candidates.length > 0) {
              candidates.sort(function(a, b) {
                if (b.priority !== a.priority) return b.priority - a.priority;
                return a.len - b.len;
              });
              return candidates[0];
            }
          }
          return null;
        }
        function findBtnInDocOrFrames(doc, depth) {
          if (!doc || depth > 3) return null;
          var d = findBtnInDoc(doc);
          if (d) return d;
          var frames = doc.querySelectorAll('iframe, frame');
          for (var f = 0; f < frames.length; f++) {
            try {
              var fDoc = frames[f].contentDocument || (frames[f].contentWindow && frames[f].contentWindow.document);
              var n = findBtnInDocOrFrames(fDoc, depth + 1);
              if (n) return n;
            } catch (_) {}
          }
          return null;
        }
        var clicked = false;
        var clickedText = '';
        var btnMatch = findBtnInDocOrFrames(document, 0);
        if (btnMatch && btnMatch.el) {
          var el = btnMatch.el;
          var now = Date.now();
          var lastTs = el.dataset ? parseInt(el.dataset.avisoClickTs || '0', 10) : 0;
          if (!(lastTs > 0 && (now - lastTs) < 2500)) {
            if (el.dataset) el.dataset.avisoClickTs = String(now);
            el.scrollIntoView({ behavior: 'instant', block: 'center' });
            if (typeof el.focus === 'function') el.focus();
            try { el.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, cancelable: true })); } catch (_) {}
            try { el.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true })); } catch (_) {}
            try { el.dispatchEvent(new PointerEvent('pointerup', { bubbles: true, cancelable: true })); } catch (_) {}
            try { el.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, cancelable: true })); } catch (_) {}
            if (typeof el.click === 'function') el.click();
            else try { el.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true })); } catch (_) {}
            clicked = true;
            clickedText = btnMatch.txt || '';
          }
        }
        var vidInfo = inspectVideo(document, 0);
        var hasIframe = !!document.querySelector('iframe');
        var isBlank = (!href || href === 'about:blank' || (document.readyState === 'complete' && bodyTxt.length === 0 && !vidInfo.hasVideo && !hasIframe));
        var interstitialSec = extractTimer(document, 0);
        return JSON.stringify({
          url: window.location.href || '',
          isYouTube: isYouTube,
          hasVideo: vidInfo.hasVideo,
          playing: vidInfo.playing,
          hasMedia: vidInfo.hasVideo || hasIframe,
          isBlank: isBlank,
          interstitialSec: interstitialSec,
          clicked: clicked,
          clickedText: clickedText
        });
      } catch (e) {
        return JSON.stringify({ error: String(e), clicked: false, isYouTube: false, hasVideo: false, isBlank: false });
      }
    })();
    """.trimIndent()

  /**
   * State 5 Video Auto-Play: finds <video>, mutes it, plays if paused, or clicks YouTube large play button.
   */
  val ENSURE_VIDEO_PLAYING =
    """
    (function() {
      try {
        function triggerPlayClick(el) {
          if (!el) return false;
          var now = Date.now();
          var lastTs = el.dataset ? parseInt(el.dataset.avisoPlayTs || '0', 10) : 0;
          if (lastTs > 0 && (now - lastTs) < 2500) return false;
          if (el.dataset) el.dataset.avisoPlayTs = String(now);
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
          return true;
        }
        function isVisibleEl(el) {
          if (!el) return false;
          var view = (el.ownerDocument && el.ownerDocument.defaultView) ? el.ownerDocument.defaultView : window;
          var style = view.getComputedStyle(el);
          if (style && (style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0')) return false;
          var r = el.getBoundingClientRect();
          return r.width > 10 && r.height > 10;
        }
        function isPlayControlNotPause(el) {
          if (!el) return false;
          var aria = (el.getAttribute('aria-label') || '').toLowerCase();
          var title = (el.getAttribute('title') || el.getAttribute('data-title-no-tooltip') || '').toLowerCase();
          var combined = aria + ' ' + title;
          if (combined.indexOf('pause') >= 0 || combined.indexOf('пауза') >= 0 || combined.indexOf('приостановить') >= 0) {
            return false;
          }
          return true;
        }
        function scanDocForVideo(doc, offsetX, offsetY) {
          if (!doc) return { hasVideo: false, playing: false, playBtn: null };
          var videos = doc.querySelectorAll('video');
          var hasVideo = videos.length > 0;
          var anyPlaying = false;
          for (var i = 0; i < videos.length; i++) {
            var v = videos[i];
            v.muted = true;
            if (v.paused) {
              try {
                var p = v.play();
                if (p && p.catch) p.catch(function(){});
              } catch (_) {}
            }
            if (!v.paused) anyPlaying = true;
          }
          var playBtnInfo = null;
          var selectors = ['.ytp-large-play-button', 'button[aria-label="Play"]', '.ytp-play-button'];
          for (var s = 0; s < selectors.length; s++) {
            var cand = doc.querySelector(selectors[s]);
            if (cand && isVisibleEl(cand) && isPlayControlNotPause(cand)) {
              var r = cand.getBoundingClientRect();
              triggerPlayClick(cand);
              playBtnInfo = {
                centerX: r.left + r.width / 2 + offsetX,
                centerY: r.top + r.height / 2 + offsetY
              };
              break;
            }
          }
          return { hasVideo: hasVideo, playing: anyPlaying, playBtn: playBtnInfo };
        }
        var vw = window.innerWidth || 0;
        var vh = window.innerHeight || 0;
        var rootRes = scanDocForVideo(document, 0, 0);
        if (rootRes.playing) {
          return JSON.stringify({ status: 'playing', centerX: 0, centerY: 0, vw: vw, vh: vh });
        }
        var firstPausedBtn = rootRes.playBtn;
        var foundAnyVideo = rootRes.hasVideo;
        var crossOriginYtFrame = null;

        var frames = document.querySelectorAll('iframe');
        for (var f = 0; f < frames.length; f++) {
          var fr = frames[f];
          var fRect = fr.getBoundingClientRect();
          try {
            var fDoc = fr.contentDocument || (fr.contentWindow && fr.contentWindow.document);
            if (fDoc) {
              var fRes = scanDocForVideo(fDoc, fRect.left, fRect.top);
              if (fRes.playing) {
                return JSON.stringify({ status: 'playing', centerX: 0, centerY: 0, vw: vw, vh: vh });
              }
              if (fRes.hasVideo) foundAnyVideo = true;
              if (!firstPausedBtn && fRes.playBtn) firstPausedBtn = fRes.playBtn;
              continue;
            }
          } catch (_) {}
          var src = (fr.getAttribute('src') || '').toLowerCase();
          if (!crossOriginYtFrame && fRect.width >= 120 && fRect.height >= 80 &&
              (src.indexOf('youtube') >= 0 || src.indexOf('youtu.be') >= 0 || src === '' || src.indexOf('http') === 0)) {
            crossOriginYtFrame = {
              centerX: fRect.left + fRect.width / 2,
              centerY: fRect.top + fRect.height / 2
            };
          }
        }

        if (firstPausedBtn) {
          return JSON.stringify({
            status: 'paused_play_btn',
            centerX: firstPausedBtn.centerX,
            centerY: firstPausedBtn.centerY,
            vw: vw,
            vh: vh
          });
        }
        if (foundAnyVideo) {
          return JSON.stringify({ status: 'playing', centerX: 0, centerY: 0, vw: vw, vh: vh });
        }
        if (crossOriginYtFrame) {
          return JSON.stringify({
            status: 'cross_origin_iframe',
            centerX: crossOriginYtFrame.centerX,
            centerY: crossOriginYtFrame.centerY,
            vw: vw,
            vh: vh
          });
        }
        return JSON.stringify({ status: 'no_video_el', centerX: 0, centerY: 0, vw: vw, vh: vh });
      } catch (e) {
        return JSON.stringify({ status: 'error', centerX: 0, centerY: 0, vw: 0, vh: 0 });
      }
    })();
    """.trimIndent()

  /**
   * Rules 1, 2, 3 Unified Video & Ad Inspector (<10ms per poll):
   * - Detects dead/blocked video pages.
   * - Actively detects YouTube ads (player overlay classes + visible 'Sponsored'/'Реклама' inside player).
   * - Reads exact <video> { exists, paused, readyState, currentTime, duration, ended }.
   * - When non-ad video is paused or at currentTime === 0, mutes, calls video.play(), clicks
   *   .ytp-large-play-button (throttled), and reports coordinates for native MotionEvent tap fallback.
   */
  val INSPECT_YT_VIDEO_AND_AD_STATE =
    """
    (function() {
      try {
        var vw = window.innerWidth || 0;
        var vh = window.innerHeight || 0;
        var href = window.location.href || '';
        var lowerHref = href.toLowerCase();
        var isYouTube = lowerHref.indexOf('youtube.com') >= 0 || lowerHref.indexOf('youtu.be') >= 0 || lowerHref.indexOf('youtube-nocookie.com') >= 0;
        var bodyTxt = (document.body ? (document.body.innerText || '') : '').replace(/\s+/g, ' ').trim();
        var lowerBody = bodyTxt.toLowerCase();

        var isDead = lowerBody.indexOf('video unavailable') >= 0 ||
                     lowerBody.indexOf('видео недоступно') >= 0 ||
                     lowerBody.indexOf('private video') >= 0 ||
                     lowerBody.indexOf('это личное видео') >= 0 ||
                     lowerBody.indexOf('sign in to confirm you’re not a bot') >= 0 ||
                     lowerBody.indexOf('sign in to confirm you\'re not a bot') >= 0 ||
                     lowerBody.indexOf('подтвердите, что вы не робот') >= 0 ||
                     lowerBody.indexOf('the video has been removed') >= 0 ||
                     lowerBody.indexOf('видео удалено') >= 0;

        function isVisibleEl(el) {
          if (!el) return false;
          var view = (el.ownerDocument && el.ownerDocument.defaultView) ? el.ownerDocument.defaultView : window;
          var style = view.getComputedStyle(el);
          if (style && (style.display === 'none' || style.visibility === 'hidden' || parseFloat(style.opacity || '1') <= 0)) return false;
          var r = el.getBoundingClientRect();
          return r.width > 10 && r.height > 10;
        }
        function isPlayControlNotPause(el) {
          if (!el) return false;
          var aria = (el.getAttribute('aria-label') || '').toLowerCase();
          var title = (el.getAttribute('title') || el.getAttribute('data-title-no-tooltip') || '').toLowerCase();
          var combined = aria + ' ' + title;
          return combined.indexOf('pause') < 0 && combined.indexOf('пауза') < 0 && combined.indexOf('приостановить') < 0;
        }
        function triggerPlayClick(el) {
          if (!el) return;
          var now = Date.now();
          var lastTs = el.dataset ? parseInt(el.dataset.avisoPlayTs || '0', 10) : 0;
          if (lastTs > 0 && (now - lastTs) < 1500) return;
          if (el.dataset) el.dataset.avisoPlayTs = String(now);
          try { el.scrollIntoView({ behavior: 'instant', block: 'center' }); } catch (_) {}
          if (typeof el.focus === 'function') try { el.focus(); } catch (_) {}
          try { el.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, cancelable: true })); } catch (_) {}
          try { el.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true })); } catch (_) {}
          try { el.dispatchEvent(new PointerEvent('pointerup', { bubbles: true, cancelable: true })); } catch (_) {}
          try { el.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, cancelable: true })); } catch (_) {}
          if (typeof el.click === 'function') {
            try { el.click(); } catch (_) {}
          } else {
            try { el.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true })); } catch (_) {}
          }
        }
        function detectAdInDoc(doc, vEl) {
          if (!doc) return false;
          if (doc.querySelector('.html5-video-player.ad-showing, .html5-video-player.ad-interrupting, .ytp-ad-player-overlay, .ytp-ad-preview-container, .ytp-ad-text')) {
            return true;
          }
          var playerRoot = doc.querySelector('#movie_player, .html5-video-player, ytm-player, #player, #player-container-id, .player-container, ytm-custom-control');
          var vRect = vEl ? vEl.getBoundingClientRect() : null;
          var scanRoot = playerRoot || doc.body;
          if (scanRoot) {
            var nodes = scanRoot.querySelectorAll('span, div');
            for (var i = 0; i < nodes.length; i++) {
              var n = nodes[i];
              var txt = n.innerText ? n.innerText.trim() : '';
              if (txt !== 'Sponsored' && txt !== 'Реклама') continue;
              var nr = n.getBoundingClientRect();
              if (nr.width <= 0 || nr.height <= 0) continue;
              if (playerRoot) return true;
              if (vRect && vRect.width > 0 && nr.top >= vRect.top - 20 && nr.bottom <= vRect.bottom + 90) return true;
            }
          }
          return false;
        }
        function inspectDoc(doc, offsetX, offsetY) {
          if (!doc) return null;
          var vEl = doc.querySelector('video.html5-main-video') || doc.querySelector('video');
          var isAd = detectAdInDoc(doc, vEl);
          if (!vEl && !isAd) return null;

          var paused = vEl ? !!vEl.paused : true;
          var ended = vEl ? !!vEl.ended : false;
          var readyState = vEl ? (vEl.readyState || 0) : 0;
          var currentTime = vEl ? (Number(vEl.currentTime) || 0) : 0;
          var duration = vEl && isFinite(vEl.duration) ? (Number(vEl.duration) || 0) : 0;

          if (vEl) {
            vEl.muted = true;
            if (!ended && (paused || currentTime === 0)) {
              try {
                var p = vEl.play();
                if (p && p.catch) p.catch(function(){});
              } catch (_) {}
            }
          }

          var playBtnX = 0;
          var playBtnY = 0;
          if (!isAd && vEl && !ended && (paused || currentTime === 0)) {
            var selectors = ['.ytp-large-play-button', 'button[aria-label="Play"]', 'button[aria-label="Смотреть"]', '.ytp-play-button'];
            for (var s = 0; s < selectors.length; s++) {
              var cand = doc.querySelector(selectors[s]);
              if (cand && isVisibleEl(cand) && isPlayControlNotPause(cand)) {
                var br = cand.getBoundingClientRect();
                triggerPlayClick(cand);
                playBtnX = br.left + br.width / 2 + offsetX;
                playBtnY = br.top + br.height / 2 + offsetY;
                break;
              }
            }
          }

          var playerCenterX = 0;
          var playerCenterY = 0;
          var targetBox = vEl || doc.querySelector('#movie_player, .html5-video-player, ytm-player, #player-container-id');
          if (targetBox) {
            var tr = targetBox.getBoundingClientRect();
            if (tr.width > 20 && tr.height > 20) {
              playerCenterX = tr.left + tr.width / 2 + offsetX;
              playerCenterY = tr.top + tr.height / 2 + offsetY;
            }
          }

          return {
            exists: !!vEl,
            paused: paused,
            ended: ended,
            readyState: readyState,
            currentTime: currentTime,
            duration: duration,
            isAdPlaying: isAd,
            playBtnCenterX: playBtnX,
            playBtnCenterY: playBtnY,
            playerCenterX: playerCenterX,
            playerCenterY: playerCenterY
          };
        }

        var result = inspectDoc(document, 0, 0);
        var crossOriginIframe = false;
        var iframeCenterX = 0;
        var iframeCenterY = 0;

        if (!result || !result.exists) {
          var frames = document.querySelectorAll('iframe');
          for (var f = 0; f < frames.length; f++) {
            var fr = frames[f];
            var fRect = fr.getBoundingClientRect();
            try {
              var fDoc = fr.contentDocument || (fr.contentWindow && fr.contentWindow.document);
              if (fDoc) {
                var fRes = inspectDoc(fDoc, fRect.left, fRect.top);
                if (fRes) {
                  result = fRes;
                  if (fRes.exists) break;
                }
                continue;
              }
            } catch (_) {}
            var src = (fr.getAttribute('src') || '').toLowerCase();
            if (!crossOriginIframe && fRect.width >= 120 && fRect.height >= 80 &&
                (src.indexOf('youtube') >= 0 || src.indexOf('youtu.be') >= 0 || src === '' || src.indexOf('http') === 0)) {
              crossOriginIframe = true;
              iframeCenterX = fRect.left + fRect.width / 2;
              iframeCenterY = fRect.top + fRect.height / 2;
            }
          }
        }

        var hasIframe = !!document.querySelector('iframe');
        var isBlank = (!lowerHref || lowerHref === 'about:blank' || (bodyTxt.length === 0 && !(result && result.exists) && !hasIframe));

        return JSON.stringify({
          url: href.slice(0, 120),
          isYouTube: isYouTube,
          isDead: isDead,
          isBlank: isBlank,
          exists: result ? result.exists : false,
          paused: result ? result.paused : true,
          ended: result ? result.ended : false,
          readyState: result ? result.readyState : 0,
          currentTime: result ? result.currentTime : 0,
          duration: result ? result.duration : 0,
          isAdPlaying: result ? result.isAdPlaying : false,
          playBtnCenterX: result ? result.playBtnCenterX : 0,
          playBtnCenterY: result ? result.playBtnCenterY : 0,
          playerCenterX: result ? result.playerCenterX : 0,
          playerCenterY: result ? result.playerCenterY : 0,
          crossOriginIframe: crossOriginIframe,
          iframeCenterX: iframeCenterX,
          iframeCenterY: iframeCenterY,
          vw: vw,
          vh: vh
        });
      } catch (e) {
        return JSON.stringify({ error: String(e), exists: false, paused: true, ended: false, readyState: 0, currentTime: 0, isAdPlaying: false });
      }
    })();
    """.trimIndent()

  /**
   * Inspects Tab 1 (aviso.bz/tasks-surf) DOM for Surfing tasks and returns JSON.
   */
  val INSPECT_SURFING_PAGE =
    """
    (function() {
      try {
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
                  (bodyLower.indexOf('404') >= 0 && href.indexOf('tasks-surf') < 0 && href.indexOf('work-serf') < 0 && bodyLower.indexOf('просмотр сайтов') < 0 && bodyLower.indexOf('browsing websites') < 0);

        var isSurfingTasksPage = href.indexOf('tasks-surf') >= 0 ||
                                 href.indexOf('work-serf') >= 0 ||
                                 bodyLower.indexOf('выполнение серфинга') >= 0 ||
                                 bodyLower.indexOf('просмотр сайтов') >= 0 ||
                                 bodyLower.indexOf('performing surfing') >= 0 ||
                                 bodyLower.indexOf('browsing websites') >= 0 ||
                                 bodyLower.indexOf('серфинг сайтов') >= 0;

        var hasOrphanConfirm = false;
        var allClickable = document.querySelectorAll('button, a, input[type="button"], input[type="submit"], span, div');
        for (var i = 0; i < allClickable.length; i++) {
          var el = allClickable[i];
          var raw = (el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
          if (raw.length > 80 || (raw.indexOf('подтвердить просмотр') < 0 && raw.indexOf('confirm viewing') < 0)) continue;
          var rect = el.getBoundingClientRect();
          if (rect.width <= 0 || rect.height <= 0) continue;
          var t = (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
          if (t.length <= 60 && (t.indexOf('подтвердить просмотр') >= 0 || t.indexOf('confirm viewing') >= 0)) {
            hasOrphanConfirm = true;
            break;
          }
        }

        var timerRegex = /(?:^|[^\d])(\d+)\s*(?:сек(?![а-яёa-z0-9])|sec(?![а-яёa-z0-9]))/i;
        var rawSurfRows = [];
        var allContainers = document.querySelectorAll('tr, div');
        for (var r = 0; r < allContainers.length; r++) {
          var row = allContainers[r];
          if (!row) continue;
          var rawRow = row.textContent || '';
          if (rawRow.length < 10 || rawRow.length > 650) continue;
          var rawRowLow = rawRow.toLowerCase();
          if (rawRowLow.indexOf('просмотр сайта') < 0 && rawRowLow.indexOf('view website') < 0 && rawRowLow.indexOf('view site') < 0 && rawRowLow.indexOf('view the site') < 0) continue;
          if (!timerRegex.test(rawRow)) continue;
          if (row.closest && row.closest('.sidebar, #sidebar, .left, #left, .right, #right, .right-col, .right-td, .board, nav, header, footer, [class*="static"], [id*="static"], [class*="banner"], [id*="banner"], [class*="promo"], [class*="honor"], .msg-box, [id*="message"]')) continue;
          var st = window.getComputedStyle(row);
          if (st && (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity || '1') <= 0)) continue;
          var rRect = row.getBoundingClientRect();
          if (rRect.width < 150 || rRect.height < 28 || rRect.height > 220) continue;
          if (!row.querySelector('a, span[onclick], div[onclick], span[class], button')) continue;
          var rText = (row.innerText || '').trim();
          if (!rText || rText.length > 420) continue;
          var rLower = rText.toLowerCase();
          if (rLower.indexOf('статические ссылки') >= 0 || rLower.indexOf('static links') >= 0 || rLower.indexOf('подписаться на канал') >= 0 || rLower.indexOf('поставить лайк') >= 0 || rLower.indexOf('просмотр видео') >= 0) continue;
          if (rLower.indexOf('подтвердить просмотр') >= 0 || rLower.indexOf('confirm viewing') >= 0 || rLower.indexOf('просмотрено') >= 0 || rLower.indexOf('задача выполнена') >= 0 || rLower.indexOf('task completed') >= 0) continue;
          var hasSurfSub = rLower.indexOf('просмотр сайта') >= 0 || rLower.indexOf('view website') >= 0 || rLower.indexOf('view site') >= 0 || rLower.indexOf('view the site') >= 0;
          if (!hasSurfSub || !timerRegex.test(rText)) continue;
          rawSurfRows.push(row);
        }

        var candidateRows = [];
        for (var c1 = 0; c1 < rawSurfRows.length; c1++) {
          var rowA = rawSurfRows[c1];
          var drop = false;
          for (var c2 = 0; c2 < rawSurfRows.length; c2++) {
            if (c1 === c2) continue;
            var rowB = rawSurfRows[c2];
            if (rowA.contains(rowB) && rowA.tagName !== 'TR') { drop = true; break; }
            if (rowB.contains(rowA) && rowB.tagName === 'TR') { drop = true; break; }
          }
          if (!drop) candidateRows.push(rowA);
        }

        var firstTaskTimerSec = -1;
        if (candidateRows.length > 0) {
          var firstText = (candidateRows[0].innerText || '');
          var matchSec = firstText.match(timerRegex);
          if (matchSec && matchSec[1]) {
            firstTaskTimerSec = parseInt(matchSec[1], 10);
          }
        }

        return JSON.stringify({
          url: window.location.href || '',
          readyState: document.readyState || 'complete',
          isLoginPage: isLoginPage,
          is404: is404,
          isSurfingTasksPage: isSurfingTasksPage,
          hasOrphanConfirm: hasOrphanConfirm,
          tasksCount: candidateRows.length,
          firstTaskTimerSec: firstTaskTimerSec,
          balanceRub: balanceRub
        });
      } catch (e) {
        return JSON.stringify({ error: String(e) });
      }
    })();
    """.trimIndent()

  /**
   * Clicks "Серфинг" / "Surfing" under "Заработать" / "Earn money" in left sidebar on aviso.bz.
   */
  val NAVIGATE_SIDEBAR_TO_SURFING =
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
          if ((href.indexOf('tasks-surf') >= 0 || href.indexOf('work-serf') >= 0 || txt === 'серфинг' || txt === 'surfing') && isVis(a)) {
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

  /**
   * Locates the first uncompleted Surfing task row strictly under "Просмотр сайтов" / "Browsing websites".
   */
  val CLICK_FIRST_SURFING_TASK: String
    get() = SurfingJsScripts.CLICK_FIRST_TASKS_SURF_TASK

  /**
   * Checks Tab 2 (Viewer) and same-origin frames for "Подтвердить просмотр" during Surfing.
   */
  val CLICK_CONFIRM_IN_VIEWER =
    """
    ${findInnermostClickableJs("подтвердить просмотр")}
      try {
        var target = findInDoc(document);
        if (target) {
          var ok = clickElement(target);
          return JSON.stringify({ clicked: ok, text: getElText(target), source: 'doc' });
        }
        var frames = document.querySelectorAll('iframe, frame');
        for (var f = 0; f < frames.length; f++) {
          try {
            var fDoc = frames[f].contentDocument || frames[f].contentWindow.document;
            var fTarget = findInDoc(fDoc);
            if (fTarget) {
              var okFrame = clickElement(fTarget);
              return JSON.stringify({ clicked: okFrame, text: getElText(fTarget), source: 'frame' });
            }
          } catch (_) {}
        }
        return JSON.stringify({ clicked: false, text: '' });
      } catch (e) {
        return JSON.stringify({ clicked: false, text: String(e) });
      }
    })();
    """.trimIndent()

  /**
   * Universal YouTube Ad Auto-Skipper for both m.youtube.com and www.youtube.com (and embeds).
   * Strictly avoids el.offsetParent checks; uses getBoundingClientRect() (> 10x10) + getComputedStyle.
   * Dispatches touchstart -> touchend -> pointerdown -> mousedown -> mouseup -> click() and
   * returns viewport coordinates for native Android MotionEvent fallback.
   */
  val SKIP_YOUTUBE_AD =
    """
    (function() {
      try {
        function isSkipClickable(el) {
          if (!el || el.disabled) return false;
          if (el.getAttribute('aria-disabled') === 'true') return false;
          var view = (el.ownerDocument && el.ownerDocument.defaultView) ? el.ownerDocument.defaultView : window;
          var style = view.getComputedStyle(el);
          if (!style || style.display === 'none' || style.visibility === 'hidden' || parseFloat(style.opacity || '1') <= 0) return false;
          var rect = el.getBoundingClientRect();
          return rect.width > 10 && rect.height > 10;
        }
        function fireSkipEvents(btn, offsetX, offsetY) {
          var rect = btn.getBoundingClientRect();
          var cx = rect.left + rect.width / 2;
          var cy = rect.top + rect.height / 2;
          var win = (btn.ownerDocument && btn.ownerDocument.defaultView) ? btn.ownerDocument.defaultView : window;
          if (typeof btn.focus === 'function') btn.focus();
          try { btn.dispatchEvent(new win.Event('touchstart', { bubbles: true, cancelable: true })); } catch (_) {}
          try { btn.dispatchEvent(new win.Event('touchend', { bubbles: true, cancelable: true })); } catch (_) {}
          try { btn.dispatchEvent(new win.PointerEvent('pointerdown', { bubbles: true, cancelable: true, clientX: cx, clientY: cy })); } catch (_) {}
          try { btn.dispatchEvent(new win.MouseEvent('mousedown', { bubbles: true, cancelable: true, clientX: cx, clientY: cy })); } catch (_) {}
          try { btn.dispatchEvent(new win.PointerEvent('pointerup', { bubbles: true, cancelable: true, clientX: cx, clientY: cy })); } catch (_) {}
          try { btn.dispatchEvent(new win.MouseEvent('mouseup', { bubbles: true, cancelable: true, clientX: cx, clientY: cy })); } catch (_) {}
          if (typeof btn.click === 'function') {
            btn.click();
          } else {
            try { btn.dispatchEvent(new win.MouseEvent('click', { bubbles: true, cancelable: true, clientX: cx, clientY: cy })); } catch (_) {}
          }
          return {
            clicked: true,
            adShowing: true,
            centerX: cx + (offsetX || 0),
            centerY: cy + (offsetY || 0),
            vw: window.innerWidth || 0,
            vh: window.innerHeight || 0
          };
        }
        function isSkipTextMatch(el) {
          var rawTxt = (el.innerText || el.textContent || '')
            .replace(/[\u200B-\u200D\uFEFF▶|►›»]/g, ' ')
            .replace(/\s+/g, ' ')
            .trim()
            .toLowerCase();
          var aria = (el.getAttribute('aria-label') || '')
            .replace(/[\u200B-\u200D\uFEFF▶|►›»]/g, ' ')
            .replace(/\s+/g, ' ')
            .trim()
            .toLowerCase();
          var combined = rawTxt + ' ' + aria;
          if (combined.indexOf('navigation') >= 0 || combined.indexOf('перейти к') >= 0) return false;
          return (
            rawTxt === 'skip' ||
            rawTxt === 'skip ad' ||
            rawTxt === 'skip ads' ||
            rawTxt === 'пропустить' ||
            aria === 'skip' ||
            aria === 'skip ad' ||
            aria === 'skip ads' ||
            aria === 'пропустить' ||
            aria.indexOf('skip ad') >= 0 ||
            aria.indexOf('пропустить') >= 0
          );
        }
        function scanDocForSkip(doc, offsetX, offsetY) {
          if (!doc) return { clicked: false, adShowing: false, centerX: 0, centerY: 0, vw: 0, vh: 0 };
          var playerEl = doc.querySelector('#movie_player, .html5-video-player, ytm-player, #player, #player-container-id, .player-container, ytm-custom-control');
          var playerTxt = playerEl ? (playerEl.textContent || '').toLowerCase() : '';
          var adShowing = !!doc.querySelector('.html5-video-player.ad-showing, .html5-video-player.ad-interrupting, .ytp-ad-player-overlay, .ytp-ad-preview-container, .ytp-ad-text') ||
                          (playerEl && (playerTxt.indexOf('sponsored') >= 0 || playerTxt.indexOf('реклама') >= 0));
          var selectors = [
            '.ytp-skip-ad-button',
            '.ytp-ad-skip-button',
            '.ytp-ad-skip-button-modern',
            '.ytp-ad-skip-slot button',
            'button.ytp-ad-skip-button-container',
            '.ytm-skip-ad-button',
            '[class*="skip-ad"] button'
          ];
          for (var s = 0; s < selectors.length; s++) {
            var btns = doc.querySelectorAll(selectors[s]);
            for (var b = 0; b < btns.length; b++) {
              if (isSkipClickable(btns[b])) {
                return fireSkipEvents(btns[b], offsetX, offsetY);
              }
            }
          }
          var playerRoots = doc.querySelectorAll('#movie_player, .html5-video-player, .ytp-ad-player-overlay, .ad-showing, ytm-player, .player-container, #player, #player-container-id');
          for (var p = 0; p < playerRoots.length; p++) {
            var pBtns = playerRoots[p].querySelectorAll('button, [role="button"]');
            for (var pb = 0; pb < pBtns.length; pb++) {
              var btn = pBtns[pb];
              if (!isSkipClickable(btn)) continue;
              if (isSkipTextMatch(btn)) {
                return fireSkipEvents(btn, offsetX, offsetY);
              }
            }
          }
          var allBtns = doc.querySelectorAll('button, [role="button"]');
          var vh = window.innerHeight || 1920;
          for (var ab = 0; ab < allBtns.length; ab++) {
            var gBtn = allBtns[ab];
            if (!isSkipClickable(gBtn)) continue;
            var gRect = gBtn.getBoundingClientRect();
            if (!adShowing && gRect.top > vh * 0.6) continue;
            if (isSkipTextMatch(gBtn)) {
              return fireSkipEvents(gBtn, offsetX, offsetY);
            }
          }
          return { clicked: false, adShowing: adShowing, centerX: 0, centerY: 0, vw: window.innerWidth || 0, vh: window.innerHeight || 0 };
        }
        var res = scanDocForSkip(document, 0, 0);
        if (res.clicked) return JSON.stringify(res);
        var frames = document.querySelectorAll('iframe');
        for (var f = 0; f < frames.length; f++) {
          try {
            var fRect = frames[f].getBoundingClientRect();
            var fDoc = frames[f].contentDocument || (frames[f].contentWindow && frames[f].contentWindow.document);
            var fRes = scanDocForSkip(fDoc, fRect.left, fRect.top);
            if (fRes.clicked) return JSON.stringify(fRes);
            if (fRes.adShowing) res.adShowing = true;
          } catch (_) {}
        }
        return JSON.stringify(res);
      } catch (e) {
        return JSON.stringify({ clicked: false, adShowing: false, centerX: 0, centerY: 0, vw: 0, vh: 0 });
      }
    })();
    """.trimIndent()

  /**
   * Read-only check to see if the YouTube Ad Skip button is still visible on screen
   * so Kotlin can immediately trigger a native MotionEvent tap fallback when JS click was ignored.
   */
  val CHECK_YOUTUBE_AD_SKIP_VISIBLE =
    """
    (function() {
      try {
        function isSkipVis(el) {
          if (!el || el.disabled) return false;
          if (el.getAttribute('aria-disabled') === 'true') return false;
          var view = (el.ownerDocument && el.ownerDocument.defaultView) ? el.ownerDocument.defaultView : window;
          var style = view.getComputedStyle(el);
          if (!style || style.display === 'none' || style.visibility === 'hidden' || parseFloat(style.opacity || '1') <= 0) return false;
          var rect = el.getBoundingClientRect();
          return rect.width > 10 && rect.height > 10;
        }
        var selectors = [
          '.ytp-skip-ad-button',
          '.ytp-ad-skip-button',
          '.ytp-ad-skip-button-modern',
          '.ytp-ad-skip-slot button',
          'button.ytp-ad-skip-button-container',
          '.ytm-skip-ad-button',
          '[class*="skip-ad"] button'
        ];
        for (var s = 0; s < selectors.length; s++) {
          var btns = document.querySelectorAll(selectors[s]);
          for (var b = 0; b < btns.length; b++) {
            if (isSkipVis(btns[b])) {
              var r = btns[b].getBoundingClientRect();
              return JSON.stringify({ visible: true, centerX: r.left + r.width / 2, centerY: r.top + r.height / 2, vw: window.innerWidth || 0, vh: window.innerHeight || 0 });
            }
          }
        }
        var allBtns = document.querySelectorAll('button, [role="button"]');
        var vh = window.innerHeight || 1920;
        for (var i = 0; i < allBtns.length; i++) {
          var g = allBtns[i];
          if (!isSkipVis(g)) continue;
          var gr = g.getBoundingClientRect();
          if (gr.top > vh * 0.6) continue;
          var txt = (g.innerText || g.textContent || '').replace(/[\u200B-\u200D\uFEFF▶|►›»]/g, ' ').replace(/\s+/g, ' ').trim().toLowerCase();
          var aria = (g.getAttribute('aria-label') || '').replace(/[\u200B-\u200D\uFEFF▶|►›»]/g, ' ').replace(/\s+/g, ' ').trim().toLowerCase();
          if (txt === 'skip' || txt === 'skip ad' || txt === 'skip ads' || txt === 'пропустить' || aria.indexOf('skip ad') >= 0 || aria.indexOf('пропустить') >= 0) {
            return JSON.stringify({ visible: true, centerX: gr.left + gr.width / 2, centerY: gr.top + gr.height / 2, vw: window.innerWidth || 0, vh: window.innerHeight || 0 });
          }
        }
        return JSON.stringify({ visible: false, centerX: 0, centerY: 0, vw: 0, vh: 0 });
      } catch (e) {
        return JSON.stringify({ visible: false, centerX: 0, centerY: 0, vw: 0, vh: 0 });
      }
    })();
    """.trimIndent()

  /**
   * Clicks the first available uncompleted row under "Поставить лайк" / "Like" on Tab 1
   * (supports custom anchor text like "Adclickersbot" in <a> or <span class="..."> ABOVE subtitle).
   */
  val CLICK_FIRST_LIKE_TASK =
    """
    (function() {
      try {
        function dispatchSingleClick(el) {
          if (!el || (el.dataset && el.dataset.avisoLikeTaskClicked === '1')) return;
          if (el.dataset) el.dataset.avisoLikeTaskClicked = '1';
          el.scrollIntoView({ behavior: 'instant', block: 'center' });
          if (typeof el.focus === 'function') el.focus();
          if (typeof el.click === 'function') {
            el.click();
          } else {
            try { el.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true })); } catch (_) {}
          }
        }
        function isExcludedRow(row) {
          if (!row) return true;
          if (row.closest && row.closest('.sidebar, #sidebar, .left, #left, .right, #right, .right-col, .right-td, .board, nav, header, footer, [class*="static"], [id*="static"], [class*="banner"], [id*="banner"], [class*="honor"], .msg-box, [id*="message"]')) return true;
          var st = window.getComputedStyle(row);
          if (st && (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity || '1') <= 0)) return true;
          var rRect = row.getBoundingClientRect();
          if (rRect.width < 150 || rRect.height < 28 || rRect.height > 220) return true;
          if (!row.querySelector('a, span[onclick], div[onclick], span[class], button')) return true;
          return false;
        }
        function dedupeRows(list) {
          var out = [];
          for (var i = 0; i < list.length; i++) {
            var a = list[i];
            var dropA = false;
            for (var j = 0; j < list.length; j++) {
              if (i === j) continue;
              var b = list[j];
              if (a.contains(b)) {
                var aId = a.id || '';
                if (a.tagName === 'TR' && (aId.indexOf('ads_') === 0 || aId.indexOf('ads-') === 0)) {
                  // keep tagged TR
                } else {
                  dropA = true;
                  break;
                }
              } else if (b.contains(a)) {
                var bId = b.id || '';
                if (b.tagName === 'TR' && (bId.indexOf('ads_') === 0 || bId.indexOf('ads-') === 0)) {
                  dropA = true;
                  break;
                }
              }
            }
            if (!dropA) out.push(a);
          }
          return out;
        }

        var rawLikeRows = [];
        var allContainers = document.querySelectorAll('tr, div');
        for (var r = 0; r < allContainers.length; r++) {
          var row = allContainers[r];
          var rawRow = row.textContent || '';
          if (rawRow.length < 10 || rawRow.length > 650) continue;
          var rawRowLow = rawRow.toLowerCase();
          if (rawRowLow.indexOf('поставить лайк') < 0 && rawRowLow.indexOf('like it') < 0 && rawRowLow.indexOf('put like') < 0) continue;
          if (isExcludedRow(row)) continue;
          var rText = (row.innerText || '').trim();
          if (!rText || rText.length > 420) continue;
          var rLower = rText.toLowerCase();
          if (
            rLower.indexOf('подтвердить лайк') >= 0 ||
            rLower.indexOf('confirm like') >= 0 ||
            rLower.indexOf('подтвердить просмотр') >= 0 ||
            rLower.indexOf('confirm viewing') >= 0 ||
            rLower.indexOf('просмотрено') >= 0 ||
            rLower.indexOf('left:') >= 0 ||
            rLower.indexOf('осталось') >= 0 ||
            rLower.indexOf('refuse') >= 0 ||
            rLower.indexOf('отказаться') >= 0 ||
            rLower.indexOf('задача выполнена') >= 0 ||
            rLower.indexOf('task completed') >= 0 ||
            rLower.indexOf('задание не завершено') >= 0 ||
            rLower.indexOf('продолжить') >= 0 ||
            rLower.indexOf('приступить к выполнению') >= 0 ||
            rLower.indexOf('начать выполнение') >= 0 ||
            rLower.indexOf('проверка') >= 0 ||
            rLower.indexOf('выполняется') >= 0
          ) continue;
          if (
            rLower.indexOf('подписаться на канал') >= 0 ||
            rLower.indexOf('subscribe to') >= 0 ||
            rLower.indexOf('просмотр видеоролика') >= 0 ||
            rLower.indexOf('watch the video') >= 0 ||
            rLower.indexOf('просмотр сайта') >= 0
          ) continue;
          if (rLower.indexOf('поставить лайк') < 0 && rLower.indexOf('like it') < 0 && rLower.indexOf('put like') < 0) continue;
          rawLikeRows.push(row);
        }

        var likeRows = dedupeRows(rawLikeRows);
        for (var l = 0; l < likeRows.length; l++) {
          var lRow = likeRows[l];
          // Find lowest subtitle element ("поставить лайк" / "like it") so we prioritize top-line link ABOVE it
          var subtitleTop = 999999;
          var subNodes = lRow.querySelectorAll('span, div, p, small');
          for (var s = 0; s < subNodes.length; s++) {
            var sTxt = (subNodes[s].innerText || subNodes[s].textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (sTxt === 'поставить лайк' || sTxt === 'like it' || sTxt === 'put like') {
              var sRect = subNodes[s].getBoundingClientRect();
              if (sRect.width > 0 && sRect.height > 0 && (subtitleTop === 999999 || sRect.top > subtitleTop)) {
                subtitleTop = sRect.top;
              }
            }
          }

          var candidates = lRow.querySelectorAll('a, span[onclick], div[onclick], button, span[class], div[class]');
          var best = null;
          var bestScore = -1;
          var bestTop = 999999;
          for (var a = 0; a < candidates.length; a++) {
            var cand = candidates[a];
            var style = window.getComputedStyle(cand);
            if (style && (style.display === 'none' || style.visibility === 'hidden' || parseFloat(style.opacity || '1') <= 0)) continue;
            var cRect = cand.getBoundingClientRect();
            if (cRect.width <= 0 || cRect.height <= 0) continue;
            var ct = (cand.innerText || cand.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (!ct || ct.length > 90) continue;
            if (ct.indexOf('жалоба') >= 0 || ct.indexOf('скрыть') >= 0 || ct.indexOf('бан') >= 0 || ct.indexOf('complain') >= 0 || ct.indexOf('report') >= 0 || ct.indexOf('инструкция') >= 0) continue;
            if (/^\(?[\d.,]+\s*(?:₽|руб|rub|сек|sec)?\)?$/.test(ct)) continue;
            if (/^\(\d{2}\.\d{2}\.\d{4}\)$/.test(ct)) continue;
            if (/^\(\d+\)$/.test(ct)) continue;
            if (cand.querySelectorAll('a, button').length > 0 && cand.tagName !== 'A') continue;

            var onclickAttr = (cand.getAttribute('onclick') || '').toLowerCase();
            var hrefAttr = (cand.getAttribute('href') || '').toLowerCase();
            var clsAttr = (cand.getAttribute('class') || '').toLowerCase();
            if (hrefAttr.indexOf('/wall') >= 0 || hrefAttr.indexOf('/user') >= 0 || hrefAttr.indexOf('profile') >= 0) continue;

            var isAboveSubtitle = cRect.top < subtitleTop - 2;
            var score = 1;
            if (ct.indexOf('начать выполнение') >= 0 || ct.indexOf('start execution') >= 0) {
              score = 120;
            } else if (onclickAttr.indexOf('youtube') >= 0 || onclickAttr.indexOf('like') >= 0 || onclickAttr.indexOf('go-link') >= 0 || onclickAttr.indexOf('start') >= 0 || onclickAttr.indexOf('funcjs') >= 0) {
              score = 105;
            } else if (cand.tagName === 'A' && hrefAttr && hrefAttr !== 'javascript:void(0)' && (hrefAttr.indexOf('youtube') >= 0 || hrefAttr.indexOf('go') >= 0 || hrefAttr !== '#')) {
              score = 95;
            } else if (cand.tagName === 'A' || cand.tagName === 'BUTTON' || cand.hasAttribute('onclick')) {
              score = 85;
            } else if (cand.tagName === 'SPAN' && (clsAttr.indexOf('link') >= 0 || clsAttr.indexOf('go') >= 0 || clsAttr.indexOf('title') >= 0 || clsAttr.indexOf('work') >= 0 || clsAttr.indexOf('serf') >= 0 || style.cursor === 'pointer')) {
              score = 75;
            } else if (cand.tagName === 'SPAN' && clsAttr.length > 0 && cand.children.length === 0 && ct.length >= 2) {
              score = 55;
            }

            if (isAboveSubtitle && score > 1) {
              score += 200;
            }

            if (score > bestScore || (score === bestScore && cRect.top < bestTop)) {
              bestScore = score;
              bestTop = cRect.top;
              best = cand;
            }
          }

          if (best) {
            dispatchSingleClick(best);
            return JSON.stringify({
              clicked: true,
              text: (best.innerText || best.textContent || '').trim().slice(0, 60),
              href: best.getAttribute('href') || '',
              rowId: lRow.id || ''
            });
          }
        }
        return JSON.stringify({ clicked: false });
      } catch (e) {
        return JSON.stringify({ clicked: false, error: String(e) });
      }
    })();
    """.trimIndent()

  /**
   * Conditional start prompt on Tab 1 ("Начать выполнение" / "Start execution" / "Приступить к выполнению").
   */
  val CLICK_START_EXECUTION =
    """
    (function() {
      try {
        var needles = ['начать выполнение', 'start execution', 'приступить к выполнению'];
        var all = document.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
        for (var n = 0; n < needles.length; n++) {
          var needle = needles[n];
          var best = null;
          var bestLen = 9999;
          for (var i = 0; i < all.length; i++) {
            var el = all[i];
            var rawEl = (el.textContent || el.value || '');
            if (!rawEl || rawEl.length > 90 || rawEl.toLowerCase().indexOf(needle) < 0) continue;
            var style = window.getComputedStyle(el);
            if (style && (style.display === 'none' || style.visibility === 'hidden' || parseFloat(style.opacity || '1') <= 0)) continue;
            var rect = el.getBoundingClientRect();
            if (rect.width <= 0 || rect.height <= 0) continue;
            var t = (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (!t || t.length > 60 || t.indexOf(needle) < 0) continue;
            var hasMatchingChild = false;
            var children = el.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
            for (var c = 0; c < children.length; c++) {
              var ch = children[c];
              var ct = (ch.innerText || ch.textContent || ch.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
              if (ct && ct.indexOf(needle) >= 0) {
                var cr = ch.getBoundingClientRect();
                if (cr.width > 0 && cr.height > 0) { hasMatchingChild = true; break; }
              }
            }
            if (!hasMatchingChild && t.length < bestLen) {
              bestLen = t.length;
              best = el;
            }
          }
          if (best) {
            if (best.dataset && best.dataset.avisoStartExecClicked === '1') return 'already_clicked';
            if (best.dataset) best.dataset.avisoStartExecClicked = '1';
            best.scrollIntoView({ behavior: 'instant', block: 'center' });
            if (typeof best.click === 'function') {
              best.click();
            } else {
              try { best.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true })); } catch (_) {}
            }
            return 'clicked:' + (best.innerText || best.textContent || best.value || '').trim();
          }
        }
        return 'not_found';
      } catch (e) {
        return 'error:' + String(e);
      }
    })();
    """.trimIndent()

  /**
   * On aviso.bz/go/youtube-start-like..., clicks the blue button whose trimmed lowercase text
   * includes "поставить лайк", "put like", or "like" (excluding confirm/dislike/report buttons).
   */
  val CLICK_YOUTUBE_START_LIKE_BTN =
    """
    (function() {
      try {
        function findAndClickInDoc(doc) {
          if (!doc) return '';
          var all = doc.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span[onclick], div[onclick]');
          var best = null;
          var bestScore = -1;
          for (var i = 0; i < all.length; i++) {
            var el = all[i];
            var view = (el.ownerDocument && el.ownerDocument.defaultView) ? el.ownerDocument.defaultView : window;
            var style = view.getComputedStyle(el);
            if (style && (style.display === 'none' || style.visibility === 'hidden' || parseFloat(style.opacity || '1') <= 0)) continue;
            var rect = el.getBoundingClientRect();
            if (rect.width <= 0 || rect.height <= 0) continue;
            var t = (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (!t || t.length > 60) continue;
            if (t.indexOf('подтвердить') >= 0 || t.indexOf('confirm') >= 0 || t.indexOf('dislike') >= 0 || t.indexOf('жалоба') >= 0 || t.indexOf('скрыть') >= 0) continue;
            var score = -1;
            if (t.indexOf('поставить лайк') >= 0 || t.indexOf('put like') >= 0) {
              score = 100;
            } else if (t === 'like' || t.indexOf('like') >= 0) {
              score = 60;
            }
            if (score > bestScore && (el.tagName === 'BUTTON' || el.tagName === 'A' || el.tagName === 'INPUT' || el.hasAttribute('onclick') || el.getAttribute('role') === 'button')) {
              bestScore = score;
              best = el;
            }
          }
          if (best) {
            if (best.dataset && best.dataset.avisoStartLikeClicked === '1') return 'already_clicked';
            if (best.dataset) best.dataset.avisoStartLikeClicked = '1';
            best.scrollIntoView({ behavior: 'instant', block: 'center' });
            if (typeof best.click === 'function') {
              best.click();
            } else {
              try { best.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true })); } catch (_) {}
            }
            return 'clicked:' + (best.innerText || best.textContent || best.value || '').trim();
          }
          return '';
        }
        var res = findAndClickInDoc(document);
        if (res) return res;
        var frames = document.querySelectorAll('iframe, frame');
        for (var f = 0; f < frames.length; f++) {
          try {
            var fDoc = frames[f].contentDocument || (frames[f].contentWindow && frames[f].contentWindow.document);
            var fRes = findAndClickInDoc(fDoc);
            if (fRes) return fRes;
          } catch (_) {}
        }
        return 'not_found';
      } catch (e) {
        return 'error:' + String(e);
      }
    })();
    """.trimIndent()

  /**
   * Locates and clicks the YouTube Like (thumbs-up) button on m.youtube.com or www.youtube.com
   * ONLY if aria-pressed !== 'true'. Dispatches pointerdown -> mousedown -> mouseup -> click(),
   * and returns bounding box coordinates for native Android MotionEvent fallback.
   */
  val CLICK_YOUTUBE_LIKE_BUTTON =
    """
    (function() {
      try {
        function isBtnVisible(el) {
          if (!el || el.disabled) return false;
          var view = (el.ownerDocument && el.ownerDocument.defaultView) ? el.ownerDocument.defaultView : window;
          var style = view.getComputedStyle(el);
          if (!style || style.display === 'none' || style.visibility === 'hidden' || parseFloat(style.opacity || '1') <= 0) return false;
          var rect = el.getBoundingClientRect();
          return rect.width > 10 && rect.height > 10;
        }
        function findLikeButton(doc, offsetX, offsetY) {
          if (!doc) return null;
          var selectors = [
            'ytm-slim-video-action-bar-renderer like-button-view-model button',
            'ytd-segmented-like-dislike-button-renderer like-button-view-model button',
            'like-button-view-model button'
          ];
          for (var s = 0; s < selectors.length; s++) {
            var list = doc.querySelectorAll(selectors[s]);
            for (var i = 0; i < list.length; i++) {
              var b = list[i];
              if (!isBtnVisible(b)) continue;
              var aria = (b.getAttribute('aria-label') || '').toLowerCase();
              if (aria.indexOf('dislike') >= 0 || aria.indexOf('не нравится') >= 0) continue;
              return { el: b, ox: offsetX || 0, oy: offsetY || 0 };
            }
          }
          var allBtns = doc.querySelectorAll('button, [role="button"]');
          for (var j = 0; j < allBtns.length; j++) {
            var btn = allBtns[j];
            if (!isBtnVisible(btn)) continue;
            var lbl = (btn.getAttribute('aria-label') || '').toLowerCase();
            if (!lbl) continue;
            if (lbl.indexOf('dislike') >= 0 || lbl.indexOf('не нравится') >= 0) continue;
            if (lbl.indexOf('like') >= 0 || lbl.indexOf('нравится') >= 0) {
              return { el: btn, ox: offsetX || 0, oy: offsetY || 0 };
            }
          }
          return null;
        }
        var found = findLikeButton(document, 0, 0);
        if (!found) {
          var frames = document.querySelectorAll('iframe');
          for (var f = 0; f < frames.length; f++) {
            try {
              var fRect = frames[f].getBoundingClientRect();
              var fDoc = frames[f].contentDocument || (frames[f].contentWindow && frames[f].contentWindow.document);
              found = findLikeButton(fDoc, fRect.left, fRect.top);
              if (found) break;
            } catch (_) {}
          }
        }
        if (!found || !found.el) {
          return JSON.stringify({ status: 'not_found', pressed: false, centerX: 0, centerY: 0, vw: 0, vh: 0 });
        }
        var target = found.el;
        var pressed = target.getAttribute('aria-pressed') === 'true';
        if (pressed) {
          return JSON.stringify({ status: 'already_liked', pressed: true, centerX: 0, centerY: 0, vw: 0, vh: 0 });
        }
        target.scrollIntoView({ behavior: 'instant', block: 'center' });
        var rect = target.getBoundingClientRect();
        var cx = rect.left + rect.width / 2;
        var cy = rect.top + rect.height / 2;
        if (typeof target.focus === 'function') target.focus();
        if (typeof target.click === 'function') {
          target.click();
        } else {
          var win = (target.ownerDocument && target.ownerDocument.defaultView) ? target.ownerDocument.defaultView : window;
          try { target.dispatchEvent(new win.MouseEvent('click', { bubbles: true, cancelable: true, clientX: cx, clientY: cy })); } catch (_) {}
        }
        return JSON.stringify({
          status: 'clicked',
          pressed: target.getAttribute('aria-pressed') === 'true',
          centerX: cx + (found.ox || 0),
          centerY: cy + (found.oy || 0),
          vw: window.innerWidth || 0,
          vh: window.innerHeight || 0
        });
      } catch (e) {
        return JSON.stringify({ status: 'error', error: String(e), pressed: false, centerX: 0, centerY: 0, vw: 0, vh: 0 });
      }
    })();
    """.trimIndent()

  /**
   * Verifies YouTube Like button aria-pressed === 'true' without clicking and returns coordinates for native tap fallback.
   */
  val CHECK_YOUTUBE_LIKE_STATUS =
    """
    (function() {
      try {
        function isVis(el) {
          if (!el || el.disabled) return false;
          var style = window.getComputedStyle(el);
          if (!style || style.display === 'none' || style.visibility === 'hidden' || parseFloat(style.opacity || '1') <= 0) return false;
          var rect = el.getBoundingClientRect();
          return rect.width > 10 && rect.height > 10;
        }
        var selectors = [
          'ytm-slim-video-action-bar-renderer like-button-view-model button',
          'ytd-segmented-like-dislike-button-renderer like-button-view-model button',
          'like-button-view-model button'
        ];
        var target = null;
        for (var s = 0; s < selectors.length && !target; s++) {
          var list = document.querySelectorAll(selectors[s]);
          for (var i = 0; i < list.length; i++) {
            var b = list[i];
            if (!isVis(b)) continue;
            var aria = (b.getAttribute('aria-label') || '').toLowerCase();
            if (aria.indexOf('dislike') >= 0 || aria.indexOf('не нравится') >= 0) continue;
            target = b;
            break;
          }
        }
        if (!target) {
          var allBtns = document.querySelectorAll('button, [role="button"]');
          for (var j = 0; j < allBtns.length; j++) {
            var btn = allBtns[j];
            if (!isVis(btn)) continue;
            var lbl = (btn.getAttribute('aria-label') || '').toLowerCase();
            if (!lbl || lbl.indexOf('dislike') >= 0 || lbl.indexOf('не нравится') >= 0) continue;
            if (lbl.indexOf('like') >= 0 || lbl.indexOf('нравится') >= 0) {
              target = btn;
              break;
            }
          }
        }
        if (target) {
          target.scrollIntoView({ behavior: 'instant', block: 'center' });
          var r = target.getBoundingClientRect();
          return JSON.stringify({
            found: true,
            pressed: target.getAttribute('aria-pressed') === 'true',
            centerX: r.left + r.width / 2,
            centerY: r.top + r.height / 2,
            vw: window.innerWidth || 0,
            vh: window.innerHeight || 0
          });
        }
        return JSON.stringify({ found: false, pressed: false, centerX: 0, centerY: 0, vw: 0, vh: 0 });
      } catch (e) {
        return JSON.stringify({ found: false, pressed: false, centerX: 0, centerY: 0, vw: 0, vh: 0 });
      }
    })();
    """.trimIndent()

  /**
   * Polls Tab 1 active row (or document) for "Подтвердить лайк" / "Confirm like" (fallback "подтвердить").
   */
  fun clickConfirmLikeJs(activeRowId: String): String {
    val safeId = activeRowId.replace("'", "").replace("\"", "").trim()
    return """
      (function() {
        try {
          function isVis(el) {
            if (!el) return false;
            var st = window.getComputedStyle(el);
            if (st && (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity || '1') <= 0)) return false;
            var r = el.getBoundingClientRect();
            return r.width > 0 && r.height > 0;
          }
          function findInRoot(root, needles) {
            if (!root) return null;
            var all = root.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
            for (var n = 0; n < needles.length; n++) {
              var needle = needles[n];
              var best = null;
              var bestScore = -1;
              for (var i = 0; i < all.length; i++) {
                var el = all[i];
                var rawEl = (el.textContent || el.value || '');
                if (!rawEl || rawEl.length > 120 || rawEl.toLowerCase().indexOf(needle) < 0) continue;
                if (!isVis(el)) continue;
                var txt = (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
                if (!txt || txt.length > 90 || txt.indexOf(needle) < 0) continue;
                if (needle === 'подтвердить' && txt.indexOf('просмотр') >= 0) continue;
                var hasMatchingChild = false;
                var children = el.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
                for (var c = 0; c < children.length; c++) {
                  var ch = children[c];
                  if (!isVis(ch)) continue;
                  var ct = (ch.innerText || ch.textContent || ch.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
                  if (ct && ct.indexOf(needle) >= 0) { hasMatchingChild = true; break; }
                }
                if (hasMatchingChild) continue;
                var tag = el.tagName;
                var interactive = (tag === 'BUTTON' || tag === 'A' || tag === 'INPUT' || el.getAttribute('role') === 'button' || el.hasAttribute('onclick'));
                var score = (interactive ? 1000 : 100) - txt.length;
                if (score > bestScore) {
                  bestScore = score;
                  best = el;
                }
              }
              if (best) return best;
            }
            return null;
          }
          var rowId = '$safeId';
          var target = null;
          if (rowId) {
            var rowEl = document.getElementById(rowId);
            if (rowEl) {
              target = findInRoot(rowEl, ['подтвердить лайк', 'confirm like', 'подтвердить']);
            }
          }
          if (!target) {
            target = findInRoot(document, ['подтвердить лайк', 'confirm like']);
          }
          if (!target) {
            target = findInRoot(document, ['подтвердить']);
          }
          if (target) {
            if (target.dataset && target.dataset.avisoConfirmLikeClicked === '1') {
              return JSON.stringify({ clicked: false, text: '' });
            }
            if (target.dataset) target.dataset.avisoConfirmLikeClicked = '1';
            target.scrollIntoView({ behavior: 'instant', block: 'center' });
            if (typeof target.focus === 'function') target.focus();
            if (typeof target.click === 'function') {
              target.click();
            } else {
              try { target.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true })); } catch (_) {}
            }
            return JSON.stringify({
              clicked: true,
              text: (target.innerText || target.textContent || target.value || '').replace(/\s+/g, ' ').trim()
            });
          }
          return JSON.stringify({ clicked: false, text: '' });
        } catch (e) {
          return JSON.stringify({ clicked: false, text: String(e) });
        }
      })();
    """.trimIndent()
  }

  private fun surfSharedHelpersJs(): String =
    """
    function isVis(el) {
      if (!el) return false;
      var view = (el.ownerDocument && el.ownerDocument.defaultView) ? el.ownerDocument.defaultView : window;
      var style = view.getComputedStyle(el);
      if (style && (style.display === 'none' || style.visibility === 'hidden' || parseFloat(style.opacity || '1') <= 0)) return false;
      var rect = el.getBoundingClientRect();
      return rect.width > 0 && rect.height > 0;
    }
    function isEnabledVis(el) {
      if (!isVis(el)) return false;
      if (el.disabled || el.getAttribute('aria-disabled') === 'true') return false;
      var cls = (el.className ? String(el.className) : '').toLowerCase();
      if (cls.indexOf('disabled') >= 0) return false;
      return true;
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
        if (!isVis(el)) continue;
        var txt = (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
        if (txt === 'просмотр сайтов' || txt.indexOf('просмотр сайтов') === 0 || txt === 'browsing websites' || txt.indexOf('browsing websites') === 0) {
          return el;
        }
      }
      return null;
    }
    function findStopSectionAnchor(viewingAnchor) {
      if (!viewingAnchor) return null;
      var stopPrefixes = ['статические ссылки', 'static links', 'баннеры', 'banners', 'контекстная реклама', 'доска почета', 'honor board', 'подписаться на канал', 'subscribe to channel', 'поставить лайк', 'просмотр видео', 'watch the video'];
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
          var pLow = (parentRow.textContent || '').toLowerCase();
          if (pLow.length <= 550 && (pLow.indexOf('просмотр сайта') >= 0 || pLow.indexOf('view website') >= 0 || pLow.indexOf('view site') >= 0 || pLow.indexOf('view the site') >= 0)) continue;
        }
        if (!isVis(el)) continue;
        var txt = (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
        var matched = false;
        for (var p = 0; p < stopPrefixes.length; p++) {
          if (txt === stopPrefixes[p] || txt.indexOf(stopPrefixes[p]) === 0) { matched = true; break; }
        }
        if (matched && (!earliest || isAfterEl(el, earliest))) earliest = el;
      }
      return earliest;
    }
    function isInViewingSection(el, viewingAnchor, stopAnchor) {
      if (!viewingAnchor || !el) return false;
      if (!isAfterEl(viewingAnchor, el)) return false;
      if (stopAnchor && isAfterEl(stopAnchor, el)) return false;
      if (el.closest && el.closest('.sidebar, #sidebar, .right, #right, .right-col, .right-td, .board, [class*="static"], [id*="static"], [class*="banner"], [id*="banner"], [class*="promo"], [class*="honor"]')) return false;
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
        if (viewingAnchor && !isInViewingSection(row, viewingAnchor, stopAnchor)) continue;
        if (!isVis(row)) continue;
        var rRect = row.getBoundingClientRect();
        if (rRect.width < 150 || rRect.height < 28 || rRect.height > 220) continue;
        if (!row.querySelector('a, span[onclick], div[onclick], span[class], button')) continue;
        var rText = (row.innerText || '').trim();
        if (!rText || rText.length > 420 || !timerRegex.test(rText)) continue;
        var rLower = rText.toLowerCase();
        var rowClass = (row.className || '').toLowerCase();
        if (rLower.indexOf('статические ссылки') >= 0 || rLower.indexOf('static links') >= 0 || rLower.indexOf('подписаться на канал') >= 0 || rLower.indexOf('subscribe to') >= 0 || rLower.indexOf('поставить лайк') >= 0 || rLower.indexOf('просмотр видео') >= 0 || rLower.indexOf('watch the video') >= 0) continue;
        if (rLower.indexOf('подтвердить просмотр') >= 0 || rLower.indexOf('confirm viewing') >= 0 || rLower.indexOf('просмотрено') >= 0 || rLower.indexOf('задача выполнена') >= 0 || rLower.indexOf('task completed') >= 0 || rLower.indexOf('осталось') >= 0 || rLower.indexOf('left:') >= 0 || rLower.indexOf('отказаться') >= 0 || rLower.indexOf('refuse') >= 0 || rLower.indexOf('подождите') >= 0 || rLower.indexOf('please wait') >= 0 || rLower.indexOf('задание не завершено') >= 0 || rLower.indexOf('проверка') >= 0 || rLower.indexOf('выполняется') >= 0 || rowClass.indexOf('completed') >= 0 || rowClass.indexOf('success') >= 0) continue;
        if (rLower.indexOf('просмотр сайта') < 0 && rLower.indexOf('view website') < 0 && rLower.indexOf('view site') < 0 && rLower.indexOf('view the site') < 0) continue;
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
    function findBestSurfLink(row) {
      if (!row) return null;
      var candidates = row.querySelectorAll('a, span[onclick], div[onclick], button, span[class], div[class]');
      var subtitleEl = null;
      var allRowEls = row.querySelectorAll('span, div, a, p, small');
      for (var s = 0; s < allRowEls.length; s++) {
        var st = (allRowEls[s].innerText || allRowEls[s].textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
        if (st === 'просмотр сайта' || st === 'view website' || st === 'view site' || st === 'view the site') { subtitleEl = allRowEls[s]; break; }
      }
      var subtitleTop = subtitleEl ? subtitleEl.getBoundingClientRect().top : 999999;
      var best = null;
      var bestScore = -1;
      for (var a = 0; a < candidates.length; a++) {
        var cand = candidates[a];
        if (!isVis(cand)) continue;
        var ct = (cand.innerText || cand.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
        if (!ct || ct.length > 100) continue;
        if (ct.indexOf('жалоба') >= 0 || ct.indexOf('скрыть') >= 0 || ct === 'бан' || ct.indexOf('забан') >= 0 || ct.indexOf('complain') >= 0 || ct.indexOf('report') >= 0 || ct.indexOf('hide') >= 0 || ct.indexOf('cancel') >= 0 || ct.indexOf('инструкция') >= 0 || ct.indexOf('instruction') >= 0) continue;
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
        var isStartBtn = ct.indexOf('приступить к просмотру') >= 0 || ct.indexOf('начать просмотр') >= 0 || ct.indexOf('start viewing') >= 0 || ct.indexOf('перейти к просмотру') >= 0 || ct.indexOf('открыть сайт') >= 0;
        if (isStartBtn) score = 500;
        else if (cand.tagName === 'A' && !isSubtitle && (hrefAttr.indexOf('http') >= 0 || hrefAttr.indexOf('surf') >= 0 || hrefAttr.indexOf('serf') >= 0 || hrefAttr.indexOf('work-serf') >= 0 || hrefAttr.indexOf('go') >= 0 || onclickAttr.length > 0)) score = 115;
        else if (onclickAttr.indexOf('surf') >= 0 || onclickAttr.indexOf('serf') >= 0 || onclickAttr.indexOf('go-link') >= 0 || onclickAttr.indexOf('funcjs') >= 0 || onclickAttr.indexOf('view') >= 0) score = 100;
        else if (cand.tagName === 'A' && !isSubtitle && hrefAttr && hrefAttr !== '#') score = 85;
        else if (cand.tagName === 'A' && !isSubtitle) score = 75;
        else if (cand.hasAttribute('onclick') && !isSubtitle) score = 70;
        else if (cand.tagName === 'SPAN' && !isSubtitle && (clsAttr.indexOf('link') >= 0 || clsAttr.indexOf('serf') >= 0 || clsAttr.indexOf('title') >= 0 || clsAttr.indexOf('go') >= 0 || (cStyle && cStyle.cursor === 'pointer'))) score = 60;
        else if (cand.tagName === 'SPAN' && !isSubtitle && clsAttr.length > 0 && cand.children.length === 0 && ct.length >= 2) score = 40;
        if (!isStartBtn && isAboveSubtitle && score > 1) score += 200;
        if (score > bestScore) { bestScore = score; best = cand; }
      }
      return best;
    }
    """.trimIndent()

  val CHECK_SURF_ACTIVE_TASK_IN_PROGRESS =
    """
    (function() {
      try {
        ${surfSharedHelpersJs()}
        function scanActiveRoot(root, restrictToViewing) {
          if (!root) return null;
          var viewingAnchor = restrictToViewing ? findViewingSitesAnchor() : null;
          var stopAnchor = (restrictToViewing && viewingAnchor) ? findStopSectionAnchor(viewingAnchor) : null;
          var confirmNeedles = ['подтвердить просмотр', 'confirm viewing'];
          var els = root.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
          for (var i = 0; i < els.length; i++) {
            var el = els[i];
            var rawEl = (el.textContent || el.value || '');
            if (!rawEl || rawEl.length > 120) continue;
            var rawElLow = rawEl.toLowerCase();
            if (rawElLow.indexOf('подтвердить просмотр') < 0 && rawElLow.indexOf('confirm viewing') < 0) continue;
            if (restrictToViewing && viewingAnchor && !isInViewingSection(el, viewingAnchor, stopAnchor)) continue;
            if (!isVis(el)) continue;
            var t = (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (!t || t.length > 90) continue;
            for (var c = 0; c < confirmNeedles.length; c++) {
              if (t.indexOf(confirmNeedles[c]) >= 0) {
                var row = el.closest ? el.closest('tr, [id^="ads_"], [id^="ads-"], [id^="serf_"], [id^="start-serf"]') : null;
                return {
                  inProgress: true,
                  hasConfirm: true,
                  confirmEnabled: isEnabledVis(el),
                  activeRowId: (row && row.id) ? row.id : '',
                  activeText: t.slice(0, 60)
                };
              }
            }
          }
          var rowNodes = root.querySelectorAll('tr[id^="ads_"], tr[id^="ads-"], tr[id^="serf_"], tr[id^="start-serf"], div[id^="ads_"], div[id^="serf_"], table.work-serf tr, .work-serf tr');
          for (var r = 0; r < rowNodes.length; r++) {
            var rEl = rowNodes[r];
            if (!isVis(rEl)) continue;
            if (restrictToViewing && viewingAnchor && !isInViewingSection(rEl, viewingAnchor, stopAnchor)) continue;
            var rTxt = (rEl.innerText || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (!rTxt || rTxt.length > 420) continue;
            if (
              rTxt.indexOf('подождите') >= 0 ||
              rTxt.indexOf('осталось') >= 0 ||
              rTxt.indexOf('left:') >= 0 ||
              rTxt.indexOf('please wait') >= 0 ||
              rTxt.indexOf('sec left') >= 0 ||
              rTxt.indexOf('remaining') >= 0 ||
              rTxt.indexOf('отказаться') >= 0 ||
              rTxt.indexOf('refuse') >= 0 ||
              rTxt.indexOf('задание не завершено') >= 0 ||
              rTxt.indexOf('проверка') >= 0 ||
              rTxt.indexOf('выполняется') >= 0 ||
              rTxt.indexOf('приступить к просмотру') >= 0 ||
              rTxt.indexOf('начать просмотр') >= 0 ||
              rTxt.indexOf('start viewing') >= 0 ||
              /\b\d{1,2}:\d{2}\b/.test(rTxt)
            ) {
              return {
                inProgress: true,
                hasConfirm: false,
                confirmEnabled: false,
                isInlineStart: (rTxt.indexOf('приступить к просмотру') >= 0 || rTxt.indexOf('начать просмотр') >= 0 || rTxt.indexOf('start viewing') >= 0),
                activeRowId: rEl.id || '',
                activeText: rTxt.slice(0, 60)
              };
            }
            var timerEl = rEl.querySelector('[id*="timer"], [class*="timer"], [id*="countdown"], [class*="countdown"]');
            if (timerEl && isVis(timerEl)) {
              var timerTxt = (timerEl.innerText || timerEl.textContent || '').replace(/\s+/g, ' ').trim();
              if (/\d+/.test(timerTxt) && !/^\d+\s*(?:сек|sec)$/i.test(timerTxt)) {
                return {
                  inProgress: true,
                  hasConfirm: false,
                  confirmEnabled: false,
                  isInlineStart: false,
                  activeRowId: rEl.id || '',
                  activeText: timerTxt.slice(0, 60)
                };
              }
            }
          }
          return null;
        }
        var found = scanActiveRoot(document, true);
        if (!found) found = scanActiveRoot(document, false);
        if (!found) {
          var frames = document.querySelectorAll('iframe, frame');
          for (var f = 0; f < frames.length; f++) {
            try {
              var fDoc = frames[f].contentDocument || (frames[f].contentWindow && frames[f].contentWindow.document);
              found = scanActiveRoot(fDoc, false);
              if (found) break;
            } catch (_) {}
          }
        }
        if (found) return JSON.stringify(found);
        return JSON.stringify({ inProgress: false, hasConfirm: false, confirmEnabled: false, activeRowId: '', activeText: '' });
      } catch (e) {
        return JSON.stringify({ inProgress: false, hasConfirm: false, confirmEnabled: false, activeRowId: '', activeText: String(e) });
      }
    })();
    """.trimIndent()

  /**
   * Locates a Surfing task row link without clicking, scrolls it into view, stores
   * window.__avisoPendingSurfTask, and returns viewport coordinates for a single tap.
   */
  fun locateSurfTaskJs(
    targetRowId: String = "",
    skipKeys: List<String> = emptyList(),
    strictTargetOnly: Boolean = false,
  ): String {
    val safeTargetId = targetRowId.replace("'", "").replace("\"", "").trim()
    val skipArrayJson = org.json.JSONArray(skipKeys).toString()
    return """
      (function() {
        try {
          window.__avisoPendingSurfTask = null;
          ${surfSharedHelpersJs()}
          var targetRowId = '$safeTargetId';
          var strictTargetOnly = $strictTargetOnly;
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
          var ordered = [];
          if (targetRowId) {
            for (var i = 0; i < rows.length; i++) {
              if ((rows[i].id || '') === targetRowId) { ordered.push(rows[i]); break; }
            }
          }
          if (!strictTargetOnly) {
            for (var r = 0; r < rows.length; r++) {
              var candRow = rows[r];
              var cid = candRow.id || '';
              if (targetRowId && cid === targetRowId) continue;
              var bestPreview = findBestSurfLink(candRow);
              var cTitle = bestPreview ? (bestPreview.innerText || bestPreview.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 60) : '';
              if (isSkippedKey(cid, cTitle)) continue;
              ordered.push(candRow);
            }
          }
          var tRegex = /(?:^|[^\d])(\d+)\s*(?:сек(?![а-яёa-z0-9])|sec(?![а-яёa-z0-9]))/i;
          for (var k = 0; k < ordered.length; k++) {
            var row = ordered[k];
            var best = findBestSurfLink(row);
            if (best) {
              best.scrollIntoView({ behavior: 'instant', block: 'center' });
              window.__avisoPendingSurfTask = best;
              var rect = best.getBoundingClientRect();
              var mSec = (row.innerText || '').match(tRegex);
              return JSON.stringify({
                found: true,
                text: (best.innerText || best.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 60),
                href: best.getAttribute('href') || '',
                rowId: row.id || '',
                timerSec: (mSec && mSec[1]) ? parseInt(mSec[1], 10) : -1,
                centerX: rect.left + rect.width / 2,
                centerY: rect.top + rect.height / 2,
                vw: window.innerWidth || 0,
                vh: window.innerHeight || 0
              });
            }
          }
          return JSON.stringify({ found: false });
        } catch (e) {
          return JSON.stringify({ found: false, error: String(e) });
        }
      })();
    """.trimIndent()
  }

  val CLICK_LOCKED_SURF_TASK_ONCE =
    """
    (function() {
      try {
        var el = window.__avisoPendingSurfTask;
        window.__avisoPendingSurfTask = null;
        if (!el || (el.dataset && el.dataset.avisoSurfTaskClicked === '1')) {
          return 'not_found';
        }
        if (el.dataset) el.dataset.avisoSurfTaskClicked = '1';
        el.scrollIntoView({ behavior: 'instant', block: 'center' });
        if (typeof el.focus === 'function') el.focus();
        if (typeof el.click === 'function') {
          el.click();
        } else {
          el.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true }));
        }
        return 'clicked';
      } catch (e) {
        return 'error:' + String(e);
      }
    })();
    """.trimIndent()

  fun clickSurfInlineStartJs(activeRowId: String = ""): String {
    val safeId = activeRowId.replace("'", "").replace("\"", "").trim()
    return """
    (function() {
      try {
        ${surfSharedHelpersJs()}
        var viewingAnchor = findViewingSitesAnchor();
        var stopAnchor = findStopSectionAnchor(viewingAnchor);
        var needles = ['приступить к просмотру', 'начать просмотр', 'start viewing', 'перейти к просмотру', 'открыть сайт'];
        function findInlineInRoot(root, restrictToViewing) {
          if (!root) return null;
          var all = root.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
          for (var n = 0; n < needles.length; n++) {
            var needle = needles[n];
            for (var i = 0; i < all.length; i++) {
              var el = all[i];
              var rawEl = (el.textContent || el.value || '');
              if (!rawEl || rawEl.length > 80 || rawEl.toLowerCase().indexOf(needle) < 0) continue;
              if (restrictToViewing && viewingAnchor && !isInViewingSection(el, viewingAnchor, stopAnchor)) continue;
              if (!isEnabledVis(el)) continue;
              var t = (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
              if (!t || t.length > 56 || t.indexOf(needle) < 0) continue;
              if (el.querySelectorAll('button, a, span').length > 0 && el.tagName !== 'A' && el.tagName !== 'BUTTON') continue;
              return el;
            }
          }
          return null;
        }
        var rowId = '$safeId';
        var el = null;
        if (rowId) {
          var rowEl = document.getElementById(rowId);
          if (rowEl) el = findInlineInRoot(rowEl, false);
        }
        if (!el) el = findInlineInRoot(document, true);
        if (!el) el = findInlineInRoot(document, false);
        if (el) {
          var now = Date.now();
          var prevTs = Number((el.dataset && el.dataset.avisoSurfInlineTs) ? el.dataset.avisoSurfInlineTs : '0');
          if (prevTs > 0 && now - prevTs < 2500) return 'already_clicked';
          if (el.dataset) el.dataset.avisoSurfInlineTs = String(now);
          el.scrollIntoView({ behavior: 'instant', block: 'center' });
          if (typeof el.focus === 'function') el.focus();
          if (typeof el.click === 'function') {
            el.click();
          } else {
            el.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true }));
          }
          var txt = (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
          return 'clicked:' + txt;
        }
        return 'not_found';
      } catch (e) {
        return 'error:' + String(e);
      }
    })();
    """.trimIndent()
  }

  val CLICK_SURF_INLINE_START_SINGLE: String
    get() = clickSurfInlineStartJs("")

  /**
   * Locates the visibly rendered, ENABLED "Подтвердить просмотр" / "Confirm viewing" button
   * inside `activeRowId` (strictly excluding red cancel/report/hide icons), scrolls it into view,
   * and stores window.__avisoPendingSurfConfirm without clicking it.
   */
  fun locateSurfConfirmJs(activeRowId: String): String {
    val safeId = activeRowId.replace("'", "").replace("\"", "").trim()
    return """
      (function() {
        try {
          window.__avisoPendingSurfConfirm = null;
          ${surfSharedHelpersJs()}
          function isExcludedBtn(txt, el) {
            var cls = ((el && el.className) ? String(el.className) : '').toLowerCase();
            if (txt.indexOf('жалоба') >= 0 || txt.indexOf('скрыть') >= 0 || txt.indexOf('бан') >= 0 ||
                txt.indexOf('отмен') >= 0 || txt.indexOf('complain') >= 0 || txt.indexOf('report') >= 0 ||
                txt.indexOf('hide') >= 0 || txt.indexOf('cancel') >= 0 || txt.indexOf('delete') >= 0 ||
                txt.indexOf('инструкция') >= 0 || txt.indexOf('instruction') >= 0) return true;
            if (cls.indexOf('cancel') >= 0 || cls.indexOf('report') >= 0 || cls.indexOf('complain') >= 0 || cls.indexOf('del') >= 0) return true;
            return false;
          }
          function findConfirmInRoot(root, restrictToViewing) {
            if (!root) return null;
            var viewingAnchor = restrictToViewing ? findViewingSitesAnchor() : null;
            var stopAnchor = (restrictToViewing && viewingAnchor) ? findStopSectionAnchor(viewingAnchor) : null;
            var needles = ['подтвердить просмотр', 'confirm viewing'];
            var all = root.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
            var best = null;
            var bestScore = -1;
            for (var i = 0; i < all.length; i++) {
              var cand = all[i];
              var rawCand = (cand.textContent || cand.value || '');
              if (!rawCand || rawCand.length > 130) continue;
              var rawCandLow = rawCand.toLowerCase();
              if (rawCandLow.indexOf('подтвердить просмотр') < 0 && rawCandLow.indexOf('confirm viewing') < 0) continue;
              if (restrictToViewing && viewingAnchor && !isInViewingSection(cand, viewingAnchor, stopAnchor)) continue;
              if (!isEnabledVis(cand)) continue;
              var t = (cand.innerText || cand.textContent || cand.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
              if (!t || t.length > 100 || isExcludedBtn(t, cand)) continue;
              var hit = false;
              for (var n = 0; n < needles.length; n++) {
                if (t.indexOf(needles[n]) >= 0) { hit = true; break; }
              }
              if (!hit) continue;
              var hasMatchingChild = false;
              var children = cand.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
              for (var c = 0; c < children.length; c++) {
                var ch = children[c];
                if (!isEnabledVis(ch)) continue;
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
              if (score > bestScore) { bestScore = score; best = cand; }
            }
            return best;
          }
          var rowId = '$safeId';
          var target = null;
          var inFrame = false;
          if (rowId) {
            var rowEl = document.getElementById(rowId);
            if (rowEl) target = findConfirmInRoot(rowEl, false);
          }
          if (!target) target = findConfirmInRoot(document, true);
          if (!target) target = findConfirmInRoot(document, false);
          if (!target) {
            var frames = document.querySelectorAll('iframe, frame');
            for (var f = 0; f < frames.length; f++) {
              try {
                var fDoc = frames[f].contentDocument || (frames[f].contentWindow && frames[f].contentWindow.document);
                target = findConfirmInRoot(fDoc, false);
                if (target) { inFrame = true; break; }
              } catch (_) {}
            }
          }
          if (target) {
            target.scrollIntoView({ behavior: 'instant', block: 'center' });
            window.__avisoPendingSurfConfirm = target;
            var rect = target.getBoundingClientRect();
            return JSON.stringify({
              found: true,
              enabled: true,
              inFrame: inFrame,
              text: (target.innerText || target.textContent || target.value || '').replace(/\s+/g, ' ').trim(),
              centerX: rect.left + rect.width / 2,
              centerY: rect.top + rect.height / 2,
              vw: window.innerWidth || 0,
              vh: window.innerHeight || 0
            });
          }
          return JSON.stringify({ found: false, enabled: false, inFrame: false, text: '', centerX: 0, centerY: 0, vw: 0, vh: 0 });
        } catch (e) {
          return JSON.stringify({ found: false, enabled: false, inFrame: false, text: String(e), centerX: 0, centerY: 0, vw: 0, vh: 0 });
        }
      })();
    """.trimIndent()
  }

  val CLICK_LOCKED_SURF_CONFIRM_ONCE =
    """
    (function() {
      try {
        var target = window.__avisoPendingSurfConfirm;
        window.__avisoPendingSurfConfirm = null;
        if (!target || (target.dataset && target.dataset.avisoSurfConfirmClicked === '1')) {
          return JSON.stringify({ clicked: false, text: '' });
        }
        if (target.dataset) target.dataset.avisoSurfConfirmClicked = '1';
        target.scrollIntoView({ behavior: 'instant', block: 'center' });
        if (typeof target.focus === 'function') target.focus();
        if (typeof target.click === 'function') {
          target.click();
        } else {
          target.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true }));
        }
        return JSON.stringify({
          clicked: true,
          text: (target.innerText || target.textContent || target.value || '').replace(/\s+/g, ' ').trim()
        });
      } catch (e) {
        return JSON.stringify({ clicked: false, text: String(e) });
      }
    })();
    """.trimIndent()

  val MARK_LOCKED_SURF_CONFIRM_CLICKED =
    """
    (function() {
      try {
        var target = window.__avisoPendingSurfConfirm;
        window.__avisoPendingSurfConfirm = null;
        if (target && target.dataset) target.dataset.avisoSurfConfirmClicked = '1';
        return 'marked';
      } catch (e) {
        return 'error';
      }
    })();
    """.trimIndent()

  /**
   * Single-pass combined Surfing scanner (<15ms) returning page status, orphan confirm,
   * active task state, unskipped task rows, and pre-locked first task target.
   */
  fun scanSurfCombinedJs(skipKeys: List<String> = emptyList()): String {
    val skipArrayJson = org.json.JSONArray(skipKeys).toString()
    return """
      (function() {
        try {
          window.__avisoPendingSurfTask = null;
          window.__avisoPendingSurfConfirm = null;
          ${surfSharedHelpersJs()}
          var skipKeys = $skipArrayJson;
          function isSkippedKey(id, title) {
            for (var s = 0; s < skipKeys.length; s++) {
              var k = skipKeys[s];
              if (!k) continue;
              if ((id && k === id) || (title && k === title)) return true;
            }
            return false;
          }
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
          var hasTaskCompleted = bodyLower.indexOf('задача выполнена') >= 0 || bodyLower.indexOf('task completed') >= 0;

          // Priority 1: Orphan Confirm
          var hasOrphanConfirm = false;
          var confirmEnabled = false;
          var confirmInFrame = false;
          var confirmRowId = '';
          var confirmText = '';
          var confirmCx = 0, confirmCy = 0, confirmVw = 0, confirmVh = 0;
          var orphanBtn = null;
          function findConfirmRoot(root, restrictToViewing) {
            if (!root) return null;
            var allBtns = root.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
            for (var i = 0; i < allBtns.length; i++) {
              var cand = allBtns[i];
              var raw = (cand.textContent || cand.value || '');
              if (!raw || raw.length > 120) continue;
              var rawLow = raw.replace(/\s+/g, ' ').trim().toLowerCase();
              if (rawLow.indexOf('подтвердить просмотр') < 0 && rawLow.indexOf('confirm viewing') < 0) continue;
              if (restrictToViewing && viewingAnchor && !isInViewingSection(cand, viewingAnchor, stopAnchor)) continue;
              if (!isVis(cand)) continue;
              var t = (cand.innerText || cand.textContent || cand.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
              if (t.length <= 80 && (t.indexOf('подтвердить просмотр') >= 0 || t.indexOf('confirm viewing') >= 0)) {
                var hasChild = false;
                var ch = cand.querySelectorAll('button, a, input[type="button"], input[type="submit"], [role="button"], span, div');
                for (var c = 0; c < ch.length; c++) {
                  var ct = (ch[c].textContent || ch[c].value || '').toLowerCase();
                  if ((ct.indexOf('подтвердить просмотр') >= 0 || ct.indexOf('confirm viewing') >= 0) && isVis(ch[c])) { hasChild = true; break; }
                }
                if (!hasChild) return cand;
              }
            }
            return null;
          }
          if (viewingAnchor) orphanBtn = findConfirmRoot(document, true);
          if (!orphanBtn) orphanBtn = findConfirmRoot(document, false);
          if (orphanBtn) {
            hasOrphanConfirm = true;
            confirmEnabled = isEnabledVis(orphanBtn);
            confirmText = (orphanBtn.innerText || orphanBtn.textContent || orphanBtn.value || '').replace(/\s+/g, ' ').trim();
            var cr = orphanBtn.closest ? orphanBtn.closest('tr, [id^="ads_"], [id^="ads-"], [id^="serf_"], [id^="start-serf"]') : null;
            confirmRowId = (cr && cr.id) ? cr.id : '';
            if (confirmEnabled) {
              window.__avisoPendingSurfConfirm = orphanBtn;
              var cRect = orphanBtn.getBoundingClientRect();
              confirmCx = cRect.left + cRect.width / 2;
              confirmCy = cRect.top + cRect.height / 2;
              confirmVw = window.innerWidth || 0;
              confirmVh = window.innerHeight || 0;
            }
          }

          // Priority 2: Already-Active Surfing Row
          var hasActiveTask = false;
          var activeRowId = '';
          var activeIsInlineStart = false;
          var activeText = '';
          var rowNodes = document.querySelectorAll('tr[id^="ads_"], tr[id^="ads-"], tr[id^="serf_"], tr[id^="start-serf"], div[id^="ads_"], div[id^="serf_"], table.work-serf tr, .work-serf tr');
          for (var r = 0; r < rowNodes.length; r++) {
            var rEl = rowNodes[r];
            if (!isVis(rEl)) continue;
            if (viewingAnchor && !isInViewingSection(rEl, viewingAnchor, stopAnchor)) continue;
            var rTxt = (rEl.innerText || '').replace(/\s+/g, ' ').trim().toLowerCase();
            if (!rTxt || rTxt.length > 420) continue;
            if (
              rTxt.indexOf('подождите') >= 0 || rTxt.indexOf('осталось') >= 0 || rTxt.indexOf('left:') >= 0 ||
              rTxt.indexOf('please wait') >= 0 || rTxt.indexOf('sec left') >= 0 || rTxt.indexOf('remaining') >= 0 ||
              rTxt.indexOf('отказаться') >= 0 || rTxt.indexOf('refuse') >= 0 || rTxt.indexOf('задание не завершено') >= 0 ||
              rTxt.indexOf('проверка') >= 0 || rTxt.indexOf('выполняется') >= 0 || rTxt.indexOf('приступить к просмотру') >= 0 ||
              rTxt.indexOf('начать просмотр') >= 0 || rTxt.indexOf('start viewing') >= 0 || /\b\d{1,2}:\d{2}\b/.test(rTxt)
            ) {
              hasActiveTask = true;
              activeRowId = rEl.id || '';
              activeIsInlineStart = rTxt.indexOf('приступить к просмотру') >= 0 || rTxt.indexOf('начать просмотр') >= 0 || rTxt.indexOf('start viewing') >= 0;
              activeText = rTxt.slice(0, 60);
              break;
            }
          }

          // Priority 3: Task rows under Просмотр сайтов
          var candidateRows = collectSurfRows();
          var hasViewingSitesSection = !!viewingAnchor || candidateRows.length > 0;
          var rowsMeta = [];
          var tRegex = /(?:^|[^\d])(\d+)\s*(?:сек(?![а-яёa-z0-9])|sec(?![а-яёa-z0-9]))/i;
          var firstTaskFound = false;
          var firstTaskCx = 0, firstTaskCy = 0, firstTaskVw = 0, firstTaskVh = 0;
          var firstTaskText = '';
          var firstTaskRowId = '';
          var firstTaskSec = -1;
          for (var m = 0; m < candidateRows.length; m++) {
            var cRow = candidateRows[m];
            var bestLink = findBestSurfLink(cRow);
            var title = bestLink ? (bestLink.innerText || bestLink.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 60)
                                 : (cRow.innerText || '').replace(/\s+/g, ' ').trim().slice(0, 60);
            var mSec = (cRow.innerText || '').match(tRegex);
            var secVal = (mSec && mSec[1]) ? parseInt(mSec[1], 10) : -1;
            var rid = cRow.id || '';
            if (rowsMeta.length < 15) {
              rowsMeta.push({ rowId: rid, title: title, timerSec: secVal });
            }
            if (!firstTaskFound && !hasOrphanConfirm && !hasActiveTask && bestLink && !isSkippedKey(rid, title)) {
              window.__avisoPendingSurfTask = bestLink;
              var lRect = bestLink.getBoundingClientRect();
              firstTaskFound = true;
              firstTaskText = title;
              firstTaskRowId = rid;
              firstTaskSec = secVal;
              firstTaskCx = lRect.left + lRect.width / 2;
              firstTaskCy = lRect.top + lRect.height / 2;
              firstTaskVw = window.innerWidth || 0;
              firstTaskVh = window.innerHeight || 0;
            }
          }

          return JSON.stringify({
            url: window.location.href || '',
            readyState: document.readyState || 'complete',
            isLoginPage: isLoginPage,
            is404: is404,
            isTasksSurfPage: isTasksSurfPage,
            hasViewingSitesSection: hasViewingSitesSection,
            hasOrphanConfirm: hasOrphanConfirm,
            confirmEnabled: confirmEnabled,
            confirmInFrame: confirmInFrame,
            confirmRowId: confirmRowId,
            confirmText: confirmText,
            confirmCenterX: confirmCx,
            confirmCenterY: confirmCy,
            confirmVw: confirmVw,
            confirmVh: confirmVh,
            hasActiveTask: hasActiveTask,
            activeRowId: activeRowId,
            activeIsInlineStart: activeIsInlineStart,
            activeText: activeText,
            hasTaskCompleted: hasTaskCompleted,
            tasksCount: candidateRows.length,
            firstTaskTimerSec: rowsMeta.length > 0 ? rowsMeta[0].timerSec : -1,
            firstRowId: rowsMeta.length > 0 ? rowsMeta[0].rowId : '',
            firstTaskFound: firstTaskFound,
            firstTaskRowId: firstTaskRowId,
            firstTaskText: firstTaskText,
            firstTaskSec: firstTaskSec,
            firstTaskCenterX: firstTaskCx,
            firstTaskCenterY: firstTaskCy,
            firstTaskVw: firstTaskVw,
            firstTaskVh: firstTaskVh,
            rows: rowsMeta,
            balanceRub: balanceRub
          });
        } catch (e) {
          return JSON.stringify({ error: String(e) });
        }
      })();
    """.trimIndent()
  }
}

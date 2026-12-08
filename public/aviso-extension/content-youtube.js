// Pure Vanilla JS YouTube Playback-Gated Verification & Auto-Ad-Skipper

(function initYouTubeAutomation() {
  if (window.__avisoYoutubeLoaded) return;
  window.__avisoYoutubeLoaded = true;

  let keepAlivePort = null;
  let lastSeenTime = -1;
  let lastMovementAt = Date.now();
  let pauseStartAt = null;
  let lastPlayClickAt = 0;
  let lastSkipClickAt = 0;
  let blockAdRedirects = true;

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

  function isVisible(el) {
    if (!el || !el.getBoundingClientRect) return false;
    const rect = el.getBoundingClientRect();
    if (rect.width <= 1 || rect.height <= 1) return false;
    const st = window.getComputedStyle(el);
    return st.display !== 'none' && st.visibility !== 'hidden' && st.opacity !== '0';
  }

  function dispatchTap(el) {
    if (!el) return false;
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
        if (evName === 'click' && typeof el.click === 'function') el.click();
      }
    });
    return true;
  }

  // Block accidental clicks on advertiser external redirect links while automation runs
  document.addEventListener(
    'click',
    function (e) {
      if (!blockAdRedirects) return;
      const target = e.target;
      if (!target || !target.closest) return;
      const adLink = target.closest(
        '.ytp-ad-visit-advertiser-button, ytd-ad-slot-renderer a, .ytp-ad-button-link, a[href*="googleadservices.com"], a[href*="doubleclick.net"]'
      );
      if (adLink) {
        e.preventDefault();
        e.stopPropagation();
      }
    },
    true
  );

  function detectAdPlaying() {
    if (
      document.querySelector(
        '.html5-video-player.ad-showing, .html5-video-player.ad-interrupting, .ytp-ad-player-overlay, .ytp-ad-preview-container'
      )
    ) {
      return true;
    }
    const badges = document.querySelectorAll('span, div');
    for (let i = 0; i < badges.length; i += 1) {
      const txt = (badges[i].innerText || '').trim();
      if ((txt === 'Sponsored' || txt === 'Реклама') && isVisible(badges[i])) {
        return true;
      }
    }
    return false;
  }

  function trySkipAd() {
    const now = Date.now();
    if (now - lastSkipClickAt < 450) return false;
    const selectors = [
      '.ytp-skip-ad-button',
      '.ytp-ad-skip-button',
      '.ytp-ad-skip-button-modern',
      '.ytp-ad-skip-button-container button',
      'button[id^="skip-button"]',
    ];
    for (let i = 0; i < selectors.length; i += 1) {
      const btn = document.querySelector(selectors[i]);
      if (btn && isVisible(btn)) {
        lastSkipClickAt = now;
        dispatchTap(btn);
        return true;
      }
    }
    const allBtns = document.querySelectorAll('button, div[role="button"]');
    for (let j = 0; j < allBtns.length; j += 1) {
      const txt = (allBtns[j].innerText || '').trim();
      if (/^(skip|skip ad|skip ads|пропустить|пропустить рекламу)$/i.test(txt) && isVisible(allBtns[j])) {
        lastSkipClickAt = now;
        dispatchTap(allBtns[j]);
        return true;
      }
    }
    return false;
  }

  function clickPlayOverlay() {
    const now = Date.now();
    if (now - lastPlayClickAt < 1100) return false;
    lastPlayClickAt = now;

    const candidates = [
      document.querySelector('.ytp-large-play-button'),
      document.querySelector('.ytp-play-button[aria-label*="Play" i]'),
      document.querySelector('button[aria-label*="Play" i]'),
      document.querySelector('button[aria-label*="Смотреть" i]'),
      document.querySelector('#movie_player'),
      document.querySelector('video'),
    ];
    for (let i = 0; i < candidates.length; i += 1) {
      if (candidates[i] && isVisible(candidates[i])) {
        dispatchTap(candidates[i]);
        return true;
      }
    }
    return false;
  }

  function runPlaybackCheck() {
    const video = document.querySelector('video');
    const isAd = detectAdPlaying();

    if (isAd) {
      trySkipAd();
      if (video) {
        video.muted = true;
        if (video.paused) {
          video.play().catch(function () {});
        }
      }
      pauseStartAt = null;
      sendTick({
        state: 'AD',
        isAd: true,
        isPaused: false,
        isPlaying: false,
        currentTime: video ? video.currentTime : 0,
      });
      return;
    }

    const currentTime = video && typeof video.currentTime === 'number' ? video.currentTime : 0;
    const now = Date.now();

    if (lastSeenTime < 0 || Math.abs(currentTime - lastSeenTime) >= 0.05) {
      if (currentTime > 0 || (video && !video.paused)) {
        lastMovementAt = now;
      }
    }
    const stalledMs = now - lastMovementAt;
    const isPausedOrStalled =
      !video ||
      video.paused ||
      video.ended ||
      video.readyState < 2 ||
      (stalledMs >= 800 && currentTime <= lastSeenTime + 0.02);

    if (isPausedOrStalled) {
      if (!pauseStartAt) {
        pauseStartAt = now;
      }
      if (video) {
        video.muted = true;
        video.play().catch(function () {});
      }
      // Wait ~600ms before firing physical click on Play / Center to avoid double-toggling
      if (now - pauseStartAt >= 600) {
        clickPlayOverlay();
      }
      lastSeenTime = currentTime;
      sendTick({
        state: 'PAUSED',
        isAd: false,
        isPaused: true,
        isPlaying: false,
        currentTime: currentTime,
      });
      return;
    }

    pauseStartAt = null;
    lastSeenTime = currentTime;
    sendTick({
      state: 'PLAYING',
      isAd: false,
      isPaused: false,
      isPlaying: true,
      currentTime: currentTime,
    });
  }

  function sendTick(payload) {
    try {
      chrome.runtime.sendMessage({
        type: 'YT_PLAYBACK_TICK',
        url: window.location.href,
        state: payload.state,
        isAd: payload.isAd,
        isPaused: payload.isPaused,
        isPlaying: payload.isPlaying,
        currentTime: payload.currentTime,
      });
    } catch (_e) {}
  }

  setInterval(runPlaybackCheck, 400);

  chrome.runtime.onMessage.addListener(function (msg, _sender, sendResponse) {
    if (!msg || typeof msg !== 'object') return false;
    if (msg.type === 'YT_CLICK_LIKE') {
      const likeSelectors = [
        'like-button-view-model button',
        '#segmented-like-button button',
        'button[aria-label*="like this video" i]',
        'button[aria-label*="Нравится" i]',
      ];
      for (let i = 0; i < likeSelectors.length; i += 1) {
        const btn = document.querySelector(likeSelectors[i]);
        if (btn && isVisible(btn)) {
          const pressed = btn.getAttribute('aria-pressed') === 'true';
          if (!pressed) {
            dispatchTap(btn);
          }
          sendResponse({ liked: true, alreadyLiked: pressed });
          return true;
        }
      }
      sendResponse({ liked: false });
      return true;
    }
    return false;
  });
})();

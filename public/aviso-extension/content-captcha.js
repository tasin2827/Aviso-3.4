// Pure Vanilla JS Captcha Detector (polls every 1.5s when automation is active)

(function initCaptchaWatcher() {
  if (window.__avisoCaptchaLoaded) return;
  window.__avisoCaptchaLoaded = true;

  let activeFlag = false;
  let lastCaptchaDetected = false;
  let keepAlivePort = null;

  function connectKeepAlive() {
    try {
      keepAlivePort = chrome.runtime.connect({ name: 'keepAlive' });
      keepAlivePort.onDisconnect.addListener(function () {
        keepAlivePort = null;
        if (activeFlag) {
          setTimeout(connectKeepAlive, 2000);
        }
      });
    } catch (_e) {
      keepAlivePort = null;
    }
  }

  function refreshRunningFlag() {
    try {
      chrome.storage.local.get(['aviso_running'], function (res) {
        activeFlag = Boolean(res && res.aviso_running);
        if (activeFlag && !keepAlivePort) {
          connectKeepAlive();
        }
      });
    } catch (_e) {}
  }

  function isElementVisible(el) {
    if (!el || !el.getBoundingClientRect) return false;
    const rect = el.getBoundingClientRect();
    if (rect.width <= 4 || rect.height <= 4) return false;
    let cur = el;
    while (cur && cur.nodeType === 1) {
      const style = window.getComputedStyle(cur);
      if (style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0') {
        return false;
      }
      cur = cur.parentElement;
    }
    return true;
  }

  function detectCaptchaOnPage() {
    // 1. Genuine visible captcha challenge iframes & containers (exclude invisible v3 anchors)
    const selectors = [
      'iframe[src*="recaptcha/api2/bframe"]',
      'iframe[src*="hcaptcha.com"]',
      'iframe[src*="challenges.cloudflare.com"]',
      'iframe[src*="smartcaptcha"]',
      '.cf-turnstile',
      '.smart-captcha',
      'img[src*="captcha" i]',
      'img[alt*="captcha" i]',
    ];

    for (let i = 0; i < selectors.length; i += 1) {
      const nodes = document.querySelectorAll(selectors[i]);
      for (let j = 0; j < nodes.length; j += 1) {
        if (isElementVisible(nodes[j])) {
          return 'Widget: ' + selectors[i];
        }
      }
    }

    // 2. Explicit captcha phrases ONLY (never match generic "подтвердите" / "подтвердите просмотр")
    const bodyText = (document.body && document.body.innerText ? document.body.innerText : '')
      .replace(/\s+/g, ' ')
      .toLowerCase();
    const captchaTextMarkers = [
      'подтвердите, что вы не робот',
      'я не робот',
      'введите код с картинки',
      'введите символы с картинки',
      "i'm not a robot",
      'verify you are human',
      'just a moment',
    ];
    for (let k = 0; k < captchaTextMarkers.length; k += 1) {
      if (bodyText.indexOf(captchaTextMarkers[k]) !== -1) {
        return 'Text: ' + captchaTextMarkers[k];
      }
    }

    return null;
  }

  let consecutiveDetects = 0;

  refreshRunningFlag();
  try {
    chrome.storage.onChanged.addListener(function (changes) {
      if (changes && changes.aviso_running) {
        activeFlag = Boolean(changes.aviso_running.newValue);
        if (!activeFlag) {
          lastCaptchaDetected = false;
          consecutiveDetects = 0;
        }
      }
    });
  } catch (_e) {}

  setInterval(function () {
    if (!activeFlag) {
      consecutiveDetects = 0;
      return;
    }
    const reason = detectCaptchaOnPage();
    if (reason) {
      consecutiveDetects += 1;
      if (consecutiveDetects >= 2 && !lastCaptchaDetected) {
        lastCaptchaDetected = true;
        try {
          chrome.runtime.sendMessage({
            type: 'CAPTCHA_DETECTED',
            reason: reason,
            url: window.location.href,
          });
        } catch (_e) {}
      }
    } else {
      consecutiveDetects = 0;
      if (lastCaptchaDetected) {
        lastCaptchaDetected = false;
        try {
          chrome.runtime.sendMessage({
            type: 'CAPTCHA_CLEARED',
            url: window.location.href,
          });
        } catch (_e) {}
      }
    }
  }, 800);
})();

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
    if (!el) return false;
    const rect = el.getBoundingClientRect();
    if (rect.width <= 0 || rect.height <= 0) return false;
    const style = window.getComputedStyle(el);
    return style.display !== 'none' && style.visibility !== 'hidden' && style.opacity !== '0';
  }

  function detectCaptchaOnPage() {
    // 1. Google reCAPTCHA / hCaptcha / Cloudflare Turnstile / Yandex SmartCaptcha iframes & widgets
    const selectors = [
      'iframe[src*="recaptcha"]',
      'iframe[src*="hcaptcha.com"]',
      'iframe[src*="challenges.cloudflare.com"]',
      'iframe[src*="smartcaptcha"]',
      'iframe[title*="reCAPTCHA" i]',
      'iframe[title*="hCaptcha" i]',
      '.g-recaptcha',
      '.h-captcha',
      '.cf-turnstile',
      '.smart-captcha',
      'img[src*="captcha" i]',
      'img[alt*="captcha" i]',
      'input[name*="captcha" i]',
    ];

    for (let i = 0; i < selectors.length; i += 1) {
      const nodes = document.querySelectorAll(selectors[i]);
      for (let j = 0; j < nodes.length; j += 1) {
        if (isElementVisible(nodes[j])) {
          return 'Widget: ' + selectors[i];
        }
      }
    }

    // 2. Russian / English image captcha verification modals on Aviso or surf sites
    const bodyText = (document.body && document.body.innerText ? document.body.innerText : '').toLowerCase();
    const captchaTextMarkers = [
      'подтвердите, что вы не робот',
      'введите символы с картинки',
      'выберите все изображения',
      'verify you are human',
      'checking your browser',
      'проверка безопасности',
      'решите капчу',
    ];
    for (let k = 0; k < captchaTextMarkers.length; k += 1) {
      if (bodyText.indexOf(captchaTextMarkers[k]) !== -1) {
        return 'Text: ' + captchaTextMarkers[k];
      }
    }

    return null;
  }

  refreshRunningFlag();
  try {
    chrome.storage.onChanged.addListener(function (changes) {
      if (changes && changes.aviso_running) {
        activeFlag = Boolean(changes.aviso_running.newValue);
        if (!activeFlag) {
          lastCaptchaDetected = false;
        }
      }
    });
  } catch (_e) {}

  setInterval(function () {
    if (!activeFlag) return;
    const reason = detectCaptchaOnPage();
    if (reason && !lastCaptchaDetected) {
      lastCaptchaDetected = true;
      try {
        chrome.runtime.sendMessage({
          type: 'CAPTCHA_DETECTED',
          reason: reason,
          url: window.location.href,
        });
      } catch (_e) {}
    } else if (!reason && lastCaptchaDetected) {
      lastCaptchaDetected = false;
      try {
        chrome.runtime.sendMessage({
          type: 'CAPTCHA_CLEARED',
          url: window.location.href,
        });
      } catch (_e) {}
    }
  }, 1500);
})();

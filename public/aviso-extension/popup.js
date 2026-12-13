// Pure Vanilla JS Popup Controller for Aviso Pro Extension

(function initPopup() {
  const CFG = window.AVISO_EXT_CONFIG;

  const els = {
    planBadge: document.getElementById('planBadge'),
    openFullTabBtn: document.getElementById('openFullTabBtn'),
    logoutBtn: document.getElementById('logoutBtn'),
    configWarning: document.getElementById('configWarning'),
    captchaBanner: document.getElementById('captchaBanner'),
    resumeCaptchaBtn: document.getElementById('resumeCaptchaBtn'),

    // Auth Elements
    authSection: document.getElementById('authSection'),
    tabLoginBtn: document.getElementById('tabLoginBtn'),
    tabSignupBtn: document.getElementById('tabSignupBtn'),
    authHeading: document.getElementById('authHeading'),
    authSubtitle: document.getElementById('authSubtitle'),
    loginForm: document.getElementById('loginForm'),
    loginEmail: document.getElementById('loginEmail'),
    loginPassword: document.getElementById('loginPassword'),
    toggleLoginPassBtn: document.getElementById('toggleLoginPassBtn'),
    forgotPassBtn: document.getElementById('forgotPassBtn'),
    authError: document.getElementById('authError'),
    authSuccess: document.getElementById('authSuccess'),
    loginSubmitBtn: document.getElementById('loginSubmitBtn'),
    signupForm: document.getElementById('signupForm'),
    signupEmail: document.getElementById('signupEmail'),
    signupPassword: document.getElementById('signupPassword'),
    toggleSignupPassBtn: document.getElementById('toggleSignupPassBtn'),
    signupConfirmPassword: document.getElementById('signupConfirmPassword'),
    toggleSignupConfirmPassBtn: document.getElementById('toggleSignupConfirmPassBtn'),
    signupError: document.getElementById('signupError'),
    signupSubmitBtn: document.getElementById('signupSubmitBtn'),

    // Subscription, Trial & Dynamic Packages Elements
    subscriptionSection: document.getElementById('subscriptionSection'),
    subUserEmailText: document.getElementById('subUserEmailText'),
    subRefreshBtn: document.getElementById('subRefreshBtn'),
    subToast: document.getElementById('subToast'),
    paymentStatusCard: document.getElementById('paymentStatusCard'),
    paymentStatusTitle: document.getElementById('paymentStatusTitle'),
    paymentStatusPill: document.getElementById('paymentStatusPill'),
    paymentStatusDetails: document.getElementById('paymentStatusDetails'),
    checkApprovalNowBtn: document.getElementById('checkApprovalNowBtn'),
    trialCard: document.getElementById('trialCard'),
    trialDeviceBadge: document.getElementById('trialDeviceBadge'),
    trialStatusNote: document.getElementById('trialStatusNote'),
    claimTrialBtn: document.getElementById('claimTrialBtn'),
    refreshPackagesBtn: document.getElementById('refreshPackagesBtn'),
    packagesSyncHint: document.getElementById('packagesSyncHint'),
    packagesContainer: document.getElementById('packagesContainer'),

    // Main Automation Dashboard Elements
    mainSection: document.getElementById('mainSection'),
    userEmailText: document.getElementById('userEmailText'),
    expiryText: document.getElementById('expiryText'),
    refreshLicenseBtn: document.getElementById('refreshLicenseBtn'),
    liveStatusPill: document.getElementById('liveStatusPill'),
    liveStatusDot: document.getElementById('liveStatusDot'),
    liveStatusLabel: document.getElementById('liveStatusLabel'),
    popupRingProgress: document.getElementById('popupRingProgress'),
    popupRingSec: document.getElementById('popupRingSec'),
    countdownText: document.getElementById('countdownText'),
    taskCaption: document.getElementById('taskCaption'),
    progressBar: document.getElementById('progressBar'),
    ytCountVal: document.getElementById('ytCountVal'),
    surfCountVal: document.getElementById('surfCountVal'),
    balanceVal: document.getElementById('balanceVal'),
    hourSelect: document.getElementById('hourSelect'),
    sessionRemainingLabel: document.getElementById('sessionRemainingLabel'),
    toggleYtBtn: document.getElementById('toggleYtBtn'),
    toggleSurfBtn: document.getElementById('toggleSurfBtn'),
    startBtn: document.getElementById('startBtn'),
    stopHoldBtn: document.getElementById('stopHoldBtn'),
    stopHoldFill: document.getElementById('stopHoldFill'),
    stopHoldLabel: document.getElementById('stopHoldLabel'),
    proxyModeSelect: document.getElementById('proxyModeSelect'),
    nordPanel: document.getElementById('nordPanel'),
    nordCountrySelect: document.getElementById('nordCountrySelect'),
    nordUserInput: document.getElementById('nordUserInput'),
    nordPassInput: document.getElementById('nordPassInput'),
    manualProxyPanel: document.getElementById('manualProxyPanel'),
    manualTypeSelect: document.getElementById('manualTypeSelect'),
    manualHostInput: document.getElementById('manualHostInput'),
    manualPortInput: document.getElementById('manualPortInput'),
    manualUserInput: document.getElementById('manualUserInput'),
    manualPassInput: document.getElementById('manualPassInput'),
    applyProxyBtn: document.getElementById('applyProxyBtn'),
    volumeSlider: document.getElementById('volumeSlider'),
    volumePct: document.getElementById('volumePct'),
    testSoundBtn: document.getElementById('testSoundBtn'),
    logsBox: document.getElementById('logsBox'),

    // Buy Modal Elements
    buyModal: document.getElementById('buyModal'),
    buyModalTitle: document.getElementById('buyModalTitle'),
    buyModalPrice: document.getElementById('buyModalPrice'),
    closeBuyModalBtn: document.getElementById('closeBuyModalBtn'),
    methodNagadBtn: document.getElementById('methodNagadBtn'),
    methodBkashBtn: document.getElementById('methodBkashBtn'),
    methodBinanceBtn: document.getElementById('methodBinanceBtn'),
    receiverLabel: document.getElementById('receiverLabel'),
    receiverNumberText: document.getElementById('receiverNumberText'),
    copyReceiverBtn: document.getElementById('copyReceiverBtn'),
    paymentForm: document.getElementById('paymentForm'),
    mobileMoneyFields: document.getElementById('mobileMoneyFields'),
    senderNumberInput: document.getElementById('senderNumberInput'),
    trxIdInput: document.getElementById('trxIdInput'),
    binanceFields: document.getElementById('binanceFields'),
    senderBinanceIdInput: document.getElementById('senderBinanceIdInput'),
    binanceFileInput: document.getElementById('binanceFileInput'),
    uploadLabelText: document.getElementById('uploadLabelText'),
    screenshotPreviewImg: document.getElementById('screenshotPreviewImg'),
    buyModalError: document.getElementById('buyModalError'),
    submitPaymentBtn: document.getElementById('submitPaymentBtn'),
  };

  let currentAuth = null;
  let currentSettings = {};
  let currentRuntime = {};
  let packagesState = null;
  let packagesLoading = false;
  let lastPackagesSignature = '';
  let holdInterval = null;
  let holdStartAt = 0;
  let pendingApprovalInterval = null;
  let trialRecheckTimer = null;
  let activeBuyPkg = null;
  let activePayMethod = 'Nagad';
  let selectedScreenshotBase64 = '';
  let pendingBuyPkgId = new URLSearchParams(window.location.search).get('buy') || '';

  // Connect keepAlive port while popup is open
  try {
    chrome.runtime.connect({ name: 'keepAlive' });
  } catch (_e) {}

  function sendMsg(payload) {
    return new Promise(function (resolve) {
      chrome.runtime.sendMessage(payload, function (resp) {
        if (chrome.runtime.lastError) {
          resolve({});
          return;
        }
        resolve(resp || {});
      });
    });
  }

  function isFullTabMode() {
    const params = new URLSearchParams(window.location.search);
    return params.get('full') === '1' || window.innerWidth >= 450;
  }

  function formatPkgPrice(pkg) {
    const bdt = Math.round(Number(pkg.priceBdt || 0));
    const usd = Number(pkg.priceUsd || bdt / 125).toFixed(2);
    const cents = Math.round(Number(pkg.usdCents || Number(usd) * 100));
    return bdt + ' \u09F3 \u2022 $' + usd + ' (' + cents + ' Cents)';
  }

  function formatRemainingMs(ms) {
    if (!ms || ms <= 0) return 'Expired';
    const sec = Math.floor(ms / 1000);
    const d = Math.floor(sec / 86400);
    const h = Math.floor((sec % 86400) / 3600);
    const m = Math.floor((sec % 3600) / 60);
    return (d > 0 ? d + 'd ' : '') + h + 'h ' + m + 'm left';
  }

  function showSubToast(msg, kind) {
    if (!els.subToast) return;
    if (!msg) {
      els.subToast.className = 'alert hidden';
      els.subToast.textContent = '';
      return;
    }
    els.subToast.className =
      kind === 'error' ? 'alert alert-danger' : kind === 'warn' ? 'alert alert-warn' : 'alert alert-ok';
    els.subToast.textContent = msg;
  }

  function switchAuthTab(mode) {
    const isSignup = mode === 'signup';
    els.tabLoginBtn.classList.toggle('active', !isSignup);
    els.tabSignupBtn.classList.toggle('active', isSignup);
    els.loginForm.classList.toggle('hidden', isSignup);
    els.signupForm.classList.toggle('hidden', !isSignup);
    els.authError.classList.add('hidden');
    els.authSuccess.classList.add('hidden');
    els.signupError.classList.add('hidden');
    els.authHeading.textContent = isSignup ? 'Create Extension Account' : 'Sign In to Extension';
    els.authSubtitle.textContent = isSignup
      ? 'Register once with Email & Password (locked to this device).'
      : 'Use your Aviso Pro Portal Email & Password (1 device locked).';
  }

  function wireEyeToggle(btn, inputEl) {
    if (!btn || !inputEl) return;
    btn.addEventListener('click', function () {
      const showing = inputEl.type === 'text';
      inputEl.type = showing ? 'password' : 'text';
      btn.textContent = showing ? '\uD83D\uDC41' : '\uD83D\uDE48';
    });
  }

  function renderLogs(logs) {
    if (!Array.isArray(logs)) return;
    els.logsBox.textContent = '';
    logs.slice(-40).forEach(function (entry) {
      const div = document.createElement('div');
      div.className = 'log-line log-' + (entry.level || 'info');
      div.textContent = '[' + entry.ts + '] ' + entry.msg;
      els.logsBox.appendChild(div);
    });
    els.logsBox.scrollTop = els.logsBox.scrollHeight;
  }

  function updateProxyPanels(mode) {
    els.nordPanel.classList.toggle('hidden', mode !== 'nordvpn');
    els.manualProxyPanel.classList.toggle('hidden', mode !== 'manual');
  }

  function syncPendingApprovalPolling(signedIn, rt) {
    const shouldPoll = Boolean(
      signedIn &&
        !rt.isPlanActive &&
        rt.latestPaymentRequest &&
        String(rt.latestPaymentRequest.status || '').toLowerCase() === 'pending'
    );
    if (shouldPoll && !pendingApprovalInterval) {
      pendingApprovalInterval = setInterval(async function () {
        await sendMsg({ type: 'VERIFY_LICENSE', silent: true });
        const fresh = await sendMsg({ type: 'GET_STATE' });
        renderState(fresh);
      }, 15000);
    } else if (!shouldPoll && pendingApprovalInterval) {
      clearInterval(pendingApprovalInterval);
      pendingApprovalInterval = null;
    }
  }

  function renderTrialCard(rt) {
    const used = Boolean(rt.hasUsedTrial || rt.deviceTrialUsed);
    if (used) {
      els.trialDeviceBadge.textContent = 'Trial Used';
      els.trialDeviceBadge.className = 'badge badge-muted';
      els.trialStatusNote.textContent =
        'One-time 4-Hour Free Trial has already been claimed on this device/account.';
      els.trialStatusNote.className = 'alert alert-warn';
      els.claimTrialBtn.disabled = true;
      els.claimTrialBtn.textContent = '4-Hour Trial Already Used';
      return;
    }

    els.trialDeviceBadge.textContent = '1 Device = 1 Trial';
    els.trialDeviceBadge.className = 'badge badge-active';

    if (rt.awaitingTrial) {
      els.trialStatusNote.textContent =
        'Telegram opened! Stay 5+ seconds, then return or click Check Now to auto-unlock.';
      els.trialStatusNote.className = 'alert alert-ok';
      els.claimTrialBtn.disabled = false;
      els.claimTrialBtn.textContent = '⏳ Verify & Unlock 4-Hour Trial';
    } else {
      els.trialStatusNote.className = 'alert alert-warn hidden';
      els.trialStatusNote.textContent = '';
      els.claimTrialBtn.disabled = false;
      els.claimTrialBtn.textContent = '⚡ Get 4-Hour Free Trial';
    }
  }

  function renderPaymentStatusCard(rt) {
    const req = rt.latestPaymentRequest;
    if (!req) {
      els.paymentStatusCard.classList.add('hidden');
      return;
    }
    const st = String(req.status || '').toLowerCase();
    if (st !== 'pending' && st !== 'rejected') {
      els.paymentStatusCard.classList.add('hidden');
      return;
    }

    els.paymentStatusCard.classList.remove('hidden');
    const pricePart =
      req.amountBdt > 0
        ? req.amountBdt +
          ' \u09F3 ($' +
          Number(req.amountUsd || req.amountBdt / 125).toFixed(2) +
          ')'
        : req.packageType;
    const refPart = req.trxId
      ? 'TrxID: ' + req.trxId
      : req.senderBinanceId
        ? 'Binance ID: ' + req.senderBinanceId
        : '';

    if (st === 'rejected') {
      els.paymentStatusTitle.textContent = 'Payment Request Rejected';
      els.paymentStatusPill.textContent = 'REJECTED';
      els.paymentStatusPill.className = 'status-pill status-ad';
      els.paymentStatusDetails.textContent =
        req.paymentMethod +
        ' (' +
        pricePart +
        ')' +
        (refPart ? ' \u2022 ' + refPart : '') +
        (req.rejectReason ? ' \u2014 Reason: ' + req.rejectReason : '');
    } else {
      els.paymentStatusTitle.textContent = 'Payment Pending Admin Approval';
      els.paymentStatusPill.textContent = 'PENDING';
      els.paymentStatusPill.className = 'status-pill status-paused';
      els.paymentStatusDetails.textContent =
        req.paymentMethod +
        ' \u2022 ' +
        req.packageType +
        ' \u2022 ' +
        pricePart +
        (refPart ? ' \u2022 ' + refPart : '');
    }
  }

  function renderPackages(forceRebuild) {
    const items = (packagesState && packagesState.items) || [];
    if (!items.length) {
      lastPackagesSignature = '';
      els.packagesContainer.textContent = '';
      const empty = document.createElement('div');
      empty.className = 'card muted-note';
      empty.textContent = packagesLoading
        ? 'Loading live packages...'
        : 'No active subscription packages found. Tap Refresh Plans.';
      els.packagesContainer.appendChild(empty);
      return;
    }

    if (packagesState) {
      els.packagesSyncHint.textContent = packagesState.isLiveSynced
        ? 'Live synced (' + packagesState.sourceName + ')'
        : 'Default pricing (tap \u21BB Plans to sync)';
    }

    const sig = items
      .map(function (p) {
        return [p.id, p.name, p.priceBdt, p.usdCents, p.durationDays, p.description].join('|');
      })
      .join('||');
    if (!forceRebuild && sig === lastPackagesSignature) {
      return;
    }
    lastPackagesSignature = sig;
    els.packagesContainer.textContent = '';

    items.forEach(function (pkg) {
      const card = document.createElement('div');
      card.className = 'card pkg-card stack';

      // Top Header Row: Name + Duration badge
      const topRow = document.createElement('div');
      topRow.className = 'row-between';

      const titleCol = document.createElement('div');
      titleCol.className = 'min-w-0';
      const titleEl = document.createElement('div');
      titleEl.className = 'section-title';
      titleEl.textContent = pkg.name;
      titleCol.appendChild(titleEl);

      if (pkg.description) {
        const descEl = document.createElement('div');
        descEl.className = 'muted-note';
        descEl.textContent = pkg.description;
        titleCol.appendChild(descEl);
      }

      const durBadge = document.createElement('span');
      durBadge.className = 'badge badge-muted';
      durBadge.textContent = pkg.durationLabel || pkg.durationDays + ' Days';

      topRow.appendChild(titleCol);
      topRow.appendChild(durBadge);
      card.appendChild(topRow);

      // Price Row: BDT + USD/Cents
      const priceEl = document.createElement('div');
      priceEl.className = 'pkg-price-line';
      priceEl.textContent = formatPkgPrice(pkg);
      card.appendChild(priceEl);

      // Features list
      if (Array.isArray(pkg.features) && pkg.features.length > 0) {
        const ul = document.createElement('ul');
        ul.className = 'pkg-features';
        pkg.features.forEach(function (feat) {
          const li = document.createElement('li');
          li.textContent = feat;
          ul.appendChild(li);
        });
        card.appendChild(ul);
      }

      // Buy Now button
      const buyBtn = document.createElement('button');
      buyBtn.type = 'button';
      buyBtn.className = 'btn-cyber';
      buyBtn.textContent = 'Buy Now \u2022 ' + pkg.priceBdt + ' \u09F3';
      buyBtn.addEventListener('click', function () {
        if (!isFullTabMode()) {
          const url = chrome.runtime.getURL(
            'popup.html?full=1&buy=' + encodeURIComponent(pkg.id)
          );
          chrome.tabs.create({ url: url, active: true });
          window.close();
          return;
        }
        openBuyModal(pkg);
      });
      card.appendChild(buyBtn);

      // Inline Activation Code Row
      const codeRow = document.createElement('div');
      codeRow.className = 'code-row';

      const codeInput = document.createElement('input');
      codeInput.type = 'text';
      codeInput.placeholder = 'Secret Activation Code';
      codeInput.autocomplete = 'off';

      const activateBtn = document.createElement('button');
      activateBtn.type = 'button';
      activateBtn.className = 'mini-btn';
      activateBtn.textContent = 'Activate';

      const codeFeedback = document.createElement('div');
      codeFeedback.className = 'alert hidden';

      activateBtn.addEventListener('click', async function () {
        const rawCode = codeInput.value.trim();
        codeFeedback.className = 'alert hidden';
        if (!rawCode) {
          codeFeedback.className = 'alert alert-danger';
          codeFeedback.textContent = 'Enter a secret activation code first.';
          return;
        }
        activateBtn.disabled = true;
        activateBtn.textContent = '...';
        const res = await sendMsg({
          type: 'REDEEM_ACTIVATION_CODE',
          code: rawCode,
          pkg: pkg,
        });
        activateBtn.disabled = false;
        activateBtn.textContent = 'Activate';
        if (!res.ok) {
          codeFeedback.className = 'alert alert-danger';
          codeFeedback.textContent = res.error || 'Invalid activation code.';
          return;
        }
        codeInput.value = '';
        showSubToast('Activation code accepted! Plan unlocked.', 'ok');
        const fresh = await sendMsg({ type: 'GET_STATE' });
        renderState(fresh);
      });

      codeRow.appendChild(codeInput);
      codeRow.appendChild(activateBtn);
      card.appendChild(codeRow);
      card.appendChild(codeFeedback);

      els.packagesContainer.appendChild(card);
    });

    maybeOpenDeepLinkedBuyModal();
  }

  async function ensurePackagesLoaded(force) {
    if (packagesLoading) return;
    packagesLoading = true;
    if (els.refreshPackagesBtn) {
      els.refreshPackagesBtn.disabled = true;
      els.refreshPackagesBtn.textContent = '...';
    }
    try {
      const res = await sendMsg({ type: 'FETCH_PACKAGES', force: Boolean(force) });
      if (res && res.ok && res.packages) {
        packagesState = res.packages;
      }
    } finally {
      packagesLoading = false;
      if (els.refreshPackagesBtn) {
        els.refreshPackagesBtn.disabled = false;
        els.refreshPackagesBtn.textContent = '↻ Plans';
      }
      renderPackages(Boolean(force));
    }
  }

  function updateReceiverDisplay() {
    const defaults = (CFG && CFG.PORTAL_DEFAULTS) || {
      nagadNumber: '01905424467',
      bkashNumber: '01586121973',
      binancePayId: '919132377',
    };
    const nagad = (packagesState && packagesState.nagadNumber) || defaults.nagadNumber;
    const bkash = (packagesState && packagesState.bkashNumber) || defaults.bkashNumber;
    const binance = (packagesState && packagesState.binancePayId) || defaults.binancePayId;

    els.methodNagadBtn.classList.toggle('active', activePayMethod === 'Nagad');
    els.methodBkashBtn.classList.toggle('active', activePayMethod === 'bKash');
    els.methodBinanceBtn.classList.toggle('active', activePayMethod === 'Binance');

    const isBinance = activePayMethod === 'Binance';
    els.mobileMoneyFields.classList.toggle('hidden', isBinance);
    els.binanceFields.classList.toggle('hidden', !isBinance);

    if (activePayMethod === 'Nagad') {
      els.receiverLabel.textContent = 'Send Money to Nagad Personal';
      els.receiverNumberText.textContent = nagad;
    } else if (activePayMethod === 'bKash') {
      els.receiverLabel.textContent = 'Send Money to bKash Personal';
      els.receiverNumberText.textContent = bkash;
    } else {
      els.receiverLabel.textContent = 'Send USDT via Binance Pay ID';
      els.receiverNumberText.textContent = binance;
    }
  }

  function openBuyModal(pkg) {
    if (!pkg) return;
    activeBuyPkg = pkg;
    activePayMethod = 'Nagad';
    selectedScreenshotBase64 = '';
    els.buyModalTitle.textContent = 'Buy ' + pkg.name;
    els.buyModalPrice.textContent =
      formatPkgPrice(pkg) + ' \u2022 ' + (pkg.durationLabel || pkg.durationDays + ' Days');
    els.senderNumberInput.value = '';
    els.trxIdInput.value = '';
    els.senderBinanceIdInput.value = '';
    els.binanceFileInput.value = '';
    els.uploadLabelText.textContent = 'Tap to choose Binance payment screenshot';
    els.screenshotPreviewImg.classList.add('hidden');
    els.screenshotPreviewImg.removeAttribute('src');
    els.buyModalError.classList.add('hidden');
    els.buyModalError.textContent = '';
    updateReceiverDisplay();
    els.buyModal.classList.remove('hidden');
  }

  function closeBuyModal() {
    els.buyModal.classList.add('hidden');
    activeBuyPkg = null;
  }

  function maybeOpenDeepLinkedBuyModal() {
    if (!pendingBuyPkgId || !currentAuth || !currentAuth.uid || currentRuntime.isPlanActive) {
      return;
    }
    const items = (packagesState && packagesState.items) || [];
    if (!items.length) return;
    const match =
      items.find(function (p) {
        return p.id === pendingBuyPkgId || p.packageType === pendingBuyPkgId;
      }) || items[0];
    pendingBuyPkgId = '';
    try {
      const url = new URL(window.location.href);
      url.searchParams.delete('buy');
      window.history.replaceState({}, '', url.toString());
    } catch (_e) {}
    if (match) {
      openBuyModal(match);
    }
  }

  function compressImageToDataUrl(file) {
    return new Promise(function (resolve, reject) {
      const objectUrl = URL.createObjectURL(file);
      const img = new Image();
      img.onload = function () {
        URL.revokeObjectURL(objectUrl);
        try {
          const maxDim = 800;
          let width = img.naturalWidth || img.width || 800;
          let height = img.naturalHeight || img.height || 800;
          if (width > maxDim || height > maxDim) {
            const ratio = Math.min(maxDim / width, maxDim / height);
            width = Math.max(1, Math.round(width * ratio));
            height = Math.max(1, Math.round(height * ratio));
          }

          const canvas = document.createElement('canvas');
          canvas.width = width;
          canvas.height = height;
          const ctx = canvas.getContext('2d');
          ctx.drawImage(img, 0, 0, width, height);

          let quality = 0.65;
          let dataUrl = canvas.toDataURL('image/jpeg', quality);
          while (dataUrl.length > 150000 && quality > 0.3) {
            quality = Number((quality - 0.1).toFixed(2));
            dataUrl = canvas.toDataURL('image/jpeg', quality);
          }

          if (dataUrl.length > 150000) {
            const scale2 = 0.72;
            canvas.width = Math.max(1, Math.round(width * scale2));
            canvas.height = Math.max(1, Math.round(height * scale2));
            ctx.drawImage(img, 0, 0, canvas.width, canvas.height);
            dataUrl = canvas.toDataURL('image/jpeg', 0.45);
          }

          if (dataUrl.length > 150000) {
            reject(new Error('Image too large after compression. Choose a smaller screenshot.'));
            return;
          }
          resolve(dataUrl);
        } catch (err) {
          reject(err);
        }
      };
      img.onerror = function () {
        URL.revokeObjectURL(objectUrl);
        reject(new Error('Could not read the selected image file.'));
      };
      img.src = objectUrl;
    });
  }

  function renderState(data) {
    if (!data) return;
    const auth = data.auth || null;
    const rt = data.runtime || currentRuntime;
    const st = data.settings || currentSettings;
    currentAuth = auth;
    currentRuntime = rt;
    currentSettings = st;

    if (els.configWarning) {
      els.configWarning.classList.toggle('hidden', CFG && CFG.isConfigured());
    }
    if (els.openFullTabBtn) {
      els.openFullTabBtn.classList.toggle('hidden', isFullTabMode());
    }

    const signedIn = Boolean(auth && auth.uid);
    const activePlan = Boolean(signedIn && rt.isPlanActive);

    els.authSection.classList.toggle('hidden', signedIn);
    els.subscriptionSection.classList.toggle('hidden', !signedIn || activePlan);
    els.mainSection.classList.toggle('hidden', !signedIn || !activePlan);
    els.logoutBtn.classList.toggle('hidden', !signedIn);

    syncPendingApprovalPolling(signedIn, rt);

    if (!signedIn) {
      els.planBadge.textContent = 'Signed Out';
      els.planBadge.className = 'badge badge-muted';
      closeBuyModal();
      return;
    }

    if (!activePlan) {
      els.planBadge.textContent = 'No Plan';
      els.planBadge.className = 'badge badge-muted';
      els.subUserEmailText.textContent = auth.email || 'User';
      renderPaymentStatusCard(rt);
      renderTrialCard(rt);
      if (!packagesState) {
        ensurePackagesLoaded(false);
      } else {
        renderPackages(false);
      }
      return;
    }

    // Active Plan / Trial Dashboard
    closeBuyModal();
    els.userEmailText.textContent = auth.email || 'User';
    els.planBadge.textContent =
      rt.planType === 'trial' ? '4H Trial' : String(rt.planType || 'ACTIVE').toUpperCase();
    els.planBadge.className = 'badge badge-active';
    const nowServer = rt.serverNowMs || Date.now();
    els.expiryText.textContent = rt.planExpiresAtMs
      ? formatRemainingMs(rt.planExpiresAtMs - nowServer)
      : 'Active';

    els.captchaBanner.classList.toggle('hidden', !rt.captchaPaused);

    // Live Countdown Card (64px SVG Circular Ring + Animated Status + Shimmer Bar)
    const pill = els.liveStatusPill;
    const dot = els.liveStatusDot;
    const lbl = els.liveStatusLabel;
    const ringProg = els.popupRingProgress;
    const ringSecEl = els.popupRingSec;
    const RING_C = 2 * Math.PI * 26;

    const liveCd =
      data.liveCountdown &&
      data.liveCountdown.updatedAt &&
      Date.now() - Number(data.liveCountdown.updatedAt) < 10000
        ? data.liveCountdown
        : null;

    let statusText = rt.running ? 'SCANNING...' : 'IDLE';
    let pillClass = 'status-pill status-idle';
    let dotClass = 'live-dot dot-idle';

    if (rt.ytPlaybackState === 'PLAYING') {
      statusText = 'WATCHING';
      pillClass = 'status-pill status-playing';
      dotClass = 'live-dot dot-playing';
    } else if (rt.ytPlaybackState === 'PAUSED') {
      statusText = 'PAUSED \u2022 PLAY';
      pillClass = 'status-pill status-paused';
      dotClass = 'live-dot dot-paused';
    } else if (rt.ytPlaybackState === 'AD') {
      statusText = 'SKIPPING AD';
      pillClass = 'status-pill status-skipping';
      dotClass = 'live-dot dot-ad';
    } else if (rt.ytPlaybackState === 'CONFIRMING') {
      statusText = 'CONFIRMING';
      pillClass = 'status-pill status-playing';
      dotClass = 'live-dot dot-playing';
    } else if (rt.surfRemainingSec > 0 && rt.running) {
      statusText = 'SURFING';
      pillClass = 'status-pill status-playing';
      dotClass = 'live-dot dot-playing';
    }

    pill.className = pillClass;
    if (dot) dot.className = dotClass;
    if (lbl) {
      lbl.textContent = statusText;
    } else {
      pill.textContent = statusText;
    }

    let targetSec = 0;
    let elapsedSec = 0;
    let remSec = 0;

    if (rt.running && rt.ytTargetSec > 0 && rt.currentMode !== 'surfing') {
      targetSec = Number(rt.ytTargetSec);
      elapsedSec = Number(
        liveCd && typeof liveCd.playedSeconds === 'number'
          ? liveCd.playedSeconds
          : rt.ytWatchedSec || 0
      );
      remSec = Math.max(0, targetSec - elapsedSec);
    } else if (rt.running && rt.surfTargetSec > 0 && rt.surfRemainingSec > 0) {
      targetSec = Number(rt.surfTargetSec);
      remSec = Number(rt.surfRemainingSec || 0);
      elapsedSec = Math.max(0, targetSec - remSec);
    }

    if (targetSec > 0) {
      const ratio = Math.max(0, Math.min(1, elapsedSec / targetSec));
      const pct = Math.min(100, Math.round(ratio * 100));
      els.countdownText.textContent =
        Math.floor(elapsedSec) + 's / ' + Math.round(targetSec) + 's';
      els.progressBar.style.width = pct + '%';
      if (ringProg) {
        ringProg.style.strokeDashoffset = (RING_C * (1 - ratio)).toFixed(2);
      }
      if (ringSecEl) {
        ringSecEl.textContent = String(Math.ceil(remSec)).padStart(2, '0') + 's';
      }
    } else {
      els.countdownText.textContent = '0s / 0s';
      els.progressBar.style.width = '0%';
      if (ringProg) {
        ringProg.style.strokeDashoffset = RING_C.toFixed(2);
      }
      if (ringSecEl) {
        ringSecEl.textContent = rt.running ? '...' : '00s';
      }
    }

    els.taskCaption.textContent = rt.activeTaskLabel || rt.surfStatusLabel || 'Idle';
    els.ytCountVal.textContent = String(rt.ytCount || 0);
    els.surfCountVal.textContent = String(rt.surfCount || 0);
    els.balanceVal.textContent = rt.balance || '0.00 \u20BD';

    // Controls
    els.startBtn.classList.toggle('hidden', Boolean(rt.running));
    els.stopHoldBtn.classList.toggle('hidden', !rt.running);

    if (rt.sessionStopAt && rt.running) {
      els.sessionRemainingLabel.textContent = formatRemainingMs(rt.sessionStopAt - Date.now());
    } else {
      els.sessionRemainingLabel.textContent =
        st.hourLimit === 'nonstop' ? '∞ Non-Stop' : st.hourLimit;
    }

    els.hourSelect.value = st.hourLimit || 'nonstop';
    els.toggleYtBtn.classList.toggle('active', Boolean(st.ytEnabled));
    els.toggleYtBtn.textContent = 'YouTube: ' + (st.ytEnabled ? 'ON' : 'OFF');
    els.toggleSurfBtn.classList.toggle('active', Boolean(st.surfEnabled));
    els.toggleSurfBtn.textContent = 'Surfing: ' + (st.surfEnabled ? 'ON' : 'OFF');

    els.proxyModeSelect.value = st.proxyMode || 'direct';
    updateProxyPanels(els.proxyModeSelect.value);
    if (st.nordUser && !els.nordUserInput.value) els.nordUserInput.value = st.nordUser;
    if (st.nordPass && !els.nordPassInput.value) els.nordPassInput.value = st.nordPass;
    if (st.manualHost && !els.manualHostInput.value) els.manualHostInput.value = st.manualHost;
    if (st.manualPort && !els.manualPortInput.value) els.manualPortInput.value = st.manualPort;

    const vol = typeof st.captchaVolume === 'number' ? st.captchaVolume : 85;
    els.volumeSlider.value = String(vol);
    els.volumePct.textContent = vol + '%';

    if (data.logs) renderLogs(data.logs);
  }

  async function tryCompleteTelegramTrial() {
    if (!currentAuth || !currentAuth.uid || !currentRuntime.awaitingTrial) return;
    const res = await sendMsg({ type: 'CHECK_TELEGRAM_TRIAL' });
    if (res && res.claimed) {
      showSubToast('4-Hour Free Trial activated!', 'ok');
      const fresh = await sendMsg({ type: 'GET_STATE' });
      renderState(fresh);
      return;
    }
    if (res && res.error) {
      els.trialStatusNote.textContent = res.error;
      els.trialStatusNote.className = 'alert alert-danger';
      const fresh = await sendMsg({ type: 'GET_STATE' });
      renderState(fresh);
      return;
    }
    if (res && res.awaiting && res.remainingWaitMs > 0) {
      els.trialStatusNote.textContent =
        'Keep Telegram open for ' +
        Math.ceil(res.remainingWaitMs / 1000) +
        's more to auto-unlock...';
      els.trialStatusNote.className = 'alert alert-warn';
      if (trialRecheckTimer) clearTimeout(trialRecheckTimer);
      trialRecheckTimer = setTimeout(tryCompleteTelegramTrial, res.remainingWaitMs + 300);
    }
  }

  async function loadNordCountries(selectedId) {
    if (!CFG) return;
    try {
      const resp = await fetch(CFG.NORDVPN_COUNTRIES_URL);
      const list = await resp.json();
      if (!Array.isArray(list)) return;
      els.nordCountrySelect.textContent = '';
      list
        .sort(function (a, b) {
          return String(a.name || '').localeCompare(String(b.name || ''));
        })
        .forEach(function (country) {
          const opt = document.createElement('option');
          opt.value = String(country.id);
          opt.textContent = country.name + ' (' + country.code + ')';
          if (selectedId && String(selectedId) === String(country.id)) {
            opt.selected = true;
          }
          els.nordCountrySelect.appendChild(opt);
        });
    } catch (_e) {
      els.nordCountrySelect.textContent = '';
      [
        { id: '228', label: 'United States (US)' },
        { id: '81', label: 'Germany (DE)' },
      ].forEach(function (fallback) {
        const opt = document.createElement('option');
        opt.value = fallback.id;
        opt.textContent = fallback.label;
        els.nordCountrySelect.appendChild(opt);
      });
    }
  }

  // Fallback direct Web Audio beep in popup if offscreen fails on mobile
  function playPopupBeepFallback(volumePct) {
    try {
      const Ctx = window.AudioContext || window.webkitAudioContext;
      const ctx = new Ctx();
      const osc = ctx.createOscillator();
      const gain = ctx.createGain();
      osc.type = 'sawtooth';
      osc.frequency.value = 1046;
      gain.gain.value = Math.max(0.01, Math.min(1, volumePct / 100)) * 0.4;
      osc.connect(gain);
      gain.connect(ctx.destination);
      osc.start();
      setTimeout(function () {
        osc.stop();
        ctx.close();
      }, 300);
    } catch (_e) {}
  }

  // ---------------- Event Listeners ----------------

  if (els.openFullTabBtn) {
    els.openFullTabBtn.addEventListener('click', function () {
      const url = chrome.runtime.getURL('popup.html?full=1');
      chrome.tabs.create({ url: url, active: true });
      if (!isFullTabMode()) {
        window.close();
      }
    });
  }

  els.tabLoginBtn.addEventListener('click', function () {
    switchAuthTab('login');
  });
  els.tabSignupBtn.addEventListener('click', function () {
    switchAuthTab('signup');
  });

  wireEyeToggle(els.toggleLoginPassBtn, els.loginPassword);
  wireEyeToggle(els.toggleSignupPassBtn, els.signupPassword);
  wireEyeToggle(els.toggleSignupConfirmPassBtn, els.signupConfirmPassword);

  els.forgotPassBtn.addEventListener('click', async function () {
    els.authError.classList.add('hidden');
    els.authSuccess.classList.add('hidden');
    const email = els.loginEmail.value.trim();
    if (!email) {
      els.authError.textContent = 'Enter your email above first, then click Forgot Password.';
      els.authError.classList.remove('hidden');
      return;
    }
    els.forgotPassBtn.disabled = true;
    const res = await sendMsg({ type: 'FORGOT_PASSWORD', email: email });
    els.forgotPassBtn.disabled = false;
    if (!res.ok) {
      els.authError.textContent = res.error || 'Could not send reset email.';
      els.authError.classList.remove('hidden');
      return;
    }
    els.authSuccess.textContent = 'Password reset link sent to ' + email + '.';
    els.authSuccess.classList.remove('hidden');
  });

  els.loginForm.addEventListener('submit', async function (e) {
    e.preventDefault();
    els.authError.classList.add('hidden');
    els.authSuccess.classList.add('hidden');
    els.loginSubmitBtn.disabled = true;
    els.loginSubmitBtn.textContent = 'Verifying Device...';
    const res = await sendMsg({
      type: 'LOGIN_EMAIL',
      email: els.loginEmail.value,
      password: els.loginPassword.value,
    });
    els.loginSubmitBtn.disabled = false;
    els.loginSubmitBtn.textContent = 'Login';
    if (!res.ok) {
      els.authError.textContent = res.error || 'Login failed.';
      els.authError.classList.remove('hidden');
      return;
    }
    packagesState = null;
    lastPackagesSignature = '';
    const fresh = await sendMsg({ type: 'GET_STATE' });
    renderState(fresh);
    ensurePackagesLoaded(true);
  });

  els.signupForm.addEventListener('submit', async function (e) {
    e.preventDefault();
    els.signupError.classList.add('hidden');
    const email = els.signupEmail.value.trim();
    const pass = els.signupPassword.value;
    const confirm = els.signupConfirmPassword.value;

    if (pass.length < 6) {
      els.signupError.textContent = 'Password must be at least 6 characters.';
      els.signupError.classList.remove('hidden');
      return;
    }
    if (pass !== confirm) {
      els.signupError.textContent = 'Passwords do not match.';
      els.signupError.classList.remove('hidden');
      return;
    }

    els.signupSubmitBtn.disabled = true;
    els.signupSubmitBtn.textContent = 'Creating Account...';
    const res = await sendMsg({
      type: 'SIGNUP_EMAIL',
      email: email,
      password: pass,
    });
    els.signupSubmitBtn.disabled = false;
    els.signupSubmitBtn.textContent = 'Create Account';
    if (!res.ok) {
      els.signupError.textContent = res.error || 'Sign up failed.';
      els.signupError.classList.remove('hidden');
      return;
    }
    packagesState = null;
    lastPackagesSignature = '';
    const fresh = await sendMsg({ type: 'GET_STATE' });
    renderState(fresh);
    ensurePackagesLoaded(true);
  });

  els.logoutBtn.addEventListener('click', async function () {
    packagesState = null;
    lastPackagesSignature = '';
    showSubToast('', '');
    await sendMsg({ type: 'LOGOUT' });
    const fresh = await sendMsg({ type: 'GET_STATE' });
    renderState(fresh);
  });

  els.subRefreshBtn.addEventListener('click', async function () {
    els.subRefreshBtn.disabled = true;
    els.subRefreshBtn.textContent = '...';
    await sendMsg({ type: 'VERIFY_LICENSE' });
    const fresh = await sendMsg({ type: 'GET_STATE' });
    renderState(fresh);
    els.subRefreshBtn.disabled = false;
    els.subRefreshBtn.textContent = '↻ Sync';
  });

  els.checkApprovalNowBtn.addEventListener('click', async function () {
    els.checkApprovalNowBtn.disabled = true;
    els.checkApprovalNowBtn.textContent = '...';
    await sendMsg({ type: 'VERIFY_LICENSE' });
    const fresh = await sendMsg({ type: 'GET_STATE' });
    renderState(fresh);
    els.checkApprovalNowBtn.disabled = false;
    els.checkApprovalNowBtn.textContent = '↻ Check Now';
  });

  els.claimTrialBtn.addEventListener('click', async function () {
    if (currentRuntime.awaitingTrial) {
      await tryCompleteTelegramTrial();
      return;
    }
    els.claimTrialBtn.disabled = true;
    els.claimTrialBtn.textContent = 'Opening Telegram...';
    const res = await sendMsg({ type: 'START_TELEGRAM_TRIAL' });
    if (!res.ok) {
      els.trialStatusNote.textContent = res.error || 'Could not start 4H Trial.';
      els.trialStatusNote.className = 'alert alert-danger';
    }
    const fresh = await sendMsg({ type: 'GET_STATE' });
    renderState(fresh);
    if (res.ok && isFullTabMode()) {
      if (trialRecheckTimer) clearTimeout(trialRecheckTimer);
      trialRecheckTimer = setTimeout(tryCompleteTelegramTrial, 5500);
    }
  });

  els.refreshPackagesBtn.addEventListener('click', function () {
    ensurePackagesLoaded(true);
  });

  els.closeBuyModalBtn.addEventListener('click', closeBuyModal);
  els.buyModal.addEventListener('click', function (e) {
    if (e.target === els.buyModal) {
      closeBuyModal();
    }
  });

  els.methodNagadBtn.addEventListener('click', function () {
    activePayMethod = 'Nagad';
    els.buyModalError.classList.add('hidden');
    updateReceiverDisplay();
  });
  els.methodBkashBtn.addEventListener('click', function () {
    activePayMethod = 'bKash';
    els.buyModalError.classList.add('hidden');
    updateReceiverDisplay();
  });
  els.methodBinanceBtn.addEventListener('click', function () {
    activePayMethod = 'Binance';
    els.buyModalError.classList.add('hidden');
    updateReceiverDisplay();
  });

  els.copyReceiverBtn.addEventListener('click', async function () {
    const txt = els.receiverNumberText.textContent.trim();
    if (!txt) return;
    try {
      await navigator.clipboard.writeText(txt);
      els.copyReceiverBtn.textContent = 'Copied ✓';
      setTimeout(function () {
        els.copyReceiverBtn.textContent = 'Copy';
      }, 1800);
    } catch (_e) {}
  });

  els.binanceFileInput.addEventListener('change', async function (e) {
    const file = e.target.files && e.target.files[0];
    if (!file) return;
    els.buyModalError.classList.add('hidden');
    els.uploadLabelText.textContent = 'Compressing screenshot...';
    selectedScreenshotBase64 = '';
    try {
      const compressed = await compressImageToDataUrl(file);
      selectedScreenshotBase64 = compressed;
      els.screenshotPreviewImg.src = compressed;
      els.screenshotPreviewImg.classList.remove('hidden');
      els.uploadLabelText.textContent =
        'Ready (' + Math.max(1, Math.round(compressed.length / 1024)) + ' KB) \u2022 Tap to change';
    } catch (err) {
      els.screenshotPreviewImg.classList.add('hidden');
      els.uploadLabelText.textContent = 'Tap to choose Binance payment screenshot';
      els.buyModalError.textContent = err && err.message ? err.message : 'Invalid screenshot image.';
      els.buyModalError.classList.remove('hidden');
    }
  });

  els.paymentForm.addEventListener('submit', async function (e) {
    e.preventDefault();
    if (!activeBuyPkg) return;
    els.buyModalError.classList.add('hidden');

    const payload = {
      type: 'SUBMIT_PAYMENT',
      method: activePayMethod,
      pkg: activeBuyPkg,
    };

    if (activePayMethod === 'Binance') {
      const senderBinanceId = els.senderBinanceIdInput.value.trim();
      if (senderBinanceId.length < 2) {
        els.buyModalError.textContent = 'Enter your Binance Pay ID or Order ID.';
        els.buyModalError.classList.remove('hidden');
        return;
      }
      if (!selectedScreenshotBase64) {
        els.buyModalError.textContent = 'Attach your Binance payment screenshot first.';
        els.buyModalError.classList.remove('hidden');
        return;
      }
      payload.binanceReceiverId = els.receiverNumberText.textContent.trim();
      payload.senderBinanceId = senderBinanceId;
      payload.screenshotBase64 = selectedScreenshotBase64;
    } else {
      const senderNum = els.senderNumberInput.value.trim();
      const trxId = els.trxIdInput.value.trim().toUpperCase();
      if (!/^01\d{9}$/.test(senderNum)) {
        els.buyModalError.textContent =
          'Sender number must be 11 digits starting with 01 (e.g. 01XXXXXXXXX).';
        els.buyModalError.classList.remove('hidden');
        return;
      }
      if (!/^[A-Z0-9_-]{4,64}$/.test(trxId)) {
        els.buyModalError.textContent = 'Enter a valid 4-64 character Transaction ID (TrxID).';
        els.buyModalError.classList.remove('hidden');
        return;
      }
      payload.senderNumber = senderNum;
      payload.trxId = trxId;
    }

    els.submitPaymentBtn.disabled = true;
    els.submitPaymentBtn.textContent = 'Submitting...';
    const res = await sendMsg(payload);
    els.submitPaymentBtn.disabled = false;
    els.submitPaymentBtn.textContent = 'Submit Payment Request';

    if (!res.ok) {
      els.buyModalError.textContent = res.error || 'Could not submit payment request.';
      els.buyModalError.classList.remove('hidden');
      return;
    }

    closeBuyModal();
    showSubToast('Payment submitted! Auto-checking every 15s for Admin approval.', 'ok');
    const fresh = await sendMsg({ type: 'GET_STATE' });
    renderState(fresh);
  });

  // Main Dashboard Listeners
  els.refreshLicenseBtn.addEventListener('click', async function () {
    els.refreshLicenseBtn.textContent = '...';
    await sendMsg({ type: 'VERIFY_LICENSE' });
    els.refreshLicenseBtn.textContent = '↻ Sync';
    const fresh = await sendMsg({ type: 'GET_STATE' });
    renderState(fresh);
  });

  els.hourSelect.addEventListener('change', function () {
    sendMsg({ type: 'UPDATE_SETTINGS', patch: { hourLimit: els.hourSelect.value } });
  });

  els.toggleYtBtn.addEventListener('click', function () {
    sendMsg({ type: 'UPDATE_SETTINGS', patch: { ytEnabled: !currentSettings.ytEnabled } });
  });

  els.toggleSurfBtn.addEventListener('click', function () {
    sendMsg({ type: 'UPDATE_SETTINGS', patch: { surfEnabled: !currentSettings.surfEnabled } });
  });

  els.startBtn.addEventListener('click', async function () {
    const res = await sendMsg({ type: 'START_AUTOMATION' });
    if (!res.ok) {
      alert(res.error || 'Could not start automation.');
    }
  });

  // Anti-Accidental Stop: Hold 2 seconds
  function beginStopHold() {
    if (holdInterval) return;
    holdStartAt = Date.now();
    holdInterval = setInterval(function () {
      const elapsed = Date.now() - holdStartAt;
      const pct = Math.min(100, Math.round((elapsed / 2000) * 100));
      els.stopHoldFill.style.width = pct + '%';
      if (elapsed >= 2000) {
        cancelStopHold();
        sendMsg({ type: 'STOP_AUTOMATION' });
      }
    }, 50);
  }

  function cancelStopHold() {
    if (holdInterval) {
      clearInterval(holdInterval);
      holdInterval = null;
    }
    els.stopHoldFill.style.width = '0%';
  }

  els.stopHoldBtn.addEventListener('mousedown', beginStopHold);
  els.stopHoldBtn.addEventListener('touchstart', beginStopHold);
  els.stopHoldBtn.addEventListener('mouseup', cancelStopHold);
  els.stopHoldBtn.addEventListener('mouseleave', cancelStopHold);
  els.stopHoldBtn.addEventListener('touchend', cancelStopHold);

  els.proxyModeSelect.addEventListener('change', function () {
    updateProxyPanels(els.proxyModeSelect.value);
  });

  els.applyProxyBtn.addEventListener('click', async function () {
    const selectedOpt = els.nordCountrySelect.options[els.nordCountrySelect.selectedIndex];
    await sendMsg({
      type: 'APPLY_PROXY',
      patch: {
        proxyMode: els.proxyModeSelect.value,
        nordCountryId: els.nordCountrySelect.value,
        nordCountryLabel: selectedOpt ? selectedOpt.textContent : '',
        nordUser: els.nordUserInput.value.trim(),
        nordPass: els.nordPassInput.value,
        manualType: els.manualTypeSelect.value,
        manualHost: els.manualHostInput.value.trim(),
        manualPort: els.manualPortInput.value.trim(),
        manualUser: els.manualUserInput.value.trim(),
        manualPass: els.manualPassInput.value,
      },
    });
  });

  els.volumeSlider.addEventListener('input', function () {
    const val = Number(els.volumeSlider.value);
    els.volumePct.textContent = val + '%';
    sendMsg({ type: 'UPDATE_SETTINGS', patch: { captchaVolume: val } });
  });

  els.testSoundBtn.addEventListener('click', async function () {
    const res = await sendMsg({ type: 'TEST_SOUND' });
    if (!res.ok) {
      playPopupBeepFallback(Number(els.volumeSlider.value));
    }
  });

  els.resumeCaptchaBtn.addEventListener('click', function () {
    sendMsg({ type: 'RESUME_AFTER_CAPTCHA' });
  });

  chrome.runtime.onMessage.addListener(function (msg) {
    if (msg && msg.type === 'STATE_UPDATE') {
      sendMsg({ type: 'GET_STATE' }).then(renderState);
    }
  });

  window.addEventListener('focus', tryCompleteTelegramTrial);
  document.addEventListener('visibilitychange', function () {
    if (!document.hidden) {
      tryCompleteTelegramTrial();
    }
  });

  // Initial Load
  sendMsg({ type: 'GET_STATE' }).then(function (data) {
    renderState(data);
    loadNordCountries(data && data.settings ? data.settings.nordCountryId : '');
    if (data && data.auth && data.auth.uid) {
      if (data.runtime && data.runtime.awaitingTrial) {
        tryCompleteTelegramTrial();
      }
      if (!data.runtime || !data.runtime.isPlanActive) {
        ensurePackagesLoaded(true);
      }
    }
  });
})();

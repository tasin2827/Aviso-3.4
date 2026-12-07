package com.example.automation

import android.content.Context
import com.example.model.LogLevel
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

data class CaptchaAlertState(
  val isActive: Boolean = false,
  val isRinging: Boolean = false,
  val isSilenced: Boolean = false,
  val detectedType: String = "",
  val sourceTabLabel: String = "",
  val sourceTabIndex: Int = 0,
  val infoText: String = "",
  val isTestPlaying: Boolean = false,
)

class CaptchaAlertManager(
  private val appContext: Context,
  private val volumeProvider: () -> Int,
  private val onLog: (LogLevel, String) -> Unit,
  private val onStateChanged: () -> Unit = {},
) {
  private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
  private val activeTabs = ConcurrentHashMap<Int, Pair<String, String>>()
  private val cleanCounts = ConcurrentHashMap<Int, Int>()
  private val resumeCooldownUntilMs = ConcurrentHashMap<Int, Long>()

  @Volatile private var silencedForCurrentCaptcha: Boolean = false

  private val _state = MutableStateFlow(CaptchaAlertState())
  val state: StateFlow<CaptchaAlertState> = _state.asStateFlow()

  init {
    CaptchaAlarmManager.init(appContext)
    scope.launch {
      CaptchaAlarmManager.isTestPlaying.collect { testing ->
        _state.update { it.copy(isTestPlaying = testing) }
      }
    }
  }

  fun isPausedForCaptcha(): Boolean = _state.value.isActive

  fun handleDetectionResult(tabIndex: Int, tabLabel: String, rawJson: String) {
    if (rawJson.isBlank()) return
    val json = runCatching { JSONObject(rawJson) }.getOrNull() ?: return
    val detected = json.optBoolean("detected", false)
    if (!detected) {
      val cleanStreak = (cleanCounts[tabIndex] ?: 0) + 1
      cleanCounts[tabIndex] = cleanStreak
      if (cleanStreak >= 2) {
        clearTab(tabIndex)
      }
      return
    }

    val now = System.currentTimeMillis()
    val cooldownUntil = resumeCooldownUntilMs[tabIndex] ?: 0L
    if (now < cooldownUntil) {
      return
    }

    cleanCounts[tabIndex] = 0
    val type = json.optString("type", "Human Verification").ifBlank { "Human Verification" }
    activateCaptcha(tabIndex = tabIndex, tabLabel = tabLabel, type = type)
  }

  fun notifyChallengeDetected(tabIndex: Int, tabLabel: String, challengeType: String) {
    val now = System.currentTimeMillis()
    val cooldownUntil = resumeCooldownUntilMs[tabIndex] ?: 0L
    if (now < cooldownUntil) return
    cleanCounts[tabIndex] = 0
    activateCaptcha(tabIndex = tabIndex, tabLabel = tabLabel, type = challengeType)
  }

  private fun isSoundEligibleTab(tabIndex: Int): Boolean = tabIndex == 0 || tabIndex == 1

  private fun hasActiveSoundEligibleCaptcha(): Boolean =
    activeTabs.keys.any { isSoundEligibleTab(it) }

  private fun activateCaptcha(tabIndex: Int, tabLabel: String, type: String) {
    val prev = activeTabs.put(tabIndex, tabLabel to type)
    if (prev == null) {
      if (isSoundEligibleTab(tabIndex)) {
        silencedForCurrentCaptcha = false
      }
      val level = if (tabLabel.startsWith("Surf")) LogLevel.SURF_WARN else LogLevel.WARN
      onLog(level, "⚠️ Captcha Detected ($type) on $tabLabel -> Engine PAUSED")
    }

    val primary = activeTabs.entries.firstOrNull()
    val primaryIdx = primary?.key ?: tabIndex
    val primaryLabel = primary?.value?.first ?: tabLabel
    val primaryType = primary?.value?.second ?: type
    val summary = activeTabs.values.joinToString(", ") { "${it.first}: ${it.second}" }

    val volPercent = volumeProvider().coerceIn(0, 100)
    CaptchaAlarmManager.setVolume(volPercent / 100f, appContext)
    val hasYoutubeCaptcha = hasActiveSoundEligibleCaptcha()
    val shouldRing = hasYoutubeCaptcha && !silencedForCurrentCaptcha && volPercent > 0

    _state.update {
      it.copy(
        isActive = true,
        isRinging = shouldRing,
        isSilenced = !hasYoutubeCaptcha || silencedForCurrentCaptcha || volPercent <= 0,
        detectedType = primaryType,
        sourceTabLabel = primaryLabel,
        sourceTabIndex = primaryIdx,
        infoText = summary,
      )
    }
    onStateChanged()

    if (shouldRing) {
      CaptchaAlarmManager.startAlarm(appContext)
    } else if (!hasYoutubeCaptcha) {
      CaptchaAlarmManager.stopAlarm()
    }
  }

  fun clearTab(tabIndex: Int) {
    cleanCounts.remove(tabIndex)
    val removed = activeTabs.remove(tabIndex) ?: return
    if (activeTabs.isEmpty()) {
      silencedForCurrentCaptcha = false
      CaptchaAlarmManager.stopAlarm()
      _state.update {
        CaptchaAlertState(isTestPlaying = CaptchaAlarmManager.isTestPlaying.value)
      }
      onLog(LogLevel.SUCCESS, "Captcha cleared on ${removed.first}")
      onStateChanged()
    } else {
      val hasYoutubeCaptcha = hasActiveSoundEligibleCaptcha()
      if (!hasYoutubeCaptcha) {
        silencedForCurrentCaptcha = false
        CaptchaAlarmManager.stopAlarm()
      }
      val primary = activeTabs.entries.first()
      val summary = activeTabs.values.joinToString(", ") { "${it.first}: ${it.second}" }
      _state.update {
        it.copy(
          isRinging = if (hasYoutubeCaptcha) it.isRinging else false,
          isSilenced = if (hasYoutubeCaptcha) it.isSilenced else true,
          detectedType = primary.value.second,
          sourceTabLabel = primary.value.first,
          sourceTabIndex = primary.key,
          infoText = summary,
        )
      }
      onStateChanged()
    }
  }

  fun silenceAlert() {
    silencedForCurrentCaptcha = true
    CaptchaAlarmManager.stopAlarm()
    if (activeTabs.isNotEmpty()) {
      _state.update { it.copy(isRinging = false, isSilenced = true) }
    } else {
      _state.update {
        CaptchaAlertState(isTestPlaying = false)
      }
    }
    onLog(LogLevel.INFO, "Captcha alarm muted by user (automation remains paused)")
    onStateChanged()
  }

  fun resumeFromCaptcha() {
    val until = System.currentTimeMillis() + 5_000L
    activeTabs.keys.forEach { tabIdx ->
      resumeCooldownUntilMs[tabIdx] = until
    }
    activeTabs.clear()
    cleanCounts.clear()
    silencedForCurrentCaptcha = false
    CaptchaAlarmManager.stopAlarm()
    _state.update {
      CaptchaAlertState(isTestPlaying = false)
    }
    onLog(LogLevel.SUCCESS, "Resume Automation requested by user after captcha")
    onStateChanged()
  }

  fun resetAll() {
    activeTabs.clear()
    cleanCounts.clear()
    resumeCooldownUntilMs.clear()
    silencedForCurrentCaptcha = false
    CaptchaAlarmManager.stopAlarm()
    _state.value = CaptchaAlertState(isTestPlaying = false)
    onStateChanged()
  }

  fun onVolumeChanged(newVolumePercent: Int) {
    val vol = newVolumePercent.coerceIn(0, 100)
    CaptchaAlarmManager.setVolume(vol / 100f, appContext)
    if (vol <= 0) {
      CaptchaAlarmManager.stopAlarm()
      if (activeTabs.isNotEmpty()) {
        _state.update { it.copy(isRinging = false, isSilenced = true) }
        onStateChanged()
      }
    } else if (hasActiveSoundEligibleCaptcha() && !silencedForCurrentCaptcha) {
      _state.update { it.copy(isRinging = true, isSilenced = false) }
      CaptchaAlarmManager.startAlarm(appContext)
      onStateChanged()
    }
  }

  fun toggleTestSound(volumePercent: Int) {
    val vol = volumePercent.coerceIn(0, 100)
    CaptchaAlarmManager.setVolume(vol / 100f, appContext)
    CaptchaAlarmManager.toggleTestSound(appContext)
  }

  fun stopTestSound() {
    CaptchaAlarmManager.stopTestSound()
  }

  companion object {
    fun buildDetectCaptchaJs(sourceTabLabel: String): String {
      val safeTab = JSONObject.quote(sourceTabLabel)
      return """
      (function() {
        try {
          function isVis(el) {
            if (!el) return false;
            var tag = (el.tagName || '').toLowerCase();
            if (tag === 'script' || tag === 'style' || tag === 'meta' || tag === 'link' || tag === 'noscript') return false;
            var cls = (typeof el.className === 'string' ? el.className : '').toLowerCase();
            if (cls.indexOf('grecaptcha-badge') >= 0) return false;
            var view = (el.ownerDocument && el.ownerDocument.defaultView) ? el.ownerDocument.defaultView : window;
            var st = view.getComputedStyle(el);
            if (!st) return false;
            if (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity || '1') <= 0.05) return false;
            if (el.offsetParent === null && st.position !== 'fixed' && st.position !== 'sticky') return false;
            var r = el.getBoundingClientRect();
            return (el.offsetWidth > 20 || r.width > 20) && (el.offsetHeight > 20 || r.height > 20);
          }

          function checkDoc(doc, depth) {
            if (!doc || depth > 2) return null;

            var urlLower = '';
            try { urlLower = (doc.location && doc.location.href ? doc.location.href : '').toLowerCase(); } catch(_) {}
            if (
              urlLower.indexOf('/cdn-cgi/challenge') >= 0 ||
              urlLower.indexOf('challenges.cloudflare.com') >= 0 ||
              urlLower.indexOf('google.com/recaptcha/api2/bframe') >= 0 ||
              urlLower.indexOf('smartcaptcha.yandexcloud.net') >= 0
            ) {
              if (urlLower.indexOf('recaptcha') >= 0) return 'reCAPTCHA';
              if (urlLower.indexOf('smartcaptcha') >= 0) return 'SmartCaptcha';
              return 'Cloudflare Challenge';
            }

            var iframes = doc.querySelectorAll('iframe, frame');
            for (var i = 0; i < iframes.length; i++) {
              var fr = iframes[i];
              var src = (fr.getAttribute('src') || '').toLowerCase();
              var title = (fr.getAttribute('title') || '').toLowerCase();
              var idCls = ((fr.id || '') + ' ' + (typeof fr.className === 'string' ? fr.className : '')).toLowerCase();
              // Ignore invisible reCAPTCHA badge iframe unless expanded challenge bframe > 100x100
              if (src.indexOf('size=invisible') >= 0 && src.indexOf('bframe') < 0) continue;
              if (src.indexOf('recaptcha') >= 0 && src.indexOf('bframe') >= 0) {
                var br = fr.getBoundingClientRect();
                if (br.width > 100 && br.height > 100 && isVis(fr)) return 'reCAPTCHA';
                continue;
              }
              var isCaptchaFrame =
                src.indexOf('recaptcha') >= 0 ||
                src.indexOf('hcaptcha') >= 0 ||
                src.indexOf('challenges.cloudflare.com') >= 0 ||
                src.indexOf('turnstile') >= 0 ||
                src.indexOf('smartcaptcha') >= 0 ||
                src.indexOf('arkose') >= 0 ||
                src.indexOf('funcaptcha') >= 0 ||
                src.indexOf('geetest') >= 0 ||
                src.indexOf('captcha') >= 0 ||
                src.indexOf('capcha') >= 0 ||
                title.indexOf('recaptcha') >= 0 ||
                title.indexOf('hcaptcha') >= 0 ||
                title.indexOf('turnstile') >= 0 ||
                title.indexOf('captcha') >= 0 ||
                title.indexOf('capcha') >= 0 ||
                idCls.indexOf('captcha') >= 0 ||
                idCls.indexOf('turnstile') >= 0;
              if (isCaptchaFrame && isVis(fr)) {
                if (src.indexOf('recaptcha') >= 0 || title.indexOf('recaptcha') >= 0) return 'reCAPTCHA';
                if (src.indexOf('hcaptcha') >= 0 || title.indexOf('hcaptcha') >= 0) return 'hCaptcha';
                if (src.indexOf('cloudflare') >= 0 || src.indexOf('turnstile') >= 0 || title.indexOf('turnstile') >= 0) return 'Cloudflare Turnstile';
                if (src.indexOf('smartcaptcha') >= 0) return 'SmartCaptcha';
                if (src.indexOf('geetest') >= 0) return 'GeeTest Captcha';
                if (src.indexOf('arkose') >= 0 || src.indexOf('funcaptcha') >= 0) return 'Arkose FunCaptcha';
                return 'Captcha Widget';
              }
            }

            var widgets = doc.querySelectorAll(
              '.g-recaptcha, #g-recaptcha, #recaptcha, .h-captcha, [data-hcaptcha-widget-id], ' +
              '.cf-turnstile, #cf-challenge-running, .cf-browser-verification, #challenge-form, #challenge-stage, #turnstile-wrapper, ' +
              '.smart-captcha, .SmartCaptcha-Overlay, .geetest_holder, #arkose, .captcha, #captcha, ' +
              'form[action*="captcha" i], [id*="captcha" i], [class*="captcha" i], [data-sitekey]'
            );
            for (var w = 0; w < widgets.length; w++) {
              var wg = widgets[w];
              if (wg.getAttribute && wg.getAttribute('data-size') === 'invisible') continue;
              if (!isVis(wg)) continue;
              var wCls = ((wg.id || '') + ' ' + (typeof wg.className === 'string' ? wg.className : '')).toLowerCase();
              var hasContent = wg.children.length > 0 || wg.tagName.toLowerCase() === 'form' || wCls.indexOf('challenge') >= 0 || wCls.indexOf('smartcaptcha') >= 0 || wg.hasAttribute('data-sitekey') || wg.hasAttribute('data-hcaptcha-widget-id');
              if (hasContent) {
                if (wCls.indexOf('h-captcha') >= 0 || wg.hasAttribute('data-hcaptcha-widget-id')) return 'hCaptcha';
                if (wCls.indexOf('turnstile') >= 0 || wCls.indexOf('cf-') >= 0 || wCls.indexOf('challenge') >= 0) return 'Cloudflare Turnstile';
                if (wCls.indexOf('smart') >= 0) return 'SmartCaptcha';
                if (wCls.indexOf('geetest') >= 0) return 'GeeTest Captcha';
                if (wCls.indexOf('g-recaptcha') >= 0 || wCls.indexOf('recaptcha') >= 0) return 'reCAPTCHA';
                return 'Captcha Challenge';
              }
            }

            var imgs = doc.querySelectorAll('img[src*="captcha" i], img[src*="capcha" i], img[id*="captcha" i], img[class*="captcha" i], img[alt*="captcha" i], img[alt*="капча" i]');
            for (var m = 0; m < imgs.length; m++) {
              if (isVis(imgs[m])) return 'Image Captcha';
            }

            var inputs = doc.querySelectorAll('input[name*="captcha" i], input[name*="capcha" i], input[id*="captcha" i], input[placeholder*="captcha" i], input[placeholder*="капча" i], input[placeholder*="код с картинки" i]');
            for (var p = 0; p < inputs.length; p++) {
              if (isVis(inputs[p])) return 'Image / Math Captcha';
            }

            var titleLower = (doc.title || '').toLowerCase();
            if (
              titleLower.indexOf('just a moment') >= 0 ||
              titleLower.indexOf('attention required') >= 0 ||
              titleLower.indexOf('security check') >= 0 ||
              titleLower.indexOf('ddos-guard') >= 0 ||
              titleLower.indexOf('капча') >= 0
            ) {
              return 'Security Challenge';
            }

            var body = doc.body;
            if (body) {
              var rawLen = (body.textContent || '').length;
              var bodyTxt = (rawLen > 0 && rawLen < 6000) ? (body.innerText || '').replace(/\s+/g, ' ').trim().toLowerCase() : '';
              if (bodyTxt.length > 0 && bodyTxt.length < 3500) {
                if (
                  bodyTxt.indexOf('verify you are human') >= 0 ||
                  bodyTxt.indexOf('checking if the site connection is secure') >= 0 ||
                  bodyTxt.indexOf('checking your browser') >= 0 ||
                  bodyTxt.indexOf("i'm not a robot") >= 0 ||
                  bodyTxt.indexOf('select all images') >= 0 ||
                  bodyTxt.indexOf('one more step') >= 0 ||
                  bodyTxt.indexOf('bot verification') >= 0 ||
                  bodyTxt.indexOf('human verification') >= 0 ||
                  bodyTxt.indexOf('unusual traffic') >= 0 ||
                  bodyTxt.indexOf('robot or human') >= 0 ||
                  bodyTxt.indexOf('are you human') >= 0 ||
                  bodyTxt.indexOf('solve the captcha') >= 0 ||
                  bodyTxt.indexOf('confirm you are not a bot') >= 0 ||
                  bodyTxt.indexOf('я не робот') >= 0 ||
                  bodyTxt.indexOf('пройдите проверку') >= 0 ||
                  bodyTxt.indexOf('введите код с картинки') >= 0 ||
                  bodyTxt.indexOf('подтвердите, что вы не робот') >= 0 ||
                  bodyTxt.indexOf('подтвердите что вы не робот') >= 0 ||
                  bodyTxt.indexOf('подтвердите что вы человек') >= 0 ||
                  bodyTxt.indexOf('выберите картинку') >= 0 ||
                  bodyTxt.indexOf('решите пример') >= 0 ||
                  bodyTxt.indexOf('передвиньте ползунок') >= 0 ||
                  bodyTxt.indexOf('пройдите капчу') >= 0
                ) {
                  return 'Human Verification';
                }
              }
              var modals = doc.querySelectorAll('.modal, .popup, [role="dialog"], [id*="captcha" i], [class*="captcha" i]');
              for (var k = 0; k < modals.length; k++) {
                var md = modals[k];
                var mRaw = (md.textContent || '').toLowerCase();
                if (mRaw.length > 900) continue;
                if (
                  (mRaw.indexOf('введите код с картинки') >= 0 ||
                   mRaw.indexOf('решите пример') >= 0 ||
                   mRaw.indexOf('капч') >= 0 ||
                   mRaw.indexOf('captcha') >= 0 ||
                   mRaw.indexOf('не робот') >= 0 ||
                   mRaw.indexOf('verify you are human') >= 0 ||
                   mRaw.indexOf('select all images') >= 0 ||
                   mRaw.indexOf('картинку') >= 0 ||
                   mRaw.indexOf('ползунок') >= 0) &&
                  isVis(md) &&
                  !!md.querySelector('img, input, iframe, button')
                ) {
                  return 'Captcha Popup';
                }
              }
            }

            for (var f = 0; f < iframes.length; f++) {
              try {
                var fDoc = iframes[f].contentDocument || (iframes[f].contentWindow && iframes[f].contentWindow.document);
                var sub = checkDoc(fDoc, depth + 1);
                if (sub) return sub;
              } catch (_) {}
            }
            return null;
          }

          var hit = checkDoc(document, 0);
          return JSON.stringify({ detected: !!hit, type: hit || '', sourceTab: $safeTab });
        } catch (e) {
          return JSON.stringify({ detected: false, type: '', sourceTab: $safeTab, error: String(e) });
        }
      })();
      """.trimIndent()
    }
  }
}

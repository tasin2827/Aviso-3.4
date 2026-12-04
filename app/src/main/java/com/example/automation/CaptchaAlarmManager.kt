package com.example.automation

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Singleton MediaPlayer-based Captcha Alarm Engine using Alarm audio focus/attributes,
 * looping until muted/resumed, with live 0.0f..1.0f volume control persisted in SharedPreferences
 * and ToneGenerator fallback when device alarm/ringtone URIs are unavailable.
 */
object CaptchaAlarmManager {
  private const val PREFS_NAME = "aviso_captcha_alarm_prefs"
  private const val KEY_VOLUME = "captcha_alarm_volume"
  private const val DEFAULT_VOLUME = 0.8f

  private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())

  @Volatile private var currentVolume: Float = DEFAULT_VOLUME
  @Volatile private var volumeLoaded = false

  private var mediaPlayer: MediaPlayer? = null
  private var toneLoopJob: Job? = null
  private var toneGenerator: ToneGenerator? = null

  private val _isAlarmPlaying = MutableStateFlow(false)
  val isAlarmPlaying: StateFlow<Boolean> = _isAlarmPlaying.asStateFlow()

  private val _isTestPlaying = MutableStateFlow(false)
  val isTestPlaying: StateFlow<Boolean> = _isTestPlaying.asStateFlow()

  private val _volumeFlow = MutableStateFlow(DEFAULT_VOLUME)
  val volumeFlow: StateFlow<Float> = _volumeFlow.asStateFlow()

  fun init(context: Context): Float {
    val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val saved = prefs.getFloat(KEY_VOLUME, DEFAULT_VOLUME).coerceIn(0f, 1f)
    currentVolume = saved
    volumeLoaded = true
    _volumeFlow.value = saved
    return saved
  }

  fun getVolume(context: Context? = null): Float {
    if (!volumeLoaded && context != null) {
      return init(context)
    }
    return currentVolume
  }

  fun setVolume(volume: Float, context: Context? = null) {
    val clamped = volume.coerceIn(0f, 1f)
    currentVolume = clamped
    volumeLoaded = true
    _volumeFlow.value = clamped
    context?.applicationContext
      ?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      ?.edit()
      ?.putFloat(KEY_VOLUME, clamped)
      ?.apply()
    runCatching {
      mediaPlayer?.setVolume(clamped, clamped)
    }
  }

  fun startAlarm(context: Context) {
    val appCtx = context.applicationContext
    val vol = getVolume(appCtx)
    if (vol <= 0f) {
      stopAlarm()
      return
    }
    _isTestPlaying.value = false
    if (_isAlarmPlaying.value && (mediaPlayer != null || toneLoopJob?.isActive == true)) {
      runCatching { mediaPlayer?.setVolume(vol, vol) }
      return
    }
    _isAlarmPlaying.value = true
    scope.launch {
      startLoopingAudioInternal(appCtx, vol)
    }
  }

  fun stopAlarm() {
    _isAlarmPlaying.value = false
    _isTestPlaying.value = false
    stopAudioInternal()
  }

  fun toggleTestSound(context: Context) {
    val appCtx = context.applicationContext
    if (_isTestPlaying.value) {
      stopTestSound()
    } else {
      val vol = getVolume(appCtx).takeIf { it > 0f } ?: 0.5f
      _isTestPlaying.value = true
      scope.launch {
        startLoopingAudioInternal(appCtx, vol)
      }
    }
  }

  fun stopTestSound() {
    _isTestPlaying.value = false
    if (!_isAlarmPlaying.value) {
      stopAudioInternal()
    }
  }

  private fun startLoopingAudioInternal(context: Context, volume: Float) {
    stopAudioInternal()
    val vol = volume.coerceIn(0f, 1f)
    if (vol <= 0f) return

    val candidateUris =
      listOfNotNull(
        runCatching { RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) }.getOrNull(),
        runCatching { RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE) }.getOrNull(),
        runCatching { RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) }.getOrNull(),
      )

    for (uri in candidateUris) {
      if (tryStartMediaPlayer(context, uri, vol)) {
        return
      }
    }

    // ToneGenerator fallback if device has no RingtoneManager default URIs
    startToneFallback(vol)
  }

  private fun tryStartMediaPlayer(context: Context, uri: Uri, volume: Float): Boolean {
    return runCatching {
      val mp =
        MediaPlayer().apply {
          setAudioAttributes(
            AudioAttributes.Builder()
              .setUsage(AudioAttributes.USAGE_ALARM)
              .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
              .build()
          )
          setDataSource(context, uri)
          isLooping = true
          setVolume(volume, volume)
          prepare()
          start()
        }
      mediaPlayer = mp
      true
    }.getOrElse {
      false
    }
  }

  private fun startToneFallback(initialVol: Float) {
    toneLoopJob?.cancel()
    toneLoopJob =
      scope.launch(Dispatchers.Default) {
        while (isActive && (_isAlarmPlaying.value || _isTestPlaying.value)) {
          val vol = currentVolume.takeIf { it > 0f } ?: initialVol
          val pct = (vol * 100f).roundToInt().coerceIn(0, 100)
          if (pct > 0) {
            runCatching {
              toneGenerator?.release()
              val tg = ToneGenerator(AudioManager.STREAM_ALARM, pct)
              toneGenerator = tg
              tg.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 420)
            }
          }
          delay(750L)
        }
      }
  }

  private fun stopAudioInternal() {
    toneLoopJob?.cancel()
    toneLoopJob = null
    runCatching {
      toneGenerator?.stopTone()
      toneGenerator?.release()
    }
    toneGenerator = null

    mediaPlayer?.let { mp ->
      runCatching {
        if (mp.isPlaying) mp.stop()
      }
      runCatching { mp.reset() }
      runCatching { mp.release() }
    }
    mediaPlayer = null
  }
}

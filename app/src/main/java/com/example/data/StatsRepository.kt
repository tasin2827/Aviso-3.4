package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.DailyStatsRecord
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

private val Context.statsDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "aviso_pulse_stats")

class StatsRepository(private val context: Context) {

  private val mutex = Mutex()
  private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

  private object Keys {
    val HISTORY_JSON = stringPreferencesKey("daily_history_json")
  }

  val historyFlow: Flow<List<DailyStatsRecord>> =
    context.statsDataStore.data.map { prefs ->
      parseHistoryJson(prefs[Keys.HISTORY_JSON])
    }

  fun todayDateKey(): String = dateFormat.format(Date())

  suspend fun getTodayStats(): DailyStatsRecord {
    val today = todayDateKey()
    return historyFlow.first().firstOrNull { it.dateKey == today }
      ?: DailyStatsRecord(
        dateKey = today,
        earningsRub = 0.0,
        tasksCompleted = 0,
        errorCount = 0,
        runTimeSeconds = 0L,
      )
  }

  suspend fun recordTaskCompletion(earningsDeltaRub: Double) {
    mutex.withLock {
      updateTodayLocked { current ->
        current.copy(
          earningsRub = (current.earningsRub + earningsDeltaRub.coerceAtLeast(0.0)),
          tasksCompleted = current.tasksCompleted + 1,
        )
      }
    }
  }

  suspend fun recordError() {
    mutex.withLock {
      updateTodayLocked { current -> current.copy(errorCount = current.errorCount + 1) }
    }
  }

  suspend fun addRunTimeSecond() {
    addRunTimeSeconds(1L)
  }

  suspend fun addRunTimeSeconds(seconds: Long) {
    if (seconds <= 0L) return
    mutex.withLock {
      updateTodayLocked { current -> current.copy(runTimeSeconds = current.runTimeSeconds + seconds) }
    }
  }

  private suspend fun updateTodayLocked(transform: (DailyStatsRecord) -> DailyStatsRecord) {
    val today = todayDateKey()
    context.statsDataStore.edit { prefs ->
      val list = parseHistoryJson(prefs[Keys.HISTORY_JSON]).toMutableList()
      val idx = list.indexOfFirst { it.dateKey == today }
      val current =
        if (idx >= 0) {
          list[idx]
        } else {
          DailyStatsRecord(
            dateKey = today,
            earningsRub = 0.0,
            tasksCompleted = 0,
            errorCount = 0,
            runTimeSeconds = 0L,
          )
        }
      val updated = transform(current)
      if (idx >= 0) {
        list[idx] = updated
      } else {
        list.add(0, updated)
      }
      val trimmed = list.sortedByDescending { it.dateKey }.take(7)
      prefs[Keys.HISTORY_JSON] = encodeHistoryJson(trimmed)
    }
  }

  private fun parseHistoryJson(raw: String?): List<DailyStatsRecord> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        buildList {
          for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            add(
              DailyStatsRecord(
                dateKey = obj.optString("dateKey", ""),
                earningsRub = obj.optDouble("earningsRub", 0.0),
                tasksCompleted = obj.optInt("tasksCompleted", 0),
                errorCount = obj.optInt("errorCount", 0),
                runTimeSeconds = obj.optLong("runTimeSeconds", 0L),
              )
            )
          }
        }.filter { it.dateKey.isNotBlank() }.sortedByDescending { it.dateKey }.take(7)
      }
      .getOrDefault(emptyList())
  }

  private fun encodeHistoryJson(records: List<DailyStatsRecord>): String {
    val arr = JSONArray()
    records.forEach { rec ->
      val obj =
        JSONObject()
          .put("dateKey", rec.dateKey)
          .put("earningsRub", rec.earningsRub)
          .put("tasksCompleted", rec.tasksCompleted)
          .put("errorCount", rec.errorCount)
          .put("runTimeSeconds", rec.runTimeSeconds)
      arr.put(obj)
    }
    return arr.toString()
  }
}

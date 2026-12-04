package com.example.config

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.firestore

object AppConfig {
  const val TELEGRAM_GROUP_URL = "https://t.me/autoearn25"

  const val NAGAD_PERSONAL_NUMBER = "01905424467"
  const val BKASH_PERSONAL_NUMBER = "01586121973"
  const val BINANCE_PAY_ID = "919132377"
  const val DEFAULT_BDT_PER_USD = 125.0

  const val TRIAL_DURATION_MS = 5L * 60L * 60L * 1000L
  const val PLAN_15D_DAYS = 15
  const val PLAN_30D_DAYS = 30
  const val PLAN_15D_AMOUNT = 50
  const val PLAN_30D_AMOUNT = 100

  const val TELEGRAM_MIN_AWAY_MS = 5_000L
  const val EXPIRY_CHECK_INTERVAL_MS = 30_000L

  fun firestore(context: Context): FirebaseFirestore {
    val appCtx = context.applicationContext
    val resId = appCtx.resources.getIdentifier("firestore_database_id", "string", appCtx.packageName)
    if (resId != 0) {
      val dbId = runCatching { appCtx.getString(resId) }.getOrNull()?.trim()
      if (!dbId.isNullOrEmpty()) {
        return FirebaseFirestore.getInstance(dbId)
      }
    }
    return Firebase.firestore
  }
}

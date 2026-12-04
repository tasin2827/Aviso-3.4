package com.example

import com.example.model.SubscriptionPackageConfig
import org.junit.Assert.*
import org.junit.Test

/**
 * Example local unit test, which will execute on the development machine (host).
 *
 * See [testing documentation](http://d.android.com/tools/testing).
 */
class ExampleUnitTest {
  @Test
  fun addition_isCorrect() {
    assertEquals(4, 2 + 2)
  }

  @Test
  fun packageUsdAndCents_defaultRateFormatsCorrectly() {
    val basic = SubscriptionPackageConfig(packageType = "15d", price = 50, durationDays = 15)
    assertEquals(40, basic.effectiveUsdCents())
    assertEquals("$0.40 (40 Cents)", basic.formattedUsdWithCents())
    assertEquals("50 ৳", basic.formattedBdt())

    val pro = SubscriptionPackageConfig(packageType = "30d", price = 100, durationDays = 30)
    assertEquals(80, pro.effectiveUsdCents())
    assertEquals("$0.80 (80 Cents)", pro.formattedUsdWithCents())
  }

  @Test
  fun packageUsdAndCents_adminOverridesTakePrecedence() {
    val customUsd =
      SubscriptionPackageConfig(
        packageType = "15d",
        price = 75,
        durationDays = 20,
        priceUsd = 0.65,
      )
    assertEquals(65, customUsd.effectiveUsdCents())
    assertEquals("$0.65 (65 Cents)", customUsd.formattedUsdWithCents())

    val customCents =
      SubscriptionPackageConfig(
        packageType = "30d",
        price = 150,
        durationDays = 45,
        priceUsd = 0.65,
        usdCents = 125,
      )
    assertEquals(125, customCents.effectiveUsdCents())
    assertEquals("$1.25 (125 Cents)", customCents.formattedUsdWithCents())
  }
}

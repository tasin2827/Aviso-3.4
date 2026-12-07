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

  @Test
  fun dynamicPlanTypeAndPaymentStatusAliases_workCorrectly() {
    assertEquals(com.example.model.PlanType.DAYS_15, com.example.model.PlanType.fromRaw("15d"))
    assertEquals(com.example.model.PlanType.DAYS_30, com.example.model.PlanType.fromRaw("30d"))
    assertEquals(com.example.model.PlanType.TRIAL, com.example.model.PlanType.fromRaw("trial"))
    assertEquals(com.example.model.PlanType.CUSTOM, com.example.model.PlanType.fromRaw("60d"))
    assertEquals(com.example.model.PlanType.CUSTOM, com.example.model.PlanType.fromRaw("vip_pass"))
    assertEquals(com.example.model.PlanType.NONE, com.example.model.PlanType.fromRaw("none"))
    assertEquals(com.example.model.PlanType.NONE, com.example.model.PlanType.fromRaw("expired"))

    for (status in listOf("approved", "accepted", "active", "verified", "completed", "success")) {
      assertEquals(com.example.model.PaymentStatus.APPROVED, com.example.model.PaymentStatus.fromRaw(status))
    }
  }

  @Test
  fun dynamicPackagesState_preservesMultiplePackagesAndFiltersInactive() {
    val state =
      com.example.model.SubscriptionPackagesState(
        items =
          listOf(
            SubscriptionPackageConfig(id = "60d", packageType = "60d", name = "VIP", price = 250, durationDays = 60, sortOrder = 3),
            SubscriptionPackageConfig(id = "7d", packageType = "7d", name = "Weekly", price = 30, durationDays = 7, sortOrder = 1),
            SubscriptionPackageConfig(id = "hidden", packageType = "hidden", name = "Hidden", price = 999, durationDays = 90, active = false, sortOrder = 2),
            SubscriptionPackageConfig(id = "30d", packageType = "30d", name = "Monthly", price = 100, durationDays = 30, sortOrder = 2),
          ),
      )
    val active = state.activePackages()
    assertEquals(listOf("7d", "30d", "60d"), active.map { it.id })
    assertEquals(60, state.forType("60d").durationDays)
  }
}

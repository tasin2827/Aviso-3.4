package com.example

import com.example.data.SubscriptionRepository
import com.example.model.PaymentRequest
import com.example.model.PaymentStatus
import com.google.firebase.Timestamp
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionSyncUnitTest {

  private val repo = SubscriptionRepository()
  private val nowMs = 1_750_000_000_000L

  @Test
  fun mergePackagesFromMaps_newerTimestampInPlansOverridesStalePackagesAndRespectsVisibilityFlags() {
    val olderTs = Timestamp(Date(nowMs - 600_000L))
    val newerTs = Timestamp(Date(nowMs - 10_000L))

    val merged =
      repo.mergePackagesFromMaps(
        packageEntries =
          listOf(
            "15d" to
              mapOf(
                "name" to "Old Basic",
                "price" to 50,
                "durationDays" to 15,
                "active" to true,
                "updatedAt" to olderTs,
              ),
            "30d" to
              mapOf(
                "name" to "Pro Plan",
                "price" to 100,
                "durationDays" to 30,
                "visible" to false,
                "updatedAt" to olderTs,
              ),
          ),
        configEntries =
          listOf(
            "packages" to
              mapOf(
                "nagadNumber" to "01900000001",
                "bkashNumber" to "01800000002",
                "binancePayId" to "99887766",
                "usdRate" to 120.0,
                "updatedAt" to newerTs,
              ),
          ),
        referenceNowMs = nowMs,
        planEntries =
          listOf(
            "15d" to
              mapOf(
                "name" to "New Admin Basic",
                "price" to 90,
                "durationDays" to 20,
                "active" to true,
                "updatedAt" to newerTs,
              ),
            "60d" to
              mapOf(
                "name" to "VIP 60 Days",
                "price" to 220,
                "durationDays" to 60,
                "hidden" to false,
                "disabled" to false,
                "updatedAt" to newerTs,
              ),
            "90d" to
              mapOf(
                "name" to "Hidden 90 Days",
                "price" to 300,
                "durationDays" to 90,
                "disabled" to true,
                "updatedAt" to newerTs,
              ),
          ),
      )

    assertTrue(merged.isLiveSynced)
    assertEquals(90, merged.basic.price)
    assertEquals(20, merged.basic.durationDays)
    assertEquals("New Admin Basic", merged.basic.name)
    assertFalse("visible=false must hide 30d", merged.pro.isAvailable)
    assertEquals("01900000001", merged.nagadNumber)
    assertEquals("01800000002", merged.bkashNumber)
    assertEquals("99887766", merged.binancePayId)
    assertEquals(120.0, merged.usdRate, 0.01)

    val activeIds = merged.activePackages().map { it.id }
    assertTrue("Custom 60d should appear in activePackages", "60d" in activeIds)
    assertFalse("Disabled 90d must be excluded from activePackages", "90d" in activeIds)
    assertFalse("Hidden 30d must be excluded from activePackages", "30d" in activeIds)
  }

  @Test
  fun paymentStatusAliases_and_computeApprovedRequestExpiresAtMs_handleAllAdminFormats() {
    assertEquals(PaymentStatus.APPROVED, PaymentStatus.fromRaw("Paid"))
    assertEquals(PaymentStatus.APPROVED, PaymentStatus.fromRaw("COMPLETE"))
    assertEquals(PaymentStatus.APPROVED, PaymentStatus.fromRaw("accepted"))

    val dayMs = 86_400_000L

    // Approved without approvedAt/updatedAt/expiresAt, created 20 days ago for 15d -> grants 15d from nowMs
    val delayedApprovalReq =
      PaymentRequest(
        id = "req_delayed",
        uid = "u1",
        packageType = "15d",
        durationDays = 15,
        status = "Paid",
        createdAt = Timestamp(Date(nowMs - 20L * dayMs)),
      )
    val delayedExpiry = repo.computeApprovedRequestExpiresAtMs(delayedApprovalReq, nowMs)
    assertEquals(nowMs + 15L * dayMs, delayedExpiry)

    // Very old request (>30 days ago) without approval/expiry timestamp should remain expired
    val ancientReq =
      PaymentRequest(
        id = "req_ancient",
        uid = "u1",
        packageType = "15d",
        durationDays = 15,
        status = "Complete",
        createdAt = Timestamp(Date(nowMs - 45L * dayMs)),
      )
    val ancientExpiry = repo.computeApprovedRequestExpiresAtMs(ancientReq, nowMs)
    assertTrue(ancientExpiry < nowMs)

    val best = repo.pickBestPaymentRequest(listOf(ancientReq, delayedApprovalReq), nowMs)
    assertNotNull(best)
    assertEquals("req_delayed", best?.id)
  }
}

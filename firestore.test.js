import { createRequire } from "node:module";
import { test, before, after, beforeEach } from "node:test";
import fs from "node:fs";

const require = createRequire(import.meta.url);
const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require(
  require.resolve("@firebase/rules-unit-testing", {
    paths: [
      process.cwd(),
      ...(process.env.NODE_PATH ? process.env.NODE_PATH.split(":").filter(Boolean) : []),
      "/usr/local/lib/node_modules",
    ],
  })
);

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";
const ADMIN_UID = "admin_999";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated users cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("activation_codes").doc("SAMPLE1").get());
  await assertFails(unauthDb.collection("activation_codes").get());
  await assertFails(unauthDb.collection("payment_requests").get());
});

test("User profile creation prevents plan tampering and allows clean signup", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 1000);

  // Tampered planType on create must fail
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).set({
      email: "alice@example.com",
      activeDeviceId: "dev_alice_1",
      planType: "30d",
      hasUsedTrial: false,
      createdAt: now,
    })
  );

  // Valid initial signup document succeeds
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      email: "alice@example.com",
      activeDeviceId: "dev_alice_1",
      planType: "none",
      hasUsedTrial: false,
      createdAt: now,
    })
  );

  // Cross-user read & write must fail
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).update({ activeDeviceId: "hijack" }));
});

test("Server time ping doc enforces owner & valid timestamp", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("meta").doc("time").set({
      serverPing: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("meta").doc("time").set({
      serverPing: new Date(Date.now() + 120000),
    })
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("meta").doc("time").get()
  );
});

test("5-hour trial requires atomic trial_devices lock once per device and blocks tampering", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 5000);
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      email: "alice@example.com",
      activeDeviceId: "dev_alice_1",
      planType: "none",
      hasUsedTrial: false,
      createdAt: created,
    })
  );
  await assertSucceeds(
    bobDb.collection("users").doc(BOB_UID).set({
      email: "bob@example.com",
      activeDeviceId: "dev_alice_1",
      planType: "none",
      hasUsedTrial: false,
      createdAt: created,
    })
  );

  // Tampered direct planType update without trial_devices doc must fail
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      hasUsedTrial: true,
      planType: "trial",
      expiresAt: new Date(Date.now() + 5 * 60 * 60 * 1000),
    })
  );

  // Tampered expiry exceeding 5 hours (e.g. 6 hours) must fail
  const overBatch = aliceDb.batch();
  overBatch.set(aliceDb.collection("trial_devices").doc("dev_alice_1"), {
    uid: ALICE_UID,
    usedAt: new Date(Date.now() - 1000),
  });
  overBatch.update(aliceDb.collection("users").doc(ALICE_UID), {
    hasUsedTrial: true,
    planType: "trial",
    expiresAt: new Date(Date.now() + 6 * 60 * 60 * 1000),
  });
  await assertFails(overBatch.commit());

  // Atomic batch creating trial_devices/{deviceId} + updating users/{uid} with 5-hour expiry succeeds
  const batch = aliceDb.batch();
  batch.set(aliceDb.collection("trial_devices").doc("dev_alice_1"), {
    uid: ALICE_UID,
    usedAt: new Date(Date.now() - 1000),
  });
  batch.update(aliceDb.collection("users").doc(ALICE_UID), {
    hasUsedTrial: true,
    planType: "trial",
    expiresAt: new Date(Date.now() + 5 * 60 * 60 * 1000),
  });
  await assertSucceeds(batch.commit());

  // Second account on the SAME device MUST NOT be allowed to reuse the free trial
  await assertFails(
    bobDb.collection("users").doc(BOB_UID).update({
      hasUsedTrial: true,
      planType: "trial",
      expiresAt: new Date(Date.now() + 5 * 60 * 60 * 1000),
    })
  );
  const secondDeviceBatch = bobDb.batch();
  secondDeviceBatch.set(bobDb.collection("trial_devices").doc("dev_alice_1"), {
    uid: BOB_UID,
    usedAt: new Date(Date.now() - 1000),
  });
  secondDeviceBatch.update(bobDb.collection("users").doc(BOB_UID), {
    hasUsedTrial: true,
    planType: "trial",
    expiresAt: new Date(Date.now() + 5 * 60 * 60 * 1000),
  });
  await assertFails(secondDeviceBatch.commit());
});

test("activation_codes: list is blocked, get works, atomic redeem succeeds, direct user tampering fails", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(ALICE_UID).set({
      email: "alice@example.com",
      activeDeviceId: "dev_alice_1",
      planType: "none",
      hasUsedTrial: false,
      createdAt: new Date(Date.now() - 5000),
    });
    await db.collection("activation_codes").doc("PROMO15").set({
      targetPackage: "15d",
      active: true,
      maxUses: 1,
      usedCount: 0,
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  // Listing all codes must ALWAYS fail
  await assertFails(aliceDb.collection("activation_codes").get());

  // Direct get of known code succeeds
  await assertSucceeds(aliceDb.collection("activation_codes").doc("PROMO15").get());

  // Tampering users/{uid}.planType directly without valid code update must fail
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      planType: "30d",
      expiresAt: new Date(Date.now() + 29 * 86400 * 1000),
    })
  );

  // Mismatched targetPackage ('30d' on '15d'-only code) must fail
  const badBatch = aliceDb.batch();
  badBatch.update(aliceDb.collection("activation_codes").doc("PROMO15"), {
    usedCount: 1,
    active: false,
  });
  badBatch.update(aliceDb.collection("users").doc(ALICE_UID), {
    planType: "30d",
    expiresAt: new Date(Date.now() + 29 * 86400 * 1000),
    activatedCode: "PROMO15",
  });
  await assertFails(badBatch.commit());

  // Valid atomic redemption for 15d succeeds and marks single-use code inactive
  const okBatch = aliceDb.batch();
  okBatch.update(aliceDb.collection("activation_codes").doc("PROMO15"), {
    usedCount: 1,
    active: false,
  });
  okBatch.update(aliceDb.collection("users").doc(ALICE_UID), {
    planType: "15d",
    expiresAt: new Date(Date.now() + 15 * 86400 * 1000),
    activatedCode: "PROMO15",
  });
  await assertSucceeds(okBatch.commit());
});

test("payment_requests: atomic creation with used_trx_ids succeeds and blocks duplicate/cross-user access", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 1000);

  const batch = aliceDb.batch();
  batch.set(aliceDb.collection("used_trx_ids").doc("TRX998877"), {
    uid: ALICE_UID,
    createdAt: now,
  });
  batch.set(aliceDb.collection("payment_requests").doc("req_1"), {
    uid: ALICE_UID,
    userEmail: "alice@example.com",
    packageType: "30d",
    amount: 149,
    durationDays: 45,
    paymentMethod: "Nagad",
    senderNumber: "01712345678",
    trxId: "TRX998877",
    status: "pending",
    createdAt: now,
  });
  await assertSucceeds(batch.commit());

  // Filtered query succeeds for owner; unfiltered fails; cross-user fails
  await assertSucceeds(aliceDb.collection("payment_requests").where("uid", "==", ALICE_UID).get());
  await assertFails(aliceDb.collection("payment_requests").get());
  await assertFails(bobDb.collection("payment_requests").where("uid", "==", BOB_UID).get().then(() => bobDb.collection("payment_requests").doc("req_1").get()));

  // Non-admin user cannot approve their own payment
  await assertFails(
    aliceDb.collection("payment_requests").doc("req_1").update({ status: "approved" })
  );

  // Admin can approve payment request
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("admins").doc(ADMIN_UID).set({ role: "admin" });
  });
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  await assertSucceeds(
    adminDb.collection("payment_requests").doc("req_1").update({ status: "approved" })
  );
});

test("packages, plans, app_config & settings: signed-in users can read live configs, only admin can write", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("admins").doc(ADMIN_UID).set({ role: "admin" });
    await db.collection("packages").doc("15d").set({
      name: "Basic Plan",
      price: 75,
      durationDays: 20,
      enabled: true,
    });
    await db.collection("plans").doc("30d").set({
      name: "Pro Plan",
      price: 150,
      durationDays: 30,
      enabled: true,
    });
    await db.collection("app_config").doc("packages").set({
      proPrice: 140,
      proDays: 45,
    });
    await db.collection("settings").doc("packages").set({
      usdRate: 125,
    });
  });

  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();

  await assertFails(unauthDb.collection("packages").get());
  await assertFails(unauthDb.collection("plans").get());
  await assertFails(unauthDb.collection("app_config").doc("packages").get());
  await assertFails(unauthDb.collection("settings").doc("packages").get());

  await assertSucceeds(aliceDb.collection("packages").get());
  await assertSucceeds(aliceDb.collection("plans").get());
  await assertSucceeds(aliceDb.collection("app_config").doc("packages").get());
  await assertSucceeds(aliceDb.collection("settings").doc("packages").get());

  await assertFails(aliceDb.collection("packages").doc("15d").update({ price: 1 }));
  await assertFails(aliceDb.collection("plans").doc("30d").update({ price: 1 }));
  await assertFails(aliceDb.collection("app_config").doc("packages").update({ proPrice: 1 }));
  await assertFails(aliceDb.collection("settings").doc("packages").update({ usdRate: 1 }));

  await assertSucceeds(adminDb.collection("packages").doc("15d").update({ price: 80, durationDays: 21 }));
  await assertSucceeds(adminDb.collection("plans").doc("30d").update({ price: 160, durationDays: 35 }));
  await assertSucceeds(adminDb.collection("app_config").doc("packages").update({ proPrice: 150, proDays: 60 }));
  await assertSucceeds(adminDb.collection("settings").doc("packages").update({ usdRate: 130 }));
});

test("Binance payment_requests: valid payload with screenshotBase64 succeeds, admin can approve, tampering fails", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 1000);
  const sampleBase64 = "A".repeat(120);

  // Missing screenshotBase64 must fail
  await assertFails(
    aliceDb.collection("payment_requests").doc("bin_bad").set({
      uid: ALICE_UID,
      userEmail: "alice@example.com",
      packageType: "15d",
      durationDays: 15,
      amount: 50,
      amountBdt: 50,
      amountUsd: 0.4,
      amountCents: 40,
      paymentMethod: "Binance",
      binanceReceiverId: "919132377",
      senderBinanceId: "88776655",
      status: "pending",
      createdAt: now,
    })
  );

  // Valid Binance payment request succeeds without used_trx_ids
  await assertSucceeds(
    aliceDb.collection("payment_requests").doc("bin_req_1").set({
      uid: ALICE_UID,
      userEmail: "alice@example.com",
      packageType: "15d",
      durationDays: 15,
      amount: 50,
      amountBdt: 50,
      amountUsd: 0.4,
      amountCents: 40,
      paymentMethod: "Binance",
      binanceReceiverId: "919132377",
      senderBinanceId: "88776655",
      screenshotBase64: sampleBase64,
      status: "pending",
      createdAt: now,
    })
  );

  // Owner cannot self-approve
  await assertFails(
    aliceDb.collection("payment_requests").doc("bin_req_1").update({ status: "approved" })
  );

  // Admin can approve Binance request without senderNumber/trxId
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("admins").doc(ADMIN_UID).set({ role: "admin" });
  });
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  await assertSucceeds(
    adminDb.collection("payment_requests").doc("bin_req_1").update({ status: "approved" })
  );
});

test("dynamic packages & accepted payment sync: custom 60d package, subscription_packages, app_packages, accepted status", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("admins").doc(ADMIN_UID).set({ role: "admin" });
    await db.collection("users").doc(ALICE_UID).set({
      email: "alice@example.com",
      activeDeviceId: "dev_alice_1",
      planType: "none",
      hasUsedTrial: false,
      createdAt: new Date(Date.now() - 5000),
    });
    await db.collection("subscription_packages").doc("60d").set({
      name: "VIP 60 Days",
      price: 200,
      durationDays: 60,
      active: true,
    });
    await db.collection("app_packages").doc("7d").set({
      name: "Weekly 7 Days",
      price: 30,
      durationDays: 7,
      active: true,
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();

  await assertSucceeds(aliceDb.collection("subscription_packages").get());
  await assertSucceeds(aliceDb.collection("app_packages").get());
  await assertFails(aliceDb.collection("subscription_packages").doc("60d").update({ price: 1 }));

  const now = new Date(Date.now() - 1000);
  const batch = aliceDb.batch();
  batch.set(aliceDb.collection("used_trx_ids").doc("TRX60DAYS"), {
    uid: ALICE_UID,
    createdAt: now,
  });
  batch.set(aliceDb.collection("payment_requests").doc("req_60d"), {
    uid: ALICE_UID,
    userEmail: "alice@example.com",
    packageType: "60d",
    amount: 200,
    durationDays: 60,
    paymentMethod: "Nagad",
    senderNumber: "01712345678",
    trxId: "TRX60DAYS",
    status: "pending",
    createdAt: now,
  });
  await assertSucceeds(batch.commit());

  await assertSucceeds(
    adminDb.collection("payment_requests").doc("req_60d").update({ status: "accepted" })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      planType: "60d",
      expiresAt: new Date(Date.now() + 60 * 86400 * 1000),
      lastApprovedRequestId: "req_60d",
    })
  );
});

test("admin approvals with mixed-case/alias statuses and extra metadata allow owner sync via uid, userId, or userEmail", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("admins").doc(ADMIN_UID).set({ role: "admin" });
    await db.collection("users").doc(ALICE_UID).set({
      email: "alice@example.com",
      activeDeviceId: "dev_alice_1",
      planType: "none",
      hasUsedTrial: false,
      createdAt: new Date(Date.now() - 5000),
    });
    await db.collection("payment_requests").doc("req_userid_paid").set({
      userId: ALICE_UID,
      packageType: "30d",
      amount: 100,
      durationDays: 30,
      paymentMethod: "Nagad",
      senderNumber: "01712345678",
      trxId: "TRXPAID1",
      status: "pending",
      createdAt: new Date(Date.now() - 3000),
    });
    await db.collection("payment_requests").doc("req_email_completed").set({
      userEmail: "alice@example.com",
      packageType: "15d",
      amount: 50,
      durationDays: 15,
      paymentMethod: "bKash",
      senderNumber: "01812345678",
      trxId: "TRXCOMP1",
      status: "pending",
      createdAt: new Date(Date.now() - 2000),
    });
  });

  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, { email: "alice@example.com" }).firestore();

  // Admin approves using mixed-case alias + custom admin fields
  await assertSucceeds(
    adminDb.collection("payment_requests").doc("req_userid_paid").update({
      status: "Paid",
      approved: true,
      processedAt: new Date(),
      adminNote: "Verified Nagad TRX",
    })
  );

  await assertSucceeds(
    adminDb.collection("payment_requests").doc("req_email_completed").update({
      status: "Completed",
      approvedAt: new Date(),
    })
  );

  // Owner can sync via userId match + Paid status
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      planType: "30d",
      expiresAt: new Date(Date.now() + 30 * 86400 * 1000),
      lastApprovedRequestId: "req_userid_paid",
    })
  );

  // Owner can sync via userEmail match + Completed status
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      planType: "15d",
      expiresAt: new Date(Date.now() + 15 * 86400 * 1000),
      lastApprovedRequestId: "req_email_completed",
    })
  );
});

test("admin direct user profile updates (numeric/null expiresAt, custom fields) keep owner session login working", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("admins").doc(ADMIN_UID).set({ role: "admin" });
  });

  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, { email: "alice@example.com" }).firestore();

  // Admin creates user doc directly with numeric expiresAt & custom metadata
  await assertSucceeds(
    adminDb.collection("users").doc(ALICE_UID).set({
      email: "alice@example.com",
      activeDeviceId: "dev_alice_1",
      boundDeviceId: "dev_alice_1",
      planType: "30d",
      status: "active",
      expiresAt: Date.now() + 30 * 86400 * 1000,
      customNote: "VIP grant",
    })
  );

  // Owner updates activeSessionToken on login after admin direct edit
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      activeDeviceId: "dev_alice_1",
      activeSessionToken: "tok_abc_123",
    })
  );

  // Admin updates user doc with null expiresAt and durationDays
  await assertSucceeds(
    adminDb.collection("users").doc(ALICE_UID).update({
      expiresAt: null,
      durationDays: 15,
    })
  );

  // Owner can still update session token
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      activeSessionToken: "tok_def_456",
    })
  );
});


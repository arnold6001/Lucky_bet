import { createRequire } from "node:module";
import { test, before, after, beforeEach } from "node:test";
import fs from "node:fs";

const require = createRequire(import.meta.url);
const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ADMIN_UID = "admin_uid_1";
const ADMIN_EMAIL = "arnoldkipruto193@gmail.com";
const ALICE_UID = "alice_uid_1";
const BOB_UID = "bob_uid_2";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validUserPayload(uid, email = "alice@example.com") {
  const now = new Date(Date.now() - 1000);
  return {
    userId: uid,
    email,
    username: "Player_254",
    phoneNumber: "0712345678",
    balance: 100.0,
    totalDepositedDemo: 0.0,
    totalWithdrawnDemo: 0.0,
    referralCode: "LUCKY-2540",
    referralCount: 0,
    referralBonusEarned: 0.0,
    banned: false,
    role: "USER",
    createdAt: now,
    updatedAt: now,
  };
}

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
  if (testEnv) await testEnv.cleanup();
});

beforeEach(async () => {
  if (testEnv) await testEnv.clearFirestore();
});

test("Unauthenticated users cannot read or write any collection", async () => {
  const db = testEnv.unauthenticatedContext().firestore();
  await assertFails(db.collection("users").get());
  await assertFails(db.collection("users").doc(ALICE_UID).set(validUserPayload(ALICE_UID)));
  await assertFails(db.collection("pending_deposits").get());
  await assertFails(db.collection("app_config").doc("game").get());
});

test("Regular user can create & update own profile, cannot escalate role/ban or read others", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice@example.com",
    email_verified: true,
  }).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID, {
    email: "bob@example.com",
    email_verified: true,
  }).firestore();

  // Valid create
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).set(validUserPayload(ALICE_UID)));

  // Reject self-assigned ADMIN role on create
  await assertFails(
    bobDb.collection("users").doc(BOB_UID).set({
      ...validUserPayload(BOB_UID, "bob@example.com"),
      role: "ADMIN",
    })
  );

  // Reject unexpected @DocumentId `id` field
  await assertFails(
    bobDb.collection("users").doc(BOB_UID).set({
      ...validUserPayload(BOB_UID, "bob@example.com"),
      id: BOB_UID,
    })
  );

  // Reject listing all users as regular user
  await assertFails(aliceDb.collection("users").get());

  // Valid partial update by owner
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      balance: 150.0,
      phoneNumber: "0722111222",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject role escalation or ban toggle by owner
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      role: "ADMIN",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      banned: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject cross-user get/update
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      balance: 99999.0,
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Spoofed unverified admin email is rejected", async () => {
  const spoofDb = testEnv.authenticatedContext("spoof_uid", {
    email: ADMIN_EMAIL,
    email_verified: false,
  }).firestore();
  await assertFails(spoofDb.collection("users").get());
  await assertFails(
    spoofDb.collection("app_config").doc("game").set({
      rtpRate: 0.95,
      hourlyMood: "FAIR",
      autoMood: true,
      updatedBy: ADMIN_EMAIL,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Verified admin can list all users, ban/credit users, approve deposits, and update game config", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice@example.com",
    email_verified: true,
  }).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).set(validUserPayload(ALICE_UID)));

  // Admin can list all users
  await assertSucceeds(adminDb.collection("users").get());

  // Admin can credit balance & suspend user
  await assertSucceeds(
    adminDb.collection("users").doc(ALICE_UID).update({
      balance: 600.0,
      banned: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Banned user can no longer update own doc
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      balance: 700.0,
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // Pending deposit flow
  const now = new Date(Date.now() - 1000);
  await assertSucceeds(
    aliceDb.collection("pending_deposits").doc("dep-1").set({
      userId: ALICE_UID,
      username: "Player_254",
      phoneNumber: "0712345678",
      amount: 200.0,
      code: "QK123456",
      status: "PENDING",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Regular user can list own deposits with filter, cannot list all deposits
  await assertSucceeds(
    aliceDb.collection("pending_deposits").where("userId", "==", ALICE_UID).get()
  );
  await assertFails(aliceDb.collection("pending_deposits").get());

  // Admin can list all deposits and approve
  await assertSucceeds(adminDb.collection("pending_deposits").get());
  await assertSucceeds(
    adminDb.collection("pending_deposits").doc("dep-1").update({
      status: "APPROVED",
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // Admin cannot re-update terminal APPROVED deposit without admin check? Wait: terminal status is locked for non-PENDING
  await assertFails(
    adminDb.collection("pending_deposits").doc("dep-1").update({
      status: "REJECTED",
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // Admin can update app_config/game; regular user can only read
  await assertSucceeds(
    adminDb.collection("app_config").doc("game").set({
      rtpRate: 0.96,
      hourlyMood: "GENEROUS",
      autoMood: false,
      forcedMultiplier: 50.0,
      updatedBy: ADMIN_EMAIL,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertSucceeds(aliceDb.collection("app_config").doc("game").get());
  await assertFails(
    aliceDb.collection("app_config").doc("game").update({
      rtpRate: 0.99,
      updatedAt: new Date(Date.now() - 400),
    })
  );
});

test("Transactions subcollection is owner/admin readable and immutable", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice@example.com",
    email_verified: true,
  }).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID, {
    email: "bob@example.com",
    email_verified: true,
  }).firestore();

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("transactions").doc("tx-1").set({
      userId: ALICE_UID,
      type: "BONUS",
      amount: 100.0,
      balanceAfter: 100.0,
      description: "Welcome Free Bonus",
      createdAt: new Date(Date.now() - 1000),
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("transactions").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("transactions").get()
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("transactions").doc("tx-1").update({
      amount: 9999.0,
    })
  );
});

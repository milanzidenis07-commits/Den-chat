const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const DATABASE_ID = "ai-studio-android-cf1fe12c-fddf-49f2-9ab3-304e32a7f474";

const OWNER_UID = "owner_denis_01";
const OWNER_EMAIL = "milanzidenis07@gmail.com";
const ASHA_UID = "asha_female_02";
const BOB_UID = "bob_male_03";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function ownerDb(emailVerified = true) {
  return testEnv
    .authenticatedContext(OWNER_UID, {
      email: OWNER_EMAIL,
      email_verified: emailVerified,
    })
    .firestore(DATABASE_ID);
}

function userDb(uid, email = "user@example.com") {
  return testEnv
    .authenticatedContext(uid, {
      email,
      email_verified: true,
    })
    .firestore(DATABASE_ID);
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
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated user: denied all reads and writes", async () => {
  const unauth = testEnv.unauthenticatedContext().firestore(DATABASE_ID);
  await assertFails(unauth.collection("users").doc(OWNER_UID).get());
  await assertFails(unauth.collection("invite_codes").doc("DEN-4829-MK").get());
  await assertFails(
    unauth.collection("invite_codes").doc("DEN-4829-MK").set({
      code: "DEN-4829-MK",
      creatorUid: OWNER_UID,
      recipientLabel: "Asha",
      targetGender: "FEMALE",
      aiCompanionGender: "MALE",
      aiTone: "WARM",
      language: "SW",
      allowCustomGender: true,
      status: "ACTIVE",
      maxUses: 1,
      usedCount: 0,
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Email spoofing: unverified owner email cannot create invite codes or OWNER profile", async () => {
  const spoofedOwner = ownerDb(false);
  const now = new Date(Date.now() - 1000);
  await assertFails(
    spoofedOwner.collection("invite_codes").doc("DEN-SPOOF-01").set({
      code: "DEN-SPOOF-01",
      creatorUid: OWNER_UID,
      recipientLabel: "Spoof",
      targetGender: "FEMALE",
      aiCompanionGender: "NEUTRAL",
      aiTone: "WARM",
      language: "SW",
      allowCustomGender: true,
      status: "ACTIVE",
      maxUses: 1,
      usedCount: 0,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(
    spoofedOwner.collection("users").doc(OWNER_UID).set({
      userId: OWNER_UID,
      displayName: "Spoof",
      userGender: "MALE",
      aiCompanionGender: "FEMALE",
      aiTone: "WARM",
      language: "MIX",
      activatedCode: "OWNER",
      role: "OWNER",
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Verified Owner: can create profile, generate invite codes, list own codes, and revoke", async () => {
  const owner = ownerDb(true);
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    owner.collection("users").doc(OWNER_UID).set({
      userId: OWNER_UID,
      displayName: "Denis",
      userGender: "MALE",
      aiCompanionGender: "FEMALE",
      aiTone: "WARM",
      language: "MIX",
      customPersonaNote: "Jibu kwa ucheshi na heshima.",
      activatedCode: "OWNER",
      role: "OWNER",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    owner.collection("invite_codes").doc("DEN-ASHA-01").set({
      code: "DEN-ASHA-01",
      creatorUid: OWNER_UID,
      recipientLabel: "Asha",
      targetGender: "FEMALE",
      aiCompanionGender: "MALE",
      aiTone: "WARM",
      language: "SW",
      allowCustomGender: true,
      status: "ACTIVE",
      maxUses: 1,
      usedCount: 0,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Filtered query matching Kotlin repository succeeds
  await assertSucceeds(
    owner.collection("invite_codes").where("creatorUid", "==", OWNER_UID).get()
  );

  // Unfiltered list fails
  await assertFails(owner.collection("invite_codes").get());

  // Owner can revoke code
  await assertSucceeds(
    owner.collection("invite_codes").doc("DEN-ASHA-01").update({
      status: "REVOKED",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Recipient: cannot self-activate without valid invite code, nor escalate role", async () => {
  const asha = userDb(ASHA_UID, "asha@example.com");
  const now = new Date(Date.now() - 1000);

  // Cannot create profile with OWNER code
  await assertFails(
    asha.collection("users").doc(ASHA_UID).set({
      userId: ASHA_UID,
      displayName: "Asha",
      userGender: "FEMALE",
      aiCompanionGender: "MALE",
      aiTone: "WARM",
      language: "SW",
      activatedCode: "OWNER",
      role: "MEMBER",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Cannot list invite_codes
  await assertFails(asha.collection("invite_codes").get());
  await assertFails(
    asha.collection("invite_codes").where("creatorUid", "==", OWNER_UID).get()
  );
});

test("Recipient: atomic batch redemption of ACTIVE code succeeds and blocks reuse once REDEEMED", async () => {
  const owner = ownerDb(true);
  const t1 = new Date(Date.now() - 5000);

  await assertSucceeds(
    owner.collection("invite_codes").doc("DEN-GIFT-99").set({
      code: "DEN-GIFT-99",
      creatorUid: OWNER_UID,
      recipientLabel: "Asha",
      targetGender: "FEMALE",
      aiCompanionGender: "MALE",
      aiTone: "WARM",
      language: "SW",
      allowCustomGender: true,
      status: "ACTIVE",
      maxUses: 1,
      usedCount: 0,
      createdAt: t1,
      updatedAt: t1,
    })
  );

  const asha = userDb(ASHA_UID, "asha@example.com");
  // Exact lookup succeeds
  await assertSucceeds(asha.collection("invite_codes").doc("DEN-GIFT-99").get());

  // Atomic WriteBatch: update code + create user profile
  const t2 = new Date(Date.now() - 1000);
  const batch = asha.batch();
  batch.update(asha.collection("invite_codes").doc("DEN-GIFT-99"), {
    usedCount: 1,
    status: "REDEEMED",
    redeemedByUid: ASHA_UID,
    updatedAt: t2,
  });
  batch.set(asha.collection("users").doc(ASHA_UID), {
    userId: ASHA_UID,
    displayName: "Asha",
    userGender: "FEMALE",
    aiCompanionGender: "MALE",
    aiTone: "WARM",
    language: "SW",
    activatedCode: "DEN-GIFT-99",
    role: "MEMBER",
    createdAt: t2,
    updatedAt: t2,
  });
  await assertSucceeds(batch.commit());

  // Bob cannot reuse an already REDEEMED single-use code
  const bob = userDb(BOB_UID, "bob@example.com");
  const t3 = new Date(Date.now() - 500);
  const bobBatch = bob.batch();
  bobBatch.update(bob.collection("invite_codes").doc("DEN-GIFT-99"), {
    usedCount: 2,
    status: "REDEEMED",
    redeemedByUid: BOB_UID,
    updatedAt: t3,
  });
  bobBatch.set(bob.collection("users").doc(BOB_UID), {
    userId: BOB_UID,
    displayName: "Bob",
    userGender: "MALE",
    aiCompanionGender: "FEMALE",
    aiTone: "WARM",
    language: "SW",
    activatedCode: "DEN-GIFT-99",
    role: "MEMBER",
    createdAt: t3,
    updatedAt: t3,
  });
  await assertFails(bobBatch.commit());

  // Asha can update her own persona preferences but cannot escalate role
  await assertSucceeds(
    asha.collection("users").doc(ASHA_UID).update({
      aiTone: "PLAYFUL",
      updatedAt: new Date(Date.now() - 200),
    })
  );
  await assertFails(
    asha.collection("users").doc(ASHA_UID).update({
      role: "OWNER",
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Bob cannot read Asha's profile
  await assertFails(bob.collection("users").doc(ASHA_UID).get());
});

test("Chat messages subcollection: owner-isolated read/write and no shadow fields", async () => {
  const asha = userDb(ASHA_UID, "asha@example.com");
  const bob = userDb(BOB_UID, "bob@example.com");
  const now = new Date(Date.now() - 1000);

  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore(DATABASE_ID);
    await db.collection("invite_codes").doc("DEN-MSG-01").set({
      code: "DEN-MSG-01",
      creatorUid: OWNER_UID,
      recipientLabel: "Asha",
      targetGender: "FEMALE",
      aiCompanionGender: "MALE",
      aiTone: "WARM",
      language: "SW",
      allowCustomGender: true,
      status: "REDEEMED",
      maxUses: 1,
      usedCount: 1,
      redeemedByUid: ASHA_UID,
      createdAt: now,
      updatedAt: now,
    });
    await db.collection("users").doc(ASHA_UID).set({
      userId: ASHA_UID,
      displayName: "Asha",
      userGender: "FEMALE",
      aiCompanionGender: "MALE",
      aiTone: "WARM",
      language: "SW",
      activatedCode: "DEN-MSG-01",
      role: "MEMBER",
      createdAt: now,
      updatedAt: now,
    });
  });

  await assertSucceeds(
    asha.collection("users").doc(ASHA_UID).collection("messages").doc("msg_01").set({
      userId: ASHA_UID,
      sender: "USER",
      text: "Habari DEN CHAT!",
      userGenderSnapshot: "FEMALE",
      aiCompanionGenderSnapshot: "MALE",
      createdAt: now,
    })
  );

  await assertSucceeds(
    asha.collection("users").doc(ASHA_UID).collection("messages").get()
  );

  // Cross-user read & write rejected
  await assertFails(
    bob.collection("users").doc(ASHA_UID).collection("messages").get()
  );
  await assertFails(
    bob.collection("users").doc(ASHA_UID).collection("messages").doc("msg_02").set({
      userId: ASHA_UID,
      sender: "USER",
      text: "Hijack",
      userGenderSnapshot: "MALE",
      aiCompanionGenderSnapshot: "FEMALE",
      createdAt: now,
    })
  );

  // Extra @DocumentId `id` field rejected
  await assertFails(
    asha.collection("users").doc(ASHA_UID).collection("messages").doc("msg_03").set({
      id: "msg_03",
      userId: ASHA_UID,
      sender: "USER",
      text: "Invalid id field",
      userGenderSnapshot: "FEMALE",
      aiCompanionGenderSnapshot: "MALE",
      createdAt: now,
    })
  );
});

test("Owner can revoke an already REDEEMED code, blocking member writes until restored or replaced", async () => {
  const owner = ownerDb(true);
  const asha = userDb(ASHA_UID, "asha@example.com");
  const t1 = new Date(Date.now() - 5000);

  await assertSucceeds(
    owner.collection("invite_codes").doc("DEN-REVOKE-01").set({
      code: "DEN-REVOKE-01",
      creatorUid: OWNER_UID,
      recipientLabel: "Asha",
      targetGender: "FEMALE",
      aiCompanionGender: "MALE",
      aiTone: "WARM",
      language: "SW",
      allowCustomGender: true,
      status: "ACTIVE",
      maxUses: 1,
      usedCount: 0,
      createdAt: t1,
      updatedAt: t1,
    })
  );

  const t2 = new Date(Date.now() - 3000);
  const batch = asha.batch();
  batch.update(asha.collection("invite_codes").doc("DEN-REVOKE-01"), {
    usedCount: 1,
    status: "REDEEMED",
    redeemedByUid: ASHA_UID,
    updatedAt: t2,
  });
  batch.set(asha.collection("users").doc(ASHA_UID), {
    userId: ASHA_UID,
    displayName: "Asha",
    userGender: "FEMALE",
    aiCompanionGender: "MALE",
    aiTone: "WARM",
    language: "SW",
    activatedCode: "DEN-REVOKE-01",
    role: "MEMBER",
    createdAt: t2,
    updatedAt: t2,
  });
  await assertSucceeds(batch.commit());

  // Owner revokes the REDEEMED code
  await assertSucceeds(
    owner.collection("invite_codes").doc("DEN-REVOKE-01").update({
      status: "REVOKED",
      updatedAt: new Date(Date.now() - 2000),
    })
  );

  // Member can still observe their code status to see REVOKED
  await assertSucceeds(asha.collection("invite_codes").doc("DEN-REVOKE-01").get());

  // While REVOKED, member cannot update persona or send messages
  await assertFails(
    asha.collection("users").doc(ASHA_UID).update({
      aiTone: "CALM",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    asha.collection("users").doc(ASHA_UID).collection("messages").doc("msg_blocked").set({
      userId: ASHA_UID,
      sender: "USER",
      text: "Blocked message",
      userGenderSnapshot: "FEMALE",
      aiCompanionGenderSnapshot: "MALE",
      createdAt: new Date(Date.now() - 1000),
    })
  );

  // Owner restores access back to REDEEMED (1/1 usedCount unchanged)
  await assertSucceeds(
    owner.collection("invite_codes").doc("DEN-REVOKE-01").update({
      status: "REDEEMED",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Member can write messages and update profile again
  await assertSucceeds(
    asha.collection("users").doc(ASHA_UID).collection("messages").doc("msg_restored").set({
      userId: ASHA_UID,
      sender: "USER",
      text: "Access restored!",
      userGenderSnapshot: "FEMALE",
      aiCompanionGenderSnapshot: "MALE",
      createdAt: new Date(Date.now() - 200),
    })
  );
});

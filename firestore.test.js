const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_123";
const BOB_UID = "bob_uid_456";
const CHARLIE_UID = "charlie_uid_789";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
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

function nowMinus(ms = 2000) {
  return new Date(Date.now() - ms);
}

async function seedUser(uid, name, code, email) {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const ts = nowMinus(10000);
    await db.collection("users").doc(uid).set({
      userId: uid,
      email,
      displayName: name,
      friendCode: code,
      createdAt: ts,
      updatedAt: ts,
    });
    await db.collection("public_profiles").doc(uid).set({
      userId: uid,
      displayName: name,
      friendCode: code,
      bio: "Olá!",
      online: true,
      createdAt: ts,
      updatedAt: ts,
    });
    await db.collection("friend_codes").doc(code).set({
      userId: uid,
      displayName: name,
      createdAt: ts,
      updatedAt: ts,
    });
  });
}

test("Unauthenticated users cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const ts = nowMinus();

  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("public_profiles").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("friend_codes").doc("ALICE1").get());
  await assertFails(unauthDb.collection("chats").get());
  await assertFails(unauthDb.collection("friend_requests").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      email: "a@example.com",
      displayName: "Alice",
      friendCode: "ALICE1",
      createdAt: ts,
      updatedAt: ts,
    })
  );
});

test("User private profile, public profile, and friend code enforcement", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const ts = nowMinus(5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      email: "alice@example.com",
      displayName: "Alice Silva",
      friendCode: "ALICE12",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  await assertSucceeds(
    aliceDb.collection("public_profiles").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice Silva",
      friendCode: "ALICE12",
      bio: "Disponível para papo",
      online: true,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  await assertSucceeds(
    aliceDb.collection("friend_codes").doc("ALICE12").set({
      userId: ALICE_UID,
      displayName: "Alice Silva",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Ghost field & future timestamp rejected
  await assertFails(
    bobDb.collection("public_profiles").doc(BOB_UID).set({
      userId: BOB_UID,
      displayName: "Bob",
      friendCode: "BOB123",
      online: true,
      isAdmin: true,
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertFails(
    bobDb.collection("public_profiles").doc(BOB_UID).set({
      userId: BOB_UID,
      displayName: "Bob",
      friendCode: "BOB123",
      online: true,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: ts,
    })
  );

  // PII isolation: Bob cannot read Alice's private user doc, nor list public_profiles/friend_codes
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("public_profiles").get());
  await assertFails(bobDb.collection("friend_codes").get());

  // Bob CAN look up Alice's non-PII friend code & public profile by exact ID
  await assertSucceeds(bobDb.collection("friend_codes").doc("ALICE12").get());
  await assertSucceeds(bobDb.collection("public_profiles").doc(ALICE_UID).get());

  // Alice can partially update her own bio/online, cannot mutate friendCode or createdAt
  await assertSucceeds(
    aliceDb.collection("public_profiles").doc(ALICE_UID).update({
      bio: "No café",
      online: false,
      updatedAt: nowMinus(1000),
    })
  );
  await assertFails(
    aliceDb.collection("public_profiles").doc(ALICE_UID).update({
      friendCode: "HACKED",
      updatedAt: nowMinus(1000),
    })
  );
});

test("Friend request and friendship lifecycle with zero-trust isolation", async () => {
  await seedUser(ALICE_UID, "Alice", "ALICE1", "alice@example.com");
  await seedUser(BOB_UID, "Bob", "BOB123", "bob@example.com");
  await seedUser(CHARLIE_UID, "Charlie", "CHARL1", "charlie@example.com");

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const ts = nowMinus(4000);
  const reqId = `${ALICE_UID}_${BOB_UID}`;

  // Alice sends friend request to Bob
  await assertSucceeds(
    aliceDb.collection("friend_requests").doc(reqId).set({
      fromUid: ALICE_UID,
      fromName: "Alice",
      toUid: BOB_UID,
      toName: "Bob",
      participantUids: [ALICE_UID, BOB_UID],
      status: "pending",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Unfiltered list fails; scoped array-contains succeeds for Bob, excludes Charlie
  await assertFails(bobDb.collection("friend_requests").get());
  await assertSucceeds(
    bobDb
      .collection("friend_requests")
      .where("participantUids", "array-contains", BOB_UID)
      .get()
  );
  await assertFails(charlieDb.collection("friend_requests").doc(reqId).get());

  // Alice cannot accept her own sent request; Bob can accept
  await assertFails(
    aliceDb.collection("friend_requests").doc(reqId).update({
      status: "accepted",
      updatedAt: nowMinus(1000),
    })
  );
  await assertSucceeds(
    bobDb.collection("friend_requests").doc(reqId).update({
      status: "accepted",
      updatedAt: nowMinus(1000),
    })
  );

  // Bob creates friendship and direct chat
  const chatId = `dm_${ALICE_UID}_${BOB_UID}`;
  const friendshipId = `${ALICE_UID}_${BOB_UID}`;
  await assertSucceeds(
    bobDb.collection("friendships").doc(friendshipId).set({
      userAId: ALICE_UID,
      userAName: "Alice",
      userBId: BOB_UID,
      userBName: "Bob",
      participantUids: [ALICE_UID, BOB_UID],
      chatId,
      createdAt: nowMinus(900),
      updatedAt: nowMinus(900),
    })
  );
  await assertFails(charlieDb.collection("friendships").doc(friendshipId).get());
  await assertSucceeds(
    aliceDb
      .collection("friendships")
      .where("participantUids", "array-contains", ALICE_UID)
      .get()
  );
});

test("Chats, group invites, and messages subcollection parity and security", async () => {
  await seedUser(ALICE_UID, "Alice", "ALICE1", "alice@example.com");
  await seedUser(BOB_UID, "Bob", "BOB123", "bob@example.com");
  await seedUser(CHARLIE_UID, "Charlie", "CHARL1", "charlie@example.com");

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const ts = nowMinus(5000);
  const groupId = "grp_futebol_1";

  // Alice creates a group chat + invite code
  await assertSucceeds(
    aliceDb.collection("chats").doc(groupId).set({
      type: "group",
      title: "Galera do Futebol",
      createdBy: ALICE_UID,
      inviteCode: "FUTEBOL1",
      memberUids: [ALICE_UID],
      memberNames: { [ALICE_UID]: "Alice" },
      memberPhotos: {},
      lastMessageText: "Grupo criado!",
      lastMessageSenderId: ALICE_UID,
      lastMessageSenderName: "Alice",
      lastMessageAt: ts,
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertSucceeds(
    aliceDb.collection("group_invites").doc("FUTEBOL1").set({
      chatId: groupId,
      title: "Galera do Futebol",
      createdBy: ALICE_UID,
      createdAt: ts,
    })
  );

  // Unfiltered chat list fails; filtered succeeds
  await assertFails(aliceDb.collection("chats").get());
  await assertSucceeds(
    aliceDb.collection("chats").where("memberUids", "array-contains", ALICE_UID).get()
  );

  // Empty messages query aligned with rule works
  await assertSucceeds(
    aliceDb
      .collection("chats")
      .doc(groupId)
      .collection("messages")
      .where("memberUids", "array-contains", ALICE_UID)
      .get()
  );

  // Bob looks up invite and joins group
  await assertSucceeds(bobDb.collection("group_invites").doc("FUTEBOL1").get());
  await assertSucceeds(
    bobDb.collection("chats").doc(groupId).update({
      memberUids: [ALICE_UID, BOB_UID],
      memberNames: { [ALICE_UID]: "Alice", [BOB_UID]: "Bob" },
      updatedAt: nowMinus(3000),
    })
  );

  // Bob cannot delete Alice's group
  await assertFails(bobDb.collection("chats").doc(groupId).delete());

  // Alice sends a message with current memberUids
  const msgId = "msg_1";
  await assertSucceeds(
    aliceDb.collection("chats").doc(groupId).collection("messages").doc(msgId).set({
      chatId: groupId,
      senderId: ALICE_UID,
      senderName: "Alice",
      text: "E aí Bob, bora jogar hoje?",
      memberUids: [ALICE_UID, BOB_UID],
      createdAt: nowMinus(2000),
      updatedAt: nowMinus(2000),
    })
  );

  // Bob updates chat lastMessage preview & reacts to Alice's message
  await assertSucceeds(
    bobDb.collection("chats").doc(groupId).update({
      lastMessageText: "Bora!",
      lastMessageSenderId: BOB_UID,
      lastMessageSenderName: "Bob",
      lastMessageAt: nowMinus(1000),
      updatedAt: nowMinus(1000),
    })
  );
  await assertSucceeds(
    bobDb.collection("chats").doc(groupId).collection("messages").doc(msgId).update({
      reactions: { [BOB_UID]: "🔥" },
      updatedAt: nowMinus(900),
    })
  );

  // Bob cannot edit Alice's message text or delete Alice's message
  await assertFails(
    bobDb.collection("chats").doc(groupId).collection("messages").doc(msgId).update({
      text: "Editado pelo Bob",
      updatedAt: nowMinus(800),
    })
  );
  await assertFails(
    bobDb.collection("chats").doc(groupId).collection("messages").doc(msgId).delete()
  );

  // Charlie cannot read messages unfiltered, cannot read existing message directly, and filtered query returns 0 docs
  await assertFails(
    charlieDb.collection("chats").doc(groupId).collection("messages").get()
  );
  await assertFails(
    charlieDb.collection("chats").doc(groupId).collection("messages").doc(msgId).get()
  );
  const charlieSnap = await assertSucceeds(
    charlieDb
      .collection("chats")
      .doc(groupId)
      .collection("messages")
      .where("memberUids", "array-contains", CHARLIE_UID)
      .get()
  );
  if (!charlieSnap.empty) {
    throw new Error("Charlie should not receive any messages from Alice/Bob group");
  }
  await assertFails(
    charlieDb.collection("chats").doc(groupId).collection("messages").doc("msg_charlie").set({
      chatId: groupId,
      senderId: CHARLIE_UID,
      senderName: "Charlie",
      text: "Intruso",
      memberUids: [ALICE_UID, BOB_UID, CHARLIE_UID],
      createdAt: nowMinus(500),
      updatedAt: nowMinus(500),
    })
  );
});

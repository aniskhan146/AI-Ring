const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_001";
const BOB_UID = "bob_uid_002";
const CAROL_UID = "carol_uid_003";
const CHAT_ID = [ALICE_UID, BOB_UID].sort().join("_");

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function pastTime(offsetMs = 2000) {
  return new Date(Date.now() - offsetMs);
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

test("Unauthenticated users are blocked from all collections", async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauth.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauth.collection("users").where("user_handle", "==", "alice").limit(1).get()
  );
  await assertFails(unauth.collection("chats").doc(CHAT_ID).get());
  await assertFails(unauth.collection("calls").doc("call_1").get());
});

test("User profile creation, handle validation, immutability, and bounded search", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();

  const created = pastTime(5000);
  await assertSucceeds(
    alice.collection("users").doc(ALICE_UID).set({
      display_name: "Alice",
      user_handle: "alice_dev",
      is_agent: false,
      avatar_emoji: "👤",
      created_at: created,
    })
  );

  // Reject uppercase handle or invalid chars
  await assertFails(
    bob.collection("users").doc(BOB_UID).set({
      display_name: "Bob",
      user_handle: "Bob-Invalid",
      is_agent: false,
      avatar_emoji: "👤",
      created_at: created,
    })
  );

  // Reject ghost field
  await assertFails(
    bob.collection("users").doc(BOB_UID).set({
      display_name: "Bob",
      user_handle: "bob_valid",
      is_agent: false,
      avatar_emoji: "👤",
      created_at: created,
      role: "admin",
    })
  );

  // Reject client self-assigning is_agent = true
  await assertFails(
    bob.collection("users").doc(BOB_UID).set({
      display_name: "Fake Agent",
      user_handle: "fake_agent",
      is_agent: true,
      avatar_emoji: "🤖",
      created_at: created,
    })
  );

  // Valid update of display_name
  await assertSucceeds(
    alice.collection("users").doc(ALICE_UID).update({
      display_name: "Alice Nguyen",
    })
  );

  // Reject immutable created_at update
  await assertFails(
    alice.collection("users").doc(ALICE_UID).update({
      created_at: pastTime(1000),
    })
  );

  // Bounded handle search succeeds; unbounded list fails
  await assertSucceeds(
    bob.collection("users").where("user_handle", "==", "alice_dev").limit(1).get()
  );
  await assertFails(bob.collection("users").get());
});

test("Private secrets are strictly owner-only and validate airing_ token format", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();
  const token = "airing_0123456789abcdef0123456789abcdef";

  await assertSucceeds(
    alice
      .collection("users")
      .doc(ALICE_UID)
      .collection("private")
      .doc("secrets")
      .set({
        agent_token: token,
        updated_at: pastTime(),
      })
  );

  await assertSucceeds(
    alice
      .collection("users")
      .doc(ALICE_UID)
      .collection("private")
      .doc("secrets")
      .get()
  );

  // Cross-user access denied
  await assertFails(
    bob
      .collection("users")
      .doc(ALICE_UID)
      .collection("private")
      .doc("secrets")
      .get()
  );

  // Invalid token format denied
  await assertFails(
    alice
      .collection("users")
      .doc(ALICE_UID)
      .collection("private")
      .doc("secrets")
      .update({
        agent_token: "bad_token",
        updated_at: pastTime(500),
      })
  );
});

test("Contacts are strictly owner-only with immutable added_at", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(
    alice
      .collection("users")
      .doc(ALICE_UID)
      .collection("contacts")
      .doc(BOB_UID)
      .set({
        contact_uid: BOB_UID,
        display_name: "Jarvis AI",
        user_handle: "jarvis_ai",
        is_agent: true,
        added_at: pastTime(5000),
      })
  );

  await assertSucceeds(
    alice.collection("users").doc(ALICE_UID).collection("contacts").get()
  );

  // Bob cannot read or write Alice's contacts
  await assertFails(
    bob.collection("users").doc(ALICE_UID).collection("contacts").get()
  );

  // Cannot mutate added_at
  await assertFails(
    alice
      .collection("users")
      .doc(ALICE_UID)
      .collection("contacts")
      .doc(BOB_UID)
      .update({
        added_at: pastTime(500),
      })
  );
});

test("1-on-1 chats and immutable multimodal messages enforce participant isolation", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();
  const carol = testEnv.authenticatedContext(CAROL_UID).firestore();

  // Create chat room
  await assertSucceeds(
    alice.collection("chats").doc(CHAT_ID).set({
      participants: [ALICE_UID, BOB_UID].sort(),
      last_message: "Hello!",
      last_message_type: "text",
      updated_at: pastTime(4000),
    })
  );

  // Query user's chats using array-contains
  await assertSucceeds(
    alice.collection("chats").where("participants", "array-contains", ALICE_UID).get()
  );
  await assertFails(alice.collection("chats").get());

  // Carol cannot read chat
  await assertFails(carol.collection("chats").doc(CHAT_ID).get());

  // Alice sends text message
  await assertSucceeds(
    alice.collection("chats").doc(CHAT_ID).collection("messages").doc("msg_1").set({
      sender_uid: ALICE_UID,
      sender_name: "Alice",
      type: "text",
      text: "Hello Bob!",
      created_at: pastTime(3000),
    })
  );

  // Bob sends voice message with inline base64
  await assertSucceeds(
    bob.collection("chats").doc(CHAT_ID).collection("messages").doc("msg_2").set({
      sender_uid: BOB_UID,
      sender_name: "Bob",
      type: "voice",
      media_base64: "AAAAHGZ0eXBNNEFf",
      mime_type: "audio/mp4",
      duration_sec: 4,
      created_at: pastTime(2000),
    })
  );

  // Messages are immutable
  await assertFails(
    alice
      .collection("chats")
      .doc(CHAT_ID)
      .collection("messages")
      .doc("msg_1")
      .update({ text: "Edited" })
  );

  // Carol cannot read or write messages
  await assertFails(
    carol.collection("chats").doc(CHAT_ID).collection("messages").get()
  );

  // Cannot mutate participants on chat update
  await assertFails(
    alice.collection("chats").doc(CHAT_ID).update({
      participants: [ALICE_UID, CAROL_UID].sort(),
      last_message: "Hijack",
      last_message_type: "text",
      updated_at: pastTime(500),
    })
  );
});

test("WebRTC call signaling enforces monotonic transitions, immutable metadata, and ICE ownership", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();
  const carol = testEnv.authenticatedContext(CAROL_UID).firestore();
  const callId = "call_001";

  // Alice places outgoing call to Bob
  await assertSucceeds(
    alice.collection("calls").doc(callId).set({
      caller_uid: ALICE_UID,
      caller_name: "Alice",
      target_uid: BOB_UID,
      target_name: "Bob",
      status: "ringing",
      offer: { type: "offer", sdp: "v=0\r\no=- 123 2 IN IP4 127.0.0.1\r\n" },
      answer: null,
      created_at: pastTime(5000),
    })
  );

  // Bob queries incoming ringing calls
  await assertSucceeds(
    bob
      .collection("calls")
      .where("target_uid", "==", BOB_UID)
      .where("status", "==", "ringing")
      .get()
  );

  // Carol cannot view call
  await assertFails(carol.collection("calls").doc(callId).get());

  // Alice writes caller ICE candidate; Bob cannot write to callerCandidates
  await assertSucceeds(
    alice.collection("calls").doc(callId).collection("callerCandidates").doc("cand_1").set({
      candidate: "candidate:1 1 UDP 2122252543 192.168.1.2 54321 typ host",
      sdpMid: "0",
      sdpMLineIndex: 0,
    })
  );
  await assertFails(
    bob.collection("calls").doc(callId).collection("callerCandidates").doc("cand_bad").set({
      candidate: "candidate:1 1 UDP 2122252543 192.168.1.2 54321 typ host",
      sdpMid: "0",
      sdpMLineIndex: 0,
    })
  );

  // Caller cannot accept their own call
  await assertFails(
    alice.collection("calls").doc(callId).update({
      status: "accepted",
      answer: { type: "answer", sdp: "v=0\r\n" },
    })
  );

  // Bob accepts call with SDP answer
  await assertSucceeds(
    bob.collection("calls").doc(callId).update({
      status: "accepted",
      answer: { type: "answer", sdp: "v=0\r\no=- 456 2 IN IP4 127.0.0.1\r\n" },
    })
  );

  // Bob writes callee ICE candidate
  await assertSucceeds(
    bob.collection("calls").doc(callId).collection("calleeCandidates").doc("cand_2").set({
      candidate: "candidate:2 1 UDP 2122252543 192.168.1.3 54322 typ host",
      sdpMid: "0",
      sdpMLineIndex: 0,
    })
  );

  // Cannot go backwards from accepted to ringing or declined
  await assertFails(
    bob.collection("calls").doc(callId).update({ status: "declined" })
  );

  // Alice ends the accepted call
  await assertSucceeds(
    alice.collection("calls").doc(callId).update({ status: "ended" })
  );

  // Terminal state lock: ended call cannot be updated again
  await assertFails(
    bob.collection("calls").doc(callId).update({ status: "accepted" })
  );
});

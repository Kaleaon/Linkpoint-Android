import { readFileSync } from 'node:fs';
import { before, beforeEach, after, test } from 'node:test';
import assert from 'node:assert/strict';
import { initializeTestEnvironment, assertSucceeds, assertFails } from '@firebase/rules-unit-testing';
import {
  doc, collection, collectionGroup, getDoc, getDocs, setDoc, updateDoc, deleteDoc,
  query, where, Timestamp, serverTimestamp, deleteField,
} from 'firebase/firestore';

// Safety: this suite has no real project configuration, service-account key, login, or user
// data. It is hard-wired to a synthetic demo project and the local emulator only.
const projectId = 'demo-linkpoint-rules';
const host = '127.0.0.1';
const port = 18085;
const ruleFile = '../../firestore.rules';
let env;
const alice = 'test-alice';
const bob = 'test-bob';
const charlie = 'test-charlie';
const oldTime = Timestamp.fromDate(new Date('2000-01-01T00:00:00Z'));
const futureTime = Timestamp.fromDate(new Date('2090-01-01T00:00:00Z'));
const userDoc = (db, uid = alice) => doc(db, 'users', uid);
const auth = (uid = alice) => env.authenticatedContext(uid, {
  email: uid + '@example.invalid',
  email_verified: false,
  firebase: { sign_in_provider: 'password', identities: { email: [uid + '@example.invalid'] } },
}).firestore();
const anon = () => env.unauthenticatedContext().firestore();
const profile = (uid = alice, overrides = {}) => ({
  uid, email: uid + '@example.invalid', displayName: 'Synthetic User', photoUrl: null,
  providerIds: ['firebase', 'password'],
  createdAt: serverTimestamp(), lastSignInAt: serverTimestamp(),
  ...overrides,
});
async function seed(uid = alice) {
  await env.withSecurityRulesDisabled(async (ctx) => {
    await setDoc(userDoc(ctx.firestore(), uid), profile(uid, {
      createdAt: oldTime, lastSignInAt: oldTime,
    }));
  });
}

before(async () => {
  assert.ok(projectId.startsWith('demo-'));
  env = await initializeTestEnvironment({
    projectId,
    firestore: { host, port, rules: readFileSync(new URL(ruleFile, import.meta.url), 'utf8') },
  });
});
beforeEach(async () => { await env.clearFirestore(); });
after(async () => { if (env) await env.cleanup(); });

test('anonymous CRUD and list are denied', async () => {
  await seed();
  const db = anon();
  await assertFails(getDoc(userDoc(db)));
  await assertFails(setDoc(userDoc(db, charlie), profile(charlie)));
  await assertFails(updateDoc(userDoc(db), { displayName: 'intrusion' }));
  await assertFails(deleteDoc(userDoc(db)));
  await assertFails(getDocs(collection(db, 'users')));
});
test('cross-user CRUD and list are denied, even with owner filter', async () => {
  await seed(bob);
  const db = auth();
  await assertFails(getDoc(userDoc(db, bob)));
  await assertFails(setDoc(userDoc(db, charlie), profile(charlie)));
  await assertFails(updateDoc(userDoc(db, bob), { displayName: 'intrusion' }));
  await assertFails(deleteDoc(userDoc(db, bob)));
  await assertFails(getDocs(collection(db, 'users')));
  await assertFails(getDocs(query(collection(db, 'users'), where('uid', '==', alice))));
  await assertFails(getDocs(collectionGroup(db, 'users')));
});
test('owner may create/get/update/delete their profile', async () => {
  const db = auth();
  const ref = userDoc(db);
  await assertSucceeds(setDoc(ref, profile()));
  const created = await assertSucceeds(getDoc(ref));
  assert.ok(created.exists());
  assert.equal(created.data().uid, alice);
  assert.ok(created.data().createdAt instanceof Timestamp);
  await assertSucceeds(updateDoc(ref, { displayName: 'Updated Synthetic User', lastSignInAt: serverTimestamp() }));
  const updated = await assertSucceeds(getDoc(ref));
  assert.equal(updated.data().displayName, 'Updated Synthetic User');
  assert.ok(updated.data().createdAt.isEqual(created.data().createdAt));
  await assertSucceeds(deleteDoc(ref));
  assert.equal((await assertSucceeds(getDoc(ref))).exists(), false);
});
test('other collections and nested user paths deny access', async () => {
  const db = auth();
  for (const ref of [doc(db, 'admin', alice), doc(db, 'users', alice, 'settings', 'private')]) {
    await env.withSecurityRulesDisabled(async (ctx) => {
      await setDoc(doc(ctx.firestore(), ref.path), { synthetic: true });
    });
    await assertFails(getDoc(ref));
    await assertFails(setDoc(ref, { synthetic: false }));
    await assertFails(updateDoc(ref, { synthetic: false }));
    await assertFails(deleteDoc(ref));
    const createRef = doc(db, ref.path.replace(/[^/]+$/, 'new'));
    await assertFails(setDoc(createRef, { synthetic: true }));
  }
  await assertFails(getDocs(collection(db, 'admin')));
  await assertFails(getDocs(collection(db, 'users', alice, 'settings')));
});
test('privileged fields denied on own create and update', async () => {
  const ref = userDoc(auth());
  const fields = { role: 'admin', admin: true, isAdmin: true, claims: { admin: true }, customClaims: { admin: true }, permissions: ['*'] };
  for (const [key, value] of Object.entries(fields)) {
    await assertFails(setDoc(ref, profile(alice, { [key]: value })));
  }
  await seed();
  for (const [key, value] of Object.entries(fields)) {
    await assertFails(updateDoc(ref, { [key]: value, lastSignInAt: serverTimestamp() }));
  }
});
test('uid and createdAt are immutable and required', async () => {
  const ref = userDoc(auth());
  await assertFails(setDoc(ref, profile(alice, { uid: bob })));
  await assertFails(setDoc(ref, profile(alice, { createdAt: 'not timestamp' })));
  const missingUid = profile();
  delete missingUid.uid;
  await assertFails(setDoc(ref, missingUid));
  await seed();
  await assertFails(updateDoc(ref, { uid: bob, lastSignInAt: serverTimestamp() }));
  await assertFails(updateDoc(ref, { createdAt: futureTime, lastSignInAt: serverTimestamp() }));
  await assertFails(updateDoc(ref, { createdAt: deleteField(), lastSignInAt: serverTimestamp() }));
});
test('invalid types, size limits, missing fields rejected', async () => {
  const ref = userDoc(auth());
  const malformed = [
    { email: false }, { email: 'x'.repeat(255) },
    { displayName: 45 }, { displayName: 'x'.repeat(121) },
    { photoUrl: { url: 'invalid' } }, { photoUrl: 'x'.repeat(2049) },
    { providerIds: 'password' }, { providerIds: Array(9).fill('password') },
    { lastSignInAt: 'not timestamp' },
  ];
  for (const patch of malformed) await assertFails(setDoc(ref, profile(alice, patch)));
  for (const key of ['email', 'displayName', 'photoUrl', 'providerIds', 'createdAt', 'lastSignInAt']) {
    const data = profile();
    delete data[key];
    await assertFails(setDoc(ref, data));
  }
  await seed();
  for (const patch of malformed) await assertFails(updateDoc(ref, patch));
  for (const key of ['email', 'displayName', 'photoUrl', 'providerIds', 'lastSignInAt']) {
    await assertFails(updateDoc(ref, { [key]: deleteField() }));
  }
});

// These explicit hardening assertions test the desired trusted-metadata invariant, not
// merely the current rule's field-type shape checks. A failure here is a policy gap.
for (const [kind, stamp] of [['past', oldTime], ['future', futureTime]]) {
  test('forged createdAt ' + kind + ' timestamps denied on create', async () => {
    await assertFails(setDoc(userDoc(auth()), profile(alice, { createdAt: stamp })));
  });
  test('forged lastSignInAt ' + kind + ' timestamps denied on create', async () => {
    await assertFails(setDoc(userDoc(auth()), profile(alice, { lastSignInAt: stamp })));
  });
  test('forged lastSignInAt ' + kind + ' timestamps denied on update', async () => {
    await seed();
    const forged = kind === 'past' ? Timestamp.fromMillis(1) : stamp;
    await assertFails(updateDoc(userDoc(auth()), { lastSignInAt: forged }));
  });
}
test('owner cannot update while preserving a stale lastSignInAt', async () => {
  await seed();
  await assertFails(updateDoc(userDoc(auth()), { displayName: 'New name' }));
});

for (const [kind, providers] of [
  ['non-string list members', [{ admin: true }, 17, null]],
  ['unknown provider IDs', ['firebase', 'administrator']],
  ['duplicate provider IDs', ['firebase', 'password', 'password']],
]) {
  test('providerIds rejects ' + kind + ' on create', async () => {
    await assertFails(setDoc(userDoc(auth()), profile(alice, { providerIds: providers })));
  });
  test('providerIds rejects ' + kind + ' on update', async () => {
    await seed();
    await assertFails(updateDoc(userDoc(auth()), { providerIds: providers, lastSignInAt: serverTimestamp() }));
  });
}
test('supported provider names are client-declared metadata, not proof of Auth linkage', async () => {
  const ref = userDoc(auth()); // password-only token
  await assertSucceeds(setDoc(ref, profile(alice, { providerIds: ['firebase', 'password', 'google.com'] })));
  assert.deepEqual((await assertSucceeds(getDoc(ref))).data().providerIds, ['firebase', 'password', 'google.com']);
});
test('nullable optional metadata and Google profile are accepted', async () => {
  const uid = 'test-google';
  const db = env.authenticatedContext(uid, {
    email: 'google@example.invalid',
    email_verified: true,
    firebase: { sign_in_provider: 'google.com', identities: { email: ['google@example.invalid'], 'google.com': ['synthetic-google-id'] } },
  }).firestore();
  const ref = userDoc(db, uid);
  await assertSucceeds(setDoc(ref, profile(uid, {
    email: null, displayName: null, photoUrl: null, providerIds: ['firebase', 'google.com'],
  })));
  await assertSucceeds(updateDoc(ref, { displayName: 'Synthetic Google User', lastSignInAt: serverTimestamp() }));
});

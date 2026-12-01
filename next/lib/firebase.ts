import { getApp, getApps, initializeApp } from "firebase/app";
import { connectAuthEmulator, getAuth } from "firebase/auth";
import {
  connectFirestoreEmulator,
  getFirestore,
  initializeFirestore,
  persistentLocalCache,
  persistentMultipleTabManager,
} from "firebase/firestore";
// Public Firebase client identifiers; access is enforced by Auth and Firestore rules.
const emulated = process.env.NODE_ENV !== "production" && process.env.NEXT_PUBLIC_LOGIT_EMULATORS === "1";
const config = emulated ? {
  apiKey: "local-demo-key",
  authDomain: "demo-logit.firebaseapp.com",
  projectId: "demo-logit",
  appId: "local-demo-app",
} : {
  apiKey: process.env.NEXT_PUBLIC_FIREBASE_API_KEY,
  authDomain: process.env.NEXT_PUBLIC_FIREBASE_AUTH_DOMAIN,
  projectId: process.env.NEXT_PUBLIC_FIREBASE_PROJECT_ID,
  storageBucket: process.env.NEXT_PUBLIC_FIREBASE_STORAGE_BUCKET,
  messagingSenderId: process.env.NEXT_PUBLIC_FIREBASE_MESSAGING_SENDER_ID,
  appId: process.env.NEXT_PUBLIC_FIREBASE_APP_ID,
};
const app = emulated
  ? getApps().find(app => app.name === "logit-local-fixture") ?? initializeApp(config, "logit-local-fixture")
  : getApps().some(app => app.name === "[DEFAULT]") ? getApp() : initializeApp(config);
export const auth = getAuth(app);
if (emulated && typeof window !== "undefined" && !auth.emulatorConfig) connectAuthEmulator(auth, "http://127.0.0.1:9099", { disableWarnings: true });
export const db = (() => {
  if (typeof window === "undefined") return getFirestore(app);
  if (emulated) {
    const existing = (globalThis as { logitFixtureDb?: ReturnType<typeof getFirestore> }).logitFixtureDb;
    if (existing) return existing;
    const fixtureDb = getFirestore(app);
    connectFirestoreEmulator(fixtureDb, "127.0.0.1", 8080);
    (globalThis as { logitFixtureDb?: ReturnType<typeof getFirestore> }).logitFixtureDb = fixtureDb;
    return fixtureDb;
  }
  try {
    return initializeFirestore(app, {
      localCache: persistentLocalCache({
        tabManager: persistentMultipleTabManager(),
      }),
    });
  } catch {
    return getFirestore(app);
  }
})();

import {
  connectFirestoreEmulator,
  getFirestore,
  initializeFirestore,
  persistentLocalCache,
  persistentMultipleTabManager,
} from "firebase/firestore";
import { app, emulated } from "./firebase-app";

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

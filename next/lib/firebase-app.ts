import { getApp, getApps, initializeApp } from "firebase/app";

// Public Firebase client identifiers; access is enforced by Auth and Firestore rules.
export const emulated =
  process.env.NODE_ENV !== "production" &&
  process.env.NEXT_PUBLIC_LOGIT_EMULATORS === "1";

const config = emulated
  ? {
      apiKey: "local-demo-key",
      authDomain: "demo-logit.firebaseapp.com",
      projectId: "demo-logit",
      appId: "local-demo-app",
    }
  : {
      apiKey: process.env.NEXT_PUBLIC_FIREBASE_API_KEY,
      authDomain: process.env.NEXT_PUBLIC_FIREBASE_AUTH_DOMAIN,
      projectId: process.env.NEXT_PUBLIC_FIREBASE_PROJECT_ID,
      storageBucket: process.env.NEXT_PUBLIC_FIREBASE_STORAGE_BUCKET,
      messagingSenderId: process.env.NEXT_PUBLIC_FIREBASE_MESSAGING_SENDER_ID,
      appId: process.env.NEXT_PUBLIC_FIREBASE_APP_ID,
    };

export const app = emulated
  ? (getApps().find((candidate) => candidate.name === "logit-local-fixture") ??
    initializeApp(config, "logit-local-fixture"))
  : getApps().some((candidate) => candidate.name === "[DEFAULT]")
    ? getApp()
    : initializeApp(config);

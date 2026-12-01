import { cert, getApps, initializeApp } from "firebase-admin/app";
import { getAuth } from "firebase-admin/auth";
import { getFirestore } from "firebase-admin/firestore";

export function firebaseAdmin() {
  const emulator = process.env.FIRESTORE_EMULATOR_HOST;
  const authEmulator = process.env.FIREBASE_AUTH_EMULATOR_HOST;
  if ((emulator || authEmulator) && process.env.NODE_ENV === "production") throw new Error("Emulators are disabled in production");
  if (authEmulator && !emulator) throw new Error("Connect the Firestore emulator when emulating Auth");
  const credentials = process.env.FIREBASE_ADMIN_CREDENTIALS;
  if (!emulator && !credentials) throw new Error("Firebase Admin is not configured");
  const app = getApps().find(app => app.name === "logit-admin") ?? initializeApp(
    emulator ? { projectId: process.env.GCLOUD_PROJECT ?? "demo-logit" }
      : { credential: cert(JSON.parse(credentials!)) }, "logit-admin",
  );
  return { auth: getAuth(app), db: getFirestore(app) };
}

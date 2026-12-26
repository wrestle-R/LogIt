import { connectAuthEmulator, getAuth } from "firebase/auth";
import { app, emulated } from "./firebase-app";

export const auth = getAuth(app);
if (emulated && typeof window !== "undefined" && !auth.emulatorConfig) {
  connectAuthEmulator(auth, "http://127.0.0.1:9099", { disableWarnings: true });
}

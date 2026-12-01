import { firebaseAdmin } from "../firebase-admin";
import { fixtureEmbedId, fixtureOwner } from "./fixture-data";
import { sampleActivities } from "./embeds";
import { embeds } from "./embed-server";
import { changeSettings } from "./manage";

async function seed() {
  if (process.env.NODE_ENV === "production"
    || process.env.FIRESTORE_EMULATOR_HOST !== "127.0.0.1:8080"
    || process.env.FIREBASE_AUTH_EMULATOR_HOST !== "127.0.0.1:9099"
    || (process.env.GCLOUD_PROJECT ?? "demo-logit") !== "demo-logit") {
    throw new Error("The fixture only runs against both local demo-logit emulators");
  }
  const { auth, db } = firebaseAdmin();
  const { uid } = fixtureOwner;
  await auth.createUser({ ...fixtureOwner, displayName: "Developer fixture" }).catch(error => {
    if (error.code !== "auth/uid-already-exists") throw error;
  });
  const activities = sampleActivities();
  await Promise.all([...activities].map(([id, item], order) => db.collection("habits").doc(id).set({ ...item,
    userId: uid, order, completions: Object.keys(item.dailyCounts ?? {}),
  })));
  await changeSettings(db, uid, { enabled: true, detectedZone: "UTC" });
  const example = embeds(db).doc(fixtureEmbedId);
  if (!(await example.get()).exists) await example.create({
    uid, createdAt: Date.now(), template: "month", title: "Reading calendar", activities: [{ id: "sample-0", title: "Books" }],
    field: "daily", footer: true, theme: "light",
  });
  console.log("Seeded demo-logit. Open /developer/fixture on the emulator-connected dev server.");
}

seed().catch(error => { console.error(error); process.exitCode = 1; });

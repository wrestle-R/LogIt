# LogIt Developer tools

Turn on Developer tools under **Settings → Advanced** in the signed-in website. Turning it off pauses all of your public embeds and integrations. Revoke individual links or connections to stop them permanently.

For a local demo with sample activities and no Firebase credentials or writes:

```sh
cd next
npm ci
npm run dev -- --hostname 127.0.0.1 --port 3034
```

Open `http://127.0.0.1:3034/developer/demo`. The sample workspace resets when reloaded. The sandbox itself also runs entirely in the browser, even on a signed-in account.

## Embeds

Pick a chart and confirm the public activity, title and field before publishing. The current templates each require one field. Multi-activity templates accept two to six activities. You can choose a dark, light or transparent appearance and edit or revoke each embed in the gallery.

Each saved embed provides `/embed/{id}/iframe`, `/svg`, `/json` and `/live` links. Anyone with the link can read the selected fields, so use public titles you are comfortable sharing. Achievements are private until published this way.

Use the live endpoint with `EventSource`. Listen for `change` to receive the current projection and subsequent changes. Listen for `revoked` to clear the chart and close the stream. A short transport comment marks the connection. Reconnecting with the browser's `Last-Event-ID` suppresses an unchanged snapshot. The server watches the selected Firestore documents and deduplicates the public projection. One local timer checks the account's date boundary for charts that depend on today. Open-stream counts reflect expiring leases. The per-embed limit is 20 concurrent streams, with a maximum stream duration of four minutes before transport reconnection. SVG is a snapshot and its cache behavior also depends on the embedding host.

## Automation

`POST /api/v1/counts` requires a bearer API key and an `Idempotency-Key` of 8–128 characters. It accepts 1–20 entries and a positive integer count of 1–100 per entry. Count defaults to 1. One batch can include multiple selected activities. Use the activity document ID shown in Connections.

```sh
curl -X POST "$LOGIT_URL/api/v1/counts" \
  -H "Authorization: Bearer $LOGIT_API_KEY" \
  -H "Idempotency-Key: shortcut-event-0001" \
  -H "Content-Type: application/json" \
  -d '{"entries":[{"activityId":"YOUR_ACTIVITY_ID","count":2}]}'
```

Reuse the same key and request body when retrying an event. A successful retry returns the original result, even after the account's date changes. A different batch using that key returns 409 while hourly quota remains. Requests over the quota return 429. The account timezone is initially detected in the browser. A new browser timezone only replaces it after confirmation. Each connection can process up to 120 new requests per hour. Exact replays count toward lifetime usage and return their saved response without consuming hourly quota. Usage counts REST requests attributed to a valid key and MCP tool calls that reach LogIt. An audit event records each successful batch once. Existing `logOps` values continue to deduplicate app queue operations.

## MCP

Use the canonical `https://YOUR_HOST/api/mcp` as a Streamable HTTP MCP endpoint. Clients can discover the OAuth resource and authorization metadata. Public clients dynamically register an exact redirect and use authorization code with PKCE S256. The owner approves individual activities and requested read or write scopes. The resulting bearer token is bound to the MCP resource and expires in one hour. Reconnect to authorize again, or revoke the grant in Connections.

- `list_activities` and `get_activity_stats` require the read grant.
- `add_count` requires the write grant. Pass `entries` and `idempotencyKey` with the same contract as REST.

OAuth and transport follow the [MCP authorization specification](https://modelcontextprotocol.io/specification/2025-11-25/basic/authorization) and the [mcp-handler adapter](https://github.com/vercel-labs/mcp-handler).

## Backups

The export includes the signed-in profile, cloud activity counts, legacy completion dates, archived activities, achievements, Developer tools settings, embed configuration, connection usage, reminder metadata and automation audit events. The ZIP contains the same JSON plus activity, count, achievement and account CSVs. It excludes credential material and device-only data. Cloud-synced sleep intervals are included in activity backups. Device-only tracking settings are excluded. Records hard-deleted before archiving began are unavailable.

The importer previews active and deleted records, repeats within a backup, records already present and conflicts. For deleted rows the owner explicitly chooses to skip, archive, or import as active when the ID is unused. No import choice overwrites an existing live or archived record. Imports apply activity and achievement data only. Connection, embed, reminder, settings and audit metadata are for reference. The import limit is 450 combined activity and achievement records and a 4 MB request. Downloaded exports can exceed those limits. Split a large backup while preserving the `logit.backup.v1` format. A preview must still match at apply time.

## Configuration and checks

- Configure the public Firebase settings and `FIREBASE_ADMIN_CREDENTIALS` in `.env.example` using the same Firebase project as the app. Set `LOGIT_PUBLIC_ORIGIN` to the canonical HTTPS origin for production OAuth and MCP.
- Review `firestore.rules` against deployed rules before release. Deploy web and Android archive support in coordination with the rules. Old clients that attempt hard deletes will get a permission error once the rules require the archive transaction. Version 0.9.0 also requires permission to restore the exact snapshot or permanently remove an inactive archive. A live record blocks both actions. There is no automatic purge.
- Run `npm test`, `npx next typegen && npm run typecheck` and `npm run build` from `next`.

Start the local Firestore and Auth emulators from the repository root:

```sh
firebase emulators:start --only firestore,auth --project demo-logit
```

Then run the Developer tools integration tests from `next`:

```sh
FIRESTORE_EMULATOR_HOST=127.0.0.1:8080 \
FIREBASE_AUTH_EMULATOR_HOST=127.0.0.1:9099 \
npm run test:developer:emulator
```

The tests create isolated fixtures and check the Firestore rules, signed-in management, REST batches and retries, OAuth, MCP transport, embed snapshots and live notifications, and backup imports.

### Android archive test

With both emulators running on their default ports, install the isolated device-test APK and its matching instrumentation APK from the same Android workflow run. On the Android emulator run the following against disposable data.

```sh
adb -e shell am instrument -w -e archive_test true com.romeiro.logit.qa.test/dev.logit.app.UpdateNotificationDeviceTest
```

The runner uses `demo-logit` on the emulator host at `10.0.2.2`. It checks the Android archive transaction, stale retries, exact restoration and permanent removal. Only the isolated device-test debug variant allows cleartext access to that host.

### Signed-in fixture

To review real website authentication, Settings, consent and embed routes locally, start both emulators and seed the fixture:

```sh
cd next
FIRESTORE_EMULATOR_HOST=127.0.0.1:8080 FIREBASE_AUTH_EMULATOR_HOST=127.0.0.1:9099 \
  npx tsx lib/developer/seed-fixture.ts

FIRESTORE_EMULATOR_HOST=127.0.0.1:8080 FIREBASE_AUTH_EMULATOR_HOST=127.0.0.1:9099 \
  NEXT_PUBLIC_LOGIT_EMULATORS=1 LOGIT_PUBLIC_ORIGIN=http://127.0.0.1:3034 \
  npm run dev -- --hostname 127.0.0.1 --port 3034
```

Open `http://127.0.0.1:3034/developer/fixture` and select **Sign in to fixture**. The fixture uses an isolated demo Firebase project on the loopback addresses above and is unavailable in production.

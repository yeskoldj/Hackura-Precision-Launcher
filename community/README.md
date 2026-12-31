# Hackura Community Diagnostics — invitation beta

Requires **both** apps built from this branch. The bundled production APKs on this branch are still mirror54 and phone 5.6.29. They do not enable the beta. No forced migration or change to previously selected local recording.

## Participant flow

1. Park, open Hackura Home on the car and connect Hands-Free Standby on the phone.
2. Select **Community Diagnostics → Join diagnostics beta → Show code in car**. Use a private invitation from the operator. Enter the 32 hexadecimal characters shown in the vehicle within two minutes. Do not post either code publicly. Choose **Accept & enable**.
3. After the invitation check and successful vehicle pairing, the linked phone requests a fresh recording lease roughly once a minute. No developer settings or manual recording switch are needed. An incompatible vehicle, incorrect code or unreachable service won't confirm recording.
4. **Manage sharing → Stop sharing** stops new phone uploads. An in-flight request can finish. Without renewal, automatic recording ends on the next heartbeat after 150 seconds. Manual logging, if already selected, continues independently. **Stop & delete** revokes the invitation and deletes its reports. You can request deletion later from the same installation. Retry if offline. Before uninstalling, delete while online or ask the operator to revoke your invitation.
5. To diagnose a problem, note the time, vehicle year/model, phone model, adapter and firmware manually. Do not put identifying information in public channels.

## Data boundary

Off by default. Automatic recording alone keeps counters in memory, without writing ZIP logs. Existing manually enabled recording retains its separate local logs and manual export. The automatic path never reads those files or uploads arbitrary text. The app uses the Android Keystore to protect the invitation and vehicle pairing material on the phone. The vehicle keeps its pairing secret in private app preferences. New community commands and replies use authenticated encryption with single-use challenges. This does not upgrade the legacy mirror or manual ZIP protocol. Use those features only on a trusted network.

The first report can arrive after about a minute and subsequent uploads are spaced by at least five minutes after success. Peak CPU and Java heap, minimum available memory, total memory, network drops/retransmits, AA USB attempts/ends, USB detach and timeout counts, repeated attempts, freeze, Wi-Fi stall, audio, memory/CPU pressure and crash markers are included with schema and vehicle version. A repeated attempt marker means three USB starts in 90 seconds, including possible manual replugs. It cannot identify the responsible device. Wi-Fi freeze markers apply to built-in wireless sessions. Crashes are best effort when the recorder survives long enough to see a fatal log entry. No reliable ANR, GPU, complete crash stack or dongle Bluetooth/Wi-Fi information is claimed. Windows can be lost on disconnect, shutdown or process death. Counts are signals for investigation, not diagnoses or guaranteed deliveries.

Reports are pseudonymous. The service associates them with a SHA-256 digest of a random invitation and a five-minute UTC slot. No VIN, precise location, device serial, contacts, raw logs or messages in the automatic payload. Cloudflare processes network metadata such as the source IP for transport and rate limiting. D1 stores no IP field. Hourly cleanup removes reports at 30 days (plus up to one cleanup interval) and expired invitations. Deletion applies to the live database, not provider-managed recovery backups. The invitation holder can submit and delete reports for that invitation. Never share codes between participants.

## Operator

Run from this directory with the authorized Wrangler account. Never place bearer codes in public issues, repository files, URLs, build settings or screenshots.

- Provisioning for a new installation only: copy wrangler.example.jsonc to wrangler.jsonc, create a dedicated D1 database, set its database ID, apply schema.sql, then deploy worker.mjs. Do not point another operator's app at the production endpoint. Update both API URLs in CommunityClient and smoke.mjs when self-hosting.
- Run `node test.mjs` with Node 22.13+ for SQLite-backed local checks. `node smoke.mjs` performs a remote synthetic test and deletes its temporary record and invitation. Use only on the configured deployment.
- Issue a single 90-day invitation with `node invite.mjs "$HOME/hackura-beta-001.txt"`. Pick a new filename each time. The file is created with mode 0600. Send its contents privately to the participant and save the printed digest in your private operator register. Delete the local plaintext copy when delivered.
- Use `node admin.mjs summary` for aggregate daily metrics and `node admin.mjs revoke DIGEST` for revocation and cascade deletion. There is no public reporting dashboard or list endpoint. Do not expose D1 or Wrangler credentials to the apps.
- Start with a small cohort. Check shared Workers and D1 usage before expanding. Requests are limited per IP at the edge and reports are deduplicated per invitation per five-minute slot. Neither is a global guarantee of availability. Do not enable paid overages for this pilot.

## Acceptance

Run `bash tests/community/device-check.sh` from the project root with one test Android phone. The isolated, temporary instrumentation APK uses real codecs, MID rendering and vehicle responder with synthetic telemetry, fake car storage and recorder. It requests no permissions and is removed at the end. It does not exercise production accounts, the physical head unit, Wi-Fi transport or the complete phone UI.

Before any release, verify parked pairing, invalid invitation, reconnection, switching off both online and offline, manual recording independence, expiry and deletion. Test Sleep Screen from Quick Actions (launcher-only black shade, tap or Back to wake), OEM priority, startup video, both night-mode service start orders and cluster recovery. Compare resource usage with and without community recording.

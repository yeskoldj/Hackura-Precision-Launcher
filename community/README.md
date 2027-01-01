# Hackura Community Diagnostics

Requires phone app 5.6.30 and vehicle mirror55 or newer. Installing them does not enable sharing. No forced migration or change to previously selected local recording.

## Participant flow

1. In the phone app, stay on the **Drive** tab, scroll to **Community Diagnostics**, tap **Share diagnostics** and then **Accept**. There is no invitation and no code. The phone makes its own random ID.
2. Connect Hands-Free Standby. The card says *Recording · Latest report sent* once a report arrives. There is nothing to turn on in the car. The phone renews a recording lease in the car about once a minute. A vehicle older than mirror55 or an unreachable service will not confirm recording.
3. **Manage sharing → Stop sharing** stops new uploads. An in-flight request can finish. Without renewal, automatic recording ends on the next heartbeat after 150 seconds. Manual logging, if already selected, continues independently. Turning recording off in the car also turns sharing off on the phone. **Stop & delete** deletes the reports. Retry if offline, and delete before uninstalling: the random ID is lost with the app.
4. To diagnose a problem, note the time, phone model, connection type (wired, wireless or dongle) and firmware manually. Do not put identifying information in public channels.

## Data boundary

Off by default. Automatic recording alone keeps counters in memory, without writing ZIP logs. Existing manually enabled recording retains its separate local logs and manual export. Numeric reports never read those files. Recordings are uploaded only with the separate permission described below, after the filter. The app uses the Android Keystore to protect the random ID on the phone. The numeric summary travels from the car to the phone over the same local link as the rest of Hackura, without extra encryption, so use it only on a trusted network. The phone uploads over HTTPS.

The first report can arrive after about a minute and subsequent uploads are spaced by at least five minutes after success. Peak CPU and Java heap, minimum available memory, total memory, network drops/retransmits, AA USB attempts/ends, USB detach and timeout counts, repeated attempts, freeze, Wi-Fi stall, audio, memory/CPU pressure and crash markers are included with schema and vehicle version. A repeated attempt marker means three USB starts in 90 seconds, including possible manual replugs. It cannot identify the responsible device. Wi-Fi freeze markers apply to built-in wireless sessions. Crashes are best effort when the recorder survives long enough to see a fatal log entry. No reliable ANR, GPU, complete crash stack or dongle Bluetooth/Wi-Fi information is claimed. Windows can be lost on disconnect, shutdown or process death. Counts are signals for investigation, not diagnoses or guaranteed deliveries.

Reports are pseudonymous. The service associates them with a SHA-256 digest of the phone's random ID and a five-minute UTC slot. Anyone can join, so numbers can be faked: treat them as signals. No VIN, precise location, device serial, contacts, unfiltered logs or messages in the automatic payload. Cloudflare processes network metadata such as the source IP for transport and rate limiting. D1 stores no IP field. Hourly cleanup removes reports at 30 days (plus up to one cleanup interval) and IDs that have not joined again for 90 days. Deletion applies to the live database, not provider-managed recovery backups. Each phone can submit and delete only its own reports.

### Detailed report (schema 2)

From the version after phone 5.6.37 / mirror62, people who accept the updated text also share: number of 10-second samples, average CPU, Hackura's own share of it, and in how many samples Android Auto, built-in wireless, phone video, split screen and the cluster Mini Map were active, plus the Android Auto video rate (30 or 60), how many times late phone video was skipped, the model of the chosen welcome car (RDX or TLX), and how the phone connects: cable, adapter or built-in wireless; shared Wi-Fi, hotspot or Wi-Fi Direct; Bluetooth sound on or off. Cable against adapter is inferred from the phone being plugged in as a USB accessory. Never which app, song or video. Earlier participants see one screen to choose **Share more** or **Keep as is**; until they accept they keep sending schema 1.

### Automatic recordings

Separate permission, asked once: **Share more** for people who already share, or the **Send logs automatically** switch. It turns on recording in the car while that phone is connected. Each file carries the reporter code of the phone that accepted, so older recordings and those made with another phone are never offered. When a file is finished (1 MB, end of the permission or the next start of the car), the car filters it, compresses it and hands it to the phone, which uploads it over HTTPS and keeps no copy. The car offers it again until the service confirms.

`DiagShare.java` is an allow list: only known technical lines leave the car. App names, IP addresses, paths, quoted text, error messages, touches, keys, navigation and launcher lines stay out. A new kind of line stays in the car until someone adds it there. The full local file and manual export do not change.

The service keeps recordings for 30 days, up to 200 KB each, 300 per person and 12 MB a day in total. **Stop & delete** removes them with the reports. Operator: `node admin.mjs logs [CODE]` lists them and `node admin.mjs log CODE FILE` prints one.

**Reporter code:** the first six letters of the SHA-256 digest. The phone shows it, and it tells one person from another without knowing who they are. **Name:** optional, off by default, the Driver Name already in the app (18 characters, no email, phone number or link). It stays until the person turns it off, deletes their reports or the ID expires. A car or phone without this version keeps working with schema 1.

Apply schema.sql (it only adds tables) and deploy worker.mjs **before** releasing a phone app that sends schema 2; the older service answers 400 to it.

## Operator

Run from this directory with the authorized Wrangler account. 

- Provisioning for a new installation only: copy wrangler.example.jsonc to wrangler.jsonc, create a dedicated D1 database, set its database ID, apply schema.sql, then deploy worker.mjs. Do not point another operator's app at the production endpoint. Update both API URLs in CommunityClient and smoke.mjs when self-hosting.
- Run `node test.mjs` with Node 22.13+ for SQLite-backed local checks. `node smoke.mjs` performs a remote synthetic test and deletes its temporary record and ID. Use only on the configured deployment.
- Use `node admin.mjs summary` for aggregate daily metrics, `people` for codes, names and report counts, `block CODE` / `unblock CODE` to stop or resume receiving one person's reports without deleting any, and `revoke CODE` to delete a person and their reports. There is no public reporting dashboard or list endpoint. Do not expose D1 or Wrangler credentials to the apps.
- Joining is capped at 200 new phones a day and 1,000 in total, and reports at 100 per five-minute slot, so a flood stays inside the free plan. Requests are also limited per IP. Raise the caps in `worker.mjs` if the community outgrows them. Do not enable paid overages.

## Acceptance

Run `bash tests/community/device-check.sh` from the project root with one test Android phone. The isolated, temporary instrumentation APK uses real codecs, MID rendering and vehicle responder with synthetic telemetry, fake car storage and recorder. It requests no permissions and is removed at the end. It does not exercise production accounts, the physical head unit, Wi-Fi transport or the complete phone UI.

Before any release, verify turning sharing on, reconnection, turning recording off in the car, switching off both online and offline, manual recording independence, expiry and deletion. Test Sleep Screen from Quick Actions (launcher-only black shade, tap or Back to wake), OEM priority, startup video, both night-mode service start orders and cluster recovery. Compare resource usage with and without community recording.

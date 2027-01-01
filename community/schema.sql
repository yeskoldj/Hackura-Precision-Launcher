CREATE TABLE IF NOT EXISTS invites (
  digest TEXT PRIMARY KEY, expires INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS reports (
  owner TEXT NOT NULL REFERENCES invites(digest) ON DELETE CASCADE,
  bucket INTEGER NOT NULL, payload TEXT NOT NULL CHECK(length(payload)<=1024),
  PRIMARY KEY(owner,bucket)
);
-- Only when the person turns it on. Leaves with their reports.
CREATE TABLE IF NOT EXISTS names (
  owner TEXT PRIMARY KEY REFERENCES invites(digest) ON DELETE CASCADE, name TEXT NOT NULL CHECK(length(name)<=18)
);
-- Kept apart so that deleting and joining again does not lift a block.
CREATE TABLE IF NOT EXISTS blocked (digest TEXT PRIMARY KEY);
-- Filtered recordings, only from people who accepted sending them. Compressed by the car.
CREATE TABLE IF NOT EXISTS logs (
  owner TEXT NOT NULL REFERENCES invites(digest) ON DELETE CASCADE,
  name TEXT NOT NULL, at INTEGER NOT NULL, mirror INTEGER NOT NULL, data BLOB NOT NULL CHECK(length(data)<=204800),
  PRIMARY KEY(owner,name)
);
CREATE INDEX IF NOT EXISTS logs_at ON logs(at);
-- Bytes accepted per UTC day, so a flood cannot fill the free database.
CREATE TABLE IF NOT EXISTS log_days (day INTEGER PRIMARY KEY, bytes INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS recent ON reports(bucket);
CREATE VIEW IF NOT EXISTS daily AS SELECT
 date(bucket*300,'unixepoch') AS day, json_extract(payload,'$.mirror') AS mirror,
 count(*) AS samples, count(DISTINCT owner) AS participants,
 min(json_extract(payload,'$.available')) AS min_available_mb,
 round(avg(json_extract(payload,'$.cpu')),1) AS mean_cpu_pct,
 sum(json_extract(payload,'$.loops')) AS reconnect_loops,
 sum(json_extract(payload,'$.crash')) AS crash_markers,
 sum(json_extract(payload,'$.freeze')) AS freeze_markers
 FROM reports GROUP BY day,mirror;

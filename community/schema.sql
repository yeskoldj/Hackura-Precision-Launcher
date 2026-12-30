CREATE TABLE IF NOT EXISTS invites (
  digest TEXT PRIMARY KEY, expires INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS reports (
  owner TEXT NOT NULL REFERENCES invites(digest) ON DELETE CASCADE,
  bucket INTEGER NOT NULL, payload TEXT NOT NULL CHECK(length(payload)<=1024),
  PRIMARY KEY(owner,bucket)
);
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

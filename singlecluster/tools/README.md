# singlecluster/tools/

Helper scripts that prepare the `tars/` input directory used by the
top-level `Makefile`.

## `downloadApache.sh`

Populates `singlecluster/tars/` with the four vanilla Apache component
tarballs the build pipeline needs, plus the corresponding checksum
sidecars, then verifies each tarball against its sidecar before exit.

### Usage

```bash
./downloadApache.sh           # download missing tarballs, verify existing
./downloadApache.sh --force   # re-download everything (overrides cache)
```

The script is idempotent: a re-run with all tarballs already present
and their checksums still valid is a no-op. To force a re-download of
just one component, delete its `.tar.gz` (and `.sha512` / `.sha256`)
under `singlecluster/tars/` and re-run.

### Components

Component versions are sourced at runtime from `server/gradle.properties`
(`hadoopVersion`, `hbaseVersion`, `zookeeperVersion`,
`singleclusterHiveVersion`) — that file is the canonical source-of-truth.
The values shown below are the current pins (for orientation;
`gradle.properties` may move ahead of this table):

| Component | gradle.properties key      | Current pin | Checksum  |
|-----------|----------------------------|-------------|-----------|
| Hadoop    | `hadoopVersion`            | 3.4.3       | `.sha512` |
| HBase     | `hbaseVersion`             | 2.6.5       | `.sha512` |
| ZooKeeper | `zookeeperVersion`         | 3.8.6       | `.sha512` |
| Hive      | `singleclusterHiveVersion` | 4.0.1       | `.sha256` |

### Mirrors

Each tarball is fetched from the first mirror that serves it, in this
order: `https://dlcdn.apache.org`, then `https://archive.apache.org/dist`.
`dlcdn.apache.org` carries only current releases, so a pinned version
disappears from it when a newer one ships (HBase 2.6.5, ZooKeeper 3.8.6
and Hive 4.0.1 are archive-only today); `archive.apache.org` keeps every
release. The checksum sidecar is always taken from the mirror that served
the tarball, so a tarball is never checked against another mirror's
sidecar; the script stops if the serving mirror has none. (For a release it
no longer carries, `dlcdn.apache.org` returns 404 for the tarball and
redirects the sidecar to `archive.apache.org`.)

A stalled transfer counts as a failed attempt: no connection within 30 s,
or under 1 KB/s for 60 s, and curl retries (three times), then the next
mirror is tried. `archive.apache.org` is slow at times and can stall a
large download.

To use other mirrors (an internal mirror, a proxy), set `APACHE_MIRRORS`
to their base URLs, space-separated, in the order to try:

```bash
APACHE_MIRRORS="https://mirror.example.org/apache https://archive.apache.org/dist" ./downloadApache.sh
```

Hive is pinned by `singleclusterHiveVersion` — the test-cluster SERVER
pin — rather than by `hiveVersion`, which selects the Hive client jars
PXF compiles against. See the comments on both keys in
`gradle.properties`.

Apache publishes only `.sha256` sidecars for Hive (verified for both
2.3.8 and 4.0.1 — no `.sha512` exists). The script handles per-component checksum algorithms via the
inline `components=` table at the top of the file.

### History

Replaced the retired `downloadCDH.sh` (CDH 5.12.2) and `compressHDP.sh`
(Hortonworks HDP) flows during the migration to the vanilla Apache stack
for PXF 7.0 (HBase 2.x / Hadoop 3.x). See `CHANGELOG.md` for the
release-level summary.

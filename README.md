# CometD website

Static CometD site built with Antora, through Maven. Java 21+ and a JDK are required.

```
./mvnw -B -ntp verify
./mvnw -Ppreview exec:exec@serve
```

The preview binds only to `127.0.0.1:4174`. `./mvnw -Ppreview verify` builds,
checks, packages, and serves. Output is `target/site/`; the single deployable
archive is `target/cometd-website.tar.gz`, with site files at its root. The archive
contains neither source snapshots nor tooling. Serve its directory as a static
site with directory-index support. A production origin and deployment/promotion
configuration are deliberately not selected by this local build.

Maven 3.9.16 (checksum-pinned wrapper) provisions pinned Node 26.14.0/npm 11.21.3.
Antora 3.2.3 and its transitive tree are locked; `npm ci --ignore-scripts` runs
through Maven. The UI is local, with no remote bundle, font service, runtime
framework, or third-party requests. Maven replaces the old WordPress/theme
runtime; no new frontend dependency beyond the selected Antora stack is added.

## Content

`content/modules/ROOT/pages/index.adoc` is the authored landing page. All other
pages are generated from frozen public WordPress bytes by dependency-free Java
in `tools/Content.java`. Edit the generator or source policy rather than generated
files. Ordinary builds never fetch CometD. Run `java tools/Content.java generate`
to regenerate; `java tools/Content.java test` checks conversion fixtures.

`migration/source/requests.json` records URLs, response hashes, HTTP totals,
content types, and UTC capture timestamps. `migration/manifest.json` records
each original route, metadata, generated hash, and disposition. Assets remain
at their original paths; remote partner logos are captured locally.

See `migration/NOTES.md` for content preservation, dated claims, and the unlisted
WordPress placeholder pages. The external documentation and download services
remain separate. This is a local migration preview, not a WordPress backup or
production cutover.

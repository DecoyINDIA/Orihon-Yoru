# Orihon Yoru

A nocturnal paper-art collection for Android. One original scene each day, in a
private collection-wide order. The application is permanently dark.

**Status: in production; not release-ready.** The target is 730 individually
reviewed original artworks, with unrestricted creative subjects. No inherited image is counted as a new
Yoru artwork. See [the production ledger](production/ledger.json) for verified
progress and blockers.

## Repositories

- Product: https://github.com/DecoyINDIA/Orihon-Yoru (`main`)
- Read-only engineering source: https://github.com/DecoyINDIA/orihon
- Source snapshot under review: `d49bd0d978f559fd26abb6ab06570c283563e08f`

## Product rules

All 730 artworks participate in a persistent shuffled collection cycle. It
continues across years, with a separate calendar-year exclusion record. All
artwork is available on every date, including February 29.
Android background execution can delay wallpaper changes; the product must
describe that limitation accurately rather than promise an exact midnight change.

Publish artwork batches of 5–10 accepted pieces and independently verifiable
engineering milestones. [The v4 mandate](docs/MASTER_004.md) governs production;
[decisions](docs/DECISIONS.md) record consequential choices.

Published by Xolver · powered by solver.


## Build and inspect

The native Android client includes Tonight, Collection, saved artworks, full-screen previews,
home/lock wallpaper actions, daily rotation and a live-wallpaper handoff. Settings
combines a live Home-screen clock preview with the wallpaper clock controls,
the live-wallpaper picker, daily rotation and About. Only
individually approved assets are packaged; unfinished scenes never become image
placeholders. The production build is gated on the complete 730-artwork collection.

Use [BUILDING.md](docs/BUILDING.md) for the pinned SDK/JDK/Python setup, verification
commands, debug outputs and independent release signing. The
[architecture notes](docs/ARCHITECTURE.md) explain calendar behaviour, crash
recovery, ownership, rendering budgets and Android scheduling limits.

[Verified Android evidence](docs/evidence/ci-v4-corrected-gallery.json) binds the
successful development build and API 36 run to its exact commit, artifacts and
raw reports. [Platform verification](docs/PLATFORM_VERIFICATION.md) separates
minimum-version and background-recovery checks from that completed run.
[GitHub Actions](https://github.com/DecoyINDIA/Orihon-Yoru/actions)
runs fresh-checkout checks and isolated emulator tests; inspect each actual run
before treating it as verified. Debug packages and screenshots are development
evidence. Publisher-signed release verification remains separate.

## Production records

- [Catalogue](catalogue/catalogue.json): current real artwork identities and creative intent; the old 366-scene plan is historical reference.
- [Scheduling](docs/SCHEDULING.md): the collection cycle, annual exclusion and migration contract.
- [Ledger](production/ledger.json): completed work, current counts, blockers and next actions.
- [Owner directives](docs/OWNER_DIRECTIVES.md): live production instructions.
- [Art direction](docs/ORIGAMI_FIRST_ART_DIRECTION.md): mandatory folded-subject acceptance gates.
- [Brand](docs/BRAND.md): native identity, dark palette, type and reproducible exports.
- [Source provenance](docs/SOURCE_PROVENANCE.md): inherited work and retained licence notices.

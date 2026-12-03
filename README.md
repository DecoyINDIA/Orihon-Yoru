# Orihon Yoru

A nocturnal paper-art collection for Android. One original scene each day, in a
private annual order. The application is permanently dark.

**Status: in production; not release-ready.** The target is 366 individually
reviewed wallpapers across 61 categories. No inherited image is counted as a new
Yoru artwork. See [the production ledger](production/ledger.json) for verified
progress and blockers.

## Repositories

- Product: https://github.com/DecoyINDIA/Orihon-Yoru (`main`)
- Read-only engineering source: https://github.com/DecoyINDIA/orihon
- Source snapshot under review: `d49bd0d978f559fd26abb6ab06570c283563e08f`

## Product rules

365 regular scenes form a randomized, persistent annual permutation. The
additional scene, *The Intercalary Fold: 365.2422*, is reserved for February 29.
Android background execution can delay wallpaper changes; the product must
describe that limitation accurately rather than promise an exact midnight change.

Every approved image and every completed engineering task is verified, committed
and pushed separately. [Decisions](docs/DECISIONS.md) record consequential choices.

Published by Xolver · powered by solver.


## Build and inspect

The native Android client includes Tonight, Collection, saved artworks, previews,
home/lock wallpaper actions, daily rotation and a live-wallpaper handoff. Only
individually approved assets are packaged; unfinished scenes never become image
placeholders. The production build is gated on the complete 366-artwork collection.

Use [BUILDING.md](docs/BUILDING.md) for the pinned SDK/JDK/Python setup, verification
commands, debug outputs and independent release signing. The
[architecture notes](docs/ARCHITECTURE.md) explain calendar behaviour, crash
recovery, ownership, rendering budgets and Android scheduling limits.

[Android evidence](docs/evidence/android-tests.json) records the tested local
snapshot, including source hashes and raw reports. [GitHub Actions](https://github.com/DecoyINDIA/Orihon-Yoru/actions)
runs fresh-checkout checks and isolated emulator tests; inspect each actual run
before treating it as verified. Debug packages and screenshots are development
evidence. Publisher-signed release verification remains separate.

## Production records

- [Catalogue](catalogue/catalogue.json): all scene identities and creative intent.
- [Ledger](production/ledger.json): completed work, current counts, blockers and next actions.
- [Owner directives](docs/OWNER_DIRECTIVES.md): live production instructions.
- [Art direction](docs/ORIGAMI_FIRST_ART_DIRECTION.md): mandatory folded-subject acceptance gates.
- [Brand](docs/BRAND.md): native identity, dark palette, type and reproducible exports.
- [Source provenance](docs/SOURCE_PROVENANCE.md): inherited work and retained licence notices.

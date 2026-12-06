# Reused Orihon engineering

Read-only source: `DecoyINDIA/orihon` at
`d49bd0d978f559fd26abb6ab06570c283563e08f`.

- Gradle wrapper, verified distribution checksum and module/dependency pattern.
- Fraunces and Instrument Sans font files, preserved SIL Open Font License
  notices and source records in `app/src/main/res/raw`.
- Stable SplitMix64 shuffle and rejection-sampling approach. The historical
  early Yoru adaptation used a 366-scene domain: 365 regular scenes plus a
  February 29 exclusive.
- Display typography proportions, restrained UI principles, reduced-motion
  handling, wallpaper capability checks, and visible-only live-render lifecycle.

The current [YORU-MASTER-004 mandate](MASTER_004.md) requires 730 unique original
After Dark artworks. Every installed artwork is reachable on every calendar
date, including February 29; no artwork is exclusive to that date. The earlier
366-scene domain is retained above only as engineering provenance. Current
selection and history behavior are documented in [SCHEDULING.md](SCHEDULING.md).

Original almanac dates, hemisphere rules, 2027 Prelude, layered clock renderer,
source wallpaper artwork, purchasing state, signing configuration, release
claims and application identity are not inherited. They conflict with the Yoru
scene-based product or are unrelated to it. Source art was inspected as a visual
benchmark and is not counted as Yoru production art.

No global software licence was found in the inspected source tree. This work is
performed for its repository owner; no new open-source licence is asserted.

## Interface port from Orihon (6 December 2026)

Read-only source: `DecoyINDIA/orihon` at `020d130894a7f34719d9772a1e10be356f367240`.

- Folded-paper interface modifiers, paper actions, paper bottom tabs and the
  unified Settings row, choice and heading components, with Yoru's own night
  palette tokens. Orihon's colour palette and logo were not copied.
- The navigation and action vector icons `nav_today`, `nav_year_book`,
  `nav_settings`, `settings_expand`, `paper_apply` and `paper_expand`.
- Wallpaper clock settings, formatter, layout geometry and the Fraunces Soft,
  Doto, IBM Plex Mono Medium and Barlow Condensed Medium font files with their
  SIL Open Font License texts and source records in `app/src/main/res/raw`.
  Yoru artworks have no subject masks, so Orihon's behind-the-paper depth
  solver and subject framing were not ported; the clock is drawn in front.

# Orihon Yoru architecture

Orihon Yoru is an independent native Android application with two Gradle modules,
local artwork and one application-owned repository. The design keeps calendar
correctness testable without Android and serializes operations that can change a
wallpaper or consume an annual selection.

## Boundaries

| Area | Responsibility |
| --- | --- |
| `core` | Pure Kotlin annual selection, local-midnight calculation and aspect-preserving placement |
| `app/data` | Validated catalogue, persistent history, wallpaper ownership and `StateFlow<AppState>` |
| `app/platform` | Bounded image I/O, `WallpaperManager`, visible live rendering and WorkManager scheduling |
| `app/ui` and `MainActivity` | Fixed dark Compose interface, navigation, previews, actions and foreground date refresh |
| `tools/production` | Catalogue validation, independent-artwork review/hash gates and build asset preparation |

`YoruApplication` creates one `YoruRepository` in the application's process.
Activity, worker and wallpaper-service operations all use it. There is no remote
API, account, advertising SDK, analytics pipeline or application database server.
WorkManager maintains its own scheduling database; Yoru's annual history is a
separate private AtomicFile record.

## Annual selection

`RotationEngine.advance` proposes a result without writing files or mutating the
input state. A securely generated installation seed and the calendar year feed
an explicitly implemented SplitMix64/Fisher–Yates shuffle of regular IDs 1–365.
The explicit generator preserves ordering across Kotlin library changes.

| Situation | Selection policy |
| --- | --- |
| New local civil date | First available unused regular ID in that year's order |
| Same successfully recorded date | Existing selection; no second draw |
| Missed dates or midyear installation | No backfill or consumption for unseen dates |
| February 29 | Scene 366 only; no regular draw consumed |
| Missing candidate | Ledger stays unchanged; a previous regular scene may be held |
| Date moves backward within a used year | No new draw; hold the eligible prior regular scene |
| New year | Independent annual order; artwork may repeat across years |

Scene 366 is never returned as a fallback outside February 29. The UI also hides
its gallery, preview and apply entry points outside that date. Static expiry is
handled separately because returning a null selection does not remove an image
already installed by Android.

The repository retains a map of annual ledgers. Correcting an accidentally
advanced year therefore recovers the earlier year's used IDs. Correcting a date
backward within the same year deliberately holds the last regular selection
until the date catches up. Clearing application data or reinstalling creates a
new installation history; the guarantee is not shared between installations.

Gallery choices are deliberate manual actions: they may repeat, do not consume
annual draws and pause automatic static changes for that civil day. Picker
previews also never consume draws. Manual and proposed daily selections are
distinguished in UI state so the apply action matches its visible artwork.

## Durable application transaction

All mutations run away from Android's main thread under the repository mutex.
The critical application section is non-cancellable so coroutine cancellation
after an OS change cannot skip its history write. Static application follows:

1. Check platform support/policy, verify and decode the packaged image, and
   confirm the civil date has not changed.
2. Atomically write `yoru-pending-apply.json`, including the proposed state and a
   unique transaction UUID.
3. Apply the bitmap through `WallpaperManager` and read the resulting surface IDs.
4. Atomically write `yoru-history.json`, including the annual draw and ownership.
5. Delete the pending record and publish the new application state.

Live drawing uses the same serialized proposal/commit boundary, with successful
`unlockCanvasAndPost` as presentation confirmation. A pending record is created
only when the live state changes; preview frames do not persist.

Atomic writes include an explicit file sync and byte-for-byte readback. The JSON
codec validates field types, scene ranges, year/date relationships and a SHA-256
checksum. The checksum detects accidental corruption; it is not encryption or
proof against a compromised device.

On startup, a pending transaction is cleared only when its UUID and logical state
match committed history. Post-OS ownership fields are excluded from that match
because they become known only after application. An unconfirmed pending record,
corrupt history or missing history after an interrupted change is preserved;
automation pauses with a visible error instead of silently choosing a new seed.
Manual regular images remain usable. Known pre-OS policy refusals do not mark
healthy history corrupt. These rules cannot make Android's wallpaper service and
the application's file system one atomic transaction; they make uncertain cases
explicit and prevent automatic replay.

## Wallpaper ownership and rendering

Static targets are home, lock or both. The code checks wallpaper support and
policy, uses `setBitmap(..., allowBackup=false, flags)` and records home and lock
IDs separately. It reads wallpaper metadata, not another application's pixels.
Detected external changes pause automatic replacement rather than claiming the
new image as Yoru's. Read/check/apply cannot be atomic against another app.

Leap ownership is tracked per surface independently of the latest ordinary
application. A lock surface may inherit home, represented by a negative lock ID
plus its home dependency. Android can preserve that old home image as an
independent lock wallpaper during a home-only replacement; both ownership
helpers recognize the known old ID moving to lock. An unrelated lock ID is never
adopted. Outside February 29, still-owned leap surfaces are replaced with a quiet
dark surface; that neutral surface is not counted as an artwork.

`ArtworkLoader` verifies packaged wallpaper hashes, checks dimensions and samples
decodes. Current limits are 64 MiB compressed input, 100 million source pixels,
a roughly 20 million-pixel sampled decode budget, and at most 2160×4800 for a rendered bitmap. Static
application further caps output at 1440×3200. Uniform scaling and a focal-point
crop cover the target without stretching. These are allocation guards, not
measured device-memory or visual-quality claims.

UI artwork has a separate 16 MiB byte-bounded cache. The application observes
`ProcessLifecycleOwner`: once the UI stops, it drops cache references and rejects
late decode results until the UI starts again. UI-hidden/background trim callbacks
also evict references. Each Compose artwork loader runs only while its Activity
is started and clears its own image state when stopped. Eviction never recycles
pixels that a painter may still hold; releasing these owners does not guarantee
immediate garbage collection or a specific PSS reduction. This follows Android's
[bitmap memory guidance](https://developer.android.com/topic/performance/memory/bitmaps).

`YoruWallpaperService` renders on a dedicated HandlerThread, holds one decoded
image, and schedules no animation or minute-clock loop. It redraws while visible
for surface, date, configuration or explicit-refresh events. Failed frames have
two bounded retries, after 1 and 5 seconds. Android controls the live-picker
interface and the home/lock combinations it offers.

## Scheduling and permanent darkness

WorkManager stores unique one-time daily work. Each completed check appends the
next local midnight using the next date's `atStartOfDay(zone)`, which handles DST
transitions. Startup uses `KEEP` to avoid cancelling the worker that started the
process; user or clock changes can replace the request. Boot, application update,
date and timezone broadcasts reconcile scheduling. Transient I/O errors receive
at most two WorkManager retries. Work remains scheduled for pending leap expiry
even when daily rotation is disabled.

These are ordinary, non-expedited jobs with no network constraints, exact alarms,
foreground promotion or app notifications. WorkManager is intentionally inexact:
Doze, force-stop state and manufacturer restrictions can delay static updates or
leap expiry. The live renderer reconciles dates when visible. Exact midnight
delivery is not promised. See Android's [persistent-work guidance](https://developer.android.com/develop/background-work/background-tasks/persistent).

Compose uses one explicit dark palette. Native splash/window resources are dark
across the supported API levels, and system-bar appearance is set explicitly.
`MainActivity` responds to foreground date/timezone changes and Android animation
settings. Android-owned pickers and external destinations remain controlled by
the system or their respective applications.

## Assets, inheritance and verification

The production catalogue preserves 61 categories and 366 identities. Build-time
validation checks each master, wallpaper, thumbnail and pixel-review record
against actual bytes. Approved art requires an independent pixel review.
Approval and technical integrity are separate:
provisional studies retain their inspected-byte evidence while explicitly
withholding collection approval.

The default Python packaging mode includes approved art only. The debug Gradle
task explicitly opts in to provisional studies for engineering checks and writes
its own variant asset directory. Its generated catalogue identifies the
development mode and each included image's status. Release uses a separate
directory and requires all 366 identities to have current approval; even calling
the packager directly with the release output path enforces that gate. Runtime
image paths are non-null only for that variant's verified packaged images.
Masters are not shipped. No fallback source artwork is used.

Reusable principles came from read-only Orihon commit
`d49bd0d978f559fd26abb6ab06570c283563e08f`: stable shuffle, visible-only rendering,
typography and restraint. Fonts and their SIL notices are retained. The original
almanac, Prelude, clock composition, wallpaper collection, purchase state,
application identity and signing configuration are not part of Yoru. Details and
licence limits are in [SOURCE_PROVENANCE.md](SOURCE_PROVENANCE.md).

[android-tests.json](evidence/android-tests.json) binds the verified debug build
to source hashes, 70 passing tests and independent review findings. Complete-year
simulations and failure regressions are evidence for their tested invariants;
they do not establish successful device execution. Real-device wallpaper, UI,
accessibility, performance, battery and release-variant checks remain separate
gates documented in the [release checklist](../release/RELEASE_CHECKLIST.md).

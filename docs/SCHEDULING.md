# Daily artwork and scheduling contract

Effective mandate: **YORU-MASTER-004**, 4 December 2026. This replaces the former
365 regular artworks plus one exclusive leap-day artwork contract. The target
collection has 730 independent artwork identities. It is an evolving collection;
no date, category quota, or missing draft entry makes an artwork unreachable.

## Two histories, one successful presentation

The app keeps a random installation seed, a collection cycle, and a separate
exclusion ledger for every calendar year in which it presented daily artwork.
The collection cycle has a stable, seeded permutation of all 730 possible
identities. Only installed, reviewed application assets participate. Neither
opening the app nor previewing the system live-wallpaper picker consumes a draw.

A full collection presents all 730 artworks before its next cycle. The cycle
continues on 1 January instead of discarding its unseen half. The annual ledger
also excludes every daily artwork already shown in that year. That annual rule
remains authoritative when a new cycle starts midyear. Where another candidate
exists, the new cycle does not immediately repeat the previous cycle's last
image. A new cycle reshuffles using the unchanged installation seed and its
persisted cycle number.

The pure core returns a proposal. The app saves the proposed annual ledger and
cycle together after Android accepts a static wallpaper, or after the live
renderer posts the real surface. Worker, live-renderer, and user actions share
one repository mutex. Failure before presentation consumes nothing.

## Calendar and collection cases

| Event | Behavior |
| --- | --- |
| Same successful local date requested again | Return the same artwork; do not draw or consume a second one. |
| Device asleep, off, or unused for several days | Draw once for the current civil date when execution resumes. Missed days consume no artwork. |
| 29 February | An ordinary eligible day. No exclusive artwork or expired leap wallpaper. |
| 1 January | Start that year's annual exclusion ledger and continue the existing collection cycle. |
| Date moved backward within a recorded year | Hold the last recorded selection until that year's date catches up. Do not reset history. |
| Accidentally advanced year corrected | Reuse the corrected year's retained annual history and the global collection history. Selections made while the clock was wrong remain consumed. |
| Timezone changed | Recompute the next local midnight and reconcile the resulting civil date. A backward civil date follows the same hold rule. |
| New artwork installed in an update | It becomes eligible in the current cycle; existing exclusions and the seed remain unchanged. |
| Previously selected asset missing | Do not substitute a second draw on the same date or delete its history. Surface the unavailable-content state. |
| Underfilled development collection exhausted for the year | Hold the current available artwork and report that no unused artwork is installed. Never repeat silently to simulate the finished collection. |
| Collection exhausted across the year boundary | Start another cycle when annual exclusions permit a draw. With only one installed artwork, a repeat in the new year is permissible. |
| Manual gallery selection | The user may repeat any installed artwork. It pauses the automatic change for that civil date; it consumes no daily-cycle or annual draw. |
| Explicit Today action | Applies that day's proposal, or reapplies its existing selection, and clears that day's manual pause. |
| Target changed | Schedule a current-date check; do not create another daily draw. Home/lock ownership remains independent. |
| Daily rotation disabled | Cancel background rotation. An already displayed live artwork remains held. |
| Wallpaper changed outside Yoru | Pause automatic static rotation when the tracked Android surface IDs show that Yoru no longer owns the selected surface. |
| App data cleared or app uninstalled | Android removes local history. The no-repeat contract cannot survive user deletion of its only record. |

The collection-cycle guarantee concerns the installed collection. Temporary
removal of artworks or an incomplete development build does not imply that all
730 artworks were produced or shown. The production release gate independently
requires the full approved collection.

## Durable state and migration

Saved state uses a checksummed JSON envelope, schema version 2, written through
Android `AtomicFile`. The cycle and annual records are part of the same payload.
The checksum detects accidental damage; it is not encryption or an authentication
mechanism. History contains artwork identities and settings, not user identifiers.

Version 1 history remains readable. Migration retains its seed, every annual
used set, favorites, manual pause, and home/lock ownership. The initial collection
cycle includes all previously recorded daily identities. Former scene 366 becomes
available every day. Obsolete leap-expiry ownership is retired without clearing
any wallpaper. The next successful state write uses version 2. Historical repeats
under the old algorithm are not retroactively claimed to satisfy the new cycle.

A pending-apply journal identifies the proposed transaction before the OS change.
If the main state confirms that exact transaction after restart, the stale journal
is removed. If a crash leaves OS success ambiguous, automatic rotation pauses
and preserves both records. It does not guess, reset the seed, or risk consuming
a different artwork. Manual application remains possible while daily history is
unconfirmed. A corrupted, unsupported, or inconsistent state also pauses daily
rotation instead of silently erasing exclusions.

## Android scheduling and limitations

Yoru requests a one-time WorkManager job for the next local day's start. After
that job it computes the next civil midnight again. This handles 23-hour and
25-hour daylight-saving dates and skipped civil dates without treating a day as
exactly 24 hours. Reboot, package replacement, clock-change and timezone-change
receivers trigger a current-date check and reschedule. Normal app startup uses
`KEEP` so it does not cancel the worker that launched its process.

WorkManager persists scheduled work across app restarts and reboots and respects
Doze and system power controls. The requested midnight is **best effort**; exact
midnight execution and recovery while the app is force-stopped are not promised.
No exact-alarm permission, perpetual background service, or new network service
is added. The platform's [persistent-work guidance](https://developer.android.com/develop/background-work/background-tasks/persistent)
and [work-request guidance](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work)
explain the scheduling model and retry constraints.

The worker retries a transient image I/O failure at most twice with exponential
backoff, then leaves the error visible and checks on the next day. Missing content,
permission, or unconfirmed-history failures do not create an aggressive retry
loop. Static application uses supported home/lock targets through
[`WallpaperManager`](https://developer.android.com/reference/android/app/WallpaperManager).
Device-specific crop behavior, OEM battery restrictions, physical OLED viewing,
and force-stop recovery still need representative device verification.

## Evidence

`core/src/test/.../RotationTest.kt` exercises complete four-year ranges beginning
in 2026, 2099 and 2399 with four seeds, including leap and century boundaries,
annual exclusions, complete 730-artwork cycles, repeat calls, rollback, updates,
partial collection exhaustion, and failed-apply proposals. Existing schedule tests
exercise timezone transitions and skipped civil dates. `RotationStoreTest` covers
checksums, process reconstruction, legacy migration, expanded artwork identities,
and interrupted atomic apply transactions. `CatalogueReaderTest` checks dynamic
manifests, all 730 identities, legacy leap metadata and corrupted asset records.
Test execution results belong in the current evidence report; this document does
not turn unexecuted tests or simulations into device-test claims.

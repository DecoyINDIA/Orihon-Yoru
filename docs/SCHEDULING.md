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
cycle together after Android accepts a static wallpaper, or after the supported live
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
| Wallpaper changed outside Yoru | Pause automatic rotation when the selected surface no longer has its recorded static ID or its previously owned Yoru live component. Preserve both histories and the ownership record. |
| App data cleared or app uninstalled | Android removes local history. The no-repeat contract cannot survive user deletion of its only record. |

The collection-cycle guarantee concerns the installed collection. Temporary
removal of artworks or an incomplete development build does not imply that all
730 artworks were produced or shown. The production release gate independently
requires the full approved collection.

## Live destinations and explicit requests

Daily live mode requires Android 14 (API 34) or newer. Static Home, Lock and Both
wallpapers and static daily rotation remain available from API 26. On older
phones, a null component response cannot establish whether a wallpaper is static;
the first daily enable or Today action may therefore require one explicit gallery
static application first. The app keeps those confirmed static IDs when enabling
rotation. If the IDs later change, it pauses before replacing the unknown wallpaper.

Home and Lock are logical destinations, but Android may run one live engine for
both. On API 34 and newer the renderer reads
[`WallpaperService.Engine.getWallpaperFlags()`](https://developer.android.com/reference/android/service/wallpaper/WallpaperService.Engine#getWallpaperFlags())
and handles `onWallpaperFlagsChanged`. Component observations use
[`WallpaperManager.getWallpaperInfo(int)`](https://developer.android.com/reference/android/app/WallpaperManager#getWallpaperInfo(int))
for an independent Lock wallpaper, plus the Home component and Android wallpaper
IDs. These observations read metadata, not the existing wallpaper's pixels, and
introduce no permission or package-visibility query.

| Actual configuration | Daily behavior |
| --- | --- |
| Independent Home engine; destination is Lock | Hold Home's last presented live artwork. Only the requested Lock destination may change. |
| Independent Lock engine; destination is Home | Hold Lock's last presented live artwork. Only Home may change. |
| Two independent Yoru engines; destination is Both | Each engine presents the same date's proposal when its surface can render. The first successful presentation records the daily draw; the other reuses that selection. |
| One shared Home/Lock engine; destination is Both | A successful shared post can present and record the daily artwork. |
| One shared Home/Lock engine; destination is only Home or only Lock | Hold the live artwork and both histories, pause automatic mode, and explain that the user can choose Both and enable rotation, or separate the wallpapers through Android. Explicit Today returns that same actionable error. |
| Automatic mode disabled, or a manual choice paused this date | Hold the last live artwork on each engine. An engine without a held artwork may bootstrap one visible image without consuming a daily draw. |
| Explicit Today with a representable live destination | Persist a dated request for the proposed artwork and the unfinished live destinations. The request takes precedence over a manual pause. Clear that pause and any saved pause reason only after a successful post. |
| Failed live post | Preserve the request, held artwork, pause reason, annual history and collection cycle. A failure known to precede presentation clears only its pending journal. |
| Picker preview | Render locally; do not claim ownership, consume a request, or write either history. |
| Already-selected live engine on API 26–33 | Render and hold a compatibility image. Do not infer current component ownership, consume either daily history, or fulfill a Today request. The app offers new daily-live setup only on API 34+. |

Held scenes are recorded separately for Home and Lock. A bootstrap image is a
display fallback, not a successful daily selection. A missing held asset does
not authorize a replacement draw. Manual gallery application remains a deliberate
static operation for the chosen Home, Lock or Both destination, including when
daily mode is paused. Automatic and Today operations do not silently replace a
selected Yoru live component with a static bitmap.
If a manual Home change splits a previously shared engine, the former shared
held scene and ownership are carried to the remaining Lock destination,
including legacy state that named only Home. An unchanged held repaint does not
rewrite the journal merely because another independent engine posted last.

Today may be deferred until the requested live surface is visible. A request is
bound to its civil date and is discarded without a draw when that date changes.
Changing the selected destination or making a new manual choice cancels it;
disabling automatic mode also cancels outstanding requests. If two independent
engines fulfill a Both request at different times, the remaining destinations
stay persisted. This is not a claim of an atomic simultaneous Home/Lock update.

`AppState.liveApplyPending` is derived from the persisted, current-date explicit
request while history is healthy. It is true after queuing, remains true through
failed posts, navigation and process restoration, and becomes false after all
requested live destinations confirm, explicit cancellation, or civil-date expiry.
Automatic held frames and previews do not set it. An unconfirmed-history error
supersedes the pending display state. `applyToday()` keeps its `Result<Unit>`
interface: success with this property true means the request was saved, not that
an invisible live surface has already posted. UI feedback must read the current
repository state after the action and distinguish those outcomes.

An outside replacement of a previously owned live surface pauses automatic mode
even when there are no prior static IDs. Enabling rotation explicitly observes
the currently selected Yoru components as ownership. An active non-preview
engine also records confirmed component installation before its first image post,
so a failed initial frame cannot leave a later worker unguarded. Component
installation and successful artwork presentation are separate facts. Static
application clears live ownership only for its own destinations after Android
accepts the image. An inherited static Lock image also depends on its recorded
Home ID; ownership of an independent Lock does not depend on an excluded Home.

The engine checks its destination flags again after decoding and the repository
checks flags and components after posting. Automatic static application checks
ownership again after decoding, and binds its result to the positive ID returned
by `setBitmap`, rather than adopting any subsequently observed wallpaper. An
ambiguous successful post or static apply preserves its pending journal and
pauses history recovery. Android does not expose an atomic compare-and-apply
operation covering external wallpaper changes, so these guards do not promise
to eliminate every race with another app or the system picker.

Before API 34 there is no public per-engine destination flag or independent Lock
live-component query. In addition, the public
[`getWallpaperInfo()` contract](https://developer.android.com/reference/android/app/WallpaperManager#getWallpaperInfo())
requires broad package-query permission on Android 13 or earlier. The exact
[Android 13 service implementation](https://android.googlesource.com/platform/frameworks/base/+/android-13.0.0_r1/services/core/java/com/android/server/wallpaper/WallpaperManagerService.java)
can return null even for Yoru's own selected component. Yoru adds no broad
package access and does not treat this null result as a static wallpaper. An
engine's asynchronous attachment, visible state, or successful surface post is
also not a public binding between that engine and an independently read current
wallpaper ID. A retiring engine could otherwise adopt an outside replacement's ID.

The legacy service remains enabled to avoid removing an already-selected
wallpaper during an update. Its non-preview renderer holds the prior Home image,
or bootstraps one if none was held. A successful compatibility post may save only
`last_live` and its transaction identity; it never establishes `live_owned` or
`live_scenes`, changes annual/cycle history, or consumes an explicit request.
Schema 3 does not infer ownership from this held-image field. A failed post keeps
the prior state and request. The compatibility frame is not an assertion that
Android still presents that engine as the current wallpaper.

On legacy Android, automatic or Today static routing requires a previously
successful Yoru static ID that still matches any destination whose component
metadata is unverified. Inherited static Lock also requires its recorded Home
ID to match. A positive live-component observation is refused by daily/Today
routing as unsupported; it is not converted to static. A missing proof produces
the persistent `wallpaper_unverified` explanation directing the user to set a
static wallpaper from the gallery first. An identified legacy live destination
produces `legacy_live_unavailable`, explaining the Android 14 requirement and
the static alternative. A known independent static Lock can continue rotating
while an old Home live engine holds, without claiming ownership of Home.

For supported live mode a negative Lock ID denotes no independent record and
is treated as shared when there is no known different Lock component. Zero is
not evidence of inheritance: Android can expose a separate default static Lock
with ID zero. Unknown or inconsistent engine bindings cannot consume a draw or
claim a destination. A metadata-query failure stops the operation rather than
authorizing an automatic static overwrite. The AOSP
[`WallpaperManagerService` implementation](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android16-release/services/core/java/com/android/server/wallpaper/WallpaperManagerService.java)
also distinguishes an absent independent Lock record from the Home record; a
null designated Lock component alone does not prove that a shared live engine
is static.

## Durable state and migration

Saved state uses a checksummed JSON envelope, schema version 3, written through
Android `AtomicFile`. The cycle and annual records are part of the same payload.
The checksum detects accidental damage; it is not encryption or an authentication
mechanism. History contains artwork identities and settings, not user identifiers.

Versions 1 and 2 remain readable. Migration retains their seed, every annual
used set, favorites, manual pause, and home/lock ownership. The initial collection
cycle for version 1 includes all previously recorded daily identities; version 2's
cycle is retained exactly. Former scene 366 becomes
available every day. Obsolete leap-expiry ownership is retired without clearing
any wallpaper. The old `last_live` field migrates to a held Home scene. If it is
present without a recorded static Home ID, migration conservatively marks Home
as previously live-owned. It does not invent an independent Lock history. The
next successful state write uses version 3. Historical repeats
under the old algorithm are not retroactively claimed to satisfy the new cycle.

Schema 3 requires four additional fields, even when they are empty or null:

| Payload field | Meaning and validation |
| --- | --- |
| `live_owned` | Unique array of `home` and/or `lock`; remembers known Yoru live ownership even after an outside replacement. |
| `live_scenes` | Object mapping known surface keys to valid artwork IDs; last confirmed live scene for each destination. |
| `live_request` | Null, or an exact object containing a canonical UUID `id`, civil `date`, valid `scene`, and nonempty unique `surfaces` still awaiting presentation. Those surfaces must fit the selected target. |
| `pause_reason` | Null, `wallpaper_changed`, `shared_live_destination`, `wallpaper_unverified`, or `legacy_live_unavailable`. A nonnull reason requires automatic mode to be disabled. Unknown or incorrectly typed reasons are rejected. |

The bounded pause reason supplies the existing visible app error after restart.
An explicit rotation setting change acknowledges it. Manual static application
or Today clears it only when a presentation succeeds. Queuing a live Today
request retains the reason and manual pause until that post; a failed post or
failed static apply does not erase them. A shared-destination pause may retain
an outstanding request for the same date so it can complete after Android
separates the surfaces. An outside wallpaper replacement cancels that deferred
request because the later outside choice supersedes it.

A pending-apply journal identifies the proposed transaction before the OS change.
If the main state confirms that exact transaction after restart, the stale journal
is removed. All new live fields and the pause reason participate in that identity;
the only normal difference is the accepted static OS IDs. When both records are
from older schemas, migration defaults for fields absent from both records are
excluded from the comparison. A mixed-version transaction does not ignore the
new fields. If a crash leaves OS success ambiguous, automatic rotation pauses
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
`LiveWallpaperPolicyTest` checks former live ownership loss, excluded independent
surfaces, shared-engine refusals, bootstrap versus explicit Today, manual pauses,
per-engine request completion, unavailable held assets, legacy first-ownership
refusal and confirmed static continuation. Additional store tests
cover strict schema-3 fields, persistent pause reasons, legacy and mixed-version
journals, unconfirmed live requests surviving process reconstruction, and a held
compatibility image remaining separate from ownership and daily history.
Test execution results belong in the current evidence report; this document does
not turn unexecuted tests or simulations into device-test claims.

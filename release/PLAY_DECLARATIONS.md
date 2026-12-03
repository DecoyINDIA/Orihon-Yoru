# Google Play declaration inputs

Prepared: 3 December 2026. These are review inputs, not submitted Play Console declarations. Recheck the final signed release artifact before submission. The collection is still in production; this document does not claim that 366 artworks are currently available.

## Proposed answers supported by the current application

| Topic | Proposed input | Evidence and remaining check |
| --- | --- | --- |
| Product | Orihon Yoru; Android app; Personalization | Independent application ID is `com.orihon.yoru`. Confirm package availability in the publisher's Play Console before the first upload. |
| App access | All regular functionality is available without sign-in or credentials | Scene 366 is intentionally restricted to February 29. Explain that date restriction in reviewer notes; do not add a hidden access bypass. |
| Advertising | No ads | No advertising SDK or advertising-ID permission is present in the reviewed runtime dependencies and merged debug manifest. Confirm the final release artifact. |
| In-app purchases | None | No billing SDK or in-app purchase flow is implemented. A paid store download is handled by Google Play; publisher pricing and merchant setup remain external tasks. |
| Data collection and sharing | Proposed: no user data collected or shared by the app | Preferences, favourites, annual selections and wallpaper IDs stay on-device. No application server or direct network permission is present. Final transitive-SDK and release-artifact review remains required. |
| User accounts | No account creation or login | There is no Yoru account or remote account-deletion flow. Local data can be removed through Android's app-storage controls. |
| Encryption declaration | Do not invent a transport claim | There is no app data-upload channel to certify. Answer only the questions shown by the actual no-collection form path. |
| Independent security review badge | No | Specialist code review and tests are not a Google-authorized MASA assessment. |
| Privacy policy | Full [PRIVACY_POLICY.md](PRIVACY_POLICY.md) text is packaged for offline access inside Settings → Privacy; the [public rendered policy](https://github.com/DecoyINDIA/Orihon-Yoru/blob/main/release/PRIVACY_POLICY.md) is the prepared Console URL | Anonymous HTTPS access and the rendered canonical text were verified after commit `4017193fb57a49346b621410bd1f4b6de9fd5894`. The policy identifies the existing public support tracker. Actual Console entry, worldwide availability and Google Play acceptance remain unverified; no email or legal identity has been invented. |
| Target audience and IARC rating | Pending final collection review | The intended positioning is a general art collection. Complete the questionnaire against every final artwork and feature; do not infer an official age rating from the paper-art medium. |

Google's [Data safety guidance](https://support.google.com/googleplay/android-developer/answer/10787469) distinguishes local-only processing from data transmitted off-device and includes SDK behaviour in the developer's declaration. The proposed answers above depend on the final implementation matching this audit. Optional support reports are initiated in an external browser; Yoru does not silently attach app data to them.

## Permission and component audit

This section reflects the implemented permission and startup changes, superseding the earlier `639f42a` debug baseline. The [current source manifest](../app/src/main/AndroidManifest.xml), [archived merged debug manifest](../docs/evidence/dependency-notices/manifest-after.xml), [permission-removal evidence](../docs/evidence/least-privilege.json) and [dependency/startup review](../docs/evidence/dependency-notices.json) establish the configuration below. A final merged **release** manifest and signed production artifact have not yet been verified; inspect those separately before submission.

| Manifest entry | Verified status | Purpose or finding |
| --- | --- | --- |
| `SET_WALLPAPER` | Retained | Requests the selected static wallpaper through `WallpaperManager`. No runtime photo/storage grant is required. |
| `RECEIVE_BOOT_COMPLETED` | Retained | Restores date/scheduling checks after the device restarts. |
| `WAKE_LOCK` | Retained | Added by WorkManager to support bounded scheduled work. |
| `ACCESS_NETWORK_STATE` | Removed by manifest merging; absent from the inspected app | Daily work has no network constraint. The removal was verified in the merged manifest and installed debug package. |
| `FOREGROUND_SERVICE` and `SystemForegroundService` | Removed by manifest merging; absent from the inspected app | Yoru uses ordinary, non-expedited work and has no foreground-work API call. There is no implemented foreground-service use case to declare. |
| App-specific `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | Retained, signature-protected | AndroidX compatibility permission for private dynamic receivers. Its package prefix follows the build variant. |
| Live wallpaper service | Retained, exported with `BIND_WALLPAPER` | Android's binding permission protects the service; it is not a user-data access request. |
| WorkManager job service and recovery receivers | Retained | `SystemJobService` is exported with `BIND_JOB_SERVICE`; recovery components remain. The app's own rotation receiver is not exported. |
| Diagnostic/profile receivers | Retained, protected by `DUMP` | These library receivers require the system debugging permission. |
| `EmojiCompatInitializer` | Automatic startup metadata removed | The transitive emoji library remains; its automatic downloadable-font-provider initialization is disabled. No manual EmojiCompat initialization is present in the reviewed app source. |
| Other AndroidX startup entries | Retained | `WorkManagerInitializer`, `ProcessLifecycleInitializer` and `ProfileInstallerInitializer` remain in the merged manifest. |
| Debug tooling activities | Present in debug only | Preview/test tooling includes a platform light-themed test host outside product navigation. Release dependency review excludes the debug tooling/test-manifest artifacts; confirm the activities are absent from the final release manifest. |

The [recorded Android CI run at `086935d1955a1fac463b7bf6f798def1d242ea21`](../docs/evidence/ci-086935d.json) passed all four device tests. Its ordinary-worker test checked the installed permission/service removals, observed a matching actual `JobScheduler` job and completed the production `RotationWorker` with `SUCCEEDED`; see [the device result](../docs/evidence/ci-086935d/screenshots/ordinary-worker.json). This demonstrates that ordinary work executed on that API 36 emulator after the removals. It does not establish exact-midnight, Doze or manufacturer-specific delivery.

No `INTERNET`, photo/media/storage-read, location, camera, microphone, advertising-ID, notification or exact-alarm permission appeared in the inspected merged debug manifest. No existing-wallpaper pixel read was found in the production implementation. Static wallpaper writes request `allowBackup = false`; private app backup and device-transfer domains are excluded. Typeface files are bundled, and removing the automatic EmojiCompat initializer avoids its otherwise inherited font-provider startup. These findings support the proposed no-collection answer; they do not replace review of the final release artifact and any later SDK changes.

## Offline privacy policy and remaining publication work

Settings → Privacy retains the short `privacy_body` summary and adds **Read the full privacy policy**. The full view reads the exact packaged bytes of [PRIVACY_POLICY.md](PRIVACY_POLICY.md) and displays native, selectable text with headings inside a scrollable dark dialog. [Asset preparation](../tools/production/prepare_app_assets.py) uses that document as the single authored source and rejects policy changes during packaging. The policy describes local retention/deletion and identifies the existing public GitHub support tracker as a contact mechanism. Its support action uses the app's existing external-link handler and sends no app-state attachment. See [offline-policy verification](../docs/evidence/offline-privacy-policy.json) for the exact source and artifact scope; enlarged-font device qualification remains separate.

The prepared public policy URL is [the rendered canonical repository page](https://github.com/DecoyINDIA/Orihon-Yoru/blob/main/release/PRIVACY_POLICY.md). After commit `4017193fb57a49346b621410bd1f4b6de9fd5894`, an anonymous HTTPS request returned HTTP 200 with `text/html`, no download disposition and a rendered policy article matching the canonical text. The commit-pinned raw source separately matched all 4,373 canonical bytes. The article contained no editable form controls. See [public-policy URL verification](../docs/evidence/public-privacy-policy-url.json) for exact responses, hashes and limits.

This makes the existing rendered page a reasonable prepared URL without introducing another hosting service. The raw Markdown endpoint is retained as integrity evidence; the rendered HTML page is the intended Console link. Before release, recheck availability and enter the URL in Play Console. The existing public support tracker remains the contact mechanism. Google's [User Data policy](https://support.google.com/googleplay/android-developer/answer/10144311) and [review preparation guidance](https://support.google.com/googleplay/android-developer/answer/9859455) require an active, publicly accessible, non-editable policy webpage without sign-in or geographical restrictions. One anonymous retrieval does not prove worldwide availability or Google Play acceptance, and the Console declaration has not been submitted.

## Publisher-only fields still required

The authenticated Play Console account, legal developer details, public contact email, account type/creation date, production access, countries, pricing, tax/merchant profile and upload-key custody were not available to this review. No values have been fabricated or submitted.

Google requires a privacy-policy link even for apps that do not access personal data. The prepared URL above has verified anonymous HTML delivery; it has not been entered in Play Console or accepted by Google Play. See [prepare your app for review](https://support.google.com/googleplay/android-developer/answer/9859455) and [Data safety guidance](https://support.google.com/googleplay/android-developer/answer/10787469). No publisher email, legal identity or Console declaration is invented by this document.

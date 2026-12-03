# Google Play declaration inputs

Prepared: 3 December 2026. These are review inputs, not submitted Play Console declarations. Recheck the final signed release artifact before submission. The collection is still in production; this document does not claim that 366 artworks are currently available.

## Proposed answers supported by the current application

| Topic | Proposed input | Evidence and remaining check |
| --- | --- | --- |
| Product | Orihon Yoru; Android app; Personalization | Independent application ID is `com.orihon.yoru`. Confirm package availability in the publisher's Play Console before the first upload. |
| App access | All regular functionality is available without sign-in or credentials | Scene 366 is intentionally restricted to February 29. Explain that date restriction in reviewer notes; do not add a hidden access bypass. |
| Advertising | No ads | No advertising SDK or advertising-ID permission is present in the inspected source and merged debug manifest. Confirm the release dependency graph and manifest. |
| In-app purchases | None | No billing SDK or in-app purchase flow is implemented. A paid store download is handled by Google Play; publisher pricing and merchant setup remain external tasks. |
| Data collection and sharing | Proposed: no user data collected or shared by the app | Preferences, favourites, annual selections and wallpaper IDs stay on-device. No application server or direct network permission is present. Final transitive-SDK and release-artifact review remains required. |
| User accounts | No account creation or login | There is no Yoru account or remote account-deletion flow. Local data can be removed through Android's app-storage controls. |
| Encryption declaration | Do not invent a transport claim | There is no app data-upload channel to certify. Answer only the questions shown by the actual no-collection form path. |
| Independent security review badge | No | Specialist code review and tests are not a Google-authorized MASA assessment. |
| Privacy policy | Prepared in `PRIVACY_POLICY.md` | Publish it at an accessible public webpage, provide the final publisher contact email, and link the policy from the store listing and app. These publication steps have not been verified. |
| Target audience and IARC rating | Pending final collection review | The intended positioning is a general art collection. Complete the questionnaire against every final artwork and feature; do not infer an official age rating from the paper-art medium. |

Google's [Data safety guidance](https://support.google.com/googleplay/android-developer/answer/10787469) distinguishes local-only processing from data transmitted off-device and includes SDK behaviour in the developer's declaration. The proposed answers above depend on the final implementation matching this audit. Optional support reports are initiated in an external browser; Yoru does not silently attach app data to them.

## Permission and component audit

The inspected baseline merged **debug** manifest at commit `639f42a7791b0608f96b2fe210cb3b78fcb421a1` adds library entries beyond the two original app permissions. Audit the release manifest separately; a source-manifest-only review is insufficient.

| Manifest entry | Purpose or finding |
| --- | --- |
| `SET_WALLPAPER` | Requests the selected static wallpaper through `WallpaperManager`. No runtime photo/storage grant is required. |
| `RECEIVE_BOOT_COMPLETED` | Restores date/scheduling checks after the device restarts. |
| `WAKE_LOCK` | Added by WorkManager to support bounded scheduled work. |
| `ACCESS_NETWORK_STATE` | Added by WorkManager. It is not permission to transmit data; the app does not declare `INTERNET` or request a network constraint. |
| `FOREGROUND_SERVICE` | Present in the inspected WorkManager merge, although Yoru does not call foreground-work APIs. Remove the unused permission/service if the final WorkManager configuration permits it, then rebuild and verify. Do not invent a foreground-service use case for the Console. |
| App-specific `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | Signature-protected AndroidX compatibility permission for private dynamic receivers. |
| Live wallpaper service | Exported only with Android's `BIND_WALLPAPER` permission. This protects the service; it is not a user-data access request. |
| WorkManager job service | Exported with `BIND_JOB_SERVICE`. App's own rotation receiver is not exported. |
| Diagnostic/profile receivers | Library receivers are protected by the system `DUMP` permission. |
| Debug tooling activities | Preview/test activities are present only through debug tooling, including a platform light-themed test host. They must be absent from the release artifact. They are not product navigation. |

No `INTERNET`, photo/media/storage-read, location, camera, microphone, advertising-ID, notification or exact-alarm permission appeared in the inspected merged debug manifest. No existing-wallpaper pixel read was found in the production implementation. Static wallpaper writes request `allowBackup = false`; private app backup and device-transfer domains are excluded.

AndroidX's automatic EmojiCompat initializer was also present in that merge. Its font-provider behaviour needs a final decision because the product bundles its typefaces and promises offline operation. Confirm removal of an unused initializer or document and verify the retained behaviour before finalizing the no-collection declaration.

## Publisher-only fields still required

The authenticated Play Console account, legal developer details, public contact email, account type/creation date, production access, countries, pricing, tax/merchant profile and upload-key custody were not available to this review. No values have been fabricated or submitted.

Google requires a privacy-policy link even for apps that do not access personal data, with a public webpage available without sign-in or geographical restrictions. A repository Markdown file is preparation, not evidence that the required policy page is published. See [prepare your app for review](https://support.google.com/googleplay/android-developer/answer/9859455) and [User Data policy](https://support.google.com/googleplay/android-developer/answer/10144311).

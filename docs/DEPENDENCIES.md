# Runtime dependencies and notices

The current release runtime resolves 76 unique external library coordinates.
[release-runtime.json](dependencies/release-runtime.json) records their versions,
artifact hashes, publisher POM URLs and licence declarations. This inventory
excludes the local core module, build plugins, debug tooling and test libraries.
All listed libraries declare Apache-2.0; `listenablefuture:1.0` inherits that
declaration from its `guava-parent:26.0-android` POM.

The application bundles the complete Apache licence and component list in
`app/src/main/res/raw/third_party_notices.txt`, accessible offline from
**Settings → Fonts & open source → Software notices**. The separate Fraunces and
Instrument Sans notices and original source records remain intact. The software
notice also retains the inspected AOSP/native and Filament-math copyright lines
from AndroidX Graphics Path 1.1.0.

The native review traced the official release to its source endpoint and checked
all four shipped `.so` files. The build disables the C++ standard-library link;
the binaries depend on Android's `libm`, `libdl` and `libc`. The inspected source
does not establish redistribution of a separate Skia or libc++ library, so the
inventory does not invent those entries. Exact hashes and review limits are in
[graphics-path-native-review.json](evidence/dependency-notices/graphics-path-native-review.json).

## Updating the inventory

From the repository root, resolve the actual release configuration:

```sh
./gradlew --init-script tools/release/dependency_inventory.init.gradle \
  :app:auditYoruReleaseDependencies --console=plain
```

The generated `build/reports/dependencies/release-runtime.json` contains the
resolved coordinates and local artifact paths. Compare it with the checked-in
inventory whenever dependencies change. Inspect each new or changed publisher
POM, inherited licence declaration, embedded licence/NOTICE file and any bundled
native source before updating the notice resource. POM declarations alone do not
describe every embedded component. Rebuild and verify that the notice and font
licence bytes remain present in the APK and readable in the application.

The existing `META-INF/AL2.0` and `META-INF/LGPL2.1` packaging exclusions matched
no resources in this resolved runtime inventory. The inspected historical APK
already retained six identical Apache licence resources. This audit therefore
does not claim those exclusions removed an observed licence. The new offline
page supplies a complete, visible runtime component list and the native source
attributions; future artifact changes require another inspection.

## Startup and privacy boundary

The merged application originally inherited EmojiCompat 1.7.0's automatic
initializer. Its exact published source initializes a downloadable-font
configuration and requests loading after the first Activity resumes. Yoru's
typefaces are bundled, and the application has no manual EmojiCompat setup.
The manifest now removes only that initializer using AndroidX's
[documented configuration](https://developer.android.com/reference/androidx/emoji2/text/EmojiCompatInitializer).
WorkManager, process-lifecycle and profile-installation startup metadata remain.

The application continues to have no Internet permission, account, advertising
SDK or remote analytics SDK in the inspected runtime configuration. Removing
the emoji initializer avoids that identified automatic provider request; it is
not a claim about every system service or manufacturer implementation. Startup
and manifest findings, source hashes and actual packaging verification are
recorded in the dependency-notices evidence.

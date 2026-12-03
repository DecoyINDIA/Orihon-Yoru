# Artwork storage

Each three-digit scene directory contains its original generated master,
native-resolution WebP wallpaper, proportional thumbnail, generation prompts,
metadata and independent hash-bound review. Each approved directory is published
in an individual commit before the next scene is generated.

Masters are preserved in Git but are excluded from the Android application.
Application assets are built from reviewed metadata; candidates and inherited
Orihon images cannot be silently packaged. The release build requires all 366
scenes. Exact binary duplicates and changed assets fail validation.

Initial generation capability returns 841 × 1870 native pixels for the 9:20
target. This is recorded honestly; no enlargement is described as additional
detail. Final on-device image-quality checks remain required. Compression keeps
native dimensions and uses WebP quality 96; thumbnails use proportional
downsampling. The first measured image establishes a storage estimate, which
will be recalculated as the collection grows.


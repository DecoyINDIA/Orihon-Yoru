# Orihon Yoru brand and interface guidelines

Status: the logo, wordmark and icon family retain their integration review. The scene 001 promotional graphic is a provisional development asset pending scene 001 recalibration; it is not approved for store publication. All publication remains subject to the project release gates.

## Identity

Orihon Yoru is a quiet exhibition of nocturnal origami worlds for Android. Its signature is recognizably folded construction, held in selective light. The product name is **Orihon Yoru** in app listings, accessibility labels, prose and metadata. `Yoru` may be used after the full name has established context.

The symbol is a three-panel folded book. Its alternating planes connect the Orihon name to the physical act of folding; the cream, muted lilac and lamplight faces belong to Yoru's dark palette. It deliberately has no lunar disc, stars or ornamental glow. Preserve the Xolver publisher attribution convention in the About/Settings area as `powered by solver`, linked to the verified DecoyINDIA publisher profile. Do not claim an affiliation with OpenAI or any other organization.

The current owners' [origami-first direction](ORIGAMI_FIRST_ART_DIRECTION.md), [catalogue](MASTER_ARTWORK_CATALOGUE.txt) and [directives](OWNER_DIRECTIVES.md) govern artwork interpretation. The subject's folded construction must be immediately apparent at both full size and thumbnail size. Paper texture on a realistic miniature does not satisfy this identity. Darkness supports readable folds, material depth and the scene's atmosphere.

## Symbol and wordmark

The native source of truth for the symbol is `app/src/main/res/drawable/ic_yoru_mark.xml`; its 108-unit viewport contains the visible mark between x29–79 and y31–77. The monochrome version is `ic_yoru_mono.xml`. The same geometry generates the SVG and PNG family; do not redraw it independently in marketing tools.

Use the horizontal lockup when there is room for a wordmark, and the symbol alone for launcher, splash and compact identification. The wordmark sets **Orihon** in Fraunces Light and **Yoru** in Fraunces Light Italic. Exported wordmarks are outlined, so the portable SVG files do not depend on installed fonts.

Maintain at least 12 units of space around the visible symbol, using the native 108-unit grid. The supplied launcher assets contain more intrinsic breathing room; preserve their full canvas. For non-launcher use, keep the visible symbol at least 24 CSS pixels or 24dp wide. Use the provided 48px and 96px icon previews to judge the smallest normal launcher presentations. Use a horizontal lockup at 240px wide or larger; below that, use the symbol and ordinary accessible text.

Use dark or transparent-on-dark variants only. Do not stretch, rotate, add bevels, add shadows, round the symbol's corners, or recolor individual panels. Do not add the publisher credit inside the logo. The monochrome version has separated planes; let Android supply the user's themed color rather than inventing a light app theme.

| Asset | Purpose |
| --- | --- |
| `branding/mark.svg` | Color symbol, transparent canvas for dark surfaces |
| `branding/mark-on-dark.svg` | Color symbol on Night |
| `branding/mark-monochrome.svg` | Single-color symbol with transparent negative space |
| `branding/wordmark.svg` | Outlined wordmark, transparent canvas for dark surfaces |
| `branding/logo-horizontal-dark.svg` | Complete horizontal lockup on Night |
| `branding/logo-horizontal-transparent.svg` | Complete lockup for an existing dark surface |
| `branding/previews/` | Small-size and illustrative mask inspections |

## Permanent dark color system

The app uses one fixed dark scheme. It does not follow system light mode and has no theme selector or dynamic-color override. Wallpaper color may vary, but native UI surfaces remain within this system.

| Role | Name | sRGB value | Use |
| --- | --- | --- | --- |
| Background | Night | `#0D1018` | Window, splash, navigation and principal canvas |
| Surface | Paper Shadow | `#151A24` | Dialogs, input fields and restrained grouping |
| Primary text | Paper Edge | `#ECE7DD` | Reading text, titles and first symbol panel |
| Secondary accent | Mist | `#A8A4C6` | Secondary labels and middle symbol panel |
| Action accent | Lamplight | `#C8A87B` | Primary actions, selected state and third symbol panel |
| Muted reading text | Quiet Text | `#B4B5C0` | Descriptions and supporting interface copy |

Computed opaque-text contrast on Night is 15.43:1 for Paper Edge, 7.96:1 for Mist and 8.46:1 for Lamplight. These values describe those exact color pairs, not a blanket accessibility approval of every screen. Check disabled text, translucent surfaces, artwork overlays, focus and selected states separately. Selection must also be available through semantic state and shape, not color alone.

The native startup theme, API 31 splash, window background, system bar flags and Compose color scheme all use the same dark identity. Android's wallpaper picker, system permission controls, third-party browser and other externally owned surfaces follow their host rules; copy explains the handoff where relevant. A themed launcher icon may also use user-selected system colors. Neither changes the app's fixed dark scheme.

## Type and layout

Fraunces Light provides the exhibition voice. Use it for scene titles and editorial headings; reserve the italic for the Yoru wordmark and occasional short emphasis. Instrument Sans provides readable controls, settings, descriptions and operational messages. Use Instrument Medium for short labels where added weight improves recognition.

The bundled static display instances use weight 300, optical size 144, SOFT 0 and WONK 1. Do not substitute the softer inherited instance without reviewing the resulting character. Body text must use scalable `sp` in Compose. Avoid embedding body copy in images inside the app, and allow content to scroll at large font scales.

Use the actual types and sizes in `ui/Theme.kt` as implementation tokens. Favor open space, a narrow caption hierarchy and restrained 3–6dp image/control corners. The artwork is the main object, not a decorative background behind dense cards. Tonight shows the full portrait with aspect-preserving fit; Collection uses actual available thumbnails. The production count is a debug diagnostic, never a claim that the full collection has shipped.

Every action has at least a 48dp touch target. Give artwork meaningful scene titles, favorite actions explicit save/unsave labels, and screen headings heading semantics. Keep controls outside the artwork where practical. Essential information must not depend on hover, fine motion, color or the decorative typeface.

## Artwork and motion

Preserve the 9:20 creative target without stretching. The upper quarter should generally remain quiet enough for clocks and status information, while the focal subject must remain legible after realistic device crops. Meaningful folds, planar geometry, paper edges and believable material shadows are required. Use motivated local light; avoid indiscriminate glow, fake neon and a uniform black-stage formula across the collection.

Each new artwork requires independent full-size and processed-thumbnail review against the origami-first gates and the owner's elevated artistic standard. The brand system does not replace that review. Scene 001 in the promotional graphic is the origami-first revision whose master SHA is recorded in `branding/asset-manifest.json`. Its earlier approval was reopened by owner directive `536570043bb4883f177bfc90afb3709a41c2f876`; scene 001 and this promotional derivative are currently provisional. The original brand inspection is preserved in `branding/review-before-artistic-recalibration.json` and does not establish current promotional publication approval.

Navigation currently uses a 150ms crossfade. The implementation sets it to zero when Android reports animators disabled. Do not introduce floating particles, perpetual logo animation, parallax or paper-turn theater without a demonstrated interaction need and actual performance review. Motion should explain continuity and keep the artwork still enough to inspect.

## Voice and claims

Use calm, direct language that tells the user what happens. `Tonight`, `The collection`, `Set wallpaper`, `Home`, `Lock`, and `Both` are the principal interface terms. The promotional line is **Night worlds, folded in paper.** It describes the work without promising an unverified collection size or resolution.

Explain daily rotation as randomized annual discovery without repetition for successful automatic daily selections. Explain manual choices separately: they can revisit a scene and pause automatic changes for the current day. Android background execution can delay a scheduled change. Do not claim exact midnight delivery, unrestricted lock-screen support on every manufacturer, device-tested behavior before evidence exists, or an exclusive leap-day image on ordinary dates.

Do not describe native 841×1870 artwork as Full HD, 1440p or 4K. Do not promote all 366 artworks as available until catalogue, individual reviews, asset integration and remote verification actually establish that count. Avoid awards, rankings, testimonials and product-quality guarantees without evidence.

## Android and store assets

Adaptive launcher XML uses separate Night background and fold-book foreground layers. API 33 resources include the monochrome layer. The circular and rounded-square images in `branding/previews/` are illustrative deterministic mask checks; they are not device captures or proof of every launcher's behavior.

The prepared Play icon is `release/google-play/graphics/icon-512.png`: 512×512, 32-bit RGBA PNG with an opaque background and no pre-rounded mask. The development feature graphic is `feature-1024x500.png`: 1024×500, 24-bit RGB PNG with no alpha. It uses the currently provisional scene 001, an aspect-preserving crop, a restrained edge fade, and the native outlined wordmark. The original wallpaper is unchanged. `branding/feature-layout.svg` is the editable layout source and embeds the same provisional artwork crop; all lettering is outlined. Both feature files are retained for development and historical review, with store publication blocked until scene 001 is recalibrated and approved, its derivatives are refreshed, and the final feature graphic is independently reviewed.

These formats match the [Google Play preview asset requirements](https://support.google.com/googleplay/android-developer/answer/9866151?hl=en) and [icon design specifications](https://developer.android.com/distribute/google-play/resources/icon-design-specifications), checked 3 December 2026. Recheck the live requirements before publication. Google applies its own icon masking; keep the uploaded file square. The feature graphic's dark palette is an intentional continuity decision for this product; inspect its visibility in the actual store context before release.

Suggested feature alt text: `Orihon Yoru: an origami steam train circles a layered mountain landscape at night. Night worlds, folded in paper.`

Store screenshots must come from the installed application and accurately reflect the shipping build. The promotional graphic is not a screenshot. Actual screenshot capture, device cropping, launcher masks, native splash behavior, large text and TalkBack remain release checks, with evidence stored separately from this brand package. Trademark clearance and store publication have not been performed by generating these assets.

## Reproduction and verification

From the repository root:

```sh
python3 -m pip install -r branding/requirements.txt
python3 branding/build_assets.py
```

The script reads the native vector drawables, bundled fonts, current scene 001 master and its metadata. It does not fetch imagery, regenerate artwork or alter wallpaper assets. It produces SVGs, small raster previews, the two prepared Play graphics and `branding/asset-manifest.json` containing dimensions, formats, SHA-256 digests and the source artwork's current status. Generation does not approve publication: the manifest records provisional source artwork as development-only and approved source artwork as prepared but requiring promotional review. Pillow 13.0.0 and fontTools 4.61.1 are the recorded generation environment.

The historical visual inspection covered the actual 48px/96px icon previews, 512px Play icon, 1024×500 feature graphic and independently rendered vector lockup, feature layout and monochrome symbol. The small symbol retained three distinct panels; the feature retained legible folds and lettering without clipping. Those observations remain evidence of the inspected bytes, while the feature's current publication status is provisional. The logo, wordmark and icon review remains valid for integration. Reviewers must still challenge them on device and in store context. Reproduce and inspect after any native path, font or approved scene 001 replacement; keep old promotional derivatives explicitly marked as development assets until replaced and reviewed.

Fraunces and Instrument Sans remain under their bundled SIL Open Font License 1.1 files. Preserve `app/src/main/res/raw/fraunces_ofl.txt`, `instrument_sans_ofl.txt` and `font_sources.txt`, including source URLs, hashes and static-instance provenance. Existing project license and publisher attribution remain applicable. This document does not grant third-party trademark or location endorsement.

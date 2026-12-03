# Scene067 — targeted encoding review

The matching unadjusted 1:1 crops confirm the root concern. Quality 94 changes the native upper field: fine plum variation becomes faint coarse plateaus/mottling. This is subtle at full composition and was missed in my earlier broad review. It is separate from the preserved paper joints and tank identity.

Quality 98 and100 retain more variation, but neither is native-equivalent in the dark field. I cannot establish a large practical advantage of 100 over 98 from these actual crops. Lossless WebP is visually identical in the inspected crops and decodes pixel-for-pixel identically across the entire image.

| Encoding | Bytes | Increase over Q94 |
|---|---:|---:|
| Existing Q94 |94,722|0|
| Q98 |147,878|53,156|
| Q100 |177,478|82,756|
| Lossless |1,031,644|936,922|

**Recommendation:** select lossless WebP for 067, subject to root decision and exact-file final review. It resolves the observed change without editing the artwork. This is a measured per-scene exception, not a global encoding or delivery policy. The native remains 841×1870.

Twelve actual upper-field/near-joint panels were inspected, with one source pixel per panel pixel and no recolouring, exposure lift or upscale. All preparation and panel hashes are in `encoding-manifest.json`; exact findings and limitations are in `creator-findings.json`. Frozen production assets remain unchanged.

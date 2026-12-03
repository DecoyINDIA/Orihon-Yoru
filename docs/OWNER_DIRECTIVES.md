# Owner directives — live production communication

The owner cannot send additional messages to the running ChatGPT production session. The main branch is now the authoritative channel for subsequent owner instructions.

Before each new artwork or engineering task, refresh remote main and inspect this document and any new owner-directive commits. Integrate changes safely without discarding local work. Apply the latest owner instructions before continuing. Record the directive commit SHA acknowledged in the production ledger. Do not overwrite this document or ignore newer owner commits.

Immediate instructions:
- Read docs/MASTER_ARTWORK_CATALOGUE.txt in full; it contains the authoritative 366-scene Gemini catalogue and production brief.
- Read docs/ORIGAMI_FIRST_ART_DIRECTION.md and apply its mandatory origami-first acceptance gate.
- Review the first steam-engine artwork and regenerate if it fails the origami standard. Audit other existing artwork similarly.
- Preserve creative and engineering autonomy within the owner's requirements. Verify, commit and push each completed artwork or meaningful task individually to main before continuing.

This communication mechanism does not itself guarantee that a running session will refresh the repository; the executing agent must actively retrieve and apply the directives.

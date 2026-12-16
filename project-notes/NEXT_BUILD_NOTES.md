# Next build notes (not started)

## Preview area: whole block, 30% of screen, both tabs
Owner decision (2026-12-15): the limit is not just the video picture. The whole preview block
must fit in 30% of the screen height on both the Video tab and the V2 tab:

- the player picture
- the transport bar
- the Before / After / Side by side chips
- the sync caption
- the Side by side before/after view

Status: NOT BUILT. Build 124 (1.1.0.43) set only the picture to 30%, with the controls outside it.
That does not match this decision and must be changed in the next build.

Open point to confirm before building: with 30% for everything, the clip row
("Clip … / Change / Remove clip") on the Video tab is outside or inside the block? Default: outside,
so Remove clip stays reachable.

## Observed on build 124 (screenshots 2026-12-15 07:50, uploads/)
- V2 tab, no clip chosen: the black "Tap to choose a target video" box is about 52% of screen
  height. Cause: the empty-state box is 30% + 200 dp (the allowance added for controls). Must
  become 30% of screen for the whole block.
- Video tab, no clip chosen: the "Tap to pick a target video" card is about 26% of screen height.
  Should be 30% for the whole block to match the rule.

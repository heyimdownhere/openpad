# Design

## Walk screen variations (2026-12-06)

Mockups of the walk screen, all in mph (the C2S range is 1.0–4.0 mph).

- **Canvas:** https://claude.ai/artifact/WDi4stgGXqaR77UfAzEJ7C (claude.ai artifact, private to the owner)
- **Source:** [`walk-screen/`](walk-screen/): one `.dc.html` file per screen plus the canvas layout. They render in the claude.ai design canvas, not as plain web pages.

| Board | Idea |
|---|---|
| A · `Main` | The shipped layout: big speed, tiles, speed rail on the right with marks every 0.5 mph |
| B · `Dial` | Speed on a circular dial, − / + under it |
| C · `Glance` | Large type readable from the treadmill: time hero, big labelled stats, horizontal slider |
| D · `Goal` | Daily step goal with a weekly strip, speed stepper |
| E · `Thumb` | Everything in the bottom half for one thumb, Navy & amber theme |
| F · `MixF` | A + goal strip under the header + C's big labelled stats |
| G · `MixG` | C's time hero + D's goal card + A's rail |
| H · `MixH` | A's rail + stacked big stats + goal ring pill in the header. **Chosen** (with F's goal strip instead of the pill) and built into the Android app |

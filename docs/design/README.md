# Dashboard design

The visual design of the dashboard ([work package](../services/dashboard.md)), approved by the team on 2026-12-08. The mockup is [`RoomFlow dashboard – Nordic Design_Draft.html`](./RoomFlow%20dashboard%20–%20Nordic%20Design_Draft.html): open it in a browser. It is a reference for layout, colours and sizes, not code that the dashboard builds from.

## Palette: Nordic Cyan

Mostly white and charcoal, with one calm cyan as the only accent (about 70 % whites, 20 % charcoal, 10 % cyan).

| Name | Hex | Used for |
|---|---|---|
| Soft Charcoal | `#191D20` | Primary text, sidebar |
| Deep Slate | `#324B50` | Chart lines and bars, occupied rooms |
| Graphite Text | `#5F696E` | Small secondary text |
| Muted Graphite | `#737D82` | Icons and large secondary text only (4.2:1 on white, too low for small text) |
| Silver Mist | `#DFE5E7` | Borders, dividers, grid lines |
| Porcelain | `#F5F7F8` | Page background, bar tracks |
| Pure White | `#FFFFFF` | Cards, tables, panels |
| Glacier Cyan | `#B9DCE4` | Selected item, highlighted KPI tile, Confirmed badge and Awaiting Check-In tag, Used Hours, chart area |

Status colours: Available `#81B5A0` (occupancy under 50 %, Checked In), Warning `#DCC18B` (occupancy 50–90 %, error banner, No Signal), No-Show `#CE8D8D` (occupancy over 90 %, No-Show). Badges and tags use light tints of these with dark text.

## Rules

- One cyan only, no lighter or darker variants. Dark text on cyan and on every status colour, never white.
- A status colour never stands alone: a number, a word or an icon sits next to it.
- Titles, labels and status words use Title Case; sentences, captions and the error banner use sentence case.
- Cards are white on porcelain with a 1 px Silver Mist border and a 12 px radius. No shadows on cards, no gradients.
- Font: Inter, bundled with the page (`@fontsource-variable/inter`), with slightly tightened tracking and tabular figures for numbers. Page title 28 / 700, card title 18 / 600, KPI value 32 / 600, body 15, captions 13.

## Layout decisions

- One page: a charcoal sidebar whose entries jump to sections of that page, and a card grid with the five required elements plus the optional recent bookings list.
- The sidebar highlights the entry of the section in view (cyan, `aria-current`): a click highlights the chosen entry, scrolling moves the highlight along, and a page opened with a section in the URL (`#booked-vs-used`) starts on that entry. Cards side by side share one top, so the highlight stays on whichever of them was chosen; at the end of the page the last row counts as reached.
- A button at the top of the sidebar collapses it, so the cards get the full width. Collapsed, beside the content it shrinks to a rail with the brand mark and the button; on narrow screens, where the sidebar sits above the content, it shrinks to a bar with the brand and the button. The button reports its state (`aria-expanded`), and the browser's local storage keeps the choice across reloads; where storage is blocked, the sidebar starts expanded.
- The live marker and the "Last Updated" time sit in the Live Occupancy card.
- Live Occupancy draws the rooms in use as the mockup's rows with bars, and the rooms without people below them as compact rows: smaller, without a bar. The mockup draws every room with a bar; with many empty rooms the few bars that matter got lost among empty ones. A room changes lists only when two readings in a row say so; a single reading with people shows in its compact row instead, with a *Just Entered* tag in the place of a bar, so someone passing through does not reshuffle the card. What moves there moves the same way: a bar's width, a row that gets a new place and a row that appears all take 0.4 s with the same easing (`--motion` in `style.css`), and change at once under the reduced-motion setting.
- The tags in Live Occupancy carry the colours of what they stand for: *Awaiting Check-In* is Glacier Cyan like the Confirmed badge, *No-Show* has the No-Show tint, *No Signal* the Warning tint and *Nearly Full* the tint of the red level; *Just Entered* is outlined in Deep Slate like the Occupied icon, and *No Booking* is plain.
- A room's hover card is a floating layer like the filter panel: white, with the 12 px radius and, unlike a card, a soft shadow. It takes its place below the room, or above it near the bottom of the window.
- One **Filter** button in the header opens a panel. *Building* filters the whole page through the `buildingId` parameter of the analytics endpoints and is kept in the URL. *Room Status* (Live Occupancy list) and *Booking Status* (Recent Bookings list) filter in the browser.
- Details stay one step away instead of always on screen: exact occupancy percentages and a room's details in its hover card, booked/used hours on hover, the Booked vs Used definitions behind an info button, recent bookings beyond the first five behind "Show All" in the card header. The expanded list leaves the Booked vs Used card beside it at its own height.

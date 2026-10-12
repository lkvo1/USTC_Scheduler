---
version: 1
slug: "ustc-scheduler-feature-home-homescreen-kt-843e784e"
primary_target: "app/src/main/kotlin/cn/edu/ustc/scheduler/feature/home/HomeScreen.kt"
related_targets: ["core/designsystem","app/src/main/java/cn/edu/ustc/scheduler/MainActivity.java","app/src/main/kotlin/cn/edu/ustc/scheduler/feature"]
---

# Main application

Mode: operate. Native Android phone and tablet. User chose a replacement visual world, then selected the 清晰时序 HTML sketch. First priority: quickly identify the next event and approaching deadlines.

## Direction contract

THESIS: Make time the stable reading anchor. Put the next event and approaching deadlines before setup and statistics; replace the previous stack of equal white cards with open, ruled sections.

OWN-WORLD: Blue-tinted paper (#EDF2FA), pale blue header (#E1E9FA), ink (#253348), cobalt action (#4460BF), tinted annotation (#59677D), restrained red for overdue. System sans mapped to Material roles, 24 dp page gutters, fine rules, a fixed time column. Material buttons, chips, FAB and adaptive navigation carry the same roles in dark mode.

STORY: Read when and where to go next; spot work that is due; open an item or record a new one. Undated work remains explicitly awaiting a date. Setup stays accessible below the immediate agenda.

FIRST VIEWPORT: A pale blue title and date band. Below it, a large start time left of a fine vertical rule and event title/location on the right. Open deadline rows follow with aligned times; today's schedule begins beneath. One tonal FAB in a dedicated lower-right action area so it never overlaps scrolling links; four Material destinations at bottom on phone, a rail on tablet. Empty/finished days honestly replace the next event with a quiet state and keep deadlines visible.

FORM: 清晰时序, grounded academic time-figure composition, index 3. Chosen sketch: .impeccable/mocks/decision/timeline.html. seed: none (unavailable). The installed launcher returned the assignment but no SEED REFERENCE field; retained decision payload records the user's selection.

FINISH: unreviewed and undocumented is unfinished; this build ends with the finish review, the verdict, DESIGN.md, and every shipping raster carrying its provenance

## Verified adaptations

- Below 700 dp screen height, the home title and date share a compact band, with less section spacing. Large fonts retain their scale and the next-event preview is bounded; the first deadline remains visible.
- The FAB uses a dedicated bottom action area on Today and Schedule.
- Independent native finish review returned ship after verifying both adaptations on phone, tablet, dark theme and 1.3 font scale.

# Usage surfaces

Share ranked rows and adjustable hourly bars across today and report drilldowns. Keep selected dates when opening details. Compare only complete periods. Preserve hourly snapshots as private files without changing Room. Use the same live source for all widget instances, gate shortcuts on Android access and show actual service connection. Validate together after the edits.

## Visual review

- Product: a private Android monitor for people setting daily app budgets.
- Character: calm, precise, legible.
- World: a time instrument in graphite or off-white.
- Moments: the selected hour and the remaining budget.
- Signature: a 24-hour track with a movable reading and explicit hour controls.

Source audit: unify page insets, strengthen the hour series against both backgrounds, use tabular figures, distinguish the selected bin by shape, wrap large controls, and name delayed changes. Keep animation tied to the selected value or destination. Verify physical readability, TalkBack order, motion and launcher clipping on a phone before claiming visual acceptance.

## Measured evidence

| Text against page background | Dark | Light |
| --- | ---: | ---: |
| Primary text | 16.62:1 | 16.19:1 |
| Secondary text | 9.83:1 | 6.41:1 |
| Accent | 9.55:1 | 6.63:1 |

Computed from the sRGB theme values using relative luminance. All six exceed 4.5:1 for normal text. These ratios do not cover disabled states, translucent elements or OEM rendering. The large total answers how much time was used; the adjustable hourly chart answers when; ranked app rows answer where. The selected hour has a marker, text readout and previous/next controls so color and fine pointing are not required. The same chart and rows serve historical drilldowns to avoid making users learn another representation.

Standalone JVM checks passed for seven timeline scenarios, strict edits and blocking decisions, and calendar/custom report navigation. ADB reported no connected devices. The checks establish these specific invariants, not visual optimality or Android enforcement reliability.

## Acceptance evidence to collect on Android 13+ and Samsung

These are checks to run, not recorded passes.

1. Install with the same application ID and signing key over a previous build. Check saved days, existing rules, and the theme before granting any new access.
2. Revoke each required permission separately. Resume Scaevo, confirm setup reopens, then restore access. Check the disconnected state with accessibility enabled but not yet bound.
3. Time a foreground app against a stopwatch. Switch focus in split screen, enter picture-in-picture, lock and unlock, and cross an hour boundary. Compare the hourly sum, app row, report and manually refreshed widget.
4. Create a shared limit after using two member apps. Remove and rejoin one member. The shared counter must never fall or double. Check the earliest individual or group cutoff, a permanent block, an overnight window, and focus surviving a category edit.
5. Set a delayed relaxation, replace it, cancel it, and tighten a rule. Verify the displayed activation time, persistence across reboot, and immediate tightening.
6. Pin two widget sizes. Refresh either. Check both timestamps and labels, the budgets destination and the confirmation before starting focus. Remove both and verify that periodic refresh stops.
7. Check a complete week, a missing day, a zero-use day, an unfinished month and a custom period. Drill into an app and return. The selected dates must not change.
8. Restore a local backup twice. Verify no duplicated days, no change to current focus or strict settings, and no reduction in spent time. Compare one exported day against its hourly view.
9. Inspect both themes at normal and 200% text size with TalkBack and reduced motion. Verify chart hour adjustment, switch states, dialog scrolling, navigation, and touch targets. Check the launcher separately from Compose.

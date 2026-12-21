# Usage accounting

Use one event reducer for hourly totals, per-package durations, distinct visits and unlocks. Replay lookback events through the same transitions without billing them. Track one active activity, separate screen and lock state, and drop unclosed sessions on unexpected startup. Check invariants with synthetic sequences, then compile the Android adapter. OS multi-resume focus remains an estimate until device validation.

Integration: expose a dated package-keyed snapshot in UsageRepository. Share a single lifecycle-driven dashboard producer and serialize refreshes. Use the same snapshot for completed days, writing app rows and the summary together via existing DAOs. Recover recent gaps only when events exist; never replace saved days with empty readings. Verify Kotlin compilation and absence of label-based aggregation in these paths.

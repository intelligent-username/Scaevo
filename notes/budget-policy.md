# Budget policy

Define deterministic app/category limits, schedule windows, focus presets, exclusions and strict-delay transitions separately from service and UI concerns. Verify overlapping limits, crossing midnight, unavailable data, spent-time preservation, temporary focus, pending-edit replacement, cancellation and protection changes with JVM checks. Preserve existing settings/rules on upgrades. Policy changes may not override system safety exceptions.

Persistence: one process-shared settings store with versioned JSON, serialized updates, protected pending edits and daily usage offsets. Keep active focus independent from preset edits; seed existing enabled Room rules once, without altering those rows. Use the same excluded package set for the reporting repository. Validate compilation before binding service or UI.

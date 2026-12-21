# Blocking stability — direct task

Scope: B1, B3, B4, B5 and the worker-thread portion of P3. No schema or data changes.

1. Observe the existing Room-backed blocklist Flow for the lifetime of the connected service. Preserve the latest window event while waiting for initial rules.
2. Invalidate pending decisions when the observed package or enabled rules change. Keep usage reads off the main thread and serialize scans. Recheck the observed target before HOME, with bounded retries for rejected actions. No wall-clock cooldown.
3. Remove the obsolete synchronous repository/DAO path. Validate references and compile debug Kotlin. Device checks still required: connect with an empty list, immediately reopen a blocked app, switch away while checking, disable a rule, disconnect and reconnect.

Separate work: focused usage accounting, ongoing budget deadlines and warnings (60/15/5/1 minutes), dedicated block screen, essential-app safeguards, category budgets, schedules, strict delays, focus, reporting, UI, widgets and backup. Do not interpret a successful compile as device verification.

## Runtime enforcement
Connect the tested policy to the service. Observe the window and settings together. Schedule checks for deadlines, warnings, midnight and schedule boundaries only while relevant. Use a standalone non-exported screen after a successful HOME redirect; retain system recovery and emergency access. Log daily intervention counts locally. Validate Kotlin and manifest.

Design: quiet, exact instrument for private Android use. Variance 4, motion 2, density 4. Graphite #12161C / paper #F7F9FC, raised #1C222B, muted #A5B0BF, blue #8DBAFF / #245DB7. Android sans with tabular numbers and mono time labels. [App] / [reason] / [return time] / [Home]. Use a single blue time marker, not a badge or illustration.

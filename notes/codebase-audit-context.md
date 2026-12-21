# Scaevo diagnostic audit context

## Requirements and scope
- Diagnose the whole authored codebase, quickly but with evidence.
- Cover inaccurate usage tracking, weak blocking, crashes, battery drain, UI/charts, widgets, and additional shortcomings.
- Findings go in chat. No fixes, redesign, or requirements interview yet.

## Standards
- No AGENTS.md or requested .opencode standards files were found.
- Project reference specifications: note/Spec.md and note/Visuals.md (read before delegation).
- Specifications describe Kotlin/MVVM, Hilt, Room, UsageStatsManager, WorkManager, Compose, Glance, and event-driven accessibility blocking.
- Existing theme: app/src/main/java/com/scaevo/ui/theme/Theme.kt.
- Apply general linting principles; no Kotlin-specific skill rules are provided.
- For UI audit apply unslop skill and its references/signs.md, but do not edit or propose a committed design direction.

## Reference files and architecture
- app/src/main/java/com/scaevo contains approximately 40 Kotlin source files.
- data/usage/UsageStatsHelper.kt: OS event/stat ingestion.
- data/repository, data/db: usage/history and blocking settings.
- blocking: accessibility service, foreground service, boot receiver.
- ui: dashboard, reports, details, day summaries, blocklist, permissions, settings, charts, theme, navigation.
- worker: daily aggregation and widget refresh.
- widget/UsageWidget.kt and res/xml/usage_widget_info.xml.
- App.kt schedules workers; MainActivity.kt hosts Compose.
- app/build.gradle.kts: minSdk 26, target/compile SDK 35; lint errors nonfatal, release checks disabled.
- gradle/libs.versions.toml defines dependencies. No authored tests discovered.
- README.md, note/Spec.md, note/Visuals.md, .gitignore, app/schemas are reviewable references.

## External documentation
- None fetched yet. Distinguish proven source defects from platform-dependent risks.

## Constraints
- Read-only audit: no source/config/database edits, no migrations, no git commands, no installs, no builds or test runs.
- The orchestrator created this audit context only; agents must not write files.
- Do not read signing passwords or keystore contents; existence is not evidence of exposure.
- Never claim runtime verification, measured battery impact, or that every possible bug has been found.
- No user questions. Return evidence with file paths and line numbers.
- On execution failure stop/report, never auto-fix.

## Parallel audit batch
- tracking: ingestion, repository, database correctness and history.
- blocking: services, bypass classes, crashes and battery lifecycle.
- UI: all screens, charts, view models, navigation, unslop/accessibility.
- widget/platform: widgets/workers/startup/build/resources, reliability and test gaps.
- All four are independent read-only tasks (parallel=true, depends_on=[]); orchestrator verifies and deduplicates before reporting.

## Exit criteria
- Each component reviewed with a list of files covered.
- Findings have severity, certainty, source evidence, user impact.
- Missing functionality and subjective UI observations are separated from confirmed defects.
- No implementation performed.

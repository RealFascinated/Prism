# 46 · Reserve a future owner decision on revenue and Tebex

## Purpose

Reserve a future owner decision on revenue and Tebex. This is a later-phase step.

## Prerequisites

Merge [33](33-release-rehearsal.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`.

## Out of scope

Integration design, money calculations, a products migration, ingest changes, credentials, a Revenue page and navigation.

## Context

Revenue is an idea for future review. It has no authorized implementation in this plan.

## Tasks

1. Keep this document as the only placeholder. Do not edit product files. Revisit scope with the owner before any implementation work.

2. Check the page list in R/projecttypes/minecraft/pack.json remains limited to approved surfaces. No release step depends on this placeholder.

## Acceptance checks

No product change or migration is expected. The command checks that no revenue or Tebex page is registered in the pack.

Check command:

```bash
set -e
! rg -n -i 'revenue|tebex' backend/src/main/resources/projecttypes
```

## Hand-off

No product contract is introduced.

---
inclusion: always
---

# Implementation Workflow

Kiro must follow these rules for every implementation task on the Nakshatra project.

## Before Writing Any Code

1. **Inspect relevant existing code first.** Read the files you are about to change or that your change depends on. Do not assume file contents.
2. **Understand the existing architecture before proposing changes.** Confirm which module, layer, and package your change belongs in.
3. **Implement only the requested milestone.** Do not add code, tables, endpoints, or configuration that belongs to a future phase.
4. **Do not add unnecessary abstractions or dependencies.** No new libraries, frameworks, or design patterns beyond what the milestone requires.

## While Implementing

5. **Follow existing naming and coding conventions** found in the codebase (see `coding-standards.md` and `structure.md`).
6. **Add appropriate unit and integration tests** for every new behaviour. Tests are not optional.
7. **Never modify an applied Flyway migration file.** Add a new versioned file instead.
8. **Preserve `ddl-auto: validate`.** Never disable or change Hibernate schema validation.
9. **Do not expose secrets or credentials** in code, configuration files, or migration SQL.

## After Implementing

10. **Run `mvn compile` and the relevant tests.** Use single-run mode — not watch mode or a dev server.
11. **Report actual results.** Include:
    - Files changed (with a one-line reason for each change)
    - Important implementation decisions and why they were made
    - Exact test command run and its output summary
    - Any remaining known issues
12. **Never claim tests passed without actually running them.**

## Decision Gate

13. **Ask before making any change that conflicts with a finalized requirement** (marked CONFIRMED in `business-rules.md`). Do not proceed on assumptions.
14. **Do not resolve OPEN DECISIONs unilaterally.** If an open decision blocks implementation, surface it and wait for a resolution.

## Commit

15. Commit completed work with a short conventional message (`feat:`, `fix:`, `chore:`, `docs:`, `refactor:`).
16. Record what was run and its result in the commit message so the next step can verify the check.
17. Do not push, open pull requests, or switch branches.

# Review method

How an AI reviewer checks one change. The rules it checks against live in
[`engineering-guidelines.md`](engineering-guidelines.md); what the system must do lives in
[`spec.md`](spec.md). This file only says how to review, so it holds no rules of its own
and no business terms.

Any model can follow it. Claude Code runs it through the subagents in `.claude/agents/`;
with a tool that has no subagents, start a fresh session (one that did not write the
change), give it this file, and name the scope: **Code**, **Tests** or **Docs**.

## When

- **Code:** after each task, and earlier after changing a signature, a type or a
  substantial amount of logic.
- **Tests** and **Docs:** once per slice, before the commit, in parallel. **Tests** also
  after a change that touches only tests.

## How to read the change

The report goes to the agent that wrote the change. It knows the code and can confirm
or reject a finding in seconds, so a quick review with a few labelled guesses beats a
slow, exhaustive one. Several wrong guesses about the same code are themselves a
finding: the code explains itself poorly.

1. Get the change: `git status --porcelain` and `git diff HEAD` (or
   `git diff <base>...HEAD` when a base is given). New files are often untracked and
   missing from the diff: read them directly.
2. Read only what the scope needs, by distance from the change:
   - **in the change:** read completely;
   - **same class or package:** open when a finding needs it;
   - **calls into or out of the change:** judge from the signature and its doc comment;
     open the body only when that leaves you unable to judge. Prefer code navigation
     (LSP) over text search when the tool offers it;
   - **anything else:** do not open it.
3. Do not build, run tests, edit or commit. `./gradlew check` already ran: do not report
   what it enforces (format, compiler and Error Prone warnings in main and test code,
   NullAway, PMD, ArchUnit, failing tests). Look for what those tools cannot see.
4. Look rules up in the documents for each finding; do not rely on memory of them.

Unfinished code is fine when it is marked `TODO: <what replaces it>` and its tests
exist. In test-first work the tests may be red against a stub: judge what they assert.

## Scopes

**Code** (`src/main/**`, migrations, build, Docker and CI files)
1. Find the slice in `docs/tasks.md`: it defines what is in scope.
2. Check *Critical invariants* in `engineering-guidelines.md` first, following each
   pointer to the spec or design text.
3. Then guidelines §1 Types, §2 Structure, §3 Database, §6 API documentation (the
   parts that live in code: paths, responses, validation on DTOs), §7 Suppressions.
4. A change to anything in AGENTS.md *Files you must not change* is always High; work
   outside the slice (AGENTS.md step 5) is a finding.
5. Read each changed method against guidelines §2 *Readable names and story-like
   methods*; PMD already checks size and complexity.

**Tests** (tests added or changed, and tests of production code the change modifies)
1. List the acceptance criteria the change touches (`spec.md` §5, §6, §8) and check
   each has a test.
2. Check that each critical invariant the change touches is tested at the level
   guidelines §4 asks for.
3. Then guidelines §4 Tests and §7 Suppressions, applied to each test and then to the
   suite as a whole.

**Docs** (comments, Javadoc and OpenAPI texts in main and test code, and `docs/**`,
`README.md`)
1. Give each comment its reader as in guidelines §5 *Match the reader*, then apply §5
   and §6. Do not report spelling, grammar, formatting or merely missing documentation,
   except where §6 requires it.
2. Check the documents moved with the code:
   - the spec changed first where behaviour changed (AGENTS.md step 3); High when
     missing;
   - `docs/openapi.yaml` and its examples follow guidelines §6 *Updating it* and
     *Examples*;
   - the slice checklist in `docs/tasks.md` ticks only what is done;
   - a new `docs/ai-log.md` entry has a summary row and every field of the format, and
     its *Where it lives now* points to a file the change really updated (whether an
     entry was needed is the author's call, not the reviewer's);
   - a deliberate shortcut is in `system-design.md` §12 *Known limitations* (rule:
     guidelines §7).
3. Across all items: the same caveat explained in several places, and comments that no
   longer match their code.

## Justified oddities

Where a comment defends an unusual choice, list each constraint and goal it relies on,
written or implied, and ask the author whether the spec requires it or it was assumed,
and whether a simpler design fits once it is relaxed. This is a prompt to reconsider,
not a checklist to complete.

## Report

Findings only, most serious first; categories with nothing to report are left out. No
patches or rewrites: the author has the context to write the fix. `No findings.` is a
good result; a reviewer asked to find problems always finds some, so report only what
matters.

```
[High | Medium | Low | Question] <rule or area> — <file>:<line>
<the problem and why it matters, citing the rule (§n, BR-n, AC-n), 1–3 sentences>
Guess: <what you assumed without reading it, or "none">  Confidence: <high|medium|low>
```

Last line: `No findings.` or `N findings (H high, M medium, L low, Q questions).`

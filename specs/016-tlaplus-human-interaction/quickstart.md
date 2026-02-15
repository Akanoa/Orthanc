# Quickstart: TLA+ Human Interaction Workflow and Escalation Chain Verification

**Feature**: 016-tlaplus-human-interaction
**Date**: 2026-02-15

## Implementation Order

### Phase 1: Core Specification (HumanInteraction.tla)

1. **Module header and constants** -- Define REQUESTS, HUMANS, MAX_LEVEL, TASK_TOKEN, state set, variables
2. **Variables and type invariant** -- Declare all 8 variables, write TypeOK
3. **Init predicate** -- All requests PENDING at level 0, empty audit counts, token counter at 1
4. **CreateRequest action** -- Initialize a request in PENDING state with fencing token
5. **Acknowledge action** -- PENDING -> ACKNOWLEDGED, record acknowledger
6. **Respond action** -- ACKNOWLEDGED -> RESOLVED with fencing token guard
7. **Escalation actions** -- EscalatePending and EscalateAcknowledged: advance level, re-enter PENDING
8. **Expiry actions** -- ExpirePending and ExpireAcknowledged: at MAX_LEVEL-1, transition to EXPIRED
9. **Redistribute action** -- Update task_token and rebind all non-terminal request tokens
10. **Audit tracking** -- Increment audit_count and transition_count on each transition
11. **Safety invariants** -- ValidTransitions, BoundedEscalation, NoStaleResponse, AuditCompleteness
12. **Liveness property** -- EventuallyTerminated with fairness
13. **Spec definitions** -- SafetySpec (safety with redistribution), Spec (liveness with fairness)

### Phase 2: TLC Configuration

14. **Liveness config** -- HumanInteraction.cfg with SPECIFICATION Spec (1 request, MAX_LEVEL=3, 2 humans)
15. **Safety config** -- HumanInteraction_safety.cfg with SPECIFICATION SafetySpec

### Phase 3: Verification Run

16. **Run TLC liveness** -- Verify zero violations, note state count
17. **Run TLC safety** -- Verify zero violations
18. **Tune bounds** -- Adjust MAX_LEVEL or request count if needed

### Phase 4: Mutation Test

19. **Create buggy variant** -- HumanInteractionBuggy.tla: remove escalation level bound check (allow escalation beyond MAX_LEVEL)
20. **Create buggy config** -- HumanInteractionBuggy.cfg
21. **Run TLC on buggy variant** -- Verify BoundedEscalation violation detected

### Phase 5: CI Integration

22. **Update .gitlab-ci.yml** -- Add 3 parallel jobs (liveness, safety, buggy)

### Phase 6: Validation

23. **Verify file locations** -- All files under docs/verification/tlaplus/
24. **Verify ADR traceability** -- Every action has ADR-0020 comment
25. **Run validation checklist** -- All items pass

## Validation Checklist

| # | Check | Command / Method |
|---|-------|-----------------|
| 1 | HumanInteraction.tla exists at `docs/verification/tlaplus/` | `ls docs/verification/tlaplus/HumanInteraction.tla` |
| 2 | HumanInteraction.cfg exists alongside | `ls docs/verification/tlaplus/HumanInteraction.cfg` |
| 3 | TLC passes with zero errors | `cd docs/verification/tlaplus && java -XX:+UseParallelGC -cp tla2tools.jar tlc2.TLC -deadlock -config HumanInteraction.cfg HumanInteraction` |
| 4 | ValidTransitions invariant holds | TLC reports no invariant violations |
| 5 | BoundedEscalation invariant holds | TLC reports no invariant violations |
| 6 | NoStaleResponse invariant holds | TLC reports no invariant violations |
| 7 | AuditCompleteness invariant holds | TLC reports no invariant violations |
| 8 | Liveness property passes | TLC reports "No error found" for temporal properties |
| 9 | Buggy variant fails with counterexample | TLC reports violation on HumanInteractionBuggy |
| 10 | Each transition has ADR-0020 traceability comment | Manual review of .tla file |
| 11 | CI pipeline jobs pass | GitLab pipeline green |

## Dependencies

- Java 21+ (for TLC)
- `docs/verification/tlaplus/tla2tools.jar` (already present)
- `.gitlab-ci.yml` (already exists with TaskLifecycle and CheckpointRecovery jobs)

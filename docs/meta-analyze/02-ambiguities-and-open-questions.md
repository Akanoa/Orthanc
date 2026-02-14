# Ambiguities and Open Questions

## 1. Role Permissions vs Git Capability Gating

### Evidence

- Developers and Merge Masters have `create_branch` permission:
  - `docs/ADR/0011-agent-roles.md:77`-`docs/ADR/0011-agent-roles.md:79`
  - `docs/ADR/0011-agent-roles.md:86`-`docs/ADR/0011-agent-roles.md:87`
- Git branch capability is described as organizer-grade and available to Architect agents:
  - `docs/ADR/0021-agent-git-interaction.md:531`-`docs/ADR/0021-agent-git-interaction.md:533`

### Open Question

Is `git_branch` intentionally architect-only now, or should role permission matrices be updated to include whichever roles can invoke branch creation and management capabilities?

---

## 2. Local Workspace State vs Stateless Recovery Guarantees

### Evidence

- Stateless recovery expectation:
  - `docs/ADR/0013-uruk-execution-model.md:407`-`docs/ADR/0013-uruk-execution-model.md:410`
  - `docs/ADR/0014-task-state-and-working-memory.md:31`-`docs/ADR/0014-task-state-and-working-memory.md:35`
- Git ADR states uncommitted state remains in local workspace on network failure:
  - `docs/ADR/0021-agent-git-interaction.md:745`-`docs/ADR/0021-agent-git-interaction.md:748`

### Open Question

If task reassignment occurs after such failures, how is non-checkpointed local git state treated? The current text implies both “preserved locally” and “task may be reassigned,” which can diverge.

---

## 3. `WaitReason` Coverage for Existing WAITING Cases

### Evidence

- WAITING already covers AI response, child completion, signal:
  - `docs/ADR/0014-task-state-and-working-memory.md:64`
- New enum values include only child task and human interaction (+ unspecified):
  - `docs/ADR/0020-human-workflow-interaction.md:185`-`docs/ADR/0020-human-workflow-interaction.md:187`

### Open Question

Should there be an explicit `WAIT_REASON_AI_RESPONSE` (and potentially others), or is `WAIT_REASON_UNSPECIFIED` intended for all pre-existing waiting causes?

---

## 4. Directive Idempotency “Harmless Replay” Assumption with Human Intervention

### Evidence

- ADR-0018 treats replay after reconnect as harmless:
  - `docs/ADR/0018-node-comms.md:224`
- ADR-0020 handling appends intervention guidance to working memory and prompt context:
  - `docs/ADR/0020-human-workflow-interaction.md:580`-`docs/ADR/0020-human-workflow-interaction.md:585`

### Open Question

If a `DIRECTIVE_HUMAN_INTERVENTION` is replayed after reconnect, should duplicate guidance be deduplicated at Uruk level, or is repeated insertion acceptable by design?

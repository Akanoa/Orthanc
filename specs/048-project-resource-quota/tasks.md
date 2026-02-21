# Tasks: Project Resource Quota Enforcement (ADR)

**Input**: Design documents from `/specs/048-project-resource-quota/`
**Prerequisites**: plan.md (required), spec.md (required), research.md

**Deliverable**: ADR document at `docs/ADR/0025-project-resource-cgroups.md`
**No implementation code** — all tasks produce documentation.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different sections, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3, US4)
- Include exact file paths in descriptions

---

## Phase 1: Setup

**Purpose**: Create the ADR file skeleton with all section headings

- [x] T001 Create ADR file `docs/ADR/0025-project-resource-cgroups.md` with the standard ADR structure: Title, Status (Proposed), Context, Problem Statement, Decision Drivers, Options Evaluated (sections 4.1–4.7), Decision, Architecture, Prerequisites & Deployment, Consequences, Future Work. Include the ADR metadata header (date, status, deciders, relates-to ADR-0017/feature-039).

**Checkpoint**: ADR skeleton exists with all section headings.

---

## Phase 2: Foundational (Context & Problem Framing)

**Purpose**: Write the ADR sections that frame the problem and apply to all user stories

- [x] T002 [P] Write the **Context** section in `docs/ADR/0025-project-resource-cgroups.md`. Cover: node agents shared between projects, feature 039 provides reservation-time quotas but no runtime enforcement, risk of resource starvation between sibling projects, the soft-limit-with-borrowing model requested. Reference ADR-0017 (node enrollment), ADR-0013 (Uruk execution model), and the `ResourceEnvelopeRequest` proto message.
- [x] T003 [P] Write the **Problem Statement** section in `docs/ADR/0025-project-resource-cgroups.md`. Define: enforce CPU, RAM, disk I/O, and disk storage limits per project at runtime on shared Linux nodes. State constraints: rootless operation, soft limits with idle borrowing, graceful degradation on non-Linux, alignment with existing resource envelope.
- [x] T004 [P] Write the **Decision Drivers** section in `docs/ADR/0025-project-resource-cgroups.md`. List prioritized drivers: enforcement effectiveness (kernel-level vs application-level), rootless operation, complexity/maintenance burden, platform coverage, alignment with feature 039 resource envelope model.

**Checkpoint**: Problem framing complete — reader understands why this ADR exists and what constraints apply.

---

## Phase 3: User Story 1 — CPU Isolation (Priority: P1)

**Goal**: Document CPU enforcement options, evaluate trade-offs, recommend `cpu.weight` + `cpu.max` for soft limits with borrowing.

**Independent Test**: The CPU section can be reviewed standalone — it should fully answer "how do we isolate CPU between projects?"

### Implementation for User Story 1

- [x] T005 [US1] Write **section 4.1: CPU Enforcement** in `docs/ADR/0025-project-resource-cgroups.md`. Document three options: (A) `cpu.weight` only — proportional sharing, effective under contention, allows full burst when idle; (B) `cpu.weight` + `cpu.max` — proportional sharing + hard bandwidth ceiling as safety net; (C) `cpu.max` only — hard bandwidth limit, no borrowing. For each option include: how it works (with cgroup v2 control file syntax and example values), behavior under contention vs idle, pros/cons. Include the `cpu.max.burst` parameter for Option B. Note that cgroup v2 has no `cpu.min` — explain why `cpu.weight` is sufficient for guaranteed minimums. Recommend Option B with rationale from research.md Decision 1.

**Checkpoint**: CPU enforcement section complete and self-contained.

---

## Phase 4: User Story 2 — Memory Isolation (Priority: P1)

**Goal**: Document memory enforcement options, evaluate the `memory.low` / `memory.high` / `memory.max` layered model for soft limits with OOM protection.

**Independent Test**: The memory section can be reviewed standalone — it should fully answer "how do we isolate memory between projects?"

### Implementation for User Story 2

- [x] T006 [US2] Write **section 4.2: Memory Enforcement** in `docs/ADR/0025-project-resource-cgroups.md`. Document three options: (A) `memory.max` only — hard OOM limit, no borrowing; (B) `memory.low` + `memory.max` — soft guarantee + hard limit, partial borrowing; (C) `memory.low` + `memory.high` + `memory.max` — full layered model with throttle-before-kill. For each option: explain cgroup v2 behavior (reclaim pressure, throttling, OOM killer scope), example values for a 4 GB reservation, how borrowing/reclaim works. Mention `memory.min` (hard guarantee) and explain why `memory.low` (best-effort) is preferred to avoid memory fragmentation. Recommend Option C with rationale from research.md Decision 1.

**Checkpoint**: Memory enforcement section complete and self-contained.

---

## Phase 5: User Story 3 — Disk I/O Isolation (Priority: P2)

**Goal**: Document disk I/O enforcement options using `io.weight` and `io.max`.

**Independent Test**: The I/O section can be reviewed standalone — it should fully answer "how do we isolate disk I/O between projects?"

### Implementation for User Story 3

- [x] T007 [US3] Write **section 4.3: Disk I/O Enforcement** in `docs/ADR/0025-project-resource-cgroups.md`. Document two options: (A) `io.weight` only — proportional sharing during contention, allows full burst when idle; (B) `io.weight` + `io.max` — proportional + hard bandwidth caps (rbps, wbps, riops, wiops per device). Explain cgroup v2's unified I/O accounting (buffered writes, metadata, swap, direct I/O — improvement over v1). Mention `io.latency` as a deferred advanced option. Include the per-device syntax (`$MAJ:$MIN`). Recommend Option B with rationale from research.md Decision 1. Also include `pids.max` for fork bomb protection (simple, low effort, high value).

**Checkpoint**: Disk I/O enforcement section complete and self-contained.

---

## Phase 6: User Story 4 — Disk Storage Quota (Priority: P2)

**Goal**: Document disk storage quota approaches (cgroups v2 cannot enforce disk space). Evaluate filesystem quotas vs application-level monitoring.

**Independent Test**: The storage section can be reviewed standalone — it should fully answer "how do we prevent one project from filling the disk?"

### Implementation for User Story 4

- [x] T008 [US4] Write **section 4.4: Disk Storage Enforcement** in `docs/ADR/0025-project-resource-cgroups.md`. Explain that cgroup v2 **cannot** enforce disk space — only I/O bandwidth. Document three options: (A) XFS/ext4 project quotas — kernel-level, per-directory, requires root for setup, robust enforcement; (B) Application-level monitoring — `walkdir`-based periodic scanning + `cgroup.freeze` for enforcement, reactive not preventive, rootless; (C) Layered — filesystem quotas primary + monitoring fallback. For each: rootless feasibility, setup complexity, enforcement reliability, gaps. Mention rejected alternatives: OverlayFS (requires root mount), `fanotify` (requires `CAP_SYS_ADMIN`). Recommend Option C with rationale from research.md Decision 3.

**Checkpoint**: Disk storage enforcement section complete and self-contained.

---

## Phase 7: Cross-Cutting Design Decisions

**Purpose**: Document the implementation-level decisions that span all resource dimensions: cgroup management approach, process placement, platform strategy, and the overall architecture.

- [x] T009 [P] Write **section 4.5: cgroup Management Approach** in `docs/ADR/0025-project-resource-cgroups.md`. Document four options: (A) `systemd-run --user` for everything — simple but limited controller availability for non-root, requires systemd; (B) Direct filesystem operations — zero deps, full control, manual cleanup; (C) Hybrid (systemd scope + direct fs for children) — systemd lifecycle for top-level, fs ops for per-project; (D) `cgroups-rs` crate — OCI-centric, 0.x API, `zbus` dependency. Include the one-time root prerequisite for controller delegation (`/etc/systemd/system/user@.service.d/delegate.conf`). Explain the `no internal process constraint` (cgroups with controllers enabled cannot have processes directly — only in leaf cgroups). Recommend Option C with rationale from research.md Decision 2.
- [x] T010 [P] Write **section 4.6: Process Placement** in `docs/ADR/0025-project-resource-cgroups.md`. Document three options: (A) `pre_exec` with raw `libc` syscalls — after fork, before exec, write `"0\n"` to `cgroup.procs`, uses async-signal-safe syscalls only; (B) Post-spawn PID write — no unsafe, larger race window; (C) `clone3()` + `CLONE_INTO_CGROUP` (kernel 5.7+) — zero-race atomic placement, immature Rust ecosystem. Include code sketch for Option A showing `libc::open`/`libc::write`/`libc::close` in `pre_exec`. Explain the fork-then-move race condition and why it's acceptable for long-running AI agent processes. Recommend Option A with rationale from research.md Decision 6.
- [x] T011 [P] Write **section 4.7: Platform Strategy** in `docs/ADR/0025-project-resource-cgroups.md`. Document three options: (A) Linux-only, others degrade with `NoopEnforcer`; (B) Linux + Windows Job Objects; (C) Full cross-platform. For macOS: cover `setrlimit` limitations (per-process only, `RLIMIT_RSS` often ignored). For Windows: cover Job Objects (CPU rate control, memory limits, active process limit) and their limitations (no soft limits, no I/O proportional sharing). Include the `ResourceEnforcer` trait definition. Recommend Option A with rationale from research.md Decision 5.
- [x] T012 [P] Write **section 4.8: Rust Implementation Strategy** in `docs/ADR/0025-project-resource-cgroups.md`. Compare direct `std::fs` operations vs `cgroups-rs` crate. Document the `CgroupManager` module API: `new()`, `create_project()`, `add_process()`, `remove_project()`, `read_stats()`. Explain why direct fs ops are preferred (zero deps, transparent, testable via mock fs). Include a code sketch showing project cgroup creation with controller enablement and limit configuration. Recommend direct fs operations with rationale from research.md Decision 4.

**Checkpoint**: All option evaluation sections complete.

---

## Phase 8: Recommended Design & Architecture

**Purpose**: Synthesize all decisions into a coherent recommended design with architecture diagrams and integration points.

- [x] T013 Write **section 5: Decision (Recommended Design)** in `docs/ADR/0025-project-resource-cgroups.md`. Create a summary table mapping each resource dimension to the chosen option and cgroup v2 control files. Reference the rationale from each section 4.x evaluation. The table should have columns: Resource, Guaranteed Minimum, Burst Mechanism, Hard Ceiling, cgroup v2 Files.
- [x] T014 Write **section 6: Architecture** in `docs/ADR/0025-project-resource-cgroups.md`. Include: (1) `ResourceEnforcer` trait definition with all method signatures and docs; (2) `CgroupEnforcer` implementation sketch showing project lifecycle (create → configure → add process → read stats → cleanup); (3) `NoopEnforcer` for non-Linux; (4) ASCII diagram of the cgroup hierarchy per node (agent scope → project-{uuid} leaf cgroups); (5) Integration points in the node agent lifecycle: enrollment (pre-create cgroup), task spawn (pre_exec placement), heartbeat (report cgroup metrics), shutdown/drain (cleanup); (6) Observability design: how resource limit violations (OOM kills, CPU throttling, I/O throttling) are detected and logged with the project identifier (FR-009 in the spec). Reference existing code: `credential.rs`, `heartbeat.rs`, `shutdown.rs`, `uruk_task.proto`.
- [x] T015 Write **section 7: Prerequisites & Deployment** in `docs/ADR/0025-project-resource-cgroups.md`. Document: kernel version requirements (5.2+ for cgroup v2, 5.7+ for clone3 future), systemd version (244+), controller delegation setup (the `/etc/systemd/system/user@.service.d/delegate.conf` drop-in), XFS/ext4 project quota setup for disk storage, enrollment-time prerequisite verification (what the agent checks at startup and how it reports missing prerequisites).

**Checkpoint**: Recommended design fully documented with architecture and deployment requirements.

---

## Phase 9: Consequences & Finalization

**Purpose**: Document trade-offs, risks, and future work. Final review.

- [x] T016 [P] Write **section 8: Consequences** in `docs/ADR/0025-project-resource-cgroups.md`. Document positive consequences (resource isolation, predictable performance, OOM containment within cgroup, borrowing maximizes node utilization), negative consequences (Linux-only enforcement, root required for initial setup, additional node prerequisites, complexity of disk storage quotas), and risks (cgroup delegation misconfiguration, disk quota setup complexity, `memory.low` is best-effort not guaranteed, `cpu.weight` only effective under contention).
- [x] T017 [P] Write **section 9: Future Work** in `docs/ADR/0025-project-resource-cgroups.md`. Document: `clone3()` + `CLONE_INTO_CGROUP` migration for zero-race process placement, Windows Job Objects if Windows nodes become production targets, enrollment-time project budget enforcement (separate RFC for control-plane-side limits), dynamic limit adjustment without re-enrollment, `io.latency` for advanced I/O QoS, `fanotify` for real-time disk usage interception (if privileged helper added).
- [x] T018 Review the complete ADR `docs/ADR/0025-project-resource-cgroups.md` for internal consistency: verify all section cross-references are correct, all options evaluated have clear verdicts, the decision summary table matches individual section recommendations, cgroup v2 file names and syntax are accurate, and the architecture section references valid existing code paths. Update ADR status from "Proposed" to "Proposed" (ready for team review).

**Checkpoint**: ADR complete, internally consistent, ready for review.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — create the file skeleton
- **Foundational (Phase 2)**: Depends on Phase 1 — writes context/problem framing
- **User Stories (Phases 3–6)**: Depend on Phase 2 for context, but are **independent of each other** — CPU, memory, I/O, and disk storage sections can be written in any order
- **Cross-Cutting (Phase 7)**: Depends on Phase 2. Can run **in parallel** with Phases 3–6 (different sections)
- **Recommended Design (Phase 8)**: Depends on Phases 3–7 (synthesizes all evaluations)
- **Finalization (Phase 9)**: Depends on Phase 8

### User Story Dependencies

- **US1 (CPU)**: Independent — no dependency on other stories
- **US2 (Memory)**: Independent — no dependency on other stories
- **US3 (Disk I/O)**: Independent — no dependency on other stories
- **US4 (Disk Storage)**: Independent — no dependency on other stories

### Parallel Opportunities

**Maximum parallelism after Phase 2**:
- T005 (US1: CPU), T006 (US2: Memory), T007 (US3: I/O), T008 (US4: Storage) — all independent sections
- T009, T010, T011, T012 (Cross-cutting) — all independent sections
- Total: 8 tasks can run in parallel after Phase 2

---

## Implementation Strategy

### MVP First (Phase 1 → 2 → 3 → 4 → 8 → 9)

1. Complete Phase 1: ADR skeleton
2. Complete Phase 2: Context and problem framing
3. Complete Phase 3: CPU enforcement (P1, most visible resource dimension)
4. Complete Phase 4: Memory enforcement (P1, most dangerous failure mode)
5. Skip to Phase 8: Write decision summary with CPU + memory recommendations
6. Complete Phase 9: Consequences and review
7. **STOP and VALIDATE**: ADR covers the two most critical dimensions

### Full Delivery

1. Phases 1–2: Skeleton + context
2. Phases 3–7: All option evaluations (high parallelism — 8 independent sections)
3. Phase 8: Synthesize decision + architecture
4. Phase 9: Consequences + final review

---

## Notes

- All tasks write to a single file: `docs/ADR/0025-project-resource-cgroups.md`
- [P] tasks target different sections of the ADR — no conflicts
- Research findings from `specs/048-project-resource-quota/research.md` provide the recommended decisions — tasks translate them into ADR format with full option evaluation
- No code compilation or test execution needed — this is a documentation deliverable
- Commit after each phase for incremental progress

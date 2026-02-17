# Tasks: CA Credentials via Environment Variables

**Input**: Design documents from `/specs/029-ca-env-vars/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md

**Tests**: Constitution mandates unit tests for all business logic. Existing `CertificateServiceSpec` must be extended.

**Organization**: Tasks are grouped by user story to enable independent implementation and testing.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2)
- Include exact file paths in descriptions

---

## Phase 1: Setup

**Purpose**: No new project initialization needed. The control plane already exists.

_(No tasks -- existing project structure is sufficient)_

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Configuration and model changes that both user stories depend on

- [ ] T001 [P] Add `ORTHANC_CA_KEY` and `ORTHANC_CA_CERT` env var bindings to `control-plane/src/main/resources/application.conf` (new `ca.key-pem` and `ca.cert-pem` HOCON keys with `${?ORTHANC_CA_KEY}` / `${?ORTHANC_CA_CERT}` overrides)
- [ ] T002 [P] Extend `CaConfig` with optional `keyPem: Option[String]` and `certPem: Option[String]` fields in `control-plane/src/main/scala/com/orthanc/controlplane/config/AppConfig.scala`, and update `AppConfig.load` to read the new HOCON keys (using `hasPath` check for optional values)
- [ ] T003 Compile to verify configuration model changes: `sbt compile`

**Checkpoint**: Config model ready -- service layer can now consume inline PEM content

---

## Phase 3: User Story 1 -- Configure CA via environment variables (Priority: P1)

**Goal**: The control plane starts and issues certificates correctly when CA credentials are provided as inline PEM content in env vars, with precedence over file paths.

**Independent Test**: Set `ORTHANC_CA_KEY` and `ORTHANC_CA_CERT` with valid PEM content, start the control plane without any CA files, and verify node enrollment with certificate issuance works.

### Implementation for User Story 1

- [ ] T004 [US1] Add a private helper method `normalizeNewlines(pem: String): String` in `control-plane/src/main/scala/com/orthanc/controlplane/service/CertificateService.scala` that replaces literal `\n` escape sequences with actual newline characters and trims whitespace
- [ ] T005 [US1] Refactor `loadCaKeyPair` in `control-plane/src/main/scala/com/orthanc/controlplane/service/CertificateService.scala` to branch on `caConfig.keyPem`/`caConfig.certPem`: if both are `Some`, parse from `StringReader`; if neither is set, fall back to `FileReader` with existing paths; log which source was used
- [ ] T006 [US1] Add unit test in `control-plane/src/test/scala/com/orthanc/controlplane/service/CertificateServiceSpec.scala` that loads CA from inline PEM strings (generate CA to temp files, read content, pass as `CaConfig(keyPem = Some(...), certPem = Some(...))`, verify certificate issuance works)
- [ ] T007 [US1] Add unit test for `\n` escape handling: pass PEM content with literal `\n` sequences instead of real newlines, verify CA loads and certificates are issued correctly
- [ ] T008 [US1] Run full unit test suite to verify no regressions: `sbt "testOnly com.orthanc.controlplane.*"`

**Checkpoint**: Inline PEM loading works. Operators can deploy with env-var-only CA configuration.

---

## Phase 4: User Story 2 -- Clear error messages for invalid CA configuration (Priority: P2)

**Goal**: Malformed PEM, partial configuration (only one of key/cert set), and key/cert mismatch produce clear, actionable error messages at startup.

**Independent Test**: Set `ORTHANC_CA_KEY` to garbage, start the control plane, verify the error message names the specific problem.

### Implementation for User Story 2

- [ ] T009 [US2] Add validation at the top of `loadCaKeyPair` in `control-plane/src/main/scala/com/orthanc/controlplane/service/CertificateService.scala`: if exactly one of `keyPem`/`certPem` is `Some`, throw `IllegalArgumentException` with message "Both ORTHANC_CA_KEY and ORTHANC_CA_CERT must be set together, or neither"
- [ ] T010 [US2] Wrap PEM parsing errors with descriptive messages in `loadCaKeyPair`: catch parsing exceptions and re-throw with "Failed to parse ORTHANC_CA_KEY: ..." or "Failed to parse ORTHANC_CA_CERT: ..." indicating which variable is malformed
- [ ] T011 [US2] Add unit test for partial config error: `CaConfig(keyPem = Some(validPem), certPem = None)` should throw with message containing "both" and "together"
- [ ] T012 [US2] Add unit test for malformed PEM error: `CaConfig(keyPem = Some("not-valid-pem"), certPem = Some(validCertPem))` should throw with message containing "ORTHANC_CA_KEY"
- [ ] T013 [US2] Run full unit test suite: `sbt "testOnly com.orthanc.controlplane.*"`

**Checkpoint**: All error scenarios produce clear, actionable messages.

---

## Phase 5: Polish & Cross-Cutting Concerns

- [ ] T014 Run full test suite (`sbt test`) to verify no regressions across all tests
- [ ] T015 Commit, push, and verify CI pipeline passes

---

## Dependencies & Execution Order

### Phase Dependencies

- **Foundational (Phase 2)**: No dependencies -- can start immediately
- **User Story 1 (Phase 3)**: Depends on Phase 2 (config model changes)
- **User Story 2 (Phase 4)**: Depends on Phase 3 (validation builds on the loading logic from US1)
- **Polish (Phase 5)**: Depends on all user stories complete

### User Story Dependencies

- **User Story 1 (P1)**: Depends on Phase 2 only -- core feature
- **User Story 2 (P2)**: Depends on US1 (T005) since validation wraps the loading logic introduced in US1

### Parallel Opportunities

- T001 and T002 can run in parallel (different files: `application.conf` vs `AppConfig.scala`)
- T006 and T007 test different aspects but both depend on T005

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 2: Foundational (T001-T003)
2. Complete Phase 3: User Story 1 (T004-T008)
3. **STOP and VALIDATE**: Set env vars, start control plane, verify CA loads from inline PEM
4. Deploy if ready

### Incremental Delivery

1. Foundational -> Config model ready
2. User Story 1 -> Inline PEM loading works -> Deploy (MVP!)
3. User Story 2 -> Error messages improved -> Deploy
4. Polish -> Full test suite + CI green

---

## Notes

- Total: 15 tasks across 5 phases
- No database migrations needed
- No API contract changes
- Backward compatibility with file paths is preserved automatically (fallback in `loadCaKeyPair`)
- The `CertificateServiceSpec` test helper `withCertService` generates temp CA files -- reuse this pattern to extract PEM strings for inline tests

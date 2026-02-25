# Tasks: OpenAI-Compatible Provider Type

## Phase 1 — Backend Adapter

- [X] T001: Add `OpenAiCompatibleAdapter` to `AiChatService.scala` — delegates to OpenAiAdapter for body/headers/parsing but uses `{endpointUrl}/v1/chat/completions` for URL
- [X] T002: Register `"openai_compatible" -> OpenAiCompatibleAdapter` in the adapters map

## Phase 2 — Tests

- [X] T003: Add unit tests for `OpenAiCompatibleAdapter` in `AiChatServiceSpec.scala` (URL construction with custom endpoint, body/headers/parsing delegation)

## Phase 3 — Frontend

- [X] T004: Add `openai_compatible` to `AI_PROVIDER_CONFIG` in `nodes.js` with `showUrl: true`, `keyRequired: true`
- [X] T005: Add `<option value="openai_compatible">OpenAI Compatible</option>` to credential type select in `nodes.js` [P]
- [X] T006: Add `openai_compatible` to `AI_PROVIDER_CONFIG` in `startup-wizard.js` [P]
- [X] T007: Add `<option value="openai_compatible">OpenAI Compatible</option>` to credential type select in `startup-wizard.js` [P]
- [X] T008: Add badge styling for `openai_compatible` provider type in credential/provider list rendering (N/A — existing fallback to "https" badge is appropriate)

## Phase 4 — Validation

- [X] T009: Run full test suite (`sbt test`) and verify all tests pass — 491/491 passed

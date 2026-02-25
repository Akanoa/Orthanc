# Implementation Plan: OpenAI-Compatible Provider Type

**Feature Branch**: `063-openai-compatible-provider`
**Created**: 2026-02-25

## Tech Stack

- Scala 3.5+ / JVM 21 (control plane backend)
- Vanilla JavaScript ES2020+ (frontend)
- No new dependencies required
- No database migration required

## Architecture

This feature adds a sixth provider type (`openai_compatible`) to the existing adapter pattern in `AiChatService`. The new adapter reuses the OpenAI adapter's request/response logic but allows a user-supplied base URL instead of hardcoding `https://api.openai.com`.

### Backend Changes

**File**: `control-plane/src/main/scala/com/orthanc/controlplane/service/AiChatService.scala`
- Add `OpenAiCompatibleAdapter` object that delegates to `OpenAiAdapter` for body/headers/parsing but uses custom URL construction
- Register `"openai_compatible" -> OpenAiCompatibleAdapter` in the adapters map

**File**: `control-plane/src/main/scala/com/orthanc/controlplane/service/ChatService.scala`
- Update the API key validation to allow `openai_compatible` credentials without API key check (some services may not require it), OR require API key (matching OpenAI behavior). Decision: require API key, consistent with OpenAI.

### Frontend Changes

**File**: `control-plane/src/main/resources/static/js/views/nodes.js`
- Add `openai_compatible` entry to `AI_PROVIDER_CONFIG` with `showUrl: true`, `keyRequired: true`
- Add `<option>` for "OpenAI Compatible" in the credential type select dropdown

**File**: `control-plane/src/main/resources/static/js/views/startup-wizard.js`
- Add `openai_compatible` entry to `AI_PROVIDER_CONFIG` (duplicated config object in wizard)
- Add `<option>` for "OpenAI Compatible" in wizard credential type select

### Test Changes

**File**: `control-plane/src/test/scala/com/orthanc/controlplane/service/AiChatServiceSpec.scala`
- Add tests for `OpenAiCompatibleAdapter`: URL construction, body building, header building, token parsing, done detection

## File Structure

```
control-plane/src/main/scala/com/orthanc/controlplane/service/AiChatService.scala  (modify)
control-plane/src/main/resources/static/js/views/nodes.js                           (modify)
control-plane/src/main/resources/static/js/views/startup-wizard.js                  (modify)
control-plane/src/test/scala/com/orthanc/controlplane/service/AiChatServiceSpec.scala (modify)
```

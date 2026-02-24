# Research: Wizard Node Enrollment Step

**Date**: 2026-02-24
**Feature**: 061-wizard-node-enrollment

## No Unknowns Detected

All technical context was resolved during spec and plan creation. No NEEDS CLARIFICATION items existed.

## Decisions

### 1. No New Backend Endpoints

- **Decision**: Reuse existing `POST /api/v1/projects/{projectId}/enrollment-tokens` and `GET /api/v1/projects/{projectId}/nodes` APIs.
- **Rationale**: Both endpoints already exist, are authenticated, and return all data needed by the wizard (token secret, node hostname/status/heartbeat).
- **Alternatives considered**: A dedicated "wizard readiness" endpoint combining all checks — rejected as unnecessary complexity; the frontend already assembles readiness from parallel API calls.

### 2. Polling Interval: 5 Seconds

- **Decision**: Poll `GET .../nodes` every 5 seconds after token generation.
- **Rationale**: Balance between responsiveness (user sees node within ~10s of enrollment) and server load (one lightweight GET per 5s is negligible).
- **Alternatives considered**: WebSocket/SSE push — rejected as overengineered for a one-time wizard step. 1s polling — rejected as unnecessarily aggressive. 10s polling — too slow for the UX.

### 3. Enrollment Command Format

- **Decision**: Reuse the exact format from `nodes.js`: `orthanc-agent enroll --control-plane-url http://<hostname>:9090 --token <secret> --credential-dir ~/.orthanc/credentials`
- **Rationale**: Consistency with existing enrollment token display in the nodes management view. Users who have seen the nodes view will recognize the format.
- **Alternatives considered**: None — the format is established and correct.

### 4. Control-Plane URL Derivation

- **Decision**: Use `window.location.hostname` with hardcoded gRPC port 9090.
- **Rationale**: Matches existing implementation in `nodes.js` line 607. The gRPC port is fixed in the deployment configuration.
- **Alternatives considered**: Making the port configurable — deferred as a separate concern (would affect `nodes.js` too).

### 5. Token Default Parameters

- **Decision**: Generate tokens with no resource quota constraints (null CPU, RAM, disk values).
- **Rationale**: The wizard is for quick onboarding. Resource quotas can be managed later in the Settings/Nodes view. Adding quota fields to the wizard would add complexity without proportional value for the onboarding flow.
- **Alternatives considered**: Exposing resource quota fields in the wizard — rejected per spec assumption (keep wizard flow simple).

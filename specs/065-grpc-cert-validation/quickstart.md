# Quickstart: gRPC mTLS Certificate Identity Validation

## Test Scenario 1: Legitimate Node (Happy Path)

1. Enroll a node in Project A (get certificate with CN=node-{nodeIdA}, OU=project-{projectIdA})
2. Start the node agent — it opens a ChatChannel and sends NodeReady with nodeId=nodeIdA, projectId=projectIdA
3. Send a chat message from the UI for Project A
4. **Expected**: Chat task is assigned to the node, AI response streams back normally

## Test Scenario 2: Identity Mismatch on Chat Channel (Security Fix Validation)

1. Enroll a node in Project A
2. Modify the node agent to send NodeReady with projectId=projectB (different from cert's OU)
3. **Expected**: Control plane rejects the NodeReady, logs a WARN-level security event, closes the stream with PERMISSION_DENIED
4. **Expected**: No ChatTaskAssignment is sent to the node (no API key exposure)

## Test Scenario 3: Identity Mismatch on Heartbeat

1. Enroll a node in Project A
2. Modify the node agent to send heartbeats with nodeId=nodeIdB (different from cert's CN)
3. **Expected**: Control plane rejects the heartbeat with PERMISSION_DENIED
4. **Expected**: The legitimate nodeB's registration state is unaffected

## Test Scenario 4: Missing Certificate (Defense-in-Depth)

1. Attempt to call a gRPC service without a client certificate
2. **Expected**: mTLS handshake fails before reaching the application layer (existing behavior)
3. If somehow a request arrives without cert info, the identity extraction returns None and the service rejects with an appropriate error

## Verification Commands

```bash
# Run all Scala tests (includes new PeerCertificateExtractor tests)
sbt test

# Run only the new/modified test files
sbt "testOnly *PeerCertificateExtractorSpec"
sbt "testOnly *ChatExecutionServiceSpec"
sbt "testOnly *HeartbeatServiceSpec"
```

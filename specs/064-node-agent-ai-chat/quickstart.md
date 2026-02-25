# Quickstart: Node-Agent AI Chat Execution

## Integration Scenario

### End-to-End Chat Flow (Node-Agent Path)

1. **Node daemon starts** → opens mTLS channel to CP on port 4040
2. **Node opens ChatChannel** → sends `NodeReady { node_id, project_id }`
3. **CP registers node** as available for chat tasks for this project
4. **User sends message** → POST /api/v1/projects/{pid}/chat/{roleId}/messages
5. **ChatService** persists user message, selects a node with open ChatChannel
6. **CP pushes ChatTaskAssignment** through the node's bidirectional stream (includes credentials, history, system prompt)
7. **Node receives assignment** → builds HTTP request for AI provider → starts streaming
8. **Node sends ChatToken** events back through the stream for each AI token
9. **CP receives tokens** → publishes to ChatStreamManager → SSE "token" events to browser
10. **Node sends ChatComplete** with full response
11. **CP persists agent message** → publishes SSE "message" event → releases concurrency guard
12. **Browser finalizes** streaming bubble into rendered markdown

### Error Flow

1. **Node disconnects** mid-stream → CP detects stream close
2. **CP publishes** `chat_error` SSE event → persists system error message
3. **CP releases** concurrency guard → user can re-send
4. **Node reconnects** ChatChannel with backoff → sends new `NodeReady`
5. **User re-sends** message → CP picks available node (possibly different)

## Key Integration Points

| Component | Current | After Feature |
|-----------|---------|---------------|
| ChatService.sendMessage() | `Future { aiChatService.streamResponse(...) }` | `chatNodeManager.assignTask(nodeId, task)` |
| AiChatService | Called by CP directly | Called by node agent (Rust) |
| ChatStreamManager | Unchanged | Unchanged (receives events from new source) |
| SSE route | Unchanged | Unchanged |
| Frontend (chat.js) | Unchanged | Unchanged |
| gRPC port 4040 | ObservabilityService + NodeEnrollmentService | + ChatExecutionService |

## Verification Checklist

- [ ] Node agent connects ChatChannel and sends NodeReady
- [ ] CP registers node as available for chat
- [ ] Sending a message routes through node agent (check node logs for AI provider call)
- [ ] Tokens appear in browser with streaming animation
- [ ] Final message renders as markdown
- [ ] Message persisted in conversation history (reload confirms)
- [ ] Node disconnect triggers chat_error in browser
- [ ] All 6 provider types work through node agent
- [ ] No credentials in node agent logs or on disk

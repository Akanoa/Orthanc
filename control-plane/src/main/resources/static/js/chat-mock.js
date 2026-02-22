// Mock data layer for chat — simulates backend API + SSE stream
// Will be replaced by real API calls when backend is implemented.

// --- In-memory store ---

const conversations = new Map();

function getOrCreateConversation(projectId, agentRole) {
  const id = `${projectId}:${agentRole}`;
  if (!conversations.has(id)) {
    conversations.set(id, {
      id,
      projectId,
      agentRole,
      messages: buildInitialMessages(id, agentRole),
      createdAt: new Date().toISOString(),
    });
  }
  return conversations.get(id);
}

function buildInitialMessages(conversationId, agentRole) {
  const roleName = capitalize(agentRole);
  const now = Date.now();
  return [
    {
      id: crypto.randomUUID(),
      conversationId,
      senderType: "system",
      senderName: "System",
      content: `Connection established with ${roleName}`,
      timestamp: new Date(now - 120000).toISOString(),
      status: "delivered",
    },
    {
      id: crypto.randomUUID(),
      conversationId,
      senderType: "user",
      senderName: "You",
      content: "Can you give me a quick overview of the project architecture?",
      timestamp: new Date(now - 90000).toISOString(),
      status: "delivered",
    },
    {
      id: crypto.randomUUID(),
      conversationId,
      senderType: "agent",
      senderName: roleName,
      content: `Sure! Here's a high-level overview of the **project architecture**:

1. **Control Plane** — Scala 3 / Pekko HTTP backend
2. **Node Agents** — Rust-based workers that execute tasks
3. **Frontend** — Vanilla JS single-page application

The communication between nodes and the control plane uses **gRPC** with mTLS for security.

\`\`\`javascript
// Example: fetching project data
const project = await api.getProject(projectId);
console.log(project.name);
\`\`\`

Let me know if you want me to dive deeper into any of these components.`,
      timestamp: new Date(now - 60000).toISOString(),
      status: "delivered",
    },
    {
      id: crypto.randomUUID(),
      conversationId,
      senderType: "user",
      senderName: "You",
      content: "What about the security model?",
      timestamp: new Date(now - 30000).toISOString(),
      status: "delivered",
    },
    {
      id: crypto.randomUUID(),
      conversationId,
      senderType: "agent",
      senderName: roleName,
      content: `Great question! The security model has several layers:

- **Authentication**: Passkey-only (WebAuthn) — no passwords
- **Authorization**: Role-based per tenant (owner, admin, member, viewer)
- **Transport**: All inter-node communication uses **mTLS**
- **Secrets**: API keys encrypted with AES-256-GCM at rest

> Security is a first-class concern — every feature goes through a security review.

See the [Constitution](https://docs.orthanc.dev/constitution) for the full security principles.`,
      timestamp: new Date(now - 15000).toISOString(),
      status: "delivered",
    },
  ];
}

// --- Pre-written agent responses ---

const AGENT_RESPONSES = [
  {
    content: `I've analyzed the codebase and here are my findings:

### Code Quality Summary

| Metric | Score |
|--------|-------|
| Maintainability | **A** |
| Test Coverage | **87%** |
| Complexity | **Low** |

The code follows clean architecture principles well. Here's an example of a well-structured service:

\`\`\`scala
class ProjectService(repo: ProjectRepository) {
  def create(tenantId: UUID, name: String): Future[Project] = {
    repo.insert(Project(UUID.randomUUID(), tenantId, name))
  }
}
\`\`\`

**Recommendations:**
1. Add more integration tests for the enrollment flow
2. Consider extracting the encryption logic into a shared module
3. Document the gRPC error codes in the API contract`,
  },
  {
    content: `Here's what I found regarding the deployment pipeline:

The CI/CD process uses **GitLab CI** with these stages:

1. \`build\` — Compiles Scala (sbt) and Rust (cargo)
2. \`test\` — Runs unit + integration tests
3. \`e2e\` — Playwright browser tests in Docker
4. \`deploy\` — Pushes to Clever Cloud

\`\`\`yaml
# .gitlab-ci.yml excerpt
stages:
  - build
  - test
  - e2e
  - deploy
\`\`\`

The E2E Docker image includes:
- JDK 21 + sbt
- Node.js + Playwright
- Rust toolchain
- \`protobuf-compiler\`

Everything runs in a single \`eclipse-temurin:21-jdk-noble\` based image.`,
  },
  {
    content: `Looking at the data model, here are the key entities:

- **Tenant**: Top-level organization unit
- **Project**: A workspace within a tenant
- **Agent Role**: Defines an AI agent's capabilities (e.g., \`analyst\`, \`architect\`)
- **AI Provider**: Connection to an LLM service (Anthropic, OpenAI, Gemini, Ollama)
- **AI Credential**: Encrypted API key for a provider

The relationships are straightforward:

\`\`\`
Tenant 1──* Project 1──* AgentRole
                     1──* AiProvider *──1 AiCredential
\`\`\`

Each project can have multiple agent roles, and each role can be linked to AI providers via credentials.`,
  },
  {
    content: `I reviewed the error handling patterns and here's a summary:

**Backend (Scala)**:
- All endpoints return structured JSON errors with \`message\` field
- 401 → session expired, 403 → insufficient permissions
- Validation errors return 400 with descriptive messages

**Frontend (JavaScript)**:
- The \`request()\` helper in \`api.js\` auto-redirects on 401
- Errors are caught and displayed inline (no alert dialogs)
- Loading states use a simple \`.loading\` CSS class

\`\`\`javascript
try {
  const data = await api.listProjects(tenantId);
  renderProjectList(data);
} catch (err) {
  showError(err.message);
}
\`\`\`

This is a solid pattern. I'd suggest adding **retry logic** for transient network errors (503, timeout).`,
  },
];

let responseIndex = 0;

function getNextResponse(agentRole) {
  const response = AGENT_RESPONSES[responseIndex % AGENT_RESPONSES.length];
  responseIndex++;
  return response.content;
}

// --- Public API (mirrors future backend contract) ---

/**
 * Get conversation messages.
 * @param {string} projectId
 * @param {string} agentRole
 * @returns {Promise<{messages: object[], hasMore: boolean}>}
 */
export function getMessages(projectId, agentRole) {
  const conv = getOrCreateConversation(projectId, agentRole);
  return Promise.resolve({ messages: [...conv.messages], hasMore: false });
}

/**
 * Send a user message and schedule a mock agent response.
 * @param {string} projectId
 * @param {string} agentRole
 * @param {string} content
 * @returns {Promise<object>} The created user message
 */
export function sendMessage(projectId, agentRole, content) {
  const conv = getOrCreateConversation(projectId, agentRole);
  const msg = {
    id: crypto.randomUUID(),
    conversationId: conv.id,
    senderType: "user",
    senderName: "You",
    content: content.trim(),
    timestamp: new Date().toISOString(),
    status: "sent",
  };
  conv.messages.push(msg);
  // Schedule mock agent response after 1-3s
  scheduleAgentResponse(conv, agentRole);
  return Promise.resolve(msg);
}

function scheduleAgentResponse(conv, agentRole) {
  const delay = 1000 + Math.random() * 2000;
  setTimeout(() => {
    const roleName = capitalize(agentRole);
    const agentMsg = {
      id: crypto.randomUUID(),
      conversationId: conv.id,
      senderType: "agent",
      senderName: roleName,
      content: getNextResponse(agentRole),
      timestamp: new Date().toISOString(),
      status: "delivered",
    };
    conv.messages.push(agentMsg);
    // Notify any active stream listeners
    const listeners = streamListeners.get(conv.id);
    if (listeners) {
      for (const cb of listeners) {
        cb(agentMsg);
      }
    }
  }, delay);
}

// --- SSE stream simulation ---

const streamListeners = new Map();

/**
 * Connect a simulated SSE stream for real-time agent messages.
 * @param {string} projectId
 * @param {string} agentRole
 * @param {object} callbacks - { onMessage, onError, onOpen }
 * @returns {{ close: () => void }}
 */
export function connectStream(projectId, agentRole, { onMessage, onError, onOpen }) {
  const conv = getOrCreateConversation(projectId, agentRole);
  let closed = false;

  // Register message listener
  const listener = (msg) => {
    if (!closed && onMessage) onMessage(msg);
  };
  if (!streamListeners.has(conv.id)) {
    streamListeners.set(conv.id, new Set());
  }
  streamListeners.get(conv.id).add(listener);

  // Simulate connection open after a short delay
  setTimeout(() => {
    if (!closed && onOpen) onOpen();
  }, 100);

  // Simulate disconnect/reconnect cycle after 30s
  let disconnectTimer = setTimeout(() => {
    if (closed) return;
    if (onError) onError(new Error("Connection lost (simulated)"));
    // Reconnect after 3s
    setTimeout(() => {
      if (closed) return;
      if (onOpen) onOpen();
    }, 3000);
  }, 30000);

  return {
    close() {
      closed = true;
      clearTimeout(disconnectTimer);
      const listeners = streamListeners.get(conv.id);
      if (listeners) {
        listeners.delete(listener);
        if (listeners.size === 0) streamListeners.delete(conv.id);
      }
    },
  };
}

// --- Helpers ---

function capitalize(s) {
  return s.charAt(0).toUpperCase() + s.slice(1);
}

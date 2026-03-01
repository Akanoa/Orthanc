// Chat view — IRC-style messaging between user and agent
// This IS the project page. Default agent: Analyst.

import { getMessages, sendMessage, listAgents, createAgent, listAgentRoles, listAiCredentials, listAiProviders, listEnrolledNodes } from "/js/api.js";
import { renderMarkdown } from "/js/markdown.js";
import { navigate } from "/js/router.js";
import { renderStartupWizard, isProjectStarted } from "/js/views/startup-wizard.js";

let activeStream = null;
let currentAgent = null;
let currentAgentName = null;
let agentsData = [];
let cleanupHashListener = null;
let streamingBubble = null;
let isStreaming = false;
let isProcessing = false;
let hasMore = false;
let isLoadingMore = false;
let oldestMessageId = null;

export function renderChat(app, params) {
  cleanup();

  const tenantId = params.tenantId;
  const projectId = params.projectId;

  // --- Startup wizard check ---
  if (!isProjectStarted(projectId)) {
    app.innerHTML = `<div class="loading">Checking project readiness...</div>`;
    Promise.all([
      listAiCredentials(projectId),
      listAiProviders(projectId),
      listAgentRoles(projectId),
      listEnrolledNodes(projectId),
    ]).then(([credentials, providers, roles, nodes]) => {
      renderStartupWizard(app, params, { credentials, providers, roles, nodes }, () => {
        renderChat(app, params);
      });
    }).catch(() => {
      // If readiness check fails, show wizard with empty state
      renderStartupWizard(app, params, { credentials: [], providers: [], roles: [], nodes: [] }, () => {
        renderChat(app, params);
      });
    });
    return;
  }

  currentAgent = null;

  app.innerHTML = `
    <div class="toolbar">
      <button id="chatBackBtn">&larr; Back to projects</button>
      <button id="chatSettingsBtn">Settings</button>
    </div>
    <div class="chat-container">
      <div class="chat-header">
        <div class="chat-header-left">
          <div class="chat-avatar" id="chatAvatar">AG</div>
          <div class="chat-header-info">
            <select class="chat-agent-select" id="agentSelect">
              <option value="" disabled selected>Agent</option>
            </select>
          </div>
        </div>
        <div class="connection-status" id="connectionStatus">
          <span class="status-dot connecting" id="statusDot"></span>
          <span id="statusLabel">Connecting...</span>
        </div>
      </div>
      <div class="chat-messages" id="chatMessages">
        <div class="loading">Loading messages...</div>
      </div>
      <div class="chat-input-area">
        <textarea class="chat-input" id="chatInput" placeholder="Type a message..." rows="1"></textarea>
        <button class="send-btn" id="sendBtn" disabled aria-label="Send message">
          <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <line x1="22" y1="2" x2="11" y2="13"></line>
            <polygon points="22 2 15 22 11 13 2 9 22 2"></polygon>
          </svg>
        </button>
      </div>
    </div>
  `;

  // --- Navigation ---
  app.querySelector("#chatBackBtn").addEventListener("click", () => {
    navigate(`#/tenants/${tenantId}/projects`);
  });
  app.querySelector("#chatSettingsBtn").addEventListener("click", () => {
    navigate(`#/tenants/${tenantId}/projects/${projectId}/settings`);
  });

  // --- Elements ---
  const messagesEl = app.querySelector("#chatMessages");
  const inputEl = app.querySelector("#chatInput");
  const sendBtn = app.querySelector("#sendBtn");
  const statusDot = app.querySelector("#statusDot");
  const statusLabel = app.querySelector("#statusLabel");
  const agentSelect = app.querySelector("#agentSelect");
  const avatarEl = app.querySelector("#chatAvatar");

  // --- Load available agents into the dropdown (also loads messages + connects SSE) ---
  loadAgentsList(agentSelect, projectId, messagesEl, statusDot, statusLabel);

  // --- Scroll-to-top pagination trigger ---
  messagesEl.addEventListener("scroll", () => {
    if (messagesEl.scrollTop < 100 && hasMore && !isLoadingMore) {
      loadOlderMessages(messagesEl, projectId, currentAgent);
    }
  });

  // --- Agent selector ---
  agentSelect.addEventListener("change", () => {
    const val = agentSelect.value;

    // Handle "+ Create Agent..." option
    if (val === "__create__") {
      // Revert to previous selection
      if (currentAgent) {
        agentSelect.value = currentAgent;
      }
      openCreateAgentDialog(projectId, agentSelect, messagesEl, statusDot, statusLabel, avatarEl, inputEl, sendBtn);
      return;
    }

    currentAgent = val;
    const agent = agentsData.find(a => a.id === currentAgent);
    const personaName = agent ? agent.persona_name : "Agent";
    currentAgentName = agent ? `${agent.persona_name} (${agent.role_label})` : "Agent";
    avatarEl.textContent = personaName.slice(0, 2).toUpperCase();
    // Reset streaming and pagination state, reconnect for the new agent
    streamingBubble = null;
    isStreaming = false;
    isProcessing = false;
    hasMore = false;
    isLoadingMore = false;
    oldestMessageId = null;
    inputEl.disabled = false;
    sendBtn.disabled = false;
    cleanup();
    messagesEl.innerHTML = "";
    loadMessages(messagesEl, projectId, currentAgent);
    connectToStream(projectId, currentAgent, messagesEl, statusDot, statusLabel);
  });

  // --- Enable/disable send button ---
  inputEl.addEventListener("input", () => {
    sendBtn.disabled = !inputEl.value.trim();
  });

  // --- Auto-resize textarea ---
  inputEl.addEventListener("input", () => {
    inputEl.style.height = "auto";
    inputEl.style.height = Math.min(inputEl.scrollHeight, 120) + "px";
  });

  // --- Send message ---
  async function handleSend() {
    const content = inputEl.value.trim();
    if (!content || isProcessing || isStreaming) return;

    inputEl.value = "";
    inputEl.style.height = "auto";
    sendBtn.disabled = true;
    isProcessing = true;
    inputEl.disabled = true;

    // Append user message optimistically so it appears before any SSE agent response
    const optimisticMsg = {
      sender_type: "user",
      sender_name: "You",
      content: content,
      timestamp: new Date().toISOString(),
    };
    appendMessage(messagesEl, optimisticMsg);
    scrollToBottom(messagesEl);

    try {
      await sendMessage(projectId, currentAgent, content);
    } catch (err) {
      isProcessing = false;
      inputEl.disabled = false;
      sendBtn.disabled = false;
    }
  }

  sendBtn.addEventListener("click", handleSend);
  inputEl.addEventListener("keydown", (e) => {
    if (e.key === "Enter" && !e.shiftKey) {
      e.preventDefault();
      handleSend();
    }
  });

  // --- Cleanup on navigation away ---
  function onHashChange() {
    const hash = window.location.hash || "";
    // Clean up when navigating away from this project
    if (!hash.includes(`/projects/${projectId}`)) {
      cleanup();
    }
  }
  window.addEventListener("hashchange", onHashChange);
  cleanupHashListener = () =>
    window.removeEventListener("hashchange", onHashChange);
}

// --- Agent loading ---

async function loadAgentsList(selectEl, projectId, messagesEl, statusDot, statusLabel) {
  try {
    const agents = await listAgents(projectId);
    agentsData = agents;

    // Build option list using persona format: "Firstname (Role)"
    const agentOptions = agents
      .map(
        (a, i) =>
          `<option value="${escapeAttr(a.id)}"${i === 0 ? " selected" : ""}>${escapeHtml(a.persona_name)} (${escapeHtml(a.role_label)})</option>`,
      )
      .join("");

    // Always append "+ Create Agent..." option
    selectEl.innerHTML = agentOptions +
      `<option value="__create__">+ Create Agent...</option>`;

    if (agents.length === 0) return;

    // Set currentAgent to the first agent's ID and load its data
    currentAgent = agents[0].id;
    const personaName = agents[0].persona_name;
    currentAgentName = `${personaName} (${agents[0].role_label})`;
    const avatarEl = document.querySelector("#chatAvatar");
    if (avatarEl) avatarEl.textContent = personaName.slice(0, 2).toUpperCase();

    loadMessages(messagesEl, projectId, currentAgent);
    connectToStream(projectId, currentAgent, messagesEl, statusDot, statusLabel);
  } catch (_) {
    // Keep the default option if API fails
  }
}

// --- Create Agent dialog ---

async function openCreateAgentDialog(projectId, selectEl, messagesEl, statusDot, statusLabel, avatarEl, inputEl, sendBtn) {
  // Fetch roles and providers for the dialog selectors
  let roles = [];
  let providers = [];
  try {
    [roles, providers] = await Promise.all([
      listAgentRoles(projectId),
      listAiProviders(projectId),
    ]);
  } catch (_) {
    // Fall through — dialog will show empty state
  }

  // Build overlay
  const overlay = document.createElement("div");
  overlay.className = "agent-dialog-overlay";

  if (roles.length === 0 || providers.length === 0) {
    // Empty state: guide user to settings
    overlay.innerHTML = `
      <div class="agent-dialog">
        <div class="agent-dialog-title">Create Agent</div>
        <div class="agent-dialog-empty">
          ${roles.length === 0 ? "<p>No roles configured. Please create a role in project settings first.</p>" : ""}
          ${providers.length === 0 ? "<p>No AI providers configured. Please add an AI provider in project settings first.</p>" : ""}
        </div>
        <div class="agent-dialog-actions">
          <button class="agent-dialog-btn agent-dialog-btn-cancel" id="agentDialogCancel">Close</button>
        </div>
      </div>
    `;
  } else {
    const roleOptions = roles
      .map((r, i) => `<option value="${escapeAttr(r.id)}"${i === 0 ? " selected" : ""}>${escapeHtml(r.label)}</option>`)
      .join("");
    const providerOptions = providers
      .map((p, i) => `<option value="${escapeAttr(p.id)}"${i === 0 ? " selected" : ""}>${escapeHtml(p.label)}</option>`)
      .join("");

    overlay.innerHTML = `
      <div class="agent-dialog">
        <div class="agent-dialog-title">Create Agent</div>
        <div class="agent-dialog-field">
          <label for="agentDialogRole">Role</label>
          <select id="agentDialogRole">${roleOptions}</select>
        </div>
        <div class="agent-dialog-field">
          <label for="agentDialogProvider">AI Provider</label>
          <select id="agentDialogProvider">${providerOptions}</select>
        </div>
        <div class="agent-dialog-field">
          <label for="agentDialogName">Persona name <span class="agent-dialog-optional">(optional)</span></label>
          <input type="text" id="agentDialogName" placeholder="Auto-assigned if empty" maxlength="50" />
        </div>
        <div class="agent-dialog-error" id="agentDialogError"></div>
        <div class="agent-dialog-actions">
          <button class="agent-dialog-btn agent-dialog-btn-cancel" id="agentDialogCancel">Cancel</button>
          <button class="agent-dialog-btn agent-dialog-btn-create" id="agentDialogCreate">Create</button>
        </div>
      </div>
    `;
  }

  document.body.appendChild(overlay);

  // Close on cancel or overlay click
  const closeDialog = () => overlay.remove();
  overlay.querySelector("#agentDialogCancel").addEventListener("click", closeDialog);
  overlay.addEventListener("click", (e) => {
    if (e.target === overlay) closeDialog();
  });

  // Handle create
  const createBtn = overlay.querySelector("#agentDialogCreate");
  if (createBtn) {
    createBtn.addEventListener("click", async () => {
      const roleId = overlay.querySelector("#agentDialogRole").value;
      const providerId = overlay.querySelector("#agentDialogProvider").value;
      const personaName = overlay.querySelector("#agentDialogName").value.trim() || null;
      const errorEl = overlay.querySelector("#agentDialogError");

      createBtn.disabled = true;
      createBtn.textContent = "Creating...";
      errorEl.textContent = "";

      try {
        const newAgent = await createAgent(projectId, roleId, providerId, personaName);
        closeDialog();

        // Reload agent list and select the new agent
        const agents = await listAgents(projectId);
        agentsData = agents;
        const agentOptions = agents
          .map(a => `<option value="${escapeAttr(a.id)}">${escapeHtml(a.persona_name)} (${escapeHtml(a.role_label)})</option>`)
          .join("");
        selectEl.innerHTML = agentOptions +
          `<option value="__create__">+ Create Agent...</option>`;

        // Select and activate the new agent
        selectEl.value = newAgent.id;
        currentAgent = newAgent.id;
        currentAgentName = `${newAgent.persona_name} (${newAgent.role_label})`;
        avatarEl.textContent = newAgent.persona_name.slice(0, 2).toUpperCase();
        streamingBubble = null;
        isStreaming = false;
        isProcessing = false;
        hasMore = false;
        isLoadingMore = false;
        oldestMessageId = null;
        inputEl.disabled = false;
        sendBtn.disabled = false;
        cleanup();
        messagesEl.innerHTML = "";
        loadMessages(messagesEl, projectId, currentAgent);
        connectToStream(projectId, currentAgent, messagesEl, statusDot, statusLabel);
      } catch (err) {
        errorEl.textContent = err.message || "Failed to create agent";
        createBtn.disabled = false;
        createBtn.textContent = "Create";
      }
    });
  }
}

// --- Stream connection ---

function connectToStream(projectId, agentId, messagesEl, statusDot, statusLabel) {
  if (activeStream) {
    activeStream.close();
    activeStream = null;
  }

  const inputEl = document.querySelector("#chatInput");
  const sendBtn = document.querySelector("#sendBtn");
  const stream = new EventSource(`/api/v1/projects/${projectId}/chat/${agentId}/stream`);

  // Token-by-token streaming (T017)
  stream.addEventListener("token", (e) => {
    const data = JSON.parse(e.data);
    const wasAtBottom = isNearBottom(messagesEl);

    if (!streamingBubble) {
      // First token — create a streaming message bubble
      isStreaming = true;
      isProcessing = false;
      const el = document.createElement("div");
      el.className = "message message-agent message-streaming";
      const senderName = currentAgentName || "Agent";
      el.innerHTML = `
        <div class="message-bubble message-bubble-agent">
          <div class="message-sender">${escapeHtml(senderName)}</div>
          <div class="message-content"></div>
        </div>
      `;
      messagesEl.appendChild(el);
      streamingBubble = el.querySelector(".message-content");
    }

    // Append token text
    streamingBubble.textContent += data.token;

    if (wasAtBottom) {
      scrollToBottom(messagesEl);
    }
  });

  // Finalized agent message (T018) — replace streaming bubble with rendered markdown
  stream.addEventListener("message", (e) => {
    const wasAtBottom = isNearBottom(messagesEl);

    if (streamingBubble) {
      // Remove the streaming bubble
      const streamingEl = streamingBubble.closest(".message-streaming");
      if (streamingEl) streamingEl.remove();
      streamingBubble = null;
    }

    appendMessage(messagesEl, JSON.parse(e.data));
    isStreaming = false;
    isProcessing = false;
    if (inputEl) inputEl.disabled = false;
    if (sendBtn) sendBtn.disabled = false;

    if (wasAtBottom) {
      scrollToBottom(messagesEl);
    }
  });

  // Error events (T027)
  stream.addEventListener("chat_error", (e) => {
    const data = JSON.parse(e.data);
    const wasAtBottom = isNearBottom(messagesEl);

    if (streamingBubble) {
      const streamingEl = streamingBubble.closest(".message-streaming");
      if (streamingEl) streamingEl.remove();
      streamingBubble = null;
    }

    // Show error as a system message
    const el = document.createElement("div");
    el.className = "message message-system message-error";
    el.innerHTML = `<div class="message-bubble message-bubble-system">${escapeHtml(data.error)}</div>`;
    messagesEl.appendChild(el);

    isStreaming = false;
    isProcessing = false;
    if (inputEl) inputEl.disabled = false;
    if (sendBtn) sendBtn.disabled = false;

    if (wasAtBottom) {
      scrollToBottom(messagesEl);
    }
  });

  stream.onopen = () => {
    updateConnectionStatus(statusDot, statusLabel, "connected");
  };

  stream.onerror = () => {
    updateConnectionStatus(statusDot, statusLabel, "disconnected");
    setTimeout(() => {
      if (activeStream) {
        updateConnectionStatus(statusDot, statusLabel, "connecting");
      }
    }, 500);
  };

  activeStream = stream;
}

// --- Message loading ---

async function loadMessages(container, projectId, agentId) {
  try {
    const response = await getMessages(projectId, agentId);
    const { messages } = response;
    container.innerHTML = "";
    if (messages.length === 0) {
      container.innerHTML =
        '<div class="empty-state"><p>No messages yet. Start the conversation!</p></div>';
      hasMore = false;
      oldestMessageId = null;
      return;
    }
    for (const msg of messages) {
      appendMessage(container, msg);
    }
    hasMore = response.has_more;
    oldestMessageId = messages[0].id;
    scrollToBottom(container);
  } catch (err) {
    container.innerHTML = `<div class="error">Failed to load messages: ${escapeHtml(err.message)}</div>`;
  }
}

// --- Load older messages (scroll-up pagination) ---

async function loadOlderMessages(container, projectId, agentId) {
  if (isLoadingMore || !hasMore) return;
  isLoadingMore = true;
  showLoadingIndicator(container);
  const previousScrollHeight = container.scrollHeight;

  try {
    const response = await getMessages(projectId, agentId, { before: oldestMessageId });
    const { messages } = response;

    if (messages.length > 0) {
      const fragment = document.createDocumentFragment();
      for (const msg of messages) {
        const senderType = msg.sender_type;
        const senderName = msg.sender_name;
        const el = document.createElement("div");
        el.className = `message message-${senderType}`;
        const time = formatTime(msg.timestamp);

        if (senderType === "system") {
          el.innerHTML = `<div class="message-bubble message-bubble-system">${escapeHtml(msg.content)}</div>`;
        } else {
          const contentHtml =
            senderType === "agent"
              ? renderMarkdown(msg.content)
              : escapeHtml(msg.content);
          el.innerHTML = `
            <div class="message-bubble message-bubble-${senderType}">
              <div class="message-sender">${escapeHtml(senderName)}</div>
              <div class="message-content">${contentHtml}</div>
              <div class="message-meta">${time}</div>
            </div>
          `;
        }
        fragment.appendChild(el);
      }

      // Prepend older messages before existing ones
      container.insertBefore(fragment, container.firstChild);
      oldestMessageId = messages[0].id;

      // Restore scroll position
      container.scrollTop = container.scrollHeight - previousScrollHeight;
    }

    hasMore = response.has_more;
  } catch (err) {
    // Silently fail — user can retry by scrolling up again
  } finally {
    hideLoadingIndicator(container);
    isLoadingMore = false;
  }
}

function showLoadingIndicator(container) {
  const el = document.createElement("div");
  el.className = "loading-more";
  el.textContent = "Loading older messages...";
  container.insertBefore(el, container.firstChild);
}

function hideLoadingIndicator(container) {
  const el = container.querySelector(".loading-more");
  if (el) el.remove();
}

// --- Message rendering ---

function appendMessage(container, msg) {
  const senderType = msg.sender_type;
  const senderName = msg.sender_name;
  const el = document.createElement("div");
  el.className = `message message-${senderType}`;

  const time = formatTime(msg.timestamp);

  if (senderType === "system") {
    el.innerHTML = `<div class="message-bubble message-bubble-system">${escapeHtml(msg.content)}</div>`;
  } else {
    const contentHtml =
      senderType === "agent"
        ? renderMarkdown(msg.content)
        : escapeHtml(msg.content);

    el.innerHTML = `
      <div class="message-bubble message-bubble-${senderType}">
        <div class="message-sender">${escapeHtml(senderName)}</div>
        <div class="message-content">${contentHtml}</div>
        <div class="message-meta">${time}</div>
      </div>
    `;
  }

  container.appendChild(el);
}

// --- Connection status ---

function updateConnectionStatus(dot, label, state) {
  dot.className = "status-dot " + state;
  const labels = {
    connecting: "Connecting...",
    connected: "Connected",
    disconnected: "Disconnected",
  };
  label.textContent = labels[state] || state;
}

// --- Auto-scroll ---

function isNearBottom(el) {
  return el.scrollHeight - el.scrollTop - el.clientHeight < 50;
}

function scrollToBottom(el) {
  el.scrollTop = el.scrollHeight;
}

// --- Cleanup ---

function cleanup() {
  if (activeStream) {
    activeStream.close();
    activeStream = null;
  }
  if (cleanupHashListener) {
    cleanupHashListener();
    cleanupHashListener = null;
  }
}

// --- Helpers ---

function formatTime(isoString) {
  const d = new Date(isoString);
  return d.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
}

function escapeHtml(str) {
  const div = document.createElement("div");
  div.textContent = str;
  return div.innerHTML;
}

function escapeAttr(str) {
  return str
    .replace(/&/g, "&amp;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;");
}

// Chat view — IRC-style messaging between user and agent
// This IS the project page. Default agent: Analyst.

import { getMessages, sendMessage, listAgentRoles, listAiCredentials, listAiProviders, listEnrolledNodes, listProvidersForRole } from "/js/api.js";
import { renderMarkdown } from "/js/markdown.js";
import { navigate } from "/js/router.js";
import { renderStartupWizard, isProjectStarted } from "/js/views/startup-wizard.js";

let activeStream = null;
let currentRole = null;
let currentRoleName = null;
let currentProviderId = null;
let rolesData = [];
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

  currentRole = null;
  const roleName = "Agent";
  const initials = "AG";

  app.innerHTML = `
    <div class="toolbar">
      <button id="chatBackBtn">&larr; Back to projects</button>
      <button id="chatSettingsBtn">Settings</button>
    </div>
    <div class="chat-container">
      <div class="chat-header">
        <div class="chat-header-left">
          <div class="chat-avatar" id="chatAvatar">${initials}</div>
          <div class="chat-header-info">
            <select class="chat-agent-select" id="agentSelect">
              <option value="" disabled selected>${roleName}</option>
            </select>
            <select class="chat-provider-select hidden" id="providerSelect">
              <option value="">Default</option>
            </select>
            <div class="chat-header-role" id="providerIndicator"></div>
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
  const providerSelect = app.querySelector("#providerSelect");
  const providerIndicator = app.querySelector("#providerIndicator");
  const avatarEl = app.querySelector("#chatAvatar");

  // --- Load available agent roles into the dropdown (also loads messages + connects SSE) ---
  loadAgentRoles(agentSelect, projectId, messagesEl, statusDot, statusLabel);

  // --- Scroll-to-top pagination trigger ---
  messagesEl.addEventListener("scroll", () => {
    if (messagesEl.scrollTop < 100 && hasMore && !isLoadingMore) {
      loadOlderMessages(messagesEl, projectId, currentRole);
    }
  });

  // --- Agent selector ---
  agentSelect.addEventListener("change", () => {
    currentRole = agentSelect.value;
    const role = rolesData.find(r => r.id === currentRole);
    const personaName = role ? role.persona_name : "Agent";
    currentRoleName = role ? `${role.persona_name} (${role.label})` : "Agent";
    avatarEl.textContent = personaName.slice(0, 2).toUpperCase();
    // Reset streaming and pagination state, reconnect for the new role
    streamingBubble = null;
    isStreaming = false;
    isProcessing = false;
    hasMore = false;
    isLoadingMore = false;
    oldestMessageId = null;
    currentProviderId = null;
    inputEl.disabled = false;
    sendBtn.disabled = false;
    cleanup();
    messagesEl.innerHTML = "";
    loadMessages(messagesEl, projectId, currentRole);
    connectToStream(projectId, currentRole, messagesEl, statusDot, statusLabel);
    loadProviders(providerSelect, providerIndicator, projectId, currentRole);
  });

  // Provider selector
  providerSelect.addEventListener("change", () => {
    currentProviderId = providerSelect.value || null;
    const selectedOption = providerSelect.options[providerSelect.selectedIndex];
    if (currentProviderId && selectedOption) {
      providerIndicator.textContent = selectedOption.textContent;
      providerIndicator.classList.remove("hidden");
      localStorage.setItem(`orthanc_provider_${projectId}_${currentRole}`, currentProviderId);
    } else {
      providerIndicator.textContent = "";
      providerIndicator.classList.add("hidden");
      localStorage.removeItem(`orthanc_provider_${projectId}_${currentRole}`);
    }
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
      await sendMessage(projectId, currentRole, content, currentProviderId);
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

// --- Agent role loading ---

async function loadAgentRoles(selectEl, projectId, messagesEl, statusDot, statusLabel) {
  try {
    const roles = await listAgentRoles(projectId);
    if (roles.length === 0) return;
    rolesData = roles;

    // Build option list using persona format: "Firstname (Role)"
    selectEl.innerHTML = roles
      .map(
        (r, i) =>
          `<option value="${escapeAttr(r.id)}"${i === 0 ? " selected" : ""}>${escapeHtml(r.persona_name)} (${escapeHtml(r.label)})</option>`,
      )
      .join("");

    // Set currentRole to the first role's ID and load its data
    currentRole = roles[0].id;
    const personaName = roles[0].persona_name;
    currentRoleName = `${personaName} (${roles[0].label})`;
    const avatarEl = document.querySelector("#chatAvatar");
    if (avatarEl) avatarEl.textContent = personaName.slice(0, 2).toUpperCase();

    loadMessages(messagesEl, projectId, currentRole);
    connectToStream(projectId, currentRole, messagesEl, statusDot, statusLabel);

    // Load providers for the first role
    const providerSelect = document.querySelector("#providerSelect");
    const providerIndicator = document.querySelector("#providerIndicator");
    if (providerSelect) loadProviders(providerSelect, providerIndicator, projectId, currentRole);
  } catch (_) {
    // Keep the default option if API fails
  }
}

// --- Provider loading ---

async function loadProviders(selectEl, indicatorEl, projectId, roleId) {
  try {
    const providers = await listProvidersForRole(projectId, roleId);
    if (providers.length < 2) {
      selectEl.classList.add("hidden");
      indicatorEl.textContent = "";
      indicatorEl.classList.add("hidden");
      currentProviderId = null;
      return;
    }
    selectEl.classList.remove("hidden");
    selectEl.innerHTML =
      `<option value="">Default</option>` +
      providers
        .map(
          (p) =>
            `<option value="${escapeAttr(p.id)}">${escapeHtml(p.label)} (${escapeHtml(p.provider_type)})</option>`,
        )
        .join("");

    // Restore previous selection from localStorage
    const saved = localStorage.getItem(`orthanc_provider_${projectId}_${roleId}`);
    if (saved) {
      selectEl.value = saved;
      currentProviderId = saved;
      const selectedOption = selectEl.options[selectEl.selectedIndex];
      if (selectedOption && selectedOption.value) {
        indicatorEl.textContent = selectedOption.textContent;
        indicatorEl.classList.remove("hidden");
      }
    } else {
      currentProviderId = null;
      indicatorEl.textContent = "";
      indicatorEl.classList.add("hidden");
    }
  } catch (_) {
    selectEl.classList.add("hidden");
    currentProviderId = null;
  }
}

// --- Stream connection ---

function connectToStream(projectId, roleId, messagesEl, statusDot, statusLabel) {
  if (activeStream) {
    activeStream.close();
    activeStream = null;
  }

  const inputEl = document.querySelector("#chatInput");
  const sendBtn = document.querySelector("#sendBtn");
  const stream = new EventSource(`/api/v1/projects/${projectId}/chat/${roleId}/stream`);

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
      const senderName = currentRoleName || "Agent";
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

async function loadMessages(container, projectId, agentRole) {
  try {
    const response = await getMessages(projectId, agentRole);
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

async function loadOlderMessages(container, projectId, roleId) {
  if (isLoadingMore || !hasMore) return;
  isLoadingMore = true;
  showLoadingIndicator(container);
  const previousScrollHeight = container.scrollHeight;

  try {
    const response = await getMessages(projectId, roleId, { before: oldestMessageId });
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

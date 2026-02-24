// Chat view — IRC-style messaging between user and agent
// This IS the project page. Default agent: Analyst.

import { getMessages, sendMessage, listAgentRoles, listAiCredentials, listAiProviders, listEnrolledNodes } from "/js/api.js";
import { connectStream } from "/js/chat-mock.js";
import { renderMarkdown } from "/js/markdown.js";
import { navigate } from "/js/router.js";
import { renderStartupWizard, isProjectStarted } from "/js/views/startup-wizard.js";

const DEFAULT_AGENT_ROLE = "analyst";

let activeStream = null;
let currentRole = null;
let cleanupHashListener = null;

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

  currentRole = DEFAULT_AGENT_ROLE;
  const roleName = capitalize(currentRole);
  const initials = roleName.slice(0, 2).toUpperCase();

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
              <option value="${DEFAULT_AGENT_ROLE}" selected>${roleName}</option>
            </select>
            <div class="chat-header-role">Agent</div>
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

  // --- Load available agent roles into the dropdown ---
  loadAgentRoles(agentSelect, projectId);

  // --- Agent selector ---
  agentSelect.addEventListener("change", () => {
    currentRole = agentSelect.value;
    const name = capitalize(currentRole);
    avatarEl.textContent = name.slice(0, 2).toUpperCase();
    // Reconnect stream and reload messages for the new agent
    cleanup();
    loadMessages(messagesEl, projectId, currentRole);
    connectToStream(projectId, currentRole, messagesEl, statusDot, statusLabel);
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
    if (!content) return;

    inputEl.value = "";
    inputEl.style.height = "auto";
    sendBtn.disabled = true;

    const msg = await sendMessage(projectId, currentRole, content);
    appendMessage(messagesEl, msg);
    scrollToBottom(messagesEl);
  }

  sendBtn.addEventListener("click", handleSend);
  inputEl.addEventListener("keydown", (e) => {
    if (e.key === "Enter" && !e.shiftKey) {
      e.preventDefault();
      handleSend();
    }
  });

  // --- Load history ---
  loadMessages(messagesEl, projectId, currentRole);

  // --- Connect SSE stream ---
  connectToStream(projectId, currentRole, messagesEl, statusDot, statusLabel);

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

async function loadAgentRoles(selectEl, projectId) {
  try {
    const roles = await listAgentRoles(projectId);
    if (roles.length === 0) return;

    // Build option list, keeping default selected
    selectEl.innerHTML = roles
      .map(
        (r) =>
          `<option value="${escapeAttr(r.label)}"${r.label.toLowerCase() === DEFAULT_AGENT_ROLE ? " selected" : ""}>${escapeHtml(r.label)}</option>`,
      )
      .join("");

    // If no Analyst role exists, select the first one and trigger switch
    const hasDefault = roles.some(
      (r) => r.label.toLowerCase() === DEFAULT_AGENT_ROLE,
    );
    if (!hasDefault && roles.length > 0) {
      selectEl.value = roles[0].label;
      selectEl.dispatchEvent(new Event("change"));
    }
  } catch (_) {
    // Keep the default option if API fails
  }
}

// --- Stream connection ---

function connectToStream(projectId, agentRole, messagesEl, statusDot, statusLabel) {
  activeStream = connectStream(projectId, agentRole, {
    onMessage(msg) {
      const wasAtBottom = isNearBottom(messagesEl);
      appendMessage(messagesEl, msg);
      if (wasAtBottom) {
        scrollToBottom(messagesEl);
      }
    },
    onOpen() {
      updateConnectionStatus(statusDot, statusLabel, "connected");
    },
    onError() {
      updateConnectionStatus(statusDot, statusLabel, "disconnected");
      setTimeout(() => {
        if (activeStream) {
          updateConnectionStatus(statusDot, statusLabel, "connecting");
        }
      }, 500);
    },
  });
}

// --- Message loading ---

async function loadMessages(container, projectId, agentRole) {
  try {
    const { messages } = await getMessages(projectId, agentRole);
    container.innerHTML = "";
    if (messages.length === 0) {
      container.innerHTML =
        '<div class="empty-state"><p>No messages yet. Start the conversation!</p></div>';
      return;
    }
    for (const msg of messages) {
      appendMessage(container, msg);
    }
    scrollToBottom(container);
  } catch (err) {
    container.innerHTML = `<div class="error">Failed to load messages: ${escapeHtml(err.message)}</div>`;
  }
}

// --- Message rendering ---

function appendMessage(container, msg) {
  const el = document.createElement("div");
  el.className = `message message-${msg.senderType}`;

  const time = formatTime(msg.timestamp);

  if (msg.senderType === "system") {
    el.innerHTML = `<div class="message-bubble message-bubble-system">${escapeHtml(msg.content)}</div>`;
  } else {
    const contentHtml =
      msg.senderType === "agent"
        ? renderMarkdown(msg.content)
        : escapeHtml(msg.content);

    el.innerHTML = `
      <div class="message-bubble message-bubble-${msg.senderType}">
        <div class="message-sender">${escapeHtml(msg.senderName)}</div>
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

function capitalize(s) {
  return s.charAt(0).toUpperCase() + s.slice(1);
}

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

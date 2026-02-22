// Chat view — IRC-style messaging between user and agent

import { getMessages, sendMessage } from "/js/api.js";
import { connectStream } from "/js/chat-mock.js";
import { renderMarkdown } from "/js/markdown.js";
import { navigate } from "/js/router.js";

let activeStream = null;
let cleanupHashListener = null;

export function renderChat(app, params) {
  // Clean up any previous stream
  cleanup();

  const tenantId = params.tenantId;
  const projectId = params.projectId;
  const agentRole = decodeURIComponent(params.agentRole);
  const roleName = agentRole.charAt(0).toUpperCase() + agentRole.slice(1);
  const initials = roleName.slice(0, 2).toUpperCase();

  app.innerHTML = `
    <div class="toolbar">
      <button id="chatBackBtn">Back to project</button>
    </div>
    <div class="chat-container">
      <div class="chat-header">
        <div class="chat-header-left">
          <div class="chat-avatar">${initials}</div>
          <div class="chat-header-info">
            <div class="chat-header-name">${escapeHtml(roleName)}</div>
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

  // --- Back button ---
  app.querySelector("#chatBackBtn").addEventListener("click", () => {
    navigate(`#/tenants/${tenantId}/projects/${projectId}`);
  });

  // --- Elements ---
  const messagesEl = app.querySelector("#chatMessages");
  const inputEl = app.querySelector("#chatInput");
  const sendBtn = app.querySelector("#sendBtn");
  const statusDot = app.querySelector("#statusDot");
  const statusLabel = app.querySelector("#statusLabel");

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

    const msg = await sendMessage(projectId, agentRole, content);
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
  loadMessages(messagesEl, projectId, agentRole);

  // --- Connect SSE stream ---
  activeStream = connectStream(projectId, agentRole, {
    onMessage(msg) {
      appendMessage(messagesEl, msg);
      if (isNearBottom(messagesEl)) {
        scrollToBottom(messagesEl);
      }
    },
    onOpen() {
      updateConnectionStatus(statusDot, statusLabel, "connected");
    },
    onError() {
      updateConnectionStatus(statusDot, statusLabel, "disconnected");
      // Show connecting state after a brief delay (reconnecting)
      setTimeout(() => {
        if (activeStream) {
          updateConnectionStatus(statusDot, statusLabel, "connecting");
        }
      }, 500);
    },
  });

  // --- Cleanup on navigation away ---
  function onHashChange() {
    const hash = window.location.hash || "";
    if (!hash.includes("/chat/")) {
      cleanup();
    }
  }
  window.addEventListener("hashchange", onHashChange);
  cleanupHashListener = () =>
    window.removeEventListener("hashchange", onHashChange);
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

function formatTime(isoString) {
  const d = new Date(isoString);
  return d.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
}

function escapeHtml(str) {
  const div = document.createElement("div");
  div.textContent = str;
  return div.innerHTML;
}

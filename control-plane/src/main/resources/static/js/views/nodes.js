// Nodes view — enrolled nodes for a project

import * as api from "../api.js";
import { navigate } from "../router.js";

// Roles that can manage nodes (create tokens, unenroll)
const MANAGE_NODE_ROLES = new Set(["OWNER", "ADMIN"]);

export async function renderNodes(app, params) {
  const tenantId = params.tenantId;
  const projectId = params.projectId;

  app.innerHTML = `
    <div class="toolbar">
      <div>
        <button id="backBtn">&larr; Back to projects</button>
      </div>
      <div id="project-header"><h1>Enrolled Nodes</h1></div>
      <div id="create-token-toggle"></div>
    </div>
    <div id="token-banner"></div>
    <div class="section">
      <div id="node-list"><div class="loading">Loading...</div></div>
    </div>
  `;

  app.querySelector("#backBtn").addEventListener("click", () => {
    navigate(`#/tenants/${tenantId}/projects`);
  });

  await loadNodes(app, tenantId, projectId);
}

async function loadNodes(app, tenantId, projectId) {
  const listEl = app.querySelector("#node-list");
  const toggleEl = app.querySelector("#create-token-toggle");

  try {
    // Fetch tenant role for permission check
    const tenants = await api.listTenants();
    const tenant = tenants.find((t) => t.id === tenantId);
    const canManageNodes =
      tenant && MANAGE_NODE_ROLES.has((tenant.role || "").toUpperCase());

    if (canManageNodes) {
      toggleEl.innerHTML = `<button id="createTokenBtn" class="primary small">+ Create Enrollment Token</button>`;
      setupTokenCreation(app, projectId);
    }

    // Fetch project name from tenant's project list
    const projects = await api.listProjects(tenantId);
    const project = projects.find((p) => p.id === projectId);
    const projectName = project ? project.name : "this project";
    if (project) {
      app.querySelector("#project-header").innerHTML =
        `<h1>${escapeHtml(project.name)} — Nodes</h1>`;
    }

    const nodes = await api.listEnrolledNodes(projectId);
    if (nodes.length === 0) {
      listEl.innerHTML = `<div class="empty-state"><p>No nodes enrolled yet.</p></div>`;
      return;
    }

    const canUnenroll = (status) => {
      const s = (status || "").toUpperCase();
      return canManageNodes && (s === "ACTIVE" || s === "STALE");
    };

    listEl.innerHTML = nodes
      .map(
        (n) => `
      <div class="card card-static node-card">
        <div class="node-card-header">
          <span class="card-title node-hostname" title="${escapeAttr(n.hostname)}">${escapeHtml(n.hostname)}</span>
          <div style="display:flex;align-items:center;gap:8px;">
            <span class="badge badge-${statusClass(n.status)}">${escapeHtml(n.status)}</span>
            ${canUnenroll(n.status) ? `<button class="small unenroll-btn" data-node-id="${escapeAttr(n.nodeId)}" data-hostname="${escapeAttr(n.hostname || n.nodeId)}">Unenroll</button>` : ""}
          </div>
        </div>
        <div class="node-card-details">
          <span class="node-resources">${n.reservedCpuCores} CPU &middot; ${formatRam(n.reservedRamMb)} RAM</span>
          ${n.agentVersion ? `<span class="node-version">v${escapeHtml(n.agentVersion)}</span>` : ""}
        </div>
        <div class="card-meta">
          Enrolled ${formatDate(n.enrolledAt)}${formatHeartbeat(n.lastHeartbeatAt)}${formatDecommissioned(n.decommissionedAt)}
        </div>
      </div>
    `,
      )
      .join("");

    // Attach unenroll click handlers
    listEl.querySelectorAll(".unenroll-btn").forEach((btn) => {
      btn.addEventListener("click", async (e) => {
        const nodeId = e.target.dataset.nodeId;
        const hostname = e.target.dataset.hostname;

        // US2: Confirmation dialog
        const confirmed = confirm(
          `Unenroll node "${hostname}" from ${projectName}?\n\nThis will initiate draining. The node will stop receiving work and remove its credentials.`
        );
        if (!confirmed) return;

        try {
          await api.unenrollNode(projectId, nodeId);
          // US3: Success feedback
          listEl.insertAdjacentHTML(
            "afterbegin",
            `<div class="success-msg" style="padding:8px 12px;margin-bottom:8px;background:#d1fae5;color:#065f46;border-radius:6px;">Node ${escapeHtml(hostname)} is being drained.</div>`
          );
          setTimeout(() => {
            const msg = listEl.querySelector(".success-msg");
            if (msg) msg.remove();
          }, 3000);
          // Reload node list to reflect updated status
          await loadNodes(app, tenantId, projectId);
        } catch (err) {
          // US3: Error feedback
          alert(err.message);
        }
      });
    });
  } catch (e) {
    listEl.innerHTML = `
      <div class="error">${escapeHtml(e.message)}</div>
      <button id="retryBtn">Retry</button>
    `;
    app.querySelector("#retryBtn").addEventListener("click", () => {
      listEl.innerHTML = `<div class="loading">Loading...</div>`;
      loadNodes(app, tenantId, projectId);
    });
  }
}

function setupTokenCreation(app, projectId) {
  const btn = app.querySelector("#createTokenBtn");
  if (!btn) return;

  btn.addEventListener("click", () => {
    const bannerEl = app.querySelector("#token-banner");
    // Show the creation form with optional label
    bannerEl.innerHTML = `
      <div class="token-form">
        <div class="form-inline">
          <input type="text" id="tokenLabelInput" placeholder="Label (optional)" />
        </div>
        <div class="form-inline" style="margin-top: 8px;">
          <input type="number" id="tokenCpuInput" placeholder="CPU cores (e.g. 2.5)" step="0.25" min="0" style="width:140px" />
          <input type="number" id="tokenRamInput" placeholder="RAM (MB)" step="1" min="0" style="width:120px" />
          <input type="number" id="tokenDiskInput" placeholder="Disk I/O (MB/s)" step="1" min="0" style="width:140px" />
        </div>
        <div class="form-inline" style="margin-top: 8px;">
          <button id="confirmCreateTokenBtn" class="primary">Create</button>
          <button id="cancelCreateTokenBtn">Cancel</button>
        </div>
        <div id="token-error" class="error"></div>
      </div>
    `;
    app.querySelector("#tokenLabelInput").focus();
    btn.classList.add("hidden");

    app.querySelector("#cancelCreateTokenBtn").addEventListener("click", () => {
      bannerEl.innerHTML = "";
      btn.classList.remove("hidden");
    });

    app.querySelector("#tokenLabelInput").addEventListener("keydown", (e) => {
      if (e.key === "Enter")
        app.querySelector("#confirmCreateTokenBtn").click();
    });

    app
      .querySelector("#confirmCreateTokenBtn")
      .addEventListener("click", async () => {
        const label = app.querySelector("#tokenLabelInput").value.trim();
        const cpuRaw = app.querySelector("#tokenCpuInput").value;
        const ramRaw = app.querySelector("#tokenRamInput").value;
        const diskRaw = app.querySelector("#tokenDiskInput").value;
        const errEl = app.querySelector("#token-error");
        errEl.textContent = "";

        const requestedCpuCores = cpuRaw ? parseFloat(cpuRaw) : null;
        const requestedRamMb = ramRaw ? parseInt(ramRaw, 10) : null;
        const requestedDiskIoMbps = diskRaw ? parseInt(diskRaw, 10) : null;

        try {
          const result = await api.createProjectEnrollmentToken(
            projectId,
            { label, requestedCpuCores, requestedRamMb, requestedDiskIoMbps },
          );
          showTokenResult(app, result, btn);
        } catch (e) {
          errEl.textContent = e.message;
          // Add retry capability — user can click Create again
        }
      });
  });
}

function showTokenResult(app, result, createBtn) {
  const bannerEl = app.querySelector("#token-banner");
  const grpcPort = 9090;
  const controlPlaneUrl = `http://${window.location.hostname}:${grpcPort}`;
  const enrollCommand = `orthanc-agent enroll --control-plane-url ${controlPlaneUrl} --token ${result.tokenSecret} --credential-dir ~/.orthanc/credentials`;

  bannerEl.innerHTML = `
    <div class="token-result">
      <div class="token-warning">This token secret will only be shown once. Copy it now.</div>
      <div class="token-secret-row">
        <label>Token Secret</label>
        <code class="token-secret">${escapeHtml(result.tokenSecret)}</code>
      </div>
      <div class="enroll-command-row">
        <label>Enrollment Command</label>
        <div class="enroll-command">
          <code>${escapeHtml(enrollCommand)}</code>
          <button id="copyCommandBtn" class="copy-btn small" title="Copy to clipboard">Copy</button>
        </div>
      </div>
      <button id="dismissTokenBtn" class="small" style="margin-top: 12px;">Done</button>
    </div>
  `;

  app.querySelector("#copyCommandBtn").addEventListener("click", async () => {
    const copyBtn = app.querySelector("#copyCommandBtn");
    try {
      await navigator.clipboard.writeText(enrollCommand);
      copyBtn.textContent = "Copied!";
      setTimeout(() => {
        copyBtn.textContent = "Copy";
      }, 2000);
    } catch (_) {
      copyBtn.textContent = "Failed";
      setTimeout(() => {
        copyBtn.textContent = "Copy";
      }, 2000);
    }
  });

  app.querySelector("#dismissTokenBtn").addEventListener("click", () => {
    bannerEl.innerHTML = "";
    createBtn.classList.remove("hidden");
  });
}

function statusClass(status) {
  switch ((status || "").toUpperCase()) {
    case "ACTIVE":
      return "active";
    case "STALE":
      return "stale";
    case "DRAINING":
      return "draining";
    case "DECOMMISSIONED":
      return "decommissioned";
    default:
      return "decommissioned";
  }
}

function formatRam(mb) {
  if (mb >= 1024) return `${(mb / 1024).toFixed(1)} GB`;
  return `${mb} MB`;
}

function formatDate(iso) {
  if (!iso) return "Unknown";
  return new Date(iso).toLocaleDateString();
}

function formatHeartbeat(iso) {
  if (!iso) return " · Last heartbeat: Never";
  return ` · Last heartbeat: ${formatRelativeTime(iso)}`;
}

function formatDecommissioned(iso) {
  if (!iso) return "";
  return ` · Decommissioned ${formatDate(iso)}`;
}

function formatRelativeTime(iso) {
  const diff = Date.now() - new Date(iso).getTime();
  const seconds = Math.floor(diff / 1000);
  if (seconds < 60) return "just now";
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60) return `${minutes}m ago`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours}h ago`;
  const days = Math.floor(hours / 24);
  return `${days}d ago`;
}

function escapeHtml(str) {
  const div = document.createElement("div");
  div.textContent = str;
  return div.innerHTML;
}

function escapeAttr(str) {
  return (str || "")
    .replace(/&/g, "&amp;")
    .replace(/"/g, "&quot;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;");
}

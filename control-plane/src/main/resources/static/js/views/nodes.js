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
    <div class="section collapsed" data-section="repos">
      <div class="section-header">
        <h2><span class="section-chevron">▸</span>Git Repositories<span class="section-count"></span></h2>
        <span id="add-repo-toggle"></span>
      </div>
      <div class="section-body">
      <div id="add-repo-form" class="hidden">
        <div class="repo-form">
          <div class="repo-form-title" id="repo-form-title">Add Repository</div>
          <div class="repo-form-grid">
            <div class="repo-form-row">
              <label class="repo-form-label" for="repoLabelInput">Label</label>
              <input type="text" id="repoLabelInput" placeholder="e.g. main, deploy-key" />
              <div></div>
            </div>
            <div class="repo-form-row">
              <label class="repo-form-label" for="repoUrlInput">URL</label>
              <input type="text" id="repoUrlInput" placeholder="https://github.com/org/repo.git" />
              <div></div>
            </div>
            <div class="repo-form-row">
              <label class="repo-form-label" for="repoCredTypeSelect">Auth</label>
              <select id="repoCredTypeSelect">
                <option value="HTTPS">HTTPS (token)</option>
                <option value="SSH">SSH (private key)</option>
              </select>
              <div></div>
            </div>
          </div>
          <div class="repo-cred-section">
            <div id="repo-https-fields">
              <div class="repo-cred-section-title">HTTPS Credentials</div>
              <div class="repo-cred-fields">
                <label class="repo-form-label" for="repoUsernameInput">Username</label>
                <input type="text" id="repoUsernameInput" placeholder="deploy-user" />
                <label class="repo-form-label" for="repoTokenInput">Token / PAT</label>
                <input type="password" id="repoTokenInput" placeholder="ghp_... or glpat-..." />
              </div>
            </div>
            <div id="repo-ssh-fields" class="hidden">
              <div class="repo-cred-section-title">SSH Credentials</div>
              <div class="repo-cred-fields">
                <label class="repo-form-label" for="repoPrivateKeyInput">Private key</label>
                <textarea id="repoPrivateKeyInput" placeholder="-----BEGIN OPENSSH PRIVATE KEY-----&#10;..." rows="5"></textarea>
                <label class="repo-form-label" for="repoPassphraseInput">Passphrase</label>
                <input type="password" id="repoPassphraseInput" placeholder="Optional" />
              </div>
            </div>
          </div>
          <div class="repo-form-actions">
            <button id="saveRepoBtn" class="primary">Save Repository</button>
            <button id="cancelRepoBtn">Cancel</button>
          </div>
          <div id="repo-form-error" class="repo-form-error"></div>
        </div>
      </div>
      <div id="repo-list"><div class="loading">Loading...</div></div>
      </div>
    </div>
    <div class="section collapsed" data-section="ai">
      <div class="section-header">
        <h2><span class="section-chevron">▸</span>AI Providers<span class="section-count"></span></h2>
        <span id="add-ai-toggle"></span>
      </div>
      <div class="section-body">
      <div id="add-ai-form" class="hidden">
        <div class="repo-form">
          <div class="repo-form-title" id="ai-form-title">Add AI Provider</div>
          <div class="repo-form-grid">
            <div class="repo-form-row">
              <label class="repo-form-label" for="aiLabelInput">Label</label>
              <input type="text" id="aiLabelInput" placeholder="e.g. Local Ollama" />
              <div></div>
            </div>
            <div class="repo-form-row">
              <label class="repo-form-label" for="aiProviderTypeSelect">Provider</label>
              <select id="aiProviderTypeSelect">
                <option value="ollama">Ollama</option>
                <option value="openai">OpenAI</option>
                <option value="anthropic">Anthropic</option>
                <option value="azure_openai">Azure OpenAI</option>
                <option value="gemini">Gemini</option>
              </select>
              <div></div>
            </div>
            <div class="repo-form-row" id="aiEndpointRow">
              <label class="repo-form-label" for="aiEndpointInput">Endpoint URL</label>
              <input type="text" id="aiEndpointInput" placeholder="http://localhost:11434" />
              <div></div>
            </div>
            <div class="repo-form-row">
              <label class="repo-form-label" for="aiApiKeyInput">API Key</label>
              <input type="password" id="aiApiKeyInput" placeholder="Optional" />
              <div></div>
            </div>
            <div class="repo-form-row">
              <label class="repo-form-label" for="aiDefaultModelInput">Default Model</label>
              <input type="text" id="aiDefaultModelInput" placeholder="Optional (e.g. llama3)" />
              <div></div>
            </div>
          </div>
          <div class="repo-form-actions">
            <button id="saveAiBtn" class="primary">Save Provider</button>
            <button id="cancelAiBtn">Cancel</button>
          </div>
          <div id="ai-form-error" class="repo-form-error"></div>
        </div>
      </div>
      <div id="ai-list"><div class="loading">Loading...</div></div>
      </div>
    </div>
    <div class="section collapsed" data-section="nodes">
      <div class="section-header"><h2><span class="section-chevron">▸</span>Enrolled Nodes<span class="section-count"></span></h2></div>
      <div class="section-body">
      <div id="node-list"><div class="loading">Loading...</div></div>
      </div>
    </div>
  `;

  app.querySelector("#backBtn").addEventListener("click", () => {
    navigate(`#/tenants/${tenantId}/projects`);
  });

  await Promise.all([
    loadNodes(app, tenantId, projectId),
    loadRepositories(app, tenantId, projectId),
    loadAiProviders(app, tenantId, projectId),
  ]);

  setupSectionCollapse(app, projectId);
  restoreSectionState(app, projectId);
}

// --- Collapsible sections ---

function setupSectionCollapse(app, projectId) {
  app.querySelectorAll(".section[data-section]").forEach((section) => {
    const header = section.querySelector(".section-header");
    const body = section.querySelector(".section-body");
    if (!header || !body) return;

    // Set initial max-height for expanded sections
    if (!section.classList.contains("collapsed")) {
      body.style.maxHeight = body.scrollHeight + "px";
    }

    header.addEventListener("click", (e) => {
      // Don't toggle if clicking on buttons inside the header
      if (e.target.closest("button")) return;

      const isCollapsing = !section.classList.contains("collapsed");

      if (isCollapsing) {
        // Cancel any open form before collapsing
        const cancelBtn = section.querySelector("#cancelRepoBtn, #cancelAiBtn");
        if (cancelBtn && !section.querySelector("#add-repo-form.hidden, #add-ai-form.hidden")) {
          // Check if the form is actually visible
          const repoForm = section.querySelector("#add-repo-form");
          const aiForm = section.querySelector("#add-ai-form");
          if ((repoForm && !repoForm.classList.contains("hidden")) ||
              (aiForm && !aiForm.classList.contains("hidden"))) {
            cancelBtn.click();
          }
        }
        // Set explicit height before collapsing for smooth transition
        body.style.maxHeight = body.scrollHeight + "px";
        // Force reflow
        body.offsetHeight;
        body.style.maxHeight = "0";
        section.classList.add("collapsed");
      } else {
        section.classList.remove("collapsed");
        body.style.maxHeight = body.scrollHeight + "px";
        // After transition, allow content to grow naturally
        const onEnd = () => {
          if (!section.classList.contains("collapsed")) {
            body.style.maxHeight = body.scrollHeight + "px";
          }
          body.removeEventListener("transitionend", onEnd);
        };
        body.addEventListener("transitionend", onEnd);
      }

      // Update chevron
      const chevron = section.querySelector(".section-chevron");
      if (chevron) chevron.textContent = isCollapsing ? "▸" : "▾";

      saveSectionState(app, projectId);
    });
  });
}

function saveSectionState(app, projectId) {
  try {
    const state = {};
    app.querySelectorAll(".section[data-section]").forEach((section) => {
      state[section.dataset.section] = section.classList.contains("collapsed");
    });
    localStorage.setItem(`orthanc-sections-${projectId}`, JSON.stringify(state));
  } catch (_) {
    // localStorage unavailable — silently ignore
  }
}

function restoreSectionState(app, projectId) {
  try {
    const raw = localStorage.getItem(`orthanc-sections-${projectId}`);
    if (!raw) return; // No saved state — keep default (all collapsed)
    const state = JSON.parse(raw);
    app.querySelectorAll(".section[data-section]").forEach((section) => {
      const key = section.dataset.section;
      if (state[key] === false) {
        // Expand sections that were saved as expanded (no animation on load)
        section.classList.remove("collapsed");
        const body = section.querySelector(".section-body");
        if (body) body.style.maxHeight = body.scrollHeight + "px";
        const chevron = section.querySelector(".section-chevron");
        if (chevron) chevron.textContent = "▾";
      }
    });
  } catch (_) {
    // localStorage unavailable or corrupted — keep default (all collapsed)
  }
}

function updateSectionCount(app, sectionKey, count) {
  const section = app.querySelector(`.section[data-section="${sectionKey}"]`);
  if (!section) return;
  const countEl = section.querySelector(".section-count");
  if (countEl) countEl.textContent = ` (${count})`;

  // Update max-height if section is expanded (content may have changed)
  if (!section.classList.contains("collapsed")) {
    const body = section.querySelector(".section-body");
    if (body) body.style.maxHeight = body.scrollHeight + "px";
  }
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
    updateSectionCount(app, "nodes", nodes.length);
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
        <div class="token-form-section-label">Reserved resources (optional)</div>
        <div class="form-inline token-resource-row">
          <input type="number" id="tokenCpuInput" placeholder="CPU cores (e.g. 2.5)" step="0.25" min="0" />
          <input type="number" id="tokenRamInput" placeholder="RAM (MB)" step="1" min="0" />
          <input type="number" id="tokenDiskInput" placeholder="Disk (MB)" step="1" min="0" />
        </div>
        <div class="form-inline">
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
        const requestedDiskStorageMb = diskRaw ? parseInt(diskRaw, 10) : null;

        try {
          const result = await api.createProjectEnrollmentToken(
            projectId,
            { label, requestedCpuCores, requestedRamMb, requestedDiskStorageMb },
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

// --- Git Repositories ---

async function loadRepositories(app, tenantId, projectId) {
  const listEl = app.querySelector("#repo-list");
  const toggleEl = app.querySelector("#add-repo-toggle");

  try {
    // Fetch tenant role for permission check
    const tenants = await api.listTenants();
    const tenant = tenants.find((t) => t.id === tenantId);
    const canManage =
      tenant && MANAGE_NODE_ROLES.has((tenant.role || "").toUpperCase());

    if (canManage) {
      toggleEl.innerHTML = `<button id="showAddRepoBtn" class="primary small">+ Add Repository</button>`;
      setupRepoForm(app, tenantId, projectId);
    }

    const repos = await api.listRepositories(projectId);
    updateSectionCount(app, "repos", repos.length);
    if (repos.length === 0) {
      listEl.innerHTML = `<div class="empty-state"><p>No git repositories configured.</p></div>`;
      return;
    }

    listEl.innerHTML = repos.map((r) => renderRepoCard(r, canManage)).join("");
    setupRepoActions(app, tenantId, projectId);
  } catch (e) {
    listEl.innerHTML = `<div class="error">${escapeHtml(e.message)}</div>`;
  }
}

function renderRepoCard(r, canManage) {
  const typeBadge =
    r.credential_type === "HTTPS"
      ? `<span class="badge badge-https">HTTPS</span>`
      : `<span class="badge badge-ssh">SSH</span>`;

  let credInfo = "";
  if (r.credential_type === "HTTPS" && r.username) {
    credInfo = `User: ${escapeHtml(r.username)} · Token: ********`;
  } else if (r.credential_type === "SSH" && r.ssh_key_fingerprint) {
    credInfo = `Key: ${escapeHtml(r.ssh_key_fingerprint)}`;
  }

  const actions = canManage
    ? `
      <button class="small edit-repo-btn" data-repo-id="${r.id}" data-label="${escapeAttr(r.label)}" data-url="${escapeAttr(r.repository_url)}" data-type="${r.credential_type}" data-username="${escapeAttr(r.username || "")}">Edit</button>
      <button class="small test-conn-btn" data-repo-id="${r.id}" title="Test connection">Test</button>
      <button class="small danger remove-repo-btn" data-repo-id="${r.id}" data-label="${escapeAttr(r.label)}">Remove</button>
    `
    : "";

  return `
    <div class="repo-card">
      <div class="repo-card-header">
        <div class="repo-card-info">
          <div class="repo-card-label">
            <span class="card-title">${escapeHtml(r.label)}</span>
            ${typeBadge}
          </div>
          <div class="repo-card-url">${escapeHtml(r.repository_url)}</div>
          ${credInfo ? `<div class="repo-card-cred">${credInfo}</div>` : ""}
        </div>
        <div class="repo-card-actions">${actions}</div>
      </div>
      <div class="repo-card-msg" data-msg-for="${r.id}"></div>
    </div>
  `;
}

function setupRepoForm(app, tenantId, projectId) {
  const form = app.querySelector("#add-repo-form");
  const showBtn = app.querySelector("#showAddRepoBtn");
  if (!showBtn) return;

  showBtn.addEventListener("click", () => {
    clearRepoForm(app);
    app.querySelector("#repo-form-title").textContent = "Add Repository";
    app.querySelector("#saveRepoBtn").textContent = "Save Repository";
    form.classList.remove("hidden");
    form.dataset.editId = "";
    showBtn.classList.add("hidden");
    app.querySelector("#repoLabelInput").focus();
  });

  // Credential type toggle
  app.querySelector("#repoCredTypeSelect").addEventListener("change", (e) => {
    toggleCredFields(app, e.target.value);
  });

  app.querySelector("#cancelRepoBtn").addEventListener("click", () => {
    form.classList.add("hidden");
    showBtn.classList.remove("hidden");
    clearRepoForm(app);
  });

  app.querySelector("#saveRepoBtn").addEventListener("click", async () => {
    const errEl = app.querySelector("#repo-form-error");
    errEl.textContent = "";

    const label = app.querySelector("#repoLabelInput").value.trim();
    const repoUrl = app.querySelector("#repoUrlInput").value.trim();
    const credType = app.querySelector("#repoCredTypeSelect").value;

    if (!label || !repoUrl) {
      errEl.textContent = "Label and URL are required";
      return;
    }

    const data = {
      label,
      repository_url: repoUrl,
      credential_type: credType,
    };

    if (credType === "HTTPS") {
      data.username = app.querySelector("#repoUsernameInput").value.trim();
      data.token = app.querySelector("#repoTokenInput").value;
    } else {
      data.private_key = app.querySelector("#repoPrivateKeyInput").value;
      data.passphrase =
        app.querySelector("#repoPassphraseInput").value || null;
    }

    try {
      const editId = form.dataset.editId;
      if (editId) {
        await api.updateRepository(projectId, editId, data);
      } else {
        await api.addRepository(projectId, data);
      }
      form.classList.add("hidden");
      showBtn.classList.remove("hidden");
      clearRepoForm(app);
      await loadRepositories(app, tenantId, projectId);
    } catch (e) {
      errEl.textContent = e.message;
    }
  });
}

function setupRepoActions(app, tenantId, projectId) {
  // Edit buttons
  app.querySelectorAll(".edit-repo-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      const form = app.querySelector("#add-repo-form");
      const showBtn = app.querySelector("#showAddRepoBtn");
      form.dataset.editId = btn.dataset.repoId;
      app.querySelector("#repo-form-title").textContent = "Edit Repository";
      app.querySelector("#saveRepoBtn").textContent = "Update Repository";
      app.querySelector("#repoLabelInput").value = btn.dataset.label;
      app.querySelector("#repoUrlInput").value = btn.dataset.url;
      app.querySelector("#repoCredTypeSelect").value = btn.dataset.type;
      toggleCredFields(app, btn.dataset.type);
      if (btn.dataset.type === "HTTPS") {
        app.querySelector("#repoUsernameInput").value =
          btn.dataset.username || "";
        const tokenInput = app.querySelector("#repoTokenInput");
        tokenInput.value = "";
        tokenInput.placeholder = "Leave blank to keep current";
      } else {
        const keyInput = app.querySelector("#repoPrivateKeyInput");
        keyInput.value = "";
        keyInput.placeholder = "Leave blank to keep current";
        app.querySelector("#repoPassphraseInput").value = "";
        app.querySelector("#repoPassphraseInput").placeholder = "Leave blank to keep current";
      }
      form.classList.remove("hidden");
      if (showBtn) showBtn.classList.add("hidden");
      app.querySelector("#repoLabelInput").focus();
    });
  });

  // Test connection buttons
  app.querySelectorAll(".test-conn-btn").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const repoId = btn.dataset.repoId;
      const msgEl = app.querySelector(`[data-msg-for="${repoId}"]`);
      msgEl.textContent = "Testing...";
      msgEl.className = "repo-card-msg";
      try {
        const result = await api.testRepositoryConnection(projectId, repoId);
        if (result.success) {
          msgEl.textContent = result.message;
          msgEl.className = "repo-card-msg success-msg";
        } else {
          msgEl.textContent = result.message;
          msgEl.className = "repo-card-msg error";
        }
      } catch (e) {
        msgEl.textContent = e.message;
        msgEl.className = "repo-card-msg error";
      }
      setTimeout(() => {
        msgEl.textContent = "";
        msgEl.className = "repo-card-msg";
      }, 5000);
    });
  });

  // Remove buttons
  app.querySelectorAll(".remove-repo-btn").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const repoId = btn.dataset.repoId;
      const label = btn.dataset.label;
      if (!confirm(`Remove repository "${label}"? This cannot be undone.`))
        return;
      try {
        await api.removeRepository(projectId, repoId);
        await loadRepositories(app, tenantId, projectId);
      } catch (e) {
        const msgEl = app.querySelector(`[data-msg-for="${repoId}"]`);
        if (msgEl) {
          msgEl.textContent = e.message;
          msgEl.className = "repo-card-msg error";
        }
      }
    });
  });
}

function toggleCredFields(app, credType) {
  const httpsFields = app.querySelector("#repo-https-fields");
  const sshFields = app.querySelector("#repo-ssh-fields");
  if (credType === "HTTPS") {
    httpsFields.classList.remove("hidden");
    sshFields.classList.add("hidden");
  } else {
    httpsFields.classList.add("hidden");
    sshFields.classList.remove("hidden");
  }
}

function clearRepoForm(app) {
  app.querySelector("#repoLabelInput").value = "";
  app.querySelector("#repoUrlInput").value = "";
  app.querySelector("#repoCredTypeSelect").value = "HTTPS";
  app.querySelector("#repoUsernameInput").value = "";
  app.querySelector("#repoTokenInput").value = "";
  app.querySelector("#repoTokenInput").placeholder = "ghp_... or glpat-...";
  app.querySelector("#repoPrivateKeyInput").value = "";
  app.querySelector("#repoPrivateKeyInput").placeholder = "-----BEGIN OPENSSH PRIVATE KEY-----\n...";
  app.querySelector("#repoPassphraseInput").value = "";
  app.querySelector("#repoPassphraseInput").placeholder = "Optional";
  app.querySelector("#repo-form-error").textContent = "";
  toggleCredFields(app, "HTTPS");
}

// --- AI Providers ---

async function loadAiProviders(app, tenantId, projectId) {
  const listEl = app.querySelector("#ai-list");
  const toggleEl = app.querySelector("#add-ai-toggle");

  try {
    const tenants = await api.listTenants();
    const tenant = tenants.find((t) => t.id === tenantId);
    const canManage =
      tenant && MANAGE_NODE_ROLES.has((tenant.role || "").toUpperCase());

    if (canManage) {
      toggleEl.innerHTML = `<button id="showAddAiBtn" class="primary small">+ Add AI Provider</button>`;
      setupAiForm(app, tenantId, projectId);
    }

    const providers = await api.listAiProviders(projectId);
    updateSectionCount(app, "ai", providers.length);
    if (providers.length === 0) {
      listEl.innerHTML = `<div class="empty-state"><p>No AI providers configured.</p></div>`;
      return;
    }

    listEl.innerHTML = providers.map((p) => renderAiCard(p, canManage)).join("");
    setupAiActions(app, tenantId, projectId);
  } catch (e) {
    listEl.innerHTML = `<div class="error">${escapeHtml(e.message)}</div>`;
  }
}

function renderAiCard(p, canManage) {
  const badgeClass = p.provider_type === "ollama" ? "active" : p.provider_type === "anthropic" ? "ssh" : "https";
  const typeBadge = `<span class="badge badge-${badgeClass}">${escapeHtml(p.provider_type)}</span>`;

  let credInfo = p.has_api_key ? "Key: configured" : "No API key";
  let modelInfo = p.default_model ? ` · Model: ${escapeHtml(p.default_model)}` : "";

  const actions = canManage
    ? `
      <button class="small edit-ai-btn" data-ai-id="${p.id}" data-label="${escapeAttr(p.label)}" data-url="${escapeAttr(p.endpoint_url)}" data-type="${escapeAttr(p.provider_type)}" data-model="${escapeAttr(p.default_model || "")}">Edit</button>
      <button class="small test-ai-btn" data-ai-id="${p.id}" title="Test connection">Test</button>
      <button class="small fetch-models-btn" data-ai-id="${p.id}" title="Fetch available models">Models</button>
      <button class="small danger remove-ai-btn" data-ai-id="${p.id}" data-label="${escapeAttr(p.label)}">Remove</button>
    `
    : "";

  return `
    <div class="repo-card">
      <div class="repo-card-header">
        <div class="repo-card-info">
          <div class="repo-card-label">
            <span class="card-title">${escapeHtml(p.label)}</span>
            ${typeBadge}
          </div>
          ${AI_PROVIDER_CONFIG[p.provider_type]?.showUrl !== false ? `<div class="repo-card-url">${escapeHtml(p.endpoint_url)}</div>` : ""}
          <div class="repo-card-cred">${credInfo}${modelInfo}</div>
        </div>
        <div class="repo-card-actions">${actions}</div>
      </div>
      <div class="repo-card-msg" data-ai-msg-for="${p.id}"></div>
      <div class="ai-model-select hidden" data-ai-model-for="${p.id}"></div>
    </div>
  `;
}

const AI_PROVIDER_CONFIG = {
  ollama: { showUrl: true, urlPlaceholder: "http://localhost:11434", defaultUrl: "", keyLabel: "API Key (optional)", keyPlaceholder: "Optional", keyRequired: false },
  openai: { showUrl: false, urlPlaceholder: "", defaultUrl: "https://api.openai.com", keyLabel: "API Key", keyPlaceholder: "sk-...", keyRequired: true },
  anthropic: { showUrl: false, urlPlaceholder: "", defaultUrl: "https://api.anthropic.com", keyLabel: "API Key", keyPlaceholder: "sk-ant-...", keyRequired: true },
  azure_openai: { showUrl: true, urlPlaceholder: "https://{resource}.openai.azure.com", defaultUrl: "", keyLabel: "API Key", keyPlaceholder: "Your Azure API key", keyRequired: true },
  gemini: { showUrl: false, urlPlaceholder: "", defaultUrl: "https://generativelanguage.googleapis.com", keyLabel: "API Key", keyPlaceholder: "AIzaSy...", keyRequired: true },
};

function applyProviderFormConfig(app, providerType) {
  const config = AI_PROVIDER_CONFIG[providerType] || AI_PROVIDER_CONFIG.ollama;
  const urlRow = app.querySelector("#aiEndpointRow");
  const urlInput = app.querySelector("#aiEndpointInput");
  const keyInput = app.querySelector("#aiApiKeyInput");
  const keyLabel = app.querySelector('label[for="aiApiKeyInput"]');
  // URL field: show/hide and clear stale values from other provider types
  if (config.showUrl) {
    urlRow.style.display = "";
    urlInput.placeholder = config.urlPlaceholder;
    // Clear auto-filled cloud URLs when switching to a user-editable provider
    const cloudUrls = ["https://api.openai.com", "https://api.anthropic.com", "https://generativelanguage.googleapis.com"];
    if (cloudUrls.includes(urlInput.value)) urlInput.value = "";
  } else {
    urlRow.style.display = "none";
    urlInput.value = config.defaultUrl;
  }
  // API key field: update label and placeholder
  if (keyLabel) keyLabel.textContent = config.keyLabel;
  if (keyInput && keyInput.placeholder !== "Leave blank to keep current") {
    keyInput.placeholder = config.keyPlaceholder;
  }
}

function setupAiForm(app, tenantId, projectId) {
  const form = app.querySelector("#add-ai-form");
  const showBtn = app.querySelector("#showAddAiBtn");
  if (!showBtn) return;

  showBtn.addEventListener("click", () => {
    clearAiForm(app);
    app.querySelector("#ai-form-title").textContent = "Add AI Provider";
    app.querySelector("#saveAiBtn").textContent = "Save Provider";
    form.classList.remove("hidden");
    form.dataset.editId = "";
    showBtn.classList.add("hidden");
    applyProviderFormConfig(app, "ollama");
    app.querySelector("#aiLabelInput").focus();
  });

  // Adaptive form: show/hide fields based on provider type
  app.querySelector("#aiProviderTypeSelect").addEventListener("change", (e) => {
    applyProviderFormConfig(app, e.target.value);
  });

  app.querySelector("#cancelAiBtn").addEventListener("click", () => {
    form.classList.add("hidden");
    showBtn.classList.remove("hidden");
    clearAiForm(app);
  });

  app.querySelector("#saveAiBtn").addEventListener("click", async () => {
    const errEl = app.querySelector("#ai-form-error");
    errEl.textContent = "";

    const label = app.querySelector("#aiLabelInput").value.trim();
    const providerType = app.querySelector("#aiProviderTypeSelect").value;
    const config = AI_PROVIDER_CONFIG[providerType] || AI_PROVIDER_CONFIG.ollama;
    const endpointUrl = config.showUrl
      ? app.querySelector("#aiEndpointInput").value.trim()
      : config.defaultUrl;
    const apiKey = app.querySelector("#aiApiKeyInput").value;
    const defaultModel = app.querySelector("#aiDefaultModelInput").value.trim();

    if (!label) {
      errEl.textContent = "Label is required";
      return;
    }
    if (config.showUrl && !endpointUrl) {
      errEl.textContent = "Endpoint URL is required for this provider";
      return;
    }

    const editId = form.dataset.editId;
    try {
      if (editId) {
        const data = {
          label,
          endpoint_url: endpointUrl,
          default_model: defaultModel || null,
        };
        if (apiKey) data.api_key = apiKey;
        await api.updateAiProvider(projectId, editId, data);
      } else {
        const data = {
          label,
          provider_type: providerType,
          endpoint_url: endpointUrl,
          default_model: defaultModel || null,
        };
        if (apiKey) data.api_key = apiKey;
        await api.addAiProvider(projectId, data);
      }
      form.classList.add("hidden");
      showBtn.classList.remove("hidden");
      clearAiForm(app);
      await loadAiProviders(app, tenantId, projectId);
    } catch (e) {
      errEl.textContent = e.message;
    }
  });
}

function setupAiActions(app, tenantId, projectId) {
  // Edit buttons
  app.querySelectorAll(".edit-ai-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      const form = app.querySelector("#add-ai-form");
      const showBtn = app.querySelector("#showAddAiBtn");
      form.dataset.editId = btn.dataset.aiId;
      app.querySelector("#ai-form-title").textContent = "Edit AI Provider";
      app.querySelector("#saveAiBtn").textContent = "Update Provider";
      app.querySelector("#aiLabelInput").value = btn.dataset.label;
      app.querySelector("#aiEndpointInput").value = btn.dataset.url;
      app.querySelector("#aiProviderTypeSelect").value = btn.dataset.type;
      applyProviderFormConfig(app, btn.dataset.type);
      app.querySelector("#aiApiKeyInput").value = "";
      app.querySelector("#aiApiKeyInput").placeholder = "Leave blank to keep current";
      app.querySelector("#aiDefaultModelInput").value = btn.dataset.model || "";
      form.classList.remove("hidden");
      if (showBtn) showBtn.classList.add("hidden");
      app.querySelector("#aiLabelInput").focus();
    });
  });

  // Test connection buttons
  app.querySelectorAll(".test-ai-btn").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const aiId = btn.dataset.aiId;
      const msgEl = app.querySelector(`[data-ai-msg-for="${aiId}"]`);
      msgEl.textContent = "Testing...";
      msgEl.className = "repo-card-msg";
      try {
        const result = await api.testAiProviderConnection(projectId, aiId);
        if (result.success) {
          const modelCount = result.models ? result.models.length : 0;
          msgEl.textContent = `${result.message}`;
          msgEl.className = "repo-card-msg success-msg";
        } else {
          msgEl.textContent = result.message;
          msgEl.className = "repo-card-msg error";
        }
      } catch (e) {
        msgEl.textContent = e.message;
        msgEl.className = "repo-card-msg error";
      }
      setTimeout(() => {
        msgEl.textContent = "";
        msgEl.className = "repo-card-msg";
      }, 5000);
    });
  });

  // Fetch models buttons
  app.querySelectorAll(".fetch-models-btn").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const aiId = btn.dataset.aiId;
      const msgEl = app.querySelector(`[data-ai-msg-for="${aiId}"]`);
      const selectEl = app.querySelector(`[data-ai-model-for="${aiId}"]`);
      msgEl.textContent = "Fetching models...";
      msgEl.className = "repo-card-msg";
      try {
        const result = await api.fetchAiProviderModels(projectId, aiId);
        if (result.models && result.models.length > 0) {
          msgEl.textContent = "";
          msgEl.className = "repo-card-msg";
          // Show model selector dropdown
          const currentModel = btn.closest(".repo-card").querySelector(".repo-card-cred")?.textContent?.match(/Model: (.+)/)?.[1] || "";
          selectEl.innerHTML = `
            <select class="ai-model-dropdown" data-ai-id="${aiId}">
              <option value="">-- Select a model --</option>
              ${result.models.map((m) => `<option value="${escapeAttr(m)}" ${m === currentModel ? "selected" : ""}>${escapeHtml(m)}</option>`).join("")}
            </select>
          `;
          selectEl.classList.remove("hidden");
          // On change, update default model
          selectEl.querySelector("select").addEventListener("change", async (e) => {
            const model = e.target.value;
            try {
              await api.updateAiProvider(projectId, aiId, { default_model: model || null });
              await loadAiProviders(app, tenantId, projectId);
            } catch (err) {
              msgEl.textContent = err.message;
              msgEl.className = "repo-card-msg error";
            }
          });
        } else {
          msgEl.textContent = "No models available — pull a model on the provider first.";
          msgEl.className = "repo-card-msg error";
          setTimeout(() => {
            msgEl.textContent = "";
            msgEl.className = "repo-card-msg";
          }, 5000);
        }
      } catch (e) {
        msgEl.textContent = e.message;
        msgEl.className = "repo-card-msg error";
        setTimeout(() => {
          msgEl.textContent = "";
          msgEl.className = "repo-card-msg";
        }, 5000);
      }
    });
  });

  // Remove buttons
  app.querySelectorAll(".remove-ai-btn").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const aiId = btn.dataset.aiId;
      const label = btn.dataset.label;
      if (!confirm(`Remove AI provider "${label}"? This cannot be undone.`))
        return;
      try {
        await api.removeAiProvider(projectId, aiId);
        await loadAiProviders(app, tenantId, projectId);
      } catch (e) {
        const msgEl = app.querySelector(`[data-ai-msg-for="${aiId}"]`);
        if (msgEl) {
          msgEl.textContent = e.message;
          msgEl.className = "repo-card-msg error";
        }
      }
    });
  });
}

function clearAiForm(app) {
  app.querySelector("#aiLabelInput").value = "";
  app.querySelector("#aiProviderTypeSelect").value = "ollama";
  app.querySelector("#aiEndpointInput").value = "";
  app.querySelector("#aiApiKeyInput").value = "";
  app.querySelector("#aiApiKeyInput").placeholder = "Optional";
  app.querySelector("#aiDefaultModelInput").value = "";
  app.querySelector("#ai-form-error").textContent = "";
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

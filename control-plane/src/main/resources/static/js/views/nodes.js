// Nodes view — enrolled nodes for a project

import * as api from "../api.js";
import { navigate } from "../router.js";

// Roles that can manage nodes (create tokens, unenroll)
const MANAGE_NODE_ROLES = new Set(["OWNER", "ADMIN"]);

const PERM_CATEGORY_COLORS = {
  channel: { bg: "#dbeafe", fg: "#1e40af" },
  git: { bg: "#dcfce7", fg: "#166534" },
  file_io: { bg: "#fef3c7", fg: "#92400e" },
  operational: { bg: "#f3e8ff", fg: "#6b21a8" },
  spawn: { bg: "#ccfbf1", fg: "#115e59" },
  authority: { bg: "#fee2e2", fg: "#991b1b" },
  _default: { bg: "#f3f4f6", fg: "#374151" },
};

export async function renderNodes(app, params) {
  const tenantId = params.tenantId;
  const projectId = params.projectId;

  app.innerHTML = `
    <div class="toolbar">
      <div>
        <button id="backBtn">&larr; Back to chat</button>
      </div>
      <div id="project-header"><h1>Enrolled Nodes</h1></div>
      <div></div>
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
      </div>
      <div class="section-body">
      <div class="ai-subsection collapsed" data-subsection="credentials">
        <div class="ai-subsection-header">
          <h3><span class="subsection-chevron">▸</span>Credentials <span id="cred-count"></span></h3>
          <span id="add-cred-toggle"></span>
        </div>
        <div class="ai-subsection-body">
        <div id="add-cred-form" class="hidden">
          <div class="repo-form">
            <div class="repo-form-title" id="cred-form-title">Add Credential</div>
            <div class="repo-form-grid">
              <div class="repo-form-row">
                <label class="repo-form-label" for="credLabelInput">Label</label>
                <input type="text" id="credLabelInput" placeholder="e.g. My OpenAI Key" />
                <div></div>
              </div>
              <div class="repo-form-row">
                <label class="repo-form-label" for="credProviderTypeSelect">Provider Type</label>
                <select id="credProviderTypeSelect">
                  <option value="ollama">Ollama</option>
                  <option value="openai">OpenAI</option>
                  <option value="anthropic">Anthropic</option>
                  <option value="azure_openai">Azure OpenAI</option>
                  <option value="gemini">Gemini</option>
                  <option value="openai_compatible">OpenAI Compatible</option>
                </select>
                <div></div>
              </div>
              <div class="repo-form-row" id="credEndpointRow">
                <label class="repo-form-label" for="credEndpointInput">Endpoint URL</label>
                <input type="text" id="credEndpointInput" placeholder="http://localhost:11434" />
                <div></div>
              </div>
              <div class="repo-form-row">
                <label class="repo-form-label" for="credApiKeyInput">API Key</label>
                <input type="password" id="credApiKeyInput" placeholder="Optional" />
                <div></div>
              </div>
            </div>
            <div class="repo-form-actions">
              <button id="saveCredBtn" class="primary">Save Credential</button>
              <button id="cancelCredBtn">Cancel</button>
            </div>
            <div id="cred-form-error" class="repo-form-error"></div>
          </div>
        </div>
        <div id="cred-list"></div>
        </div>
      </div>
      <div class="ai-subsection collapsed" data-subsection="roles">
        <div class="ai-subsection-header">
          <h3><span class="subsection-chevron">▸</span>Roles <span id="role-count"></span></h3>
          <span id="add-role-toggle"></span>
        </div>
        <div class="ai-subsection-body">
        <div id="add-role-form" class="hidden">
          <div class="repo-form">
            <div class="repo-form-title" id="role-form-title">Add Role</div>
            <div class="repo-form-grid">
              <div class="repo-form-row">
                <label class="repo-form-label" for="roleLabelInput">Label</label>
                <input type="text" id="roleLabelInput" placeholder="e.g. Architect, Developer" maxlength="100" />
                <div></div>
              </div>
            </div>
            <div style="margin: 8px 0;">
              <label class="repo-form-label" for="roleContextInput">Default Context <span style="font-weight:normal;color:#888;">(optional)</span></label>
              <textarea id="roleContextInput" placeholder="Describe the agent's persona and purpose..." rows="3" maxlength="5000" style="width:100%;resize:vertical;padding:8px;box-sizing:border-box;"></textarea>
            </div>
            <div id="spawnTargetsContainer" class="hidden" style="margin: 8px 0;">
              <label class="repo-form-label">Can Spawn <span style="font-weight:normal;color:#888;">(optional)</span></label>
              <div id="spawnTargetCheckboxes" style="display:flex;flex-wrap:wrap;gap:6px;margin-top:4px;"></div>
            </div>
            <div id="permissionsContainer" class="hidden" style="margin: 8px 0;">
              <label class="repo-form-label">Permissions <span style="font-weight:normal;color:#888;">(optional)</span></label>
              <div id="permissionCheckboxes" style="margin-top:4px;"></div>
            </div>
            <div class="repo-form-actions">
              <button id="saveRoleBtn" class="primary">Save Role</button>
              <button id="cancelRoleBtn">Cancel</button>
            </div>
            <div id="role-form-error" class="repo-form-error"></div>
          </div>
        </div>
        <div id="role-list"></div>
        </div>
      </div>
      <div class="ai-subsection collapsed" data-subsection="agents">
        <div class="ai-subsection-header">
          <h3><span class="subsection-chevron">▸</span>Agents <span id="agent-count"></span></h3>
        </div>
        <div class="ai-subsection-body">
        <div id="agent-list"></div>
        </div>
      </div>
      <div class="ai-subsection">
        <div class="ai-subsection-header">
          <h3>Provider Configurations <span id="provider-count"></span></h3>
          <span id="add-ai-toggle"></span>
        </div>
        <div id="add-ai-form" class="hidden">
          <div class="repo-form">
            <div class="repo-form-title" id="ai-form-title">Add AI Provider</div>
            <div class="repo-form-grid">
              <div class="repo-form-row">
                <label class="repo-form-label" for="aiLabelInput">Label</label>
                <input type="text" id="aiLabelInput" placeholder="e.g. Claude for coding" />
                <div></div>
              </div>
              <div class="repo-form-row">
                <label class="repo-form-label" for="aiCredentialSelect">Credential</label>
                <select id="aiCredentialSelect">
                  <option value="">-- Select a credential --</option>
                </select>
                <div></div>
              </div>
              <div id="aiNewCredFields" class="hidden">
                <div class="repo-form-row">
                  <label class="repo-form-label" for="aiNewCredLabelInput">Credential Label</label>
                  <input type="text" id="aiNewCredLabelInput" placeholder="e.g. My API Key" />
                  <div></div>
                </div>
                <div class="repo-form-row">
                  <label class="repo-form-label" for="aiNewCredTypeSelect">Provider Type</label>
                  <select id="aiNewCredTypeSelect">
                    <option value="ollama">Ollama</option>
                    <option value="openai">OpenAI</option>
                    <option value="anthropic">Anthropic</option>
                    <option value="azure_openai">Azure OpenAI</option>
                    <option value="gemini">Gemini</option>
                    <option value="openai_compatible">OpenAI Compatible</option>
                  </select>
                  <div></div>
                </div>
                <div class="repo-form-row" id="aiNewCredEndpointRow">
                  <label class="repo-form-label" for="aiNewCredEndpointInput">Endpoint URL</label>
                  <input type="text" id="aiNewCredEndpointInput" placeholder="http://localhost:11434" />
                  <div></div>
                </div>
                <div class="repo-form-row">
                  <label class="repo-form-label" for="aiNewCredApiKeyInput">API Key</label>
                  <input type="password" id="aiNewCredApiKeyInput" placeholder="Optional" />
                  <div></div>
                </div>
              </div>
              <div class="repo-form-row">
                <label class="repo-form-label" for="aiDefaultModelInput">Default Model</label>
                <div id="aiModelContainer">
                  <input type="text" id="aiDefaultModelInput" placeholder="Optional (e.g. llama3)" />
                </div>
                <div id="aiModelStatus"></div>
              </div>
            </div>
            <div id="aiRolePicker" style="margin: 8px 0;">
              <label class="repo-form-label">Roles <span style="font-weight:normal;color:#888;">(optional)</span></label>
              <div id="aiRoleCheckboxes" class="role-badge-list" style="margin-top:4px;"></div>
            </div>
            <div class="repo-form-actions">
              <button id="saveAiBtn" class="primary">Save Provider</button>
              <button id="cancelAiBtn">Cancel</button>
            </div>
            <div id="ai-form-error" class="repo-form-error"></div>
          </div>
        </div>
        <div id="ai-list"></div>
      </div>
      </div>
    </div>
    <div class="section collapsed" data-section="nodes">
      <div class="section-header">
        <h2><span class="section-chevron">▸</span>Enrolled Nodes<span class="section-count"></span></h2>
        <span id="create-token-toggle"></span>
      </div>
      <div class="section-body">
      <div id="node-list"><div class="loading">Loading...</div></div>
      </div>
    </div>
  `;

  app.querySelector("#backBtn").addEventListener("click", () => {
    navigate(`#/tenants/${tenantId}/projects/${projectId}`);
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

    // Allow expanded sections to size naturally
    if (!section.classList.contains("collapsed")) {
      body.style.maxHeight = "none";
    }

    header.addEventListener("click", (e) => {
      // Don't toggle if clicking on buttons inside the header
      if (e.target.closest("button")) return;

      const isCollapsing = !section.classList.contains("collapsed");

      if (isCollapsing) {
        // Cancel any open form before collapsing
        const cancelBtn = section.querySelector("#cancelRepoBtn, #cancelAiBtn, #cancelCredBtn, #cancelRoleBtn");
        if (cancelBtn) {
          const repoForm = section.querySelector("#add-repo-form");
          const aiForm = section.querySelector("#add-ai-form");
          const credForm = section.querySelector("#add-cred-form");
          const roleForm = section.querySelector("#add-role-form");
          if ((repoForm && !repoForm.classList.contains("hidden")) ||
              (aiForm && !aiForm.classList.contains("hidden")) ||
              (credForm && !credForm.classList.contains("hidden")) ||
              (roleForm && !roleForm.classList.contains("hidden"))) {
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
        // After transition, remove max-height so content can grow freely
        const onEnd = () => {
          if (!section.classList.contains("collapsed")) {
            body.style.maxHeight = "none";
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

  // Subsection collapse (e.g. Credentials within AI Providers)
  app.querySelectorAll(".ai-subsection[data-subsection]").forEach((sub) => {
    const header = sub.querySelector(".ai-subsection-header");
    const body = sub.querySelector(".ai-subsection-body");
    if (!header || !body) return;

    header.addEventListener("click", (e) => {
      if (e.target.closest("button")) return;

      const isCollapsing = !sub.classList.contains("collapsed");

      if (isCollapsing) {
        // Cancel any open form before collapsing
        const cancelBtn = sub.querySelector("#cancelCredBtn, #cancelRoleBtn");
        const openForm = sub.querySelector("#add-cred-form:not(.hidden), #add-role-form:not(.hidden)");
        if (cancelBtn && openForm) {
          cancelBtn.click();
        }
        sub.classList.add("collapsed");
      } else {
        sub.classList.remove("collapsed");
      }

      const chevron = sub.querySelector(".subsection-chevron");
      if (chevron) chevron.textContent = isCollapsing ? "▸" : "▾";

      // Parent section uses max-height:none when expanded, no recalc needed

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
    app.querySelectorAll(".ai-subsection[data-subsection]").forEach((sub) => {
      state["sub:" + sub.dataset.subsection] = sub.classList.contains("collapsed");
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
    // Restore subsections FIRST so their content is visible when
    // parent section scrollHeight is calculated below
    app.querySelectorAll(".ai-subsection[data-subsection]").forEach((sub) => {
      const key = "sub:" + sub.dataset.subsection;
      if (state[key] === false) {
        sub.classList.remove("collapsed");
        const chevron = sub.querySelector(".subsection-chevron");
        if (chevron) chevron.textContent = "▾";
      } else if (state[key] === true) {
        sub.classList.add("collapsed");
        const chevron = sub.querySelector(".subsection-chevron");
        if (chevron) chevron.textContent = "▸";
      }
    });
    app.querySelectorAll(".section[data-section]").forEach((section) => {
      const key = section.dataset.section;
      if (state[key] === false) {
        // Expand sections that were saved as expanded (no animation on load)
        section.classList.remove("collapsed");
        const body = section.querySelector(".section-body");
        if (body) body.style.maxHeight = "none";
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

  // Ensure expanded sections can fit their content
  if (!section.classList.contains("collapsed")) {
    const body = section.querySelector(".section-body");
    if (body) body.style.maxHeight = "none";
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

// --- AI Providers & Credentials ---

const AI_PROVIDER_CONFIG = {
  ollama: { showUrl: true, urlPlaceholder: "http://localhost:11434", defaultUrl: "", keyLabel: "API Key (optional)", keyPlaceholder: "Optional", keyRequired: false },
  openai: { showUrl: false, urlPlaceholder: "", defaultUrl: "https://api.openai.com", keyLabel: "API Key", keyPlaceholder: "sk-...", keyRequired: true },
  anthropic: { showUrl: false, urlPlaceholder: "", defaultUrl: "https://api.anthropic.com", keyLabel: "API Key", keyPlaceholder: "sk-ant-...", keyRequired: true },
  azure_openai: { showUrl: true, urlPlaceholder: "https://{resource}.openai.azure.com", defaultUrl: "", keyLabel: "API Key", keyPlaceholder: "Your Azure API key", keyRequired: true },
  gemini: { showUrl: false, urlPlaceholder: "", defaultUrl: "https://generativelanguage.googleapis.com", keyLabel: "API Key", keyPlaceholder: "AIzaSy...", keyRequired: true },
  openai_compatible: { showUrl: true, urlPlaceholder: "https://your-provider.example.com", defaultUrl: "", keyLabel: "API Key", keyPlaceholder: "Your API key", keyRequired: true },
};

function applyCredentialFormConfig(app, providerType, prefix = "cred") {
  const config = AI_PROVIDER_CONFIG[providerType] || AI_PROVIDER_CONFIG.ollama;
  const urlRow = app.querySelector(`#${prefix}EndpointRow`);
  const urlInput = app.querySelector(`#${prefix}EndpointInput`);
  const keyInput = app.querySelector(`#${prefix}ApiKeyInput`);
  const keyLabel = app.querySelector(`label[for="${prefix}ApiKeyInput"]`);
  if (config.showUrl) {
    urlRow.style.display = "";
    urlInput.placeholder = config.urlPlaceholder;
    const cloudUrls = ["https://api.openai.com", "https://api.anthropic.com", "https://generativelanguage.googleapis.com"];
    if (cloudUrls.includes(urlInput.value)) urlInput.value = "";
  } else {
    urlRow.style.display = "none";
    urlInput.value = config.defaultUrl;
  }
  if (keyLabel) keyLabel.textContent = config.keyLabel;
  if (keyInput && keyInput.placeholder !== "Leave blank to keep current") {
    keyInput.placeholder = config.keyPlaceholder;
  }
}

async function loadAiProviders(app, tenantId, projectId) {
  const credListEl = app.querySelector("#cred-list");
  const provListEl = app.querySelector("#ai-list");
  const credToggleEl = app.querySelector("#add-cred-toggle");
  const provToggleEl = app.querySelector("#add-ai-toggle");

  try {
    const tenants = await api.listTenants();
    const tenant = tenants.find((t) => t.id === tenantId);
    const canManage =
      tenant && MANAGE_NODE_ROLES.has((tenant.role || "").toUpperCase());

    // Load credentials
    const credentials = await api.listAiCredentials(projectId);
    const credCountEl = app.querySelector("#cred-count");
    if (credCountEl) credCountEl.textContent = `(${credentials.length})`;

    if (canManage) {
      credToggleEl.innerHTML = `<button id="showAddCredBtn" class="primary small">+ Add Credential</button>`;
      setupCredentialForm(app, tenantId, projectId);
    }

    if (credentials.length === 0) {
      credListEl.innerHTML = `<div class="empty-state"><p>No credentials configured. Add a credential to store API keys.</p></div>`;
    } else {
      credListEl.innerHTML = credentials.map((c) => renderCredentialCard(c, canManage)).join("");
      setupCredentialActions(app, tenantId, projectId);
    }

    // Fetch permission catalog for role rendering and forms
    const permissionCatalog = await api.fetchPermissions().catch(() => []);

    // Load roles
    const roleListEl = app.querySelector("#role-list");
    const roleToggleEl = app.querySelector("#add-role-toggle");
    const roles = await api.listAgentRoles(projectId);
    const roleCountEl = app.querySelector("#role-count");
    if (roleCountEl) roleCountEl.textContent = `(${roles.length})`;

    if (canManage) {
      roleToggleEl.innerHTML = `<button id="showAddRoleBtn" class="primary small">+ Add Role</button>`;
      setupRoleForm(app, tenantId, projectId, roles, permissionCatalog);
    }

    if (roles.length === 0) {
      roleListEl.innerHTML = `<div class="empty-state"><p>No roles defined. Add roles to describe agent personas.</p></div>`;
    } else {
      roleListEl.innerHTML = roles.map((r) => renderRoleCard(r, canManage, permissionCatalog)).join("");
      setupRoleActions(app, tenantId, projectId, roles, permissionCatalog);
    }

    // Load providers (needed by agents edit form)
    const providers = await api.listAiProviders(projectId);

    // Load agents
    const agentListEl = app.querySelector("#agent-list");
    const agents = await api.listAgents(projectId);
    const agentCountEl = app.querySelector("#agent-count");
    if (agentCountEl) agentCountEl.textContent = `(${agents.length})`;

    if (agents.length === 0) {
      agentListEl.innerHTML = `<div class="empty-state"><p>No agents yet. Create agents from the chat view.</p></div>`;
    } else {
      agentListEl.innerHTML = agents.map(a => renderAgentCard(a, canManage)).join("");
      if (canManage) setupAgentActions(app, tenantId, projectId, providers);
    }
    const provCountEl = app.querySelector("#provider-count");
    if (provCountEl) provCountEl.textContent = `(${providers.length})`;

    if (canManage) {
      provToggleEl.innerHTML = `<button id="showAddAiBtn" class="primary small">+ Add Provider</button>`;
      setupAiForm(app, tenantId, projectId, credentials, roles);
    }

    if (providers.length === 0) {
      provListEl.innerHTML = `<div class="empty-state"><p>No AI providers configured.</p></div>`;
    } else {
      provListEl.innerHTML = providers.map((p) => renderAiCard(p, canManage)).join("");
      setupAiActions(app, tenantId, projectId);
    }

    // Update section count + max-height after all DOM updates
    updateSectionCount(app, "ai", providers.length);
    // Ensure expanded AI section can fit async-loaded content
    const aiSection = app.querySelector('.section[data-section="ai"]');
    if (aiSection && !aiSection.classList.contains("collapsed")) {
      const aiBody = aiSection.querySelector(".section-body");
      if (aiBody) aiBody.style.maxHeight = "none";
    }
  } catch (e) {
    if (credListEl) credListEl.innerHTML = "";
    if (provListEl) provListEl.innerHTML = `<div class="error">${escapeHtml(e.message)}</div>`;
  }
}

// --- Credential rendering & actions ---

function renderCredentialCard(c, canManage) {
  const badgeClass = c.provider_type === "ollama" ? "active" : c.provider_type === "anthropic" ? "ssh" : "https";
  const typeBadge = `<span class="badge badge-${badgeClass}">${escapeHtml(c.provider_type)}</span>`;
  const keyStatus = c.has_api_key ? "Key configured" : "No API key";
  const providerInfo = c.provider_count > 0
    ? `${c.provider_count} provider${c.provider_count > 1 ? "s" : ""}`
    : "No providers";

  const actions = canManage
    ? `
      <button class="small edit-cred-btn" data-cred-id="${c.id}" data-label="${escapeAttr(c.label)}" data-type="${escapeAttr(c.provider_type)}" data-url="${escapeAttr(c.endpoint_url)}" data-has-key="${c.has_api_key}">Edit</button>
      <button class="small danger remove-cred-btn" data-cred-id="${c.id}" data-label="${escapeAttr(c.label)}">Remove</button>
    `
    : "";

  return `
    <div class="repo-card">
      <div class="repo-card-header">
        <div class="repo-card-info">
          <div class="repo-card-label">
            <span class="card-title">${escapeHtml(c.label)}</span>
            ${typeBadge}
          </div>
          ${AI_PROVIDER_CONFIG[c.provider_type]?.showUrl !== false ? `<div class="repo-card-url">${escapeHtml(c.endpoint_url)}</div>` : ""}
          <div class="repo-card-cred">${keyStatus} · ${providerInfo}</div>
        </div>
        <div class="repo-card-actions">${actions}</div>
      </div>
      <div class="repo-card-msg" data-cred-msg-for="${c.id}"></div>
    </div>
  `;
}

function setupCredentialForm(app, tenantId, projectId) {
  const form = app.querySelector("#add-cred-form");
  const showBtn = app.querySelector("#showAddCredBtn");
  if (!showBtn) return;

  showBtn.addEventListener("click", () => {
    // Expand the credentials subsection if collapsed
    const sub = form.closest(".ai-subsection");
    if (sub && sub.classList.contains("collapsed")) {
      sub.classList.remove("collapsed");
      const chevron = sub.querySelector(".subsection-chevron");
      if (chevron) chevron.textContent = "▾";
    }

    clearCredentialForm(app);
    app.querySelector("#cred-form-title").textContent = "Add Credential";
    app.querySelector("#saveCredBtn").textContent = "Save Credential";
    form.classList.remove("hidden");
    form.dataset.editId = "";
    showBtn.classList.add("hidden");
    applyCredentialFormConfig(app, "ollama");
    app.querySelector("#credLabelInput").focus();
  });

  app.querySelector("#credProviderTypeSelect").addEventListener("change", (e) => {
    applyCredentialFormConfig(app, e.target.value);
  });

  app.querySelector("#cancelCredBtn").addEventListener("click", () => {
    form.classList.add("hidden");
    showBtn.classList.remove("hidden");
    clearCredentialForm(app);
  });

  app.querySelector("#saveCredBtn").addEventListener("click", async () => {
    const errEl = app.querySelector("#cred-form-error");
    errEl.textContent = "";

    const label = app.querySelector("#credLabelInput").value.trim();
    const providerType = app.querySelector("#credProviderTypeSelect").value;
    const config = AI_PROVIDER_CONFIG[providerType] || AI_PROVIDER_CONFIG.ollama;
    const endpointUrl = config.showUrl
      ? app.querySelector("#credEndpointInput").value.trim()
      : config.defaultUrl;
    const apiKey = app.querySelector("#credApiKeyInput").value;

    if (!label) {
      errEl.textContent = "Label is required";
      return;
    }
    if (config.showUrl && !endpointUrl) {
      errEl.textContent = "Endpoint URL is required for this provider type";
      return;
    }

    const editId = form.dataset.editId;
    try {
      if (editId) {
        const data = { label, endpoint_url: endpointUrl };
        if (apiKey) data.api_key = apiKey;
        else if (apiKey === "") data.api_key = "";
        await api.updateAiCredential(projectId, editId, data);
      } else {
        const data = {
          label,
          provider_type: providerType,
          endpoint_url: endpointUrl,
        };
        if (apiKey) data.api_key = apiKey;
        await api.addAiCredential(projectId, data);
      }
      form.classList.add("hidden");
      showBtn.classList.remove("hidden");
      clearCredentialForm(app);
      await loadAiProviders(app, tenantId, projectId);
    } catch (e) {
      errEl.textContent = e.message;
    }
  });
}

function setupCredentialActions(app, tenantId, projectId) {
  // Edit buttons
  app.querySelectorAll(".edit-cred-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      const form = app.querySelector("#add-cred-form");
      const showBtn = app.querySelector("#showAddCredBtn");
      form.dataset.editId = btn.dataset.credId;
      app.querySelector("#cred-form-title").textContent = "Edit Credential";
      app.querySelector("#saveCredBtn").textContent = "Update Credential";
      app.querySelector("#credLabelInput").value = btn.dataset.label;
      // Provider type is read-only on edit (immutable after creation)
      const typeSelect = app.querySelector("#credProviderTypeSelect");
      typeSelect.value = btn.dataset.type;
      typeSelect.disabled = true;
      app.querySelector("#credEndpointInput").value = btn.dataset.url;
      applyCredentialFormConfig(app, btn.dataset.type);
      app.querySelector("#credApiKeyInput").value = "";
      app.querySelector("#credApiKeyInput").placeholder = "Leave blank to keep current";
      form.classList.remove("hidden");
      if (showBtn) showBtn.classList.add("hidden");
      app.querySelector("#credLabelInput").focus();
    });
  });

  // Remove buttons
  app.querySelectorAll(".remove-cred-btn").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const credId = btn.dataset.credId;
      const label = btn.dataset.label;
      if (!confirm(`Remove credential "${label}"? This cannot be undone.`))
        return;
      try {
        await api.removeAiCredential(projectId, credId);
        await loadAiProviders(app, tenantId, projectId);
      } catch (e) {
        const msgEl = app.querySelector(`[data-cred-msg-for="${credId}"]`);
        if (msgEl) {
          msgEl.textContent = e.message;
          msgEl.className = "repo-card-msg error";
        }
      }
    });
  });
}

function clearCredentialForm(app) {
  app.querySelector("#credLabelInput").value = "";
  const typeSelect = app.querySelector("#credProviderTypeSelect");
  typeSelect.value = "ollama";
  typeSelect.disabled = false;
  app.querySelector("#credEndpointInput").value = "";
  app.querySelector("#credApiKeyInput").value = "";
  app.querySelector("#credApiKeyInput").placeholder = "Optional";
  app.querySelector("#cred-form-error").textContent = "";
}

// --- Role rendering & actions ---

function renderRoleCard(r, canManage, permissionCatalog = []) {
  const contextPreview = r.default_context
    ? `<div class="role-context-preview" title="${escapeAttr(r.default_context)}">${escapeHtml(r.default_context)}</div>`
    : "";
  const providerInfo = r.provider_count > 0
    ? `${r.provider_count} provider${r.provider_count > 1 ? "s" : ""}`
    : "No providers";
  const spawnBadges = (r.spawn_targets || []).length > 0
    ? `<div class="role-spawn-targets" style="margin-top:4px;display:flex;flex-wrap:wrap;gap:4px;">
        <span style="font-size:11px;color:#888;">Spawns:</span>
        ${r.spawn_targets.map(t => `<span class="badge badge-role">${escapeHtml(t.label)}</span>`).join("")}
      </div>`
    : "";
  const spawnDataAttr = (r.spawn_targets || []).map(t => t.id).join(",");

  // Permission badges
  const permMap = new Map(permissionCatalog.map(p => [p.id, p]));
  const perms = r.permissions || [];
  const permBadges = perms.length > 0
    ? `<div style="margin-top:4px;display:flex;flex-wrap:wrap;gap:3px;align-items:center;">
        <span style="font-size:11px;color:#888;">Permissions:</span>
        ${perms.map(pid => {
          const p = permMap.get(pid);
          const cat = p ? p.category : "operational";
          const colors = PERM_CATEGORY_COLORS[cat] || PERM_CATEGORY_COLORS._default;
          const label = p ? p.label : pid;
          const desc = p ? p.description : pid;
          return `<span style="font-size:10px;padding:1px 6px;border-radius:4px;background:${colors.bg};color:${colors.fg};" title="${escapeAttr(desc)}">${escapeHtml(label)}</span>`;
        }).join("")}
      </div>`
    : `<div style="margin-top:4px;font-size:11px;color:#aaa;">No permissions</div>`;
  const permDataAttr = perms.join(",");

  const actions = canManage
    ? `
      <button class="small edit-role-btn" data-role-id="${r.id}" data-label="${escapeAttr(r.label)}" data-context="${escapeAttr(r.default_context || "")}" data-spawn-targets="${spawnDataAttr}" data-permissions="${permDataAttr}">Edit</button>
      <button class="small danger remove-role-btn" data-role-id="${r.id}" data-label="${escapeAttr(r.label)}" data-provider-count="${r.provider_count}">Remove</button>
    `
    : "";

  return `
    <div class="repo-card">
      <div class="repo-card-header">
        <div class="repo-card-info">
          <div class="repo-card-label">
            <span class="card-title">${escapeHtml(r.label)}</span>
            <span class="badge badge-viewer">${providerInfo}</span>
          </div>
          ${contextPreview}
          ${spawnBadges}
          ${permBadges}
        </div>
        <div class="repo-card-actions">${actions}</div>
      </div>
      <div class="repo-card-msg" data-role-msg-for="${r.id}"></div>
    </div>
  `;
}

function populateSpawnTargetCheckboxes(app, roles, excludeId) {
  const container = app.querySelector("#spawnTargetCheckboxes");
  const wrapper = app.querySelector("#spawnTargetsContainer");
  const otherRoles = roles.filter(r => r.id !== excludeId);
  if (otherRoles.length === 0) {
    wrapper.classList.add("hidden");
    container.innerHTML = "";
    return;
  }
  wrapper.classList.remove("hidden");
  container.innerHTML = otherRoles.map(r => `
    <label style="display:inline-flex;align-items:center;gap:3px;font-size:12px;cursor:pointer;">
      <input type="checkbox" class="spawn-target-cb" value="${r.id}" /> ${escapeHtml(r.label)}
    </label>
  `).join("");
}

function getSelectedSpawnTargetIds(app) {
  return Array.from(app.querySelectorAll(".spawn-target-cb:checked")).map(cb => cb.value);
}

function populatePermissionCheckboxes(app, allPermissions, selectedIds = []) {
  const container = app.querySelector("#permissionCheckboxes");
  const wrapper = app.querySelector("#permissionsContainer");
  if (!container || !wrapper) return;
  if (!allPermissions || allPermissions.length === 0) {
    wrapper.classList.add("hidden");
    return;
  }

  wrapper.classList.remove("hidden");

  // Group by category
  const groups = {};
  for (const p of allPermissions) {
    if (!groups[p.category]) groups[p.category] = [];
    groups[p.category].push(p);
  }

  const categoryOrder = ["channel", "git", "file_io", "operational", "spawn", "authority"];
  const categoryLabels = { channel: "Channel", git: "Git", file_io: "File I/O", operational: "Operational", spawn: "Spawn", authority: "Authority" };

  container.innerHTML = categoryOrder
    .filter(cat => groups[cat])
    .map(cat => {
      const colors = PERM_CATEGORY_COLORS[cat] || PERM_CATEGORY_COLORS._default;
      return `
      <div style="margin-bottom:6px;">
        <div style="font-size:11px;font-weight:600;color:${colors.fg};margin-bottom:2px;">${categoryLabels[cat] || cat}</div>
        <div style="display:flex;flex-wrap:wrap;gap:4px;">
          ${groups[cat].map(p => `
            <label style="display:inline-flex;align-items:center;gap:3px;font-size:11px;cursor:pointer;" title="${escapeAttr(p.description)}">
              <input type="checkbox" class="perm-check" value="${p.id}" ${selectedIds.includes(p.id) ? "checked" : ""} />
              ${escapeHtml(p.label)}
            </label>
          `).join("")}
        </div>
      </div>`;
    }).join("");
}

function getSelectedPermissionIds(app) {
  return Array.from(app.querySelectorAll(".perm-check:checked")).map(cb => cb.value);
}

function setupRoleForm(app, tenantId, projectId, roles, permissionCatalog = []) {
  const form = app.querySelector("#add-role-form");
  const showBtn = app.querySelector("#showAddRoleBtn");
  if (!showBtn) return;

  showBtn.addEventListener("click", () => {
    // Expand the roles subsection if collapsed
    const sub = form.closest(".ai-subsection");
    if (sub && sub.classList.contains("collapsed")) {
      sub.classList.remove("collapsed");
      const chevron = sub.querySelector(".subsection-chevron");
      if (chevron) chevron.textContent = "▾";
    }

    clearRoleForm(app);
    populateSpawnTargetCheckboxes(app, roles, "");
    populatePermissionCheckboxes(app, permissionCatalog, []);
    app.querySelector("#role-form-title").textContent = "Add Role";
    app.querySelector("#saveRoleBtn").textContent = "Save Role";
    form.classList.remove("hidden");
    form.dataset.editId = "";
    showBtn.classList.add("hidden");
    app.querySelector("#roleLabelInput").focus();
    // Update max-height after showing form
    const sectionBody = form.closest(".section-body");
    if (sectionBody) setTimeout(() => { sectionBody.style.maxHeight = sectionBody.scrollHeight + "px"; }, 10);
  });

  app.querySelector("#cancelRoleBtn").addEventListener("click", () => {
    form.classList.add("hidden");
    showBtn.classList.remove("hidden");
    clearRoleForm(app);
    const sectionBody = form.closest(".section-body");
    if (sectionBody) setTimeout(() => { sectionBody.style.maxHeight = sectionBody.scrollHeight + "px"; }, 10);
  });

  app.querySelector("#saveRoleBtn").addEventListener("click", async () => {
    const errEl = app.querySelector("#role-form-error");
    errEl.textContent = "";

    const label = app.querySelector("#roleLabelInput").value.trim();
    const context = app.querySelector("#roleContextInput").value;

    if (!label) {
      errEl.textContent = "Label is required";
      return;
    }

    const spawnIds = getSelectedSpawnTargetIds(app);
    const editId = form.dataset.editId;
    try {
      if (editId) {
        const data = {};
        data.label = label;
        data.default_context = context || null;
        data.spawn_target_ids = spawnIds;
        data.permission_ids = getSelectedPermissionIds(app);
        await api.updateAgentRole(projectId, editId, data);
      } else {
        const data = { label };
        if (context) data.default_context = context;
        if (spawnIds.length > 0) data.spawn_target_ids = spawnIds;
        const permIds = getSelectedPermissionIds(app);
        if (permIds.length > 0) data.permission_ids = permIds;
        await api.addAgentRole(projectId, data);
      }
      form.classList.add("hidden");
      showBtn.classList.remove("hidden");
      clearRoleForm(app);
      await loadAiProviders(app, tenantId, projectId);
    } catch (e) {
      errEl.textContent = e.message;
    }
  });
}

function setupRoleActions(app, tenantId, projectId, roles, permissionCatalog = []) {
  // Edit buttons
  app.querySelectorAll(".edit-role-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      const form = app.querySelector("#add-role-form");
      const showBtn = app.querySelector("#showAddRoleBtn");
      form.dataset.editId = btn.dataset.roleId;
      app.querySelector("#role-form-title").textContent = "Edit Role";
      app.querySelector("#saveRoleBtn").textContent = "Update Role";
      app.querySelector("#roleLabelInput").value = btn.dataset.label;
      app.querySelector("#roleContextInput").value = btn.dataset.context || "";
      // Populate spawn target checkboxes (excluding self) and pre-select current targets
      populateSpawnTargetCheckboxes(app, roles, btn.dataset.roleId);
      const currentTargets = (btn.dataset.spawnTargets || "").split(",").filter(Boolean);
      app.querySelectorAll(".spawn-target-cb").forEach(cb => {
        cb.checked = currentTargets.includes(cb.value);
      });
      // Pre-select current permissions
      const currentPerms = (btn.dataset.permissions || "").split(",").filter(Boolean);
      populatePermissionCheckboxes(app, permissionCatalog, currentPerms);
      form.classList.remove("hidden");
      if (showBtn) showBtn.classList.add("hidden");
      app.querySelector("#roleLabelInput").focus();
      const sectionBody = form.closest(".section-body");
      if (sectionBody) setTimeout(() => { sectionBody.style.maxHeight = sectionBody.scrollHeight + "px"; }, 10);
    });
  });

  // Remove buttons
  app.querySelectorAll(".remove-role-btn").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const roleId = btn.dataset.roleId;
      const label = btn.dataset.label;
      if (!confirm(`Remove role "${label}"? This cannot be undone.`))
        return;
      try {
        await api.removeAgentRole(projectId, roleId);
        await loadAiProviders(app, tenantId, projectId);
      } catch (e) {
        // 409 = dependent agents exist — offer cascade confirmation
        if (e.message && e.message.includes("dependent agents")) {
          if (confirm(`${e.message}\n\nProceed with deletion?`)) {
            try {
              await api.removeAgentRole(projectId, roleId, true);
              await loadAiProviders(app, tenantId, projectId);
              return;
            } catch (e2) {
              e = e2;
            }
          } else {
            return;
          }
        }
        const msgEl = app.querySelector(`[data-role-msg-for="${roleId}"]`);
        if (msgEl) {
          msgEl.textContent = e.message;
          msgEl.className = "repo-card-msg error";
        }
      }
    });
  });
}

function clearRoleForm(app) {
  app.querySelector("#roleLabelInput").value = "";
  app.querySelector("#roleContextInput").value = "";
  app.querySelector("#role-form-error").textContent = "";
  const spawnContainer = app.querySelector("#spawnTargetsContainer");
  if (spawnContainer) spawnContainer.classList.add("hidden");
  const spawnCheckboxes = app.querySelector("#spawnTargetCheckboxes");
  if (spawnCheckboxes) spawnCheckboxes.innerHTML = "";
  const permContainer = app.querySelector("#permissionsContainer");
  if (permContainer) permContainer.classList.add("hidden");
  const permCheckboxes = app.querySelector("#permissionCheckboxes");
  if (permCheckboxes) permCheckboxes.innerHTML = "";
}

// --- Agent rendering & actions ---

function renderAgentCard(a, canManage) {
  const actions = canManage
    ? `
      <button class="small edit-agent-btn" data-agent-id="${a.id}" data-name="${escapeAttr(a.persona_name)}" data-provider-id="${a.provider_id}">Edit</button>
      <button class="small danger remove-agent-btn" data-agent-id="${a.id}" data-name="${escapeAttr(a.persona_name)}">Remove</button>
    `
    : "";

  return `
    <div class="repo-card" data-agent-card="${a.id}">
      <div class="repo-card-header">
        <div class="repo-card-info">
          <div class="repo-card-label">
            <span class="card-title">${escapeHtml(a.persona_name)}</span>
            <span class="badge badge-active">${escapeHtml(a.role_label)}</span>
          </div>
          <div class="repo-card-cred">Provider: ${escapeHtml(a.provider_label)}</div>
        </div>
        <div class="repo-card-actions">${actions}</div>
      </div>
      <div class="repo-card-msg" data-agent-msg-for="${a.id}"></div>
    </div>
  `;
}

function setupAgentActions(app, tenantId, projectId, providers = []) {
  // Edit (inline rename + provider change)
  app.querySelectorAll(".edit-agent-btn").forEach(btn => {
    btn.addEventListener("click", () => {
      const agentId = btn.dataset.agentId;
      const currentName = btn.dataset.name;
      const currentProviderId = btn.dataset.providerId;
      const card = app.querySelector(`[data-agent-card="${agentId}"]`);
      const msgEl = card.querySelector(`[data-agent-msg-for="${agentId}"]`);

      const providerOptions = providers.map(p =>
        `<option value="${p.id}" ${p.id === currentProviderId ? "selected" : ""}>${escapeHtml(p.label)}</option>`
      ).join("");

      // Show inline edit form
      msgEl.innerHTML = `
        <div style="padding:8px 0;display:flex;flex-direction:column;gap:6px;">
          <div style="display:flex;gap:8px;align-items:center;">
            <label style="min-width:60px;font-size:0.85em;color:#666;">Name</label>
            <input type="text" class="agent-rename-input" value="${escapeAttr(currentName)}" maxlength="50" style="flex:1;padding:6px 8px;border:1px solid #d1d5db;border-radius:4px;" />
          </div>
          <div style="display:flex;gap:8px;align-items:center;">
            <label style="min-width:60px;font-size:0.85em;color:#666;">Provider</label>
            <select class="agent-provider-select" style="flex:1;padding:6px 8px;border:1px solid #d1d5db;border-radius:4px;">${providerOptions}</select>
          </div>
          <div style="display:flex;gap:8px;justify-content:flex-end;">
            <button class="small primary agent-save-btn">Save</button>
            <button class="small agent-cancel-btn">Cancel</button>
          </div>
        </div>
      `;

      const input = msgEl.querySelector(".agent-rename-input");
      input.focus();
      input.select();

      msgEl.querySelector(".agent-cancel-btn").addEventListener("click", () => {
        msgEl.innerHTML = "";
      });

      msgEl.querySelector(".agent-save-btn").addEventListener("click", async () => {
        const newName = input.value.trim();
        const newProviderId = msgEl.querySelector(".agent-provider-select").value;
        if (!newName) return;
        try {
          const data = {};
          if (newName !== currentName) data.persona_name = newName;
          if (newProviderId !== currentProviderId) data.provider_id = newProviderId;
          if (Object.keys(data).length > 0) {
            await api.updateAgent(projectId, agentId, data);
          }
          await loadAiProviders(app, tenantId, projectId);
        } catch (err) {
          msgEl.innerHTML = `<div class="error">${escapeHtml(err.message)}</div>`;
        }
      });
    });
  });

  // Delete
  app.querySelectorAll(".remove-agent-btn").forEach(btn => {
    btn.addEventListener("click", async () => {
      const agentId = btn.dataset.agentId;
      const name = btn.dataset.name;
      if (!confirm(`Delete agent "${name}"? This will also remove its conversation history.`)) return;
      try {
        await api.deleteAgent(projectId, agentId);
        await loadAiProviders(app, tenantId, projectId);
      } catch (err) {
        const card = app.querySelector(`[data-agent-card="${agentId}"]`);
        const msgEl = card?.querySelector(`[data-agent-msg-for="${agentId}"]`);
        if (msgEl) msgEl.innerHTML = `<div class="error">${escapeHtml(err.message)}</div>`;
      }
    });
  });
}

// --- Provider rendering & actions ---

function renderAiCard(p, canManage) {
  const badgeClass = p.provider_type === "ollama" ? "active" : p.provider_type === "anthropic" ? "ssh" : "https";
  const typeBadge = `<span class="badge badge-${badgeClass}">${escapeHtml(p.provider_type)}</span>`;
  const credLabel = p.credential_label ? `Credential: ${escapeHtml(p.credential_label)}` : "";
  let keyInfo = p.has_api_key ? "Key: configured" : "No API key";
  let modelInfo = p.default_model ? ` · Model: ${escapeHtml(p.default_model)}` : "";

  const actions = canManage
    ? `
      <button class="small edit-ai-btn" data-ai-id="${p.id}" data-label="${escapeAttr(p.label)}" data-credential-id="${escapeAttr(p.credential_id)}" data-model="${escapeAttr(p.default_model || "")}" data-role-ids="${(p.roles || []).map(r => r.id).join(",")}">Edit</button>
      <button class="small test-ai-btn" data-ai-id="${p.id}" title="Test connection">Test</button>
      <button class="small danger remove-ai-btn" data-ai-id="${p.id}" data-label="${escapeAttr(p.label)}">Remove</button>
    `
    : "";

  const roleBadges = (p.roles && p.roles.length > 0)
    ? `<div class="role-badge-list">${p.roles.map(r => `<span class="role-badge" title="${escapeAttr(r.label)}">${escapeHtml(r.label)}</span>`).join("")}</div>`
    : "";

  return `
    <div class="repo-card">
      <div class="repo-card-header">
        <div class="repo-card-info">
          <div class="repo-card-label">
            <span class="card-title">${escapeHtml(p.label)}</span>
            ${typeBadge}
          </div>
          ${credLabel ? `<div class="repo-card-url">${credLabel}</div>` : ""}
          <div class="repo-card-cred">${keyInfo}${modelInfo}</div>
          ${roleBadges}
        </div>
        <div class="repo-card-actions">${actions}</div>
      </div>
      <div class="repo-card-msg" data-ai-msg-for="${p.id}"></div>
    </div>
  `;
}

function setupAiForm(app, tenantId, projectId, credentials, roles = []) {
  const form = app.querySelector("#add-ai-form");
  const showBtn = app.querySelector("#showAddAiBtn");
  if (!showBtn) return;

  // Populate credential dropdown eagerly so it's ready for both add and edit
  const credSelect = app.querySelector("#aiCredentialSelect");
  credSelect.innerHTML =
    `<option value="">-- Select a credential --</option>` +
    credentials.map((c) => `<option value="${c.id}">${escapeHtml(c.label)} (${c.provider_type})</option>`).join("") +
    `<option value="__new__">+ New credential...</option>`;

  // Store roles on form element for access from setupAiActions
  form._availableRoles = roles;

  showBtn.addEventListener("click", () => {
    clearAiForm(app);
    populateRoleCheckboxes(app, roles);
    app.querySelector("#ai-form-title").textContent = "Add AI Provider";
    app.querySelector("#saveAiBtn").textContent = "Save Provider";
    form.classList.remove("hidden");
    form.dataset.editId = "";
    showBtn.classList.add("hidden");
    app.querySelector("#aiLabelInput").focus();
  });

  // Show/hide inline credential fields when "New credential..." selected,
  // and fetch models when an existing credential is selected
  app.querySelector("#aiCredentialSelect").addEventListener("change", (e) => {
    const newFields = app.querySelector("#aiNewCredFields");
    if (e.target.value === "__new__") {
      newFields.classList.remove("hidden");
      applyCredentialFormConfig(app, "ollama", "aiNewCred");
      resetModelToTextInput(app);
      const status = app.querySelector("#aiModelStatus");
      if (status) {
        status.textContent = "Save credential first to load models";
        status.className = "ai-model-hint";
      }
    } else if (e.target.value) {
      newFields.classList.add("hidden");
      const currentModel = app.querySelector("#aiDefaultModelInput")?.value || "";
      loadModelsForCredential(app, projectId, e.target.value, currentModel);
    } else {
      newFields.classList.add("hidden");
      resetModelToTextInput(app);
    }
  });

  // Adaptive form for inline new credential fields
  const newCredTypeSelect = app.querySelector("#aiNewCredTypeSelect");
  if (newCredTypeSelect) {
    newCredTypeSelect.addEventListener("change", (e) => {
      applyCredentialFormConfig(app, e.target.value, "aiNewCred");
    });
  }

  app.querySelector("#cancelAiBtn").addEventListener("click", () => {
    form.classList.add("hidden");
    showBtn.classList.remove("hidden");
    clearAiForm(app);
  });

  app.querySelector("#saveAiBtn").addEventListener("click", async () => {
    const errEl = app.querySelector("#ai-form-error");
    errEl.textContent = "";

    const label = app.querySelector("#aiLabelInput").value.trim();
    const credentialId = app.querySelector("#aiCredentialSelect").value;
    const defaultModel = app.querySelector("#aiDefaultModelInput").value.trim();

    if (!label) {
      errEl.textContent = "Label is required";
      return;
    }

    // Collect selected role IDs
    const selectedRoleIds = Array.from(app.querySelectorAll(".ai-role-check:checked"))
      .map((cb) => cb.value);

    const editId = form.dataset.editId;
    try {
      if (editId) {
        const data = { label, default_model: defaultModel || null, role_ids: selectedRoleIds };
        if (credentialId && credentialId !== "__new__") data.credential_id = credentialId;
        await api.updateAiProvider(projectId, editId, data);
      } else {
        let finalCredentialId = credentialId;

        if (credentialId === "__new__") {
          // Create credential first
          const newCredLabel = app.querySelector("#aiNewCredLabelInput").value.trim();
          const newCredType = app.querySelector("#aiNewCredTypeSelect").value;
          const config = AI_PROVIDER_CONFIG[newCredType] || AI_PROVIDER_CONFIG.ollama;
          const newCredUrl = config.showUrl
            ? app.querySelector("#aiNewCredEndpointInput").value.trim()
            : config.defaultUrl;
          const newCredKey = app.querySelector("#aiNewCredApiKeyInput").value;

          if (!newCredLabel) {
            errEl.textContent = "Credential label is required";
            return;
          }
          if (config.showUrl && !newCredUrl) {
            errEl.textContent = "Endpoint URL is required for this provider type";
            return;
          }

          const credData = { label: newCredLabel, provider_type: newCredType, endpoint_url: newCredUrl };
          if (newCredKey) credData.api_key = newCredKey;
          const cred = await api.addAiCredential(projectId, credData);
          finalCredentialId = cred.id;
        } else if (!credentialId) {
          errEl.textContent = "Please select a credential";
          return;
        }

        await api.addAiProvider(projectId, {
          label,
          credential_id: finalCredentialId,
          default_model: defaultModel || null,
          role_ids: selectedRoleIds,
        });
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
      app.querySelector("#aiCredentialSelect").value = btn.dataset.credentialId || "";
      app.querySelector("#aiNewCredFields").classList.add("hidden");
      // Load models dropdown for the provider's credential
      const credId = btn.dataset.credentialId;
      const currentModel = btn.dataset.model || "";
      if (credId) {
        loadModelsForCredential(app, projectId, credId, currentModel);
      } else {
        resetModelToTextInput(app, currentModel);
      }
      // Pre-select assigned roles
      const roleIdStr = btn.dataset.roleIds || "";
      const assignedRoleIds = roleIdStr ? roleIdStr.split(",") : [];
      const availableRoles = form._availableRoles || [];
      populateRoleCheckboxes(app, availableRoles, assignedRoleIds);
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

function populateRoleCheckboxes(app, roles, selectedIds = []) {
  const container = app.querySelector("#aiRoleCheckboxes");
  if (!container) return;
  if (!roles || roles.length === 0) {
    container.innerHTML = `<span style="color:#888;font-size:0.85em;">No roles defined yet</span>`;
    return;
  }
  container.innerHTML = roles.map((r) => `
    <label style="display:inline-flex;align-items:center;gap:4px;padding:3px 8px;background:#f3f4f6;border-radius:8px;font-size:0.85em;cursor:pointer;">
      <input type="checkbox" class="ai-role-check" value="${r.id}" ${selectedIds.includes(r.id) ? "checked" : ""} />
      ${escapeHtml(r.label)}
    </label>
  `).join("");
}

function clearAiForm(app) {
  app.querySelector("#aiLabelInput").value = "";
  const credSelect = app.querySelector("#aiCredentialSelect");
  if (credSelect) credSelect.value = "";
  app.querySelector("#aiNewCredFields").classList.add("hidden");
  app.querySelector("#aiNewCredLabelInput").value = "";
  app.querySelector("#aiNewCredTypeSelect").value = "ollama";
  app.querySelector("#aiNewCredEndpointInput").value = "";
  app.querySelector("#aiNewCredApiKeyInput").value = "";
  app.querySelector("#aiNewCredApiKeyInput").placeholder = "Optional";
  resetModelToTextInput(app);
  const roleContainer = app.querySelector("#aiRoleCheckboxes");
  if (roleContainer) roleContainer.innerHTML = "";
  app.querySelector("#ai-form-error").textContent = "";
}

function resetModelToTextInput(app, value = "") {
  const container = app.querySelector("#aiModelContainer");
  const status = app.querySelector("#aiModelStatus");
  if (container) {
    container.innerHTML = `<input type="text" id="aiDefaultModelInput" placeholder="Optional (e.g. llama3)" />`;
    container.querySelector("#aiDefaultModelInput").value = value;
  }
  if (status) status.textContent = "";
}

async function loadModelsForCredential(app, projectId, credentialId, preselectedModel) {
  const container = app.querySelector("#aiModelContainer");
  const status = app.querySelector("#aiModelStatus");
  if (!container || !status) return;

  status.textContent = "Loading models...";
  status.className = "";

  try {
    const result = await api.fetchAiCredentialModels(projectId, credentialId);
    if (result.models && result.models.length > 0) {
      const options = result.models
        .map((m) => `<option value="${escapeAttr(m)}" ${m === preselectedModel ? "selected" : ""}>${escapeHtml(m)}</option>`)
        .join("");
      container.innerHTML = `
        <select id="aiDefaultModelInput">
          <option value="">-- Select a model --</option>
          ${options}
        </select>
      `;
      status.textContent = "";
      // Update section max-height after DOM change
      const sectionBody = container.closest(".section-body");
      if (sectionBody) sectionBody.style.maxHeight = sectionBody.scrollHeight + "px";
    } else {
      resetModelToTextInput(app, preselectedModel || "");
      status.textContent = "Could not fetch models \u2014 type manually";
      status.className = "ai-model-hint";
    }
  } catch (e) {
    resetModelToTextInput(app, preselectedModel || "");
    status.textContent = "Could not fetch models \u2014 type manually";
    status.className = "ai-model-hint";
  }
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

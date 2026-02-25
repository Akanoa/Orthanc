// Startup Wizard — guided onboarding for new projects
// Sequential flow: Role → Provider → Model → Start chatting
// Entity creation uses existing backend API endpoints.

import {
  addAiCredential,
  addAiProvider,
  addAgentRole,
  updateAiProvider,
  fetchAiCredentialModels,
  createProjectEnrollmentToken,
  listEnrolledNodes,
} from "/js/api.js";

// --- AI Provider Config (duplicated from nodes.js — 2 uses, below 3-use extraction threshold) ---

const AI_PROVIDER_CONFIG = {
  ollama: { showUrl: true, urlPlaceholder: "http://localhost:11434", defaultUrl: "", keyLabel: "API Key (optional)", keyPlaceholder: "Optional", keyRequired: false },
  openai: { showUrl: false, urlPlaceholder: "", defaultUrl: "https://api.openai.com", keyLabel: "API Key", keyPlaceholder: "sk-...", keyRequired: true },
  anthropic: { showUrl: false, urlPlaceholder: "", defaultUrl: "https://api.anthropic.com", keyLabel: "API Key", keyPlaceholder: "sk-ant-...", keyRequired: true },
  azure_openai: { showUrl: true, urlPlaceholder: "https://{resource}.openai.azure.com", defaultUrl: "", keyLabel: "API Key", keyPlaceholder: "Your Azure API key", keyRequired: true },
  gemini: { showUrl: false, urlPlaceholder: "", defaultUrl: "https://generativelanguage.googleapis.com", keyLabel: "API Key", keyPlaceholder: "AIzaSy...", keyRequired: true },
  openai_compatible: { showUrl: true, urlPlaceholder: "https://your-provider.example.com", defaultUrl: "", keyLabel: "API Key", keyPlaceholder: "Your API key", keyRequired: true },
};

// --- Test helpers ---

if (typeof window !== "undefined") {
  window.__orthanc_test = window.__orthanc_test || {};
  window.__orthanc_test.resetStartupState = (projectId) =>
    localStorage.removeItem(`orthanc-started-${projectId}`);
  window.__orthanc_test.setStartupComplete = (projectId) =>
    localStorage.setItem(`orthanc-started-${projectId}`, "true");
  window.__orthanc_test.skipEnrollmentCheck = false;
  window.__orthanc_test.injectEnrolledNodes = (projectId) => {
    // Programmatically set enrollment to complete state for e2e tests
    // that cannot perform real gRPC node enrollment
    window.__orthanc_test.skipEnrollmentCheck = true;
  };
}

// --- Public API ---

export function isProjectStarted(projectId) {
  return localStorage.getItem(`orthanc-started-${projectId}`) === "true";
}

export function renderStartupWizard(app, params, readiness, onComplete) {
  const { tenantId, projectId } = params;
  renderCta(app, tenantId, projectId, readiness, onComplete);
}

// --- CTA Card ---

function renderCta(app, tenantId, projectId, readiness, onComplete) {
  app.innerHTML = `
    <div class="toolbar">
      <button id="wizardBackBtn">&larr; Back to projects</button>
      <button id="wizardSettingsBtn">Settings</button>
    </div>
    <div class="startup-cta">
      <h2>Start your project</h2>
      <p>Set up your AI provider and agent role to start chatting with an agent. This quick setup will get you from zero to conversation in under a minute.</p>
      <button class="primary" id="startProjectBtn">Start the project</button>
    </div>
  `;

  app.querySelector("#wizardBackBtn").addEventListener("click", () => {
    window.location.hash = `#/tenants/${tenantId}/projects`;
  });
  app.querySelector("#wizardSettingsBtn").addEventListener("click", () => {
    window.location.hash = `#/tenants/${tenantId}/projects/${projectId}/settings`;
  });
  app.querySelector("#startProjectBtn").addEventListener("click", () => {
    renderForm(app, tenantId, projectId, readiness, onComplete);
  });
}

// --- Form Rendering ---

function renderForm(app, tenantId, projectId, readiness, onComplete) {
  const { credentials, providers, roles, nodes } = readiness;

  // Check if enrollment step can be skipped (test helper or ACTIVE nodes)
  const skipEnrollment = window.__orthanc_test?.skipEnrollmentCheck === true;
  const activeNodes = (nodes || []).filter((n) => n.status === "ACTIVE");
  const staleNodes = (nodes || []).filter((n) => n.status === "STALE");
  const hasActiveNode = activeNodes.length > 0 || skipEnrollment;

  // Build role options
  const sortedRoles = [...roles].sort((a, b) => a.label.localeCompare(b.label));
  const analystRole = sortedRoles.find((r) => r.label.toLowerCase() === "analyst");
  const defaultRole = analystRole || sortedRoles[0] || null;

  const roleOpts = sortedRoles.map((r) =>
    `<option value="${escapeAttr(r.id)}"${r.id === defaultRole?.id ? " selected" : ""}>${escapeHtml(r.label)}</option>`
  ).join("");

  // Provider dropdown is populated dynamically after role selection
  const formHtml = `
    <div class="toolbar">
      <button id="wizardBackBtn">&larr; Back to projects</button>
      <button id="wizardSettingsBtn">Settings</button>
    </div>
    <div class="startup-form">
      <div class="repo-form-title">Set up your project</div>

      <!-- Enrollment Section -->
      <div class="startup-section" id="enrollmentSection">
        <div class="repo-form-grid">
          <label class="repo-form-label">Node</label>
          <div id="enrollmentStatus"></div>
          <span></span>
        </div>
        <div id="wizTokenResult" class="hidden" style="margin-top:.75rem"></div>
        <div class="startup-error" id="enrollmentError"></div>
        <div id="enrollmentActions" style="margin-top:.5rem"></div>
      </div>

      <!-- Role Section -->
      <div class="startup-section${hasActiveNode ? "" : " hidden"}" id="roleSection">
        <div class="repo-form-grid">
          <label class="repo-form-label" for="wizRoleSelect">Chat as</label>
          <select id="wizRoleSelect">
            ${roleOpts}
            <option value="__new__">+ New role\u2026</option>
          </select>
          <span></span>
        </div>
        <div id="wizNewRoleFields" class="hidden">
          <div class="repo-form-grid">
            <label class="repo-form-label" for="wizRoleName">Role name</label>
            <input type="text" id="wizRoleName" placeholder="e.g. Security Auditor">
            <span></span>
          </div>
        </div>
        <div class="startup-error" id="roleError"></div>
      </div>

      <!-- Provider Section (hidden until role step is resolved) -->
      <div class="startup-section hidden" id="providerSection">
        <div class="repo-form-grid">
          <label class="repo-form-label" for="wizProviderSelect">AI Provider</label>
          <select id="wizProviderSelect">
            <option value="__new__">+ New provider\u2026</option>
          </select>
          <span></span>
        </div>
        <div id="wizNewProviderFields" class="hidden" style="margin-top:.75rem">
          <div class="repo-form-grid">
            <label class="repo-form-label" for="wizProvLabel">AI Provider label</label>
            <input type="text" id="wizProvLabel" placeholder="e.g. My Provider">
            <span></span>
            <label class="repo-form-label" for="wizProvCredential">Credential</label>
            <select id="wizProvCredential">
              <option value="__new__">+ New credential\u2026</option>
            </select>
            <span></span>
          </div>
          <div id="wizNewCredFields" class="hidden" style="margin-top:.75rem;margin-left:1.5rem;padding-left:1rem;border-left:2px solid var(--border-color, #333)">
            <div class="repo-form-grid">
              <label class="repo-form-label" for="wizCredLabel">Credential label</label>
              <input type="text" id="wizCredLabel" placeholder="e.g. My Anthropic Key">
              <span></span>
              <label class="repo-form-label" for="wizCredProviderType">Type</label>
              <select id="wizCredProviderType">
                <option value="anthropic">Anthropic</option>
                <option value="openai">OpenAI</option>
                <option value="gemini">Gemini</option>
                <option value="ollama">Ollama</option>
                <option value="azure_openai">Azure OpenAI</option>
                <option value="openai_compatible">OpenAI Compatible</option>
              </select>
              <span></span>
              <label class="repo-form-label" for="wizCredApiKey" id="wizCredApiKeyLabel">API Key</label>
              <input type="password" id="wizCredApiKey" placeholder="sk-ant-...">
              <span></span>
              <div class="repo-form-row" id="wizCredEndpointRow" style="display:none">
                <label class="repo-form-label" for="wizCredEndpoint">Endpoint URL</label>
                <input type="text" id="wizCredEndpoint" placeholder="">
                <span></span>
              </div>
            </div>
            <div class="startup-error" id="credentialError"></div>
            <div class="repo-form-actions" style="margin-top:.5rem">
              <button class="primary" id="wizCreateCredBtn">Create Credential</button>
            </div>
          </div>

          <!-- Model Section (shown only after credential is saved) -->
          <div class="hidden" id="wizModelContainer" style="margin-top:.75rem">
            <div class="repo-form-grid">
              <label class="repo-form-label" for="wizProvModel">Model</label>
              <select id="wizProvModel"><option value="">Select a model\u2026</option></select>
              <span></span>
            </div>
          </div>

          <div class="startup-error" id="providerError"></div>
          <div class="repo-form-actions" style="margin-top:.5rem">
            <button class="primary" id="wizCreateProviderBtn">Create Provider</button>
          </div>
        </div>
      </div>

      <!-- Errors + Actions -->
      <div class="startup-error" id="wizardGlobalError"></div>
      <div class="repo-form-actions">
        <button class="primary" id="wizardSubmitBtn" disabled>Start chatting</button>
        <button id="wizardCancelBtn">Cancel</button>
      </div>
    </div>
  `;

  app.innerHTML = formHtml;

  // --- Store readiness data for wiring ---
  const state = { credentials, providers, roles, nodes: nodes || [], projectId, enrollmentComplete: hasActiveNode, pollIntervalId: null };

  // --- Initialize enrollment section ---
  if (hasActiveNode) {
    // Pre-existing ACTIVE nodes → mark enrollment complete (T012)
    onNodeDetected(app, state, activeNodes);
  } else if (staleNodes.length > 0) {
    // STALE nodes only → show warning + generate button + start polling (T013)
    renderStaleNodes(app, state, staleNodes);
    startEnrollmentPolling(app, state);
  } else {
    // No nodes → show generate token button
    renderEnrollmentPrompt(app, state);
  }

  // --- Navigation ---
  app.querySelector("#wizardBackBtn").addEventListener("click", () => {
    cleanupPolling(state);
    window.location.hash = `#/tenants/${tenantId}/projects`;
  });
  app.querySelector("#wizardSettingsBtn").addEventListener("click", () => {
    cleanupPolling(state);
    window.location.hash = `#/tenants/${tenantId}/projects/${projectId}/settings`;
  });

  // --- Cancel ---
  app.querySelector("#wizardCancelBtn").addEventListener("click", () => {
    cleanupPolling(state);
    renderCta(app, tenantId, projectId, readiness, onComplete);
  });

  // --- Wire role dropdown ---
  wireRoleDropdown(app, state);

  // --- Wire provider dropdown ---
  wireProviderDropdown(app, state);

  // --- Wire credential dropdown (inside new-provider fields) ---
  wireCredentialDropdown(app, state);

  // --- Wire credential type dropdown ---
  wireCredentialTypeDropdown(app);

  // --- Populate provider dropdown for initial role selection ---
  if (hasActiveNode) {
    updateProviderDropdown(app, state);
  }

  // --- Create Credential button ---
  app.querySelector("#wizCreateCredBtn").addEventListener("click", () => {
    handleCreateCredential(app, state);
  });

  // --- Create Provider button ---
  app.querySelector("#wizCreateProviderBtn").addEventListener("click", () => {
    handleCreateProvider(app, state);
  });

  // --- Submit ---
  app.querySelector("#wizardSubmitBtn").addEventListener("click", () => {
    cleanupPolling(state);
    handleSubmit(app, state, onComplete);
  });

  // --- Initial submit button state ---
  updateSubmitButton(app, state);
}

// --- Enrollment Section ---

function renderEnrollmentPrompt(app, state) {
  const statusEl = app.querySelector("#enrollmentStatus");
  const actionsEl = app.querySelector("#enrollmentActions");
  statusEl.innerHTML = `<span style="color:var(--text-muted, #888)">No nodes enrolled</span>`;
  actionsEl.innerHTML = `<div class="repo-form-actions"><button class="primary" id="wizGenTokenBtn">Generate enrollment token</button></div>`;
  app.querySelector("#wizGenTokenBtn").addEventListener("click", () => {
    handleGenerateToken(app, state);
  });
}

function renderStaleNodes(app, state, staleNodes) {
  const statusEl = app.querySelector("#enrollmentStatus");
  const actionsEl = app.querySelector("#enrollmentActions");
  const nodeList = staleNodes.map((n) =>
    `<span class="badge badge-stale">${escapeHtml(n.hostname)} \u2014 STALE</span>`
  ).join(" ");
  statusEl.innerHTML = `${nodeList}<div style="margin-top:.25rem;color:var(--text-muted, #888);font-size:.85em">Waiting for node to reconnect\u2026</div>`;
  actionsEl.innerHTML = `<div class="repo-form-actions"><button class="primary" id="wizGenTokenBtn">Generate new token</button></div>`;
  app.querySelector("#wizGenTokenBtn").addEventListener("click", () => {
    handleGenerateToken(app, state);
  });
}

function onNodeDetected(app, state, activeNodes) {
  cleanupPolling(state);
  state.enrollmentComplete = true;

  const statusEl = app.querySelector("#enrollmentStatus");
  const tokenResult = app.querySelector("#wizTokenResult");
  const actionsEl = app.querySelector("#enrollmentActions");
  const enrollSection = app.querySelector("#enrollmentSection");

  if (statusEl) {
    const node = activeNodes[0] || {};
    statusEl.innerHTML = `<span class="badge badge-active">${escapeHtml(node.hostname || "Node")}</span> <span class="enroll-complete" style="color:var(--success-color, #4a4)">&#10003; Enrolled</span>`;
  }
  if (tokenResult) tokenResult.classList.add("hidden");
  if (actionsEl) actionsEl.innerHTML = "";

  // Reveal role and provider sections
  const roleSection = app.querySelector("#roleSection");
  const providerSection = app.querySelector("#providerSection");
  if (roleSection) roleSection.classList.remove("hidden");

  updateSubmitButton(app, state);

  // Trigger provider dropdown population if role section just became visible
  if (providerSection && roleSection && !roleSection.classList.contains("hidden")) {
    updateProviderDropdown(app, state);
  }
}

async function handleGenerateToken(app, state) {
  const errorEl = app.querySelector("#enrollmentError");
  const tokenResult = app.querySelector("#wizTokenResult");
  const btn = app.querySelector("#wizGenTokenBtn");
  if (errorEl) errorEl.textContent = "";

  if (btn) {
    btn.disabled = true;
    btn.textContent = "Generating\u2026";
  }

  try {
    const result = await createProjectEnrollmentToken(state.projectId);
    const grpcPort = 9090;
    const controlPlaneUrl = `http://${window.location.hostname}:${grpcPort}`;
    const enrollCommand = `orthanc-agent enroll --control-plane-url ${controlPlaneUrl} --token ${result.tokenSecret} --credential-dir ~/.orthanc/credentials`;

    if (tokenResult) {
      tokenResult.classList.remove("hidden");
      tokenResult.innerHTML = `
        <div style="background:#1a2332;border:1px solid #2d4a6f;border-radius:6px;padding:.75rem">
          <div style="color:#f0c040;font-size:.85em;margin-bottom:.5rem">This token secret will only be shown once. Copy it now.</div>
          <div style="margin-bottom:.5rem">
            <label style="font-size:.8em;color:#94a3b8">Token Secret</label>
            <code style="display:block;word-break:break-all;padding:.25rem .5rem;background:#0f1923;border:1px solid #2d4a6f;border-radius:4px;font-size:.85em;color:#e2e8f0" id="wizTokenSecret">${escapeHtml(result.tokenSecret)}</code>
          </div>
          <div>
            <label style="font-size:.8em;color:#94a3b8">Enrollment Command</label>
            <div style="display:flex;align-items:center;gap:.5rem">
              <code style="flex:1;word-break:break-all;padding:.25rem .5rem;background:#0f1923;border:1px solid #2d4a6f;border-radius:4px;font-size:.85em;color:#e2e8f0" id="wizEnrollCommand">${escapeHtml(enrollCommand)}</code>
              <button class="small" id="wizCopyCommandBtn">Copy</button>
            </div>
          </div>
        </div>
        <div id="wizPollingIndicator" style="margin-top:.75rem;color:var(--text-muted, #888);font-size:.85em">Waiting for node enrollment\u2026</div>
      `;

      // Wire copy button
      const copyBtn = app.querySelector("#wizCopyCommandBtn");
      if (copyBtn) {
        copyBtn.addEventListener("click", () => {
          navigator.clipboard.writeText(enrollCommand).then(() => {
            copyBtn.textContent = "Copied!";
            setTimeout(() => { copyBtn.textContent = "Copy"; }, 2000);
          }).catch(() => {
            copyBtn.textContent = "Failed";
            setTimeout(() => { copyBtn.textContent = "Copy"; }, 2000);
          });
        });
      }
    }

    // Start polling for enrolled nodes
    startEnrollmentPolling(app, state);
  } catch (err) {
    if (errorEl) errorEl.textContent = err.message || "Failed to generate enrollment token";
  } finally {
    if (btn) {
      btn.disabled = false;
      btn.textContent = "Generate enrollment token";
    }
  }
}

function startEnrollmentPolling(app, state) {
  cleanupPolling(state);
  state.pollIntervalId = setInterval(async () => {
    try {
      const nodes = await listEnrolledNodes(state.projectId);
      const active = nodes.filter((n) => n.status === "ACTIVE");
      if (active.length > 0) {
        state.nodes = nodes;
        onNodeDetected(app, state, active);
      }
    } catch (_) {
      // Silently continue polling on transient errors
    }
  }, 5000);
}

function cleanupPolling(state) {
  if (state.pollIntervalId) {
    clearInterval(state.pollIntervalId);
    state.pollIntervalId = null;
  }
}

// --- Role Dropdown Wiring ---

function wireRoleDropdown(app, state) {
  const roleSelect = app.querySelector("#wizRoleSelect");
  const newRoleFields = app.querySelector("#wizNewRoleFields");

  roleSelect.addEventListener("change", () => {
    if (roleSelect.value === "__new__") {
      newRoleFields.classList.remove("hidden");
    } else {
      newRoleFields.classList.add("hidden");
    }
    // Update provider dropdown when role changes
    updateProviderDropdown(app, state);
    updateSubmitButton(app, state);
  });

  // Track role name input for __new__ role
  const roleName = app.querySelector("#wizRoleName");
  if (roleName) {
    roleName.addEventListener("input", () => updateSubmitButton(app, state));
  }

  // Show new-role fields if __new__ is already selected (e.g. no roles exist → only option)
  if (roleSelect.value === "__new__") {
    newRoleFields.classList.remove("hidden");
  }
}

// --- Provider Dropdown Population ---

function updateProviderDropdown(app, state) {
  const roleSelect = app.querySelector("#wizRoleSelect");
  const providerSelect = app.querySelector("#wizProviderSelect");
  const providerSection = app.querySelector("#providerSection");
  const roleValue = roleSelect.value;

  let filtered;
  if (roleValue === "__new__") {
    // New role → show ALL existing providers
    filtered = state.providers;
  } else {
    // Existing role → show only providers whose roles[] includes this role
    filtered = state.providers.filter((p) =>
      (p.roles || []).some((r) => r.id === roleValue)
    );
  }

  // Build options — use placeholder when only __new__ is available
  if (filtered.length > 0) {
    let opts = filtered.map((p) =>
      `<option value="${escapeAttr(p.id)}">${escapeHtml(p.label)}</option>`
    ).join("");
    opts += `<option value="__new__">+ New provider\u2026</option>`;
    providerSelect.innerHTML = opts;
    providerSelect.value = filtered[0].id;
  } else {
    providerSelect.innerHTML =
      `<option value="" disabled selected>Select a provider\u2026</option>` +
      `<option value="__new__">+ New provider\u2026</option>`;
  }

  // Reveal provider section
  providerSection.classList.remove("hidden");

  // Trigger provider change to update dependent sections
  providerSelect.dispatchEvent(new Event("change"));
}

// --- Provider Dropdown Wiring ---

function wireProviderDropdown(app, state) {
  const providerSelect = app.querySelector("#wizProviderSelect");
  const newProviderFields = app.querySelector("#wizNewProviderFields");

  providerSelect.addEventListener("change", () => {
    const val = providerSelect.value;

    if (val === "__new__") {
      // Show new-provider fields
      newProviderFields.classList.remove("hidden");
      // Model visibility depends on credential selection
      updateModelVisibility(app, state);
    } else {
      // Existing provider selected → hide new-provider fields
      newProviderFields.classList.add("hidden");
      app.querySelector("#wizModelContainer").classList.add("hidden");
    }
    updateSubmitButton(app, state);
  });
}

// --- Credential Dropdown Wiring ---

function wireCredentialDropdown(app, state) {
  const credSelect = app.querySelector("#wizProvCredential");
  const newCredFields = app.querySelector("#wizNewCredFields");

  // Populate credential dropdown — use placeholder when only __new__ available
  if (state.credentials.length > 0) {
    const credOpts = state.credentials.map((c) =>
      `<option value="${escapeAttr(c.id)}">${escapeHtml(c.label)} (${escapeHtml(c.provider_type)})</option>`
    ).join("");
    credSelect.innerHTML = credOpts + `<option value="__new__">+ New credential\u2026</option>`;
    credSelect.value = state.credentials[0].id;
  } else {
    credSelect.innerHTML =
      `<option value="" disabled selected>Select a credential\u2026</option>` +
      `<option value="__new__">+ New credential\u2026</option>`;
  }

  credSelect.addEventListener("change", () => {
    if (credSelect.value === "__new__") {
      newCredFields.classList.remove("hidden");
    } else {
      newCredFields.classList.add("hidden");
    }
    updateModelVisibility(app, state);
  });
}

// --- Credential Type Dropdown Wiring ---

function wireCredentialTypeDropdown(app) {
  const typeSelect = app.querySelector("#wizCredProviderType");
  if (!typeSelect) return;
  typeSelect.addEventListener("change", () => {
    applyCredentialFormConfig(app, typeSelect.value);
  });
  applyCredentialFormConfig(app, typeSelect.value);
}

function applyCredentialFormConfig(app, providerType) {
  const config = AI_PROVIDER_CONFIG[providerType] || AI_PROVIDER_CONFIG.anthropic;
  const endpointRow = app.querySelector("#wizCredEndpointRow");
  const endpointInput = app.querySelector("#wizCredEndpoint");
  const apiKeyInput = app.querySelector("#wizCredApiKey");
  const apiKeyLabel = app.querySelector("#wizCredApiKeyLabel");

  if (endpointRow) {
    if (config.showUrl) {
      endpointRow.style.display = "";
      if (endpointInput) {
        endpointInput.placeholder = config.urlPlaceholder;
        endpointInput.value = "";
      }
    } else {
      endpointRow.style.display = "none";
      if (endpointInput) endpointInput.value = config.defaultUrl;
    }
  }
  if (apiKeyLabel) apiKeyLabel.textContent = config.keyLabel;
  if (apiKeyInput) apiKeyInput.placeholder = config.keyPlaceholder;
}

// --- Model Visibility ---

function updateModelVisibility(app, state) {
  const providerSelect = app.querySelector("#wizProviderSelect");
  const credSelect = app.querySelector("#wizProvCredential");
  const modelContainer = app.querySelector("#wizModelContainer");

  if (providerSelect.value !== "__new__") {
    modelContainer.classList.add("hidden");
    return;
  }

  const credVal = credSelect.value;

  // Model only shown when a saved credential is selected (not __new__, not placeholder)
  if (!credVal || credVal === "" || credVal === "__new__") {
    modelContainer.classList.add("hidden");
    return;
  }

  // Existing credential → fetch models and show
  modelContainer.classList.remove("hidden");
  switchModelToDropdown(app);
  loadModelsForCredential(app, state.projectId, credVal);
}

function switchModelToFreeText(app) {
  const container = app.querySelector("#wizProvModel");
  if (container && container.tagName === "SELECT") {
    const input = document.createElement("input");
    input.type = "text";
    input.id = "wizProvModel";
    input.placeholder = "e.g. claude-sonnet-4-5-20250514";
    container.replaceWith(input);
  }
}

function switchModelToDropdown(app) {
  const container = app.querySelector("#wizProvModel");
  if (container && container.tagName === "INPUT") {
    const select = document.createElement("select");
    select.id = "wizProvModel";
    select.innerHTML = `<option value="">Select a model\u2026</option>`;
    container.replaceWith(select);
  }
}

async function loadModelsForCredential(app, projectId, credentialId) {
  const modelEl = app.querySelector("#wizProvModel");
  if (!modelEl || modelEl.tagName !== "SELECT") return;

  modelEl.innerHTML = `<option value="">Loading models\u2026</option>`;
  modelEl.disabled = true;

  try {
    const result = await fetchAiCredentialModels(projectId, credentialId);
    const models = result.models || [];
    if (models.length > 0) {
      const opts = models.map((m) =>
        `<option value="${escapeAttr(String(m))}">${escapeHtml(String(m))}</option>`
      ).join("");
      modelEl.innerHTML = `<option value="">Select a model\u2026</option>` + opts;
    } else {
      // No models returned → free-text fallback
      switchModelToFreeText(app);
    }
  } catch (err) {
    // Fallback to free-text on fetch failure
    switchModelToFreeText(app);
  } finally {
    modelEl.disabled = false;
  }
}

// --- Create Credential Handler ---

async function handleCreateCredential(app, state) {
  const errorEl = app.querySelector("#credentialError");
  errorEl.textContent = "";

  // Validate
  const providerType = app.querySelector("#wizCredProviderType")?.value;
  const config = AI_PROVIDER_CONFIG[providerType] || AI_PROVIDER_CONFIG.anthropic;
  const apiKey = app.querySelector("#wizCredApiKey")?.value?.trim();

  if (config.keyRequired && !apiKey) {
    errorEl.textContent = "API key is required for this provider";
    return;
  }
  if (config.showUrl) {
    const url = app.querySelector("#wizCredEndpoint")?.value?.trim();
    if (!url) {
      errorEl.textContent = "Endpoint URL is required for this provider type";
      return;
    }
  }

  const btn = app.querySelector("#wizCreateCredBtn");
  btn.disabled = true;
  btn.textContent = "Creating\u2026";

  try {
    const credData = collectCredentialData(app);
    const result = await addAiCredential(state.projectId, credData);

    // Add to state
    state.credentials.push(result);

    // Update dropdown: insert before __new__, select the new credential
    const credSelect = app.querySelector("#wizProvCredential");
    const option = document.createElement("option");
    option.value = result.id;
    option.textContent = `${result.label} (${result.provider_type})`;
    const newOpt = credSelect.querySelector('option[value="__new__"]');
    credSelect.insertBefore(option, newOpt);
    credSelect.value = result.id;

    // Hide new-credential fields
    app.querySelector("#wizNewCredFields").classList.add("hidden");

    // Show model (fetch from the just-created credential)
    updateModelVisibility(app, state);
  } catch (err) {
    errorEl.textContent = err.message || "Failed to create credential";
  } finally {
    btn.disabled = false;
    btn.textContent = "Create Credential";
  }
}

// --- Create Provider Handler ---

async function handleCreateProvider(app, state) {
  const errorEl = app.querySelector("#providerError");
  errorEl.textContent = "";

  // Validate
  const label = app.querySelector("#wizProvLabel")?.value?.trim();
  if (!label) {
    errorEl.textContent = "Provider label is required";
    return;
  }

  const credSelect = app.querySelector("#wizProvCredential");
  const credVal = credSelect.value;
  if (!credVal || credVal === "" || credVal === "__new__") {
    errorEl.textContent = "Please create or select a credential first";
    return;
  }

  const model = app.querySelector("#wizProvModel")?.value?.trim() || null;

  // Include current role if it's an existing one
  const roleSelect = app.querySelector("#wizRoleSelect");
  const roleIds = (roleSelect.value && roleSelect.value !== "__new__")
    ? [roleSelect.value] : [];

  const btn = app.querySelector("#wizCreateProviderBtn");
  btn.disabled = true;
  btn.textContent = "Creating\u2026";

  try {
    const result = await addAiProvider(state.projectId, {
      label,
      credential_id: credVal,
      default_model: model,
      role_ids: roleIds,
    });

    // Build roles info for state
    const roles = roleIds.map((id) => {
      const r = state.roles.find((x) => x.id === id);
      return r ? { id: r.id, label: r.label } : { id, label: "" };
    });
    state.providers.push({ ...result, roles });

    // Update dropdown: insert before __new__, select the new provider
    const providerSelect = app.querySelector("#wizProviderSelect");
    const option = document.createElement("option");
    option.value = result.id;
    option.textContent = label;
    const newOpt = providerSelect.querySelector('option[value="__new__"]');
    providerSelect.insertBefore(option, newOpt);
    providerSelect.value = result.id;

    // Hide new-provider fields and model
    app.querySelector("#wizNewProviderFields").classList.add("hidden");
    app.querySelector("#wizModelContainer").classList.add("hidden");

    // Enable submit button now that a saved provider is selected
    updateSubmitButton(app, state);
  } catch (err) {
    errorEl.textContent = err.message || "Failed to create provider";
  } finally {
    btn.disabled = false;
    btn.textContent = "Create Provider";
  }
}

// --- Submit Handler ---

async function handleSubmit(app, state, onComplete) {
  const submitBtn = app.querySelector("#wizardSubmitBtn");
  const globalError = app.querySelector("#wizardGlobalError");
  clearErrors(app);

  if (!validateForm(app)) return;

  submitBtn.disabled = true;
  submitBtn.textContent = "Starting\u2026";

  const roleSelect = app.querySelector("#wizRoleSelect");
  const providerSelect = app.querySelector("#wizProviderSelect");

  try {
    let roleId = roleSelect.value;
    const providerId = providerSelect.value;

    // Step 1: Create role if __new__
    if (roleId === "__new__") {
      const roleName = app.querySelector("#wizRoleName").value.trim();
      const result = await addAgentRole(state.projectId, {
        label: roleName,
        default_context: "",
        spawn_target_ids: [],
        permission_ids: [],
      });
      roleId = result.id;
    }

    // Step 2: Link role to provider if not already linked
    const provider = state.providers.find((p) => p.id === providerId);
    if (provider && !(provider.roles || []).some((r) => r.id === roleId)) {
      const updatedRoleIds = [...(provider.roles || []).map((r) => r.id), roleId];
      await updateAiProvider(state.projectId, providerId, {
        role_ids: updatedRoleIds,
      });
    }

    // Step 3: Set localStorage flag
    localStorage.setItem(`orthanc-started-${state.projectId}`, "true");

    // Step 4: Navigate to chat
    onComplete();
  } catch (err) {
    if (globalError) {
      globalError.textContent = err.message || "An error occurred. Please try again.";
    }
    submitBtn.disabled = false;
    submitBtn.textContent = "Start chatting";
  }
}

function collectCredentialData(app) {
  const providerType = app.querySelector("#wizCredProviderType")?.value;
  const label = app.querySelector("#wizCredLabel")?.value?.trim();
  const apiKey = app.querySelector("#wizCredApiKey")?.value?.trim();
  const config = AI_PROVIDER_CONFIG[providerType] || AI_PROVIDER_CONFIG.anthropic;
  const endpointUrl = config.showUrl
    ? (app.querySelector("#wizCredEndpoint")?.value?.trim() || "")
    : config.defaultUrl;

  return {
    label: label || `${providerType} credential`,
    provider_type: providerType,
    endpoint_url: endpointUrl,
    api_key: apiKey || null,
  };
}

// --- Validation ---

function updateSubmitButton(app, state) {
  const roleSelect = app.querySelector("#wizRoleSelect");
  const providerSelect = app.querySelector("#wizProviderSelect");
  const btn = app.querySelector("#wizardSubmitBtn");
  if (!btn) return;

  // Enrollment must be complete (ACTIVE node or test bypass)
  const enrollOk = state?.enrollmentComplete || !!app.querySelector(".enroll-complete");

  // Role must be selected (existing) or __new__ with a non-empty name
  let roleOk = false;
  if (roleSelect.value && roleSelect.value !== "__new__") {
    roleOk = true;
  } else if (roleSelect.value === "__new__") {
    const name = app.querySelector("#wizRoleName")?.value?.trim();
    roleOk = !!name;
  }

  // Provider must be an existing (saved) provider — not placeholder, not __new__
  const providerOk = providerSelect.value && providerSelect.value !== "" && providerSelect.value !== "__new__";

  btn.disabled = !(enrollOk && roleOk && providerOk);
}

function validateForm(app) {
  let valid = true;

  const roleSelect = app.querySelector("#wizRoleSelect");
  const providerSelect = app.querySelector("#wizProviderSelect");

  // Validate role name if __new__
  if (roleSelect.value === "__new__") {
    const roleName = app.querySelector("#wizRoleName");
    if (!roleName || !roleName.value.trim()) {
      showError(app, "#roleError", "Role name is required");
      valid = false;
    }
  }

  // Validate provider selection — must be a saved provider (not __new__, not placeholder)
  if (!providerSelect.value || providerSelect.value === "") {
    showError(app, "#wizardGlobalError", "Please select an AI provider");
    valid = false;
  } else if (providerSelect.value === "__new__") {
    showError(app, "#wizardGlobalError", "Please create the AI provider first");
    valid = false;
  }

  return valid;
}

function showError(app, selector, message) {
  const el = app.querySelector(selector);
  if (el) el.textContent = message;
}

function clearErrors(app) {
  app.querySelectorAll(".startup-error").forEach((el) => {
    el.textContent = "";
  });
}

// --- HTML Helpers ---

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

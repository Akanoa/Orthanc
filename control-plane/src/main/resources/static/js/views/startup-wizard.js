// Startup Wizard — guided onboarding for new projects
// Sequential flow: Role → Provider → Model → Start chatting
// Entity creation uses existing backend API endpoints.

import {
  addAiCredential,
  addAiProvider,
  addAgentRole,
  updateAiProvider,
  fetchAiCredentialModels,
} from "/js/api.js";

// --- AI Provider Config (duplicated from nodes.js — 2 uses, below 3-use extraction threshold) ---

const AI_PROVIDER_CONFIG = {
  ollama: { showUrl: true, urlPlaceholder: "http://localhost:11434", defaultUrl: "", keyLabel: "API Key (optional)", keyPlaceholder: "Optional", keyRequired: false },
  openai: { showUrl: false, urlPlaceholder: "", defaultUrl: "https://api.openai.com", keyLabel: "API Key", keyPlaceholder: "sk-...", keyRequired: true },
  anthropic: { showUrl: false, urlPlaceholder: "", defaultUrl: "https://api.anthropic.com", keyLabel: "API Key", keyPlaceholder: "sk-ant-...", keyRequired: true },
  azure_openai: { showUrl: true, urlPlaceholder: "https://{resource}.openai.azure.com", defaultUrl: "", keyLabel: "API Key", keyPlaceholder: "Your Azure API key", keyRequired: true },
  gemini: { showUrl: false, urlPlaceholder: "", defaultUrl: "https://generativelanguage.googleapis.com", keyLabel: "API Key", keyPlaceholder: "AIzaSy...", keyRequired: true },
};

// --- Test helpers ---

if (typeof window !== "undefined") {
  window.__orthanc_test = window.__orthanc_test || {};
  window.__orthanc_test.resetStartupState = (projectId) =>
    localStorage.removeItem(`orthanc-started-${projectId}`);
  window.__orthanc_test.setStartupComplete = (projectId) =>
    localStorage.setItem(`orthanc-started-${projectId}`, "true");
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
  const { credentials, providers, roles } = readiness;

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

      <!-- Role Section -->
      <div class="startup-section" id="roleSection">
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
          <div id="wizNewCredFields" class="hidden" style="margin-top:.75rem">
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
          </div>
        </div>
      </div>

      <!-- Model Section (conditional) -->
      <div class="startup-section hidden" id="wizModelContainer">
        <div class="repo-form-grid">
          <label class="repo-form-label" for="wizProvModel">Model</label>
          <select id="wizProvModel"><option value="">Select a model\u2026</option></select>
          <span></span>
        </div>
      </div>

      <!-- Errors + Actions -->
      <div class="startup-error" id="wizardGlobalError"></div>
      <div class="repo-form-actions">
        <button class="primary" id="wizardSubmitBtn">Start chatting</button>
        <button id="wizardCancelBtn">Cancel</button>
      </div>
    </div>
  `;

  app.innerHTML = formHtml;

  // --- Store readiness data for wiring ---
  const state = { credentials, providers, roles, projectId };

  // --- Navigation ---
  app.querySelector("#wizardBackBtn").addEventListener("click", () => {
    window.location.hash = `#/tenants/${tenantId}/projects`;
  });
  app.querySelector("#wizardSettingsBtn").addEventListener("click", () => {
    window.location.hash = `#/tenants/${tenantId}/projects/${projectId}/settings`;
  });

  // --- Cancel ---
  app.querySelector("#wizardCancelBtn").addEventListener("click", () => {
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
  updateProviderDropdown(app, state);

  // --- Submit ---
  app.querySelector("#wizardSubmitBtn").addEventListener("click", () => {
    handleSubmit(app, projectId, readiness, onComplete);
  });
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
  });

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
  const modelContainer = app.querySelector("#wizModelContainer");

  providerSelect.addEventListener("change", () => {
    const val = providerSelect.value;

    if (val === "__new__") {
      // Show new-provider fields
      newProviderFields.classList.remove("hidden");
      // Model visibility depends on credential selection
      updateModelVisibility(app, state);
    } else {
      // Existing provider selected → hide new-provider fields, hide model
      newProviderFields.classList.add("hidden");
      modelContainer.classList.add("hidden");
    }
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
    // Existing provider → model hidden (uses provider's default_model)
    modelContainer.classList.add("hidden");
    return;
  }

  const credVal = credSelect.value;

  if (!credVal || credVal === "") {
    // Credential placeholder selected → hide model until credential is chosen
    modelContainer.classList.add("hidden");
    return;
  }

  // New provider selected → show model section
  modelContainer.classList.remove("hidden");

  if (credVal === "__new__") {
    // New credential → free-text model input
    switchModelToFreeText(app);
  } else {
    // Existing credential → fetch models
    switchModelToDropdown(app);
    loadModelsForCredential(app, state.projectId, credVal);
  }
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
    const models = await fetchAiCredentialModels(projectId, credentialId);
    const opts = (models || []).map((m) => {
      const name = m.name || m.id || m;
      return `<option value="${escapeAttr(String(name))}">${escapeHtml(String(name))}</option>`;
    });
    modelEl.innerHTML = `<option value="">Select a model\u2026</option>` + opts.join("");
  } catch (err) {
    // Fallback to free-text on fetch failure
    switchModelToFreeText(app);
  } finally {
    modelEl.disabled = false;
  }
}

// --- Submit Handler ---

async function handleSubmit(app, projectId, readiness, onComplete) {
  const submitBtn = app.querySelector("#wizardSubmitBtn");
  const globalError = app.querySelector("#wizardGlobalError");
  clearErrors(app);

  if (!validateForm(app)) return;

  submitBtn.disabled = true;
  submitBtn.textContent = "Creating\u2026";

  const roleSelect = app.querySelector("#wizRoleSelect");
  const providerSelect = app.querySelector("#wizProviderSelect");

  try {
    let roleId = roleSelect.value;
    let providerId = providerSelect.value;

    // Step 1: Create role if __new__
    if (roleId === "__new__") {
      const roleName = app.querySelector("#wizRoleName").value.trim();
      const result = await addAgentRole(projectId, {
        label: roleName,
        default_context: "",
        spawn_target_ids: [],
        permission_ids: [],
      });
      roleId = result.id;
    }

    // Step 2: Create credential if new provider + new credential
    let createdCredentialId = null;
    if (providerId === "__new__") {
      const credSelect = app.querySelector("#wizProvCredential");
      if (credSelect.value === "__new__") {
        const credData = collectCredentialData(app);
        const result = await addAiCredential(projectId, credData);
        createdCredentialId = result.id;
      }
    }

    // Step 3: Create provider if __new__
    if (providerId === "__new__") {
      const credSelect = app.querySelector("#wizProvCredential");
      const credentialId = createdCredentialId || credSelect.value;
      const label = app.querySelector("#wizProvLabel").value.trim();
      const model = app.querySelector("#wizProvModel")?.value?.trim() || null;

      const result = await addAiProvider(projectId, {
        label: label || "AI Provider",
        credential_id: credentialId,
        default_model: model,
        role_ids: [roleId],
      });
      providerId = result.id;
    } else {
      // Step 4: Link role to existing provider if needed
      const provider = readiness.providers.find((p) => p.id === providerId);
      if (provider && !(provider.roles || []).some((r) => r.id === roleId)) {
        const updatedRoleIds = [...(provider.roles || []).map((r) => r.id), roleId];
        await updateAiProvider(projectId, providerId, {
          role_ids: updatedRoleIds,
        });
      }
    }

    // Step 5: Set localStorage flag
    localStorage.setItem(`orthanc-started-${projectId}`, "true");

    // Step 6: Navigate to chat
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

  // Validate provider selection
  if (!providerSelect.value || providerSelect.value === "") {
    showError(app, "#wizardGlobalError", "Please select an AI provider");
    valid = false;
  } else if (providerSelect.value === "__new__") {
    const label = app.querySelector("#wizProvLabel")?.value?.trim();
    if (!label) {
      showError(app, "#wizardGlobalError", "Provider label is required");
      valid = false;
    }

    const credSelect = app.querySelector("#wizProvCredential");
    if (!credSelect.value || credSelect.value === "") {
      showError(app, "#wizardGlobalError", "Please select a credential");
      valid = false;
    } else if (credSelect.value === "__new__") {
      // Validate credential fields
      const providerType = app.querySelector("#wizCredProviderType")?.value;
      const config = AI_PROVIDER_CONFIG[providerType] || AI_PROVIDER_CONFIG.anthropic;
      const apiKey = app.querySelector("#wizCredApiKey")?.value?.trim();

      if (config.keyRequired && !apiKey) {
        showError(app, "#credentialError", "API key is required for this provider");
        valid = false;
      }

      if (config.showUrl) {
        const url = app.querySelector("#wizCredEndpoint")?.value?.trim();
        if (!url) {
          showError(app, "#credentialError", "Endpoint URL is required for this provider type");
          valid = false;
        }
      }
    }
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

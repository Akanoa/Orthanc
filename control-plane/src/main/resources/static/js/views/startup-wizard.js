// Startup Wizard — guided onboarding for new projects
// Renders a CTA card that expands into an inline form with progressive disclosure.
// Entity creation uses existing backend API endpoints.

import {
  listAiCredentials,
  listAiProviders,
  listAgentRoles,
  addAiCredential,
  addAiProvider,
  addAgentRole,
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
  const mode = determineMode(credentials, providers, roles);

  let formHtml = `
    <div class="toolbar">
      <button id="wizardBackBtn">&larr; Back to projects</button>
      <button id="wizardSettingsBtn">Settings</button>
    </div>
    <div class="startup-form">
      <div class="repo-form-title">Set up your project</div>
  `;

  // --- Credential section ---
  if (mode.showCredentialSection) {
    formHtml += renderCredentialSection(credentials);
  }

  // --- Provider section ---
  if (mode.showProviderSection) {
    formHtml += renderProviderSection(credentials, roles, mode);
  }

  // --- Role section ---
  formHtml += renderRoleSection(roles, mode);

  // --- Submit + Cancel ---
  formHtml += `
      <div class="startup-error" id="wizardGlobalError"></div>
      <div class="repo-form-actions">
        <button class="primary" id="wizardSubmitBtn">Start chatting</button>
        <button id="wizardCancelBtn">Cancel</button>
      </div>
    </div>
  `;

  app.innerHTML = formHtml;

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

  // --- Wire credential config logic ---
  if (mode.showCredentialSection) {
    wireCredentialSection(app);
  }

  // --- Wire provider section (credential dropdown + model loading) ---
  if (mode.showProviderSection && credentials.length > 0) {
    wireProviderSection(app, projectId, credentials, mode);
  }

  // --- Submit ---
  app.querySelector("#wizardSubmitBtn").addEventListener("click", () => {
    handleSubmit(app, projectId, readiness, mode, onComplete);
  });
}

// --- Mode Detection ---

function determineMode(credentials, providers, roles) {
  // Check if all roles are linked to at least one provider
  const allRolesLinked = roles.length > 0 && providers.length > 0 && roles.every((role) => {
    return providers.some((p) => (p.role_ids || []).includes(role.id));
  });

  if (providers.length > 0 && roles.length > 0 && allRolesLinked) {
    // Ready mode — just role selector
    return { ready: true, showCredentialSection: false, showProviderSection: false, showRoleSelector: true, showRoleInput: false };
  }

  const hasCredentials = credentials.length > 0;
  const hasProviders = providers.length > 0;
  const hasRoles = roles.length > 0;

  // Some roles unlinked — show provider config for them
  if (hasProviders && hasRoles && !allRolesLinked) {
    return {
      ready: false,
      showCredentialSection: !hasCredentials,
      showProviderSection: true,
      showRoleSelector: true,
      showRoleInput: false,
      unlinkedRoles: true,
    };
  }

  return {
    ready: false,
    showCredentialSection: !hasCredentials,
    showProviderSection: !hasProviders || (hasProviders && hasRoles && !allRolesLinked),
    showRoleSelector: hasRoles,
    showRoleInput: !hasRoles,
  };
}

// --- Credential Section HTML ---

function renderCredentialSection(credentials) {
  const hasExisting = credentials.length > 0;
  // If no credentials exist, show inline creation fields directly (no dropdown)
  if (!hasExisting) {
    return `
      <div class="startup-section" id="credentialSection">
        <div class="repo-form-title">AI Credentials</div>
        <div class="repo-form-grid">
          <label class="repo-form-label" for="wizCredProviderType">Provider Type</label>
          <select id="wizCredProviderType">
            <option value="anthropic">Anthropic</option>
            <option value="openai">OpenAI</option>
            <option value="gemini">Gemini</option>
            <option value="ollama">Ollama</option>
            <option value="azure_openai">Azure OpenAI</option>
          </select>
          <span></span>
          <label class="repo-form-label" for="wizCredLabel">Label</label>
          <input type="text" id="wizCredLabel" placeholder="e.g. My Anthropic Key">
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
    `;
  }
  // Credentials exist — will be shown as a dropdown in the provider section
  return "";
}

// --- Provider Section HTML ---

function renderProviderSection(credentials, roles, mode) {
  const hasCredentials = credentials.length > 0;

  let credDropdownHtml = "";
  if (hasCredentials) {
    const opts = credentials.map((c) =>
      `<option value="${escapeAttr(c.id)}">${escapeHtml(c.label)} (${escapeHtml(c.provider_type)})</option>`
    ).join("");
    credDropdownHtml = `
      <label class="repo-form-label" for="wizProvCredential">Credential</label>
      <select id="wizProvCredential">
        ${opts}
        <option value="__new__">+ Create new</option>
      </select>
      <span></span>
      <div id="wizInlineCredFields" class="hidden" style="display:contents">
        <label class="repo-form-label" for="wizCredProviderType">Provider Type</label>
        <select id="wizCredProviderType">
          <option value="anthropic">Anthropic</option>
          <option value="openai">OpenAI</option>
          <option value="gemini">Gemini</option>
          <option value="ollama">Ollama</option>
          <option value="azure_openai">Azure OpenAI</option>
        </select>
        <span></span>
        <label class="repo-form-label" for="wizCredLabel">Label</label>
        <input type="text" id="wizCredLabel" placeholder="e.g. My Anthropic Key">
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
    `;
  }

  // Model input — dropdown if credentials exist, free-text if cold start
  const modelInputHtml = hasCredentials
    ? `<select id="wizProvModel"><option value="">Select a model...</option></select>`
    : `<input type="text" id="wizProvModel" placeholder="e.g. claude-sonnet-4-5-20250514">`;

  // Role checkboxes (if roles exist)
  let roleAssocHtml = "";
  if (roles.length > 0) {
    const checkboxes = roles.map((r) => {
      const unlinked = mode.unlinkedRoles;
      // Pre-check unlinked roles
      const isLinked = !unlinked; // If we're in unlinked mode, we can check which are unlinked
      const checked = unlinked ? "checked" : "checked";
      return `<label style="display:block;margin:2px 0"><input type="checkbox" name="wizRoleAssoc" value="${escapeAttr(r.id)}" ${checked}> ${escapeHtml(r.label)}</label>`;
    }).join("");
    roleAssocHtml = `
      <label class="repo-form-label">Roles</label>
      <div id="wizProvRoles">${checkboxes}</div>
      <span></span>
    `;
  }

  return `
    <div class="startup-section" id="providerSection">
      <div class="repo-form-title">AI Provider</div>
      <div class="repo-form-grid">
        ${credDropdownHtml}
        <label class="repo-form-label" for="wizProvLabel">Provider Label</label>
        <input type="text" id="wizProvLabel" placeholder="e.g. My AI Provider">
        <span></span>
        <label class="repo-form-label" for="wizProvModel">Model</label>
        ${modelInputHtml}
        <span></span>
        ${roleAssocHtml}
      </div>
      <div class="startup-error" id="providerError"></div>
    </div>
  `;
}

// --- Role Section HTML ---

function renderRoleSection(roles, mode) {
  if (mode.ready || mode.showRoleSelector) {
    // Show role selector dropdown (for choosing which role to chat with)
    if (roles.length === 0) {
      // No roles — show input
      return renderRoleInputSection();
    }
    const sorted = [...roles].sort((a, b) => a.label.localeCompare(b.label));
    const analystRole = sorted.find((r) => r.label.toLowerCase() === "analyst");
    const defaultRole = analystRole || sorted[0];
    const opts = sorted.map((r) =>
      `<option value="${escapeAttr(r.id)}"${r.id === defaultRole.id ? " selected" : ""}>${escapeHtml(r.label)}</option>`
    ).join("");
    return `
      <div class="startup-section" id="roleSection">
        <div class="repo-form-title">Agent Role</div>
        <div class="repo-form-grid">
          <label class="repo-form-label" for="wizRoleSelect">Chat as</label>
          <select id="wizRoleSelect">${opts}</select>
          <span></span>
        </div>
      </div>
    `;
  }
  if (mode.showRoleInput) {
    return renderRoleInputSection();
  }
  return "";
}

function renderRoleInputSection() {
  return `
    <div class="startup-section" id="roleSection">
      <div class="repo-form-title">Agent Role</div>
      <div class="repo-form-grid">
        <label class="repo-form-label" for="wizRoleName">Role name</label>
        <input type="text" id="wizRoleName" value="Analyst" placeholder="e.g. Analyst">
        <span></span>
      </div>
      <div class="startup-error" id="roleError"></div>
    </div>
  `;
}

// --- Wire credential section ---

function wireCredentialSection(app) {
  const typeSelect = app.querySelector("#wizCredProviderType");
  if (!typeSelect) return;
  typeSelect.addEventListener("change", () => {
    applyCredentialFormConfig(app, typeSelect.value);
  });
  // Apply initial config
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
      if (endpointInput) endpointInput.placeholder = config.urlPlaceholder;
    } else {
      endpointRow.style.display = "none";
      if (endpointInput) endpointInput.value = config.defaultUrl;
    }
  }
  if (apiKeyLabel) apiKeyLabel.textContent = config.keyLabel;
  if (apiKeyInput) apiKeyInput.placeholder = config.keyPlaceholder;
}

// --- Wire provider section ---

function wireProviderSection(app, projectId, credentials, mode) {
  const credSelect = app.querySelector("#wizProvCredential");
  if (!credSelect) return;

  const inlineFields = app.querySelector("#wizInlineCredFields");

  credSelect.addEventListener("change", () => {
    const val = credSelect.value;
    if (val === "__new__") {
      if (inlineFields) {
        inlineFields.classList.remove("hidden");
        inlineFields.style.display = "contents";
      }
      // Switch model to free-text
      switchModelToFreeText(app);
      // Wire credential config
      wireCredentialSection(app);
    } else {
      if (inlineFields) {
        inlineFields.classList.add("hidden");
        inlineFields.style.display = "none";
      }
      // Load models for selected credential
      switchModelToDropdown(app);
      loadModelsForCredential(app, projectId, val);
    }
  });

  // Load models for initially selected credential
  if (credSelect.value && credSelect.value !== "__new__") {
    loadModelsForCredential(app, projectId, credSelect.value);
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
    select.innerHTML = `<option value="">Select a model...</option>`;
    container.replaceWith(select);
  }
}

async function loadModelsForCredential(app, projectId, credentialId) {
  const modelEl = app.querySelector("#wizProvModel");
  if (!modelEl || modelEl.tagName !== "SELECT") return;

  modelEl.innerHTML = `<option value="">Loading models...</option>`;
  modelEl.disabled = true;

  try {
    const models = await fetchAiCredentialModels(projectId, credentialId);
    const opts = (models || []).map((m) => {
      const name = m.name || m.id || m;
      return `<option value="${escapeAttr(String(name))}">${escapeHtml(String(name))}</option>`;
    });
    modelEl.innerHTML = `<option value="">Select a model...</option>` + opts.join("");
  } catch (err) {
    modelEl.innerHTML = `<option value="">Failed to load models</option>`;
  } finally {
    modelEl.disabled = false;
  }
}

// --- Submit Handler ---

async function handleSubmit(app, projectId, readiness, mode, onComplete) {
  const submitBtn = app.querySelector("#wizardSubmitBtn");
  const globalError = app.querySelector("#wizardGlobalError");
  clearErrors(app);

  // Validate
  if (!validateForm(app, mode)) return;

  submitBtn.disabled = true;
  submitBtn.textContent = "Creating...";

  let createdCredentialId = null;
  let createdRoleId = null;

  try {
    // Step 1: Create credential if needed
    if (mode.showCredentialSection || isInlineCredentialVisible(app)) {
      const credData = collectCredentialData(app);
      if (credData) {
        const result = await addAiCredential(projectId, credData);
        createdCredentialId = result.id;
      }
    }

    // Step 2: Create role if needed
    if (mode.showRoleInput || app.querySelector("#wizRoleName")) {
      const roleName = app.querySelector("#wizRoleName");
      if (roleName && roleName.value.trim()) {
        const result = await addAgentRole(projectId, {
          label: roleName.value.trim(),
          default_context: "",
          spawn_target_ids: [],
          permission_ids: [],
        });
        createdRoleId = result.id;
      }
    }

    // Step 3: Create provider if needed
    if (mode.showProviderSection) {
      const provData = collectProviderData(app, readiness, createdCredentialId, createdRoleId);
      if (provData) {
        await addAiProvider(projectId, provData);
      }
    }

    // Step 4: Set localStorage flag
    localStorage.setItem(`orthanc-started-${projectId}`, "true");

    // Step 5: Navigate to chat
    onComplete();
  } catch (err) {
    if (globalError) {
      globalError.textContent = err.message || "An error occurred. Please try again.";
    }
    submitBtn.disabled = false;
    submitBtn.textContent = "Start chatting";
  }
}

function isInlineCredentialVisible(app) {
  const credSelect = app.querySelector("#wizProvCredential");
  return credSelect && credSelect.value === "__new__";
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

function collectProviderData(app, readiness, createdCredentialId, createdRoleId) {
  const label = app.querySelector("#wizProvLabel")?.value?.trim();
  const model = app.querySelector("#wizProvModel")?.value?.trim();

  // Determine credential ID
  let credentialId = createdCredentialId;
  if (!credentialId) {
    const credSelect = app.querySelector("#wizProvCredential");
    if (credSelect && credSelect.value !== "__new__") {
      credentialId = credSelect.value;
    }
  }

  // Determine role IDs
  const roleIds = [];
  if (createdRoleId) {
    roleIds.push(createdRoleId);
  }
  const roleCheckboxes = app.querySelectorAll("input[name='wizRoleAssoc']:checked");
  roleCheckboxes.forEach((cb) => roleIds.push(cb.value));

  return {
    label: label || "AI Provider",
    credential_id: credentialId,
    default_model: model || null,
    role_ids: roleIds,
  };
}

// --- Validation ---

function validateForm(app, mode) {
  let valid = true;

  // Validate credential fields if visible
  if (mode.showCredentialSection || isInlineCredentialVisible(app)) {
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

  // Validate provider fields if visible
  if (mode.showProviderSection) {
    const label = app.querySelector("#wizProvLabel")?.value?.trim();
    if (!label) {
      showError(app, "#providerError", "Provider label is required");
      valid = false;
    }
  }

  // Validate role name if input is visible
  const roleName = app.querySelector("#wizRoleName");
  if (roleName && !roleName.value.trim()) {
    showError(app, "#roleError", "Role name is required");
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

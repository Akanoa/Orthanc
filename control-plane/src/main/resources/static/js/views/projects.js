// Projects view — project list within a tenant, create project

import * as api from "../api.js";
import { navigate } from "../router.js";

// Roles that can create projects (have CreateProject permission)
const CREATE_PROJECT_ROLES = new Set(["OWNER", "ADMIN", "MEMBER"]);

export async function renderProjects(app, params) {
  const tenantId = params.tenantId;

  app.innerHTML = `
    <div class="toolbar">
      <div>
        <button id="backBtn">&larr; Back to tenants</button>
      </div>
      <div id="tenant-header"><h1>Projects</h1></div>
    </div>
    <div class="section">
      <div class="section-header">
        <h2>Projects</h2>
        <span id="create-project-toggle"></span>
      </div>
      <div id="create-project-form" class="hidden">
        <div class="form-inline">
          <input type="text" id="projectNameInput" placeholder="Project name" />
          <button id="createProjectBtn" class="primary">Create</button>
          <button id="cancelProjectBtn">Cancel</button>
        </div>
        <div id="project-create-error" class="error"></div>
      </div>
      <div id="project-list"><div class="loading">Loading...</div></div>
    </div>
  `;

  // Back navigation
  app.querySelector("#backBtn").addEventListener("click", () => {
    navigate("#/tenants");
  });

  // Load tenant info from stored data and projects
  await loadProjects(app, tenantId);
}

async function loadProjects(app, tenantId) {
  const listEl = app.querySelector("#project-list");
  const toggleEl = app.querySelector("#create-project-toggle");

  try {
    // Fetch tenant list to get tenant name and role
    const tenants = await api.listTenants();
    const tenant = tenants.find((t) => t.id === tenantId);

    if (tenant) {
      app.querySelector("#tenant-header").innerHTML =
        `<h1>${escapeHtml(tenant.name)}</h1>`;

      const canCreate = CREATE_PROJECT_ROLES.has(
        (tenant.role || "").toUpperCase(),
      );
      if (canCreate) {
        toggleEl.innerHTML = `<button id="showCreateProjectBtn" class="primary small">+ Create Project</button>`;
        setupCreateForm(app, tenantId);
      }
    }

    const projects = await api.listProjects(tenantId);
    if (projects.length === 0) {
      listEl.innerHTML = `<div class="empty-state"><p>No projects yet.</p></div>`;
      return;
    }

    listEl.innerHTML = projects
      .map(
        (p) => `
      <div class="card" data-project-id="${p.id}">
        <div class="card-title">${escapeHtml(p.name)}</div>
        <div class="card-meta">Created ${new Date(p.createdAt).toLocaleDateString()}</div>
      </div>
    `,
      )
      .join("");

    listEl.querySelectorAll(".card[data-project-id]").forEach((card) => {
      card.addEventListener("click", () => {
        navigate(`#/tenants/${tenantId}/projects/${card.dataset.projectId}`);
      });
    });
  } catch (e) {
    listEl.innerHTML = `<div class="error">${escapeHtml(e.message)}</div>`;
  }
}

function setupCreateForm(app, tenantId) {
  const createForm = app.querySelector("#create-project-form");
  const showBtn = app.querySelector("#showCreateProjectBtn");
  if (!showBtn) return;

  showBtn.addEventListener("click", () => {
    createForm.classList.remove("hidden");
    showBtn.classList.add("hidden");
    app.querySelector("#projectNameInput").focus();
  });

  app.querySelector("#cancelProjectBtn").addEventListener("click", () => {
    createForm.classList.add("hidden");
    showBtn.classList.remove("hidden");
    app.querySelector("#projectNameInput").value = "";
    app.querySelector("#project-create-error").textContent = "";
  });

  app.querySelector("#createProjectBtn").addEventListener("click", async () => {
    const name = app.querySelector("#projectNameInput").value.trim();
    const errEl = app.querySelector("#project-create-error");
    errEl.textContent = "";
    if (!name) {
      errEl.textContent = "Project name cannot be empty";
      return;
    }
    try {
      await api.createProject(tenantId, name);
      createForm.classList.add("hidden");
      showBtn.classList.remove("hidden");
      app.querySelector("#projectNameInput").value = "";
      await loadProjects(app, tenantId);
    } catch (e) {
      errEl.textContent = e.message;
    }
  });

  app.querySelector("#projectNameInput").addEventListener("keydown", (e) => {
    if (e.key === "Enter") app.querySelector("#createProjectBtn").click();
  });
}

function escapeHtml(str) {
  const div = document.createElement("div");
  div.textContent = str;
  return div.innerHTML;
}

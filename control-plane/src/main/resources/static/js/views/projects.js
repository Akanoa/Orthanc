// Projects view — project list within a tenant, create/rename/delete/restore projects

import * as api from "../api.js";
import { navigate } from "../router.js";

// Roles that can create projects (have CreateProject permission)
const CREATE_PROJECT_ROLES = new Set(["OWNER", "ADMIN", "MEMBER"]);
// Roles that can manage any project (delete, rename others' projects)
const MANAGE_PROJECT_ROLES = new Set(["OWNER", "ADMIN"]);

let currentRole = "";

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
        <div id="project-toolbar">
          <label class="toggle-label">
            <input type="checkbox" id="showDeletedToggle" /> Show deleted
          </label>
          <span id="create-project-toggle"></span>
        </div>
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

  // Show-deleted toggle
  app.querySelector("#showDeletedToggle").addEventListener("change", () => {
    loadProjects(app, tenantId);
  });

  // Load tenant info, setup create form once, then load projects
  try {
    const tenants = await api.listTenants();
    const tenant = tenants.find((t) => t.id === tenantId);
    if (tenant) {
      app.querySelector("#tenant-header").innerHTML =
        `<h1>${escapeHtml(tenant.name)}</h1>`;
      currentRole = (tenant.role || "").toUpperCase();
      const canCreate = CREATE_PROJECT_ROLES.has(currentRole);
      if (canCreate) {
        app.querySelector("#create-project-toggle").innerHTML =
          `<button id="showCreateProjectBtn" class="primary small">+ Create Project</button>`;
        setupCreateForm(app, tenantId);
      }
    }
  } catch (_) { /* tenant info will load on next loadProjects */ }

  await loadProjects(app, tenantId);
}

async function loadProjects(app, tenantId) {
  const listEl = app.querySelector("#project-list");
  const includeDeleted = app.querySelector("#showDeletedToggle").checked;

  try {

    const projects = await api.listProjects(tenantId, includeDeleted);
    if (projects.length === 0) {
      listEl.innerHTML = `<div class="empty-state"><p>No projects yet.</p></div>`;
      return;
    }

    listEl.innerHTML = projects.map((p) => renderProjectCard(p, tenantId)).join("");

    // Wire up card clicks (navigate to nodes) — only for ACTIVE projects
    listEl.querySelectorAll(".card[data-project-id]").forEach((card) => {
      const projectId = card.dataset.projectId;
      const status = card.dataset.status;

      // Click on the card body navigates to the project (only if ACTIVE)
      card.addEventListener("click", (e) => {
        // Don't navigate if clicking a button or input
        if (e.target.closest("button") || e.target.closest("input")) return;
        if (status === "ACTIVE") {
          navigate(`#/tenants/${tenantId}/projects/${projectId}`);
        }
      });
    });

    // Wire up action buttons
    setupActionButtons(app, tenantId);
  } catch (e) {
    listEl.innerHTML = `<div class="error">${escapeHtml(e.message)}</div>`;
  }
}

function renderProjectCard(p, tenantId) {
  const statusBadge = statusToBadge(p.status);
  const canManage = MANAGE_PROJECT_ROLES.has(currentRole);
  const isActive = p.status === "ACTIVE";
  const isPending = p.status === "PENDING_DELETION";
  const isDeleted = p.status === "DELETED";
  const clickable = isActive ? "" : "card-static";

  let actions = "";
  if (canManage && isActive) {
    actions = `
      <button class="small rename-btn" data-id="${p.id}" data-name="${escapeAttr(p.name)}" title="Rename">Rename</button>
      <button class="small danger delete-btn" data-id="${p.id}" title="Delete">Delete</button>
    `;
  } else if (canManage && isPending) {
    actions = `
      <button class="small cancel-deletion-btn" data-id="${p.id}" title="Cancel deletion">Cancel deletion</button>
    `;
  } else if (canManage && isDeleted) {
    actions = `
      <button class="small primary restore-btn" data-id="${p.id}" title="Restore">Restore</button>
    `;
  }

  let meta = `Created ${new Date(p.createdAt).toLocaleDateString()}`;
  if (isPending && p.drainingNodeCount != null) {
    meta += ` &middot; ${p.drainingNodeCount} node(s) draining`;
  }
  if (isDeleted && p.deletedAt) {
    meta += ` &middot; Deleted ${new Date(p.deletedAt).toLocaleDateString()}`;
  }

  return `
    <div class="card ${clickable}" data-project-id="${p.id}" data-status="${p.status}">
      <div class="project-card-header">
        <div>
          <span class="card-title">${escapeHtml(p.name)}</span>
          ${statusBadge}
        </div>
        <div class="project-actions">${actions}</div>
      </div>
      <div class="card-meta">${meta}</div>
      <div class="project-card-error error" data-error-for="${p.id}"></div>
    </div>
  `;
}

function statusToBadge(status) {
  switch (status) {
    case "ACTIVE":
      return `<span class="badge badge-active">Active</span>`;
    case "PENDING_DELETION":
      return `<span class="badge badge-draining">Pending deletion</span>`;
    case "DELETED":
      return `<span class="badge badge-decommissioned">Deleted</span>`;
    default:
      return `<span class="badge">${escapeHtml(status)}</span>`;
  }
}

function setupActionButtons(app, tenantId) {
  // Rename buttons
  app.querySelectorAll(".rename-btn").forEach((btn) => {
    btn.addEventListener("click", async (e) => {
      e.stopPropagation();
      const projectId = btn.dataset.id;
      const currentName = btn.dataset.name;
      const newName = prompt("New project name:", currentName);
      if (newName === null || newName.trim() === "") return;
      const errEl = app.querySelector(`[data-error-for="${projectId}"]`);
      errEl.textContent = "";
      try {
        await api.renameProject(projectId, newName.trim());
        await loadProjects(app, tenantId);
      } catch (err) {
        errEl.textContent = err.message;
      }
    });
  });

  // Delete buttons
  app.querySelectorAll(".delete-btn").forEach((btn) => {
    btn.addEventListener("click", async (e) => {
      e.stopPropagation();
      const projectId = btn.dataset.id;
      if (!confirm("Delete this project? Enrolled nodes will be drained.")) return;
      const errEl = app.querySelector(`[data-error-for="${projectId}"]`);
      errEl.textContent = "";
      try {
        const result = await api.deleteProject(projectId);
        if (result.outcome === "pending_deletion") {
          alert(`Project is pending deletion. ${result.drainingNodeCount} node(s) are draining.`);
        }
        await loadProjects(app, tenantId);
      } catch (err) {
        errEl.textContent = err.message;
      }
    });
  });

  // Cancel deletion buttons
  app.querySelectorAll(".cancel-deletion-btn").forEach((btn) => {
    btn.addEventListener("click", async (e) => {
      e.stopPropagation();
      const projectId = btn.dataset.id;
      const errEl = app.querySelector(`[data-error-for="${projectId}"]`);
      errEl.textContent = "";
      try {
        await api.cancelDeletion(projectId);
        await loadProjects(app, tenantId);
      } catch (err) {
        errEl.textContent = err.message;
      }
    });
  });

  // Restore buttons
  app.querySelectorAll(".restore-btn").forEach((btn) => {
    btn.addEventListener("click", async (e) => {
      e.stopPropagation();
      const projectId = btn.dataset.id;
      const errEl = app.querySelector(`[data-error-for="${projectId}"]`);
      errEl.textContent = "";
      try {
        await api.restoreProject(projectId);
        await loadProjects(app, tenantId);
      } catch (err) {
        errEl.textContent = err.message;
      }
    });
  });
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

  const createBtn = app.querySelector("#createProjectBtn");
  let creating = false;
  async function handleCreate() {
    if (creating) return;
    creating = true;
    const name = app.querySelector("#projectNameInput").value.trim();
    const errEl = app.querySelector("#project-create-error");
    errEl.textContent = "";
    if (!name) {
      errEl.textContent = "Project name cannot be empty";
      creating = false;
      return;
    }
    createBtn.disabled = true;
    try {
      await api.createProject(tenantId, name);
      createForm.classList.add("hidden");
      showBtn.classList.remove("hidden");
      app.querySelector("#projectNameInput").value = "";
      await loadProjects(app, tenantId);
    } catch (e) {
      errEl.textContent = e.message;
    } finally {
      creating = false;
      createBtn.disabled = false;
    }
  }
  createBtn.addEventListener("click", handleCreate);

  app.querySelector("#projectNameInput").addEventListener("keydown", (e) => {
    if (e.key === "Enter") { e.preventDefault(); handleCreate(); }
  });
}

function escapeHtml(str) {
  const div = document.createElement("div");
  div.textContent = str;
  return div.innerHTML;
}

function escapeAttr(str) {
  return str.replace(/&/g, "&amp;").replace(/"/g, "&quot;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
}

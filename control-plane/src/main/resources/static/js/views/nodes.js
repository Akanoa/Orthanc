// Nodes view — enrolled nodes for a project

import * as api from '../api.js';
import { navigate } from '../router.js';

export async function renderNodes(app, params) {
  const tenantId = params.tenantId;
  const projectId = params.projectId;

  app.innerHTML = `
    <div class="toolbar">
      <div>
        <button id="backBtn">&larr; Back to projects</button>
      </div>
      <div id="project-header"><h1>Enrolled Nodes</h1></div>
    </div>
    <div class="section">
      <div id="node-list"><div class="loading">Loading...</div></div>
    </div>
  `;

  app.querySelector('#backBtn').addEventListener('click', () => {
    navigate(`#/tenants/${tenantId}/projects`);
  });

  await loadNodes(app, tenantId, projectId);
}

async function loadNodes(app, tenantId, projectId) {
  const listEl = app.querySelector('#node-list');

  try {
    // Fetch project name from tenant's project list
    const projects = await api.listProjects(tenantId);
    const project = projects.find(p => p.id === projectId);
    if (project) {
      app.querySelector('#project-header').innerHTML =
        `<h1>${escapeHtml(project.name)} — Nodes</h1>`;
    }

    const nodes = await api.listEnrolledNodes(projectId);
    if (nodes.length === 0) {
      listEl.innerHTML = `<div class="empty-state"><p>No nodes enrolled yet.</p></div>`;
      return;
    }

    listEl.innerHTML = nodes.map(n => `
      <div class="card card-static node-card">
        <div class="node-card-header">
          <span class="card-title node-hostname" title="${escapeAttr(n.hostname)}">${escapeHtml(n.hostname)}</span>
          <span class="badge badge-${statusClass(n.status)}">${escapeHtml(n.status)}</span>
        </div>
        <div class="node-card-details">
          <span class="node-resources">${n.reservedCpuCores} CPU &middot; ${formatRam(n.reservedRamMb)} RAM</span>
          ${n.agentVersion ? `<span class="node-version">v${escapeHtml(n.agentVersion)}</span>` : ''}
        </div>
        <div class="card-meta">
          Enrolled ${formatDate(n.enrolledAt)}${formatHeartbeat(n.lastHeartbeatAt)}${formatDecommissioned(n.decommissionedAt)}
        </div>
      </div>
    `).join('');
  } catch (e) {
    listEl.innerHTML = `
      <div class="error">${escapeHtml(e.message)}</div>
      <button id="retryBtn">Retry</button>
    `;
    app.querySelector('#retryBtn').addEventListener('click', () => {
      listEl.innerHTML = `<div class="loading">Loading...</div>`;
      loadNodes(app, tenantId, projectId);
    });
  }
}

function statusClass(status) {
  switch ((status || '').toUpperCase()) {
    case 'ACTIVE': return 'active';
    case 'DRAINING': return 'draining';
    case 'DECOMMISSIONED': return 'decommissioned';
    default: return 'decommissioned';
  }
}

function formatRam(mb) {
  if (mb >= 1024) return `${(mb / 1024).toFixed(1)} GB`;
  return `${mb} MB`;
}

function formatDate(iso) {
  if (!iso) return 'Unknown';
  return new Date(iso).toLocaleDateString();
}

function formatHeartbeat(iso) {
  if (!iso) return ' · Last heartbeat: Never';
  return ` · Last heartbeat: ${formatRelativeTime(iso)}`;
}

function formatDecommissioned(iso) {
  if (!iso) return '';
  return ` · Decommissioned ${formatDate(iso)}`;
}

function formatRelativeTime(iso) {
  const diff = Date.now() - new Date(iso).getTime();
  const seconds = Math.floor(diff / 1000);
  if (seconds < 60) return 'just now';
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60) return `${minutes}m ago`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours}h ago`;
  const days = Math.floor(hours / 24);
  return `${days}d ago`;
}

function escapeHtml(str) {
  const div = document.createElement('div');
  div.textContent = str;
  return div.innerHTML;
}

function escapeAttr(str) {
  return (str || '').replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
}

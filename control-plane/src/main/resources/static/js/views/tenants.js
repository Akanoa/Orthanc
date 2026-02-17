// Tenants view — tenant list, pending invitations, create tenant

import * as api from '../api.js';
import { navigate } from '../router.js';

function badgeClass(role) {
  const r = (role || '').toLowerCase();
  if (r === 'owner') return 'badge badge-owner';
  if (r === 'admin') return 'badge badge-admin';
  if (r === 'member') return 'badge badge-member';
  return 'badge badge-viewer';
}

export async function renderTenants(app) {
  app.innerHTML = `
    <div class="toolbar">
      <h1>My Tenants</h1>
      <button id="logoutBtn">Logout</button>
    </div>
    <div class="section" id="invitations-section"></div>
    <div class="section">
      <div class="section-header">
        <h2>Tenants</h2>
        <button id="showCreateBtn" class="primary small">+ Create Tenant</button>
      </div>
      <div id="create-form" class="hidden">
        <div class="form-inline">
          <input type="text" id="tenantNameInput" placeholder="Tenant name" />
          <button id="createBtn" class="primary">Create</button>
          <button id="cancelCreateBtn">Cancel</button>
        </div>
        <div id="create-error" class="error"></div>
      </div>
      <div id="tenant-list"><div class="loading">Loading...</div></div>
    </div>
  `;

  // Logout
  app.querySelector('#logoutBtn').addEventListener('click', async () => {
    try { await api.logout(); } catch (_) { /* ignore */ }
    navigate('#/login');
  });

  // Create tenant toggle
  const createForm = app.querySelector('#create-form');
  const showBtn = app.querySelector('#showCreateBtn');
  showBtn.addEventListener('click', () => {
    createForm.classList.remove('hidden');
    showBtn.classList.add('hidden');
    app.querySelector('#tenantNameInput').focus();
  });
  app.querySelector('#cancelCreateBtn').addEventListener('click', () => {
    createForm.classList.add('hidden');
    showBtn.classList.remove('hidden');
    app.querySelector('#tenantNameInput').value = '';
    app.querySelector('#create-error').textContent = '';
  });

  // Create tenant submit
  app.querySelector('#createBtn').addEventListener('click', async () => {
    const name = app.querySelector('#tenantNameInput').value.trim();
    const errEl = app.querySelector('#create-error');
    errEl.textContent = '';
    if (!name) {
      errEl.textContent = 'Tenant name cannot be empty';
      return;
    }
    try {
      const tenant = await api.createTenant(name);
      navigate(`#/tenants/${tenant.id}/projects`);
    } catch (e) {
      errEl.textContent = e.message;
    }
  });

  // Allow Enter key to submit
  app.querySelector('#tenantNameInput').addEventListener('keydown', (e) => {
    if (e.key === 'Enter') app.querySelector('#createBtn').click();
  });

  // Load data
  await Promise.all([loadTenants(app), loadInvitations(app)]);
}

async function loadTenants(app) {
  const listEl = app.querySelector('#tenant-list');
  try {
    const tenants = await api.listTenants();
    if (tenants.length === 0) {
      listEl.innerHTML = `<div class="empty-state"><p>No tenants yet.</p><p>Create one or accept an invitation to get started.</p></div>`;
      return;
    }
    listEl.innerHTML = tenants.map(t => `
      <div class="card" data-id="${t.id}">
        <div class="card-title">${escapeHtml(t.name)} <span class="${badgeClass(t.role)}">${escapeHtml(t.role)}</span></div>
        <div class="card-meta">Created ${new Date(t.createdAt).toLocaleDateString()}</div>
      </div>
    `).join('');
    listEl.querySelectorAll('.card').forEach(card => {
      card.addEventListener('click', () => {
        navigate(`#/tenants/${card.dataset.id}/projects`);
      });
    });
  } catch (e) {
    listEl.innerHTML = `<div class="error">${escapeHtml(e.message)}</div>`;
  }
}

async function loadInvitations(app) {
  const section = app.querySelector('#invitations-section');
  try {
    const invitations = await api.listInvitations();
    if (invitations.length === 0) {
      section.innerHTML = '';
      return;
    }
    section.innerHTML = `
      <h2>Pending Invitations</h2>
      <div id="invitation-list">
        ${invitations.map(inv => `
          <div class="card card-static" data-inv-id="${inv.id}">
            <div class="card-title">${escapeHtml(inv.tenantName || inv.tenantId)}</div>
            <div class="card-meta">Expires ${new Date(inv.expiresAt).toLocaleDateString()}</div>
            <div style="margin-top:8px">
              <button class="accept-btn primary small">Accept</button>
              <button class="decline-btn danger small">Decline</button>
            </div>
            <div class="inv-error error"></div>
          </div>
        `).join('')}
      </div>
    `;
    section.querySelectorAll('.card').forEach(card => {
      const invId = card.dataset.invId;
      card.querySelector('.accept-btn').addEventListener('click', async () => {
        try {
          await api.acceptInvitation(invId);
          await Promise.all([loadTenants(app), loadInvitations(app)]);
        } catch (e) {
          card.querySelector('.inv-error').textContent = e.message;
        }
      });
      card.querySelector('.decline-btn').addEventListener('click', async () => {
        try {
          await api.declineInvitation(invId);
          await loadInvitations(app);
        } catch (e) {
          card.querySelector('.inv-error').textContent = e.message;
        }
      });
    });
  } catch (e) {
    section.innerHTML = `<div class="error">${escapeHtml(e.message)}</div>`;
  }
}

function escapeHtml(str) {
  const div = document.createElement('div');
  div.textContent = str;
  return div.innerHTML;
}

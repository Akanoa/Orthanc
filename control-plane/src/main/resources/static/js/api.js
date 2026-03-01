// API client module — wraps fetch() for all REST endpoints

import { navigate } from "./router.js";

async function request(method, url, body) {
  const opts = {
    method,
    headers: {},
  };
  if (body !== undefined) {
    opts.headers["Content-Type"] = "application/json";
    opts.body = JSON.stringify(body);
  }
  const res = await fetch(url, opts);
  if (res.status === 401) {
    navigate("#/login");
    throw new Error("Not authenticated");
  }
  if (!res.ok) {
    let msg = `Request failed (${res.status})`;
    try {
      const err = await res.json();
      if (err.message) msg = err.message;
    } catch (_) {
      /* ignore parse errors */
    }
    throw new Error(msg);
  }
  const text = await res.text();
  return text ? JSON.parse(text) : null;
}

export function checkSession() {
  return request("GET", "/session");
}

export function listTenants() {
  return request("GET", "/api/v1/tenants");
}

export function createTenant(name) {
  return request("POST", "/api/v1/tenants", { name });
}

export function listInvitations() {
  return request("GET", "/api/v1/invitations");
}

export function acceptInvitation(id) {
  return request("POST", `/api/v1/invitations/${id}/accept`);
}

export function declineInvitation(id) {
  return request("POST", `/api/v1/invitations/${id}/decline`);
}

export function listProjects(tenantId, includeDeleted = false) {
  const qs = includeDeleted ? "?include_deleted=true" : "";
  return request("GET", `/api/v1/tenants/${tenantId}/projects${qs}`);
}

export function createProject(tenantId, name) {
  return request("POST", `/api/v1/tenants/${tenantId}/projects`, { name });
}

export function getProject(projectId) {
  return request("GET", `/api/v1/projects/${projectId}`);
}

export function renameProject(projectId, name) {
  return request("PUT", `/api/v1/projects/${projectId}`, { name });
}

export function deleteProject(projectId) {
  return request("DELETE", `/api/v1/projects/${projectId}`);
}

export function cancelDeletion(projectId) {
  return request("POST", `/api/v1/projects/${projectId}/cancel-deletion`);
}

export function restoreProject(projectId) {
  return request("POST", `/api/v1/projects/${projectId}/restore`);
}

export function listEnrolledNodes(projectId) {
  return request("GET", `/api/v1/projects/${projectId}/nodes`);
}

export function createProjectEnrollmentToken(projectId, { label, requestedCpuCores, requestedRamMb, requestedDiskStorageMb } = {}) {
  return request("POST", `/api/v1/projects/${projectId}/enrollment-tokens`, {
    label: label || null,
    requestedCpuCores: requestedCpuCores || null,
    requestedRamMb: requestedRamMb || null,
    requestedDiskStorageMb: requestedDiskStorageMb || null,
  });
}

export function unenrollNode(projectId, nodeId, reason) {
  return request("DELETE", `/api/v1/projects/${projectId}/nodes/${nodeId}`, {
    reason: reason || null,
  });
}

// --- Project Repositories ---

export function listRepositories(projectId) {
  return request("GET", `/api/v1/projects/${projectId}/repositories`);
}

export function addRepository(projectId, data) {
  return request("POST", `/api/v1/projects/${projectId}/repositories`, data);
}

export function updateRepository(projectId, repoId, data) {
  return request("PUT", `/api/v1/projects/${projectId}/repositories/${repoId}`, data);
}

export function removeRepository(projectId, repoId) {
  return request("DELETE", `/api/v1/projects/${projectId}/repositories/${repoId}`);
}

export function testRepositoryConnection(projectId, repoId) {
  return request("POST", `/api/v1/projects/${projectId}/repositories/${repoId}/test-connection`);
}

// --- AI Credentials ---

export function listAiCredentials(projectId) {
  return request("GET", `/api/v1/projects/${projectId}/ai-credentials`);
}

export function addAiCredential(projectId, data) {
  return request("POST", `/api/v1/projects/${projectId}/ai-credentials`, data);
}

export function updateAiCredential(projectId, credentialId, data) {
  return request("PUT", `/api/v1/projects/${projectId}/ai-credentials/${credentialId}`, data);
}

export function removeAiCredential(projectId, credentialId) {
  return request("DELETE", `/api/v1/projects/${projectId}/ai-credentials/${credentialId}`);
}

export function fetchAiCredentialModels(projectId, credentialId) {
  return request("POST", `/api/v1/projects/${projectId}/ai-credentials/${credentialId}/models`);
}

// --- Agent Roles ---

export function listAgentRoles(projectId) {
  return request("GET", `/api/v1/projects/${projectId}/agent-roles`);
}

export function addAgentRole(projectId, data) {
  return request("POST", `/api/v1/projects/${projectId}/agent-roles`, data);
}

export function updateAgentRole(projectId, roleId, data) {
  return request("PUT", `/api/v1/projects/${projectId}/agent-roles/${roleId}`, data);
}

export function removeAgentRole(projectId, roleId, confirmCascade = false) {
  const qs = confirmCascade ? "?confirm=true" : "";
  return request("DELETE", `/api/v1/projects/${projectId}/agent-roles/${roleId}${qs}`);
}

// --- Permissions ---

export function fetchPermissions() {
  return request("GET", "/api/v1/permissions");
}

// --- AI Providers ---

export function listAiProviders(projectId) {
  return request("GET", `/api/v1/projects/${projectId}/ai-providers`);
}

export function addAiProvider(projectId, data) {
  return request("POST", `/api/v1/projects/${projectId}/ai-providers`, data);
}

export function updateAiProvider(projectId, providerId, data) {
  return request("PUT", `/api/v1/projects/${projectId}/ai-providers/${providerId}`, data);
}

export function removeAiProvider(projectId, providerId) {
  return request("DELETE", `/api/v1/projects/${projectId}/ai-providers/${providerId}`);
}

export function testAiProviderConnection(projectId, providerId) {
  return request("POST", `/api/v1/projects/${projectId}/ai-providers/${providerId}/test-connection`);
}

// --- Agents ---

export function listAgents(projectId) {
  return request("GET", `/api/v1/projects/${projectId}/agents`);
}

export function createAgent(projectId, roleId, providerId, personaName) {
  const data = { role_id: roleId, provider_id: providerId };
  if (personaName) data.persona_name = personaName;
  return request("POST", `/api/v1/projects/${projectId}/agents`, data);
}

export function updateAgent(projectId, agentId, personaName) {
  return request("PUT", `/api/v1/projects/${projectId}/agents/${agentId}`, { persona_name: personaName });
}

export function deleteAgent(projectId, agentId) {
  return request("DELETE", `/api/v1/projects/${projectId}/agents/${agentId}`);
}

// --- Chat ---

export function getMessages(projectId, agentId, { limit, before } = {}) {
  const params = new URLSearchParams();
  if (limit != null) params.set("limit", limit);
  if (before != null) params.set("before", before);
  const qs = params.toString();
  const url = `/api/v1/projects/${projectId}/chat/${agentId}/messages${qs ? `?${qs}` : ""}`;
  return request("GET", url);
}

export function sendMessage(projectId, agentId, content) {
  return request("POST", `/api/v1/projects/${projectId}/chat/${agentId}/messages`, { content });
}

export function logout() {
  return request("POST", "/session/logout");
}

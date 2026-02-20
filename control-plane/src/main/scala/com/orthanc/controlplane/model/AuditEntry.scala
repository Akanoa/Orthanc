package com.orthanc.controlplane.model

import java.time.Instant
import java.util.UUID

enum AuditAction(val value: String):
  case AccountCreated extends AuditAction("ACCOUNT_CREATED")
  case AccountDeactivated extends AuditAction("ACCOUNT_DEACTIVATED")
  case AccountReactivated extends AuditAction("ACCOUNT_REACTIVATED")
  case CredentialAdded extends AuditAction("CREDENTIAL_ADDED")
  case CredentialRevoked extends AuditAction("CREDENTIAL_REVOKED")
  case TenantCreated extends AuditAction("TENANT_CREATED")
  case TenantUpdated extends AuditAction("TENANT_UPDATED")
  case TenantDeleted extends AuditAction("TENANT_DELETED")
  case MemberInvited extends AuditAction("MEMBER_INVITED")
  case MemberJoined extends AuditAction("MEMBER_JOINED")
  case MemberRoleChanged extends AuditAction("MEMBER_ROLE_CHANGED")
  case MemberRemoved extends AuditAction("MEMBER_REMOVED")
  case MemberLeft extends AuditAction("MEMBER_LEFT")
  case InvitationRevoked extends AuditAction("INVITATION_REVOKED")
  case ProjectCreated extends AuditAction("PROJECT_CREATED")
  case ProjectUpdated extends AuditAction("PROJECT_UPDATED")
  case ProjectDeleted extends AuditAction("PROJECT_DELETED")
  case EnrollmentTokenCreated extends AuditAction("ENROLLMENT_TOKEN_CREATED")
  case EnrollmentTokenRevoked extends AuditAction("ENROLLMENT_TOKEN_REVOKED")
  case NodeEnrolled extends AuditAction("NODE_ENROLLED")
  case NodeUnenrolled extends AuditAction("NODE_UNENROLLED")
  case NodeDecommissioned extends AuditAction("NODE_DECOMMISSIONED")
  case NodeCredentialIssued extends AuditAction("NODE_CREDENTIAL_ISSUED")
  case NodeScopeNarrowed extends AuditAction("NODE_SCOPE_NARROWED")
  case ProjectDeletionRequested extends AuditAction("PROJECT_DELETION_REQUESTED")
  case ProjectDeletionCancelled extends AuditAction("PROJECT_DELETION_CANCELLED")
  case ProjectSoftDeleted extends AuditAction("PROJECT_SOFT_DELETED")
  case ProjectRestored extends AuditAction("PROJECT_RESTORED")

enum ResourceType(val value: String):
  case Account extends ResourceType("ACCOUNT")
  case Credential extends ResourceType("CREDENTIAL")
  case Tenant extends ResourceType("TENANT")
  case TenantMember extends ResourceType("TENANT_MEMBER")
  case Invitation extends ResourceType("INVITATION")
  case Project extends ResourceType("PROJECT")
  case EnrollmentToken extends ResourceType("ENROLLMENT_TOKEN")
  case Node extends ResourceType("NODE")

final case class AuditEntry(
    id: UUID,
    actorId: UUID,
    tenantId: Option[UUID],
    action: String,
    resourceType: String,
    resourceId: UUID,
    details: Option[String], // JSON string
    createdAt: Instant
)

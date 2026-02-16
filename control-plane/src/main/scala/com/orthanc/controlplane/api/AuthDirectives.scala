package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.{
  AuthorizationService,
  AuthorizedMembership,
  SessionManager
}
import com.orthanc.controlplane.model.{ErrorResponse, Permission}

import java.util.UUID

/** Reusable authentication and authorization helpers for Tapir endpoints.
  *
  * Provides:
  *   - `authenticateSession`: extracts accountId from session cookie
  *   - `authorizeForTenant`: extracts accountId + validates tenant membership
  *     with required permission
  *   - `requireTenantMembership`: extracts accountId + validates tenant
  *     membership (no specific permission)
  *
  * Cross-tenant access returns 404 (not 403) to avoid leaking tenant existence.
  */
object AuthDirectives:

  /** Validate a session cookie and return the accountId, or an ErrorResponse.
    */
  def authenticateSession(
      sessionManager: SessionManager,
      sessionCookie: Option[String]
  ): Either[ErrorResponse, UUID] =
    sessionCookie
      .flatMap(sessionManager.validate)
      .map(data => Right(data.accountId))
      .getOrElse(
        Left(ErrorResponse(401, "Unauthorized", "Not authenticated"))
      )

  /** Validate session + require a specific permission in the given tenant.
    * Returns 404 for non-members (cross-tenant isolation).
    */
  def authorizeForTenant(
      sessionManager: SessionManager,
      authorizationService: AuthorizationService,
      sessionCookie: Option[String],
      tenantId: UUID,
      permission: Permission
  ): Either[ErrorResponse, AuthorizedMembership] =
    for
      accountId <- authenticateSession(sessionManager, sessionCookie)
      membership <- authorizationService
        .authorize(accountId, tenantId, permission)
        .left
        .map(reason => ErrorResponse(404, "Not Found", "Resource not found"))
    yield membership

  /** Validate session + require membership in the given tenant (any role).
    * Returns 404 for non-members (cross-tenant isolation).
    */
  def requireTenantMembership(
      sessionManager: SessionManager,
      authorizationService: AuthorizationService,
      sessionCookie: Option[String],
      tenantId: UUID
  ): Either[ErrorResponse, AuthorizedMembership] =
    for
      accountId <- authenticateSession(sessionManager, sessionCookie)
      membership <- authorizationService
        .requireMembership(accountId, tenantId)
        .left
        .map(reason => ErrorResponse(404, "Not Found", "Resource not found"))
    yield membership

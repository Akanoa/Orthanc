package com.orthanc.controlplane.auth

import com.orthanc.controlplane.model.{Permission, TenantRole}
import com.typesafe.scalalogging.LazyLogging
import net.logstash.logback.argument.StructuredArguments.kv
import scalikejdbc.*

import java.util.UUID

/** Membership info returned on successful authorization. */
final case class AuthorizedMembership(
    membershipId: UUID,
    accountId: UUID,
    tenantId: UUID,
    role: TenantRole,
    displayName: Option[String]
)

/** RBAC authorization service.
  *
  * Enforces permission checks by looking up the caller's tenant membership and
  * verifying the required permission against their role. Emits structured WARN
  * logs on denial per FR-020a. Cross-tenant requests that find no membership
  * return Left (the caller should map this to 404, not 403, to avoid leaking
  * tenant existence).
  */
class AuthorizationService extends LazyLogging:

  /** Check that accountId has the required permission in the given tenant.
    *
    * @return
    *   Right(membership) on success, Left(reason) on denial
    */
  def authorize(
      accountId: UUID,
      tenantId: UUID,
      permission: Permission
  ): Either[String, AuthorizedMembership] =
    val maybeMembership = DB.readOnly { implicit session =>
      sql"""SELECT id, account_id, tenant_id, role, display_name
            FROM tenant_memberships
            WHERE account_id = ${accountId.toString}::uuid
              AND tenant_id = ${tenantId.toString}::uuid"""
        .map { rs =>
          AuthorizedMembership(
            membershipId = UUID.fromString(rs.string("id")),
            accountId = UUID.fromString(rs.string("account_id")),
            tenantId = UUID.fromString(rs.string("tenant_id")),
            role = TenantRole
              .fromString(rs.string("role"))
              .getOrElse(TenantRole.Viewer),
            displayName = rs.stringOpt("display_name")
          )
        }
        .single
        .apply()
    }

    maybeMembership match
      case None =>
        logger.warn(
          "Authorization denied: {} {} {} {}",
          kv("actor", accountId),
          kv("tenant", tenantId),
          kv("action", permission),
          kv("reason", "no_membership")
        )
        Left("Not a member of this tenant")

      case Some(membership) =>
        if TenantRole.hasPermission(membership.role, permission) then
          Right(membership)
        else
          logger.warn(
            "Authorization denied: {} {} {} {} {}",
            kv("actor", accountId),
            kv("tenant", tenantId),
            kv("action", permission),
            kv("role", membership.role),
            kv("reason", "insufficient_permissions")
          )
          Left("Insufficient permissions")

  /** Check membership only (no specific permission required). Used for
    * endpoints that just require being a tenant member.
    */
  def requireMembership(
      accountId: UUID,
      tenantId: UUID
  ): Either[String, AuthorizedMembership] =
    val maybeMembership = DB.readOnly { implicit session =>
      sql"""SELECT id, account_id, tenant_id, role, display_name
            FROM tenant_memberships
            WHERE account_id = ${accountId.toString}::uuid
              AND tenant_id = ${tenantId.toString}::uuid"""
        .map { rs =>
          AuthorizedMembership(
            membershipId = UUID.fromString(rs.string("id")),
            accountId = UUID.fromString(rs.string("account_id")),
            tenantId = UUID.fromString(rs.string("tenant_id")),
            role = TenantRole
              .fromString(rs.string("role"))
              .getOrElse(TenantRole.Viewer),
            displayName = rs.stringOpt("display_name")
          )
        }
        .single
        .apply()
    }

    maybeMembership match
      case None =>
        logger.warn(
          "Authorization denied: {} {} {}",
          kv("actor", accountId),
          kv("tenant", tenantId),
          kv("reason", "no_membership")
        )
        Left("Not a member of this tenant")
      case Some(membership) =>
        Right(membership)

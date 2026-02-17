package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.{AuditAction, ResourceType}
import com.orthanc.controlplane.repository.AuditRepository
import com.typesafe.scalalogging.LazyLogging
import scalikejdbc.*

import java.security.{MessageDigest, SecureRandom}
import java.util.UUID

/** Enrollment scope management for node enrollment tokens.
  *
  * Extends ADR-0017 enrollment with tenant-level vs project-level scoping. This
  * service requires the enrollment_tokens and node_registrations tables from
  * ADR-0017 to be present (with the V007 scope extensions applied).
  */
class EnrollmentScopeService(
    auditRepository: AuditRepository
) extends LazyLogging:

  private val secureRandom = new SecureRandom()

  private def generateSecretHash(): Array[Byte] =
    val secret = new Array[Byte](32)
    secureRandom.nextBytes(secret)
    MessageDigest.getInstance("SHA-256").digest(secret)

  /** Create a tenant-scoped enrollment token. Requires
    * CreateTenantEnrollmentToken permission (Admin/Owner).
    */
  def createTenantScopedToken(
      accountId: UUID,
      tenantId: UUID,
      label: Option[String] = None
  ): Either[String, UUID] =
    DB.localTx { implicit session =>
      val tokenId = UUID.randomUUID()
      try
        val secretHash = generateSecretHash()
        sql"""INSERT INTO enrollment_tokens (id, tenant_id, enrollment_scope, secret_hash, label, created_by)
              VALUES (${tokenId.toString}::uuid, ${tenantId.toString}::uuid, 'TENANT',
                      $secretHash, $label, ${accountId.toString}::uuid)""".update
          .apply()

        auditRepository.insert(
          actorId = accountId,
          tenantId = Some(tenantId),
          action = AuditAction.EnrollmentTokenCreated.value,
          resourceType = ResourceType.EnrollmentToken.value,
          resourceId = tokenId,
          details = Some(s"""{"scope":"TENANT"}""")
        )
        Right(tokenId)
      catch
        case ex: java.sql.SQLException =>
          logger.error("Failed to create tenant-scoped token", ex)
          Left(
            "Failed to create enrollment token. Enrollment tables may not be available."
          )
    }

  /** Create a project-scoped enrollment token. Requires project owner or
    * Admin/Owner with CreateProjectEnrollmentToken.
    */
  def createProjectScopedToken(
      accountId: UUID,
      projectId: UUID,
      tenantId: UUID,
      label: Option[String] = None
  ): Either[String, UUID] =
    DB.localTx { implicit session =>
      val tokenId = UUID.randomUUID()
      try
        val secretHash = generateSecretHash()
        sql"""INSERT INTO enrollment_tokens (id, project_id, enrollment_scope, secret_hash, label, created_by)
              VALUES (${tokenId.toString}::uuid, ${projectId.toString}::uuid, 'PROJECT',
                      $secretHash, $label, ${accountId.toString}::uuid)""".update
          .apply()

        auditRepository.insert(
          actorId = accountId,
          tenantId = Some(tenantId),
          action = AuditAction.EnrollmentTokenCreated.value,
          resourceType = ResourceType.EnrollmentToken.value,
          resourceId = tokenId,
          details = Some(
            s"""{"scope":"PROJECT","project_id":"$projectId"}"""
          )
        )
        Right(tokenId)
      catch
        case ex: java.sql.SQLException =>
          logger.error("Failed to create project-scoped token", ex)
          Left(
            "Failed to create enrollment token. Enrollment tables may not be available."
          )
    }

  /** Narrow a node's scope from TENANT to PROJECT. Rejects if already
    * PROJECT-scoped (409).
    */
  def narrowNodeScope(
      accountId: UUID,
      nodeId: UUID,
      projectId: UUID,
      tenantId: UUID
  ): Either[String, Unit] =
    DB.localTx { implicit session =>
      try
        val currentScope =
          sql"""SELECT enrollment_scope FROM node_registrations
                WHERE id = ${nodeId.toString}::uuid"""
            .map(_.string("enrollment_scope"))
            .single
            .apply()

        currentScope match
          case None            => Left("Node not found")
          case Some("PROJECT") =>
            Left("Node is already project-scoped")
          case Some("TENANT") =>
            sql"""UPDATE node_registrations
                  SET enrollment_scope = 'PROJECT',
                      project_id = ${projectId.toString}::uuid,
                      tenant_id = NULL
                  WHERE id = ${nodeId.toString}::uuid""".update.apply()

            auditRepository.insert(
              actorId = accountId,
              tenantId = Some(tenantId),
              action = AuditAction.NodeScopeNarrowed.value,
              resourceType = ResourceType.Node.value,
              resourceId = nodeId,
              details = Some(
                s"""{"from":"TENANT","to":"PROJECT","project_id":"$projectId"}"""
              )
            )
            Right(())
          case Some(other) =>
            Left(s"Unknown scope: $other")
      catch
        case ex: java.sql.SQLException =>
          logger.error("Failed to narrow node scope", ex)
          Left(
            "Failed to narrow node scope. Enrollment tables may not be available."
          )
    }

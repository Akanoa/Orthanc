package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.{
  AuditAction,
  Permission,
  Project,
  ResourceType,
  TenantRole
}
import com.orthanc.controlplane.repository.{
  AuditRepository,
  EnrollmentTokenRepository,
  MembershipRepository,
  NodeRegistrationRepository,
  ProjectRepository
}
import com.typesafe.scalalogging.LazyLogging
import scalikejdbc.*

import java.time.Instant
import java.util.UUID

/** Outcome of a deleteProject request. */
enum DeleteOutcome:
  case Deleted
  case PendingDeletion
  case AlreadyPending

case class DeleteResult(outcome: DeleteOutcome, drainingNodeCount: Int)

class ProjectService(
    projectRepository: ProjectRepository,
    membershipRepository: MembershipRepository,
    auditRepository: AuditRepository,
    enrollmentTokenRepository: EnrollmentTokenRepository,
    nodeRegistrationRepository: NodeRegistrationRepository,
    agentRoleService: AgentRoleService
) extends LazyLogging:

  /** Create a project. Requires CreateProject permission (Member+).
    * Seeds default agent roles after successful creation (FR-005: seeding
    * failure does not block project creation).
    */
  def createProject(
      accountId: UUID,
      tenantId: UUID,
      name: String
  ): Either[String, Project] =
    val result = DB.localTx { implicit session =>
      val now = Instant.now()
      val projectId = UUID.randomUUID()
      val project = Project(
        id = projectId,
        tenantId = tenantId,
        name = name,
        ownerId = accountId,
        createdAt = now,
        updatedAt = now
      )
      try
        projectRepository.insert(project)
        auditRepository.insert(
          actorId = accountId,
          tenantId = Some(tenantId),
          action = AuditAction.ProjectCreated.value,
          resourceType = ResourceType.Project.value,
          resourceId = projectId
        )
        Right(project)
      catch
        case ex: java.sql.SQLException
            if ex.getMessage.contains("unique") || ex.getMessage
              .contains("duplicate") =>
          Left("A project with this name already exists in this tenant")
    }
    // Seed default roles outside the transaction — failure must not block creation
    result.foreach(project => agentRoleService.seedDefaultRoles(project.id, accountId))
    result

  /** Get a project, verifying it belongs to the expected tenant. */
  def getProject(
      projectId: UUID,
      tenantId: UUID
  ): Either[String, Project] =
    DB.readOnly { implicit session =>
      projectRepository.findById(projectId) match
        case Some(p) if p.tenantId == tenantId => Right(p)
        case _                                 => Left("Project not found")
    }

  /** Get a project by ID without tenant check (for auth lookup). */
  def getProjectForAuth(projectId: UUID): Either[String, Project] =
    DB.readOnly { implicit session =>
      projectRepository.findById(projectId).toRight("Project not found")
    }

  def listProjects(
      tenantId: UUID,
      includeDeleted: Boolean = false
  ): List[Project] =
    DB.readOnly { implicit session =>
      if includeDeleted then projectRepository.findByTenantIdIncludeDeleted(tenantId)
      else projectRepository.findByTenantId(tenantId)
    }

  /** Update project name. Requires project owner OR ManageAnyProject
    * (Admin/Owner). Rejects rename if project is not ACTIVE.
    */
  def updateProject(
      accountId: UUID,
      projectId: UUID,
      tenantId: UUID,
      name: String,
      hasManageAnyProject: Boolean
  ): Either[String, Project] =
    val trimmedName = name.trim
    if trimmedName.isEmpty then return Left("Project name must not be empty")
    if trimmedName.length > 255 then
      return Left("Project name must be at most 255 characters")
    DB.localTx { implicit session =>
      projectRepository.findById(projectId) match
        case None => Left("Project not found")
        case Some(project) if project.tenantId != tenantId =>
          Left("Project not found")
        case Some(project) =>
          if project.status != "ACTIVE" then
            Left(
              "Cannot rename a project that is pending deletion or deleted"
            )
          else if project.ownerId != accountId && !hasManageAnyProject then
            Left(
              "Only the project owner or Admin/Owner can update this project"
            )
          else
            try
              projectRepository.update(projectId, trimmedName)
              auditRepository.insert(
                actorId = accountId,
                tenantId = Some(tenantId),
                action = AuditAction.ProjectUpdated.value,
                resourceType = ResourceType.Project.value,
                resourceId = projectId,
                details = Some(
                  s"""{"old_name":"${project.name}","new_name":"$trimmedName"}"""
                )
              )
              Right(project.copy(name = trimmedName, updatedAt = Instant.now()))
            catch
              case ex: java.sql.SQLException
                  if ex.getMessage.contains("unique") || ex.getMessage
                    .contains("duplicate") =>
                Left(
                  "A project with this name already exists in this tenant"
                )
    }

  /** Request project deletion. Soft-delete lifecycle:
    * - No project-scoped nodes: immediate DELETED
    * - Has project-scoped nodes: PENDING_DELETION + drain nodes + suspend tokens
    * - Already PENDING_DELETION: idempotent (returns AlreadyPending)
    * - Already DELETED: error
    */
  def deleteProject(
      accountId: UUID,
      projectId: UUID,
      tenantId: UUID,
      hasManageAnyProject: Boolean
  ): Either[String, DeleteResult] =
    DB.localTx { implicit session =>
      projectRepository.findById(projectId) match
        case None => Left("Project not found")
        case Some(project) if project.tenantId != tenantId =>
          Left("Project not found")
        case Some(project) =>
          if project.ownerId != accountId && !hasManageAnyProject then
            Left(
              "Only the project owner or Admin/Owner can delete this project"
            )
          else
            project.status match
              case "DELETED" =>
                Left("Project is already deleted")
              case "PENDING_DELETION" =>
                Right(DeleteResult(DeleteOutcome.AlreadyPending, 0))
              case "ACTIVE" =>
                val nonDecommCount =
                  nodeRegistrationRepository.countNonDecommissionedByProject(
                    projectId
                  )
                if nonDecommCount == 0 then
                  projectRepository.softDeleteImmediate(projectId, accountId)
                  enrollmentTokenRepository.suspendByProjectId(projectId)
                  auditRepository.insert(
                    actorId = accountId,
                    tenantId = Some(tenantId),
                    action = AuditAction.ProjectSoftDeleted.value,
                    resourceType = ResourceType.Project.value,
                    resourceId = projectId,
                    details = Some("""{"trigger":"immediate_no_nodes"}""")
                  )
                  Right(DeleteResult(DeleteOutcome.Deleted, 0))
                else
                  projectRepository.requestDeletion(projectId, accountId)
                  val drainedIds =
                    nodeRegistrationRepository.drainProjectScopedNodes(
                      projectId
                    )
                  enrollmentTokenRepository.suspendByProjectId(projectId)
                  auditRepository.insert(
                    actorId = accountId,
                    tenantId = Some(tenantId),
                    action = AuditAction.ProjectDeletionRequested.value,
                    resourceType = ResourceType.Project.value,
                    resourceId = projectId,
                    details = Some(
                      s"""{"draining_nodes":${drainedIds.size}}"""
                    )
                  )
                  logger.info(
                    "Project {} deletion requested: {} node(s) draining",
                    projectId,
                    drainedIds.size
                  )
                  Right(
                    DeleteResult(
                      DeleteOutcome.PendingDeletion,
                      drainedIds.size
                    )
                  )
              case other =>
                Left(s"Unexpected project status: $other")
    }

  /** Cancel a pending deletion. Restores project to ACTIVE, un-drains nodes,
    * reactivates suspended tokens.
    */
  def cancelDeletion(
      accountId: UUID,
      projectId: UUID,
      tenantId: UUID,
      hasManageAnyProject: Boolean
  ): Either[String, Project] =
    DB.localTx { implicit session =>
      projectRepository.findById(projectId) match
        case None => Left("Project not found")
        case Some(project) if project.tenantId != tenantId =>
          Left("Project not found")
        case Some(project) =>
          if project.ownerId != accountId && !hasManageAnyProject then
            Left(
              "Only the project owner or Admin/Owner can cancel deletion"
            )
          else if project.status != "PENDING_DELETION" then
            Left("Project is not pending deletion")
          else
            projectRepository.cancelDeletion(projectId)
            nodeRegistrationRepository.restoreDrainingToActive(projectId)
            enrollmentTokenRepository.reactivateByProjectId(projectId)
            auditRepository.insert(
              actorId = accountId,
              tenantId = Some(tenantId),
              action = AuditAction.ProjectDeletionCancelled.value,
              resourceType = ResourceType.Project.value,
              resourceId = projectId
            )
            Right(
              project.copy(
                status = "ACTIVE",
                deletionRequestedAt = None,
                deletionRequestedBy = None,
                updatedAt = Instant.now()
              )
            )
    }

  /** Restore a soft-deleted project to ACTIVE. Name conflict is caught by the
    * partial unique index.
    */
  def restoreProject(
      accountId: UUID,
      projectId: UUID,
      tenantId: UUID,
      hasManageAnyProject: Boolean
  ): Either[String, Project] =
    DB.localTx { implicit session =>
      projectRepository.findById(projectId) match
        case None => Left("Project not found")
        case Some(project) if project.tenantId != tenantId =>
          Left("Project not found")
        case Some(project) =>
          if project.ownerId != accountId && !hasManageAnyProject then
            Left(
              "Only the project owner or Admin/Owner can restore this project"
            )
          else if project.status != "DELETED" then
            Left("Only deleted projects can be restored")
          else
            try
              projectRepository.restore(projectId)
              auditRepository.insert(
                actorId = accountId,
                tenantId = Some(tenantId),
                action = AuditAction.ProjectRestored.value,
                resourceType = ResourceType.Project.value,
                resourceId = projectId
              )
              Right(
                project.copy(
                  status = "ACTIVE",
                  deletedAt = None,
                  deletionRequestedAt = None,
                  deletionRequestedBy = None,
                  updatedAt = Instant.now()
                )
              )
            catch
              case ex: java.sql.SQLException
                  if ex.getMessage.contains("unique") || ex.getMessage
                    .contains("duplicate") =>
                Left(
                  "A project with this name already exists in this tenant"
                )
    }

  /** Count non-decommissioned project-scoped nodes for a project. */
  def countDrainingNodes(projectId: UUID): Long =
    DB.readOnly { implicit session =>
      nodeRegistrationRepository.countNonDecommissionedByProject(projectId)
    }

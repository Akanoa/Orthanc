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
  MembershipRepository,
  ProjectRepository
}
import com.typesafe.scalalogging.LazyLogging
import scalikejdbc.*

import java.time.Instant
import java.util.UUID

class ProjectService(
    projectRepository: ProjectRepository,
    membershipRepository: MembershipRepository,
    auditRepository: AuditRepository
) extends LazyLogging:

  /** Create a project. Requires CreateProject permission (Member+). */
  def createProject(
      accountId: UUID,
      tenantId: UUID,
      name: String
  ): Either[String, Project] =
    DB.localTx { implicit session =>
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

  def listProjects(tenantId: UUID): List[Project] =
    DB.readOnly { implicit session =>
      projectRepository.findByTenantId(tenantId)
    }

  /** Update project name. Requires project owner OR ManageAnyProject
    * (Admin/Owner).
    */
  def updateProject(
      accountId: UUID,
      projectId: UUID,
      tenantId: UUID,
      name: String,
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
              "Only the project owner or Admin/Owner can update this project"
            )
          else
            try
              projectRepository.update(projectId, name)
              auditRepository.insert(
                actorId = accountId,
                tenantId = Some(tenantId),
                action = AuditAction.ProjectUpdated.value,
                resourceType = ResourceType.Project.value,
                resourceId = projectId,
                details = Some(
                  s"""{"old_name":"${project.name}","new_name":"$name"}"""
                )
              )
              Right(project.copy(name = name, updatedAt = Instant.now()))
            catch
              case ex: java.sql.SQLException
                  if ex.getMessage.contains("unique") || ex.getMessage
                    .contains("duplicate") =>
                Left(
                  "A project with this name already exists in this tenant"
                )
    }

  /** Delete project. Requires project owner OR ManageAnyProject (Admin/Owner).
    * Decommissions project-scoped nodes before deletion (T051). Tenant-scoped
    * nodes remain enrolled at the tenant level per spec edge cases.
    */
  def deleteProject(
      accountId: UUID,
      projectId: UUID,
      tenantId: UUID,
      hasManageAnyProject: Boolean
  ): Either[String, Unit] =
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
            // Decommission project-scoped nodes (ADR-0017 tables may not exist)
            val decommissionedCount =
              decommissionProjectScopedNodes(projectId)
            if decommissionedCount > 0 then
              logger.info(
                "Decommissioned {} project-scoped node(s) for project {}",
                decommissionedCount,
                projectId
              )

            projectRepository.delete(projectId)
            auditRepository.insert(
              actorId = accountId,
              tenantId = Some(tenantId),
              action = AuditAction.ProjectDeleted.value,
              resourceType = ResourceType.Project.value,
              resourceId = projectId,
              details =
                if decommissionedCount > 0 then
                  Some(
                    s"""{"decommissioned_nodes":$decommissionedCount}"""
                  )
                else None
            )
            Right(())
    }

  /** Mark all project-scoped nodes as DECOMMISSIONED. Returns the count of
    * affected rows. Returns 0 if node_registrations table does not exist
    * (ADR-0017 not yet implemented).
    */
  private def decommissionProjectScopedNodes(projectId: UUID)(using
      DBSession
  ): Int =
    try sql"""UPDATE node_registrations
            SET status = 'DECOMMISSIONED'
            WHERE project_id = ${projectId.toString}::uuid
              AND enrollment_scope = 'PROJECT'
              AND status != 'DECOMMISSIONED'""".update.apply()
    catch case _: java.sql.SQLException => 0

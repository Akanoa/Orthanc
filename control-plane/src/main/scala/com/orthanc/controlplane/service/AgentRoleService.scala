package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.{AgentRoleResponse, AuditAction, ResourceType}
import com.orthanc.controlplane.repository.{AgentRoleRepository, AuditRepository}
import com.typesafe.scalalogging.LazyLogging
import io.circe.Json
import io.circe.syntax.*
import scalikejdbc.*

import java.util.UUID

class AgentRoleService(
    agentRoleRepository: AgentRoleRepository,
    projectRepository: com.orthanc.controlplane.repository.ProjectRepository,
    auditRepository: AuditRepository
) extends LazyLogging:

  private def validateLabel(label: String): Either[String, Unit] =
    if label.trim.isEmpty then Left("Label must not be empty")
    else if label.length > 100 then Left("Label must be 100 characters or fewer")
    else Right(())

  private def validateContext(context: Option[String]): Either[String, Unit] =
    context match
      case Some(c) if c.length > 5000 => Left("Default context must be 5000 characters or fewer")
      case _ => Right(())

  private def checkProjectOwnership(
      accountId: UUID,
      projectId: UUID,
      tenantId: UUID,
      hasManageAnyProject: Boolean
  )(implicit session: DBSession): Either[String, Unit] =
    projectRepository.findById(projectId) match
      case None => Left("Project not found")
      case Some(project) if project.tenantId != tenantId => Left("Project not found")
      case Some(project) =>
        if hasManageAnyProject || project.ownerId == accountId then Right(())
        else Left("Not authorized: project owner or ManageAnyProject permission required")

  def addRole(
      accountId: UUID,
      projectId: UUID,
      tenantId: UUID,
      label: String,
      defaultContext: Option[String],
      hasManageAnyProject: Boolean
  ): Either[String, AgentRoleResponse] =
    for
      _ <- validateLabel(label)
      _ <- validateContext(defaultContext)
      result <- DB.localTx { implicit session =>
        checkProjectOwnership(accountId, projectId, tenantId, hasManageAnyProject) match
          case Left(err) => Left(err)
          case Right(_) =>
            agentRoleRepository.findByProjectIdAndLabel(projectId, label) match
              case Some(_) => Left(s"Role with label '$label' already exists in this project")
              case None =>
                val cleanContext = defaultContext.map(_.trim).filter(_.nonEmpty)
                val entity = agentRoleRepository.insert(projectId, label.trim, cleanContext, accountId)
                auditRepository.insert(
                  accountId, Some(tenantId),
                  AuditAction.ProjectUpdated.value,
                  ResourceType.Project.value,
                  projectId,
                  Some(Json.obj("action" -> "agent_role_added".asJson, "label" -> label.trim.asJson).noSpaces)
                )
                Right(AgentRoleResponse(
                  id = entity.id,
                  project_id = entity.projectId,
                  label = entity.label,
                  default_context = entity.defaultContext,
                  provider_count = 0,
                  created_at = entity.createdAt,
                  updated_at = entity.updatedAt
                ))
      }
    yield result

  def listRoles(
      projectId: UUID,
      tenantId: UUID
  ): Either[String, List[AgentRoleResponse]] =
    DB.readOnly { implicit session =>
      projectRepository.findById(projectId) match
        case None => Left("Project not found")
        case Some(project) if project.tenantId != tenantId => Left("Project not found")
        case Some(_) =>
          val entities = agentRoleRepository.findByProjectId(projectId)
          Right(entities.map { e =>
            val count = agentRoleRepository.countProvidersByRoleId(e.id)
            AgentRoleResponse(
              id = e.id,
              project_id = e.projectId,
              label = e.label,
              default_context = e.defaultContext,
              provider_count = count,
              created_at = e.createdAt,
              updated_at = e.updatedAt
            )
          })
    }

  def updateRole(
      accountId: UUID,
      projectId: UUID,
      roleId: UUID,
      tenantId: UUID,
      label: Option[String],
      defaultContext: Option[String],
      hasManageAnyProject: Boolean
  ): Either[String, AgentRoleResponse] =
    for
      _ <- label.map(validateLabel).getOrElse(Right(()))
      _ <- defaultContext.map(c => validateContext(Some(c))).getOrElse(Right(()))
      result <- DB.localTx { implicit session =>
        checkProjectOwnership(accountId, projectId, tenantId, hasManageAnyProject) match
          case Left(err) => Left(err)
          case Right(_) =>
            agentRoleRepository.findById(roleId) match
              case None => Left("Role not found")
              case Some(existing) if existing.projectId != projectId => Left("Role not found")
              case Some(existing) =>
                val newLabel = label.map(_.trim).getOrElse(existing.label)
                // Check label uniqueness if changed
                val labelCheck =
                  if newLabel != existing.label then
                    agentRoleRepository.findByProjectIdAndLabel(projectId, newLabel) match
                      case Some(_) => Left(s"Role with label '$newLabel' already exists in this project")
                      case None => Right(())
                  else Right(())

                labelCheck match
                  case Left(err) => Left(err)
                  case Right(_) =>
                    // Context: None = keep existing, Some("") = clear, Some(text) = set
                    val newContext = defaultContext match
                      case None => existing.defaultContext
                      case Some("") => None
                      case Some(c) => Some(c.trim)

                    agentRoleRepository.update(roleId, newLabel, newContext, accountId)

                    auditRepository.insert(
                      accountId, Some(tenantId),
                      AuditAction.ProjectUpdated.value,
                      ResourceType.Project.value,
                      projectId,
                      Some(Json.obj(
                        "action" -> "agent_role_updated".asJson,
                        "label" -> newLabel.asJson,
                        "role_id" -> roleId.toString.asJson
                      ).noSpaces)
                    )

                    val updated = agentRoleRepository.findById(roleId)
                    val count = agentRoleRepository.countProvidersByRoleId(roleId)
                    updated match
                      case Some(e) => Right(AgentRoleResponse(
                        id = e.id, project_id = e.projectId, label = e.label,
                        default_context = e.defaultContext, provider_count = count,
                        created_at = e.createdAt, updated_at = e.updatedAt
                      ))
                      case None => Left("Role not found after update")
      }
    yield result

  def deleteRole(
      accountId: UUID,
      projectId: UUID,
      roleId: UUID,
      tenantId: UUID,
      hasManageAnyProject: Boolean
  ): Either[String, Unit] =
    DB.localTx { implicit session =>
      checkProjectOwnership(accountId, projectId, tenantId, hasManageAnyProject) match
        case Left(err) => Left(err)
        case Right(_) =>
          agentRoleRepository.findById(roleId) match
            case None => Left("Role not found")
            case Some(existing) if existing.projectId != projectId => Left("Role not found")
            case Some(existing) =>
              val linkedProviders = agentRoleRepository.findProviderLabelsByRoleId(roleId)
              if linkedProviders.nonEmpty then
                Left(s"Role '${existing.label}' is still assigned to providers: ${linkedProviders.mkString(", ")}")
              else
                agentRoleRepository.delete(roleId)
                auditRepository.insert(
                  accountId, Some(tenantId),
                  AuditAction.ProjectUpdated.value,
                  ResourceType.Project.value,
                  projectId,
                  Some(Json.obj(
                    "action" -> "agent_role_removed".asJson,
                    "label" -> existing.label.asJson
                  ).noSpaces)
                )
                Right(())
    }

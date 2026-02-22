package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.{
  AgentRoleSummary,
  AiProviderEntity,
  AiProviderResponse,
  AiProviderWithCredential,
  AiProviderTestConnectionResponse,
  AuditAction,
  ResourceType
}
import com.orthanc.controlplane.repository.{
  AgentRoleRepository,
  AiCredentialRepository,
  AiProviderRepository,
  AuditRepository
}
import com.typesafe.scalalogging.LazyLogging
import io.circe.Json
import io.circe.syntax.*
import scalikejdbc.*

import java.util.UUID

class AiProviderService(
    aiProviderRepository: AiProviderRepository,
    aiCredentialRepository: AiCredentialRepository,
    projectRepository: com.orthanc.controlplane.repository.ProjectRepository,
    aiModelQuery: AiModelQuery,
    auditRepository: AuditRepository,
    agentRoleRepository: AgentRoleRepository = AgentRoleRepository()
) extends LazyLogging:

  // --- Helpers ---

  private def validateLabel(label: String): Either[String, Unit] =
    if label.trim.isEmpty then Left("Label must not be empty")
    else if label.length > 100 then Left("Label must be 100 characters or fewer")
    else Right(())

  private def withCredentialToResponse(
      pwc: AiProviderWithCredential,
      roles: List[AgentRoleSummary] = List.empty
  ): AiProviderResponse =
    AiProviderResponse(
      id = pwc.provider.id,
      project_id = pwc.provider.projectId,
      label = pwc.provider.label,
      credential_id = pwc.provider.credentialId,
      credential_label = pwc.credentialLabel,
      provider_type = pwc.providerType,
      endpoint_url = pwc.endpointUrl,
      default_model = pwc.provider.defaultModel,
      has_api_key = pwc.hasApiKey,
      roles = roles,
      created_at = pwc.provider.createdAt,
      updated_at = pwc.provider.updatedAt
    )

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

  // --- CRUD operations ---

  def addProvider(
      accountId: UUID,
      projectId: UUID,
      tenantId: UUID,
      label: String,
      credentialId: UUID,
      defaultModel: Option[String],
      hasManageAnyProject: Boolean,
      roleIds: List[UUID] = List.empty
  ): Either[String, AiProviderResponse] =
    for
      _ <- validateLabel(label)
      result <- DB.localTx { implicit session =>
        checkProjectOwnership(accountId, projectId, tenantId, hasManageAnyProject) match
          case Left(err) => Left(err)
          case Right(_) =>
            // Validate credential exists in same project
            aiCredentialRepository.findById(credentialId) match
              case None => Left("AI credential not found")
              case Some(credRow) if credRow.entity.projectId != projectId => Left("AI credential not found")
              case Some(credRow) =>
                aiProviderRepository.findByProjectIdAndLabel(projectId, label) match
                  case Some(_) => Left(s"AI provider with label '$label' already exists in this project")
                  case None =>
                    // Validate role IDs belong to this project
                    val roleValidation =
                      if roleIds.nonEmpty then
                        val valid = agentRoleRepository.validateRoleIds(projectId, roleIds)
                        if valid.size != roleIds.toSet.size then
                          Left("One or more role IDs are invalid or do not belong to this project")
                        else Right(())
                      else Right(())

                    roleValidation match
                      case Left(err) => Left(err)
                      case Right(_) =>
                        val entity = aiProviderRepository.insert(
                          projectId, label, credentialId,
                          defaultModel.map(_.trim).filter(_.nonEmpty), accountId
                        )

                        // Insert role assignments
                        roleIds.distinct.foreach { roleId =>
                          agentRoleRepository.insertAssignment(entity.id, roleId)
                        }

                        val roles = if roleIds.nonEmpty then
                          agentRoleRepository.findRolesByProviderId(entity.id)
                        else List.empty

                        auditRepository.insert(
                          accountId, Some(tenantId),
                          AuditAction.ProjectUpdated.value,
                          ResourceType.Project.value,
                          projectId,
                          Some(Json.obj("action" -> "ai_provider_added".asJson, "label" -> label.asJson).noSpaces)
                        )
                        Right(AiProviderResponse(
                          id = entity.id,
                          project_id = entity.projectId,
                          label = entity.label,
                          credential_id = entity.credentialId,
                          credential_label = credRow.entity.label,
                          provider_type = credRow.entity.providerType,
                          endpoint_url = credRow.entity.endpointUrl,
                          default_model = entity.defaultModel,
                          has_api_key = credRow.encryptedApiKey.isDefined,
                          roles = roles,
                          created_at = entity.createdAt,
                          updated_at = entity.updatedAt
                        ))
      }
    yield result

  def listProviders(
      projectId: UUID,
      tenantId: UUID
  ): Either[String, List[AiProviderResponse]] =
    DB.readOnly { implicit session =>
      projectRepository.findById(projectId) match
        case None => Left("Project not found")
        case Some(project) if project.tenantId != tenantId => Left("Project not found")
        case Some(_) =>
          val rows = aiProviderRepository.findByProjectId(projectId)
          val providerIds = rows.map(_.provider.id)
          val rolesMap = agentRoleRepository.findRolesByProviderIds(providerIds)
          Right(rows.map(pwc =>
            withCredentialToResponse(pwc, rolesMap.getOrElse(pwc.provider.id, List.empty))
          ))
    }

  def updateProvider(
      accountId: UUID,
      projectId: UUID,
      providerId: UUID,
      tenantId: UUID,
      label: Option[String],
      credentialId: Option[UUID],
      defaultModel: Option[String],
      hasManageAnyProject: Boolean,
      roleIds: Option[List[UUID]] = None
  ): Either[String, AiProviderResponse] =
    for
      _ <- label.map(validateLabel).getOrElse(Right(()))
      result <- DB.localTx { implicit session =>
        checkProjectOwnership(accountId, projectId, tenantId, hasManageAnyProject) match
          case Left(err) => Left(err)
          case Right(_) =>
            aiProviderRepository.findById(providerId) match
              case None => Left("AI provider not found")
              case Some(pwc) if pwc.provider.projectId != projectId => Left("AI provider not found")
              case Some(pwc) =>
                val newLabel = label.getOrElse(pwc.provider.label)
                val newCredentialId = credentialId.getOrElse(pwc.provider.credentialId)

                // Validate new credential exists if changed
                val credCheck =
                  if newCredentialId != pwc.provider.credentialId then
                    aiCredentialRepository.findById(newCredentialId) match
                      case None => Left("AI credential not found")
                      case Some(cr) if cr.entity.projectId != projectId => Left("AI credential not found")
                      case Some(_) => Right(())
                  else Right(())

                // Validate role IDs if provided
                val roleCheck = roleIds match
                  case Some(ids) if ids.nonEmpty =>
                    val valid = agentRoleRepository.validateRoleIds(projectId, ids)
                    if valid.size != ids.toSet.size then Left("One or more role IDs are invalid or do not belong to this project")
                    else Right(())
                  case _ => Right(())

                credCheck.flatMap(_ => roleCheck) match
                  case Left(err) => Left(err)
                  case Right(_) =>
                    // Check label uniqueness if changed
                    if newLabel != pwc.provider.label then
                      aiProviderRepository.findByProjectIdAndLabel(projectId, newLabel) match
                        case Some(_) => Left(s"AI provider with label '$newLabel' already exists in this project")
                        case None => updateProviderRow(pwc, newLabel, newCredentialId, defaultModel, roleIds, accountId, tenantId, projectId, providerId)
                    else
                      updateProviderRow(pwc, newLabel, newCredentialId, defaultModel, roleIds, accountId, tenantId, projectId, providerId)
      }
    yield result

  private def updateProviderRow(
      pwc: AiProviderWithCredential,
      newLabel: String,
      newCredentialId: UUID,
      defaultModel: Option[String],
      roleIds: Option[List[UUID]],
      accountId: UUID,
      tenantId: UUID,
      projectId: UUID,
      providerId: UUID
  )(implicit session: DBSession): Either[String, AiProviderResponse] =
    val newModel = defaultModel match
      case None => pwc.provider.defaultModel
      case Some("") => None
      case Some(m) => Some(m.trim)

    aiProviderRepository.update(
      providerId, newLabel, newCredentialId, newModel, accountId
    )

    // Sync role assignments if role_ids was explicitly provided
    roleIds.foreach { ids =>
      agentRoleRepository.deleteAssignmentsByProvider(providerId)
      ids.distinct.foreach { roleId =>
        agentRoleRepository.insertAssignment(providerId, roleId)
      }
    }

    auditRepository.insert(
      accountId, Some(tenantId),
      AuditAction.ProjectUpdated.value,
      ResourceType.Project.value,
      projectId,
      Some(Json.obj(
        "action" -> "ai_provider_updated".asJson,
        "label" -> newLabel.asJson,
        "provider_id" -> providerId.toString.asJson
      ).noSpaces)
    )

    // Re-read to get updated_at from DB
    val roles = agentRoleRepository.findRolesByProviderId(providerId)
    val updated = aiProviderRepository.findById(providerId)
      .map(withCredentialToResponse(_, roles))
      .getOrElse(withCredentialToResponse(pwc, roles))
    Right(updated)

  def deleteProvider(
      accountId: UUID,
      projectId: UUID,
      providerId: UUID,
      tenantId: UUID,
      hasManageAnyProject: Boolean
  ): Either[String, Unit] =
    DB.localTx { implicit session =>
      checkProjectOwnership(accountId, projectId, tenantId, hasManageAnyProject) match
        case Left(err) => Left(err)
        case Right(_) =>
          aiProviderRepository.findById(providerId) match
            case None => Left("AI provider not found")
            case Some(pwc) if pwc.provider.projectId != projectId => Left("AI provider not found")
            case Some(pwc) =>
              aiProviderRepository.delete(providerId)
              auditRepository.insert(
                accountId, Some(tenantId),
                AuditAction.ProjectUpdated.value,
                ResourceType.Project.value,
                projectId,
                Some(Json.obj(
                  "action" -> "ai_provider_removed".asJson,
                  "label" -> pwc.provider.label.asJson,
                  "provider_id" -> providerId.toString.asJson
                ).noSpaces)
              )
              Right(())
    }

  def testConnection(
      accountId: UUID,
      projectId: UUID,
      providerId: UUID,
      tenantId: UUID,
      hasManageAnyProject: Boolean
  ): Either[String, AiProviderTestConnectionResponse] =
    DB.readOnly { implicit session =>
      checkProjectOwnership(accountId, projectId, tenantId, hasManageAnyProject) match
        case Left(err) => Left(err)
        case Right(_) =>
          aiProviderRepository.findById(providerId) match
            case None => Left("AI provider not found")
            case Some(pwc) if pwc.provider.projectId != projectId => Left("AI provider not found")
            case Some(pwc) =>
              // Fetch the credential's encrypted key for the connectivity test
              aiCredentialRepository.findById(pwc.provider.credentialId) match
                case None => Left("Linked credential not found")
                case Some(credRow) =>
                  val (success, message, models) =
                    aiModelQuery.queryProviderModels(credRow.entity.endpointUrl, credRow.encryptedApiKey, credRow.entity.providerType)
                  Right(AiProviderTestConnectionResponse(
                    success = success,
                    message = message,
                    models = if success then Some(models) else None
                  ))
    }


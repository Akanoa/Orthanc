package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.{
  AiProviderEntity,
  AiProviderResponse,
  AiProviderWithCredential,
  AiProviderTestConnectionResponse,
  AiProviderListModelsResponse,
  AuditAction,
  ResourceType
}
import com.orthanc.controlplane.repository.{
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
    auditRepository: AuditRepository
) extends LazyLogging:

  // --- Helpers ---

  private def validateLabel(label: String): Either[String, Unit] =
    if label.trim.isEmpty then Left("Label must not be empty")
    else if label.length > 100 then Left("Label must be 100 characters or fewer")
    else Right(())

  private def withCredentialToResponse(pwc: AiProviderWithCredential): AiProviderResponse =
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
      hasManageAnyProject: Boolean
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
                    val entity = aiProviderRepository.insert(
                      projectId, label, credentialId,
                      defaultModel.map(_.trim).filter(_.nonEmpty), accountId
                    )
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
          Right(rows.map(withCredentialToResponse))
    }

  def updateProvider(
      accountId: UUID,
      projectId: UUID,
      providerId: UUID,
      tenantId: UUID,
      label: Option[String],
      credentialId: Option[UUID],
      defaultModel: Option[String],
      hasManageAnyProject: Boolean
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

                credCheck match
                  case Left(err) => Left(err)
                  case Right(_) =>
                    // Check label uniqueness if changed
                    if newLabel != pwc.provider.label then
                      aiProviderRepository.findByProjectIdAndLabel(projectId, newLabel) match
                        case Some(_) => Left(s"AI provider with label '$newLabel' already exists in this project")
                        case None => updateProviderRow(pwc, newLabel, newCredentialId, defaultModel, accountId, tenantId, projectId, providerId)
                    else
                      updateProviderRow(pwc, newLabel, newCredentialId, defaultModel, accountId, tenantId, projectId, providerId)
      }
    yield result

  private def updateProviderRow(
      pwc: AiProviderWithCredential,
      newLabel: String,
      newCredentialId: UUID,
      defaultModel: Option[String],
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
    val updated = aiProviderRepository.findById(providerId)
      .map(withCredentialToResponse)
      .getOrElse(withCredentialToResponse(pwc))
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

  def listModels(
      projectId: UUID,
      providerId: UUID,
      tenantId: UUID
  ): Either[String, AiProviderListModelsResponse] =
    DB.readOnly { implicit session =>
      projectRepository.findById(projectId) match
        case None => Left("Project not found")
        case Some(project) if project.tenantId != tenantId => Left("Project not found")
        case Some(_) =>
          aiProviderRepository.findById(providerId) match
            case None => Left("AI provider not found")
            case Some(pwc) if pwc.provider.projectId != projectId => Left("AI provider not found")
            case Some(pwc) =>
              aiCredentialRepository.findById(pwc.provider.credentialId) match
                case None => Left("Linked credential not found")
                case Some(credRow) =>
                  val (_, _, models) =
                    aiModelQuery.queryProviderModels(credRow.entity.endpointUrl, credRow.encryptedApiKey, credRow.entity.providerType)
                  Right(AiProviderListModelsResponse(models = models))
    }

package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.{
  AiProviderEntity,
  AiProviderResponse,
  AiProviderTestConnectionResponse,
  AiProviderListModelsResponse,
  AuditAction,
  ResourceType
}
import com.orthanc.controlplane.repository.{
  AiProviderRepository,
  AiProviderRow,
  AuditRepository
}
import com.typesafe.scalalogging.LazyLogging
import io.circe.Json
import io.circe.parser.parse as parseJson
import io.circe.syntax.*
import scalikejdbc.*

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.time.Duration
import java.util.UUID
import scala.util.Try

class AiProviderService(
    aiProviderRepository: AiProviderRepository,
    projectRepository: com.orthanc.controlplane.repository.ProjectRepository,
    encryptionService: EncryptionService,
    auditRepository: AuditRepository
) extends LazyLogging:

  private val httpClient = HttpClient.newBuilder()
    .connectTimeout(Duration.ofSeconds(10))
    .build()

  private val UrlPattern = "^https?://".r

  // --- Helpers ---

  private def validateLabel(label: String): Either[String, Unit] =
    if label.trim.isEmpty then Left("Label must not be empty")
    else if label.length > 100 then Left("Label must be 100 characters or fewer")
    else Right(())

  private def validateUrl(url: String): Either[String, Unit] =
    if url.trim.isEmpty then Left("Endpoint URL must not be empty")
    else if UrlPattern.findFirstIn(url).isEmpty then Left("Endpoint URL must start with http:// or https://")
    else Right(())

  private def rowToResponse(row: AiProviderRow): AiProviderResponse =
    AiProviderResponse(
      id = row.entity.id,
      project_id = row.entity.projectId,
      label = row.entity.label,
      provider_type = row.entity.providerType,
      endpoint_url = row.entity.endpointUrl,
      default_model = row.entity.defaultModel,
      has_api_key = row.encryptedApiKey.isDefined,
      created_at = row.entity.createdAt,
      updated_at = row.entity.updatedAt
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

  /** Query an Ollama-compatible provider for available models.
    * Returns (success, message, modelNames).
    */
  private def queryProviderModels(
      endpointUrl: String,
      encryptedApiKey: Option[Array[Byte]]
  ): (Boolean, String, List[String]) =
    try
      val url = endpointUrl.stripSuffix("/") + "/api/tags"
      val reqBuilder = HttpRequest.newBuilder()
        .uri(URI.create(url))
        .timeout(Duration.ofSeconds(10))
        .GET()

      // Forward stored API key as Bearer token if configured
      encryptedApiKey.foreach { encrypted =>
        val apiKey = encryptionService.decryptString(encrypted)
        reqBuilder.header("Authorization", s"Bearer $apiKey")
      }

      val response = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString())

      if response.statusCode() == 200 then
        val models = parseJson(response.body()).toOption
          .flatMap(_.hcursor.downField("models").as[List[Json]].toOption)
          .map(_.flatMap(_.hcursor.downField("name").as[String].toOption))
          .getOrElse(Nil)
        (true, s"Connected successfully. ${models.size} model(s) available.", models)
      else if response.statusCode() == 401 || response.statusCode() == 403 then
        (false, s"Authentication failed (HTTP ${response.statusCode()})", Nil)
      else
        (false, s"Unexpected response (HTTP ${response.statusCode()})", Nil)
    catch
      case e: java.net.ConnectException =>
        (false, s"Connection refused: $endpointUrl", Nil)
      case e: java.net.http.HttpTimeoutException =>
        (false, s"Connection timed out: $endpointUrl", Nil)
      case e: Exception =>
        logger.warn(s"AI provider connectivity test failed for $endpointUrl: ${e.getClass.getSimpleName}")
        (false, s"Connection failed: ${e.getMessage}", Nil)

  // --- CRUD operations ---

  def addProvider(
      accountId: UUID,
      projectId: UUID,
      tenantId: UUID,
      label: String,
      providerType: String,
      endpointUrl: String,
      apiKey: Option[String],
      defaultModel: Option[String],
      hasManageAnyProject: Boolean
  ): Either[String, AiProviderResponse] =
    for
      _ <- validateLabel(label)
      _ <- validateUrl(endpointUrl)
      _ <- if providerType.trim.isEmpty then Left("Provider type must not be empty") else Right(())
      result <- DB.localTx { implicit session =>
        checkProjectOwnership(accountId, projectId, tenantId, hasManageAnyProject) match
          case Left(err) => Left(err)
          case Right(_) =>
            aiProviderRepository.findByProjectIdAndLabel(projectId, label) match
              case Some(_) => Left(s"AI provider with label '$label' already exists in this project")
              case None =>
                val encryptedKey = apiKey.filter(_.nonEmpty).map(k => encryptionService.encryptString(k))
                val entity = aiProviderRepository.insert(
                  projectId, label, providerType.trim, endpointUrl.trim,
                  encryptedKey, defaultModel.map(_.trim).filter(_.nonEmpty), accountId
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
                  provider_type = entity.providerType,
                  endpoint_url = entity.endpointUrl,
                  default_model = entity.defaultModel,
                  has_api_key = encryptedKey.isDefined,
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
          Right(rows.map(rowToResponse))
    }

  def updateProvider(
      accountId: UUID,
      projectId: UUID,
      providerId: UUID,
      tenantId: UUID,
      label: Option[String],
      endpointUrl: Option[String],
      apiKey: Option[String],
      defaultModel: Option[String],
      hasManageAnyProject: Boolean
  ): Either[String, AiProviderResponse] =
    for
      _ <- label.map(validateLabel).getOrElse(Right(()))
      _ <- endpointUrl.map(validateUrl).getOrElse(Right(()))
      result <- DB.localTx { implicit session =>
        checkProjectOwnership(accountId, projectId, tenantId, hasManageAnyProject) match
          case Left(err) => Left(err)
          case Right(_) =>
            aiProviderRepository.findById(providerId) match
              case None => Left("AI provider not found")
              case Some(row) if row.entity.projectId != projectId => Left("AI provider not found")
              case Some(row) =>
                val newLabel = label.getOrElse(row.entity.label)
                // Check label uniqueness if changed
                if newLabel != row.entity.label then
                  aiProviderRepository.findByProjectIdAndLabel(projectId, newLabel) match
                    case Some(_) => Left(s"AI provider with label '$newLabel' already exists in this project")
                    case None => updateProviderRow(row, newLabel, endpointUrl, apiKey, defaultModel, accountId, tenantId, projectId, providerId)
                else
                  updateProviderRow(row, newLabel, endpointUrl, apiKey, defaultModel, accountId, tenantId, projectId, providerId)
      }
    yield result

  private def updateProviderRow(
      row: AiProviderRow,
      newLabel: String,
      endpointUrl: Option[String],
      apiKey: Option[String],
      defaultModel: Option[String],
      accountId: UUID,
      tenantId: UUID,
      projectId: UUID,
      providerId: UUID
  )(implicit session: DBSession): Either[String, AiProviderResponse] =
    val newUrl = endpointUrl.getOrElse(row.entity.endpointUrl)
    // Merge API key: None = keep existing, Some("") = clear, Some(value) = encrypt new
    val newEncryptedKey = apiKey match
      case None => row.encryptedApiKey // keep existing
      case Some("") => None // clear
      case Some(key) => Some(encryptionService.encryptString(key)) // encrypt new
    val newModel = defaultModel match
      case None => row.entity.defaultModel // keep existing
      case Some("") => None // clear
      case Some(m) => Some(m.trim)

    aiProviderRepository.update(
      providerId, newLabel, newUrl.trim, newEncryptedKey,
      newModel, accountId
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
      .map(rowToResponse)
      .getOrElse(rowToResponse(row))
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
            case Some(row) if row.entity.projectId != projectId => Left("AI provider not found")
            case Some(row) =>
              aiProviderRepository.delete(providerId)
              auditRepository.insert(
                accountId, Some(tenantId),
                AuditAction.ProjectUpdated.value,
                ResourceType.Project.value,
                projectId,
                Some(Json.obj(
                  "action" -> "ai_provider_removed".asJson,
                  "label" -> row.entity.label.asJson,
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
            case Some(row) if row.entity.projectId != projectId => Left("AI provider not found")
            case Some(row) =>
              val (success, message, models) =
                queryProviderModels(row.entity.endpointUrl, row.encryptedApiKey)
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
            case Some(row) if row.entity.projectId != projectId => Left("AI provider not found")
            case Some(row) =>
              val (_, _, models) =
                queryProviderModels(row.entity.endpointUrl, row.encryptedApiKey)
              Right(AiProviderListModelsResponse(models = models))
    }

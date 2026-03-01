package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.{AgentRoleResponse, AgentRoleSummary, AuditAction, ResourceType}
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

  private def validatePersonaName(name: String): Either[String, Unit] =
    if name.trim.isEmpty then Left("Persona name must not be empty")
    else if name.length > 50 then Left("Persona name must be 50 characters or fewer")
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

  /** Validate spawn target IDs belong to the same project and don't include self. */
  private def validateAndInsertSpawnTargets(
      roleId: UUID,
      projectId: UUID,
      spawnTargetIds: List[UUID]
  )(implicit session: DBSession): Either[String, List[AgentRoleSummary]] =
    if spawnTargetIds.contains(roleId) then
      Left("A role cannot spawn itself")
    else
      val validIds = agentRoleRepository.validateTargetRoleIds(projectId, spawnTargetIds)
      val invalidIds = spawnTargetIds.filterNot(validIds.contains)
      if invalidIds.nonEmpty then
        Left(s"Invalid spawn target IDs (not in this project): ${invalidIds.mkString(", ")}")
      else
        for targetId <- spawnTargetIds do
          agentRoleRepository.insertSpawnPermission(roleId, targetId)
        agentRoleRepository.findSpawnTargetsByRoleId(roleId)
        Right(agentRoleRepository.findSpawnTargetsByRoleId(roleId))

  /** Validate permission IDs exist in platform catalog, insert associations. */
  private def validateAndInsertPermissions(
      roleId: UUID,
      permissionIds: List[String]
  )(implicit session: DBSession): Either[String, List[String]] =
    if permissionIds.isEmpty then Right(List.empty)
    else
      val validIds = agentRoleRepository.validatePermissionIds(permissionIds)
      val invalidIds = permissionIds.filterNot(validIds.contains)
      if invalidIds.nonEmpty then
        Left(s"Invalid permission IDs: ${invalidIds.mkString(", ")}")
      else
        for pid <- permissionIds do
          agentRoleRepository.insertRolePermission(roleId, pid)
        Right(agentRoleRepository.findPermissionsByRoleId(roleId))

  def addRole(
      accountId: UUID,
      projectId: UUID,
      tenantId: UUID,
      label: String,
      personaName: Option[String],
      defaultContext: Option[String],
      spawnTargetIds: Option[List[UUID]],
      permissionIds: Option[List[String]] = None,
      hasManageAnyProject: Boolean
  ): Either[String, AgentRoleResponse] =
    for
      _ <- validateLabel(label)
      _ <- personaName.map(validatePersonaName).getOrElse(Right(()))
      _ <- validateContext(defaultContext)
      result <- DB.localTx { implicit session =>
        checkProjectOwnership(accountId, projectId, tenantId, hasManageAnyProject) match
          case Left(err) => Left(err)
          case Right(_) =>
            agentRoleRepository.findByProjectIdAndLabel(projectId, label) match
              case Some(_) => Left(s"Role with label '$label' already exists in this project")
              case None =>
                // Resolve persona name: use provided or auto-assign from pool
                val personaNameResult: Either[String, String] = personaName.map(_.trim).filter(_.nonEmpty) match
                  case Some(name) =>
                    agentRoleRepository.findByProjectIdAndPersonaName(projectId, name) match
                      case Some(existing) => Left(s"Persona name '$name' is already used by role '${existing.label}' in this project")
                      case None => Right(name)
                  case None =>
                    val existingNames = agentRoleRepository.findByProjectId(projectId).map(_.personaName).toSet
                    Right(RoleSeedDefinitions.nextAvailableName(existingNames).getOrElse(label.trim.take(1) + "_" + UUID.randomUUID().toString.take(4)))

                personaNameResult match
                  case Left(err) => Left(err)
                  case Right(resolvedPersonaName) =>
                    val cleanContext = defaultContext.map(_.trim).filter(_.nonEmpty)
                    val entity = agentRoleRepository.insert(projectId, label.trim, resolvedPersonaName, cleanContext, accountId)

                    // Insert spawn permissions if provided
                    val spawnResult = spawnTargetIds match
                      case Some(ids) if ids.nonEmpty =>
                        validateAndInsertSpawnTargets(entity.id, projectId, ids)
                      case _ => Right(List.empty[AgentRoleSummary])

                    spawnResult match
                      case Left(err) => Left(err)
                      case Right(targets) =>
                        // Insert permissions if provided
                        val permResult = permissionIds match
                          case Some(ids) if ids.nonEmpty =>
                            validateAndInsertPermissions(entity.id, ids)
                          case _ => Right(List.empty[String])

                        permResult match
                          case Left(err) => Left(err)
                          case Right(perms) =>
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
                              persona_name = entity.personaName,
                              default_context = entity.defaultContext,
                              provider_count = 0,
                              spawn_targets = targets,
                              permissions = perms,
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
          val roleIds = entities.map(_.id)
          val spawnTargetsMap = agentRoleRepository.findSpawnTargetsByRoleIds(roleIds)
          val permissionsMap = agentRoleRepository.findPermissionsByRoleIds(roleIds)
          Right(entities.map { e =>
            val count = agentRoleRepository.countProvidersByRoleId(e.id)
            AgentRoleResponse(
              id = e.id,
              project_id = e.projectId,
              label = e.label,
              persona_name = e.personaName,
              default_context = e.defaultContext,
              provider_count = count,
              spawn_targets = spawnTargetsMap.getOrElse(e.id, List.empty),
              permissions = permissionsMap.getOrElse(e.id, List.empty),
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
      personaName: Option[String],
      defaultContext: Option[String],
      spawnTargetIds: Option[List[UUID]],
      permissionIds: Option[List[String]] = None,
      hasManageAnyProject: Boolean
  ): Either[String, AgentRoleResponse] =
    for
      _ <- label.map(validateLabel).getOrElse(Right(()))
      _ <- personaName.map(validatePersonaName).getOrElse(Right(()))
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
                    // Check persona name uniqueness if changed
                    val newPersonaName = personaName.map(_.trim).filter(_.nonEmpty).getOrElse(existing.personaName)
                    val personaCheck =
                      if newPersonaName != existing.personaName then
                        agentRoleRepository.findByProjectIdAndPersonaName(projectId, newPersonaName) match
                          case Some(conflict) if conflict.id != roleId =>
                            Left(s"Persona name '$newPersonaName' is already used by role '${conflict.label}' in this project")
                          case _ => Right(())
                      else Right(())

                    personaCheck match
                      case Left(err) => Left(err)
                      case Right(_) =>
                        // Context: None = keep existing, Some("") = clear, Some(text) = set
                        val newContext = defaultContext match
                          case None => existing.defaultContext
                          case Some("") => None
                          case Some(c) => Some(c.trim)

                        agentRoleRepository.update(roleId, newLabel, newPersonaName, newContext, accountId)

                    // Update spawn permissions if provided (delete+re-insert)
                    val spawnResult = spawnTargetIds match
                      case Some(ids) =>
                        agentRoleRepository.deleteSpawnPermissionsBySource(roleId)
                        if ids.nonEmpty then validateAndInsertSpawnTargets(roleId, projectId, ids)
                        else Right(List.empty[AgentRoleSummary])
                      case None =>
                        Right(agentRoleRepository.findSpawnTargetsByRoleId(roleId))

                    spawnResult match
                      case Left(err) => Left(err)
                      case Right(targets) =>
                        // Update permissions if provided (delete+re-insert)
                        val permResult = permissionIds match
                          case Some(ids) =>
                            agentRoleRepository.deleteRolePermissions(roleId)
                            if ids.nonEmpty then validateAndInsertPermissions(roleId, ids)
                            else Right(List.empty[String])
                          case None =>
                            Right(agentRoleRepository.findPermissionsByRoleId(roleId))

                        permResult match
                          case Left(err) => Left(err)
                          case Right(perms) =>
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
                                  persona_name = e.personaName,
                                  default_context = e.defaultContext, provider_count = count,
                                  spawn_targets = targets,
                                  permissions = perms,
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

  /** Seed default roles for a newly created project.
    * Idempotent: skips roles whose labels already exist.
    * Never throws — logs warnings on failure. (FR-005)
    */
  def seedDefaultRoles(projectId: UUID, accountId: UUID): Unit =
    try
      DB.localTx { implicit session =>
        val seeds = RoleSeedDefinitions.roles
        // Insert roles, collecting label → id mapping (includes pre-existing)
        val labelToId = scala.collection.mutable.Map.empty[String, java.util.UUID]
        for seed <- seeds do
          agentRoleRepository.findByProjectIdAndLabel(projectId, seed.label) match
            case Some(existing) =>
              labelToId(seed.label) = existing.id
              logger.debug("Seeding: role '{}' already exists in project {}, skipping", seed.label, projectId)
            case None =>
              val entity = agentRoleRepository.insert(projectId, seed.label, seed.personaName, Some(seed.defaultContext), accountId)
              labelToId(seed.label) = entity.id

        // Insert spawn permissions
        for seed <- seeds; targetLabel <- seed.spawnTargetLabels do
          (labelToId.get(seed.label), labelToId.get(targetLabel)) match
            case (Some(sourceId), Some(targetId)) =>
              agentRoleRepository.insertSpawnPermission(sourceId, targetId)
            case _ =>
              logger.warn("Seeding: cannot resolve spawn permission {} → {} in project {}", seed.label, targetLabel, projectId)

        // Insert default role permissions
        for seed <- seeds; permId <- seed.defaultPermissionIds do
          labelToId.get(seed.label) match
            case Some(roleId) =>
              agentRoleRepository.insertRolePermission(roleId, permId)
            case None =>
              logger.warn("Seeding: cannot resolve role '{}' for permission '{}' in project {}", seed.label, permId, projectId)
      }
      logger.info("Seeded {} default roles for project {}", RoleSeedDefinitions.roles.size, projectId)
    catch
      case ex: Exception =>
        logger.warn("Failed to seed default roles for project {}: {}", projectId, ex.getMessage)

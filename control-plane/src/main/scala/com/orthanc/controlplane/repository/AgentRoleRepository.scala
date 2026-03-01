package com.orthanc.controlplane.repository

import com.orthanc.controlplane.model.{AgentRoleEntity, AgentRoleSummary, PlatformPermissionResponse}
import scalikejdbc.*

import java.time.Instant
import java.util.UUID

class AgentRoleRepository:

  // --- Role CRUD ---

  def insert(
      projectId: UUID,
      label: String,
      personaName: String,
      defaultContext: Option[String],
      updatedBy: UUID
  )(implicit session: DBSession): AgentRoleEntity =
    val id = UUID.randomUUID()
    sql"""INSERT INTO project_agent_roles
          (id, project_id, label, persona_name, default_context, updated_by)
          VALUES (
            ${id.toString}::uuid,
            ${projectId.toString}::uuid,
            $label,
            $personaName,
            $defaultContext,
            ${updatedBy.toString}::uuid
          )"""
      .update
      .apply()

    AgentRoleEntity(
      id = id,
      projectId = projectId,
      label = label,
      personaName = personaName,
      defaultContext = defaultContext,
      updatedBy = updatedBy,
      createdAt = Instant.now(),
      updatedAt = Instant.now()
    )

  def findByProjectId(projectId: UUID)(implicit session: DBSession): List[AgentRoleEntity] =
    sql"""SELECT id, project_id, label, persona_name, default_context, updated_by, created_at, updated_at
          FROM project_agent_roles
          WHERE project_id = ${projectId.toString}::uuid
          ORDER BY label"""
      .map(toEntity)
      .list
      .apply()

  def findById(id: UUID)(implicit session: DBSession): Option[AgentRoleEntity] =
    sql"""SELECT id, project_id, label, persona_name, default_context, updated_by, created_at, updated_at
          FROM project_agent_roles
          WHERE id = ${id.toString}::uuid"""
      .map(toEntity)
      .single
      .apply()

  def findByProjectIdAndLabel(projectId: UUID, label: String)(implicit session: DBSession): Option[AgentRoleEntity] =
    sql"""SELECT id, project_id, label, persona_name, default_context, updated_by, created_at, updated_at
          FROM project_agent_roles
          WHERE project_id = ${projectId.toString}::uuid AND label = $label"""
      .map(toEntity)
      .single
      .apply()

  def findByProjectIdAndPersonaName(projectId: UUID, personaName: String)(implicit session: DBSession): Option[AgentRoleEntity] =
    sql"""SELECT id, project_id, label, persona_name, default_context, updated_by, created_at, updated_at
          FROM project_agent_roles
          WHERE project_id = ${projectId.toString}::uuid AND persona_name = $personaName"""
      .map(toEntity)
      .single
      .apply()

  def update(
      id: UUID,
      label: String,
      personaName: String,
      defaultContext: Option[String],
      updatedBy: UUID
  )(implicit session: DBSession): Int =
    sql"""UPDATE project_agent_roles
          SET label = $label,
              persona_name = $personaName,
              default_context = $defaultContext,
              updated_by = ${updatedBy.toString}::uuid,
              updated_at = now()
          WHERE id = ${id.toString}::uuid"""
      .update
      .apply()

  def delete(id: UUID)(implicit session: DBSession): Int =
    sql"""DELETE FROM project_agent_roles WHERE id = ${id.toString}::uuid"""
      .update
      .apply()

  // --- Provider assignment helpers ---

  /** Count how many providers reference this role. */
  def countProvidersByRoleId(roleId: UUID)(implicit session: DBSession): Int =
    sql"""SELECT COUNT(*) AS cnt FROM project_ai_provider_roles
          WHERE role_id = ${roleId.toString}::uuid"""
      .map(rs => rs.int("cnt"))
      .single
      .apply()
      .getOrElse(0)

  /** Find provider labels that reference this role (for deletion error messages). */
  def findProviderLabelsByRoleId(roleId: UUID)(implicit session: DBSession): List[String] =
    sql"""SELECT p.label FROM project_ai_providers p
          INNER JOIN project_ai_provider_roles pr ON pr.provider_id = p.id
          WHERE pr.role_id = ${roleId.toString}::uuid
          ORDER BY p.label"""
      .map(rs => rs.string("label"))
      .list
      .apply()

  // --- Role assignment CRUD (used by AiProviderService in US2) ---

  def insertAssignment(providerId: UUID, roleId: UUID)(implicit session: DBSession): Unit =
    sql"""INSERT INTO project_ai_provider_roles (provider_id, role_id)
          VALUES (${providerId.toString}::uuid, ${roleId.toString}::uuid)"""
      .update
      .apply()

  def deleteAssignmentsByProvider(providerId: UUID)(implicit session: DBSession): Int =
    sql"""DELETE FROM project_ai_provider_roles
          WHERE provider_id = ${providerId.toString}::uuid"""
      .update
      .apply()

  def findRolesByProviderId(providerId: UUID)(implicit session: DBSession): List[AgentRoleSummary] =
    sql"""SELECT r.id, r.label
          FROM project_agent_roles r
          INNER JOIN project_ai_provider_roles pr ON pr.role_id = r.id
          WHERE pr.provider_id = ${providerId.toString}::uuid
          ORDER BY r.label"""
      .map(rs => AgentRoleSummary(
        id = UUID.fromString(rs.string("id")),
        label = rs.string("label")
      ))
      .list
      .apply()

  /** Batch query: fetch roles for multiple providers in a single query. */
  def findRolesByProviderIds(providerIds: List[UUID])(implicit session: DBSession): Map[UUID, List[AgentRoleSummary]] =
    if providerIds.isEmpty then Map.empty
    else
      val ids = providerIds.map(id => s"'$id'").mkString(",")
      sql"""SELECT pr.provider_id, r.id, r.label
            FROM project_agent_roles r
            INNER JOIN project_ai_provider_roles pr ON pr.role_id = r.id
            WHERE pr.provider_id IN (${SQLSyntax.createUnsafely(ids)})
            ORDER BY r.label"""
        .map(rs => (
          UUID.fromString(rs.string("provider_id")),
          AgentRoleSummary(
            id = UUID.fromString(rs.string("id")),
            label = rs.string("label")
          )
        ))
        .list
        .apply()
        .groupMap(_._1)(_._2)

  /** Validate that all given role IDs exist within the specified project. Returns the set of valid IDs. */
  def validateRoleIds(projectId: UUID, roleIds: List[UUID])(implicit session: DBSession): Set[UUID] =
    if roleIds.isEmpty then Set.empty
    else
      val ids = roleIds.map(id => s"'$id'").mkString(",")
      sql"""SELECT id FROM project_agent_roles
            WHERE project_id = ${projectId.toString}::uuid
              AND id IN (${SQLSyntax.createUnsafely(ids)})"""
        .map(rs => UUID.fromString(rs.string("id")))
        .list
        .apply()
        .toSet

  // --- Spawn permission CRUD ---

  def insertSpawnPermission(sourceRoleId: UUID, targetRoleId: UUID)(implicit session: DBSession): Unit =
    sql"""INSERT INTO project_agent_role_spawn_permissions (source_role_id, target_role_id)
          VALUES (${sourceRoleId.toString}::uuid, ${targetRoleId.toString}::uuid)
          ON CONFLICT DO NOTHING"""
      .update
      .apply()

  def deleteSpawnPermissionsBySource(sourceRoleId: UUID)(implicit session: DBSession): Int =
    sql"""DELETE FROM project_agent_role_spawn_permissions
          WHERE source_role_id = ${sourceRoleId.toString}::uuid"""
      .update
      .apply()

  def findSpawnTargetsByRoleId(roleId: UUID)(implicit session: DBSession): List[AgentRoleSummary] =
    sql"""SELECT r.id, r.label
          FROM project_agent_roles r
          INNER JOIN project_agent_role_spawn_permissions sp ON sp.target_role_id = r.id
          WHERE sp.source_role_id = ${roleId.toString}::uuid
          ORDER BY r.label"""
      .map(rs => AgentRoleSummary(
        id = UUID.fromString(rs.string("id")),
        label = rs.string("label")
      ))
      .list
      .apply()

  /** Batch query: fetch spawn targets for multiple roles in a single query. */
  def findSpawnTargetsByRoleIds(roleIds: List[UUID])(implicit session: DBSession): Map[UUID, List[AgentRoleSummary]] =
    if roleIds.isEmpty then Map.empty
    else
      val ids = roleIds.map(id => s"'$id'").mkString(",")
      sql"""SELECT sp.source_role_id, r.id, r.label
            FROM project_agent_roles r
            INNER JOIN project_agent_role_spawn_permissions sp ON sp.target_role_id = r.id
            WHERE sp.source_role_id IN (${SQLSyntax.createUnsafely(ids)})
            ORDER BY r.label"""
        .map(rs => (
          UUID.fromString(rs.string("source_role_id")),
          AgentRoleSummary(
            id = UUID.fromString(rs.string("id")),
            label = rs.string("label")
          )
        ))
        .list
        .apply()
        .groupMap(_._1)(_._2)

  /** Validate that all given role IDs exist within the specified project. Returns valid IDs. */
  def validateTargetRoleIds(projectId: UUID, targetRoleIds: List[UUID])(implicit session: DBSession): Set[UUID] =
    if targetRoleIds.isEmpty then Set.empty
    else
      val ids = targetRoleIds.map(id => s"'$id'").mkString(",")
      sql"""SELECT id FROM project_agent_roles
            WHERE project_id = ${projectId.toString}::uuid
              AND id IN (${SQLSyntax.createUnsafely(ids)})"""
        .map(rs => UUID.fromString(rs.string("id")))
        .list
        .apply()
        .toSet

  // --- Platform permission catalog & role-permission CRUD ---

  /** Fetch all platform permissions (global catalog). */
  def findAllPermissions()(implicit session: DBSession): List[PlatformPermissionResponse] =
    sql"""SELECT id, label, description, category
          FROM platform_permissions
          ORDER BY category, id"""
      .map(rs => PlatformPermissionResponse(
        id = rs.string("id"),
        label = rs.string("label"),
        description = rs.string("description"),
        category = rs.string("category")
      ))
      .list
      .apply()

  /** Fetch permission IDs assigned to a single role. */
  def findPermissionsByRoleId(roleId: UUID)(implicit session: DBSession): List[String] =
    sql"""SELECT permission_id
          FROM project_agent_role_permissions
          WHERE role_id = ${roleId.toString}::uuid
          ORDER BY permission_id"""
      .map(rs => rs.string("permission_id"))
      .list
      .apply()

  /** Batch query: fetch permission IDs for multiple roles in a single query. */
  def findPermissionsByRoleIds(roleIds: List[UUID])(implicit session: DBSession): Map[UUID, List[String]] =
    if roleIds.isEmpty then Map.empty
    else
      val ids = roleIds.map(id => s"'$id'").mkString(",")
      sql"""SELECT role_id, permission_id
            FROM project_agent_role_permissions
            WHERE role_id IN (${SQLSyntax.createUnsafely(ids)})
            ORDER BY permission_id"""
        .map(rs => (
          UUID.fromString(rs.string("role_id")),
          rs.string("permission_id")
        ))
        .list
        .apply()
        .groupMap(_._1)(_._2)

  /** Insert a single role-permission association. */
  def insertRolePermission(roleId: UUID, permissionId: String)(implicit session: DBSession): Unit =
    sql"""INSERT INTO project_agent_role_permissions (role_id, permission_id)
          VALUES (${roleId.toString}::uuid, $permissionId)
          ON CONFLICT DO NOTHING"""
      .update
      .apply()

  /** Delete all permission associations for a role. */
  def deleteRolePermissions(roleId: UUID)(implicit session: DBSession): Int =
    sql"""DELETE FROM project_agent_role_permissions
          WHERE role_id = ${roleId.toString}::uuid"""
      .update
      .apply()

  /** Validate that all given permission IDs exist in the platform catalog.
    * Returns the set of valid IDs found.
    */
  def validatePermissionIds(permissionIds: List[String])(implicit session: DBSession): Set[String] =
    if permissionIds.isEmpty then Set.empty
    else
      val placeholders = permissionIds.map(_ => "?").mkString(",")
      sql"""SELECT id FROM platform_permissions
            WHERE id IN (${SQLSyntax.createUnsafely(permissionIds.map(id => s"'$id'").mkString(","))})"""
        .map(rs => rs.string("id"))
        .list
        .apply()
        .toSet

  private def toEntity(rs: WrappedResultSet): AgentRoleEntity =
    AgentRoleEntity(
      id = UUID.fromString(rs.string("id")),
      projectId = UUID.fromString(rs.string("project_id")),
      label = rs.string("label"),
      personaName = rs.string("persona_name"),
      defaultContext = rs.stringOpt("default_context"),
      updatedBy = UUID.fromString(rs.string("updated_by")),
      createdAt = rs.timestampOpt("created_at").map(_.toInstant).getOrElse(Instant.now()),
      updatedAt = rs.timestampOpt("updated_at").map(_.toInstant).getOrElse(Instant.now())
    )

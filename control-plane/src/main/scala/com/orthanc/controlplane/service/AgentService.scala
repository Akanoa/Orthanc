package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.AgentResponse
import com.orthanc.controlplane.repository.{AgentRepository, AgentRoleRepository, AiProviderRepository}
import com.typesafe.scalalogging.LazyLogging
import scalikejdbc.*

import java.util.UUID

class AgentService(
    agentRepository: AgentRepository,
    agentRoleRepository: AgentRoleRepository,
    aiProviderRepository: AiProviderRepository
) extends LazyLogging:

  private def validatePersonaName(name: String): Either[String, Unit] =
    if name.trim.isEmpty then Left("Persona name must not be empty")
    else if name.length > 50 then Left("Persona name must be 50 characters or fewer")
    else Right(())

  def createAgent(
      accountId: UUID,
      projectId: UUID,
      roleId: UUID,
      providerId: UUID,
      personaName: Option[String]
  ): Either[String, AgentResponse] =
    for
      _ <- personaName.filter(_.trim.nonEmpty).map(validatePersonaName).getOrElse(Right(()))
      result <- DB.localTx { implicit session =>
        // Validate role exists in this project
        agentRoleRepository.findById(roleId) match
          case None => Left("Role not found")
          case Some(role) if role.projectId != projectId => Left("Role not found")
          case Some(role) =>
            // Validate provider exists in this project
            aiProviderRepository.findById(providerId) match
              case None => Left("Provider not found")
              case Some(pwc) if pwc.provider.projectId != projectId => Left("Provider not found")
              case Some(pwc) =>
                // Resolve persona name
                val nameResult: Either[String, String] = personaName.map(_.trim).filter(_.nonEmpty) match
                  case Some(name) =>
                    agentRepository.findByProjectIdAndPersonaName(projectId, name) match
                      case Some(_) => Left(s"Persona name '$name' is already used in this project")
                      case None => Right(name)
                  case None =>
                    val usedNames = agentRepository.findByProjectId(projectId).map(_.personaName).toSet
                    RoleSeedDefinitions.nextAvailableName(usedNames) match
                      case Some(name) => Right(name)
                      case None => Right(role.label.trim.take(1) + "_" + UUID.randomUUID().toString.take(4))

                nameResult match
                  case Left(err) => Left(err)
                  case Right(resolvedName) =>
                    val entity = agentRepository.insert(projectId, roleId, providerId, resolvedName, accountId)
                    Right(AgentResponse(
                      id = entity.id,
                      project_id = entity.projectId,
                      role_id = entity.roleId,
                      role_label = role.label,
                      provider_id = entity.providerId,
                      provider_label = pwc.provider.label,
                      persona_name = entity.personaName,
                      created_at = entity.createdAt,
                      updated_at = entity.updatedAt
                    ))
      }
    yield result

  def listAgents(projectId: UUID): List[AgentResponse] =
    DB.readOnly { implicit session =>
      val agents = agentRepository.findByProjectId(projectId)
      if agents.isEmpty then List.empty
      else
        // Batch-fetch role and provider labels
        val roleIds = agents.map(_.roleId).distinct
        val providerIds = agents.map(_.providerId).distinct
        val rolesMap = roleIds.flatMap(id => agentRoleRepository.findById(id).map(r => r.id -> r.label)).toMap
        val providersMap = providerIds.flatMap(id => aiProviderRepository.findById(id).map(p => p.provider.id -> p.provider.label)).toMap

        agents.map { a =>
          AgentResponse(
            id = a.id,
            project_id = a.projectId,
            role_id = a.roleId,
            role_label = rolesMap.getOrElse(a.roleId, "Unknown"),
            provider_id = a.providerId,
            provider_label = providersMap.getOrElse(a.providerId, "Unknown"),
            persona_name = a.personaName,
            created_at = a.createdAt,
            updated_at = a.updatedAt
          )
        }
    }

  def getAgent(agentId: UUID): Option[AgentResponse] =
    DB.readOnly { implicit session =>
      agentRepository.findById(agentId).map { a =>
        val roleLabel = agentRoleRepository.findById(a.roleId).map(_.label).getOrElse("Unknown")
        val providerLabel = aiProviderRepository.findById(a.providerId).map(_.provider.label).getOrElse("Unknown")
        AgentResponse(
          id = a.id,
          project_id = a.projectId,
          role_id = a.roleId,
          role_label = roleLabel,
          provider_id = a.providerId,
          provider_label = providerLabel,
          persona_name = a.personaName,
          created_at = a.createdAt,
          updated_at = a.updatedAt
        )
      }
    }

  def updateAgent(
      accountId: UUID,
      projectId: UUID,
      agentId: UUID,
      personaName: Option[String],
      providerId: Option[UUID] = None
  ): Either[String, AgentResponse] =
    for
      _ <- personaName.map(validatePersonaName).getOrElse(Right(()))
      result <- DB.localTx { implicit session =>
        agentRepository.findById(agentId) match
          case None => Left("Agent not found")
          case Some(agent) if agent.projectId != projectId => Left("Agent not found")
          case Some(agent) =>
            val newName = personaName.map(_.trim).filter(_.nonEmpty).getOrElse(agent.personaName)
            // Check persona name uniqueness if changed
            val nameCheck =
              if newName != agent.personaName then
                agentRepository.findByProjectIdAndPersonaName(projectId, newName) match
                  case Some(conflict) if conflict.id != agentId =>
                    Left(s"Persona name '$newName' is already used in this project")
                  case _ => Right(())
              else Right(())

            nameCheck match
              case Left(err) => Left(err)
              case Right(_) =>
                // Validate provider if changed
                val providerCheck = providerId match
                  case Some(pid) if pid != agent.providerId =>
                    aiProviderRepository.findById(pid) match
                      case None => Left("Provider not found")
                      case Some(pwc) if pwc.provider.projectId != projectId => Left("Provider not found")
                      case Some(_) => Right(())
                  case _ => Right(())

                providerCheck match
                  case Left(err) => Left(err)
                  case Right(_) =>
                    agentRepository.update(agentId, newName, providerId)
                    // Re-fetch to get updated_at
                    agentRepository.findById(agentId) match
                      case Some(updated) =>
                        val roleLabel = agentRoleRepository.findById(updated.roleId).map(_.label).getOrElse("Unknown")
                        val providerLabel = aiProviderRepository.findById(updated.providerId).map(_.provider.label).getOrElse("Unknown")
                        Right(AgentResponse(
                          id = updated.id,
                          project_id = updated.projectId,
                          role_id = updated.roleId,
                          role_label = roleLabel,
                          provider_id = updated.providerId,
                          provider_label = providerLabel,
                          persona_name = updated.personaName,
                          created_at = updated.createdAt,
                          updated_at = updated.updatedAt
                        ))
                      case None => Left("Agent not found after update")
      }
    yield result

  def deleteAgent(
      accountId: UUID,
      projectId: UUID,
      agentId: UUID
  ): Either[String, Unit] =
    DB.localTx { implicit session =>
      agentRepository.findById(agentId) match
        case None => Left("Agent not found")
        case Some(agent) if agent.projectId != projectId => Left("Agent not found")
        case Some(_) =>
          agentRepository.delete(agentId)
          Right(())
    }

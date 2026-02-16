package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.{
  Account,
  AuditAction,
  Credential,
  ResourceType
}
import com.orthanc.controlplane.repository.{
  AccountRepository,
  AuditRepository,
  CredentialRepository,
  MembershipRepository
}
import com.typesafe.scalalogging.LazyLogging
import scalikejdbc.*

import java.util.UUID

class AccountService(
    accountRepository: AccountRepository,
    credentialRepository: CredentialRepository,
    membershipRepository: MembershipRepository,
    auditRepository: AuditRepository
) extends LazyLogging:

  def getAccount(accountId: UUID): Either[String, Account] =
    DB.readOnly { implicit session =>
      accountRepository.findById(accountId)
    }.toRight("Account not found")

  def getCredentials(accountId: UUID): List[Credential] =
    DB.readOnly { implicit session =>
      credentialRepository.findByAccountId(accountId)
    }

  /** Deactivate an account. Rejects with 409 if the account is the sole Owner
    * of any tenant (FR-004).
    */
  def deactivateAccount(
      accountId: UUID
  ): Either[String, Account] =
    DB.localTx { implicit session =>
      accountRepository.findById(accountId) match
        case None                               => Left("Account not found")
        case Some(account) if !account.isActive =>
          Left("Account is already deactivated")
        case Some(account) =>
          // Check sole-owner constraint
          val memberships = membershipRepository.findByAccountId(accountId)
          val soleOwnerTenants = memberships
            .filter(_.role.toString == "Owner")
            .filter { m =>
              membershipRepository.countOwnersByTenantId(m.tenantId) <= 1
            }

          if soleOwnerTenants.nonEmpty then
            val tenantIds = soleOwnerTenants.map(_.tenantId).mkString(", ")
            Left(
              s"Cannot deactivate: sole owner of tenant(s) $tenantIds. Transfer ownership first."
            )
          else
            accountRepository.updateIsActive(accountId, isActive = false)
            auditRepository.insert(
              actorId = accountId,
              tenantId = None,
              action = AuditAction.AccountDeactivated.value,
              resourceType = ResourceType.Account.value,
              resourceId = accountId
            )
            Right(
              account.copy(isActive = false)
            )
    }

  def reactivateAccount(accountId: UUID): Either[String, Account] =
    DB.localTx { implicit session =>
      accountRepository.findById(accountId) match
        case None                              => Left("Account not found")
        case Some(account) if account.isActive =>
          Left("Account is already active")
        case Some(account) =>
          accountRepository.updateIsActive(accountId, isActive = true)
          auditRepository.insert(
            actorId = accountId,
            tenantId = None,
            action = AuditAction.AccountReactivated.value,
            resourceType = ResourceType.Account.value,
            resourceId = accountId
          )
          Right(account.copy(isActive = true))
    }

  def updateCredentialNickname(
      accountId: UUID,
      credentialId: UUID,
      nickname: Option[String]
  ): Either[String, Unit] =
    DB.localTx { implicit session =>
      credentialRepository.findById(credentialId) match
        case None => Left("Credential not found")
        case Some(cred) if cred.accountId != accountId =>
          Left("Credential not found")
        case Some(_) =>
          credentialRepository.updateNickname(credentialId, nickname)
          Right(())
    }

  def deleteCredential(
      accountId: UUID,
      credentialId: UUID
  ): Either[String, Unit] =
    DB.localTx { implicit session =>
      credentialRepository.findById(credentialId) match
        case None => Left("Credential not found")
        case Some(cred) if cred.accountId != accountId =>
          Left("Credential not found")
        case Some(_) =>
          val count = credentialRepository.countByAccountId(accountId)
          if count <= 1 then Left("Cannot delete the last credential")
          else
            credentialRepository.delete(credentialId)
            auditRepository.insert(
              actorId = accountId,
              tenantId = None,
              action = AuditAction.CredentialRevoked.value,
              resourceType = ResourceType.Credential.value,
              resourceId = credentialId
            )
            Right(())
    }

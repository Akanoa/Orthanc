package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.{
  AuditAction,
  Invitation,
  InvitationState,
  ResourceType,
  TenantMembership,
  TenantRole
}
import com.orthanc.controlplane.repository.{
  AccountRepository,
  AuditRepository,
  InvitationRepository,
  MembershipRepository
}
import com.typesafe.scalalogging.LazyLogging
import scalikejdbc.*

import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

class MembershipService(
    accountRepository: AccountRepository,
    membershipRepository: MembershipRepository,
    invitationRepository: InvitationRepository,
    auditRepository: AuditRepository
) extends LazyLogging:

  private val InvitationExpiryDays = 7L

  // --- Invitations ---

  /** Invite a user to a tenant by account UUID. */
  def inviteUser(
      actorId: UUID,
      tenantId: UUID,
      inviteeAccountId: UUID
  ): Either[String, Invitation] =
    DB.localTx { implicit session =>
      // Guard: invitee account must exist
      accountRepository.findById(inviteeAccountId) match
        case None    => Left("Invitee account not found")
        case Some(_) =>
          // Guard: not already a member
          membershipRepository.findByAccountAndTenant(
            inviteeAccountId,
            tenantId
          ) match
            case Some(_) => Left("User is already a member of this tenant")
            case None    =>
              // Guard: no pending invitation
              if invitationRepository.hasPendingInvitation(
                  tenantId,
                  inviteeAccountId
                )
              then Left("A pending invitation already exists for this user")
              else
                val now = Instant.now()
                val invitation = Invitation(
                  id = UUID.randomUUID(),
                  tenantId = tenantId,
                  inviterId = actorId,
                  inviteeId = inviteeAccountId,
                  state = InvitationState.Pending,
                  createdAt = now,
                  expiresAt = now.plus(InvitationExpiryDays, ChronoUnit.DAYS),
                  respondedAt = None,
                  revokedBy = None,
                  revokedAt = None
                )
                invitationRepository.insert(invitation)

                auditRepository.insert(
                  actorId = actorId,
                  tenantId = Some(tenantId),
                  action = AuditAction.MemberInvited.value,
                  resourceType = ResourceType.Invitation.value,
                  resourceId = invitation.id,
                  details = Some(
                    s"""{"invitee_id":"$inviteeAccountId"}"""
                  )
                )

                Right(invitation)
    }

  /** Accept an invitation. Creates TenantMembership with role=MEMBER. */
  def acceptInvitation(
      accountId: UUID,
      invitationId: UUID
  ): Either[String, TenantMembership] =
    DB.localTx { implicit session =>
      invitationRepository.findById(invitationId) match
        case None => Left("Invitation not found")
        case Some(inv) if inv.inviteeId != accountId =>
          Left("Invitation not found")
        case Some(inv) if inv.state != InvitationState.Pending =>
          Left("Invitation is no longer pending")
        case Some(inv) if inv.expiresAt.isBefore(Instant.now()) =>
          // Mark as expired at query time per FR-013
          invitationRepository.updateState(
            invitationId,
            InvitationState.Expired
          )
          Left("Invitation has expired")
        case Some(inv) =>
          val now = Instant.now()
          invitationRepository.updateState(
            invitationId,
            InvitationState.Accepted,
            respondedAt = Some(now)
          )

          val membership = TenantMembership(
            id = UUID.randomUUID(),
            accountId = accountId,
            tenantId = inv.tenantId,
            role = TenantRole.Member,
            displayName = None,
            joinedAt = now,
            roleChangedAt = None
          )
          membershipRepository.insert(membership)

          auditRepository.insert(
            actorId = accountId,
            tenantId = Some(inv.tenantId),
            action = AuditAction.MemberJoined.value,
            resourceType = ResourceType.TenantMember.value,
            resourceId = membership.id,
            details = Some(
              s"""{"invitation_id":"$invitationId"}"""
            )
          )

          Right(membership)
    }

  def declineInvitation(
      accountId: UUID,
      invitationId: UUID
  ): Either[String, Unit] =
    DB.localTx { implicit session =>
      invitationRepository.findById(invitationId) match
        case None => Left("Invitation not found")
        case Some(inv) if inv.inviteeId != accountId =>
          Left("Invitation not found")
        case Some(inv) if inv.state != InvitationState.Pending =>
          Left("Invitation is no longer pending")
        case Some(inv) =>
          invitationRepository.updateState(
            invitationId,
            InvitationState.Declined,
            respondedAt = Some(Instant.now())
          )
          Right(())
    }

  def revokeInvitation(
      actorId: UUID,
      tenantId: UUID,
      invitationId: UUID
  ): Either[String, Unit] =
    DB.localTx { implicit session =>
      invitationRepository.findById(invitationId) match
        case None => Left("Invitation not found")
        case Some(inv) if inv.tenantId != tenantId =>
          Left("Invitation not found")
        case Some(inv) if inv.state != InvitationState.Pending =>
          Left("Invitation is no longer pending")
        case Some(inv) =>
          val now = Instant.now()
          invitationRepository.updateState(
            invitationId,
            InvitationState.Revoked,
            revokedBy = Some(actorId),
            revokedAt = Some(now)
          )

          auditRepository.insert(
            actorId = actorId,
            tenantId = Some(tenantId),
            action = AuditAction.InvitationRevoked.value,
            resourceType = ResourceType.Invitation.value,
            resourceId = invitationId
          )

          Right(())
    }

  def listPendingInvitationsForInvitee(
      accountId: UUID
  ): List[Invitation] =
    DB.readOnly { implicit session =>
      invitationRepository.findPendingByInvitee(accountId)
    }

  def listInvitationsForTenant(
      tenantId: UUID,
      stateFilter: Option[String] = None
  ): List[Invitation] =
    DB.readOnly { implicit session =>
      invitationRepository.findByTenantId(tenantId, stateFilter)
    }

  // --- Role Management ---

  /** Change a member's role. Enforces FR-018 constraints. */
  def changeMemberRole(
      actorId: UUID,
      tenantId: UUID,
      targetAccountId: UUID,
      newRole: TenantRole
  ): Either[String, TenantMembership] =
    DB.localTx { implicit session =>
      val actorMembership =
        membershipRepository.findByAccountAndTenant(actorId, tenantId)
      val targetMembership =
        membershipRepository.findByAccountAndTenant(targetAccountId, tenantId)

      (actorMembership, targetMembership) match
        case (None, _) => Left("Actor is not a member")
        case (_, None) => Left("Target is not a member of this tenant")
        case (Some(actor), Some(target)) =>
          // FR-018: Admin cannot promote to Owner
          if actor.role == TenantRole.Admin && newRole == TenantRole.Owner then
            Left("Admins cannot promote members to Owner")
          // FR-018: Admin cannot change other Admins
          else if actor.role == TenantRole.Admin && target.role == TenantRole.Admin
          then Left("Admins cannot change the role of other Admins")
          // Cannot change own role (use transfer ownership for Owner)
          else if actorId == targetAccountId then
            Left("Cannot change your own role")
          // FR-019: If demoting an Owner, ensure at least one Owner remains
          else if target.role == TenantRole.Owner && newRole != TenantRole.Owner
          then
            val ownerCount =
              membershipRepository.countOwnersByTenantId(tenantId)
            if ownerCount <= 1 then
              Left("Cannot demote the sole Owner of this tenant")
            else
              applyRoleChange(
                actorId,
                tenantId,
                target,
                newRole
              )
          else applyRoleChange(actorId, tenantId, target, newRole)
    }

  private def applyRoleChange(
      actorId: UUID,
      tenantId: UUID,
      target: TenantMembership,
      newRole: TenantRole
  )(using DBSession): Either[String, TenantMembership] =
    membershipRepository.updateRole(target.id, newRole)
    auditRepository.insert(
      actorId = actorId,
      tenantId = Some(tenantId),
      action = AuditAction.MemberRoleChanged.value,
      resourceType = ResourceType.TenantMember.value,
      resourceId = target.id,
      details = Some(
        s"""{"old_role":"${target.role}","new_role":"$newRole","target_account":"${target.accountId}"}"""
      )
    )
    Right(target.copy(role = newRole))

  /** Remove a member from a tenant. Cannot remove sole Owner (FR-019). */
  def removeMember(
      actorId: UUID,
      tenantId: UUID,
      targetAccountId: UUID
  ): Either[String, Unit] =
    DB.localTx { implicit session =>
      membershipRepository.findByAccountAndTenant(
        targetAccountId,
        tenantId
      ) match
        case None         => Left("Member not found in this tenant")
        case Some(target) =>
          if target.role == TenantRole.Owner then
            val ownerCount =
              membershipRepository.countOwnersByTenantId(tenantId)
            if ownerCount <= 1 then
              Left("Cannot remove the sole Owner of this tenant")
            else doRemoveMember(actorId, tenantId, target)
          else doRemoveMember(actorId, tenantId, target)
    }

  /** Leave a tenant. Cannot leave as sole Owner (FR-019). */
  def leaveTenant(
      accountId: UUID,
      tenantId: UUID
  ): Either[String, Unit] =
    DB.localTx { implicit session =>
      membershipRepository.findByAccountAndTenant(accountId, tenantId) match
        case None             => Left("Not a member of this tenant")
        case Some(membership) =>
          if membership.role == TenantRole.Owner then
            val ownerCount =
              membershipRepository.countOwnersByTenantId(tenantId)
            if ownerCount <= 1 then
              Left(
                "Cannot leave as the sole Owner. Transfer ownership first."
              )
            else doLeaveTenant(accountId, tenantId, membership)
          else doLeaveTenant(accountId, tenantId, membership)
    }

  private def doRemoveMember(
      actorId: UUID,
      tenantId: UUID,
      target: TenantMembership
  )(using DBSession): Either[String, Unit] =
    membershipRepository.delete(target.id)
    auditRepository.insert(
      actorId = actorId,
      tenantId = Some(tenantId),
      action = AuditAction.MemberRemoved.value,
      resourceType = ResourceType.TenantMember.value,
      resourceId = target.id,
      details = Some(
        s"""{"removed_account":"${target.accountId}"}"""
      )
    )
    Right(())

  private def doLeaveTenant(
      accountId: UUID,
      tenantId: UUID,
      membership: TenantMembership
  )(using DBSession): Either[String, Unit] =
    membershipRepository.delete(membership.id)
    auditRepository.insert(
      actorId = accountId,
      tenantId = Some(tenantId),
      action = AuditAction.MemberLeft.value,
      resourceType = ResourceType.TenantMember.value,
      resourceId = membership.id
    )
    Right(())

  // --- Display Name ---

  def updateMemberDisplayName(
      accountId: UUID,
      tenantId: UUID,
      displayName: Option[String]
  ): Either[String, Unit] =
    DB.localTx { implicit session =>
      membershipRepository.findByAccountAndTenant(accountId, tenantId) match
        case None    => Left("Not a member of this tenant")
        case Some(_) =>
          membershipRepository.updateDisplayName(
            accountId,
            tenantId,
            displayName
          )
          Right(())
    }

  // --- Queries ---

  def listMembers(tenantId: UUID): List[TenantMembership] =
    DB.readOnly { implicit session =>
      membershipRepository.findByTenantId(tenantId)
    }

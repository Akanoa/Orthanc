package com.orthanc.controlplane.repository

import com.orthanc.controlplane.model.{Invitation, InvitationState}
import scalikejdbc.*

import java.util.UUID

class InvitationRepository:

  def insert(invitation: Invitation)(using DBSession): Unit =
    sql"""INSERT INTO invitations (id, tenant_id, inviter_id, invitee_id, state, created_at, expires_at,
                                   responded_at, revoked_by, revoked_at)
          VALUES (${invitation.id.toString}::uuid, ${invitation.tenantId.toString}::uuid,
                  ${invitation.inviterId.toString}::uuid, ${invitation.inviteeId.toString}::uuid,
                  ${invitation.state.value}, ${invitation.createdAt}, ${invitation.expiresAt},
                  ${invitation.respondedAt}, ${invitation.revokedBy
        .map(_.toString)
        .orNull}::uuid,
                  ${invitation.revokedAt})""".update
      .apply()

  def findById(id: UUID)(using DBSession): Option[Invitation] =
    sql"""SELECT id, tenant_id, inviter_id, invitee_id, state, created_at, expires_at,
                 responded_at, revoked_by, revoked_at
          FROM invitations WHERE id = ${id.toString}::uuid"""
      .map(toInvitation)
      .single
      .apply()

  /** Find pending invitations for an invitee, filtering out expired ones at
    * query time.
    */
  def findPendingByInvitee(inviteeId: UUID)(using
      DBSession
  ): List[Invitation] =
    sql"""SELECT id, tenant_id, inviter_id, invitee_id, state, created_at, expires_at,
                 responded_at, revoked_by, revoked_at
          FROM invitations
          WHERE invitee_id = ${inviteeId.toString}::uuid
            AND state = 'PENDING'
            AND expires_at > now()
          ORDER BY created_at DESC"""
      .map(toInvitation)
      .list
      .apply()

  /** Find invitations for a tenant, optionally filtered by state. Expired
    * filtering applied for PENDING.
    */
  def findByTenantId(tenantId: UUID, stateFilter: Option[String] = None)(using
      DBSession
  ): List[Invitation] =
    val stateClause = stateFilter
      .map(s => sqls"AND state = $s")
      .getOrElse(sqls"")
    // For pending state, also filter out expired
    val expiryClause = stateFilter match
      case Some("PENDING") => sqls"AND expires_at > now()"
      case _               => sqls""
    sql"""SELECT id, tenant_id, inviter_id, invitee_id, state, created_at, expires_at,
                 responded_at, revoked_by, revoked_at
          FROM invitations
          WHERE tenant_id = ${tenantId.toString}::uuid $stateClause $expiryClause
          ORDER BY created_at DESC"""
      .map(toInvitation)
      .list
      .apply()

  def updateState(
      id: UUID,
      newState: InvitationState,
      respondedAt: Option[java.time.Instant] = None,
      revokedBy: Option[UUID] = None,
      revokedAt: Option[java.time.Instant] = None
  )(using DBSession): Int =
    sql"""UPDATE invitations
          SET state = ${newState.value},
              responded_at = ${respondedAt},
              revoked_by = ${revokedBy.map(_.toString).orNull}::uuid,
              revoked_at = ${revokedAt}
          WHERE id = ${id.toString}::uuid""".update.apply()

  /** Check if a pending (non-expired) invitation already exists for this
    * tenant+invitee.
    */
  def hasPendingInvitation(tenantId: UUID, inviteeId: UUID)(using
      DBSession
  ): Boolean =
    sql"""SELECT COUNT(*) AS cnt FROM invitations
          WHERE tenant_id = ${tenantId.toString}::uuid
            AND invitee_id = ${inviteeId.toString}::uuid
            AND state = 'PENDING'
            AND expires_at > now()"""
      .map(_.long("cnt"))
      .single
      .apply()
      .exists(_ > 0)

  private def toInvitation(rs: WrappedResultSet): Invitation =
    Invitation(
      id = UUID.fromString(rs.string("id")),
      tenantId = UUID.fromString(rs.string("tenant_id")),
      inviterId = UUID.fromString(rs.string("inviter_id")),
      inviteeId = UUID.fromString(rs.string("invitee_id")),
      state = InvitationState
        .fromString(rs.string("state"))
        .getOrElse(InvitationState.Pending),
      createdAt = rs
        .timestampOpt("created_at")
        .map(_.toInstant)
        .getOrElse(java.time.Instant.now()),
      expiresAt = rs
        .timestampOpt("expires_at")
        .map(_.toInstant)
        .getOrElse(java.time.Instant.now()),
      respondedAt = rs.timestampOpt("responded_at").map(_.toInstant),
      revokedBy = rs.stringOpt("revoked_by").map(UUID.fromString),
      revokedAt = rs.timestampOpt("revoked_at").map(_.toInstant)
    )

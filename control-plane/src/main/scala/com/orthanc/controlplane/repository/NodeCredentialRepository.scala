package com.orthanc.controlplane.repository

import com.orthanc.controlplane.model.NodeCredential
import scalikejdbc.*

import java.time.Instant
import java.util.UUID

class NodeCredentialRepository:

  def insert(credential: NodeCredential)(using DBSession): Unit =
    sql"""INSERT INTO node_credentials (id, node_registration_id, certificate_serial,
            certificate_fingerprint, status, issued_at, grace_deadline, revoked_at, replaced_by)
          VALUES (${credential.id.toString}::uuid, ${credential.nodeRegistrationId.toString}::uuid,
                  ${credential.certificateSerial}, ${credential.certificateFingerprint},
                  ${credential.status}, ${credential.issuedAt},
                  ${credential.graceDeadline.orNull},
                  ${credential.revokedAt.orNull},
                  ${credential.replacedBy
        .map(_.toString)
        .orNull}::uuid)""".update.apply()

  def findActiveByRegistrationId(registrationId: UUID)(using
      DBSession
  ): Option[NodeCredential] =
    sql"""SELECT * FROM node_credentials
          WHERE node_registration_id = ${registrationId.toString}::uuid
            AND status = 'ACTIVE'"""
      .map(toNodeCredential)
      .single
      .apply()

  def findBySerial(serial: String)(using DBSession): Option[NodeCredential] =
    sql"""SELECT * FROM node_credentials WHERE certificate_serial = $serial"""
      .map(toNodeCredential)
      .single
      .apply()

  def updateStatus(id: UUID, status: String)(using DBSession): Int =
    sql"""UPDATE node_credentials SET status = $status
          WHERE id = ${id.toString}::uuid""".update.apply()

  private def toNodeCredential(rs: WrappedResultSet): NodeCredential =
    NodeCredential(
      id = UUID.fromString(rs.string("id")),
      nodeRegistrationId = UUID.fromString(rs.string("node_registration_id")),
      certificateSerial = rs.string("certificate_serial"),
      certificateFingerprint = rs.bytes("certificate_fingerprint"),
      status = rs.string("status"),
      issuedAt =
        rs.timestampOpt("issued_at").map(_.toInstant).getOrElse(Instant.now()),
      graceDeadline = rs.timestampOpt("grace_deadline").map(_.toInstant),
      revokedAt = rs.timestampOpt("revoked_at").map(_.toInstant),
      replacedBy = rs.stringOpt("replaced_by").map(UUID.fromString)
    )

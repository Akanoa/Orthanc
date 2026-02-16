package com.orthanc.controlplane.repository

import com.orthanc.controlplane.model.Credential
import scalikejdbc.*

import java.util.UUID

class CredentialRepository:

  def findByAccountId(accountId: UUID)(using DBSession): List[Credential] =
    sql"""SELECT id, account_id, credential_id, public_key_cose, sign_count,
                 nickname, is_discoverable, created_at, last_used_at
          FROM credentials WHERE account_id = ${accountId.toString}::uuid"""
      .map(toCredential)
      .list
      .apply()

  def findByCredentialId(
      credentialId: Array[Byte]
  )(using DBSession): Option[Credential] =
    sql"""SELECT id, account_id, credential_id, public_key_cose, sign_count,
                 nickname, is_discoverable, created_at, last_used_at
          FROM credentials WHERE credential_id = $credentialId"""
      .map(toCredential)
      .single
      .apply()

  def findById(id: UUID)(using DBSession): Option[Credential] =
    sql"""SELECT id, account_id, credential_id, public_key_cose, sign_count,
                 nickname, is_discoverable, created_at, last_used_at
          FROM credentials WHERE id = ${id.toString}::uuid"""
      .map(toCredential)
      .single
      .apply()

  def insert(credential: Credential)(using DBSession): Unit =
    sql"""INSERT INTO credentials (id, account_id, credential_id, public_key_cose, sign_count,
                                   nickname, is_discoverable, created_at, last_used_at)
          VALUES (${credential.id.toString}::uuid, ${credential.accountId.toString}::uuid,
                  ${credential.credentialId}, ${credential.publicKeyCose}, ${credential.signCount},
                  ${credential.nickname}, ${credential.isDiscoverable},
                  ${credential.createdAt}, ${credential.lastUsedAt})""".update
      .apply()

  def updateSignCount(credentialId: Array[Byte], newSignCount: Long)(using
      DBSession
  ): Int =
    sql"UPDATE credentials SET sign_count = $newSignCount, last_used_at = now() WHERE credential_id = $credentialId".update
      .apply()

  def updateNickname(id: UUID, nickname: Option[String])(using DBSession): Int =
    sql"UPDATE credentials SET nickname = $nickname WHERE id = ${id.toString}::uuid".update
      .apply()

  def delete(id: UUID)(using DBSession): Int =
    sql"DELETE FROM credentials WHERE id = ${id.toString}::uuid".update
      .apply()

  def countByAccountId(accountId: UUID)(using DBSession): Long =
    sql"SELECT COUNT(*) AS cnt FROM credentials WHERE account_id = ${accountId.toString}::uuid"
      .map(_.long("cnt"))
      .single
      .apply()
      .getOrElse(0L)

  private def toCredential(rs: WrappedResultSet): Credential =
    Credential(
      id = UUID.fromString(rs.string("id")),
      accountId = UUID.fromString(rs.string("account_id")),
      credentialId = rs.bytes("credential_id"),
      publicKeyCose = rs.bytes("public_key_cose"),
      signCount = rs.long("sign_count"),
      nickname = rs.stringOpt("nickname"),
      isDiscoverable = rs.boolean("is_discoverable"),
      createdAt = rs
        .timestampOpt("created_at")
        .map(_.toInstant)
        .getOrElse(java.time.Instant.now()),
      lastUsedAt = rs.timestampOpt("last_used_at").map(_.toInstant)
    )

package com.orthanc.controlplane.auth

import com.typesafe.scalalogging.LazyLogging
import com.yubico.webauthn.{CredentialRepository, RegisteredCredential}
import com.yubico.webauthn.data.{
  ByteArray,
  PublicKeyCredentialDescriptor,
  PublicKeyCredentialType
}
import scalikejdbc.*

import java.util.{Optional, UUID}
import scala.jdk.CollectionConverters.*
import scala.jdk.OptionConverters.*

/** Yubico CredentialRepository implementation backed by ScalikeJDBC.
  *
  * Queries the `accounts` + `credentials` tables (replacing the old
  * `identities`-based IdentityRepository). Uses `accounts.id::text` as the
  * Yubico "username" — an opaque lookup key, not a human-readable name. See
  * research.md §1.
  */
class WebAuthnCredentialStore extends CredentialRepository with LazyLogging:

  override def getCredentialIdsForUsername(
      username: String
  ): java.util.Set[PublicKeyCredentialDescriptor] =
    parseAccountId(username) match
      case None            => java.util.Collections.emptySet()
      case Some(accountId) =>
        val rows = DB.readOnly { implicit session =>
          sql"SELECT credential_id FROM credentials WHERE account_id = ${accountId.toString}::uuid"
            .map(rs => rs.bytes("credential_id"))
            .list
            .apply()
        }
        rows
          .map { credIdBytes =>
            PublicKeyCredentialDescriptor
              .builder()
              .id(new ByteArray(credIdBytes))
              .`type`(PublicKeyCredentialType.PUBLIC_KEY)
              .build()
          }
          .toSet
          .asJava

  override def getUserHandleForUsername(username: String): Optional[ByteArray] =
    parseAccountId(username) match
      case None            => Optional.empty()
      case Some(accountId) =>
        DB.readOnly { implicit session =>
          sql"SELECT user_handle FROM accounts WHERE id = ${accountId.toString}::uuid"
            .map(rs => new ByteArray(rs.bytes("user_handle")))
            .single
            .apply()
        }.toJava

  override def getUsernameForUserHandle(
      userHandle: ByteArray
  ): Optional[String] =
    DB.readOnly { implicit session =>
      sql"SELECT id FROM accounts WHERE user_handle = ${userHandle.getBytes}"
        .map(rs => rs.string("id"))
        .single
        .apply()
    }.toJava

  override def lookup(
      credentialId: ByteArray,
      userHandle: ByteArray
  ): Optional[RegisteredCredential] =
    lookupByCredentialId(credentialId)
      .filter(_.getUserHandle == userHandle)

  override def lookupAll(
      credentialId: ByteArray
  ): java.util.Set[RegisteredCredential] =
    lookupByCredentialId(credentialId).toScala match
      case Some(record) => java.util.Set.of(record)
      case None         => java.util.Collections.emptySet()

  def updateSignCount(credentialId: ByteArray, newSignCount: Long): Unit =
    DB.localTx { implicit session =>
      sql"UPDATE credentials SET sign_count = $newSignCount, last_used_at = now() WHERE credential_id = ${credentialId.getBytes}".update
        .apply()
    }

  private def lookupByCredentialId(
      credentialId: ByteArray
  ): Optional[RegisteredCredential] =
    DB.readOnly { implicit session =>
      sql"""SELECT c.credential_id, c.public_key_cose, c.sign_count, a.user_handle
            FROM credentials c
            JOIN accounts a ON a.id = c.account_id
            WHERE c.credential_id = ${credentialId.getBytes}"""
        .map { rs =>
          RegisteredCredential
            .builder()
            .credentialId(new ByteArray(rs.bytes("credential_id")))
            .userHandle(new ByteArray(rs.bytes("user_handle")))
            .publicKeyCose(new ByteArray(rs.bytes("public_key_cose")))
            .signatureCount(rs.long("sign_count"))
            .build()
        }
        .single
        .apply()
    }.toJava

  private def parseAccountId(username: String): Option[UUID] =
    try Some(UUID.fromString(username))
    catch
      case _: IllegalArgumentException =>
        logger.warn("Invalid account UUID as Yubico username: {}", username)
        None

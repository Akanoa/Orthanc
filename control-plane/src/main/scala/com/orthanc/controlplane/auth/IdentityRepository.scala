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

/** Yubico CredentialRepository (V1) implementation backed by ScalikeJDBC.
  *
  * Each identity row is a single passkey (1:1 identity-to-credential).
  */
class IdentityRepository extends CredentialRepository with LazyLogging:

  override def getCredentialIdsForUsername(
      username: String
  ): java.util.Set[PublicKeyCredentialDescriptor] =
    // In our PoC, display_name serves as username
    val rows = DB.readOnly { implicit session =>
      sql"SELECT credential_id FROM identities WHERE display_name = $username"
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
    DB.readOnly { implicit session =>
      sql"SELECT user_handle FROM identities WHERE display_name = $username LIMIT 1"
        .map(rs => new ByteArray(rs.bytes("user_handle")))
        .single
        .apply()
    }.toJava

  override def getUsernameForUserHandle(
      userHandle: ByteArray
  ): Optional[String] =
    DB.readOnly { implicit session =>
      sql"SELECT display_name FROM identities WHERE user_handle = ${userHandle.getBytes} LIMIT 1"
        .map(_.string("display_name"))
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

  def insert(
      id: UUID,
      credentialId: ByteArray,
      publicKeyCose: ByteArray,
      signCount: Long,
      userHandle: ByteArray,
      displayName: String,
      isDiscoverable: Boolean
  ): Unit =
    DB.localTx { implicit session =>
      sql"""INSERT INTO identities (id, credential_id, public_key_cose, sign_count, user_handle, display_name, is_discoverable)
            VALUES (${id.toString}::uuid, ${credentialId.getBytes}, ${publicKeyCose.getBytes}, $signCount, ${userHandle.getBytes}, $displayName, $isDiscoverable)""".update
        .apply()
    }

  def updateSignCount(credentialId: ByteArray, newSignCount: Long): Unit =
    DB.localTx { implicit session =>
      sql"UPDATE identities SET sign_count = $newSignCount WHERE credential_id = ${credentialId.getBytes}".update
        .apply()
    }

  def findDisplayName(userHandle: ByteArray): Option[String] =
    DB.readOnly { implicit session =>
      sql"SELECT display_name FROM identities WHERE user_handle = ${userHandle.getBytes}"
        .map(_.string("display_name"))
        .single
        .apply()
    }

  private def lookupByCredentialId(
      credentialId: ByteArray
  ): Optional[RegisteredCredential] =
    DB.readOnly { implicit session =>
      sql"""SELECT id, credential_id, public_key_cose, sign_count, user_handle, display_name, is_discoverable
            FROM identities WHERE credential_id = ${credentialId.getBytes}"""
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

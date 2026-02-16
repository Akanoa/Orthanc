package com.orthanc.controlplane.auth

import com.orthanc.controlplane.config.WebAuthnConfig
import com.orthanc.controlplane.model.{Account, Credential}
import com.orthanc.controlplane.repository.{
  AccountRepository,
  CredentialRepository as CredRepo
}
import com.typesafe.scalalogging.LazyLogging
import com.yubico.webauthn.{
  AssertionRequest,
  FinishAssertionOptions,
  FinishRegistrationOptions,
  RelyingParty,
  StartAssertionOptions,
  StartRegistrationOptions
}
import com.yubico.webauthn.data.{
  AuthenticatorSelectionCriteria,
  ByteArray,
  ResidentKeyRequirement,
  RelyingPartyIdentity,
  UserIdentity,
  UserVerificationRequirement
}
import scalikejdbc.*

import java.security.SecureRandom
import java.time.Instant
import java.util.UUID

class WebAuthnService(
    config: WebAuthnConfig,
    credentialStore: WebAuthnCredentialStore,
    challengeStore: ChallengeStore,
    accountRepository: AccountRepository,
    credentialRepository: CredRepo
) extends LazyLogging:

  private val random = new SecureRandom()

  private val rpIdentity = RelyingPartyIdentity
    .builder()
    .id(config.rpId)
    .name(config.rpName)
    .build()

  private val rp = RelyingParty
    .builder()
    .identity(rpIdentity)
    .credentialRepository(credentialStore)
    .origins(java.util.Set.of(config.origin))
    .build()

  // --- First-Time Registration (creates new Account + first Credential) ---

  def beginRegistration(): (String, String) =
    val userHandleBytes = new Array[Byte](64)
    random.nextBytes(userHandleBytes)
    val userHandle = new ByteArray(userHandleBytes)

    // Use a temporary placeholder for the Yubico UserIdentity name.
    // Account UUID is assigned at finishRegistration; for beginRegistration
    // we use a temporary ID since the account doesn't exist yet.
    val tempId = UUID.randomUUID().toString

    val userIdentity = UserIdentity
      .builder()
      .name(tempId)
      .displayName(tempId)
      .id(userHandle)
      .build()

    val options = rp.startRegistration(
      StartRegistrationOptions
        .builder()
        .user(userIdentity)
        .authenticatorSelection(
          AuthenticatorSelectionCriteria
            .builder()
            .residentKey(ResidentKeyRequirement.PREFERRED)
            .userVerification(UserVerificationRequirement.PREFERRED)
            .build()
        )
        .build()
    )

    val browserJson = options.toCredentialsCreateJson()
    val serverJson = options.toJson()
    val challengeId = challengeStore.store(
      challenge = options.getChallenge,
      userHandle = Some(userHandle),
      requestJson = serverJson
    )

    logger.debug("Registration ceremony started, challengeId={}", challengeId)
    (challengeId, browserJson)

  def finishRegistration(challengeId: String, credentialJson: String): UUID =
    val challengeData = challengeStore
      .consume(challengeId)
      .getOrElse(throw CeremonyException("Challenge expired or not found"))

    val pkc = com.yubico.webauthn.data.PublicKeyCredential
      .parseRegistrationResponseJson(credentialJson)

    val creationOptions =
      com.yubico.webauthn.data.PublicKeyCredentialCreationOptions
        .fromJson(challengeData.requestJson)

    val result = rp.finishRegistration(
      FinishRegistrationOptions
        .builder()
        .request(creationOptions)
        .response(pkc)
        .build()
    )

    val userHandle = challengeData.userHandle
      .getOrElse(
        throw CeremonyException("Missing user handle in challenge data")
      )

    val now = Instant.now()
    val accountId = UUID.randomUUID()
    val credentialId = UUID.randomUUID()

    DB.localTx { implicit session =>
      val account = Account(
        id = accountId,
        userHandle = userHandle.getBytes,
        isActive = true,
        createdAt = now,
        updatedAt = now
      )
      accountRepository.insert(account)

      val credential = Credential(
        id = credentialId,
        accountId = accountId,
        credentialId = result.getKeyId.getId.getBytes,
        publicKeyCose = result.getPublicKeyCose.getBytes,
        signCount = result.getSignatureCount,
        nickname = None,
        isDiscoverable = result.isDiscoverable.orElse(true),
        createdAt = now,
        lastUsedAt = None
      )
      credentialRepository.insert(credential)
    }

    logger.info("Account registered: {}", accountId)
    accountId

  // --- Add Credential (authenticated user adding another passkey, FR-002) ---

  def beginAddCredential(accountId: UUID): (String, String) =
    val account = DB
      .readOnly { implicit session =>
        accountRepository.findById(accountId)
      }
      .getOrElse(throw CeremonyException("Account not found"))

    val userHandle = new ByteArray(account.userHandle)

    val userIdentity = UserIdentity
      .builder()
      .name(accountId.toString)
      .displayName(accountId.toString)
      .id(userHandle)
      .build()

    val options = rp.startRegistration(
      StartRegistrationOptions
        .builder()
        .user(userIdentity)
        .authenticatorSelection(
          AuthenticatorSelectionCriteria
            .builder()
            .residentKey(ResidentKeyRequirement.PREFERRED)
            .userVerification(UserVerificationRequirement.PREFERRED)
            .build()
        )
        .build()
    )

    val browserJson = options.toCredentialsCreateJson()
    val serverJson = options.toJson()
    val challengeId = challengeStore.store(
      challenge = options.getChallenge,
      userHandle = Some(userHandle),
      requestJson = serverJson
    )

    logger.debug(
      "Add-credential ceremony started for account {}, challengeId={}",
      accountId,
      challengeId
    )
    (challengeId, browserJson)

  def finishAddCredential(
      accountId: UUID,
      challengeId: String,
      credentialJson: String
  ): UUID =
    val challengeData = challengeStore
      .consume(challengeId)
      .getOrElse(throw CeremonyException("Challenge expired or not found"))

    val pkc = com.yubico.webauthn.data.PublicKeyCredential
      .parseRegistrationResponseJson(credentialJson)

    val creationOptions =
      com.yubico.webauthn.data.PublicKeyCredentialCreationOptions
        .fromJson(challengeData.requestJson)

    val result = rp.finishRegistration(
      FinishRegistrationOptions
        .builder()
        .request(creationOptions)
        .response(pkc)
        .build()
    )

    val now = Instant.now()
    val credentialId = UUID.randomUUID()

    DB.localTx { implicit session =>
      val credential = Credential(
        id = credentialId,
        accountId = accountId,
        credentialId = result.getKeyId.getId.getBytes,
        publicKeyCose = result.getPublicKeyCose.getBytes,
        signCount = result.getSignatureCount,
        nickname = None,
        isDiscoverable = result.isDiscoverable.orElse(true),
        createdAt = now,
        lastUsedAt = None
      )
      credentialRepository.insert(credential)
    }

    logger.info(
      "Credential added to account {}: {}",
      accountId,
      credentialId
    )
    credentialId

  // --- Authentication ---

  def beginAuthentication(): (String, String) =
    val options = rp.startAssertion(
      StartAssertionOptions
        .builder()
        .userVerification(UserVerificationRequirement.PREFERRED)
        .build()
    )

    val optionsJson = options.toCredentialsGetJson()
    val challengeId = challengeStore.store(
      challenge = options.getPublicKeyCredentialRequestOptions.getChallenge,
      userHandle = None,
      requestJson = options.toJson()
    )

    logger.debug("Authentication ceremony started, challengeId={}", challengeId)
    (challengeId, optionsJson)

  /** Returns accountId on successful authentication. */
  def finishAuthentication(
      challengeId: String,
      credentialJson: String
  ): UUID =
    val challengeData = challengeStore
      .consume(challengeId)
      .getOrElse(throw CeremonyException("Challenge expired or not found"))

    val pkc = com.yubico.webauthn.data.PublicKeyCredential
      .parseAssertionResponseJson(credentialJson)

    val assertionRequest = AssertionRequest.fromJson(challengeData.requestJson)

    val result = rp.finishAssertion(
      FinishAssertionOptions
        .builder()
        .request(assertionRequest)
        .response(pkc)
        .build()
    )

    if !result.isSuccess then
      throw CeremonyException("Authentication failed: assertion not verified")

    // Update sign count for cloning detection
    credentialStore.updateSignCount(
      result.getCredential.getCredentialId,
      result.getSignatureCount
    )

    // Look up the account by user handle
    val userHandle = result.getCredential.getUserHandle
    val accountId = findAccountByUserHandle(userHandle)

    logger.info("Account authenticated: {}", accountId)
    accountId

  private def findAccountByUserHandle(userHandle: ByteArray): UUID =
    DB.readOnly { implicit session =>
      sql"SELECT id FROM accounts WHERE user_handle = ${userHandle.getBytes}"
        .map(rs => UUID.fromString(rs.string("id")))
        .single
        .apply()
    }.getOrElse(throw CeremonyException("Account not found for user handle"))

case class CeremonyException(message: String) extends RuntimeException(message)

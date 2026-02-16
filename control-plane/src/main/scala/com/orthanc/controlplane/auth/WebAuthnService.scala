package com.orthanc.controlplane.auth

import com.orthanc.controlplane.config.WebAuthnConfig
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

import java.security.SecureRandom
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.UUID

class WebAuthnService(
    config: WebAuthnConfig,
    identityRepository: IdentityRepository,
    challengeStore: ChallengeStore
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
    .credentialRepository(identityRepository)
    .origins(java.util.Set.of(config.origin))
    .build()

  // --- Registration ---

  def beginRegistration(displayName: Option[String]): (String, String) =
    val userHandleBytes = new Array[Byte](64)
    random.nextBytes(userHandleBytes)
    val userHandle = new ByteArray(userHandleBytes)

    val name = displayName.getOrElse(
      s"Orthanc User ${DateTimeFormatter.ISO_INSTANT.format(Instant.now())}"
    )

    val userIdentity = UserIdentity
      .builder()
      .name(name)
      .displayName(name)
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

    // Reconstruct the creation options from stored JSON to validate against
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

    val identityId = UUID.randomUUID()
    val userHandle = challengeData.userHandle
      .getOrElse(
        throw CeremonyException("Missing user handle in challenge data")
      )

    identityRepository.insert(
      id = identityId,
      credentialId = result.getKeyId.getId,
      publicKeyCose = result.getPublicKeyCose,
      signCount = result.getSignatureCount,
      userHandle = userHandle,
      displayName = creationOptions.getUser.getDisplayName,
      isDiscoverable = result.isDiscoverable.orElse(true)
    )

    logger.info("Identity registered: {}", identityId)
    identityId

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

  /** Returns (identityId, displayName) on successful authentication. */
  def finishAuthentication(
      challengeId: String,
      credentialJson: String
  ): (UUID, String) =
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
    identityRepository.updateSignCount(
      result.getCredential.getCredentialId,
      result.getSignatureCount
    )

    // Look up the identity ID and display name from the DB
    val userHandle = result.getCredential.getUserHandle
    val (identityId, displayName) = findIdentityByUserHandle(userHandle)

    logger.info("Identity authenticated: {}", identityId)
    (identityId, displayName)

  /** Get display name for a user handle. */
  def getDisplayName(userHandle: ByteArray): String =
    identityRepository.findDisplayName(userHandle).getOrElse("Unknown")

  private def findIdentityByUserHandle(userHandle: ByteArray): (UUID, String) =
    import scalikejdbc.*
    DB.readOnly { implicit session =>
      sql"SELECT id, display_name FROM identities WHERE user_handle = ${userHandle.getBytes}"
        .map(rs =>
          (UUID.fromString(rs.string("id")), rs.string("display_name"))
        )
        .single
        .apply()
    }.getOrElse(throw CeremonyException("Identity not found for user handle"))

case class CeremonyException(message: String) extends RuntimeException(message)

package com.orthanc.controlplane.auth

import com.typesafe.scalalogging.LazyLogging
import com.yubico.webauthn.data.ByteArray

import java.security.SecureRandom
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import scala.jdk.CollectionConverters.*

final case class ChallengeData(
    challenge: ByteArray,
    userHandle: Option[ByteArray],
    requestJson: String,
    createdAt: Instant
)

class ChallengeStore extends LazyLogging:
  private val challenges = new ConcurrentHashMap[String, ChallengeData]()
  private val random = new SecureRandom()
  private val ChallengeTtlMinutes = 5L

  def store(
      challenge: ByteArray,
      userHandle: Option[ByteArray],
      requestJson: String
  ): String =
    val idBytes = new Array[Byte](16)
    random.nextBytes(idBytes)
    val challengeId =
      Base64.getUrlEncoder.withoutPadding().encodeToString(idBytes)
    challenges.put(
      challengeId,
      ChallengeData(
        challenge = challenge,
        userHandle = userHandle,
        requestJson = requestJson,
        createdAt = Instant.now()
      )
    )
    logger.debug("Challenge stored with id {}", challengeId)
    challengeId

  /** Consume a challenge (single-use). Returns the data and removes it from the
    * store.
    */
  def consume(challengeId: String): Option[ChallengeData] =
    val data = Option(challenges.remove(challengeId))
    data.filter(
      _.createdAt
        .plus(ChallengeTtlMinutes, ChronoUnit.MINUTES)
        .isAfter(Instant.now())
    )

  def cleanupExpired(): Int =
    val cutoff = Instant.now().minus(ChallengeTtlMinutes, ChronoUnit.MINUTES)
    val expired = challenges
      .entrySet()
      .asScala
      .filter(_.getValue.createdAt.isBefore(cutoff))
      .map(_.getKey)
      .toList
    expired.foreach(challenges.remove)
    if expired.nonEmpty then
      logger.debug("Cleaned up {} expired challenges", expired.size)
    expired.size

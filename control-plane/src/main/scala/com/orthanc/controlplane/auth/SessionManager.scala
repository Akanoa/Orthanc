package com.orthanc.controlplane.auth

import com.typesafe.scalalogging.LazyLogging

import java.security.SecureRandom
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.{Base64, UUID}
import java.util.concurrent.ConcurrentHashMap
import scala.jdk.CollectionConverters.*

final case class SessionData(
    accountId: UUID,
    createdAt: Instant,
    expiresAt: Instant
)

class SessionManager extends LazyLogging:
  private val sessions = new ConcurrentHashMap[String, SessionData]()
  private val random = new SecureRandom()
  private val SessionDurationHours = 24L

  def create(accountId: UUID): String =
    val tokenBytes = new Array[Byte](32) // 256 bits
    random.nextBytes(tokenBytes)
    val token = Base64.getUrlEncoder.withoutPadding().encodeToString(tokenBytes)
    val now = Instant.now()
    sessions.put(
      token,
      SessionData(
        accountId = accountId,
        createdAt = now,
        expiresAt = now.plus(SessionDurationHours, ChronoUnit.HOURS)
      )
    )
    logger.debug("Session created for account {}", accountId)
    token

  def validate(token: String): Option[SessionData] =
    Option(sessions.get(token)).filter(_.expiresAt.isAfter(Instant.now()))

  def invalidate(token: String): Boolean =
    val removed = sessions.remove(token) != null
    if removed then logger.debug("Session invalidated")
    removed

  def cleanupExpired(): Int =
    val now = Instant.now()
    val expired = sessions
      .entrySet()
      .asScala
      .filter(_.getValue.expiresAt.isBefore(now))
      .map(_.getKey)
      .toList
    expired.foreach(sessions.remove)
    if expired.nonEmpty then
      logger.debug("Cleaned up {} expired sessions", expired.size)
    expired.size

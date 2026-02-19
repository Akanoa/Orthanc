package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.*
import com.orthanc.controlplane.repository.{
  AuditRepository,
  EnrollmentTokenRepository,
  NodeCredentialRepository,
  NodeRegistrationRepository
}
import com.typesafe.scalalogging.LazyLogging
import scalikejdbc.*

import java.security.{MessageDigest, SecureRandom}
import java.time.Instant
import java.util.{Base64, UUID}

/** Service for enrollment token management and node enrollment/lifecycle.
  *
  * All public methods return Either[String, T] where Left is an error message.
  * Each method opens its own DB transaction.
  */
class EnrollmentService(
    tokenRepository: EnrollmentTokenRepository,
    registrationRepository: NodeRegistrationRepository,
    credentialRepository: NodeCredentialRepository,
    auditRepository: AuditRepository
) extends LazyLogging:

  private val secureRandom = new SecureRandom()

  // --- US3: Token Management ---

  /** Create an enrollment token. Returns (tokenId, rawSecret) on success. The
    * raw secret is shown once and never stored in plaintext (FR-005).
    */
  def createToken(
      projectId: UUID,
      createdBy: UUID,
      requestedCpuCores: Double,
      requestedRamMb: Long,
      requestedDiskStorageMb: Int,
      usageMode: String,
      maxUses: Int,
      expiresAt: Option[Instant]
  ): Either[String, (UUID, String)] =
    DB.localTx { implicit session =>
      val tokenId = UUID.randomUUID()
      val secret = new Array[Byte](32)
      secureRandom.nextBytes(secret)
      val secretHash = MessageDigest.getInstance("SHA-256").digest(secret)
      val rawSecret =
        Base64.getUrlEncoder.withoutPadding().encodeToString(secret)

      val resolvedExpiry = expiresAt.getOrElse(Instant.now().plusSeconds(86400))
      val now = Instant.now()

      // Validate expiry (max 7 days from now)
      val maxExpiry = Instant.now().plusSeconds(7 * 86400)
      if resolvedExpiry.isAfter(maxExpiry) then
        Left("Expiration cannot be more than 7 days from now")
      else
        val validatedMaxUses = usageMode match
          case "SINGLE_USE" => Right(1)
          case "MULTI_USE"  =>
            if maxUses < 1 then
              Left("max_uses must be at least 1 for MULTI_USE")
            else Right(maxUses)
          case _ => Left(s"Invalid usage_mode: $usageMode")

        validatedMaxUses.flatMap { resolvedMaxUses =>
          val token = EnrollmentToken(
            id = tokenId,
            projectId = Some(projectId),
            tenantId = None,
            enrollmentScope = "PROJECT",
            secretHash = secretHash,
            usageMode = usageMode,
            maxUses = resolvedMaxUses,
            usageCount = 0,
            status = TokenStatus.Active.value,
            requestedCpuCores = requestedCpuCores,
            requestedRamMb = requestedRamMb,
            requestedDiskStorageMb = requestedDiskStorageMb,
            label = None,
            expiresAt = resolvedExpiry,
            createdBy = createdBy,
            createdAt = now
          )

          tokenRepository.insert(token)

          auditRepository.insert(
            actorId = createdBy,
            tenantId = None,
            action = AuditAction.EnrollmentTokenCreated.value,
            resourceType = ResourceType.EnrollmentToken.value,
            resourceId = tokenId,
            details =
              Some(s"""{"project_id":"$projectId","usage_mode":"$usageMode"}""")
          )

          // Do not log the raw secret (FR-009)
          logger.info(
            s"Created enrollment token id=$tokenId for project=$projectId"
          )
          Right((tokenId, rawSecret))
        } // end validatedMaxUses.flatMap
    }

  /** List enrollment tokens for a project. */
  def listTokens(
      projectId: UUID,
      statusFilter: Option[String]
  ): Either[String, List[EnrollmentToken]] =
    DB.readOnly { implicit session =>
      Right(tokenRepository.listByProjectId(projectId, statusFilter))
    }

  /** Revoke an enrollment token (FR-008). */
  def revokeToken(
      tokenId: UUID,
      reason: String,
      revokedBy: UUID
  ): Either[String, Unit] =
    DB.localTx { implicit session =>
      tokenRepository.findById(tokenId) match
        case None        => Left("Token not found")
        case Some(token) =>
          if token.status != TokenStatus.Active.value then
            Left(s"Cannot revoke token in status ${token.status}")
          else
            tokenRepository.updateStatus(tokenId, TokenStatus.Revoked.value)

            auditRepository.insert(
              actorId = revokedBy,
              tenantId = None,
              action = AuditAction.EnrollmentTokenRevoked.value,
              resourceType = ResourceType.EnrollmentToken.value,
              resourceId = tokenId,
              details = Some(s"""{"reason":"$reason"}""")
            )

            logger.info(s"Revoked enrollment token id=$tokenId reason=$reason")
            Right(())
    }

  // --- US1: Node Enrollment ---

  /** Result of an enrollment attempt. */
  case class EnrollmentResult(
      nodeId: UUID,
      projectId: UUID,
      clientCertificate: Array[Byte],
      clientPrivateKey: Array[Byte],
      caCertificate: Array[Byte],
      reservedResources: ResourceEnvelope,
      existingReservations: ResourceEnvelope
  )

  case class ResourceEnvelope(cpuCores: Double, ramMb: Long, diskStorageMb: Int)

  /** Enroll a node using an enrollment token (FR-001 through FR-004). */
  def enrollNode(
      tokenSecret: String,
      cpuCores: Double,
      ramMb: Long,
      diskStorageMb: Int,
      hostname: String,
      os: String,
      agentVersion: String,
      certificateIssuer: (UUID, UUID) => CertificateResult
  ): Either[String, EnrollmentResult] =
    DB.localTx { implicit session =>
      // Hash the presented secret
      val secretBytes = Base64.getUrlDecoder.decode(tokenSecret)
      val secretHash = MessageDigest.getInstance("SHA-256").digest(secretBytes)

      // Look up token by hash
      tokenRepository.findBySecretHash(secretHash) match
        case None        => Left("Invalid enrollment token")
        case Some(token) =>
          // Enrollment tokens must be project-scoped
          token.projectId match
            case None            => Left("Token is not project-scoped")
            case Some(projectId) =>
              validateAndEnroll(
                token,
                projectId,
                cpuCores,
                ramMb,
                diskStorageMb,
                hostname,
                os,
                agentVersion,
                certificateIssuer
              )
    }

  private def validateAndEnroll(
      token: EnrollmentToken,
      projectId: UUID,
      cpuCores: Double,
      ramMb: Long,
      diskStorageMb: Int,
      hostname: String,
      os: String,
      agentVersion: String,
      certificateIssuer: (UUID, UUID) => CertificateResult
  )(using DBSession): Either[String, EnrollmentResult] =
    if token.status != TokenStatus.Active.value then
      Left(s"Token is ${token.status.toLowerCase}")
    else if token.expiresAt.isBefore(Instant.now()) then
      tokenRepository.updateStatus(token.id, TokenStatus.Expired.value)
      Left("Token has expired")
    else
      val shortfalls = List.newBuilder[String]
      if cpuCores < token.requestedCpuCores then
        shortfalls += s"CPU: node has ${cpuCores} cores, token requires ${token.requestedCpuCores}"
      if ramMb < token.requestedRamMb then
        shortfalls += s"RAM: node has ${ramMb} MB, token requires ${token.requestedRamMb} MB"
      if diskStorageMb < token.requestedDiskStorageMb then
        shortfalls += s"Disk: node has ${diskStorageMb} MB, token requires ${token.requestedDiskStorageMb} MB"
      val issues = shortfalls.result()
      if issues.nonEmpty then Left(s"Insufficient node capacity: ${issues.mkString("; ")}")
      else
        // Check for duplicate active registration on this project (feature 040)
        registrationRepository.findActiveByProjectAndHostname(projectId, hostname) match
          case Some(existing) =>
            Left(s"Node '${hostname}' is already enrolled on project ${projectId} (status: ${existing.status})")
          case None =>
            if !tokenRepository.incrementUsageCount(token.id) then
              tokenRepository.updateStatus(token.id, TokenStatus.Exhausted.value)
              Left("Token has been exhausted")
            else
              // Check if token is now exhausted after increment
              tokenRepository.findById(token.id).foreach { t =>
                if t.usageCount >= t.maxUses then
                  tokenRepository.updateStatus(token.id, TokenStatus.Exhausted.value)
              }

              // Create node registration
              val nodeId = UUID.randomUUID()
              val now = Instant.now()
              val registration = NodeRegistration(
                id = nodeId,
                projectId = projectId,
                tenantId = token.tenantId,
                enrollmentScope = token.enrollmentScope,
                enrollmentTokenId = token.id,
                status = RegistrationStatus.Active.value,
                reservedCpuCores = token.requestedCpuCores,
                reservedRamMb = token.requestedRamMb,
                reservedDiskStorageMb = token.requestedDiskStorageMb,
                nodeHostname = hostname,
                nodeOs = Some(os),
                nodeAgentVersion = Some(agentVersion),
                lastHeartbeatAt = None,
                enrolledAt = now,
                decommissionedAt = None,
                createdAt = now
              )
              registrationRepository.insert(registration)

              // Issue certificate
              val certResult = certificateIssuer(nodeId, projectId)

              // Store credential
              val credential = NodeCredential(
                id = UUID.randomUUID(),
                nodeRegistrationId = nodeId,
                certificateSerial = certResult.serial,
                certificateFingerprint = certResult.fingerprint,
                status = CredentialStatus.Active.value,
                issuedAt = now,
                graceDeadline = None,
                revokedAt = None,
                replacedBy = None
              )
              credentialRepository.insert(credential)

              // Audit
              auditRepository.insert(
                actorId = token.createdBy,
                tenantId = token.tenantId,
                action = AuditAction.NodeEnrolled.value,
                resourceType = ResourceType.Node.value,
                resourceId = nodeId,
                details = Some(
                  s"""{"project_id":"$projectId","token_id":"${token.id}","hostname":"$hostname"}"""
                )
              )

              // Query aggregated reservations for this hostname (includes the just-inserted registration)
              val aggregated = registrationRepository.sumReservationsByHostname(hostname)

              logger.info(s"Enrolled node id=$nodeId in project=$projectId")
              Right(
                EnrollmentResult(
                  nodeId = nodeId,
                  projectId = projectId,
                  clientCertificate = certResult.certPem,
                  clientPrivateKey = certResult.keyPem,
                  caCertificate = certResult.caCertPem,
                  reservedResources = ResourceEnvelope(
                    token.requestedCpuCores,
                    token.requestedRamMb,
                    token.requestedDiskStorageMb
                  ),
                  existingReservations = ResourceEnvelope(
                    aggregated.cpuCores,
                    aggregated.ramMb,
                    aggregated.diskStorageMb
                  )
                )
              )

  // --- US4: Node Lifecycle ---

  /** Enriched node registration with hostname-level aggregated reservations. */
  case class EnrichedNodeRegistration(
      registration: NodeRegistration,
      totalReserved: AggregatedReservations
  )

  /** List enrolled nodes for a project.
    * When no status filter is specified, DECOMMISSIONED nodes are excluded
    * so they don't appear in the UI (feature 038, US2).
    * Each node is enriched with aggregated per-hostname reservations.
    */
  def listEnrolledNodes(
      projectId: UUID,
      statusFilter: Option[String]
  ): Either[String, List[EnrichedNodeRegistration]] =
    DB.readOnly { implicit session =>
      val nodes = statusFilter match
        case Some(_) =>
          registrationRepository.listByProjectId(projectId, statusFilter)
        case None =>
          registrationRepository.listByProjectIdExcluding(
            projectId, RegistrationStatus.Decommissioned.value
          )

      // Batch-query aggregated reservations per distinct hostname
      val hostnames = nodes.map(_.nodeHostname).distinct
      val aggregations = hostnames.map { h =>
        h -> registrationRepository.sumReservationsByHostname(h)
      }.toMap

      Right(nodes.map { n =>
        EnrichedNodeRegistration(
          registration = n,
          totalReserved = aggregations.getOrElse(
            n.nodeHostname,
            AggregatedReservations(0.0, 0L, 0)
          )
        )
      })
    }

  /** Unenroll a node (transition to DRAINING). */
  def unenrollNode(
      nodeId: UUID,
      projectId: UUID,
      reason: String,
      unenrolledBy: UUID
  ): Either[String, Unit] =
    DB.localTx { implicit session =>
      registrationRepository.findByIdAndProject(nodeId, projectId) match
        case None      => Left("Node not found in project")
        case Some(reg) =>
          if reg.status != RegistrationStatus.Active.value && reg.status != RegistrationStatus.Stale.value then
            Left(s"Cannot unenroll node in status ${reg.status}")
          else
            registrationRepository.updateStatus(
              nodeId,
              RegistrationStatus.Draining.value
            )

            auditRepository.insert(
              actorId = unenrolledBy,
              tenantId = reg.tenantId,
              action = AuditAction.NodeUnenrolled.value,
              resourceType = ResourceType.Node.value,
              resourceId = nodeId,
              details =
                Some(s"""{"project_id":"$projectId","reason":"$reason"}""")
            )

            logger.info(s"Unenrolled node id=$nodeId from project=$projectId")
            Right(())
    }

/** Certificate issuance result, passed back from CertificateService. */
case class CertificateResult(
    certPem: Array[Byte],
    keyPem: Array[Byte],
    caCertPem: Array[Byte],
    serial: String,
    fingerprint: Array[Byte]
)

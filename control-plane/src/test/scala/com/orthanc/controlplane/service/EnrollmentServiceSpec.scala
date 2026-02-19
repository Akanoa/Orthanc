package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.*
import com.orthanc.controlplane.repository.{
  AuditRepository,
  EnrollmentTokenRepository,
  NodeCredentialRepository,
  NodeRegistrationRepository
}
import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.security.MessageDigest
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.{Base64, UUID}
import scala.concurrent.duration.*

class EnrollmentServiceSpec extends PostgresSpec:

  private val tokenRepository = EnrollmentTokenRepository()
  private val registrationRepository = NodeRegistrationRepository()
  private val credentialRepository = NodeCredentialRepository()
  private val auditRepository = AuditRepository()
  private val service = EnrollmentService(
    tokenRepository,
    registrationRepository,
    credentialRepository,
    auditRepository
  )

  /** Stub certificate issuer that returns dummy PEM data. */
  private val stubCertIssuer: (UUID, UUID) => CertificateResult =
    (nodeId, projectId) =>
      CertificateResult(
        certPem =
          s"-----BEGIN CERTIFICATE-----\nstub-cert-$nodeId\n-----END CERTIFICATE-----".getBytes,
        keyPem =
          s"-----BEGIN PRIVATE KEY-----\nstub-key-$nodeId\n-----END PRIVATE KEY-----".getBytes,
        caCertPem =
          "-----BEGIN CERTIFICATE-----\nstub-ca\n-----END CERTIFICATE-----".getBytes,
        serial = s"serial-$nodeId",
        fingerprint = Array.fill[Byte](32)(1)
      )

  // --- US3: Token Management ---

  "EnrollmentService.createToken" should {

    "create a token and return ID + raw secret" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val result = service.createToken(
        projectId = projectId,
        createdBy = accountId,
        requestedCpuCores = 2,
        requestedRamMb = 4096,
        requestedDiskIoMbps = 100,
        usageMode = "SINGLE_USE",
        maxUses = 1,
        expiresAt = Some(Instant.now().plusSeconds(3600))
      )

      result.isRight shouldBe true
      val (tokenId, rawSecret) = result.toOption.get
      tokenId should not be null
      rawSecret should not be empty
    }

    "store the hashed secret, never the raw secret" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((tokenId, rawSecret)) = service.createToken(
        projectId = projectId,
        createdBy = accountId,
        requestedCpuCores = 2,
        requestedRamMb = 4096,
        requestedDiskIoMbps = 100,
        usageMode = "SINGLE_USE",
        maxUses = 1,
        expiresAt = Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      // Verify the token in DB has a hash, not the raw secret
      val storedHash = DB.readOnly { implicit session =>
        sql"SELECT secret_hash FROM enrollment_tokens WHERE id = ${tokenId.toString}::uuid"
          .map(_.bytes("secret_hash"))
          .single
          .apply()
      }
      storedHash shouldBe defined

      // Hash of the raw secret should match the stored hash
      val secretBytes = Base64.getUrlDecoder.decode(rawSecret)
      val expectedHash =
        MessageDigest.getInstance("SHA-256").digest(secretBytes)
      storedHash.get shouldBe expectedHash
    }

    "reject expiration more than 7 days in the future" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val result = service.createToken(
        projectId = projectId,
        createdBy = accountId,
        requestedCpuCores = 2,
        requestedRamMb = 4096,
        requestedDiskIoMbps = 100,
        usageMode = "SINGLE_USE",
        maxUses = 1,
        expiresAt = Some(Instant.now().plusSeconds(8 * 86400))
      )

      result shouldBe Left("Expiration cannot be more than 7 days from now")
    }

    "reject invalid usage mode" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val result = service.createToken(
        projectId = projectId,
        createdBy = accountId,
        requestedCpuCores = 2,
        requestedRamMb = 4096,
        requestedDiskIoMbps = 100,
        usageMode = "INVALID",
        maxUses = 1,
        expiresAt = Some(Instant.now().plusSeconds(3600))
      )

      result.isLeft shouldBe true
      result.swap.toOption.get should include("Invalid usage_mode")
    }

    "reject max_uses < 1 for MULTI_USE" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val result = service.createToken(
        projectId = projectId,
        createdBy = accountId,
        requestedCpuCores = 2,
        requestedRamMb = 4096,
        requestedDiskIoMbps = 100,
        usageMode = "MULTI_USE",
        maxUses = 0,
        expiresAt = Some(Instant.now().plusSeconds(3600))
      )

      result shouldBe Left("max_uses must be at least 1 for MULTI_USE")
    }

    "force max_uses = 1 for SINGLE_USE regardless of input" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((tokenId, _)) = service.createToken(
        projectId = projectId,
        createdBy = accountId,
        requestedCpuCores = 2,
        requestedRamMb = 4096,
        requestedDiskIoMbps = 100,
        usageMode = "SINGLE_USE",
        maxUses = 999,
        expiresAt = Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val storedMaxUses = DB.readOnly { implicit session =>
        sql"SELECT max_uses FROM enrollment_tokens WHERE id = ${tokenId.toString}::uuid"
          .map(_.int("max_uses"))
          .single
          .apply()
      }
      storedMaxUses shouldBe Some(1)
    }

    "create an audit entry" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      service.createToken(
        projectId = projectId,
        createdBy = accountId,
        requestedCpuCores = 2,
        requestedRamMb = 4096,
        requestedDiskIoMbps = 100,
        usageMode = "SINGLE_USE",
        maxUses = 1,
        expiresAt = Some(Instant.now().plusSeconds(3600))
      )

      val auditCount = DB.readOnly { implicit session =>
        sql"""SELECT COUNT(*) AS cnt FROM audit_entries
              WHERE actor_id = ${accountId.toString}::uuid
                AND action = 'ENROLLMENT_TOKEN_CREATED'"""
          .map(_.long("cnt"))
          .single
          .apply()
          .getOrElse(0L)
      }
      auditCount shouldBe 1L
    }
  }

  "EnrollmentService.listTokens" should {

    "return all tokens for a project" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "SINGLE_USE",
        1,
        Some(Instant.now().plusSeconds(3600))
      )
      service.createToken(
        projectId,
        accountId,
        4,
        8192,
        200,
        "MULTI_USE",
        5,
        Some(Instant.now().plusSeconds(3600))
      )

      val result = service.listTokens(projectId, None)
      result.isRight shouldBe true
      result.toOption.get.size shouldBe 2
    }

    "filter tokens by status" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((tokenId, _)) = service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "SINGLE_USE",
        1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      service.createToken(
        projectId,
        accountId,
        4,
        8192,
        200,
        "MULTI_USE",
        5,
        Some(Instant.now().plusSeconds(3600))
      )

      // Revoke the first token
      service.revokeToken(tokenId, "test", accountId)

      val activeOnly = service.listTokens(projectId, Some("ACTIVE"))
      activeOnly.toOption.get.size shouldBe 1

      val revokedOnly = service.listTokens(projectId, Some("REVOKED"))
      revokedOnly.toOption.get.size shouldBe 1
    }
  }

  "EnrollmentService.revokeToken" should {

    "revoke an active token" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((tokenId, _)) = service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "SINGLE_USE",
        1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val result = service.revokeToken(tokenId, "test reason", accountId)
      result shouldBe Right(())

      // Verify status
      val status = DB.readOnly { implicit session =>
        sql"SELECT status FROM enrollment_tokens WHERE id = ${tokenId.toString}::uuid"
          .map(_.string("status"))
          .single
          .apply()
      }
      status shouldBe Some("REVOKED")
    }

    "reject revoking a non-active token" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((tokenId, _)) = service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "SINGLE_USE",
        1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      service.revokeToken(tokenId, "first revoke", accountId)

      val result = service.revokeToken(tokenId, "second revoke", accountId)
      result.isLeft shouldBe true
      result.swap.toOption.get should include("Cannot revoke token")
    }

    "return error for non-existent token" in {
      val result =
        service.revokeToken(UUID.randomUUID(), "nope", UUID.randomUUID())
      result shouldBe Left("Token not found")
    }

    "create an audit entry" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((tokenId, _)) = service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "SINGLE_USE",
        1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      service.revokeToken(tokenId, "revoke reason", accountId)

      val auditCount = DB.readOnly { implicit session =>
        sql"""SELECT COUNT(*) AS cnt FROM audit_entries
              WHERE action = 'ENROLLMENT_TOKEN_REVOKED'
                AND resource_id = ${tokenId.toString}::uuid"""
          .map(_.long("cnt"))
          .single
          .apply()
          .getOrElse(0L)
      }
      auditCount shouldBe 1L
    }
  }

  // --- US1: Node Enrollment ---

  "EnrollmentService.enrollNode" should {

    "successfully enroll a node with a valid token" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, rawSecret)) = service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "SINGLE_USE",
        1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val result = service.enrollNode(
        tokenSecret = rawSecret,
        cpuCores = 4,
        ramMb = 8192,
        diskIoMbps = 200,
        hostname = "test-node-01",
        os = "Linux",
        agentVersion = "0.1.0",
        certificateIssuer = stubCertIssuer
      )

      result.isRight shouldBe true
      val enrollment = result.toOption.get
      enrollment.projectId shouldBe projectId
      enrollment.clientCertificate should not be empty
      enrollment.clientPrivateKey should not be empty
      enrollment.reservedResources.cpuCores shouldBe 2
    }

    "reject enrollment with an invalid token" in {
      val result = service.enrollNode(
        tokenSecret = Base64.getUrlEncoder
          .withoutPadding()
          .encodeToString(Array.fill[Byte](32)(99)),
        cpuCores = 4,
        ramMb = 8192,
        diskIoMbps = 200,
        hostname = "test-node",
        os = "Linux",
        agentVersion = "0.1.0",
        certificateIssuer = stubCertIssuer
      )

      result shouldBe Left("Invalid enrollment token")
    }

    "reject enrollment when node capacity is below token requirements" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, rawSecret)) = service.createToken(
        projectId,
        accountId,
        4,
        8192,
        200,
        "SINGLE_USE",
        1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val result = service.enrollNode(
        tokenSecret = rawSecret,
        cpuCores = 2, // below required 4
        ramMb = 4096, // below required 8192
        diskIoMbps = 100, // below required 200
        hostname = "weak-node",
        os = "Linux",
        agentVersion = "0.1.0",
        certificateIssuer = stubCertIssuer
      )

      result.isLeft shouldBe true
      result.swap.toOption.get should include("capacity")
    }

    "exhaust a SINGLE_USE token after one enrollment" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((tokenId, rawSecret)) = service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "SINGLE_USE",
        1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      // First enrollment should succeed
      service
        .enrollNode(
          rawSecret,
          4,
          8192,
          200,
          "node-1",
          "Linux",
          "0.1.0",
          stubCertIssuer
        )
        .isRight shouldBe true

      // Second enrollment should fail
      val result = service.enrollNode(
        rawSecret,
        4,
        8192,
        200,
        "node-2",
        "Linux",
        "0.1.0",
        stubCertIssuer
      )
      result.isLeft shouldBe true
    }

    "allow MULTI_USE token for multiple enrollments up to max_uses" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, rawSecret)) = service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "MULTI_USE",
        2,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      // First and second should succeed
      service
        .enrollNode(
          rawSecret,
          4,
          8192,
          200,
          "node-1",
          "Linux",
          "0.1.0",
          stubCertIssuer
        )
        .isRight shouldBe true
      service
        .enrollNode(
          rawSecret,
          4,
          8192,
          200,
          "node-2",
          "Linux",
          "0.1.0",
          stubCertIssuer
        )
        .isRight shouldBe true

      // Third should fail
      val result = service.enrollNode(
        rawSecret,
        4,
        8192,
        200,
        "node-3",
        "Linux",
        "0.1.0",
        stubCertIssuer
      )
      result.isLeft shouldBe true
    }

    "reject enrollment with a revoked token" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((tokenId, rawSecret)) = service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "SINGLE_USE",
        1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      service.revokeToken(tokenId, "revoked", accountId)

      val result = service.enrollNode(
        rawSecret,
        4,
        8192,
        200,
        "node-1",
        "Linux",
        "0.1.0",
        stubCertIssuer
      )
      result.isLeft shouldBe true
      result.swap.toOption.get should include("revoked")
    }

    "reject enrollment with an expired token" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      // Create a token that expires immediately
      val Right((_, rawSecret)) = service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "SINGLE_USE",
        1,
        Some(Instant.now().minusSeconds(1)) // already expired
      ): @unchecked

      val result = service.enrollNode(
        rawSecret,
        4,
        8192,
        200,
        "node-1",
        "Linux",
        "0.1.0",
        stubCertIssuer
      )
      result.isLeft shouldBe true
      result.swap.toOption.get should include("expired")
    }

    "create a node credential in the database" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, rawSecret)) = service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "SINGLE_USE",
        1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val Right(enrollment) = service.enrollNode(
        rawSecret,
        4,
        8192,
        200,
        "cred-node",
        "Linux",
        "0.1.0",
        stubCertIssuer
      ): @unchecked

      val credCount = DB.readOnly { implicit session =>
        sql"""SELECT COUNT(*) AS cnt FROM node_credentials
              WHERE node_registration_id = ${enrollment.nodeId.toString}::uuid"""
          .map(_.long("cnt"))
          .single
          .apply()
          .getOrElse(0L)
      }
      credCount shouldBe 1L
    }

    "create an audit entry for enrollment" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, rawSecret)) = service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "SINGLE_USE",
        1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      service.enrollNode(
        rawSecret,
        4,
        8192,
        200,
        "audit-node",
        "Linux",
        "0.1.0",
        stubCertIssuer
      )

      val auditCount = DB.readOnly { implicit session =>
        sql"""SELECT COUNT(*) AS cnt FROM audit_entries
              WHERE action = 'NODE_ENROLLED'"""
          .map(_.long("cnt"))
          .single
          .apply()
          .getOrElse(0L)
      }
      auditCount shouldBe 1L
    }
  }

  // --- US4: Node Lifecycle ---

  "EnrollmentService.listEnrolledNodes" should {

    "return STALE nodes when filtering by STALE status" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, rawSecret)) = service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "MULTI_USE",
        5,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val Right(enrollment1) = service.enrollNode(
        rawSecret, 4, 8192, 200, "node-1", "Linux", "0.1.0", stubCertIssuer
      ): @unchecked
      service.enrollNode(
        rawSecret, 4, 8192, 200, "node-2", "Linux", "0.1.0", stubCertIssuer
      )

      // Set first node to STALE
      DB.autoCommit { implicit session =>
        registrationRepository.updateStatus(
          enrollment1.nodeId,
          RegistrationStatus.Stale.value
        )
      }

      val staleOnly = service.listEnrolledNodes(projectId, Some("STALE"))
      staleOnly.toOption.get.size shouldBe 1
      staleOnly.toOption.get.head.id shouldBe enrollment1.nodeId
    }

    "return nodes of all statuses including STALE without filter" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, rawSecret)) = service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "MULTI_USE",
        5,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val Right(enrollment1) = service.enrollNode(
        rawSecret, 4, 8192, 200, "node-1", "Linux", "0.1.0", stubCertIssuer
      ): @unchecked
      service.enrollNode(
        rawSecret, 4, 8192, 200, "node-2", "Linux", "0.1.0", stubCertIssuer
      )

      // Set first node to STALE
      DB.autoCommit { implicit session =>
        registrationRepository.updateStatus(
          enrollment1.nodeId,
          RegistrationStatus.Stale.value
        )
      }

      val allNodes = service.listEnrolledNodes(projectId, None)
      allNodes.toOption.get.size shouldBe 2
      allNodes.toOption.get.map(_.status) should contain allOf ("ACTIVE", "STALE")
    }

    "return all nodes for a project" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, rawSecret1)) = service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "MULTI_USE",
        5,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      service.enrollNode(
        rawSecret1,
        4,
        8192,
        200,
        "node-1",
        "Linux",
        "0.1.0",
        stubCertIssuer
      )
      service.enrollNode(
        rawSecret1,
        4,
        8192,
        200,
        "node-2",
        "Linux",
        "0.1.0",
        stubCertIssuer
      )

      val result = service.listEnrolledNodes(projectId, None)
      result.isRight shouldBe true
      result.toOption.get.size shouldBe 2
    }

    "exclude DECOMMISSIONED nodes by default (no filter)" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, rawSecret)) = service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "MULTI_USE",
        5,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val Right(enrollment1) = service.enrollNode(
        rawSecret, 4, 8192, 200, "node-1", "Linux", "0.1.0", stubCertIssuer
      ): @unchecked
      service.enrollNode(
        rawSecret, 4, 8192, 200, "node-2", "Linux", "0.1.0", stubCertIssuer
      )

      // Set first node to DECOMMISSIONED
      DB.autoCommit { implicit session =>
        registrationRepository.updateStatus(
          enrollment1.nodeId,
          RegistrationStatus.Decommissioned.value
        )
      }

      val result = service.listEnrolledNodes(projectId, None)
      result.isRight shouldBe true
      result.toOption.get.size shouldBe 1
      result.toOption.get.head.status shouldBe "ACTIVE"
    }

    "return DECOMMISSIONED nodes when explicitly filtered" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, rawSecret)) = service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "MULTI_USE",
        5,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val Right(enrollment1) = service.enrollNode(
        rawSecret, 4, 8192, 200, "node-1", "Linux", "0.1.0", stubCertIssuer
      ): @unchecked
      service.enrollNode(
        rawSecret, 4, 8192, 200, "node-2", "Linux", "0.1.0", stubCertIssuer
      )

      // Set first node to DECOMMISSIONED
      DB.autoCommit { implicit session =>
        registrationRepository.updateStatus(
          enrollment1.nodeId,
          RegistrationStatus.Decommissioned.value
        )
      }

      val result = service.listEnrolledNodes(projectId, Some("DECOMMISSIONED"))
      result.isRight shouldBe true
      result.toOption.get.size shouldBe 1
      result.toOption.get.head.id shouldBe enrollment1.nodeId
    }

    "filter nodes by status" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, rawSecret)) = service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "MULTI_USE",
        5,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val Right(enrollment1) = service.enrollNode(
        rawSecret,
        4,
        8192,
        200,
        "node-1",
        "Linux",
        "0.1.0",
        stubCertIssuer
      ): @unchecked
      service.enrollNode(
        rawSecret,
        4,
        8192,
        200,
        "node-2",
        "Linux",
        "0.1.0",
        stubCertIssuer
      )

      // Unenroll first node
      service.unenrollNode(
        enrollment1.nodeId,
        projectId,
        "test",
        accountId
      )

      val activeOnly =
        service.listEnrolledNodes(projectId, Some("ACTIVE"))
      activeOnly.toOption.get.size shouldBe 1

      val drainingOnly =
        service.listEnrolledNodes(projectId, Some("DRAINING"))
      drainingOnly.toOption.get.size shouldBe 1
    }
  }

  "EnrollmentService.unenrollNode" should {

    "transition an active node to DRAINING" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, rawSecret)) = service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "SINGLE_USE",
        1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val Right(enrollment) = service.enrollNode(
        rawSecret,
        4,
        8192,
        200,
        "drain-node",
        "Linux",
        "0.1.0",
        stubCertIssuer
      ): @unchecked

      val result = service.unenrollNode(
        enrollment.nodeId,
        projectId,
        "scaling down",
        accountId
      )
      result shouldBe Right(())

      val status = DB.readOnly { implicit session =>
        sql"SELECT status FROM node_registrations WHERE id = ${enrollment.nodeId.toString}::uuid"
          .map(_.string("status"))
          .single
          .apply()
      }
      status shouldBe Some("DRAINING")
    }

    "transition a STALE node to DRAINING" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, rawSecret)) = service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "SINGLE_USE",
        1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val Right(enrollment) = service.enrollNode(
        rawSecret,
        4,
        8192,
        200,
        "stale-node",
        "Linux",
        "0.1.0",
        stubCertIssuer
      ): @unchecked

      // Set node to STALE
      DB.autoCommit { implicit session =>
        registrationRepository.updateStatus(
          enrollment.nodeId,
          RegistrationStatus.Stale.value
        )
      }

      val result = service.unenrollNode(
        enrollment.nodeId,
        projectId,
        "removing stale node",
        accountId
      )
      result shouldBe Right(())

      val status = DB.readOnly { implicit session =>
        sql"SELECT status FROM node_registrations WHERE id = ${enrollment.nodeId.toString}::uuid"
          .map(_.string("status"))
          .single
          .apply()
      }
      status shouldBe Some("DRAINING")
    }

    "reject unenrolling a non-active node" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, rawSecret)) = service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "SINGLE_USE",
        1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val Right(enrollment) = service.enrollNode(
        rawSecret,
        4,
        8192,
        200,
        "already-drain",
        "Linux",
        "0.1.0",
        stubCertIssuer
      ): @unchecked

      service.unenrollNode(enrollment.nodeId, projectId, "first", accountId)

      val result = service.unenrollNode(
        enrollment.nodeId,
        projectId,
        "second",
        accountId
      )
      result.isLeft shouldBe true
      result.swap.toOption.get should include("Cannot unenroll")
    }

    "return error for non-existent node" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val result = service.unenrollNode(
        UUID.randomUUID(),
        projectId,
        "nope",
        accountId
      )
      result shouldBe Left("Node not found in project")
    }

    "create an audit entry" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, rawSecret)) = service.createToken(
        projectId,
        accountId,
        2,
        4096,
        100,
        "SINGLE_USE",
        1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val Right(enrollment) = service.enrollNode(
        rawSecret,
        4,
        8192,
        200,
        "audit-unenroll",
        "Linux",
        "0.1.0",
        stubCertIssuer
      ): @unchecked

      service.unenrollNode(
        enrollment.nodeId,
        projectId,
        "audit test",
        accountId
      )

      val auditCount = DB.readOnly { implicit session =>
        sql"""SELECT COUNT(*) AS cnt FROM audit_entries
              WHERE action = 'NODE_UNENROLLED'
                AND resource_id = ${enrollment.nodeId.toString}::uuid"""
          .map(_.long("cnt"))
          .single
          .apply()
          .getOrElse(0L)
      }
      auditCount shouldBe 1L
    }
  }

  // --- E2E: DECOMMISSIONED nodes hidden from UI ---

  "Node lifecycle (e2e)" should {

    "auto-decommissioned DRAINING nodes disappear from default listing" in {
      val (accountId, _, projectId) = setupProjectWithOwner()
      val stalenessService = StalenessService(registrationRepository, auditRepository)

      // Create a multi-use token and enroll two nodes
      val Right((_, rawSecret)) = service.createToken(
        projectId, accountId, 2, 4096, 100, "MULTI_USE", 5,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val Right(enrollment1) = service.enrollNode(
        rawSecret, 4, 8192, 200, "node-alive", "Linux", "0.1.0", stubCertIssuer
      ): @unchecked
      val Right(enrollment2) = service.enrollNode(
        rawSecret, 4, 8192, 200, "node-to-drain", "Linux", "0.1.0", stubCertIssuer
      ): @unchecked

      // Both visible initially
      val before = service.listEnrolledNodes(projectId, None)
      before.toOption.get.size shouldBe 2

      // Unenroll second node → DRAINING
      service.unenrollNode(enrollment2.nodeId, projectId, "scaling down", accountId)

      // DRAINING nodes are still visible (not yet decommissioned)
      val duringDrain = service.listEnrolledNodes(projectId, None)
      duringDrain.toOption.get.size shouldBe 2

      // Simulate the agent going silent: set last_heartbeat_at far in the past
      val oldHeartbeat = Instant.now().minus(10, ChronoUnit.MINUTES)
      DB.autoCommit { implicit session =>
        sql"UPDATE node_registrations SET last_heartbeat_at = $oldHeartbeat WHERE id = ${enrollment2.nodeId.toString}::uuid"
          .update.apply()
      }

      // Staleness sweep auto-decommissions the silent DRAINING node
      val decommissioned = stalenessService.sweepDrainingNodes(5.minutes)
      decommissioned shouldBe 1

      // DECOMMISSIONED node no longer appears in the default listing (UI)
      val afterSweep = service.listEnrolledNodes(projectId, None)
      afterSweep.toOption.get.size shouldBe 1
      afterSweep.toOption.get.head.id shouldBe enrollment1.nodeId
      afterSweep.toOption.get.head.status shouldBe "ACTIVE"

      // But can still be retrieved with an explicit DECOMMISSIONED filter
      val decommOnly = service.listEnrolledNodes(projectId, Some("DECOMMISSIONED"))
      decommOnly.toOption.get.size shouldBe 1
      decommOnly.toOption.get.head.id shouldBe enrollment2.nodeId
    }
  }

  // --- Helpers ---

  private def setupProjectWithOwner(): (UUID, UUID, UUID) =
    val accountId = UUID.randomUUID()
    val (tenantId, projectId) = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) =
        TestDataFactory.createTenantWithOwner(accountId, "Enrollment Org")
      val project =
        TestDataFactory.createProject(tenant.id, accountId, "Test Project")
      (tenant.id, project.id)
    }
    (accountId, tenantId, projectId)

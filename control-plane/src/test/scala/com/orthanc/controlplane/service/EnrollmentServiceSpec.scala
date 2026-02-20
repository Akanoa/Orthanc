package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.*
import com.orthanc.controlplane.repository.{
  AuditRepository,
  EnrollmentTokenRepository,
  NodeCredentialRepository,
  NodeRegistrationRepository,
  ProjectRepository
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
        requestedDiskStorageMb = 100,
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
        requestedDiskStorageMb = 100,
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
        requestedDiskStorageMb = 100,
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
        requestedDiskStorageMb = 100,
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
        requestedDiskStorageMb = 100,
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
        requestedDiskStorageMb = 100,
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
        requestedDiskStorageMb = 100,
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
        diskStorageMb = 200,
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
        diskStorageMb = 200,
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
        diskStorageMb = 100, // below required 200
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

  // --- Feature 040: Prevent Duplicate Node Enrollment ---

  "Duplicate enrollment prevention (Feature 040)" should {

    "reject enrollment when same hostname is already ACTIVE on the project" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, secret1)) = service.createToken(
        projectId, accountId, 2, 4096, 100, "SINGLE_USE", 1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      // First enrollment succeeds
      service.enrollNode(
        secret1, 4, 8192, 200, "dup-node", "Linux", "0.1.0", stubCertIssuer
      ).isRight shouldBe true

      // Second enrollment with a new token on same project + hostname → rejected
      val Right((_, secret2)) = service.createToken(
        projectId, accountId, 2, 4096, 100, "SINGLE_USE", 1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val result = service.enrollNode(
        secret2, 4, 8192, 200, "dup-node", "Linux", "0.1.0", stubCertIssuer
      )
      result.isLeft shouldBe true
      result.swap.toOption.get should include("already enrolled")
    }

    "reject enrollment when same hostname is STALE on the project" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, secret1)) = service.createToken(
        projectId, accountId, 2, 4096, 100, "SINGLE_USE", 1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val Right(enrollment) = service.enrollNode(
        secret1, 4, 8192, 200, "stale-dup", "Linux", "0.1.0", stubCertIssuer
      ): @unchecked

      // Mark as STALE
      DB.autoCommit { implicit session =>
        registrationRepository.updateStatus(
          enrollment.nodeId, RegistrationStatus.Stale.value
        )
      }

      val Right((_, secret2)) = service.createToken(
        projectId, accountId, 2, 4096, 100, "SINGLE_USE", 1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val result = service.enrollNode(
        secret2, 4, 8192, 200, "stale-dup", "Linux", "0.1.0", stubCertIssuer
      )
      result.isLeft shouldBe true
      result.swap.toOption.get should include("already enrolled")
    }

    "reject enrollment when same hostname is DRAINING on the project" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, secret1)) = service.createToken(
        projectId, accountId, 2, 4096, 100, "SINGLE_USE", 1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val Right(enrollment) = service.enrollNode(
        secret1, 4, 8192, 200, "drain-dup", "Linux", "0.1.0", stubCertIssuer
      ): @unchecked

      // Unenroll → DRAINING
      service.unenrollNode(enrollment.nodeId, projectId, "test", accountId)

      val Right((_, secret2)) = service.createToken(
        projectId, accountId, 2, 4096, 100, "SINGLE_USE", 1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val result = service.enrollNode(
        secret2, 4, 8192, 200, "drain-dup", "Linux", "0.1.0", stubCertIssuer
      )
      result.isLeft shouldBe true
      result.swap.toOption.get should include("already enrolled")
    }

    "allow same hostname on different projects" in {
      val (accountId, _, projectIdP) = setupProjectWithOwner()
      val (_, _, projectIdQ) = setupProjectWithOwner()

      val Right((_, secretP)) = service.createToken(
        projectIdP, accountId, 2, 4096, 100, "SINGLE_USE", 1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val Right((_, secretQ)) = service.createToken(
        projectIdQ, accountId, 2, 4096, 100, "SINGLE_USE", 1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      // Same hostname on project P
      val resultP = service.enrollNode(
        secretP, 4, 8192, 200, "cross-project-node", "Linux", "0.1.0", stubCertIssuer
      )
      resultP.isRight shouldBe true

      // Same hostname on project Q → should succeed (different project)
      val resultQ = service.enrollNode(
        secretQ, 4, 8192, 200, "cross-project-node", "Linux", "0.1.0", stubCertIssuer
      )
      resultQ.isRight shouldBe true
    }

    "allow re-enrollment after DECOMMISSIONED" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, secret1)) = service.createToken(
        projectId, accountId, 2, 4096, 100, "SINGLE_USE", 1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val Right(enrollment) = service.enrollNode(
        secret1, 4, 8192, 200, "recycle-node", "Linux", "0.1.0", stubCertIssuer
      ): @unchecked

      // Decommission the node
      DB.autoCommit { implicit session =>
        registrationRepository.updateStatus(
          enrollment.nodeId, RegistrationStatus.Decommissioned.value
        )
      }

      // Re-enroll same hostname on same project → should succeed
      val Right((_, secret2)) = service.createToken(
        projectId, accountId, 2, 4096, 100, "SINGLE_USE", 1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val result = service.enrollNode(
        secret2, 4, 8192, 200, "recycle-node", "Linux", "0.1.0", stubCertIssuer
      )
      result.isRight shouldBe true
      result.toOption.get.nodeId should not be enrollment.nodeId // new registration
    }
  }

  // --- US1 / Feature 039: Fractional CPU Support ---

  "Fractional CPU support (US1)" should {

    "create a token with fractional CPU (2.5 cores) and enroll a node" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val result = service.createToken(
        projectId = projectId,
        createdBy = accountId,
        requestedCpuCores = 2.5,
        requestedRamMb = 4096,
        requestedDiskStorageMb = 100,
        usageMode = "SINGLE_USE",
        maxUses = 1,
        expiresAt = Some(Instant.now().plusSeconds(3600))
      )

      result.isRight shouldBe true
      val (tokenId, rawSecret) = result.toOption.get

      // Verify the fractional value is stored in DB
      val storedCpu = DB.readOnly { implicit session =>
        sql"SELECT requested_cpu_cores FROM enrollment_tokens WHERE id = ${tokenId.toString}::uuid"
          .map(_.double("requested_cpu_cores"))
          .single
          .apply()
      }
      storedCpu shouldBe Some(2.5)

      // Enroll a node that meets the fractional requirement
      val enrollResult = service.enrollNode(
        tokenSecret = rawSecret,
        cpuCores = 4.0,
        ramMb = 8192,
        diskStorageMb = 200,
        hostname = "fractional-node",
        os = "Linux",
        agentVersion = "0.1.0",
        certificateIssuer = stubCertIssuer
      )

      enrollResult.isRight shouldBe true
      val enrollment = enrollResult.toOption.get
      enrollment.reservedResources.cpuCores shouldBe 2.5

      // Verify the registration stores fractional reserved_cpu_cores
      val storedReserved = DB.readOnly { implicit session =>
        sql"SELECT reserved_cpu_cores FROM node_registrations WHERE id = ${enrollment.nodeId.toString}::uuid"
          .map(_.double("reserved_cpu_cores"))
          .single
          .apply()
      }
      storedReserved shouldBe Some(2.5)
    }

    "create a token with sub-unit CPU (0.75 cores) and enforce capacity check" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, rawSecret)) = service.createToken(
        projectId = projectId,
        createdBy = accountId,
        requestedCpuCores = 0.75,
        requestedRamMb = 1024,
        requestedDiskStorageMb = 50,
        usageMode = "SINGLE_USE",
        maxUses = 1,
        expiresAt = Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      // Node with 0.5 CPU cores should be rejected (below 0.75 requirement)
      val result = service.enrollNode(
        tokenSecret = rawSecret,
        cpuCores = 0.5,
        ramMb = 2048,
        diskStorageMb = 100,
        hostname = "tiny-node",
        os = "Linux",
        agentVersion = "0.1.0",
        certificateIssuer = stubCertIssuer
      )

      result.isLeft shouldBe true
      result.swap.toOption.get should include("capacity")
    }

    "preserve integer CPU values after type change (backward compatibility)" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      // Use integer-like values (4.0 is equivalent to integer 4)
      val Right((tokenId, rawSecret)) = service.createToken(
        projectId = projectId,
        createdBy = accountId,
        requestedCpuCores = 4,
        requestedRamMb = 8192,
        requestedDiskStorageMb = 200,
        usageMode = "SINGLE_USE",
        maxUses = 1,
        expiresAt = Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      // Verify stored value
      val storedCpu = DB.readOnly { implicit session =>
        sql"SELECT requested_cpu_cores FROM enrollment_tokens WHERE id = ${tokenId.toString}::uuid"
          .map(_.double("requested_cpu_cores"))
          .single
          .apply()
      }
      storedCpu shouldBe Some(4.0)

      // Enroll and verify reserved resources carry the integer-as-double value
      val Right(enrollment) = service.enrollNode(
        tokenSecret = rawSecret,
        cpuCores = 8,
        ramMb = 16384,
        diskStorageMb = 500,
        hostname = "int-compat-node",
        os = "Linux",
        agentVersion = "0.1.0",
        certificateIssuer = stubCertIssuer
      ): @unchecked

      enrollment.reservedResources.cpuCores shouldBe 4.0
    }

    "round-trip fractional CPU through proto ResourceEnvelopeRequest" in {
      // Verify that proto-generated ResourceEnvelopeRequest carries Double correctly
      val envelope = com.orthanc.enrollment.v1.ResourceEnvelopeRequest(
        cpuCores = 2.5,
        ramMb = 4096L,
        diskStorageMb = 100
      )

      // Serialize to bytes and deserialize
      val bytes = envelope.toByteArray
      val deserialized =
        com.orthanc.enrollment.v1.ResourceEnvelopeRequest.parseFrom(bytes)

      deserialized.cpuCores shouldBe 2.5
      deserialized.ramMb shouldBe 4096L
      deserialized.diskStorageMb shouldBe 100
    }

    "round-trip fractional CPU through proto NodeCapacityDeclaration" in {
      val capacity = com.orthanc.enrollment.v1.NodeCapacityDeclaration(
        totalCpuCores = 0.75,
        totalRamMb = 2048L,
        totalDiskStorageMb = 50
      )

      val bytes = capacity.toByteArray
      val deserialized =
        com.orthanc.enrollment.v1.NodeCapacityDeclaration.parseFrom(bytes)

      deserialized.totalCpuCores shouldBe 0.75
      deserialized.totalRamMb shouldBe 2048L
      deserialized.totalDiskStorageMb shouldBe 50
    }
  }

  // --- US2 / Feature 039: Resource Exhaustion Detection ---

  "Resource aggregation (US2)" should {

    "return aggregated reservations for a single registration on a hostname" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, rawSecret)) = service.createToken(
        projectId, accountId, 2.5, 4096, 100, "SINGLE_USE", 1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val Right(enrollment) = service.enrollNode(
        rawSecret, 4.0, 8192, 200, "worker-01", "Linux", "0.1.0", stubCertIssuer
      ): @unchecked

      // existingReservations should include the just-enrolled node
      enrollment.existingReservations.cpuCores shouldBe 2.5
      enrollment.existingReservations.ramMb shouldBe 4096L
      enrollment.existingReservations.diskStorageMb shouldBe 100
    }

    "aggregate reservations across multiple registrations on same hostname" in {
      val (accountId, _, projectIdA) = setupProjectWithOwner()
      val (_, _, projectIdB) = setupProjectWithOwner()

      val Right((_, secretA)) = service.createToken(
        projectIdA, accountId, 2.0, 2048, 50, "SINGLE_USE", 1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked
      val Right((_, secretB)) = service.createToken(
        projectIdB, accountId, 2.0, 2048, 50, "SINGLE_USE", 1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      // Enroll same hostname on two different projects
      service.enrollNode(
        secretA, 8.0, 16384, 500, "worker-01", "Linux", "0.1.0", stubCertIssuer
      )

      val Right(enrollment2) = service.enrollNode(
        secretB, 8.0, 16384, 500, "worker-01", "Linux", "0.1.0", stubCertIssuer
      ): @unchecked

      // Second enrollment should see aggregated totals of both registrations
      enrollment2.existingReservations.cpuCores shouldBe 4.0  // 2.0 + 2.0
      enrollment2.existingReservations.ramMb shouldBe 4096L    // 2048 + 2048
      enrollment2.existingReservations.diskStorageMb shouldBe 100 // 50 + 50
    }

    "exclude DECOMMISSIONED nodes from aggregation" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, rawSecret)) = service.createToken(
        projectId, accountId, 3.0, 4096, 100, "MULTI_USE", 5,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      val Right(enrollment1) = service.enrollNode(
        rawSecret, 8.0, 16384, 500, "worker-01", "Linux", "0.1.0", stubCertIssuer
      ): @unchecked

      // Decommission the first node
      DB.autoCommit { implicit session =>
        registrationRepository.updateStatus(
          enrollment1.nodeId,
          RegistrationStatus.Decommissioned.value
        )
      }

      // Second enrollment on same hostname — DECOMMISSIONED node not counted
      val Right(enrollment2) = service.enrollNode(
        rawSecret, 8.0, 16384, 500, "worker-01", "Linux", "0.1.0", stubCertIssuer
      ): @unchecked

      // Only the second enrollment's reservation should be aggregated
      enrollment2.existingReservations.cpuCores shouldBe 3.0
      enrollment2.existingReservations.ramMb shouldBe 4096L
      enrollment2.existingReservations.diskStorageMb shouldBe 100
    }

    "return zeros for a hostname with no prior registrations" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, rawSecret)) = service.createToken(
        projectId, accountId, 1.5, 2048, 50, "SINGLE_USE", 1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      // First enrollment on a fresh hostname — only this enrollment's reservation
      val Right(enrollment) = service.enrollNode(
        rawSecret, 4.0, 8192, 200, "brand-new-host", "Linux", "0.1.0", stubCertIssuer
      ): @unchecked

      // Should show only this enrollment's resources (no prior reservations)
      enrollment.existingReservations.cpuCores shouldBe 1.5
      enrollment.existingReservations.ramMb shouldBe 2048L
      enrollment.existingReservations.diskStorageMb shouldBe 50
    }
  }

  // --- US3 / Feature 039: Aggregated Visibility in Node Listings ---

  "Aggregated visibility in node listings (US3)" should {

    "include nodeTotalReserved in listed nodes" in {
      val (accountId, _, projectId) = setupProjectWithOwner()

      val Right((_, rawSecret)) = service.createToken(
        projectId, accountId, 2.5, 4096, 100, "MULTI_USE", 5,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      // Enroll two nodes with different hostnames on same project
      service.enrollNode(
        rawSecret, 8.0, 16384, 500, "shared-host-1", "Linux", "0.1.0", stubCertIssuer
      )
      service.enrollNode(
        rawSecret, 8.0, 16384, 500, "shared-host-2", "Linux", "0.1.0", stubCertIssuer
      )

      val Right(nodes) = service.listEnrolledNodes(projectId, None): @unchecked
      nodes.size shouldBe 2

      // Each hostname has only one registration, so totals equal individual reservations
      nodes.foreach { en =>
        en.totalReserved.cpuCores shouldBe 2.5
        en.totalReserved.ramMb shouldBe 4096L
        en.totalReserved.diskStorageMb shouldBe 100
      }
    }

    "show different totals for different hostnames" in {
      val (accountId, _, projectId) = setupProjectWithOwner()
      val (_, _, projectId2) = setupProjectWithOwner()

      val Right((_, rawSecret)) = service.createToken(
        projectId, accountId, 3.0, 4096, 100, "MULTI_USE", 5,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked
      val Right((_, rawSecret2)) = service.createToken(
        projectId2, accountId, 3.0, 4096, 100, "SINGLE_USE", 1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      // Enroll host-a on two different projects (aggregation is per-hostname across all projects)
      service.enrollNode(
        rawSecret, 8.0, 16384, 500, "host-a", "Linux", "0.1.0", stubCertIssuer
      )
      service.enrollNode(
        rawSecret2, 8.0, 16384, 500, "host-a", "Linux", "0.1.0", stubCertIssuer
      )
      // Enroll host-b on the first project only
      service.enrollNode(
        rawSecret, 8.0, 16384, 500, "host-b", "Linux", "0.1.0", stubCertIssuer
      )

      // List nodes from projectId only (has one host-a and one host-b)
      val Right(nodes) = service.listEnrolledNodes(projectId, None): @unchecked
      nodes.size shouldBe 2

      val hostANodes = nodes.filter(_.registration.nodeHostname == "host-a")
      val hostBNodes = nodes.filter(_.registration.nodeHostname == "host-b")

      // host-a aggregation includes both projects (6.0 = 3.0 + 3.0)
      hostANodes.foreach { en =>
        en.totalReserved.cpuCores shouldBe 6.0
      }
      hostBNodes.foreach { en =>
        en.totalReserved.cpuCores shouldBe 3.0  // only one on host-b
      }
    }

    "exclude DECOMMISSIONED nodes from aggregation totals" in {
      val (accountId, _, projectId) = setupProjectWithOwner()
      val (_, _, projectId2) = setupProjectWithOwner()

      val Right((_, rawSecret)) = service.createToken(
        projectId, accountId, 2.0, 2048, 50, "SINGLE_USE", 1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked
      val Right((_, rawSecret2)) = service.createToken(
        projectId2, accountId, 2.0, 2048, 50, "SINGLE_USE", 1,
        Some(Instant.now().plusSeconds(3600))
      ): @unchecked

      // Enroll host-c on two different projects
      val Right(enrollment1) = service.enrollNode(
        rawSecret, 8.0, 16384, 500, "host-c", "Linux", "0.1.0", stubCertIssuer
      ): @unchecked
      service.enrollNode(
        rawSecret2, 8.0, 16384, 500, "host-c", "Linux", "0.1.0", stubCertIssuer
      )

      // Decommission the first node (on projectId)
      DB.autoCommit { implicit session =>
        registrationRepository.updateStatus(
          enrollment1.nodeId,
          RegistrationStatus.Decommissioned.value
        )
      }

      // List active nodes on projectId2 (has one active host-c)
      val Right(nodes) = service.listEnrolledNodes(projectId2, None): @unchecked
      nodes.size shouldBe 1

      // Aggregation should only count the active node (decommissioned one excluded)
      nodes.head.totalReserved.cpuCores shouldBe 2.0
      nodes.head.totalReserved.ramMb shouldBe 2048L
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
      staleOnly.toOption.get.head.registration.id shouldBe enrollment1.nodeId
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
      allNodes.toOption.get.map(_.registration.status) should contain allOf ("ACTIVE", "STALE")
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
      result.toOption.get.head.registration.status shouldBe "ACTIVE"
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
      result.toOption.get.head.registration.id shouldBe enrollment1.nodeId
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
      val stalenessService = StalenessService(registrationRepository, auditRepository, ProjectRepository())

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
      afterSweep.toOption.get.head.registration.id shouldBe enrollment1.nodeId
      afterSweep.toOption.get.head.registration.status shouldBe "ACTIVE"

      // But can still be retrieved with an explicit DECOMMISSIONED filter
      val decommOnly = service.listEnrolledNodes(projectId, Some("DECOMMISSIONED"))
      decommOnly.toOption.get.size shouldBe 1
      decommOnly.toOption.get.head.registration.id shouldBe enrollment2.nodeId
    }
  }

  // --- Helpers ---

  private def setupProjectWithOwner(): (UUID, UUID, UUID) =
    val accountId = UUID.randomUUID()
    val suffix = UUID.randomUUID().toString.take(8)
    val (tenantId, projectId) = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) =
        TestDataFactory.createTenantWithOwner(accountId, s"Enrollment Org $suffix")
      val project =
        TestDataFactory.createProject(tenant.id, accountId, "Test Project")
      (tenant.id, project.id)
    }
    (accountId, tenantId, projectId)

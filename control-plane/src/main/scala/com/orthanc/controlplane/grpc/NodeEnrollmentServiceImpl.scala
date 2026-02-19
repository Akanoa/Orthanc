package com.orthanc.controlplane.grpc

import com.google.protobuf.timestamp.Timestamp
import com.orthanc.controlplane.service.{CertificateResult, EnrollmentService}
import com.orthanc.enrollment.v1.*
import com.typesafe.scalalogging.LazyLogging
import io.grpc.Status
import org.apache.pekko.grpc.scaladsl.Metadata

import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** gRPC implementation of NodeEnrollmentService (pekko-grpc Power API).
  *
  * Management RPCs (create/list/revoke tokens, unenroll, list nodes) require a
  * session-authenticated accountId extracted from request metadata via
  * GrpcSessionInterceptor. EnrollNode uses token-in-body authentication.
  * RotateCredential and RevokeCredential return UNIMPLEMENTED for now.
  */
class NodeEnrollmentServiceImpl(
    enrollmentService: EnrollmentService,
    certificateIssuer: (UUID, UUID) => CertificateResult,
    sessionInterceptor: GrpcSessionInterceptor
)(using ec: ExecutionContext)
    extends NodeEnrollmentServicePowerApi
    with LazyLogging:

  override def createEnrollmentToken(
      request: CreateEnrollmentTokenRequest,
      metadata: Metadata
  ): Future[CreateEnrollmentTokenResponse] = Future {
    val accountId = sessionInterceptor.validateSession(metadata)
    val resources =
      request.requestedResources.getOrElse(ResourceEnvelopeRequest())
    val usageMode = request.usageMode match
      case TokenUsageMode.TOKEN_USAGE_MODE_SINGLE_USE => "SINGLE_USE"
      case TokenUsageMode.TOKEN_USAGE_MODE_MULTI_USE  => "MULTI_USE"
      case _                                          => "SINGLE_USE"
    val expiresAt =
      request.expiresAt.map(ts => Instant.ofEpochSecond(ts.seconds, ts.nanos))

    enrollmentService.createToken(
      projectId = UUID.fromString(request.projectId),
      createdBy = accountId,
      requestedCpuCores = resources.cpuCores,
      requestedRamMb = resources.ramMb.toLong,
      requestedDiskStorageMb = resources.diskStorageMb,
      usageMode = usageMode,
      maxUses = request.maxUses,
      expiresAt = expiresAt
    ) match
      case Right((tokenId, rawSecret)) =>
        CreateEnrollmentTokenResponse(
          tokenId = tokenId.toString,
          tokenSecret = rawSecret,
          controlPlaneUrl = "", // populated by caller from config
          expiresAt = expiresAt.map(toTimestamp)
        )
      case Left(error) =>
        throw Status.INVALID_ARGUMENT
          .withDescription(error)
          .asRuntimeException()
  }

  override def listEnrollmentTokens(
      request: ListEnrollmentTokensRequest,
      metadata: Metadata
  ): Future[ListEnrollmentTokensResponse] = Future {
    val _ = sessionInterceptor.validateSession(metadata) // enforce auth
    val statusFilter = request.statusFilter match
      case TokenStatus.TOKEN_STATUS_UNSPECIFIED => None
      case s => Some(s.name.stripPrefix("TOKEN_STATUS_"))

    enrollmentService.listTokens(
      projectId = UUID.fromString(request.projectId),
      statusFilter = statusFilter
    ) match
      case Right(tokens) =>
        ListEnrollmentTokensResponse(
          tokens = tokens.map(toTokenInfo)
        )
      case Left(error) =>
        throw Status.INTERNAL.withDescription(error).asRuntimeException()
  }

  override def revokeEnrollmentToken(
      request: RevokeEnrollmentTokenRequest,
      metadata: Metadata
  ): Future[RevokeEnrollmentTokenResponse] = Future {
    val accountId = sessionInterceptor.validateSession(metadata)

    enrollmentService.revokeToken(
      tokenId = UUID.fromString(request.tokenId),
      reason = request.reason,
      revokedBy = accountId
    ) match
      case Right(()) =>
        RevokeEnrollmentTokenResponse(success = true)
      case Left(error) =>
        throw Status.FAILED_PRECONDITION
          .withDescription(error)
          .asRuntimeException()
  }

  override def enrollNode(
      request: EnrollNodeRequest,
      metadata: Metadata
  ): Future[EnrollNodeResponse] = Future {
    // No session auth — token-in-body authentication
    val capacity = request.nodeCapacity.getOrElse(NodeCapacityDeclaration())

    enrollmentService.enrollNode(
      tokenSecret = request.tokenSecret,
      cpuCores = capacity.totalCpuCores,
      ramMb = capacity.totalRamMb.toLong,
      diskStorageMb = capacity.totalDiskStorageMb,
      hostname = request.nodeHostname,
      os = request.nodeOs,
      agentVersion = request.nodeAgentVersion,
      certificateIssuer = certificateIssuer
    ) match
      case Right(result) =>
        EnrollNodeResponse(
          accepted = true,
          nodeId = result.nodeId.toString,
          projectId = result.projectId.toString,
          clientCertificate =
            com.google.protobuf.ByteString.copyFrom(result.clientCertificate),
          clientPrivateKey =
            com.google.protobuf.ByteString.copyFrom(result.clientPrivateKey),
          caCertificate =
            com.google.protobuf.ByteString.copyFrom(result.caCertificate),
          reservedResources = Some(
            ResourceEnvelopeRequest(
              cpuCores = result.reservedResources.cpuCores,
              ramMb = result.reservedResources.ramMb,
              diskStorageMb = result.reservedResources.diskStorageMb
            )
          ),
          existingReservations = Some(
            ResourceEnvelopeRequest(
              cpuCores = result.existingReservations.cpuCores,
              ramMb = result.existingReservations.ramMb,
              diskStorageMb = result.existingReservations.diskStorageMb
            )
          )
        )
      case Left(error) =>
        EnrollNodeResponse(
          accepted = false,
          rejectionReason = error
        )
  }

  override def unenrollNode(
      request: UnenrollNodeRequest,
      metadata: Metadata
  ): Future[UnenrollNodeResponse] = Future {
    val accountId = sessionInterceptor.validateSession(metadata)

    enrollmentService.unenrollNode(
      nodeId = UUID.fromString(request.nodeId),
      projectId = UUID.fromString(request.projectId),
      reason = request.reason,
      unenrolledBy = accountId
    ) match
      case Right(()) =>
        UnenrollNodeResponse(success = true, message = "Drain initiated")
      case Left(error) =>
        throw Status.FAILED_PRECONDITION
          .withDescription(error)
          .asRuntimeException()
  }

  override def listEnrolledNodes(
      request: ListEnrolledNodesRequest,
      metadata: Metadata
  ): Future[ListEnrolledNodesResponse] = Future {
    val _ = sessionInterceptor.validateSession(metadata) // enforce auth
    val statusFilter = request.statusFilter match
      case RegistrationStatus.REGISTRATION_STATUS_UNSPECIFIED => None
      case s => Some(s.name.stripPrefix("REGISTRATION_STATUS_"))

    enrollmentService.listEnrolledNodes(
      projectId = UUID.fromString(request.projectId),
      statusFilter = statusFilter
    ) match
      case Right(enrichedNodes) =>
        ListEnrolledNodesResponse(
          nodes = enrichedNodes.map(toNodeInfo)
        )
      case Left(error) =>
        throw Status.INTERNAL.withDescription(error).asRuntimeException()
  }

  override def rotateCredential(
      request: RotateCredentialRequest,
      metadata: Metadata
  ): Future[RotateCredentialResponse] =
    Future.failed(
      Status.UNIMPLEMENTED
        .withDescription("RotateCredential not yet implemented")
        .asRuntimeException()
    )

  override def revokeCredential(
      request: RevokeCredentialRequest,
      metadata: Metadata
  ): Future[RevokeCredentialResponse] =
    Future.failed(
      Status.UNIMPLEMENTED
        .withDescription("RevokeCredential not yet implemented")
        .asRuntimeException()
    )

  // --- Helpers ---

  private def toTimestamp(instant: Instant): Timestamp =
    Timestamp(seconds = instant.getEpochSecond, nanos = instant.getNano)

  private def toTokenInfo(
      token: com.orthanc.controlplane.model.EnrollmentToken
  ): EnrollmentTokenInfo =
    EnrollmentTokenInfo(
      tokenId = token.id.toString,
      projectId = token.projectId.map(_.toString).getOrElse(""),
      usageMode = token.usageMode match
        case "SINGLE_USE" => TokenUsageMode.TOKEN_USAGE_MODE_SINGLE_USE
        case "MULTI_USE"  => TokenUsageMode.TOKEN_USAGE_MODE_MULTI_USE
        case _            => TokenUsageMode.TOKEN_USAGE_MODE_UNSPECIFIED,
      maxUses = token.maxUses,
      usageCount = token.usageCount,
      status = token.status match
        case "ACTIVE"    => TokenStatus.TOKEN_STATUS_ACTIVE
        case "EXPIRED"   => TokenStatus.TOKEN_STATUS_EXPIRED
        case "REVOKED"   => TokenStatus.TOKEN_STATUS_REVOKED
        case "EXHAUSTED" => TokenStatus.TOKEN_STATUS_EXHAUSTED
        case _           => TokenStatus.TOKEN_STATUS_UNSPECIFIED,
      requestedResources = Some(
        ResourceEnvelopeRequest(
          cpuCores = token.requestedCpuCores,
          ramMb = token.requestedRamMb,
          diskStorageMb = token.requestedDiskStorageMb
        )
      ),
      createdAt = Some(toTimestamp(token.createdAt)),
      expiresAt = Some(toTimestamp(token.expiresAt)),
      createdBy = token.createdBy.toString
    )

  private def toNodeInfo(
      enriched: enrollmentService.EnrichedNodeRegistration
  ): EnrolledNodeInfo =
    val reg = enriched.registration
    val total = enriched.totalReserved
    EnrolledNodeInfo(
      nodeId = reg.id.toString,
      projectId = reg.projectId.toString,
      status = reg.status match
        case "ACTIVE"         => RegistrationStatus.REGISTRATION_STATUS_ACTIVE
        case "DRAINING"       => RegistrationStatus.REGISTRATION_STATUS_DRAINING
        case "DECOMMISSIONED" =>
          RegistrationStatus.REGISTRATION_STATUS_DECOMMISSIONED
        case "STALE" => RegistrationStatus.REGISTRATION_STATUS_STALE
        case _       => RegistrationStatus.REGISTRATION_STATUS_UNSPECIFIED,
      reservedResources = Some(
        ResourceEnvelopeRequest(
          cpuCores = reg.reservedCpuCores,
          ramMb = reg.reservedRamMb,
          diskStorageMb = reg.reservedDiskStorageMb
        )
      ),
      nodeHostname = reg.nodeHostname,
      nodeAgentVersion = reg.nodeAgentVersion.getOrElse(""),
      enrolledAt = Some(toTimestamp(reg.enrolledAt)),
      lastHeartbeatAt = reg.lastHeartbeatAt.map(toTimestamp),
      enrollmentTokenId = reg.enrollmentTokenId.toString,
      decommissionedAt = reg.decommissionedAt.map(toTimestamp),
      nodeTotalReserved = Some(
        ResourceEnvelopeRequest(
          cpuCores = total.cpuCores,
          ramMb = total.ramMb,
          diskStorageMb = total.diskStorageMb
        )
      )
    )

package com.orthanc.controlplane.grpc

import com.orthanc.controlplane.auth.SessionManager
import com.typesafe.scalalogging.LazyLogging
import org.apache.pekko.grpc.scaladsl.Metadata
import io.grpc.{Status, StatusRuntimeException}

import java.util.UUID

/** Helper for validating session tokens from pekko-grpc request metadata.
  *
  * Used by Power API service implementations to extract and validate the
  * `session-token` header. Replaces the former grpc-java `ServerInterceptor`.
  *
  * Management RPCs (CreateEnrollmentToken, ListEnrollmentTokens,
  * RevokeEnrollmentToken, UnenrollNode, ListEnrolledNodes) require a
  * session-authenticated accountId. EnrollNode uses token-in-body auth.
  * Heartbeat uses mTLS (no session check).
  */
class GrpcSessionInterceptor(sessionManager: SessionManager)
    extends LazyLogging:

  /** Extract and validate the session-token from gRPC metadata.
    *
    * @return
    *   the authenticated account UUID
    * @throws StatusRuntimeException
    *   with UNAUTHENTICATED if token is missing or invalid
    */
  def validateSession(metadata: Metadata): UUID =
    metadata.getText("session-token") match
      case None =>
        logger.debug("gRPC call rejected: missing session-token header")
        throw Status.UNAUTHENTICATED
          .withDescription("Missing session-token")
          .asRuntimeException()
      case Some(token) =>
        sessionManager.validate(token) match
          case None =>
            logger.debug(
              "gRPC call rejected: invalid or expired session token"
            )
            throw Status.UNAUTHENTICATED
              .withDescription("Invalid or expired session token")
              .asRuntimeException()
          case Some(sessionData) =>
            sessionData.accountId

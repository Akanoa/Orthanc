package com.orthanc.controlplane.grpc

import com.orthanc.controlplane.auth.SessionManager
import com.typesafe.scalalogging.LazyLogging
import io.grpc.*

import java.util.UUID

/** gRPC server interceptor that validates session tokens from metadata.
  *
  * Extracts the `session-token` key from gRPC request metadata, validates it
  * via SessionManager, and injects the authenticated accountId into the call
  * context. Returns UNAUTHENTICATED if the token is missing or invalid.
  *
  * Applied to management RPCs (CreateEnrollmentToken, ListEnrollmentTokens,
  * RevokeEnrollmentToken, UnenrollNode, ListEnrolledNodes). NOT applied to
  * EnrollNode (token-in-body) or Heartbeat (mTLS).
  */
class GrpcSessionInterceptor(sessionManager: SessionManager)
    extends ServerInterceptor
    with LazyLogging:

  import GrpcSessionInterceptor.*

  override def interceptCall[ReqT, RespT](
      call: ServerCall[ReqT, RespT],
      headers: Metadata,
      next: ServerCallHandler[ReqT, RespT]
  ): ServerCall.Listener[ReqT] =
    // EnrollNode uses token-in-body auth, not session auth
    val methodName = call.getMethodDescriptor.getFullMethodName
    if methodName.endsWith("/EnrollNode") then
      return Contexts.interceptCall(Context.current(), call, headers, next)

    val token = headers.get(SESSION_TOKEN_KEY)
    if token == null then
      logger.debug("gRPC call rejected: missing session-token header")
      call.close(
        Status.UNAUTHENTICATED.withDescription("Missing session-token"),
        Metadata()
      )
      new ServerCall.Listener[ReqT] {}
    else
      sessionManager.validate(token) match
        case None =>
          logger.debug("gRPC call rejected: invalid or expired session token")
          call.close(
            Status.UNAUTHENTICATED.withDescription(
              "Invalid or expired session token"
            ),
            Metadata()
          )
          new ServerCall.Listener[ReqT] {}
        case Some(sessionData) =>
          val ctx =
            Context.current().withValue(ACCOUNT_ID_KEY, sessionData.accountId)
          Contexts.interceptCall(ctx, call, headers, next)

object GrpcSessionInterceptor:
  val SESSION_TOKEN_KEY: Metadata.Key[String] =
    Metadata.Key.of("session-token", Metadata.ASCII_STRING_MARSHALLER)

  val ACCOUNT_ID_KEY: Context.Key[UUID] =
    Context.key("account-id")

  /** Extract the authenticated account ID from the current gRPC context. */
  def accountId: UUID =
    val id = ACCOUNT_ID_KEY.get()
    if id == null then
      throw Status.UNAUTHENTICATED
        .withDescription("No authenticated account in context")
        .asRuntimeException()
    id

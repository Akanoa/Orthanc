package com.orthanc.controlplane.grpc

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.grpc.scaladsl.ServiceHandler
import org.apache.pekko.http.scaladsl.model.{HttpRequest, HttpResponse}
import com.orthanc.enrollment.v1.{
  NodeEnrollmentService,
  NodeEnrollmentServicePowerApiHandler
}
import com.orthanc.uruk.v1.{
  ChatExecutionService,
  ChatExecutionServicePowerApiHandler
}
import orthanc.uruk.v1.{
  ObservabilityService,
  ObservabilityServicePowerApiHandler
}
import org.apache.pekko.grpc.scaladsl.ServerReflection

import scala.concurrent.Future

object GrpcRoutes:

  /** Native gRPC handler for port 4040 (mTLS, HTTP/2). Serves both enrollment
    * and heartbeat over native gRPC.
    */
  def nativeHandler(
      enrollmentImpl: NodeEnrollmentServiceImpl,
      heartbeatImpl: HeartbeatServiceImpl,
      chatImpl: ChatExecutionServiceImpl
  )(using system: ActorSystem[?]): HttpRequest => Future[HttpResponse] =
    ServiceHandler.concatOrNotFound(
      NodeEnrollmentServicePowerApiHandler.partial(enrollmentImpl),
      ObservabilityServicePowerApiHandler.partial(heartbeatImpl),
      ChatExecutionServicePowerApiHandler.partial(chatImpl),
      ServerReflection.partial(
        List(NodeEnrollmentService, ObservabilityService, ChatExecutionService)
      )
    )

  /** gRPC handler for port 8080 (behind HTTP/1.1 reverse proxy). Serves
    * enrollment only — heartbeat uses the mTLS port. Returns NotFound for
    * non-gRPC requests so it can be composed with REST.
    */
  def enrollmentHandler(
      enrollmentImpl: NodeEnrollmentServiceImpl
  )(using system: ActorSystem[?]): HttpRequest => Future[HttpResponse] =
    ServiceHandler.concatOrNotFound(
      NodeEnrollmentServicePowerApiHandler.partial(enrollmentImpl),
      ServerReflection.partial(
        List(NodeEnrollmentService)
      )
    )

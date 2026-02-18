package com.orthanc.controlplane.grpc

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.grpc.scaladsl.{ServiceHandler, WebHandler}
import org.apache.pekko.http.scaladsl.model.{HttpRequest, HttpResponse}
import com.orthanc.enrollment.v1.{
  NodeEnrollmentService,
  NodeEnrollmentServicePowerApiHandler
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
      heartbeatImpl: HeartbeatServiceImpl
  )(using system: ActorSystem[?]): HttpRequest => Future[HttpResponse] =
    ServiceHandler.concatOrNotFound(
      NodeEnrollmentServicePowerApiHandler.partial(enrollmentImpl),
      ObservabilityServicePowerApiHandler.partial(heartbeatImpl),
      ServerReflection.partial(
        List(NodeEnrollmentService, ObservabilityService)
      )
    )

  /** gRPC-Web handler for port 8080 (behind HTTP/1.1 reverse proxy). Serves
    * enrollment only — heartbeat uses the mTLS port.
    */
  def webHandler(
      enrollmentImpl: NodeEnrollmentServiceImpl
  )(using system: ActorSystem[?]): HttpRequest => Future[HttpResponse] =
    WebHandler.grpcWebHandler(
      NodeEnrollmentServicePowerApiHandler.partial(enrollmentImpl),
      ServerReflection.partial(
        List(NodeEnrollmentService)
      )
    )

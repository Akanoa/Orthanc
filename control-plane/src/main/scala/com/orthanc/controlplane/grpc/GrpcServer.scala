package com.orthanc.controlplane.grpc

import com.orthanc.controlplane.config.GrpcConfig
import com.typesafe.scalalogging.LazyLogging
import io.grpc.{Server, ServerBuilder, ServerInterceptors}

import scala.concurrent.{ExecutionContext, Future, Promise}

/** Standalone gRPC server for node-facing services (enrollment, heartbeat).
  *
  * Uses grpc-netty-shaded for HTTP/2 transport, independent of Pekko HTTP.
  */
class GrpcServer(
    config: GrpcConfig,
    enrollmentService: NodeEnrollmentServiceImpl,
    heartbeatService: HeartbeatServiceImpl,
    sessionInterceptor: GrpcSessionInterceptor
)(using ec: ExecutionContext)
    extends LazyLogging:

  private var server: Server = _

  def start(): Unit =
    server = ServerBuilder
      .forPort(config.port)
      .addService(
        ServerInterceptors.intercept(
          com.orthanc.enrollment.v1.node_enrollment.NodeEnrollmentServiceGrpc
            .bindService(enrollmentService, ec),
          sessionInterceptor
        )
      )
      .addService(
        orthanc.uruk.v1.uruk_observability.ObservabilityServiceGrpc
          .bindService(heartbeatService, ec)
      )
      .build()
      .start()

    logger.info(
      s"gRPC server started on port ${config.port}"
    )

  def stop(): Future[Unit] =
    val promise = Promise[Unit]()
    if server != null then
      server.shutdown()
      // Use a thread to await termination without blocking the EC
      val runnable: Runnable = () => {
        server.awaitTermination()
        promise.success(())
      }
      val thread = new Thread(runnable)
      thread.setDaemon(true)
      thread.start()
    else promise.success(())
    promise.future

  def blockUntilShutdown(): Unit =
    if server != null then server.awaitTermination()

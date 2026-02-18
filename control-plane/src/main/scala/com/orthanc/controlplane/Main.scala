package com.orthanc.controlplane

import org.apache.pekko.actor.CoordinatedShutdown
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.{
  HttpRequest,
  HttpResponse,
  StatusCodes
}
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import Directives.*
import com.orthanc.controlplane.api.{
  AccountEndpoints,
  ApiRoutes,
  AuditEndpoints,
  HealthEndpoint,
  InvitationEndpoints,
  EnrollmentEndpoints,
  MembershipEndpoints,
  OpenApiEndpoints,
  ProjectEndpoints,
  SessionEndpoints,
  TenantEndpoints,
  VersionEndpoint,
  WebAuthnEndpoints
}
import com.orthanc.controlplane.auth.{
  AuthorizationService,
  ChallengeStore,
  SessionManager,
  WebAuthnCredentialStore,
  WebAuthnService
}
import com.orthanc.controlplane.grpc.{
  GrpcRoutes,
  GrpcSessionInterceptor,
  HeartbeatServiceImpl,
  NodeEnrollmentServiceImpl
}
import com.orthanc.controlplane.repository.{
  AccountRepository,
  AuditRepository,
  CredentialRepository,
  EnrollmentTokenRepository,
  InvitationRepository,
  MembershipRepository,
  NodeCredentialRepository,
  NodeRegistrationRepository,
  ProjectRepository,
  TenantRepository
}
import com.orthanc.controlplane.service.{
  AccountService,
  CertificateService,
  EnrollmentScopeService,
  EnrollmentService,
  HeartbeatService,
  MembershipService,
  ProjectService,
  TenantService
}
import com.orthanc.controlplane.config.AppConfig
import com.orthanc.controlplane.model.HealthStatus
import com.typesafe.scalalogging.LazyLogging
import org.flywaydb.core.Flyway
import scalikejdbc.{ConnectionPool, ConnectionPoolSettings}

import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.Duration
import scala.util.{Failure, Success}

object Main extends LazyLogging:
  def main(args: Array[String]): Unit =
    System.err.println("[orthanc] Main.main() entered")
    try mainUnsafe(args)
    catch
      case ex: Throwable =>
        System.err.println(
          s"[orthanc] FATAL: ${ex.getClass.getName}: ${ex.getMessage}"
        )
        ex.printStackTrace(System.err)
        System.exit(1)

  private def mainUnsafe(args: Array[String]): Unit =
    System.err.println("[orthanc] Creating ActorSystem...")
    val system = ActorSystem[Nothing](Behaviors.empty, "orthanc-control-plane")
    System.err.println("[orthanc] ActorSystem created")
    given ActorSystem[Nothing] = system
    given ExecutionContext = system.executionContext

    System.err.println("[orthanc] Loading config...")
    val config = AppConfig.load(system.settings.config)
    System.err.println(
      s"[orthanc] Config loaded: http=${config.httpHost}:${config.httpPort}"
    )

    // Database initialization
    ConnectionPool.singleton(
      config.db.jdbcUrl,
      config.db.user,
      config.db.password,
      ConnectionPoolSettings(
        initialSize = 2,
        maxSize = 10,
        connectionTimeoutMillis = 3000L
      )
    )
    logger.info("Database connection pool initialized")

    // Run Flyway migrations
    val flyway = Flyway
      .configure()
      .dataSource(config.db.jdbcUrl, config.db.user, config.db.password)
      .locations("classpath:db/migration")
      .load()
    val migrationsApplied = flyway.migrate()
    logger.info(
      "Flyway migrations applied: {} new",
      migrationsApplied.migrationsExecuted
    )

    val healthStatus = new AtomicReference[HealthStatus](HealthStatus.Healthy)

    // Repositories
    val accountRepository = AccountRepository()
    val credentialRepository = CredentialRepository()
    val tenantRepository = TenantRepository()
    val membershipRepository = MembershipRepository()
    val invitationRepository = InvitationRepository()
    val projectRepository = ProjectRepository()
    val auditRepository = AuditRepository()

    // Auth infrastructure
    val credentialStore = WebAuthnCredentialStore()
    val sessionManager = SessionManager()
    val challengeStore = ChallengeStore()
    val authorizationService = AuthorizationService()
    val webAuthnService =
      WebAuthnService(
        config.webauthn,
        credentialStore,
        challengeStore,
        accountRepository,
        credentialRepository
      )

    // Services
    val accountService =
      AccountService(
        accountRepository,
        credentialRepository,
        membershipRepository,
        auditRepository
      )
    val tenantService =
      TenantService(
        tenantRepository,
        membershipRepository,
        projectRepository,
        auditRepository
      )
    val membershipService =
      MembershipService(
        accountRepository,
        membershipRepository,
        invitationRepository,
        auditRepository
      )
    val projectService =
      ProjectService(projectRepository, membershipRepository, auditRepository)
    val enrollmentScopeService = EnrollmentScopeService(auditRepository)

    // gRPC service layer
    val enrollmentTokenRepository = EnrollmentTokenRepository()
    val nodeRegistrationRepository = NodeRegistrationRepository()
    val nodeCredentialRepository = NodeCredentialRepository()

    val certificateService = CertificateService(config.ca)
    val enrollmentService = EnrollmentService(
      enrollmentTokenRepository,
      nodeRegistrationRepository,
      nodeCredentialRepository,
      auditRepository
    )
    val heartbeatService = HeartbeatService(nodeRegistrationRepository)

    // gRPC services (pekko-grpc Power API — served on the same HTTP port)
    System.err.println("[orthanc] Initializing gRPC services...")
    val grpcSessionInterceptor = GrpcSessionInterceptor(sessionManager)
    val enrollmentGrpcImpl = NodeEnrollmentServiceImpl(
      enrollmentService,
      certificateService.asCertificateIssuer,
      grpcSessionInterceptor
    )
    val heartbeatGrpcImpl = HeartbeatServiceImpl(heartbeatService)
    System.err.println("[orthanc] Creating gRPC handler...")
    val grpcHandler = GrpcRoutes.handler(enrollmentGrpcImpl, heartbeatGrpcImpl)
    System.err.println("[orthanc] gRPC handler created")

    // Endpoints
    val healthEndpoint = HealthEndpoint(healthStatus)
    val versionEndpoint = VersionEndpoint()
    val webAuthnEndpoints = WebAuthnEndpoints(webAuthnService, sessionManager)
    val sessionEndpoints = SessionEndpoints(sessionManager)
    val accountEndpoints =
      AccountEndpoints(accountService, webAuthnService, sessionManager)
    val tenantEndpoints =
      TenantEndpoints(tenantService, sessionManager, authorizationService)
    val invitationEndpoints =
      InvitationEndpoints(
        membershipService,
        tenantService,
        sessionManager,
        authorizationService
      )
    val membershipEndpoints =
      MembershipEndpoints(
        membershipService,
        sessionManager,
        authorizationService
      )
    val projectEndpoints =
      ProjectEndpoints(projectService, sessionManager, authorizationService)
    val enrollmentEndpoints =
      EnrollmentEndpoints(
        enrollmentScopeService,
        enrollmentService,
        projectService,
        sessionManager,
        authorizationService
      )
    val auditEndpoints =
      AuditEndpoints(auditRepository, sessionManager, authorizationService)

    // Collect all endpoint definitions (for OpenAPI doc generation and Swagger UI)
    val coreEndpoints = List(
      healthEndpoint.endpoint,
      versionEndpoint.endpoint
    ) ++ webAuthnEndpoints.endpoints ++ sessionEndpoints.endpoints
      ++ accountEndpoints.endpoints ++ tenantEndpoints.endpoints
      ++ invitationEndpoints.endpoints ++ membershipEndpoints.endpoints
      ++ projectEndpoints.endpoints ++ enrollmentEndpoints.endpoints
      ++ auditEndpoints.endpoints

    // OpenAPI doc endpoints (include themselves in the spec for self-documentation)
    val openApiEndpoints = OpenApiEndpoints(coreEndpoints)
    val allEndpoints = coreEndpoints ++ openApiEndpoints.endpoints

    val allRoutes = List(
      healthEndpoint.route,
      versionEndpoint.route
    ) ++ webAuthnEndpoints.routes ++ sessionEndpoints.routes
      ++ accountEndpoints.routes ++ tenantEndpoints.routes
      ++ invitationEndpoints.routes ++ membershipEndpoints.routes
      ++ projectEndpoints.routes ++ enrollmentEndpoints.routes
      ++ auditEndpoints.routes

    // Static file serving for the PoC HTML page
    val staticRoute = pathEndOrSingleSlash {
      getFromResource("static/index.html")
    } ~ getFromResourceDirectory("static")

    val restRoute = staticRoute ~ ApiRoutes.create(
      allRoutes,
      allEndpoints,
      openApiEndpoints.routes
    )

    // Combine gRPC and REST at the binding level.
    // ServiceHandler.concatOrNotFound returns NotFound for non-gRPC requests,
    // so we fall back to the REST handler in that case.
    System.err.println("[orthanc] Creating combined handler (REST + gRPC)...")
    val restHandler = Route.toFunction(restRoute)
    val combinedHandler: HttpRequest => Future[HttpResponse] = { request =>
      grpcHandler(request).flatMap { response =>
        if response.status == StatusCodes.NotFound then restHandler(request)
        else Future.successful(response)
      }
    }

    System.err.println(
      s"[orthanc] Binding HTTP server on ${config.httpHost}:${config.httpPort}..."
    )
    Http()
      .newServerAt(config.httpHost, config.httpPort)
      .bind(combinedHandler)
      .onComplete {
        case Success(binding) =>
          val address = binding.localAddress
          val base = s"http://${address.getHostString}:${address.getPort}"
          logger.info(
            s"Orthanc control-plane started on $base (REST + gRPC on single port, HTTP/2 enabled)"
          )

          val classicSystem = system.classicSystem

          // Register HTTP server with CoordinatedShutdown for graceful drain.
          // This covers both REST and gRPC since both are served by the same binding.
          binding.addToCoordinatedShutdown(config.shutdownTimeout)(
            classicSystem
          )

          // Close DB connection pool on shutdown
          CoordinatedShutdown(classicSystem).addTask(
            CoordinatedShutdown.PhaseBeforeActorSystemTerminate,
            "close-db-pool"
          ) { () =>
            logger.info("Closing database connection pool...")
            ConnectionPool.closeAll()
            Future.successful(org.apache.pekko.Done)
          }

          // Set health status to ShuttingDown before unbinding
          CoordinatedShutdown(classicSystem).addTask(
            CoordinatedShutdown.PhaseBeforeServiceUnbind,
            "health-status-shutting-down"
          ) { () =>
            logger.info("Shutting down Orthanc control-plane...")
            healthStatus.set(HealthStatus.ShuttingDown)
            Future.successful(org.apache.pekko.Done)
          }

        case Failure(ex) =>
          logger.error(s"Failed to bind HTTP server: ${ex.getMessage}", ex)
          system.terminate()
      }

    Await.result(system.whenTerminated, Duration.Inf)

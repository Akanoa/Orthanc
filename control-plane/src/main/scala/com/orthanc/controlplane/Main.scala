package com.orthanc.controlplane

import org.apache.pekko.actor.CoordinatedShutdown
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.{ConnectionContext, Http}
import org.apache.pekko.http.scaladsl.model.{
  HttpRequest,
  HttpResponse,
  StatusCodes
}
import org.apache.pekko.http.scaladsl.settings.ServerSettings
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import Directives.*
import com.orthanc.controlplane.api.{
  AccountEndpoints,
  AgentEndpoints,
  ApiRoutes,
  AuditEndpoints,
  ChatEndpoints,
  HealthEndpoint,
  InvitationEndpoints,
  EnrollmentEndpoints,
  MembershipEndpoints,
  OpenApiEndpoints,
  ProjectEndpoints,
  AgentRoleEndpoints,
  PermissionEndpoints,
  AiCredentialEndpoints,
  AiProviderEndpoints,
  ProjectRepositoryEndpoints,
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
  ChatExecutionServiceImpl,
  CredentialServiceImpl,
  GrpcRoutes,
  GrpcSessionInterceptor,
  HeartbeatServiceImpl,
  NodeEnrollmentServiceImpl
}
import com.orthanc.controlplane.repository.{
  AccountRepository,
  AgentRepository,
  AuditRepository,
  ConversationMessageRepository,
  ConversationRepository,
  CredentialRepository,
  EnrollmentTokenRepository,
  InvitationRepository,
  MembershipRepository,
  NodeCredentialRepository,
  NodeRegistrationRepository,
  ProjectRepository,
  AgentRoleRepository,
  AiCredentialRepository,
  AiProviderRepository,
  ProjectRepositoryRepository,
  SystemSettingsRepository,
  TenantRepository
}
import com.orthanc.controlplane.service.{
  AccountService,
  AgentRoleService,
  AgentService,
  AiChatService,
  AiCredentialService,
  AiModelQuery,
  AiProviderService,
  CertificateService,
  ChatNodeManager,
  ChatService,
  ChatStreamManager,
  EncryptionService,
  EnrollmentScopeService,
  EnrollmentService,
  HeartbeatService,
  MembershipService,
  ProjectRepositoryService,
  ProjectService,
  StalenessService,
  TenantService
}
import com.orthanc.controlplane.actor.StalenessSweepActor
import com.orthanc.controlplane.config.AppConfig
import com.orthanc.controlplane.model.HealthStatus
import org.apache.pekko.http.scaladsl.model.sse.ServerSentEvent
import com.typesafe.scalalogging.LazyLogging
import org.apache.pekko.cluster.typed.{ClusterSingleton, SingletonActor}
import org.flywaydb.core.Flyway
import scalikejdbc.{ConnectionPool, ConnectionPoolSettings}

import org.apache.pekko.stream.Materializer
import scalikejdbc.DB
import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.Duration
import scala.util.{Failure, Success}

object Main extends LazyLogging:
  def main(args: Array[String]): Unit =
    val system = ActorSystem[Nothing](Behaviors.empty, "orthanc-control-plane")
    given ActorSystem[Nothing] = system
    given ExecutionContext = system.executionContext
    given Materializer = Materializer(system)

    val config = AppConfig.load(system.settings.config)
    logger.info(
      "Configuration loaded: http={}:{}, grpc={}:{}",
      config.httpHost,
      config.httpPort,
      config.grpc.host,
      config.grpc.port
    )

    // Database initialization
    ConnectionPool.singleton(
      config.db.jdbcUrl,
      config.db.user,
      config.db.password,
      ConnectionPoolSettings(
        initialSize = 2,
        maxSize = 10,
        connectionTimeoutMillis = 3000L,
        validationQuery = "SELECT 1"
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

    // Encryption key validation (fail-fast)
    val encryptionService = config.encryption.key match
      case None =>
        logger.error("ORTHANC_ENCRYPTION_KEY environment variable is not set. Cannot start.")
        System.exit(1)
        throw new IllegalStateException("unreachable")
      case Some(key) =>
        val svc = EncryptionService(key)
        val systemSettingsRepo = SystemSettingsRepository()
        val fingerprint = svc.keyFingerprint
        DB.autoCommit { implicit session =>
          systemSettingsRepo.get("encryption_key_fingerprint") match
            case None =>
              systemSettingsRepo.upsert("encryption_key_fingerprint", fingerprint)
              logger.info("Encryption key fingerprint stored (first startup)")
            case Some(stored) =>
              if stored != fingerprint then
                logger.error(
                  "Encryption key mismatch! Stored fingerprint does not match current key. " +
                  "This would make existing encrypted credentials unreadable. Aborting."
                )
                System.exit(1)
              else
                logger.info("Encryption key fingerprint verified")
        }
        svc
    logger.info("Encryption service initialized")

    val healthStatus = new AtomicReference[HealthStatus](HealthStatus.Healthy)

    // Repositories
    val accountRepository = AccountRepository()
    val credentialRepository = CredentialRepository()
    val tenantRepository = TenantRepository()
    val membershipRepository = MembershipRepository()
    val invitationRepository = InvitationRepository()
    val projectRepository = ProjectRepository()
    val auditRepository = AuditRepository()

    val projectRepositoryRepository = ProjectRepositoryRepository()
    val agentRoleRepository = AgentRoleRepository()
    val agentRepository = AgentRepository()
    val aiCredentialRepository = AiCredentialRepository()
    val aiProviderRepository = AiProviderRepository()
    val systemSettingsRepository = SystemSettingsRepository()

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
    val enrollmentScopeService = EnrollmentScopeService(auditRepository)

    // gRPC service layer
    val enrollmentTokenRepository = EnrollmentTokenRepository()
    val nodeRegistrationRepository = NodeRegistrationRepository()

    val agentRoleService = AgentRoleService(
      agentRoleRepository,
      projectRepository,
      auditRepository
    )
    val projectService =
      ProjectService(projectRepository, membershipRepository, auditRepository, enrollmentTokenRepository, nodeRegistrationRepository, agentRoleService)
    val nodeCredentialRepository = NodeCredentialRepository()

    val certificateService = CertificateService(config.ca)
    val enrollmentService = EnrollmentService(
      enrollmentTokenRepository,
      nodeRegistrationRepository,
      nodeCredentialRepository,
      auditRepository
    )
    val heartbeatService = HeartbeatService(nodeRegistrationRepository, auditRepository)
    val projectRepositoryService = ProjectRepositoryService(
      projectRepositoryRepository,
      projectRepository,
      encryptionService,
      auditRepository
    )
    val aiModelQuery = AiModelQuery(encryptionService)
    val aiCredentialService = AiCredentialService(
      aiCredentialRepository,
      projectRepository,
      encryptionService,
      aiModelQuery,
      auditRepository
    )
    val aiProviderService = AiProviderService(
      aiProviderRepository,
      aiCredentialRepository,
      projectRepository,
      aiModelQuery,
      auditRepository
    )

    val agentService = AgentService(
      agentRepository,
      agentRoleRepository,
      aiProviderRepository
    )

    // Chat services
    val conversationRepository = ConversationRepository()
    val conversationMessageRepository = ConversationMessageRepository()
    val chatStreamManager = ChatStreamManager()
    val chatNodeManager = ChatNodeManager()
    val testMode = sys.props.getOrElse("orthanc.test.mockAi", "false").toBoolean
    val aiChatService = AiChatService(encryptionService, testMode)
    val chatService = ChatService(
      conversationRepository,
      conversationMessageRepository,
      aiChatService,
      chatStreamManager,
      chatNodeManager,
      agentRepository,
      aiProviderRepository,
      agentRoleRepository,
      nodeRegistrationRepository,
      encryptionService,
      projectRepositoryService
    )

    // Staleness sweep (Cluster Singleton — exactly one instance across all nodes)
    val stalenessService = StalenessService(nodeRegistrationRepository, auditRepository, projectRepository)
    ClusterSingleton(system).init(
      SingletonActor(
        StalenessSweepActor(stalenessService, config.staleness),
        "staleness-sweep"
      )
    )
    logger.info(
      "Staleness sweep singleton initialized (threshold={}, draining-decommission-threshold={}, interval={})",
      config.staleness.threshold,
      config.staleness.drainingDecommissionThreshold,
      config.staleness.sweepInterval
    )

    // gRPC services (pekko-grpc Power API — served on the same HTTP port)
    val grpcSessionInterceptor = GrpcSessionInterceptor(sessionManager)
    val enrollmentGrpcImpl = NodeEnrollmentServiceImpl(
      enrollmentService,
      certificateService.asCertificateIssuer,
      grpcSessionInterceptor
    )
    val heartbeatGrpcImpl = HeartbeatServiceImpl(heartbeatService)
    val chatGrpcImpl = ChatExecutionServiceImpl(
      chatNodeManager,
      chatStreamManager,
      conversationMessageRepository,
      chatService.activeConversations
    )
    val credentialGrpcImpl = CredentialServiceImpl(projectRepositoryService)

    // Configure timeout callback: when a chat task receives no tokens for 60s,
    // publish an error to the user and release the concurrency guard
    chatNodeManager.onTaskTimeout { task =>
      val errorJson = io.circe.Json
        .obj(
          "error" -> io.circe.Json.fromString("AI provider timed out — no response received"),
          "retryable" -> io.circe.Json.fromBoolean(true)
        )
        .noSpaces
      val sseEvent = ServerSentEvent(data = errorJson, eventType = Some("chat_error"))
      chatStreamManager.publish(task.projectId, task.agentId, sseEvent)
      chatService.activeConversations.remove(task.conversationId)
    }
    chatNodeManager.startTimeoutSweep()
    val grpcNativeHandler =
      GrpcRoutes.nativeHandler(enrollmentGrpcImpl, heartbeatGrpcImpl, chatGrpcImpl, credentialGrpcImpl)
    val enrollmentHandler = GrpcRoutes.enrollmentHandler(enrollmentGrpcImpl)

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
    val projectRepositoryEndpoints =
      ProjectRepositoryEndpoints(projectRepositoryService, projectService, sessionManager, authorizationService)
    val agentRoleEndpoints =
      AgentRoleEndpoints(agentRoleService, projectService, sessionManager, authorizationService)
    val agentEndpoints =
      AgentEndpoints(agentService, projectService, sessionManager, authorizationService)
    val aiCredentialEndpoints =
      AiCredentialEndpoints(aiCredentialService, projectService, sessionManager, authorizationService)
    val aiProviderEndpoints =
      AiProviderEndpoints(aiProviderService, projectService, sessionManager, authorizationService)
    val auditEndpoints =
      AuditEndpoints(auditRepository, sessionManager, authorizationService)
    val permissionEndpoints =
      PermissionEndpoints(agentRoleRepository, sessionManager)
    val chatEndpoints =
      ChatEndpoints(chatService, chatStreamManager, projectService, sessionManager, authorizationService)

    // Collect all endpoint definitions (for OpenAPI doc generation and Swagger UI)
    val coreEndpoints = List(
      healthEndpoint.endpoint,
      versionEndpoint.endpoint
    ) ++ webAuthnEndpoints.endpoints ++ sessionEndpoints.endpoints
      ++ accountEndpoints.endpoints ++ tenantEndpoints.endpoints
      ++ invitationEndpoints.endpoints ++ membershipEndpoints.endpoints
      ++ projectEndpoints.endpoints ++ projectRepositoryEndpoints.endpoints
      ++ agentRoleEndpoints.endpoints ++ agentEndpoints.endpoints ++ permissionEndpoints.endpoints
      ++ aiCredentialEndpoints.endpoints ++ aiProviderEndpoints.endpoints
      ++ enrollmentEndpoints.endpoints ++ auditEndpoints.endpoints
      ++ chatEndpoints.endpoints

    // OpenAPI doc endpoints (include themselves in the spec for self-documentation)
    val openApiEndpoints = OpenApiEndpoints(coreEndpoints)
    val allEndpoints = coreEndpoints ++ openApiEndpoints.endpoints

    val allRoutes = List(
      healthEndpoint.route,
      versionEndpoint.route
    ) ++ webAuthnEndpoints.routes ++ sessionEndpoints.routes
      ++ accountEndpoints.routes ++ tenantEndpoints.routes
      ++ invitationEndpoints.routes ++ membershipEndpoints.routes
      ++ projectEndpoints.routes ++ projectRepositoryEndpoints.routes
      ++ agentRoleEndpoints.routes ++ agentEndpoints.routes ++ permissionEndpoints.routes
      ++ aiCredentialEndpoints.routes ++ aiProviderEndpoints.routes
      ++ enrollmentEndpoints.routes ++ auditEndpoints.routes
      ++ chatEndpoints.routes

    // Static file serving for the PoC HTML page
    val staticRoute = pathEndOrSingleSlash {
      getFromResource("static/index.html")
    } ~ getFromResourceDirectory("static")

    val restRoute = staticRoute ~ chatEndpoints.sseRoute ~ ApiRoutes.create(
      allRoutes,
      allEndpoints,
      openApiEndpoints.routes
    )

    // --- Port 8080: REST + gRPC enrollment (plain HTTP, behind CC reverse proxy) ---
    val restHandler = Route.toFunction(restRoute)
    val httpHandler: HttpRequest => Future[HttpResponse] = request =>
      enrollmentHandler(request).flatMap { response =>
        if response.status == StatusCodes.NotFound then restHandler(request)
        else Future.successful(response)
      }

    Http()
      .newServerAt(config.httpHost, config.httpPort)
      .bind(httpHandler)
      .onComplete {
        case Success(binding) =>
          val address = binding.localAddress
          logger.info(
            s"REST server started on http://${address.getHostString}:${address.getPort}"
          )
          binding.addToCoordinatedShutdown(config.shutdownTimeout)(
            system.classicSystem
          )
        case Failure(ex) =>
          logger.error(s"Failed to bind REST server: ${ex.getMessage}", ex)
          system.terminate()
      }

    // --- Port 4040: gRPC with mTLS (in-app TLS termination, raw TCP from CC) ---
    val grpcSslContext =
      certificateService.buildGrpcSslContext(config.grpc.serverName)
    val httpsContext = ConnectionContext.httpsServer(() => {
      val engine = grpcSslContext.createSSLEngine()
      engine.setUseClientMode(false)
      engine.setNeedClientAuth(true)
      engine
    })

    // Disable idle-timeout for gRPC: long-lived bidirectional streams (chat channel)
    // sit idle between user messages and must not be killed by pekko-http's default 60s timeout.
    val grpcServerSettings = ServerSettings(system.classicSystem)
      .mapTimeouts(_.withIdleTimeout(scala.concurrent.duration.Duration.Inf))

    Http()
      .newServerAt(config.grpc.host, config.grpc.port)
      .withSettings(grpcServerSettings)
      .enableHttps(httpsContext)
      .bind(grpcNativeHandler)
      .onComplete {
        case Success(binding) =>
          val address = binding.localAddress
          logger.info(
            s"gRPC server started on https://${address.getHostString}:${address.getPort} (mTLS enabled)"
          )
          binding.addToCoordinatedShutdown(config.shutdownTimeout)(
            system.classicSystem
          )
        case Failure(ex) =>
          logger.error(s"Failed to bind gRPC server: ${ex.getMessage}", ex)
          system.terminate()
      }

    // --- Shared shutdown tasks ---
    val classicSystem = system.classicSystem

    CoordinatedShutdown(classicSystem).addTask(
      CoordinatedShutdown.PhaseBeforeServiceUnbind,
      "health-status-shutting-down"
    ) { () =>
      logger.info("Shutting down Orthanc control-plane...")
      healthStatus.set(HealthStatus.ShuttingDown)
      chatNodeManager.stopTimeoutSweep()
      Future.successful(org.apache.pekko.Done)
    }

    CoordinatedShutdown(classicSystem).addTask(
      CoordinatedShutdown.PhaseBeforeActorSystemTerminate,
      "close-db-pool"
    ) { () =>
      logger.info("Closing database connection pool...")
      ConnectionPool.closeAll()
      Future.successful(org.apache.pekko.Done)
    }

    Await.result(system.whenTerminated, Duration.Inf)

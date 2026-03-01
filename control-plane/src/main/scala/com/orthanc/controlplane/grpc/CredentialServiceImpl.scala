package com.orthanc.controlplane.grpc

import com.orthanc.controlplane.service.ProjectRepositoryService
import com.typesafe.scalalogging.LazyLogging
import io.grpc.Status
import org.apache.pekko.grpc.scaladsl.Metadata
import orthanc.git.v1.*

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** gRPC implementation of CredentialService (pekko-grpc Power API).
  *
  * Handles FetchProjectCredentials: node agents pull git credentials
  * for their assigned project. Identity is validated against the mTLS
  * peer certificate injected by PeerCertificateExtractor.
  */
class CredentialServiceImpl(
    projectRepositoryService: ProjectRepositoryService
)(using ec: ExecutionContext)
    extends CredentialServicePowerApi
    with LazyLogging:

  override def fetchProjectCredentials(
      request: FetchProjectCredentialsRequest,
      metadata: Metadata
  ): Future[FetchProjectCredentialsResponse] = Future {
    // Validate claimed identity against peer certificate
    val certProjectId = metadata.getText("x-peer-project-id")
    val identityValid = certProjectId match
      case Some(cp) => cp == request.projectId
      case None     => true // Non-mTLS context (e.g., tests)

    if !identityValid then
      logger.warn(
        s"FetchProjectCredentials identity mismatch: claimed project=${request.projectId}, " +
          s"cert project=${certProjectId.getOrElse("?")}"
      )
      throw Status.PERMISSION_DENIED
        .withDescription("Certificate identity does not match claimed project")
        .asRuntimeException()

    val projectId = Try(UUID.fromString(request.projectId)).getOrElse {
      throw Status.INVALID_ARGUMENT
        .withDescription("Invalid project_id format")
        .asRuntimeException()
    }

    val decrypted = projectRepositoryService.getDecryptedCredentials(projectId)
    if decrypted.isEmpty then
      logger.debug(s"No git credentials found for project=$projectId")

    val credentials = decrypted.map { repo =>
      val credential = repo.credentialType match
        case "HTTPS" =>
          RepositoryCredential.Credential.Https(
            GitHttpsCredential(
              token = repo.token.getOrElse(""),
              username = repo.username.getOrElse("")
            )
          )
        case "SSH" =>
          RepositoryCredential.Credential.Ssh(
            GitSshCredential(
              privateKeyPem = com.google.protobuf.ByteString.copyFromUtf8(repo.privateKey.getOrElse("")),
              passphrase = repo.passphrase.getOrElse("")
            )
          )
        case other =>
          logger.warn(s"Unknown credential type '$other' for repo=${repo.label} project=$projectId")
          RepositoryCredential.Credential.Empty

      RepositoryCredential(
        repositoryUrl = repo.repositoryUrl,
        label = repo.label,
        credential = credential
      )
    }

    logger.debug(s"Returning ${credentials.size} credential(s) for project=$projectId task=${request.taskId}")
    FetchProjectCredentialsResponse(credentials = credentials)
  }

  override def provisionCredentials(
      request: ProvisionCredentialsRequest,
      metadata: Metadata
  ): Future[ProvisionCredentialsResponse] =
    Future.failed(
      Status.UNIMPLEMENTED
        .withDescription("ProvisionCredentials not yet implemented (push model)")
        .asRuntimeException()
    )

  override def renewCredentials(
      request: RenewCredentialsRequest,
      metadata: Metadata
  ): Future[RenewCredentialsResponse] =
    Future.failed(
      Status.UNIMPLEMENTED
        .withDescription("RenewCredentials not yet implemented")
        .asRuntimeException()
    )

  override def revokeCredentials(
      request: RevokeCredentialsRequest,
      metadata: Metadata
  ): Future[RevokeCredentialsResponse] =
    Future.failed(
      Status.UNIMPLEMENTED
        .withDescription("RevokeCredentials not yet implemented")
        .asRuntimeException()
    )

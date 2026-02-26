package com.orthanc.controlplane.grpc

import org.apache.pekko.http.scaladsl.model.{AttributeKeys, HttpRequest}

import java.security.cert.X509Certificate
import java.util.UUID
import javax.security.auth.x500.X500Principal
import scala.util.Try

/** Extracts the peer identity (nodeId, projectId) from the mTLS client certificate.
  *
  * Requires `pekko.http.parsing.ssl-session-attribute = on` in application.conf.
  * The node agent certificates use the DN format:
  *   CN=node-<nodeId>, OU=project-<projectId>, O=orthanc
  */
object PeerCertificateExtractor:

  case class PeerIdentity(nodeId: UUID, projectId: UUID)

  /** Extract peer identity from the HttpRequest's SSL session attribute.
    *
    * @return Some(PeerIdentity) if a valid peer certificate is present, None otherwise.
    */
  def extractPeerIdentity(request: HttpRequest): Option[PeerIdentity] =
    for
      sslInfo <- request.attribute(AttributeKeys.sslSession)
      certs <- Try(sslInfo.getSession.getPeerCertificates).toOption
      x509 <- certs.headOption.collect { case c: X509Certificate => c }
      identity <- parseIdentityFromCert(x509)
    yield identity

  /** Parse nodeId and projectId from a certificate's Subject DN.
    *
    * Expected format: CN=node-<uuid>,OU=project-<uuid>,O=orthanc
    */
  private[grpc] def parseIdentityFromCert(cert: X509Certificate): Option[PeerIdentity] =
    val dn = cert.getSubjectX500Principal.getName(X500Principal.RFC2253)
    val fields = parseDN(dn)
    for
      cn <- fields.get("CN")
      ou <- fields.get("OU")
      nodeIdStr <- cn.stripPrefix("node-") match
        case s if s != cn => Some(s) // prefix was stripped
        case _            => None
      projectIdStr <- ou.stripPrefix("project-") match
        case s if s != ou => Some(s) // prefix was stripped
        case _            => None
      nodeId <- Try(UUID.fromString(nodeIdStr)).toOption
      projectId <- Try(UUID.fromString(projectIdStr)).toOption
    yield PeerIdentity(nodeId, projectId)

  /** Parse an RFC 2253 DN string into a map of field name -> value. */
  private[grpc] def parseDN(dn: String): Map[String, String] =
    if dn.isBlank then Map.empty
    else
      dn
        .split(",")
        .map(_.trim)
        .filter(_.nonEmpty)
        .flatMap { part =>
          part.split("=", 2) match
            case Array(key, value) if key.nonEmpty => Some(key.toUpperCase -> value)
            case _ => None
        }
        .toMap

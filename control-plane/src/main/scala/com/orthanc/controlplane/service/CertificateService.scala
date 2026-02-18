package com.orthanc.controlplane.service

import com.orthanc.controlplane.config.CaConfig
import com.typesafe.scalalogging.LazyLogging
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.{
  BasicConstraints,
  ExtendedKeyUsage,
  Extension,
  GeneralName,
  GeneralNames,
  KeyPurposeId,
  KeyUsage,
  SubjectKeyIdentifier
}
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.{
  JcaX509CertificateConverter,
  JcaX509v3CertificateBuilder
}
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.openssl.jcajce.{
  JcaPEMKeyConverter,
  JcaPEMWriter,
  JcaPKCS8Generator
}
import org.bouncycastle.openssl.{PEMKeyPair, PEMParser}
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

import java.io.{FileReader, Reader, StringReader, StringWriter}
import java.math.BigInteger
import java.security.cert.X509Certificate
import java.security.{
  KeyPair,
  KeyPairGenerator,
  KeyStore,
  MessageDigest,
  SecureRandom,
  Security
}
import java.time.Instant
import java.util.{Date, UUID}
import javax.net.ssl.{KeyManagerFactory, SSLContext, TrustManagerFactory}

/** Service for issuing X.509 client certificates for enrolled nodes.
  *
  * Loads a CA key pair and CA certificate from PEM files on startup. Issues
  * short-lived client certificates signed by the CA, with subject DN encoding
  * the node and project identifiers.
  */
class CertificateService(caConfig: CaConfig) extends LazyLogging:

  Security.addProvider(new BouncyCastleProvider())

  private val secureRandom = new SecureRandom()

  private val (caKeyPair, caCert, caCertPem) = loadCaKeyPair(caConfig)

  /** Issue a client certificate for an enrolled node.
    *
    * @param nodeId
    *   the node registration ID (embedded in subject CN)
    * @param projectId
    *   the project ID (embedded in subject OU)
    * @return
    *   CertificateResult with PEM-encoded cert, key, CA cert, serial, and
    *   fingerprint
    */
  def issueCertificate(nodeId: UUID, projectId: UUID): CertificateResult =
    // Generate a new key pair for the node
    val keyGen = KeyPairGenerator.getInstance("EC", "BC")
    keyGen.initialize(256, secureRandom)
    val nodeKeyPair = keyGen.generateKeyPair()

    // Build subject DN: CN=node-<nodeId>, OU=project-<projectId>, O=orthanc
    val subject = new X500Name(
      s"CN=node-$nodeId, OU=project-$projectId, O=orthanc"
    )

    val now = Instant.now()
    val notBefore = Date.from(now)
    // 90-day validity (nodes should rotate before expiry)
    val notAfter = Date.from(now.plusSeconds(90L * 24 * 3600))

    val serial = new BigInteger(128, secureRandom)

    val issuer = caCert.getSubject

    val certBuilder = new JcaX509v3CertificateBuilder(
      issuer,
      serial,
      notBefore,
      notAfter,
      subject,
      nodeKeyPair.getPublic
    )

    // Mark as end-entity (not a CA)
    certBuilder.addExtension(
      Extension.basicConstraints,
      true,
      new BasicConstraints(false)
    )

    // Key usage: digital signature only (for mTLS client auth)
    certBuilder.addExtension(
      Extension.keyUsage,
      true,
      new KeyUsage(KeyUsage.digitalSignature)
    )

    val signer =
      new JcaContentSignerBuilder("SHA256withECDSA")
        .setProvider("BC")
        .build(caKeyPair.getPrivate)

    val certHolder = certBuilder.build(signer)
    val cert =
      new JcaX509CertificateConverter()
        .setProvider("BC")
        .getCertificate(
          certHolder
        )

    // Compute SHA-256 fingerprint of DER-encoded certificate
    val fingerprint =
      MessageDigest.getInstance("SHA-256").digest(cert.getEncoded)

    val certPem = toPem(cert)
    val keyPem = toPrivateKeyPem(nodeKeyPair)

    logger.info(
      s"Issued certificate for node=$nodeId project=$projectId serial=${serial.toString(16)}"
    )

    CertificateResult(
      certPem = certPem,
      keyPem = keyPem,
      caCertPem = caCertPem,
      serial = serial.toString(16),
      fingerprint = fingerprint
    )

  /** Convert the service's issueCertificate method to the function signature
    * expected by EnrollmentService.
    */
  def asCertificateIssuer: (UUID, UUID) => CertificateResult =
    (nodeId, projectId) => issueCertificate(nodeId, projectId)

  /** Build an SSLContext for the gRPC server with mTLS.
    *
    * Issues an ephemeral server certificate signed by the Orthanc CA
    * (regenerated each boot). The trust store contains only the Orthanc CA so
    * only clients with certificates signed by this CA are accepted.
    */
  def buildGrpcSslContext(serverName: String): SSLContext =
    val serverKeyPair = {
      val keyGen = KeyPairGenerator.getInstance("EC", "BC")
      keyGen.initialize(256, secureRandom)
      keyGen.generateKeyPair()
    }

    val now = Instant.now()
    val serial = new BigInteger(128, secureRandom)

    val certBuilder = new JcaX509v3CertificateBuilder(
      caCert.getSubject, // issuer
      serial,
      Date.from(now),
      Date.from(now.plusSeconds(90L * 24 * 3600)),
      new X500Name("CN=orthanc-grpc-server, O=orthanc"),
      serverKeyPair.getPublic
    )

    certBuilder.addExtension(
      Extension.basicConstraints,
      true,
      new BasicConstraints(false)
    )
    certBuilder.addExtension(
      Extension.keyUsage,
      true,
      new KeyUsage(KeyUsage.digitalSignature | KeyUsage.keyEncipherment)
    )
    certBuilder.addExtension(
      Extension.extendedKeyUsage,
      false,
      new ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth)
    )
    val sanName = serverName.trim.stripPrefix("\"").stripSuffix("\"").trim
    certBuilder.addExtension(
      Extension.subjectAlternativeName,
      false,
      new GeneralNames(new GeneralName(GeneralName.dNSName, sanName))
    )

    val signer =
      new JcaContentSignerBuilder("SHA256withECDSA")
        .setProvider("BC")
        .build(caKeyPair.getPrivate)

    val serverCertHolder = certBuilder.build(signer)
    val serverCert =
      new JcaX509CertificateConverter()
        .setProvider("BC")
        .getCertificate(serverCertHolder)

    logger.info(
      s"Issued ephemeral gRPC server certificate serial=${serial.toString(16)} SAN=$sanName"
    )

    // KeyStore with server cert + key
    val keyStore = KeyStore.getInstance("PKCS12")
    keyStore.load(null, null)
    keyStore.setKeyEntry(
      "server",
      serverKeyPair.getPrivate,
      Array.empty[Char],
      Array(serverCert)
    )

    val kmf =
      KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm)
    kmf.init(keyStore, Array.empty[Char])

    // TrustStore with the Orthanc CA (for verifying client certs)
    val caCertX509 =
      new JcaX509CertificateConverter()
        .setProvider("BC")
        .getCertificate(caCert)

    val trustStore = KeyStore.getInstance("PKCS12")
    trustStore.load(null, null)
    trustStore.setCertificateEntry("orthanc-ca", caCertX509)

    val tmf =
      TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm)
    tmf.init(trustStore)

    val sslContext = SSLContext.getInstance("TLS")
    sslContext.init(kmf.getKeyManagers, tmf.getTrustManagers, secureRandom)
    sslContext

  // --- Internal helpers ---

  /** Normalize PEM content from environment variables: replace literal `\n`
    * escape sequences with actual newlines and trim whitespace.
    */
  private def normalizeNewlines(pem: String): String =
    pem.replace("\\n", "\n").trim

  private def loadCaKeyPair(
      config: CaConfig
  ): (KeyPair, X509CertificateHolder, Array[Byte]) =
    // Validate: both inline PEM fields must be set together, or neither
    (config.keyPem, config.certPem) match
      case (Some(_), None) =>
        throw new IllegalArgumentException(
          "Both ORTHANC_CA_KEY and ORTHANC_CA_CERT must be set together, or neither. " +
            "ORTHANC_CA_KEY is set but ORTHANC_CA_CERT is missing."
        )
      case (None, Some(_)) =>
        throw new IllegalArgumentException(
          "Both ORTHANC_CA_KEY and ORTHANC_CA_CERT must be set together, or neither. " +
            "ORTHANC_CA_CERT is set but ORTHANC_CA_KEY is missing."
        )
      case _ => // both set or both unset — proceed

    val (keyReader, certReader, source) = config.keyPem match
      case Some(keyPem) =>
        val ck = config.certPem.get // safe: validated above
        (
          new StringReader(normalizeNewlines(keyPem)): Reader,
          new StringReader(normalizeNewlines(ck)): Reader,
          "environment variables (ORTHANC_CA_KEY / ORTHANC_CA_CERT)"
        )
      case None =>
        (
          new FileReader(config.keyPath): Reader,
          new FileReader(config.certPath): Reader,
          s"files (${config.keyPath} / ${config.certPath})"
        )

    val converter = new JcaPEMKeyConverter().setProvider("BC")

    try
      val keyParser = new PEMParser(keyReader)
      try
        val keyObject =
          try keyParser.readObject()
          catch
            case e: Exception =>
              throw new IllegalStateException(
                s"Failed to parse CA private key from ORTHANC_CA_KEY: ${e.getMessage}",
                e
              )
        val keyPair = keyObject match
          case kp: PEMKeyPair => converter.getKeyPair(kp)
          case null           =>
            throw new IllegalStateException(
              "Failed to parse CA private key from ORTHANC_CA_KEY: PEM content is empty or not a valid key"
            )
          case other =>
            throw new IllegalStateException(
              s"Expected PEM key pair, got ${other.getClass.getSimpleName}"
            )

        val certParser = new PEMParser(certReader)
        try
          val certObject =
            try certParser.readObject()
            catch
              case e: Exception =>
                throw new IllegalStateException(
                  s"Failed to parse CA certificate from ORTHANC_CA_CERT: ${e.getMessage}",
                  e
                )
          val certHolder = certObject match
            case ch: X509CertificateHolder => ch
            case null                      =>
              throw new IllegalStateException(
                "Failed to parse CA certificate from ORTHANC_CA_CERT: PEM content is empty or not a valid certificate"
              )
            case other =>
              throw new IllegalStateException(
                s"Expected X509 certificate, got ${other.getClass.getSimpleName}"
              )

          // Pre-encode CA cert as PEM bytes for inclusion in responses
          val caCertPem = toPem(
            new JcaX509CertificateConverter()
              .setProvider("BC")
              .getCertificate(certHolder)
          )

          logger.info(
            s"Loaded CA certificate from $source: ${certHolder.getSubject}"
          )

          (keyPair, certHolder, caCertPem)
        finally certParser.close()
      finally keyParser.close()
    finally
      keyReader.close()
      certReader.close()

  private def toPem(cert: X509Certificate): Array[Byte] =
    val sw = new StringWriter()
    val pw = new JcaPEMWriter(sw)
    try
      pw.writeObject(cert)
      pw.flush()
      sw.toString.getBytes("UTF-8")
    finally pw.close()

  private def toPrivateKeyPem(keyPair: KeyPair): Array[Byte] =
    val sw = new StringWriter()
    val pw = new JcaPEMWriter(sw)
    try
      pw.writeObject(new JcaPKCS8Generator(keyPair.getPrivate, null))
      pw.flush()
      sw.toString.getBytes("UTF-8")
    finally pw.close()

object CertificateService:

  /** Generate a self-signed CA key pair and certificate for development/testing
    * use. Writes the CA key and certificate to the specified paths.
    */
  def generateSelfSignedCa(
      keyPath: String,
      certPath: String
  ): Unit =
    Security.addProvider(new BouncyCastleProvider())

    val keyGen = KeyPairGenerator.getInstance("EC", "BC")
    keyGen.initialize(256, new SecureRandom())
    val caKeyPair = keyGen.generateKeyPair()

    val subject = new X500Name("CN=Orthanc Dev CA, O=orthanc")
    val now = Instant.now()
    val serial = new BigInteger(128, new SecureRandom())

    val certBuilder = new JcaX509v3CertificateBuilder(
      subject,
      serial,
      Date.from(now),
      Date.from(now.plusSeconds(365L * 24 * 3600)), // 1 year
      subject,
      caKeyPair.getPublic
    )

    certBuilder.addExtension(
      Extension.basicConstraints,
      true,
      new BasicConstraints(true)
    )

    certBuilder.addExtension(
      Extension.keyUsage,
      true,
      new KeyUsage(KeyUsage.keyCertSign | KeyUsage.cRLSign)
    )

    val signer =
      new JcaContentSignerBuilder("SHA256withECDSA")
        .setProvider("BC")
        .build(caKeyPair.getPrivate)

    val certHolder = certBuilder.build(signer)

    // Write key
    val keyWriter = new java.io.FileWriter(keyPath)
    val keyPw = new JcaPEMWriter(keyWriter)
    try
      keyPw.writeObject(caKeyPair)
      keyPw.flush()
    finally keyPw.close()

    // Write cert
    val certWriter = new java.io.FileWriter(certPath)
    val certPw = new JcaPEMWriter(certWriter)
    try
      val cert =
        new JcaX509CertificateConverter()
          .setProvider("BC")
          .getCertificate(
            certHolder
          )
      certPw.writeObject(cert)
      certPw.flush()
    finally certPw.close()

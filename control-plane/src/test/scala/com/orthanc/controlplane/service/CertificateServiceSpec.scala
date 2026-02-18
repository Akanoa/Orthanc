package com.orthanc.controlplane.service

import com.orthanc.controlplane.config.CaConfig
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.openssl.PEMParser
import org.bouncycastle.cert.X509CertificateHolder
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.io.{File, FileReader}
import java.nio.file.Files
import java.security.Security
import java.security.cert.{CertificateFactory, X509Certificate}
import java.io.ByteArrayInputStream
import java.util.UUID
import javax.net.ssl.SSLContext

class CertificateServiceSpec extends AnyWordSpec with Matchers:

  Security.addProvider(new BouncyCastleProvider())

  /** Create a temporary CA and return the CertificateService for testing. */
  private def withCertService(testFn: CertificateService => Unit): Unit =
    val keyFile = File.createTempFile("ca-key-", ".pem")
    val certFile = File.createTempFile("ca-cert-", ".pem")
    try
      CertificateService.generateSelfSignedCa(
        keyFile.getAbsolutePath,
        certFile.getAbsolutePath
      )
      val config =
        CaConfig(keyFile.getAbsolutePath, certFile.getAbsolutePath, None, None)
      val service = CertificateService(config)
      testFn(service)
    finally
      keyFile.delete()
      certFile.delete()

  /** Generate a temporary CA and return (keyPem, certPem) as strings. */
  private def generateCaPemStrings(): (String, String) =
    val keyFile = File.createTempFile("ca-key-", ".pem")
    val certFile = File.createTempFile("ca-cert-", ".pem")
    try
      CertificateService.generateSelfSignedCa(
        keyFile.getAbsolutePath,
        certFile.getAbsolutePath
      )
      val keyPem = Files.readString(keyFile.toPath)
      val certPem = Files.readString(certFile.toPath)
      (keyPem, certPem)
    finally
      keyFile.delete()
      certFile.delete()

  /** Create a CertificateService from inline PEM strings. */
  private def withInlinePemService(
      keyPem: String,
      certPem: String
  )(testFn: CertificateService => Unit): Unit =
    val config =
      CaConfig("unused-key.pem", "unused-cert.pem", Some(keyPem), Some(certPem))
    val service = CertificateService(config)
    testFn(service)

  "CertificateService.generateSelfSignedCa" should {

    "generate a valid CA key and certificate" in {
      val keyFile = File.createTempFile("ca-key-", ".pem")
      val certFile = File.createTempFile("ca-cert-", ".pem")
      try
        CertificateService.generateSelfSignedCa(
          keyFile.getAbsolutePath,
          certFile.getAbsolutePath
        )

        keyFile.length() should be > 0L
        certFile.length() should be > 0L

        // Verify the cert is parseable
        val reader = new FileReader(certFile)
        try
          val parser = new PEMParser(reader)
          try
            val obj = parser.readObject()
            obj shouldBe a[X509CertificateHolder]
            val holder = obj.asInstanceOf[X509CertificateHolder]
            holder.getSubject.toString should include("CN=Orthanc Dev CA")
            holder.getSubject.toString should include("O=orthanc")
          finally parser.close()
        finally reader.close()
      finally
        keyFile.delete()
        certFile.delete()
    }
  }

  "CertificateService.issueCertificate" should {

    "issue a valid X.509 client certificate" in withCertService { service =>
      val nodeId = UUID.randomUUID()
      val projectId = UUID.randomUUID()

      val result = service.issueCertificate(nodeId, projectId)

      result.certPem should not be empty
      result.keyPem should not be empty
      result.caCertPem should not be empty
      result.serial should not be empty
      result.fingerprint.length shouldBe 32 // SHA-256 produces 32 bytes
    }

    "embed node and project IDs in the certificate subject DN" in withCertService {
      service =>
        val nodeId = UUID.randomUUID()
        val projectId = UUID.randomUUID()

        val result = service.issueCertificate(nodeId, projectId)

        // Parse the PEM certificate
        val cf = CertificateFactory.getInstance("X.509")
        val cert = cf
          .generateCertificate(new ByteArrayInputStream(result.certPem))
          .asInstanceOf[X509Certificate]

        val subjectDn = cert.getSubjectX500Principal.getName
        subjectDn should include(s"CN=node-$nodeId")
        subjectDn should include(s"OU=project-$projectId")
        subjectDn should include("O=orthanc")
    }

    "sign the certificate with the CA key" in withCertService { service =>
      val result =
        service.issueCertificate(UUID.randomUUID(), UUID.randomUUID())

      // Parse CA cert
      val cf = CertificateFactory.getInstance("X.509")
      val caCert = cf
        .generateCertificate(new ByteArrayInputStream(result.caCertPem))
        .asInstanceOf[X509Certificate]

      // Parse issued cert
      val clientCert = cf
        .generateCertificate(new ByteArrayInputStream(result.certPem))
        .asInstanceOf[X509Certificate]

      // Verify the client cert is signed by the CA
      noException should be thrownBy clientCert.verify(caCert.getPublicKey)
    }

    "generate unique serials for each certificate" in withCertService {
      service =>
        val result1 =
          service.issueCertificate(UUID.randomUUID(), UUID.randomUUID())
        val result2 =
          service.issueCertificate(UUID.randomUUID(), UUID.randomUUID())

        result1.serial should not equal result2.serial
    }

    "produce PEM-encoded private key" in withCertService { service =>
      val result =
        service.issueCertificate(UUID.randomUUID(), UUID.randomUUID())

      val keyPemStr = new String(result.keyPem, "UTF-8")
      keyPemStr should startWith("-----BEGIN PRIVATE KEY-----")
      keyPemStr.trim should endWith("-----END PRIVATE KEY-----")
    }

    "produce PEM-encoded certificate" in withCertService { service =>
      val result =
        service.issueCertificate(UUID.randomUUID(), UUID.randomUUID())

      val certPemStr = new String(result.certPem, "UTF-8")
      certPemStr should startWith("-----BEGIN CERTIFICATE-----")
      certPemStr.trim should endWith("-----END CERTIFICATE-----")
    }
  }

  "CertificateService.asCertificateIssuer" should {

    "return a function compatible with EnrollmentService" in withCertService {
      service =>
        val issuer = service.asCertificateIssuer
        val result = issuer(UUID.randomUUID(), UUID.randomUUID())

        result shouldBe a[CertificateResult]
        result.certPem should not be empty
    }
  }

  "CertificateService with inline PEM" should {

    "load CA from inline PEM strings and issue certificates" in {
      val (keyPem, certPem) = generateCaPemStrings()
      withInlinePemService(keyPem, certPem) { service =>
        val result =
          service.issueCertificate(UUID.randomUUID(), UUID.randomUUID())
        result.certPem should not be empty
        result.keyPem should not be empty
        result.caCertPem should not be empty
      }
    }

    "handle escaped newlines in PEM content" in {
      val (keyPem, certPem) = generateCaPemStrings()
      // Replace real newlines with literal \n escape sequences
      val escapedKey = keyPem.replace("\n", "\\n")
      val escapedCert = certPem.replace("\n", "\\n")
      withInlinePemService(escapedKey, escapedCert) { service =>
        val result =
          service.issueCertificate(UUID.randomUUID(), UUID.randomUUID())
        result.certPem should not be empty
        result.keyPem should not be empty
      }
    }

    "take precedence over file paths" in {
      val (keyPem, certPem) = generateCaPemStrings()
      // File paths point to non-existent files -- inline PEM should be used instead
      val config = CaConfig(
        "/nonexistent/ca-key.pem",
        "/nonexistent/ca-cert.pem",
        Some(keyPem),
        Some(certPem)
      )
      val service = CertificateService(config)
      val result =
        service.issueCertificate(UUID.randomUUID(), UUID.randomUUID())
      result.certPem should not be empty
    }

    "fail when only ORTHANC_CA_KEY is set" in {
      val (keyPem, _) = generateCaPemStrings()
      val config =
        CaConfig("unused.pem", "unused.pem", Some(keyPem), None)
      val ex = the[IllegalArgumentException] thrownBy CertificateService(
        config
      )
      ex.getMessage should include("Both")
      ex.getMessage should include("ORTHANC_CA_KEY")
      ex.getMessage should include("ORTHANC_CA_CERT")
    }

    "fail when only ORTHANC_CA_CERT is set" in {
      val (_, certPem) = generateCaPemStrings()
      val config =
        CaConfig("unused.pem", "unused.pem", None, Some(certPem))
      val ex = the[IllegalArgumentException] thrownBy CertificateService(
        config
      )
      ex.getMessage should include("Both")
      ex.getMessage should include("ORTHANC_CA_KEY")
      ex.getMessage should include("ORTHANC_CA_CERT")
    }

    "fail with descriptive message for malformed key PEM" in {
      val (_, certPem) = generateCaPemStrings()
      val config = CaConfig(
        "unused.pem",
        "unused.pem",
        Some("not-valid-pem"),
        Some(certPem)
      )
      val ex = the[IllegalStateException] thrownBy CertificateService(config)
      ex.getMessage should include("ORTHANC_CA_KEY")
    }

    "fail with descriptive message for malformed cert PEM" in {
      val (keyPem, _) = generateCaPemStrings()
      val config = CaConfig(
        "unused.pem",
        "unused.pem",
        Some(keyPem),
        Some("not-valid-pem")
      )
      val ex = the[IllegalStateException] thrownBy CertificateService(config)
      ex.getMessage should include("ORTHANC_CA_CERT")
    }
  }

  "CertificateService.buildGrpcSslContext" should {

    /** Extract the server certificate from an SSLContext by performing a
      * self-handshake and reading the peer cert from the SSLSession.
      */
    def extractServerCert(sslContext: SSLContext): X509Certificate =
      val serverEngine = sslContext.createSSLEngine()
      serverEngine.setUseClientMode(false)
      serverEngine.setNeedClientAuth(false) // skip client auth for this test

      // Build a client SSLContext that trusts everything
      val trustAllManager =
        new javax.net.ssl.X509TrustManager:
          def checkClientTrusted(
              certs: Array[X509Certificate],
              authType: String
          ): Unit = ()
          def checkServerTrusted(
              certs: Array[X509Certificate],
              authType: String
          ): Unit = ()
          def getAcceptedIssuers: Array[X509Certificate] = Array.empty

      val clientSslContext = SSLContext.getInstance("TLS")
      clientSslContext.init(null, Array(trustAllManager), null)
      val clientEngine = clientSslContext.createSSLEngine()
      clientEngine.setUseClientMode(true)

      // Perform the TLS handshake between client and server engines
      import java.nio.ByteBuffer
      val appBufSize = serverEngine.getSession.getApplicationBufferSize
      val netBufSize = serverEngine.getSession.getPacketBufferSize
      val clientOut = ByteBuffer.allocate(netBufSize)
      val serverOut = ByteBuffer.allocate(netBufSize)
      val clientIn = ByteBuffer.allocate(appBufSize)
      val serverIn = ByteBuffer.allocate(appBufSize)
      val empty = ByteBuffer.allocate(0)

      clientEngine.beginHandshake()
      serverEngine.beginHandshake()

      var done = false
      var iterations = 0
      while !done && iterations < 50 do
        iterations += 1
        import javax.net.ssl.SSLEngineResult.HandshakeStatus.*
        val clientStatus = clientEngine.getHandshakeStatus
        val serverStatus = serverEngine.getHandshakeStatus

        clientStatus match
          case NEED_WRAP =>
            clientOut.clear()
            clientEngine.wrap(empty, clientOut)
            clientOut.flip()
            serverEngine.unwrap(clientOut, serverIn)
          case NEED_UNWRAP => // handled when server wraps
          case NEED_TASK   =>
            var task = clientEngine.getDelegatedTask
            while task != null do
              task.run()
              task = clientEngine.getDelegatedTask
          case NOT_HANDSHAKING | FINISHED => ()

        val serverStatus2 = serverEngine.getHandshakeStatus
        serverStatus2 match
          case NEED_WRAP =>
            serverOut.clear()
            serverEngine.wrap(empty, serverOut)
            serverOut.flip()
            clientEngine.unwrap(serverOut, clientIn)
          case NEED_UNWRAP => // handled when client wraps
          case NEED_TASK   =>
            var task = serverEngine.getDelegatedTask
            while task != null do
              task.run()
              task = serverEngine.getDelegatedTask
          case NOT_HANDSHAKING | FINISHED => ()

        if clientEngine.getHandshakeStatus == NOT_HANDSHAKING
          && serverEngine.getHandshakeStatus == NOT_HANDSHAKING
        then done = true

      done shouldBe true

      val certs = clientEngine.getSession.getPeerCertificates
      certs should not be empty
      certs(0).asInstanceOf[X509Certificate]

    "return a valid SSLContext" in withCertService { service =>
      val ctx = service.buildGrpcSslContext("localhost")
      ctx shouldBe a[SSLContext]
    }

    "include SAN with the configured server name" in withCertService {
      service =>
        val ctx = service.buildGrpcSslContext("orthanc.laforge.works")
        val cert = extractServerCert(ctx)

        val sans = cert.getSubjectAlternativeNames
        sans should not be null
        // SAN type 2 = dNSName
        val dnsNames = sans.toArray
          .map(_.asInstanceOf[java.util.List[?]])
          .filter(_.get(0) == 2)
          .map(_.get(1).toString)
        dnsNames should contain("orthanc.laforge.works")
    }

    "strip surrounding quotes from server name" in withCertService { service =>
      val ctx = service.buildGrpcSslContext("\"orthanc.laforge.works\"")
      val cert = extractServerCert(ctx)
      val sans = cert.getSubjectAlternativeNames
      val dnsNames = sans.toArray
        .map(_.asInstanceOf[java.util.List[?]])
        .filter(_.get(0) == 2)
        .map(_.get(1).toString)
      dnsNames should contain("orthanc.laforge.works")
      dnsNames should not contain "\"orthanc.laforge.works\""
    }

    "trim whitespace from server name" in withCertService { service =>
      val ctx = service.buildGrpcSslContext("  orthanc.laforge.works  ")
      val cert = extractServerCert(ctx)
      val sans = cert.getSubjectAlternativeNames
      val dnsNames = sans.toArray
        .map(_.asInstanceOf[java.util.List[?]])
        .filter(_.get(0) == 2)
        .map(_.get(1).toString)
      dnsNames should contain("orthanc.laforge.works")
    }

    "issue server cert signed by the CA" in withCertService { service =>
      val ctx = service.buildGrpcSslContext("localhost")
      val cert = extractServerCert(ctx)
      val result =
        service.issueCertificate(UUID.randomUUID(), UUID.randomUUID())
      val cf = CertificateFactory.getInstance("X.509")
      val caCert = cf
        .generateCertificate(new ByteArrayInputStream(result.caCertPem))
        .asInstanceOf[X509Certificate]
      noException should be thrownBy cert.verify(caCert.getPublicKey)
    }

    "set extendedKeyUsage to serverAuth" in withCertService { service =>
      val ctx = service.buildGrpcSslContext("localhost")
      val cert = extractServerCert(ctx)
      // OID 1.3.6.1.5.5.7.3.1 = id-kp-serverAuth
      cert.getExtendedKeyUsage should contain("1.3.6.1.5.5.7.3.1")
    }

    "set basicConstraints CA:FALSE" in withCertService { service =>
      val ctx = service.buildGrpcSslContext("localhost")
      val cert = extractServerCert(ctx)
      cert.getBasicConstraints shouldBe -1 // -1 means not a CA
    }
  }

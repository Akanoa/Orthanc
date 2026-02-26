package com.orthanc.controlplane.grpc

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.X509v3CertificateBuilder
import org.bouncycastle.cert.jcajce.{JcaX509CertificateConverter, JcaX509v3CertificateBuilder}
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.math.BigInteger
import java.security.cert.X509Certificate
import java.security.{KeyPairGenerator, Security}
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.{Date, UUID}

class PeerCertificateExtractorSpec extends AnyWordSpec with Matchers:

  Security.addProvider(new BouncyCastleProvider())

  /** Create a self-signed X509 certificate with the given subject DN. */
  private def createCert(subjectDN: String): X509Certificate =
    val keyPairGen = KeyPairGenerator.getInstance("EC", "BC")
    keyPairGen.initialize(256)
    val keyPair = keyPairGen.generateKeyPair()
    val now = Instant.now()
    val notBefore = Date.from(now)
    val notAfter = Date.from(now.plus(1, ChronoUnit.DAYS))

    val builder = new JcaX509v3CertificateBuilder(
      new X500Name(subjectDN),
      BigInteger.ONE,
      notBefore,
      notAfter,
      new X500Name(subjectDN),
      keyPair.getPublic
    )

    val signer = new JcaContentSignerBuilder("SHA256withECDSA")
      .setProvider("BC")
      .build(keyPair.getPrivate)
    new JcaX509CertificateConverter()
      .setProvider("BC")
      .getCertificate(builder.build(signer))

  "PeerCertificateExtractor.parseDN" should {

    "parse a valid RFC 2253 DN string" in {
      val dn = "CN=node-11111111-1111-1111-1111-111111111111,OU=project-22222222-2222-2222-2222-222222222222,O=orthanc"
      val fields = PeerCertificateExtractor.parseDN(dn)
      fields("CN") shouldBe "node-11111111-1111-1111-1111-111111111111"
      fields("OU") shouldBe "project-22222222-2222-2222-2222-222222222222"
      fields("O") shouldBe "orthanc"
    }

    "handle spaces after commas" in {
      val dn = "CN=node-11111111-1111-1111-1111-111111111111, OU=project-22222222-2222-2222-2222-222222222222, O=orthanc"
      val fields = PeerCertificateExtractor.parseDN(dn)
      fields("CN") shouldBe "node-11111111-1111-1111-1111-111111111111"
      fields("OU") shouldBe "project-22222222-2222-2222-2222-222222222222"
    }

    "return empty map for empty string" in {
      PeerCertificateExtractor.parseDN("") shouldBe empty
    }

    "be case-insensitive on field names" in {
      val dn = "cn=node-11111111-1111-1111-1111-111111111111,ou=project-22222222-2222-2222-2222-222222222222"
      val fields = PeerCertificateExtractor.parseDN(dn)
      fields("CN") shouldBe "node-11111111-1111-1111-1111-111111111111"
      fields("OU") shouldBe "project-22222222-2222-2222-2222-222222222222"
    }
  }

  "PeerCertificateExtractor.parseIdentityFromCert" should {

    "extract nodeId and projectId from a valid certificate" in {
      val nodeId = UUID.randomUUID()
      val projectId = UUID.randomUUID()
      val cert = createCert(s"CN=node-$nodeId, OU=project-$projectId, O=orthanc")
      val result = PeerCertificateExtractor.parseIdentityFromCert(cert)
      result shouldBe defined
      result.get.nodeId shouldBe nodeId
      result.get.projectId shouldBe projectId
    }

    "return None for CN without node- prefix" in {
      val cert = createCert(s"CN=invalid-${UUID.randomUUID()}, OU=project-${UUID.randomUUID()}, O=orthanc")
      PeerCertificateExtractor.parseIdentityFromCert(cert) shouldBe None
    }

    "return None for OU without project- prefix" in {
      val cert = createCert(s"CN=node-${UUID.randomUUID()}, OU=invalid-${UUID.randomUUID()}, O=orthanc")
      PeerCertificateExtractor.parseIdentityFromCert(cert) shouldBe None
    }

    "return None for missing OU" in {
      val cert = createCert(s"CN=node-${UUID.randomUUID()}, O=orthanc")
      PeerCertificateExtractor.parseIdentityFromCert(cert) shouldBe None
    }

    "return None for invalid UUID in CN" in {
      val cert = createCert(s"CN=node-not-a-uuid, OU=project-${UUID.randomUUID()}, O=orthanc")
      PeerCertificateExtractor.parseIdentityFromCert(cert) shouldBe None
    }

    "return None for invalid UUID in OU" in {
      val cert = createCert(s"CN=node-${UUID.randomUUID()}, OU=project-not-a-uuid, O=orthanc")
      PeerCertificateExtractor.parseIdentityFromCert(cert) shouldBe None
    }

    "return None for server-style cert (no node/project fields)" in {
      val cert = createCert("CN=orthanc-grpc-server, O=orthanc")
      PeerCertificateExtractor.parseIdentityFromCert(cert) shouldBe None
    }
  }

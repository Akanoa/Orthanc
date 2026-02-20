package com.orthanc.controlplane.service

import java.security.SecureRandom
import java.util.Base64

/** CLI entry point to generate a random AES-256 encryption key for development/CI.
  *
  * Prints a Base64-encoded 256-bit key to stdout. Use it to set the env var:
  * {{{
  * export ORTHANC_ENCRYPTION_KEY="$(cd control-plane && sbt -error 'runMain com.orthanc.controlplane.service.GenerateEncryptionKey')"
  * }}}
  */
object GenerateEncryptionKey:
  def main(args: Array[String]): Unit =
    val key = new Array[Byte](32)
    new SecureRandom().nextBytes(key)
    println(Base64.getEncoder.encodeToString(key))

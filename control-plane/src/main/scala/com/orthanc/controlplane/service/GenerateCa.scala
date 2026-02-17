package com.orthanc.controlplane.service

/** CLI entry point to generate a self-signed CA key pair for development/CI.
  *
  * Writes ca-key.pem and ca-cert.pem to the specified paths (or current
  * directory by default). Use `cat` to read the files into env vars:
  * {{{
  * export ORTHANC_CA_KEY="$(cat ca-key.pem)"
  * export ORTHANC_CA_CERT="$(cat ca-cert.pem)"
  * }}}
  */
object GenerateCa:
  def main(args: Array[String]): Unit =
    val keyPath = if args.length > 0 then args(0) else "./ca-key.pem"
    val certPath = if args.length > 1 then args(1) else "./ca-cert.pem"
    println(s"Generating self-signed CA: key=$keyPath cert=$certPath")
    CertificateService.generateSelfSignedCa(keyPath, certPath)
    println("Done.")

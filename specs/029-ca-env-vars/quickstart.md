# Quickstart: CA Credentials via Environment Variables

## Using Inline PEM Content (new)

Set the CA private key and certificate directly as environment variables:

```bash
export ORTHANC_CA_KEY="-----BEGIN EC PRIVATE KEY-----
MHQCAQEEIKx...
-----END EC PRIVATE KEY-----"

export ORTHANC_CA_CERT="-----BEGIN CERTIFICATE-----
MIICDzCCAbW...
-----END CERTIFICATE-----"
```

Then start the control plane normally. No CA files on disk are needed.

### Platforms that escape newlines

Some deployment platforms store env vars with literal `\n` instead of actual newlines. This is handled automatically:

```bash
export ORTHANC_CA_KEY="-----BEGIN EC PRIVATE KEY-----\nMHQCAQEEIKx...\n-----END EC PRIVATE KEY-----"
```

## Using File Paths (existing, unchanged)

```bash
export ORTHANC_CA_KEY_PATH="/path/to/ca-key.pem"
export ORTHANC_CA_CERT_PATH="/path/to/ca-cert.pem"
```

Or use the defaults (`./ca-key.pem`, `./ca-cert.pem`) without setting any env vars.

## Precedence

1. `ORTHANC_CA_KEY` + `ORTHANC_CA_CERT` (inline PEM) -- highest priority
2. `ORTHANC_CA_KEY_PATH` + `ORTHANC_CA_CERT_PATH` (file paths)
3. Default paths (`./ca-key.pem`, `./ca-cert.pem`) -- lowest priority

## Generating a CA for Development

```bash
cd control-plane
sbt "runMain com.orthanc.controlplane.service.GenerateCa"
# Creates ./ca-key.pem and ./ca-cert.pem
```

To export the generated CA as env vars:

```bash
export ORTHANC_CA_KEY="$(cat ca-key.pem)"
export ORTHANC_CA_CERT="$(cat ca-cert.pem)"
```

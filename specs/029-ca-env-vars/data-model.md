# Data Model: CA Credentials via Environment Variables

## Configuration Model Changes

### CaConfig (modified)

The existing `CaConfig` case class is extended with optional inline PEM fields.

| Field | Type | Source | Description |
|-------|------|--------|-------------|
| `keyPath` | String | `ORTHANC_CA_KEY_PATH` or default `./ca-key.pem` | File path to CA private key (existing) |
| `certPath` | String | `ORTHANC_CA_CERT_PATH` or default `./ca-cert.pem` | File path to CA certificate (existing) |
| `keyPem` | Option[String] | `ORTHANC_CA_KEY` | Inline PEM-armored CA private key (new) |
| `certPem` | Option[String] | `ORTHANC_CA_CERT` | Inline PEM-armored CA certificate (new) |

### Resolution Order

```
if keyPem.isDefined && certPem.isDefined:
  → parse inline PEM content directly
else if only one of keyPem/certPem is defined:
  → fail with error "both ORTHANC_CA_KEY and ORTHANC_CA_CERT must be set"
else:
  → read from keyPath / certPath files (existing behavior)
```

## No Database Changes

This feature does not modify any database tables, migrations, or persistent state. It is purely a configuration-layer change.

## No API Changes

No REST or gRPC endpoints are added, modified, or removed. The OpenAPI specification is unchanged.

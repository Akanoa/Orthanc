use serde::{Deserialize, Serialize};
use serde_json::Value;

/// Structured validation error returned to the AI when tool call arguments
/// fail JSON Schema validation. Format per ADR-0026 Section 3.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ValidationError {
    pub error: String,
    pub capability: String,
    pub violations: Vec<Violation>,
    pub expected_schema: Value,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Violation {
    pub path: String,
    pub message: String,
}

impl super::CapabilityRegistry {
    /// Validate tool call arguments against the capability's pre-compiled schema.
    /// Returns `Ok(())` if valid, `Err(ValidationError)` with structured violations if not.
    pub fn validate_args(&self, name: &str, args: &Value) -> Result<(), ValidationError> {
        let validator = self.validators.get(name).ok_or_else(|| ValidationError {
            error: "schema_validation_failed".to_string(),
            capability: name.to_string(),
            violations: vec![Violation {
                path: "$".to_string(),
                message: format!("unknown capability '{}'", name),
            }],
            expected_schema: Value::Null,
        })?;

        let schema = self
            .capabilities
            .get(name)
            .map(|c| c.input_schema())
            .unwrap_or(Value::Null);

        let errors: Vec<Violation> = validator
            .iter_errors(args)
            .map(|e| {
                let instance_path = e.instance_path().to_string();
                let path = if instance_path.is_empty() {
                    "$".to_string()
                } else {
                    // Convert JSON pointer /foo/bar to $.foo.bar
                    let dotted = instance_path.replace('/', ".");
                    format!("${}", dotted)
                };
                Violation {
                    path,
                    message: e.to_string(),
                }
            })
            .collect();

        if errors.is_empty() {
            Ok(())
        } else {
            Err(ValidationError {
                error: "schema_validation_failed".to_string(),
                capability: name.to_string(),
                violations: errors,
                expected_schema: schema,
            })
        }
    }
}

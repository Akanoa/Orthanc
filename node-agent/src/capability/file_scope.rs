use glob::Pattern;
use std::fmt;

/// Defines which file paths an agent may modify.
/// Deny rules override allow rules when a path matches both.
/// Empty scope (no allowed, no denied) = full access.
pub struct FileScope {
    allowed_patterns: Vec<Pattern>,
    denied_patterns: Vec<Pattern>,
}

/// Error returned when a file path violates the scope.
#[derive(Debug)]
pub struct FileScopeViolation {
    pub path: String,
    pub reason: String,
}

impl fmt::Display for FileScopeViolation {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(
            f,
            "file scope violation for '{}': {}",
            self.path, self.reason
        )
    }
}

impl FileScope {
    /// Create a new FileScope from glob pattern strings.
    /// Invalid patterns are silently skipped (logged at debug level).
    pub fn new(allowed_paths: &[String], denied_paths: &[String]) -> Self {
        let opts = glob::MatchOptions {
            case_sensitive: true,
            require_literal_separator: false,
            require_literal_leading_dot: false,
        };
        let _ = opts; // options used in is_allowed

        let allowed_patterns = allowed_paths
            .iter()
            .filter_map(|p| {
                Pattern::new(p)
                    .map_err(|e| {
                        tracing::debug!(pattern = %p, error = %e, "invalid allowed_path glob pattern, skipping");
                    })
                    .ok()
            })
            .collect();

        let denied_patterns = denied_paths
            .iter()
            .filter_map(|p| {
                Pattern::new(p)
                    .map_err(|e| {
                        tracing::debug!(pattern = %p, error = %e, "invalid denied_path glob pattern, skipping");
                    })
                    .ok()
            })
            .collect();

        Self {
            allowed_patterns,
            denied_patterns,
        }
    }

    /// Check if a single path is allowed by this scope.
    pub fn is_allowed(&self, path: &str) -> bool {
        let opts = glob::MatchOptions {
            case_sensitive: true,
            require_literal_separator: false,
            require_literal_leading_dot: false,
        };

        // 1. Denied overrides: if any denied pattern matches → DENIED
        for pattern in &self.denied_patterns {
            if pattern.matches_with(path, opts) {
                return false;
            }
        }

        // 2. If no allowed patterns → full access (empty scope = no restrictions)
        if self.allowed_patterns.is_empty() {
            return true;
        }

        // 3. If any allowed pattern matches → ALLOWED
        for pattern in &self.allowed_patterns {
            if pattern.matches_with(path, opts) {
                return true;
            }
        }

        // 4. No match → DENIED
        false
    }

    /// Validate all paths against this scope. Fails on the first violation (fail-closed).
    pub fn validate_all(&self, paths: &[String]) -> Result<(), FileScopeViolation> {
        for path in paths {
            if !self.is_allowed(path) {
                return Err(FileScopeViolation {
                    path: path.clone(),
                    reason: "path is outside the allowed file scope".to_string(),
                });
            }
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn empty_scope_allows_all() {
        let scope = FileScope::new(&[], &[]);
        assert!(scope.is_allowed("anything/goes/here.rs"));
        assert!(scope.is_allowed("src/main.rs"));
        assert!(scope.is_allowed(".env"));
    }

    #[test]
    fn allowed_paths_restrict_access() {
        let scope = FileScope::new(&["src/frontend/**".to_string()], &[]);
        assert!(scope.is_allowed("src/frontend/index.html"));
        assert!(scope.is_allowed("src/frontend/components/app.js"));
        assert!(!scope.is_allowed("src/backend/server.py"));
        assert!(!scope.is_allowed("README.md"));
    }

    #[test]
    fn denied_overrides_allowed() {
        let scope = FileScope::new(
            &["src/**".to_string()],
            &["**/*.env".to_string(), "**/secrets/**".to_string()],
        );
        assert!(scope.is_allowed("src/main.rs"));
        assert!(!scope.is_allowed("src/.env"));
        assert!(!scope.is_allowed("src/secrets/key.pem"));
        assert!(!scope.is_allowed("src/config/secrets/db.yml"));
    }

    #[test]
    fn exact_match() {
        let scope = FileScope::new(&["README.md".to_string()], &[]);
        assert!(scope.is_allowed("README.md"));
        assert!(!scope.is_allowed("readme.md")); // case sensitive
        assert!(!scope.is_allowed("docs/README.md"));
    }

    #[test]
    fn glob_double_star_match() {
        let scope = FileScope::new(&["**/test_*.py".to_string()], &[]);
        assert!(scope.is_allowed("test_main.py"));
        assert!(scope.is_allowed("tests/test_main.py"));
        assert!(scope.is_allowed("a/b/c/test_utils.py"));
        assert!(!scope.is_allowed("main.py"));
    }

    #[test]
    fn no_match_returns_denied() {
        let scope = FileScope::new(&["src/**".to_string()], &[]);
        assert!(!scope.is_allowed("docs/readme.md"));
    }

    #[test]
    fn validate_all_fails_on_first_violation() {
        let scope = FileScope::new(&["src/**".to_string()], &[]);
        let paths = vec![
            "src/main.rs".to_string(),
            "docs/readme.md".to_string(), // violation
            "src/lib.rs".to_string(),
        ];
        let err = scope.validate_all(&paths).unwrap_err();
        assert_eq!(err.path, "docs/readme.md");
    }

    #[test]
    fn validate_all_succeeds_when_all_in_scope() {
        let scope = FileScope::new(&["src/**".to_string()], &[]);
        let paths = vec!["src/main.rs".to_string(), "src/lib.rs".to_string()];
        assert!(scope.validate_all(&paths).is_ok());
    }

    #[test]
    fn validate_all_empty_list_succeeds() {
        let scope = FileScope::new(&["src/**".to_string()], &[]);
        assert!(scope.validate_all(&[]).is_ok());
    }

    #[test]
    fn denied_only_scope() {
        // No allowed patterns + denied patterns = allow everything except denied
        let scope = FileScope::new(&[], &["**/*.secret".to_string()]);
        assert!(scope.is_allowed("src/main.rs"));
        assert!(!scope.is_allowed("config/db.secret"));
    }
}

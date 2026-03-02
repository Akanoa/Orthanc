// orthanc-askpass: GIT_ASKPASS helper for the orthanc credential broker.
//
// Git invokes this binary with a single argument (the prompt string).
// It extracts the URL and credential type, connects to the credential
// broker via IPC (Unix domain socket or Windows named pipe), and
// prints the credential to stdout.
//
// Intentionally synchronous — no async runtime.

fn main() {
    std::process::exit(match run() {
        Ok(()) => 0,
        Err(e) => {
            eprintln!("orthanc-askpass: {}", e);
            1
        }
    });
}

fn run() -> Result<(), String> {
    let prompt = std::env::args()
        .nth(1)
        .ok_or("no prompt argument provided by git")?;

    let (cred_type, url) = parse_git_prompt(&prompt)?;

    let socket_path = std::env::var("ORTHANC_CRED_SOCKET")
        .map_err(|_| "ORTHANC_CRED_SOCKET environment variable not set")?;

    let credential = request_credential(&socket_path, cred_type, &url)?;
    print!("{}", credential);
    Ok(())
}

/// Parse git's askpass prompt to extract the credential type and URL.
///
/// Git prompts look like:
/// - "Username for 'https://gitlab.com': "
/// - "Password for 'https://user@gitlab.com': "
fn parse_git_prompt(prompt: &str) -> Result<(&str, String), String> {
    let cred_type = if prompt.starts_with("Username") || prompt.starts_with("username") {
        "username"
    } else if prompt.starts_with("Password") || prompt.starts_with("password") {
        "password"
    } else {
        return Err(format!("unrecognized git prompt: {}", prompt));
    };

    // Extract URL from between single quotes
    let start = prompt
        .find('\'')
        .ok_or_else(|| format!("no URL found in prompt: {}", prompt))?;
    let end = prompt[start + 1..]
        .find('\'')
        .ok_or_else(|| format!("no closing quote in prompt: {}", prompt))?;
    let url = &prompt[start + 1..start + 1 + end];

    // Strip username@ from URL if present (Password prompts include it)
    let cleaned_url = if let Some(scheme_end) = url.find("://") {
        let after_scheme = &url[scheme_end + 3..];
        if let Some(at_pos) = after_scheme.find('@') {
            format!("{}{}", &url[..scheme_end + 3], &after_scheme[at_pos + 1..])
        } else {
            url.to_string()
        }
    } else {
        url.to_string()
    };

    Ok((cred_type, cleaned_url))
}

/// Connect to the credential broker and request a credential.
fn request_credential(socket_path: &str, cred_type: &str, url: &str) -> Result<String, String> {
    use std::io::{BufRead, BufReader, Write};

    let request = format!("{}\t{}\n", cred_type, url);

    #[cfg(unix)]
    let mut stream = {
        use std::os::unix::net::UnixStream;
        UnixStream::connect(socket_path).map_err(|e| {
            format!(
                "failed to connect to credential broker at {}: {}",
                socket_path, e
            )
        })?
    };

    #[cfg(windows)]
    let mut stream = {
        use std::fs::OpenOptions;
        OpenOptions::new()
            .read(true)
            .write(true)
            .open(socket_path)
            .map_err(|e| {
                format!(
                    "failed to connect to credential broker at {}: {}",
                    socket_path, e
                )
            })?
    };

    stream
        .write_all(request.as_bytes())
        .map_err(|e| format!("failed to send request to broker: {}", e))?;

    let mut reader = BufReader::new(&stream);
    let mut response = String::new();
    reader
        .read_line(&mut response)
        .map_err(|e| format!("failed to read response from broker: {}", e))?;

    let response = response.trim_end_matches('\n').trim_end_matches('\r');

    if response.starts_with("ERROR\t") {
        return Err(response[6..].to_string());
    }

    Ok(response.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parse_username_prompt() {
        let (cred_type, url) = parse_git_prompt("Username for 'https://gitlab.com': ").unwrap();
        assert_eq!(cred_type, "username");
        assert_eq!(url, "https://gitlab.com");
    }

    #[test]
    fn parse_password_prompt() {
        let (cred_type, url) =
            parse_git_prompt("Password for 'https://user@gitlab.com': ").unwrap();
        assert_eq!(cred_type, "password");
        assert_eq!(url, "https://gitlab.com");
    }

    #[test]
    fn parse_password_prompt_no_user() {
        let (cred_type, url) = parse_git_prompt("Password for 'https://gitlab.com': ").unwrap();
        assert_eq!(cred_type, "password");
        assert_eq!(url, "https://gitlab.com");
    }

    #[test]
    fn parse_unknown_prompt() {
        assert!(parse_git_prompt("Something else entirely").is_err());
    }

    // ── Non-regression: verify askpass extracts URLs that the broker can match ──

    #[test]
    fn parse_prompt_with_port() {
        let (cred_type, url) =
            parse_git_prompt("Username for 'https://gitlab.example.com:8443': ").unwrap();
        assert_eq!(cred_type, "username");
        assert_eq!(url, "https://gitlab.example.com:8443");
    }

    #[test]
    fn parse_password_strips_user_with_port() {
        let (cred_type, url) =
            parse_git_prompt("Password for 'https://deploy@gitlab.example.com:8443': ").unwrap();
        assert_eq!(cred_type, "password");
        assert_eq!(url, "https://gitlab.example.com:8443");
    }

    #[test]
    fn parse_prompt_host_only_no_trailing_slash() {
        // Git typically sends host-only without trailing slash
        let (_, url) = parse_git_prompt("Username for 'https://gitlab.com': ").unwrap();
        assert_eq!(url, "https://gitlab.com");
    }

    #[test]
    fn parse_prompt_lowercase_username() {
        // Some git versions use lowercase
        let (cred_type, url) =
            parse_git_prompt("username for 'https://gitlab.com': ").unwrap();
        assert_eq!(cred_type, "username");
        assert_eq!(url, "https://gitlab.com");
    }

    #[test]
    fn parse_prompt_lowercase_password() {
        let (cred_type, url) =
            parse_git_prompt("password for 'https://gitlab.com': ").unwrap();
        assert_eq!(cred_type, "password");
        assert_eq!(url, "https://gitlab.com");
    }
}

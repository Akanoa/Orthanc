//! Bounded output capture with truncation tracking and pipe draining.

use tokio::io::{AsyncRead, AsyncReadExt};

/// Result of a bounded output capture.
#[derive(Debug)]
pub struct BoundedOutput {
    /// Captured bytes (up to max_bytes).
    pub data: Vec<u8>,
    /// Whether the stream exceeded the limit and was truncated.
    pub truncated: bool,
}

/// Read up to `max_bytes` from `reader`, then drain any remaining data
/// to prevent the child process from blocking on a full pipe buffer.
///
/// Returns the captured data and whether truncation occurred.
pub async fn read_bounded<R: AsyncRead + Unpin>(
    mut reader: R,
    max_bytes: usize,
) -> std::io::Result<BoundedOutput> {
    let mut buf = Vec::with_capacity(max_bytes.min(65536));
    let mut total = 0usize;
    let mut tmp = [0u8; 8192];

    loop {
        let n = reader.read(&mut tmp).await?;
        if n == 0 {
            return Ok(BoundedOutput {
                data: buf,
                truncated: false,
            });
        }
        let remaining = max_bytes.saturating_sub(total);
        let to_keep = n.min(remaining);
        if to_keep > 0 {
            buf.extend_from_slice(&tmp[..to_keep]);
        }
        total += n;
        if total > max_bytes {
            // Drain remaining output to prevent blocking the child process.
            // If the pipe buffer fills and we stop reading, the child's write()
            // will block and it will never exit.
            let mut sink = tokio::io::sink();
            let _ = tokio::io::copy(&mut reader, &mut sink).await;
            return Ok(BoundedOutput {
                data: buf,
                truncated: true,
            });
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn small_output_within_limit() {
        let data = b"hello world";
        let cursor = std::io::Cursor::new(data.to_vec());
        let result = read_bounded(cursor, 1024).await.unwrap();
        assert_eq!(result.data, b"hello world");
        assert!(!result.truncated);
    }

    #[tokio::test]
    async fn output_exactly_at_limit() {
        let data = b"12345";
        let cursor = std::io::Cursor::new(data.to_vec());
        let result = read_bounded(cursor, 5).await.unwrap();
        assert_eq!(result.data, b"12345");
        // Exactly at limit — not truncated (we read everything)
        assert!(!result.truncated);
    }

    #[tokio::test]
    async fn output_exceeding_limit() {
        let data = vec![b'x'; 10000];
        let cursor = std::io::Cursor::new(data);
        let result = read_bounded(cursor, 100).await.unwrap();
        assert_eq!(result.data.len(), 100);
        assert!(result.truncated);
        assert!(result.data.iter().all(|&b| b == b'x'));
    }

    #[tokio::test]
    async fn empty_output() {
        let cursor = std::io::Cursor::new(Vec::<u8>::new());
        let result = read_bounded(cursor, 1024).await.unwrap();
        assert!(result.data.is_empty());
        assert!(!result.truncated);
    }
}

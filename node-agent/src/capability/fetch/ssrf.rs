use std::net::{IpAddr, Ipv4Addr, Ipv6Addr};

/// Check whether the given IP address is in a private, reserved, or otherwise
/// blocked range. Used for SSRF protection — we refuse to fetch URLs whose DNS
/// resolution lands in any of these ranges.
///
/// Blocked ranges:
/// - `127.0.0.0/8`     (IPv4 loopback)
/// - `::1`             (IPv6 loopback)
/// - `10.0.0.0/8`      (private class A)
/// - `172.16.0.0/12`   (private class B)
/// - `192.168.0.0/16`  (private class C)
/// - `169.254.0.0/16`  (link-local, includes cloud metadata 169.254.169.254)
/// - `fe80::/10`       (IPv6 link-local)
/// - `0.0.0.0/8`       (unspecified / "this" network)
/// - `::` / `::`       (IPv6 unspecified)
pub fn is_blocked_ip(ip: &IpAddr) -> bool {
    match ip {
        IpAddr::V4(v4) => is_blocked_ipv4(v4),
        IpAddr::V6(v6) => is_blocked_ipv6(v6),
    }
}

fn is_blocked_ipv4(ip: &Ipv4Addr) -> bool {
    ip.is_loopback()                     // 127.0.0.0/8
        || ip.is_private()               // 10/8, 172.16/12, 192.168/16
        || ip.is_link_local()            // 169.254.0.0/16
        || ip.is_unspecified()           // 0.0.0.0
        || ip.octets()[0] == 0           // 0.0.0.0/8 (entire "this" network)
        || ip.is_broadcast()             // 255.255.255.255
        || ip.is_documentation()         // 192.0.2.0/24, 198.51.100.0/24, 203.0.113.0/24
        || is_shared_address_space(ip)   // 100.64.0.0/10 (CGNAT)
        || is_benchmarking(ip) // 198.18.0.0/15
}

fn is_blocked_ipv6(ip: &Ipv6Addr) -> bool {
    ip.is_loopback()        // ::1
        || ip.is_unspecified()  // ::
        || is_ipv6_link_local(ip)
        || is_ipv6_unique_local(ip)
        // Also check IPv4-mapped IPv6 addresses (e.g., ::ffff:127.0.0.1)
        || ip.to_ipv4_mapped().is_some_and(|v4| is_blocked_ipv4(&v4))
}

/// fe80::/10
fn is_ipv6_link_local(ip: &Ipv6Addr) -> bool {
    (ip.segments()[0] & 0xffc0) == 0xfe80
}

/// fc00::/7
fn is_ipv6_unique_local(ip: &Ipv6Addr) -> bool {
    (ip.segments()[0] & 0xfe00) == 0xfc00
}

/// 100.64.0.0/10 (Carrier-Grade NAT / shared address space, RFC 6598)
fn is_shared_address_space(ip: &Ipv4Addr) -> bool {
    let o = ip.octets();
    o[0] == 100 && (o[1] & 0xc0) == 64
}

/// 198.18.0.0/15 (benchmarking, RFC 2544)
fn is_benchmarking(ip: &Ipv4Addr) -> bool {
    let o = ip.octets();
    o[0] == 198 && (o[1] & 0xfe) == 18
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_loopback_v4_blocked() {
        assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(127, 0, 0, 1))));
        assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(127, 0, 0, 2))));
        assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(
            127, 255, 255, 255
        ))));
    }

    #[test]
    fn test_loopback_v6_blocked() {
        assert!(is_blocked_ip(&IpAddr::V6(Ipv6Addr::LOCALHOST)));
    }

    #[test]
    fn test_private_class_a_blocked() {
        assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(10, 0, 0, 1))));
        assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(10, 255, 255, 255))));
    }

    #[test]
    fn test_private_class_b_blocked() {
        assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(172, 16, 0, 1))));
        assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(172, 31, 255, 255))));
        // 172.32.x.x is NOT private
        assert!(!is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(172, 32, 0, 1))));
    }

    #[test]
    fn test_private_class_c_blocked() {
        assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(192, 168, 0, 1))));
        assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(
            192, 168, 255, 255
        ))));
    }

    #[test]
    fn test_link_local_v4_blocked() {
        assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(169, 254, 0, 1))));
        assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(
            169, 254, 169, 254
        ))));
    }

    #[test]
    fn test_cloud_metadata_blocked() {
        // AWS/GCP/Azure metadata endpoint
        assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(
            169, 254, 169, 254
        ))));
    }

    #[test]
    fn test_unspecified_blocked() {
        assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::UNSPECIFIED)));
        assert!(is_blocked_ip(&IpAddr::V6(Ipv6Addr::UNSPECIFIED)));
        // 0.x.x.x ("this" network)
        assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(0, 1, 2, 3))));
    }

    #[test]
    fn test_ipv6_link_local_blocked() {
        let ll: Ipv6Addr = "fe80::1".parse().unwrap();
        assert!(is_blocked_ip(&IpAddr::V6(ll)));
    }

    #[test]
    fn test_ipv6_unique_local_blocked() {
        let ula: Ipv6Addr = "fd00::1".parse().unwrap();
        assert!(is_blocked_ip(&IpAddr::V6(ula)));
    }

    #[test]
    fn test_ipv4_mapped_v6_blocked() {
        // ::ffff:127.0.0.1 → should be blocked
        let mapped: Ipv6Addr = "::ffff:127.0.0.1".parse().unwrap();
        assert!(is_blocked_ip(&IpAddr::V6(mapped)));
        // ::ffff:10.0.0.1 → should be blocked
        let mapped_priv: Ipv6Addr = "::ffff:10.0.0.1".parse().unwrap();
        assert!(is_blocked_ip(&IpAddr::V6(mapped_priv)));
    }

    #[test]
    fn test_public_ips_allowed() {
        assert!(!is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(8, 8, 8, 8))));
        assert!(!is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(93, 184, 216, 34))));
        assert!(!is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(1, 1, 1, 1))));
        let public_v6: Ipv6Addr = "2606:4700:4700::1111".parse().unwrap();
        assert!(!is_blocked_ip(&IpAddr::V6(public_v6)));
    }
}

//! Unit tests for heartbeat directive processing and backoff.

use std::collections::HashSet;

use orthanc_agent::heartbeat::{backoff_duration, process_directives, HeartbeatAction};
use orthanc_agent::proto::observability::{Directive, DirectiveType, HeartbeatResponse};

fn response_with_directives(directives: Vec<Directive>) -> HeartbeatResponse {
    HeartbeatResponse {
        acknowledged: true,
        directives,
    }
}

fn directive(dtype: DirectiveType, id: &str, reason: &str) -> Directive {
    Directive {
        r#type: dtype as i32,
        reason: reason.into(),
        directive_id: id.into(),
        target_task_id: String::new(),
    }
}

// --- process_directives ---

#[test]
fn empty_directives_returns_continue() {
    let resp = response_with_directives(vec![]);
    let mut seen = HashSet::new();
    assert_eq!(
        process_directives(&resp, &mut seen),
        HeartbeatAction::Continue
    );
}

#[test]
fn drain_node_returns_shutdown() {
    let resp = response_with_directives(vec![directive(
        DirectiveType::DirectiveDrainNode,
        "d1",
        "maintenance",
    )]);
    let mut seen = HashSet::new();
    assert_eq!(
        process_directives(&resp, &mut seen),
        HeartbeatAction::Shutdown
    );
}

#[test]
fn unenroll_project_returns_unenroll() {
    let resp = response_with_directives(vec![directive(
        DirectiveType::DirectiveUnenrollProject,
        "d2",
        "removed",
    )]);
    let mut seen = HashSet::new();
    assert_eq!(
        process_directives(&resp, &mut seen),
        HeartbeatAction::Unenroll
    );
}

#[test]
fn cancel_task_returns_continue() {
    let resp = response_with_directives(vec![directive(
        DirectiveType::DirectiveCancelTask,
        "d3",
        "timeout",
    )]);
    let mut seen = HashSet::new();
    assert_eq!(
        process_directives(&resp, &mut seen),
        HeartbeatAction::Continue
    );
}

#[test]
fn drain_takes_priority_over_unenroll() {
    let resp = response_with_directives(vec![
        directive(DirectiveType::DirectiveUnenrollProject, "d1", "removed"),
        directive(DirectiveType::DirectiveDrainNode, "d2", "maintenance"),
    ]);
    let mut seen = HashSet::new();
    assert_eq!(
        process_directives(&resp, &mut seen),
        HeartbeatAction::Shutdown
    );
}

#[test]
fn duplicate_directive_ids_ignored() {
    let mut seen = HashSet::new();

    // First call — processes the directive
    let resp1 = response_with_directives(vec![directive(
        DirectiveType::DirectiveDrainNode,
        "d1",
        "maintenance",
    )]);
    assert_eq!(
        process_directives(&resp1, &mut seen),
        HeartbeatAction::Shutdown
    );
    assert!(seen.contains("d1"));

    // Second call with same directive_id — should be ignored
    let resp2 = response_with_directives(vec![directive(
        DirectiveType::DirectiveDrainNode,
        "d1",
        "maintenance",
    )]);
    assert_eq!(
        process_directives(&resp2, &mut seen),
        HeartbeatAction::Continue
    );
}

#[test]
fn empty_directive_id_not_deduplicated() {
    let mut seen = HashSet::new();

    let resp = response_with_directives(vec![
        directive(DirectiveType::DirectiveCancelTask, "", "first"),
        directive(DirectiveType::DirectiveCancelTask, "", "second"),
    ]);

    // Both should be processed (empty IDs are not deduplicated)
    process_directives(&resp, &mut seen);
    // Empty strings should not be in the seen set
    assert!(!seen.contains(""));
}

#[test]
fn decommission_confirmed_returns_decommissioned() {
    let resp = response_with_directives(vec![directive(
        DirectiveType::DirectiveDecommissionConfirmed,
        "d4",
        "fully drained",
    )]);
    let mut seen = HashSet::new();
    assert_eq!(
        process_directives(&resp, &mut seen),
        HeartbeatAction::Decommissioned
    );
}

#[test]
fn decommission_takes_priority_over_unenroll() {
    let resp = response_with_directives(vec![
        directive(DirectiveType::DirectiveUnenrollProject, "d1", "removed"),
        directive(
            DirectiveType::DirectiveDecommissionConfirmed,
            "d2",
            "fully drained",
        ),
    ]);
    let mut seen = HashSet::new();
    assert_eq!(
        process_directives(&resp, &mut seen),
        HeartbeatAction::Decommissioned
    );
}

#[test]
fn drain_takes_priority_over_decommission() {
    let resp = response_with_directives(vec![
        directive(
            DirectiveType::DirectiveDecommissionConfirmed,
            "d1",
            "fully drained",
        ),
        directive(DirectiveType::DirectiveDrainNode, "d2", "maintenance"),
    ]);
    let mut seen = HashSet::new();
    assert_eq!(
        process_directives(&resp, &mut seen),
        HeartbeatAction::Shutdown
    );
}

#[test]
fn unenroll_still_returns_unenroll() {
    // Non-regression: DIRECTIVE_UNENROLL_PROJECT still returns Unenroll
    let resp = response_with_directives(vec![directive(
        DirectiveType::DirectiveUnenrollProject,
        "d5",
        "removed from project",
    )]);
    let mut seen = HashSet::new();
    assert_eq!(
        process_directives(&resp, &mut seen),
        HeartbeatAction::Unenroll
    );
}

// --- backoff_duration ---

#[test]
fn backoff_exponential_growth() {
    // Base durations (ignoring jitter): 1s, 2s, 4s, 8s, 16s, 32s, 60s (capped)
    let d0 = backoff_duration(0);
    let d1 = backoff_duration(1);
    let d2 = backoff_duration(2);
    let d3 = backoff_duration(3);
    let d4 = backoff_duration(4);
    let d5 = backoff_duration(5);

    // With ±20% jitter, the values should be within range
    assert!(
        d0.as_millis() >= 800 && d0.as_millis() <= 1200,
        "d0={:?}",
        d0
    );
    assert!(
        d1.as_millis() >= 1600 && d1.as_millis() <= 2400,
        "d1={:?}",
        d1
    );
    assert!(
        d2.as_millis() >= 3200 && d2.as_millis() <= 4800,
        "d2={:?}",
        d2
    );
    assert!(
        d3.as_millis() >= 6400 && d3.as_millis() <= 9600,
        "d3={:?}",
        d3
    );
    assert!(
        d4.as_millis() >= 12800 && d4.as_millis() <= 19200,
        "d4={:?}",
        d4
    );
    assert!(
        d5.as_millis() >= 25600 && d5.as_millis() <= 38400,
        "d5={:?}",
        d5
    );
}

#[test]
fn backoff_capped_at_60s() {
    let d6 = backoff_duration(6);
    let d7 = backoff_duration(7);
    let d10 = backoff_duration(10);
    let d100 = backoff_duration(100);

    // All should be within 60s ± 20% = 48s-72s
    for (label, d) in [("d6", d6), ("d7", d7), ("d10", d10), ("d100", d100)] {
        assert!(
            d.as_millis() >= 48_000 && d.as_millis() <= 72_000,
            "{label}={d:?} should be capped near 60s"
        );
    }
}

#[test]
fn backoff_minimum_100ms() {
    // Even at retry 0 with negative jitter, should be at least 100ms
    let d = backoff_duration(0);
    assert!(d.as_millis() >= 100, "minimum should be 100ms, got {:?}", d);
}

use std::process::Command;

fn main() -> Result<(), Box<dyn std::error::Error>> {
    tonic_prost_build::configure()
        .build_server(false)
        .type_attribute(
            "orthanc.uruk.v1.ControlPlaneChatEvent.event",
            "#[allow(clippy::large_enum_variant)]",
        )
        .compile_protos(
            &[
                "../proto/orthanc/enrollment/v1/node_enrollment.proto",
                "../proto/orthanc/uruk/v1/uruk_observability.proto",
                "../proto/orthanc/uruk/v1/uruk_chat.proto",
                "../proto/orthanc/git/v1/git_operations.proto",
            ],
            &["../proto"],
        )?;

    // Embed git commit SHA (short) as a compile-time constant.
    let git_sha = Command::new("git")
        .args(["rev-parse", "--short", "HEAD"])
        .output()
        .ok()
        .and_then(|o| {
            if o.status.success() {
                String::from_utf8(o.stdout).ok()
            } else {
                None
            }
        })
        .map(|s| s.trim().to_string())
        .unwrap_or_else(|| "unknown".to_string());

    println!("cargo:rustc-env=GIT_SHA_SHORT={}", git_sha);
    // Rebuild when HEAD changes (new commit).
    println!("cargo:rerun-if-changed=../.git/HEAD");
    println!("cargo:rerun-if-changed=../.git/refs/");

    Ok(())
}

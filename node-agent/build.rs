fn main() -> Result<(), Box<dyn std::error::Error>> {
    tonic_prost_build::configure()
        .build_server(false)
        .compile_protos(
            &[
                "../proto/orthanc/enrollment/v1/node_enrollment.proto",
                "../proto/orthanc/uruk/v1/uruk_observability.proto",
                "../proto/orthanc/uruk/v1/uruk_chat.proto",
            ],
            &["../proto"],
        )?;
    Ok(())
}

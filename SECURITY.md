# Security

Report a vulnerability, or private data you found in this repository, through "Report a vulnerability" on the Security tab. Do not open a public issue and do not repeat the data.

- The app has no network permission and reports to nobody. ONNX Runtime's telemetry provider is removed in the manifest.
- Records are not encrypted by the app. Use the device's own lock and encryption.
- An export holds exact positions, photos and voices. Treat the folder as private.

Only the newest release receives fixes. Release builds are signed in a separate job that runs no build code, and carry a build attestation.

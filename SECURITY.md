# Security

Report a vulnerability, or private data you found in this repository, through "Report a vulnerability" on the Security tab. Do not open a public issue and do not repeat the data.

- The app reports to nobody. ONNX Runtime's telemetry provider is removed in the manifest.
- It contacts GitHub only when the owner presses a button under Updates, over HTTPS, with no identifier. GitHub sees the IP address, as with any visit. Only `update/GitHub.kt` may use the network, which a test checks, and `res/xml/network.xml` trusts no other server, which also holds for libraries in Java and Kotlin.
- An update is installed only if its size, SHA-256, app id, version and signing key are right, and never an older version. Android checks the key again and asks the owner.
- Records are not encrypted by the app. Use the device's own lock and encryption.
- An export holds exact positions, photos and voices. Treat the folder as private.

Only the newest release receives fixes. Release builds are signed in a separate job that runs no build code, and carry a build attestation.

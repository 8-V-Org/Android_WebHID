# Contributing to WebHID Bridge

Thank you for contributing to **WebHID Bridge**!

## Development Setup
- **JDK:** 17
- **Android SDK:** `compileSdk = 36`, `targetSdk = 36`, `minSdk = 29`
- **Build & Test:**
  ```bash
  ./gradlew testDebugUnitTest assembleDebug
  ```

## Pull Request Guidelines
1. Fork the repository and create a feature branch from `main`.
2. Add or update unit tests under `app/src/test/kotlin/org/eightv/webhid/` for any HID descriptor, filter-matching, or bridge logic changes.
3. Ensure `./gradlew testDebugUnitTest assembleDebug` passes cleanly.
4. Never include keystores (`*.jks`), `keystore.properties`, or service-account credentials in commits.

## Agent-Assisted Fixes
Maintainers can trigger the self-contained Gemini CLI workflow by applying the `agent-fix` label to an issue or commenting `@gemini-cli` on an issue. The agent always opens a **Draft PR** for human review and never pushes directly to `main`.

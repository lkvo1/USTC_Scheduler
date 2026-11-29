# Repository Guidelines

## Project structure

USTC Scheduler is a native Android app that turns notifications, campus data, and mail into tasks and reminders.

- `app/src/main/` holds Kotlin features, Java platform components, and Android resources in `res/`. Shared Compose components, themes, and icons live in `core/designsystem/`.
- `core/rules/` contains the Java date parser and daily planner. The JVM modules `core/campus/`, `core/mail/`, `core/triage/`, and `core/update/` handle campus services, email, task recognition, and updates.
- `fixture/` is a companion app that sends synthetic notifications for device checks. `tools/update-publisher/` packages and verifies releases.

## Build and run locally

Use JDK 17, Android SDK Platform 35, and Build Tools 35.0.0. Set `sdk.dir` in the untracked `local.properties`. On Windows, use an ASCII-only checkout path and replace `./gradlew` with `.\gradlew.bat` in PowerShell.

- `./gradlew :app:assembleDebug :fixture:assembleDebug` builds both debug APKs.
- `./gradlew :app:installDebug` installs the app on a connected device or emulator. Launch it with `adb shell am start -n cn.edu.ustc.scheduler/.MainActivity`.
- `./gradlew :app:lintDebug` runs Android Lint and fails on errors.

## Coding style and naming

Follow official Kotlin style and use four-space indentation. Use PascalCase for classes and composables, and camelCase for methods and properties. Place new UI in Kotlin under `cn.edu.ustc.scheduler.feature.<feature>`. Follow the existing `HomeScreen` and `HomeEmbed` pattern for a stateless screen and its Java entry point. Write UI copy, project documentation, and development logs in Chinese. Use English for code comments.

## Testing

Place JUnit 4 tests in the owning module’s `src/test/`, mirror the production package, and name classes `*Test`. Use local fake servers for network flows. Gradle defines no minimum coverage percentage.

- `./gradlew :core:rules:test :app:testDebugUnitTest` runs parser and app unit tests. Run other JVM suites by module, for example `./gradlew :core:mail:test`.
- `python -m unittest discover -s tests/device -p "test_*.py"` tests the device scripts. Follow [Device checks](docs/testing/device-checks.md) for on-device verification.

## Commits and pull requests

Use short, imperative commit subjects such as `Add repeating tasks and skip duplicate imports`. In a PR, describe the behavior change, link the related issue when applicable, and list checks run and scenarios still unverified. For UI changes, include a redacted screenshot when it helps reviewers see the change. Record development and verification results in `docs/log/YYYY-MM-DD.md`.

# Isolated Expo Android smoke

This is a disposable Expo app in the prototype repository, not the user's
main app. It uses the Android-only Expo Modules API and the same Kotlin core
as TShirtLab. Its bundled JavaScript extracts one flat fixture, generates
distinct previews on two mannequins and releases the handle. GitHub Actions
installs the locally signed APK only on its emulator. No release is published.

CI uses an embedded JavaScript bundle rather than Metro or Expo Go. The
native fixture and logging functions exist only for this sample host. A
real host needs a picker, UI, model rights review and further device testing.

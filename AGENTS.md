# Workspace Rules — Flight Logger

These instructions are mandatory for **every** change made in this repository:

1. **Java Environment for Gradle (Windows PowerShell):**
   - Always set `$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"` in the command before invoking `.\gradlew.bat`.

2. **Mandatory Release APK Build & Root Copy (after every task/change):**
   - Run unit tests and build the signed release APK:
     ```powershell
     $env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
     .\gradlew.bat testDebugUnitTest assembleRelease
     ```
   - Copy the generated release APK from `app\build\outputs\apk\release\app-release.apk` to the repository root as `FlightLogger-release.apk` (overwriting the existing file):
     ```powershell
     Copy-Item -Force "app\build\outputs\apk\release\app-release.apk" "FlightLogger-release.apk"
     ```

3. **Mandatory Git Commits (after every task/change):**
   - Always stage and commit all pending changes in `git` before finishing your response, leaving `git status` clean.
   - Keep `.gitignore`d artifacts (`*.apk`, `*.jks`, `local.properties`, `build/`) untracked.

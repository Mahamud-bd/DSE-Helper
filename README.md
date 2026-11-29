name: Build DSE Helper APK

permissions:
  contents: write

on:
  push:
    branches: [ main ]
  workflow_dispatch:

jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - name: Check out code
        uses: actions/checkout@v4

      - name: Set up JDK 17
        uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'

      - name: Set up Android SDK
        uses: android-actions/setup-android@v3
        with:
          packages: platform-tools platforms;android-34 build-tools;34.0.0

      - name: Set up Gradle
        uses: gradle/actions/setup-gradle@v3

      - name: Build debug APK
        run: gradle :app:assembleDebug --stacktrace

      - name: Upload APK
        uses: actions/upload-artifact@v4
        with:
          name: DSE-Helper-v2.0.0
          path: app/build/outputs/apk/debug/app-debug.apk

      - name: Create GitHub Release
        env:
          GH_TOKEN: ${{ github.token }}
        run: |
          cp app/build/outputs/apk/debug/app-debug.apk DSE-Helper.apk
          gh release create v2.0.0 DSE-Helper.apk --title "DSE Helper v2.0.0" --notes "DSE Helper v2.0.0 — force update, Live AB Bank section, Share button, new logo, smooth sidebar." || gh release upload v2.0.0 DSE-Helper.apk --clobber

      - name: Upload APK to Google Drive
        if: ${{ secrets.GOOGLE_DRIVE_CREDENTIALS != '' }}
        env:
          GOOGLE_DRIVE_CREDENTIALS: ${{ secrets.GOOGLE_DRIVE_CREDENTIALS }}
        run: |
          pip install --quiet google-api-python-client google-auth
          python3 .github/scripts/upload_to_drive.py DSE-Helper.apk

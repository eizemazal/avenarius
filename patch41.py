#!/usr/bin/env python3
# patch41: iOS-обёртка (SwiftUI + XcodeGen) и workflow, собирающий неподписанный
# .ipa и выкладывающий его в GitHub Releases. Только новые файлы.
import os
import sys

REPO = os.path.expanduser("~/avenarius")

FILES = {}

FILES["iosApp/project.yml"] = r'''name: Avenarius
options:
  bundleIdPrefix: com.avenarius
  deploymentTarget:
    iOS: "15.0"
targets:
  Avenarius:
    type: application
    platform: iOS
    sources:
      - Sources
    info:
      path: Sources/Info.plist
      properties:
        CFBundleDisplayName: Avenarius
        UILaunchScreen: {}
        CADisableMinimumFrameDurationOnPhone: true
        UISupportedInterfaceOrientations:
          - UIInterfaceOrientationPortrait
    settings:
      base:
        PRODUCT_BUNDLE_IDENTIFIER: com.avenarius.app
        PRODUCT_NAME: Avenarius
        MARKETING_VERSION: "1.0"
        CURRENT_PROJECT_VERSION: "1"
        SWIFT_VERSION: "5.0"
        TARGETED_DEVICE_FAMILY: "1"
        FRAMEWORK_SEARCH_PATHS: "$(SRCROOT)/../composeApp/build/bin/iosArm64/debugFramework"
'''

FILES["iosApp/Sources/iOSApp.swift"] = r'''import SwiftUI
import ComposeApp

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

@main
struct iOSApp: App {
    var body: some Scene {
        WindowGroup {
            ComposeView().ignoresSafeArea(.keyboard)
        }
    }
}
'''

FILES[".github/workflows/ios-ipa.yml"] = r'''name: iOS ipa

on:
  workflow_dispatch:

permissions:
  contents: write

jobs:
  ipa:
    runs-on: macos-latest
    steps:
      - uses: actions/checkout@v4

      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: 17

      - uses: gradle/actions/setup-gradle@v4

      - name: Link Kotlin framework (device)
        shell: bash
        run: |
          chmod +x ./gradlew
          ./gradlew :composeApp:linkDebugFrameworkIosArm64 --no-daemon --stacktrace 2>&1 | tee ios-build.log

      - name: Generate Xcode project
        shell: bash
        run: |
          brew install xcodegen
          cd iosApp
          xcodegen generate

      - name: Build app (unsigned)
        shell: bash
        run: |
          xcodebuild -project iosApp/Avenarius.xcodeproj -scheme Avenarius -configuration Release -sdk iphoneos -destination 'generic/platform=iOS' -derivedDataPath build CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY="" 2>&1 | tee -a ios-build.log

      - name: Package ipa
        shell: bash
        run: |
          mkdir Payload
          cp -R build/Build/Products/Release-iphoneos/Avenarius.app Payload/
          zip -qr Avenarius.ipa Payload

      - name: Upload log
        if: always()
        uses: actions/upload-artifact@v4
        with:
          name: ios-build-log
          path: ios-build.log

      - name: Release
        uses: softprops/action-gh-release@v2
        with:
          tag_name: ipa-${{ github.run_number }}
          name: Avenarius iOS ${{ github.run_number }}
          prerelease: true
          files: Avenarius.ipa
'''

created = []
for rel, code in FILES.items():
    path = os.path.join(REPO, rel)
    if os.path.exists(path):
        print("Пропускаю (уже есть): " + rel)
        continue
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write(code)
    created.append(rel)

if not os.path.isdir(os.path.join(REPO, "composeApp")):
    print("ОШИБКА: не нашёл ~/avenarius/composeApp")
    sys.exit(1)

print("Создано: " + (", ".join(created) if created else "ничего"))
print("Дальше: git add -A && git commit && git push; потом GitHub -> Actions -> iOS ipa -> Run workflow.")

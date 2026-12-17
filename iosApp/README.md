# Listen Time for iOS (Phase 1)

Native SwiftUI client backed by the shared Kotlin Multiplatform core (`:core:model`, `:core:account`, `:core:protocol`, exported via `:shared:ios` as `ListenTimeCore.xcframework`).

## Prerequisites

- macOS with Xcode 16+ (iOS 17+ SDK)
- JDK 25 (matching root Gradle build)
- [XcodeGen](https://github.com/yonaskolb/XcodeGen) (`brew install xcodegen`)

## Build Steps

1. Build and stage the KMP XCFramework from repository root:
   ```bash
   ./gradlew :shared:ios:assembleListenTimeCoreReleaseXCFramework
   rm -rf iosApp/Frameworks && mkdir -p iosApp/Frameworks
   cp -R shared/ios/build/XCFrameworks/release/ListenTimeCore.xcframework iosApp/Frameworks/
   ```

2. Generate the Xcode project and open or build it:
   ```bash
   cd iosApp
   xcodegen generate
   open ListenTime.xcodeproj
   ```
   Or build an unsigned `arm64` IPA via CLI (installable via AltStore / SideStore / Sideloadly / TrollStore):
   ```bash
   xcodebuild -project ListenTime.xcodeproj \
     -scheme ListenTime \
     -configuration Release \
     -sdk iphoneos \
     -destination 'generic/platform=iOS' \
     -derivedDataPath build/DerivedData \
     CODE_SIGNING_ALLOWED=NO \
     CODE_SIGNING_REQUIRED=NO \
     CODE_SIGN_IDENTITY="" \
     build
   mkdir -p build/Payload
   cp -R build/DerivedData/Build/Products/Release-iphoneos/ListenTime.app build/Payload/
   (cd build && zip -qry ListenTime-unsigned.ipa Payload)
   ```

## Phase 1 Scope

- Shared KMP protocol, credentials, and listening-time WAL ledger (`UsageLedger`)
- Device-local encrypted account storage in iOS Keychain (`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`)
- Audiobook discovery (channels, home sections, rankings), search (hot words, albums, tracks, anchors), album details & paginated episodes
- Native `AVPlayer` audio engine with lock-screen controls (`MPNowPlayingInfoCenter` / `MPRemoteCommandCenter`), interruption & headphone-disconnect handling, playback speed, sleep timer, intro/outro skip, and manuscript viewer
- SMS login (with sandboxed `WKWebView` Geetest v4 challenge) + cookie import + multi-account quota & reward management

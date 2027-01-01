# iPhone version

The screens and rules are those of the Android app (`../app`): `take-shared.py` copies them at build time and `patches.py` changes the few places that differ. `src/iosMain/kotlin/shim` stands in for Android's classes, `src/iosMain/kotlin/app` holds what an iPhone does in its own way, `App` is the Swift shell.

- Type check on any system: `./gradlew -p ios compileKotlinIosArm64`.
- Full build, on a Mac with Xcode and XcodeGen: `ios/pack.sh IosSimulatorArm64 Debug` or `ios/pack.sh IosArm64 Release`, then open `LLB.xcodeproj`.
- `.github/workflows/ios.yml` does the same at GitHub and walks through the app in the simulator (`Tests/Walk.swift`).

The published file is not signed. The program that installs it (Sideloadly, for example) signs it with the reader's own Apple ID.

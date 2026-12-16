# BUILD GATE — read before any build command

The user's rule, stated more than once:
**An APK is produced only when the user types the words "go ahead". Nothing else counts.**

Not: "make it work", "fix it", "compile it", "test it", "why are you idle",
"Go-ahead", "go ahead then", silence, or an implication that a build is obviously next.

## What IS allowed at any time, without permission
- edit source
- `flutter analyze`
- `flutter test`
- `:app:compileDebugKotlin` and `:app:testDebugUnitTest` (compiling to prove code builds)
- `:app:compileFlutterBuildRelease` (compiling Dart to AOT — still not an APK)

## What REQUIRES "go ahead"
- `:app:assembleRelease`
- copying an APK into `dist/`
- `apksigner` verification of a release APK
- uploading to tempfile.org or anywhere else

## Why this file exists
Build 86 and build 88 were both produced and published without the word. In both cases the
user's message contained a request to fix code, and the build was treated as the obvious
completion of that request. It was not. The rule exists precisely so that the judgement
"they'll want the APK next" never gets made on the user's behalf.

Build 88's upload q8rXkuFrYhA was deleted and the local APK removed. Source kept.

# Android tunnel engine

Naghola proxy uses the GPL-3.0-or-later sing-box-lx Android library. The included bridge, APK and corresponding application source may be copied, modified and redistributed under GPL-3.0-or-later. Original notices and source for the loaded native code and its Java bindings are available from the release project.

- Engine publisher and original notice: [sing-box-lx](https://github.com/Leadaxe/sing-box-lx)
- Pinned source: [sing-box-lx v1.14.6-lx.41](https://github.com/Leadaxe/sing-box-lx/tree/v1.14.6-lx.41)
- Pinned build and SHA-256: [publisher release](https://github.com/Leadaxe/sing-box-lx/releases/tag/v1.14.6-lx.41)
- Base project: [SagerNet/sing-box](https://github.com/SagerNet/sing-box)
- Binding generator: [SagerNet/gomobile](https://github.com/SagerNet/gomobile)

The APK carries the Android binding classes and the bridge. The publisher archive is obtained by the user in the app. It is not part of the application source ZIP. The archive's SHA-256 is checked against the pinned release or the SHA-256 served by the fixed GitHub release API. The application installs the library for the current Android architecture after the binding compatibility check. When a compatible update installs, a new core service session loads the new copy.

## Telegram integration

- [Official TDLib source and Boost Software License](https://github.com/tdlib/td)
- [Pinned Android native builds](https://github.com/FallenProjects/tdlib-build/releases/tag/v1.8.71), SHA-256 verified before installation in the app
- [JNA 5.18.1 source and licenses](https://github.com/java-native-access/jna/tree/5.18.1), distributed with the build as the Maven Android archive. JNA can be used under Apache-2.0 or LGPL-2.1-or-later.

TDLib downloads are optional and stored in app-private storage. The native archives are not part of this source ZIP.

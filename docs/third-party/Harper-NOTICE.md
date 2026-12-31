# Harper native integration

Harper 3.5.0 by the Harper contributors and Automattic is used under Apache-2.0.

- Source: https://github.com/Automattic/harper
- Pinned revision: `73b3e753ac7ed448882c76867b977919943399f4` (tag `v3.5.0`)
- License: https://github.com/Automattic/harper/blob/v3.5.0/LICENSE
- Local wrapper: `app/src/main/rust/harper_android`

The wrapper pins that exact git tag commit and uses only explicitly enabled spacing, punctuation, capitalization, article and ellipsis rules, plus a wrapper-owned sentence-capitalization rule. With `default-features = false` it disables Harper's optional thesaurus, concurrency and context-ranking features; the context-ranking data notice is not needed or bundled. Dependencies are resolved in the committed Cargo.lock. The release workflow collects the exact locked dependency license texts with `tools/harper_notices.py` and bundles them in `assets/HARPER-NOTICES.txt` in the APK. The source dependencies are not modified.

Development prerequisites are Rust 1.101.0 and the `aarch64-linux-android` target in addition to the existing Android NDK. Before packaging outside GitHub Actions, run `python3 tools/harper_notices.py` to bundle the dependency licenses. CMake invokes Cargo using the NDK compiler; native intermediates remain in the Android build directory. No JavaScript or WebAssembly host is added.

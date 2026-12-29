# tinyasr

On-device speech recognition used by the "tinyasr" transcription provider.

- `rust/`: unmodified sources of https://github.com/dkaraush/tinyasr at commit
  `39021c5372df3d311c9968583c60331e03ab097b` (GPL-3.0-or-later). Vendored instead of added as a submodule
  because the upstream repository carries more than 1 GB of models. Only `Cargo.toml` differs (the
  `license-file` and `readme` keys are removed) and `Cargo.lock` is added.
- `tinyasr_jni.cpp`: JNI bridge for `TinyAsrNative.kt`.

Models are not in the APK: `TinyAsrStore.kt` downloads them. `TinyAsrModels.kt` lists those of the same commit
with their SHA-256; they are the fallback, certain to work with these sources. Unless the user turns it off,
newer models from the main branch are used when the library can load them (checked against the git hash that
GitHub lists). When updating the sources, update the commit and the hashes in `TinyAsrModels.kt` too.

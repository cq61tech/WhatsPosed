# tinyasr

On-device speech recognition used by the "tinyasr" transcription provider.

- `rust/`: unmodified sources of https://github.com/dkaraush/tinyasr at commit
  `39021c5372df3d311c9968583c60331e03ab097b` (GPL-3.0-or-later). Vendored instead of added as a submodule
  because the upstream repository carries more than 1 GB of models. Only `Cargo.toml` differs (the
  `license-file` and `readme` keys are removed) and `Cargo.lock` is added.
- `tinyasr_jni.cpp`: JNI bridge for `TinyAsrNative.kt`.

Models are not in the APK: `TinyAsrModels.kt` downloads them from the same commit and checks their SHA-256.
When updating the sources, update the commit and the hashes there too: the library only reads the model
format versions it knows.

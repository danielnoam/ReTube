# Vendored sherpa-onnx Java API (v2.0.4)

These are the Java classes of [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx)
`sherpa-onnx/java-api` at tag **v2.0.4** (commit `4d40f91e0ddedf4bc7937aee5a2ca5862785a745`),
Apache-2.0, copied unchanged except `LibraryLoader.java` (rewritten; `LibraryUtils.java` left out).
They are the subset that `OfflineRecognizer`, `OnlineRecognizer` and `Vad` reach, nothing else.

The native library is **not** in the APK. It is downloaded on first use of generated subtitles
(`com.newtube.mobile.subgen`), checked against the SHA-256 pinned in `SttCatalog`, and must be
the same release: the native code reads these classes' fields by name and type over JNI. All
217 field reads and the result constructors were checked against v2.0.4's `sherpa-onnx/jni/*.cc`.

To upgrade: copy the same classes from the new tag, re-run that check, and update the engine
entries (URL, byte ranges, SHA-256) in `SttCatalog` together. Never one without the other.

# New streaming engine (experimental)

`libchiaki-core-jni.so` streams from a console, on the home network or over PSN, with
[chiaki-ng-core](https://github.com/chiaki-ng/chiaki-ng-core). The app uses it instead of
`libchiaki-jni.so` when "New streaming engine (experimental)" is on.

The library is built separately, before the app:

1. Check out chiaki-ng-core at `1f4f24ea588e5dba611de52ced44677570effa15` and apply
   `patches/chiaki-ng-core-android.patch`:
   - two fixes for building with the Android NDK
   - keep the PSN sign-in when PSN no longer accepts a client id of the older cloud service
   - repair a web socket server's incomplete certificate chain with custom certificates too
2. Set `WORK`, `CORE_DIR` and `ANDROID_NDK` (see `build.sh`), then run
   `build.sh deps arm64-v8a` and `build.sh lib arm64-v8a`.
3. Build the app with Gradle as usual. It packages the library from `app/src/main/jniLibs`.

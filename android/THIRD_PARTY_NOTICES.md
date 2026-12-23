# Android third-party notices

Quib27 is distributed under the repository's proprietary [license](../LICENSE).
Third-party code keeps its own license and copyright notices.

The Android build generates `assets/third-party.txt` from the exact JavaScript
packages used in the browser bundle, preserving their supplied license/notice
files. This includes Pi agent core, Pi AI, Pi schema and their bundled dependencies
(MIT), and the OpenAI JavaScript SDK (Apache-2.0). Native JAR/AAR license resources
are also preserved in the APK, including jsoup's MIT license.

Native dependencies include:

- [Gson](https://github.com/google/gson): Apache-2.0. Used for streaming Claude export files.
- [jsoup](https://jsoup.org/): MIT; copyright Jonathan Hedley.
- [ML Kit Text Recognition](https://developers.google.com/ml-kit/vision/text-recognition/android):
  [ML Kit Terms of Service](https://developers.google.com/ml-kit/terms).
  The Latin text model is packaged for on-device OCR. The SDK may send diagnostic and usage metrics to Google, as described in its privacy terms.
- AndroidX libraries: Apache-2.0, with their embedded notices.
- Google Play services for [Android authorization](https://developer.android.com/identity/authorization),
  [Google Picker](https://developers.google.com/workspace/drive/picker/guides/desktop-mobile-picker)
  and ML Kit support libraries follow the terms referenced by their
  Maven publications, including the
  [Google APIs terms](https://developers.google.com/terms).

The Android SDK, JDK, Gradle, esbuild and JUnit are build/test tools; their
executables are not bundled into the phone app. Using OpenAI's service is subject
to the user's API account and provider terms.

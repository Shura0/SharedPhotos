# Shared Photos

A simple UPnP/DLNA image viewer for Android. Works best with [MiniDLNA](http://sourceforge.net/projects/minidlna/).

## Features

* Displays JPEG images stored on a UPnP/DLNA server
* Picking a server goes straight to the photos — the top-level "Pictures / Video / Audio"
  selection level is skipped by automatically entering the picture container (falls back
  to browsing the root if no picture container can be identified)
* Album view with thumbnails extracted from EXIF metadata (thumbnails follow the original photo's EXIF orientation)
* Supports Immersive Mode
* Shows IPTC description as subtitle
* EXIF capture date (dd.mm.yyyy) and filename shown under the picture, each can be
  turned on/off in Settings ("Show date" / "Show file name")
* Pinch and double-tap zoom in the full-screen view
* Automatic screen rotation to show as much content as possible
* Newest-first order in the "Date taken" and "All pictures" collections
* File name filter in the grid view — the search button opens a filter row in the header
* Download button in the full-screen view saves the original image to the device gallery

## Requirements

* [PhotoView](https://github.com/chrisbanes/PhotoView)
* [metadata-extractor](https://drewnoakes.com/code/exif/)
* [Cling](http://4thline.org/projects/cling/)

## Building

The project is updated to Android Gradle Plugin 9.2 / Gradle 9.4.1 and builds against
SDK 36 (target SDK 36). A JDK 21 toolchain is configured for compilation; Android Studio
or Gradle can also download it automatically if it isn't installed. The original
`jcenter()` and `4thline.org/m2` repositories are gone, so Cling and Seamless are
resolved from JitPack mirrors instead.

```sh
./gradlew assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
Use `assembleRelease` for an unsigned release APK.

## License

GPLv3 License

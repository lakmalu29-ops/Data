# Dileepa Downloader (Android starter project)

A VidMate-inspired Android starter app for downloading **direct HTTP/HTTPS media file URLs** that you own or are authorized to download. It uses Android's DownloadManager and saves files to the public Downloads folder.

## Build APK
1. Open this folder in Android Studio (Hedgehog or newer recommended).
2. Allow Gradle sync and install the Android SDK Platform 35 if prompted.
3. Select Build > Build Bundle(s) / APK(s) > Build APK(s).
4. The debug APK will be at `app/build/outputs/apk/debug/app-debug.apk`.

## Scope
This app does not parse YouTube/streaming pages, bypass DRM, or extract audio/video from streaming services. The Audio/Video selector is a UI choice; the server must provide a direct downloadable file URL. The file extension and actual media type are determined by the source URL/server.

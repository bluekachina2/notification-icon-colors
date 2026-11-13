# notification-icon-colors

LSPosed module: custom small status bar icons for Telegram, WhatsApp and NagramX.
Scope: System UI (`com.android.systemui`). Patched for Android 14 / Motorola SystemUI
(also clears `setImageTintList`, which A14's `onDarkChanged` applies).

Build: push to GitHub, open Actions -> Build APK -> download the `notification-icon-colors-apk` artifact.
Replace `app/src/main/assets/{telegram,whatsapp,nagramx}.png` to change the icons.

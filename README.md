# NuminOS

NuminOS is a calm home screen for Android: a clock, a phrase and the few apps you choose to see. It shows how long you use each one, and it is made for one hand.

It has no account and no server. Your notes, journal, books and videos stay on your phone. The internet is used only to look for updates here, for YouTube titles and thumbnails, to download the model of the search if you turn it on, and for the chat, if you connect it.

Requires Android 10 or newer. The styles with a scene need Android 13.

## What it does

- **Home:** the clock, the date, a phrase of yours, today's screen time and your recent or most used apps.
- **Gestures:** hold and drag down for your categories and the search, left for your pinned apps, or up for your notes, books, videos and journal. Let go to open what is marked, or outside the list to open nothing.
- **Apps:** pin them, put each one in a category, or give it a daily limit. Work apps and web apps are there too.
- **Notes:** with titles, lists, checkboxes and quotes, on a board of colored papers.
- **Journal:** a blank page for each day, opened with your fingerprint, with questions to add when you want them.
- **Books:** a reader for the EPUB and PDF files on your phone.
- **Videos:** your YouTube links, in categories. They open in YouTube or SmartTube.
- **Search:** finds your notes, videos, books, chats and journal by their meaning, with a model that runs on your phone. It is off until you choose one in the settings, about 220 MB from Hugging Face. The journal only comes up after your fingerprint. It needs a 64-bit ARM phone, which is almost every one.
- **Styles:** mountains, a galaxy, the sea, an aurora or a photo of yours, each with its own letters and places. The AI can make more.
- **Backup:** one file with everything, sealed with a password of yours, to bring it back on this phone or another.
- **Chat:** with any model, through your own [OpenRouter](https://openrouter.ai) account. It can arrange your apps, make styles and make pictures and videos. It sees nothing of yours, not even the names of your apps, until it asks and you allow it, for each kind of thing in each chat. It can read your journal, after your fingerprint, but not change it.

## Install

Download the APK from [Releases](https://github.com/mateotomas2/numinos/releases/latest), open it on your phone and choose NuminOS as your home app. After that, it tells you when there is a new version.

Android asks for each permission when it is needed:

- **Usage access**, to show how long you use each app and for the limits.
- **All files access**, to find your books. You can also add them one by one without it. Copy-protected (DRM) books can't be opened.
- **Calendar**, to show your next event of today, if you turn it on.
- **Installing apps**, for the updates.

## Build

You need JDK 17 and the Android SDK.

```sh
./gradlew :launcher:assembleDebug
```

The APK is written to `launcher/build/outputs/apk/debug/`.

## Releases

Every change of the app in `main` publishes a signed APK in place of the one before. Raise `versionName` in `launcher/build.gradle.kts` and say what is new in `launcher/CHANGES.md`, which the app shows with the update.

The pipeline reads the `SIGNING_KEYSTORE_B64` and `SIGNING_PASSWORD` repository secrets. Keep a backup of the key, because Android only installs updates signed with the same key.

## The first NuminOS

Until 0.7.0, NuminOS was a small symbol above your other apps, with a sentence, videos, an altar and a meditation timer. Its code is in the tag [`v0.7.0`](https://github.com/mateotomas2/numinos/tree/v0.7.0). It is a separate app, so installing this one doesn't replace it or bring its data.

## License

[GPL-3.0](LICENSE). The letters are [Nunito](launcher/src/main/assets/nunito_license.txt) and [others](launcher/src/main/assets/letters_license.txt), all under the SIL Open Font License.

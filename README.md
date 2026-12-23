# Scaevo

![The Deluge by JMW Turner, 1805](video/public/cover.webp)

Scaevo is a productivity app that tracks your screen time, blocks out certain apps, helps you focus on your tasks, and provides usage insights with the goal of creating a more intentional digital experience.

Inspired by Mucius Scaevola. Made to replace the built-in Android Digital Wellbeing app.

## Features

- **Home Graph**: Visualize your screen time and app usage with intuitive graphs. Select which graph you want to see
- **Limits**: Group apps into categories (or use the default categories) and set daily usage limits for each.
- **Focus Mode**: Create a rule such as, "for every minute of Instagram, I must work for 2 minutes first." CUstomize the ratio as you like. The app(s) will be blocked once the 'rest' allowance has been used up.
- **Reports**: See how your screen time is progressing over the days, weeks, etc.
- **Widgets**: Add widgets to your home screen to quickly view your statistics and limits without opening the app.

*This is not an exhaustive list.

## Installation

Go to the [Releases](https://github.com/intelligent-username/Scaevo/releases) tab and download the latest APK. Install it on your Android device. You will need to enable installation from unknown sources in your device settings. It's safe.

## Develop

To modify the appication yourself, first ensure you have the correct Android SDK installed (API 34).

Build using Gradle:

```bash
# On Windows
.\gradlew.bat assembleRelease

# On macOS/Linux
./gradlew assembleRelease
```

The compiled APK will be located at:
`app/build/outputs/apk/release/Scaevo-release.apk`

You can then sned this file to your Android device to install the app with. 

### Setting up on a new machine

If you are cloning this repo on a new machine, you'll need to re-generate the keys:

1. Generate a keystore: `keytool -genkeypair -v -keystore release.keystore -alias scaevo -keyalg RSA -keysize 2048 -validity 10000`
2. Create `keystore.properties` in the root folder:

   ```properties
   storeFile=release.keystore
   storePassword=your_password
   keyAlias=scaevo
   keyPassword=your_password
   ```

Note: The APKs you generate will not be able to update apps installed using the official APKs, since they will have different signatures.

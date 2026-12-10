# JARVIS-X PRO for Android

JARVIS-X PRO is the Android assistant built from the Electron AI workspace. The app accepts typed and spoken commands. It shows the status of each tool step and leaves a result card in the active chat.

## Run

Install the debug APK on Android 7 or later, or open the source in Android Studio with JDK 17 or 21, Android SDK 36.1, and the SDK build tools. Run the Gradle wrapper from the project root.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

The build creates `app/build/outputs/apk/debug/app-debug.apk`. An update to an installed copy of Electron AI requires the same Android signing key.

Tap **Type command** and enter **ACTIVATE JARVIS-X PRO MODE** to verify the local command path. The local commands below run without a Firebase connection. General chat, multimodal analysis, and interpretation of other natural-language commands use the project's Firebase AI Logic configuration. You can import a matching `google-services.json` from the chat error panel if needed. The Firebase project must allow the app's package and signing certificate and have a supported Gemini model enabled.

| Try typing | What it does |
| --- | --- |
| `Open example.com` | Loads the website in the JARVIS browser. |
| `सर्च करो दिल्ली का मौसम` | Opens a live Google search. |
| `আবহাওয়া সার্চ করো` | Opens a live Google search. |
| `Chrome kholo phir click "Search" then type "weather today"` | Runs the steps in order and uses an exact visible label. Labels depend on your Chrome version and language. |
| `Save "notes.txt" as "Namaste" then read file "notes.txt"` | Saves and verifies a text file, then reads it. |
| `Volume 55` | Sets and verifies media volume on the Android device. |
| `Read screen` or `take a screenshot` | Reads visible accessibility labels or captures an Android screenshot. |
| `Ruk jao`, `stop`, or `থামো` | Cancels work and prevents subsequent steps. |

## Set up the tools you use

- **Screen and keyboard.** Open JARVIS settings with the sliders icon. Select **Android device controls** and enable **JARVIS-X PRO device controls** through Android Accessibility. These controls can inspect visible labels, tap, swipe, scroll, and interact with compatible text fields. Screenshots require Android 11 or newer and a window that permits capture. Android handles password entry, OTP, and permission dialogs manually. **Close app** leaves the named foreground app and returns Home.
- **Browser.** The JARVIS browser has its own HTTPS session. Sign in manually when needed, or explicitly open the installed browser where you already have an authorized session. When a website asks for a file, select it through Android's picker.
- **Voice.** Tap the microphone and grant access when prompted. In **Voice and sending accounts**, select Automatic, Hindi / Hinglish, Bengali, or English. Automatic switching depends on the installed recognizer on Android 14 or newer. Android also provides the text-to-speech voices. Camera analysis starts from an explicit live-vision command or an attachment.
- **Contacts and telephony.** Grant Contacts access to look up names. Direct calls and SMS use Android permissions, compatible hardware, and an active line. If direct access is unavailable, the Android Phone or Messages app can open an addressed draft for your final tap.
- **Gmail and WhatsApp.** Use **Voice and sending accounts** to add a Gmail OAuth access token with `gmail.send` scope or a WhatsApp Cloud phone number ID and token with `whatsapp_business_messaging` permission. These tokens stay in memory for the current app process and can be cleared in the same dialog. With no provider token, JARVIS opens the installed app's composer. WhatsApp Cloud enforces the sender's messaging rules.
- **Files and APIs.** Tool reads and writes are scoped to the app workspace. Pick other device files through Android's file picker. Direct downloads support public HTTPS files up to 50 MB. The generic API tool supports public HTTPS GET with query parameters. Gmail and WhatsApp sending use their provider endpoints.

JARVIS asks for review before calls, sends, screen input, sharing, and an explicitly requested file overwrite. A step that needs a permission or a manual confirmation pauses the rest of its sequence. Review the action card before retrying a call or message whose final status is uncertain. Android and provider send results count as submission, with call connection and message delivery reported by the phone or provider.

The app runs on Android. Windows, macOS, and Linux would require separate desktop integrations.

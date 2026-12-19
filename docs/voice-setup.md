# Talilo voice demo setup

The live demo has three independent checks. Android must keep the microphone session running after switching apps. The local wake detector must recognize Talilo. Yoruba transcription and speech must work for the exact handset, speaker, and request.

## Build and run the debug demo

Install JDK 17 or later and use Android Studio’s SDK Manager to install Android SDK Platform 35, Build-Tools 35.0.0, and Platform-Tools. Set `JAVA_HOME` and `ANDROID_HOME` for those installations and add `$ANDROID_HOME/platform-tools` to `PATH`. Use a handset running Android 10 or later and enable USB debugging.

On the Mac, use Node.js 22 or later and make a valid `SPITCH_API_KEY` available in the terminal environment. Run these commands from the checkout.

```sh
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb reverse tcp:8765 tcp:8765
node scripts/voice-bridge.mjs
```

In a second terminal, `curl http://127.0.0.1:8765/health` should return `{"ready":true}` when the bridge has a key. This checks configuration. Transcription and synthesis still require the handset rehearsal.

The debug app calls `POST /transcribe` with 16 kHz mono PCM WAV and receives JSON with a `text` field. It calls `POST /speak` with JSON containing `text` and receives MP3. The bridge binds to IPv4 loopback, sends speech requests to Spitch over HTTPS, and keeps the key in the Mac process environment. The release app has no voice endpoint. Enrollment records and pre-cue audio stay on the handset. The app saves only wake features from enrollment, in app-private storage excluded from backup. After the cue, Spitch receives the bounded command clip and the text of the generated reply.

## Rehearse on the handset

1. In Talilo, tap **Set up wake word** and grant microphone and notification permissions. Follow the prompts to say *Talilo* three times, then *Tali* and *Lilo*. Speak each prompt in isolation and wait for the next prompt. Use the actual demo speaker and handset.
2. Tap **Start listening** and confirm that Talilo asks you to say the wake word. Open another app that does not use the microphone. Say *Tali*, pause, and check that no cue plays. Repeat with *Lilo*, pausing again to check for a cue. Say *Talilo* and wait for the cue.
3. Ask “Ṣé owó ẹgbẹ̀rún mẹ́jọ wọlé?” The sample payment is ₦8,000 in Demo account A at 10:15 Lagos time. Wait for the spoken reply to finish.
4. Say *Talilo* again. After the cue, ask “Èló ni ó wọlé lónìí?” The sample ledger uses a fixed demo day with ₦20,000 in incoming payments. Confirm that the spoken answer identifies the demo day and that the in-app voice result agrees.
5. Test silence or an unsupported question after the cue. Check that Talilo asks for repetition. If you mention an account or use a currency other than naira, Talilo asks you to repeat the request. Stop from the notification while the app is backgrounded, and verify the microphone indicator clears and Talilo stops responding. Repeat with notification dismissal on devices that allow dismissing the ongoing notification.

Have a fluent Yoruba speaker review the recognized questions and the spoken replies on the handset. The app controls and setup instructions are in English. Yoruba onboarding localization and device accessibility checks remain pending.

## Recording the hackathon demo

1. Show the demo account label and start the listening session on camera.
2. Switch to a second app and keep it on-screen while making both requests.
3. End with the payment result and a brief explanation that the accounts contain sample transactions.

Use the hands-free recording only after that flow passes on the phone. If you're showing the visual ledger preview, label it as a preview in the video. For the submission, use the AI and agents track and the public descriptor “Check payments by voice in Yoruba.”

The preview uses the December 19, 2026 demo ledger. The sample transfer is ₦8,000 at 10:15 a.m. Lagos time in Demo account A. The second incoming payment is ₦12,000 in Demo account B. The expected receipts are ₦20,000. An outgoing ₦8,000 entry is excluded.

[Android microphone service](https://developer.android.com/develop/background-work/services/fgs/service-types#microphone), [Spitch transcription](https://developers.spitch.app/docs/features/transcription), [Spitch Yoruba synthesis](https://developers.spitch.app/docs/features/speech).

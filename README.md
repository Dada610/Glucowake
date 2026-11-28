# GlucoWake

**Loud, hard-to-miss alarms for Dexcom CGM followers.** Free and open source.

Dexcom Follow notifications are easy to sleep through. GlucoWake gives caregivers two extra ways to be woken up when glucose goes low or high:

| | What it does | Works on |
|---|---|---|
| 📞 **GlucoWake Call** (`server/`) | A small server you run yourself. It **phones you** when glucose goes low or high, or when readings stop, and keeps calling every couple of minutes until someone presses **1**. | Any phone: iPhone, Android, landline |
| 📱 **GlucoWake for Android** (`android/`) | An app that rings like an alarm clock, at full volume and through silent mode, until you tap **Stop**. | Android 12+ |

Both read the same data the Dexcom Follow app uses (Dexcom Share), with the Dexcom account of the person wearing the sensor.

> [!WARNING]
> **Read before using.** Dosing decisions should not be made based on this device. The user should follow instructions on the continuous glucose monitoring system. This device is not intended to replace self-monitoring practices as advised by a physician.
>
> GlucoWake is a community project. It is **not** FDA-cleared, **not** affiliated with or endorsed by Dexcom, and is provided **as is, with no warranty** (see [LICENSE](LICENSE) and [DISCLAIMER.md](DISCLAIMER.md)). It relies on Dexcom Share, an unofficial interface that can change or stop working at any time. **Keep Dexcom's own alerts turned on.** GlucoWake is an extra layer, not a replacement.

---

## GlucoWake Call — phone-call alarms

Each person or family runs **their own copy**. Your data and your Dexcom login stay on a server you control. Nobody else, including the GlucoWake authors, ever sees them.

### What you need (about $6–8/month total)
- A **[Railway](https://railway.com)** account to run the server. The Hobby plan is $5/month and covers it.
- A **[Twilio](https://www.twilio.com)** account to make the calls. A phone number is about $1.15/month and calls are about 1.4¢/minute. A typical month is under $1 of calls.
- The **Dexcom username and password of the person wearing the sensor**, with Dexcom Share turned on and at least one follower.

### Deploy in one click

[![Deploy on Railway](https://railway.com/button.svg)](https://railway.com/new/template/REPLACE_WITH_TEMPLATE_CODE?utm_medium=integration&utm_source=button&utm_campaign=glucowake)

1. **Twilio:** sign up, upgrade the account (the trial can only call verified numbers), and buy a phone number with **Voice**. Copy your **Account SID**, **Auth Token**, and the number.
2. **Click the button above.** Railway asks for:
   - `TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN`, `TWILIO_FROM_NUMBER` (like `+15025550123`)
   - `ADMIN_PASSWORD` is generated for you. Find it later under the service's **Variables** tab.
3. When it's deployed, open the service's public URL and sign in with `ADMIN_PASSWORD`.
4. **+ Add person:** name, Dexcom login, and the phone numbers to call. Then tap **Test call**, answer, and press **1**.
5. **Make the calls ring through silent mode:** save your Twilio number as a contact named "GlucoWake".
   - **iPhone:** Contacts → GlucoWake → Edit → Ringtone → turn on **Emergency Bypass**.
   - **Android:** allow calls from favorite contacts in Do Not Disturb, and mark GlucoWake as a favorite.

Full details, other hosts, and how it works: **[server/README.md](server/README.md)**.

### How the alarms work
- Readings are checked about every 5 minutes.
- **Low** (default below 70 mg/dL): calls every phone on the list at once, repeating every 2 minutes until someone presses 1. Then it waits 15 minutes and calls again if still low. **Below 55 it calls right away**, even during that wait.
- **High** (optional, default above 250): same, with a 60-minute wait.
- **No data** (default 30 minutes without a reading): catches a dead phone, lost internet, or sensor issues.
- If glucose recovers before anyone answers, the calls stop.
- mg/dL or mmol/L. Several people can be monitored from one server, and each gets a private link to manage their own settings.

---

## GlucoWake for Android

Download the latest APK from **[Releases](../../releases)**, or build it yourself (see below).

- Rings on the **alarm** channel at your chosen volume, through silent mode and Do Not Disturb, until you tap **Stop**.
- Low, high, and no-data alarms with repeat times; custom sound, volume, gradual increase, vibration.
- The password is stored encrypted with the Android Keystore.
- Works anywhere with internet. You don't need to be near the person wearing the sensor.

After installing, open the app and complete the **Setup checklist**, especially *Battery: Unrestricted*. On Samsung phones also add GlucoWake to **Never sleeping apps**.

**Build it yourself:** install Android Studio (or the Android SDK + JDK 17), then:
```
cd android
./gradlew assembleRelease
# APK: android/app/build/outputs/apk/release/app-release.apk (signed with the debug key)
```

---

## Privacy
- **GlucoWake Call:** everything lives on your own Railway server. Dexcom passwords are encrypted at rest. Delete a person or the whole server at any time.
- **Android app:** everything stays on your phone. No analytics, no tracking, no accounts with us.
- The only outside services involved are Dexcom (readings) and, for calls, Twilio.

## Contributing
Bug reports and pull requests are welcome. See [CONTRIBUTING.md](CONTRIBUTING.md). Report security problems privately as described in [SECURITY.md](SECURITY.md).

## License
[MIT](LICENSE) — free to use, change, and share, with no warranty.

*Dexcom, Dexcom Share, and Dexcom Follow are trademarks of Dexcom, Inc. This project is not affiliated with Dexcom.*

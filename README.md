# GlucoWake

**Loud, hard-to-miss alarms for Dexcom CGM followers.** Free and open source.

Dexcom Follow notifications are easy to sleep through. GlucoWake gives caregivers two extra ways to be woken up when glucose goes low or high:

| | What it does | Works on |
|---|---|---|
| 🔔 **GlucoWake Server** (`server/`) | A small server you run yourself. When glucose goes low or high, or readings stop, it sends a **loud Pushover alarm that repeats every minute until you tap Acknowledge** (it can break through silent mode on iPhone), and/or **phones you** until you press 1. | iPhone, Android, landline |
| 📱 **GlucoWake for Android** (`android/`) | An app that rings like an alarm clock, at full volume and through silent mode, until you tap **Stop**. | Android 12+ |

Both read the same data the Dexcom Follow app uses (Dexcom Share), with the Dexcom account of the person wearing the sensor.

> [!WARNING]
> **Read before using.** Dosing decisions should not be made based on this device. The user should follow instructions on the continuous glucose monitoring system. This device is not intended to replace self-monitoring practices as advised by a physician.
>
> GlucoWake is a community project. It is **not** FDA-cleared, **not** affiliated with or endorsed by Dexcom, and is provided **as is, with no warranty** (see [LICENSE](LICENSE) and [DISCLAIMER.md](DISCLAIMER.md)). It relies on Dexcom Share, an unofficial interface that can change or stop working at any time. **Keep Dexcom's own alerts turned on.** GlucoWake is an extra layer, not a replacement.

<p align="center">
  <img src="docs/screenshots/server-dashboard.png" width="240" alt="GlucoWake Server: list of people with their latest readings">
  <img src="docs/screenshots/server-person.png" width="240" alt="A person's page with the latest reading, Test alert button, and settings">
  <img src="docs/screenshots/server-alerts.png" width="240" alt="Choosing who gets alerted: Pushover and phone calls">
</p>

---

## GlucoWake Server — Pushover alarms and phone calls

Each person or family runs **their own copy**. Your data and your Dexcom login stay on a server you control. Nobody else, including the GlucoWake authors, ever sees them.

You choose how alerts arrive, per person:
- **Pushover (easiest, recommended):** an app alarm that repeats every minute until someone taps **Acknowledge**. On iPhone, turn on Pushover's **Critical Alerts** so it rings through silent mode and Do Not Disturb. Pushover is a one-time purchase per platform after a 30-day trial. No phone numbers or monthly call bills.
- **Phone calls (optional, via Twilio):** a real call that repeats until someone presses 1. Works on any phone, including landlines. About $1.15/month for a number, plus about 1.4¢ per minute of calls.

### What you need
- A **[Railway](https://railway.com)** account to run the server. The Hobby plan is $5/month and covers it.
- The **Dexcom username and password of the person wearing the sensor**, with Dexcom Share turned on and at least one follower.
- **[Pushover](https://pushover.net)** and/or a **[Twilio](https://www.twilio.com)** account.

### Set up in about 10 minutes

1. **Pushover:**
   - Install the Pushover app on each phone that should get alarms, and sign up.
   - On **pushover.net**, choose **Create an Application/API Token**, name it "GlucoWake", and copy the **API Token**. This is your server's token.
   - Each person also needs their own **User Key**, shown at the top of pushover.net after signing in.
2. **Deploy:** click the button and paste the token into `PUSHOVER_APP_TOKEN`. The Twilio fields are optional, so leave them empty if you only use Pushover.

   [![Deploy on Railway](https://railway.com/button.svg)](https://railway.com/deploy/YBEo0K?referralCode=nnM95I&utm_medium=integration&utm_source=template&utm_campaign=generic)

3. **Sign in:** when it's deployed, open the service's public URL and sign in with `ADMIN_PASSWORD`. It's generated for you; find it in the service's **Variables** tab.
4. **Add the person:** tap **+ Add person** and enter the name, the Dexcom login, and the **Pushover User Keys** (and/or phone numbers) to alert.
5. **Test:** tap **🔔 Test alert**, then tap **Acknowledge** in Pushover (or answer the call and press 1). The person's Activity list should say "Test confirmed".
6. **On iPhone:** in Pushover → Settings, turn on **Critical Alerts**. If you use calls, also save the Twilio number as a contact and turn on **Emergency Bypass** under its Ringtone.

Full details, other hosts, and how it works: **[server/README.md](server/README.md)**.

### Updating
When a new version is released, Railway shows an **update notification** on your GlucoWake service. Open the service, review the update, and apply it when you're ready. Your people, settings, and history are kept on the server's volume and carry over. After updating, tap **🔔 Test alert** once to make sure everything still works.

If you deployed some other way, redeploy from the latest `main` branch.

### How the alarms work
- Readings are checked about every 5 minutes.
- **Low** (default below 70 mg/dL): alerts everyone on the list at once. Pushover repeats every minute, and calls repeat every 2 minutes, until someone acknowledges. Then it waits 15 minutes and alerts again if still low. **Below 55 it alerts right away**, even during that wait.
- **High** (optional, default above 250): same, with a 60-minute wait.
- **No data** (default 30 minutes without a reading): catches a dead phone, lost internet, or sensor issues.
- If glucose recovers before anyone acknowledges, the alerts stop.
- mg/dL or mmol/L. Several people can be monitored from one server, and each gets a private link to manage their own settings.

---

## GlucoWake for Android

**Install:** on your Android phone, download the latest `GlucoWake-v….apk` from **[Releases](../../releases/latest)** and open it. Android will ask you to allow installing apps from your browser; allow it for this install.

> If you installed an earlier test build from somewhere else, uninstall it first. Updates from Releases then install over each other normally.

- Rings on the **alarm** channel at your chosen volume, through silent mode and Do Not Disturb, until you tap **Stop**.
- Low, high, and no-data alarms with repeat times; custom sound, volume, gradual increase, vibration.
- The password is stored encrypted with the Android Keystore.
- Works anywhere with internet. You don't need to be near the person wearing the sensor.

After installing, open the app and complete the **Setup checklist**, especially *Battery: Unrestricted*. On Samsung phones also add GlucoWake to **Never sleeping apps**.

**Build it yourself:** install Android Studio (or the Android SDK + JDK 17), then:
```
cd android
./gradlew assembleRelease
# APK: android/app/build/outputs/apk/release/app-release.apk
# Without a release keystore it's signed with your debug key, so it won't update a Releases install.
```

---

## Privacy
- **GlucoWake Server:** everything lives on your own Railway server. Dexcom passwords are encrypted at rest. Delete a person or the whole server at any time.
- **Android app:** everything stays on your phone. No analytics, no tracking, no accounts with us.
- The only outside services involved are Dexcom (readings), and Pushover and/or Twilio (alerts).

## Contributing
Bug reports and pull requests are welcome. See [CONTRIBUTING.md](CONTRIBUTING.md). Report security problems privately as described in [SECURITY.md](SECURITY.md).

## License
[MIT](LICENSE) — free to use, change, and share, with no warranty.

*Dexcom, Dexcom Share, and Dexcom Follow are trademarks of Dexcom, Inc. This project is not affiliated with Dexcom.*

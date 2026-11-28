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
- **Pushover (easiest, recommended):** an app alarm that repeats every minute until someone taps **Acknowledge**. On iPhone it can ring through silent mode and Do Not Disturb. No phone numbers, no monthly call bills.
- **Phone calls (optional, via Twilio):** a real call that repeats until someone presses 1. Works on any phone, including landlines, but needs a paid Twilio account. See [Optional: phone calls](#optional-phone-calls-with-twilio).

### Before you start

| You need | Cost |
|---|---|
| The **Dexcom username and password of the person wearing the sensor** (not a follower's account) | — |
| A **[Railway](https://railway.com)** account to run the server | Free 30-day trial, then the Hobby plan at $5/month |
| The **[Pushover](https://pushover.net)** app on every phone that should ring | Free 30-day trial, then $4.99 once per person per platform (iPhone or Android) |
| About 15 minutes and a web browser (phone or computer) | — |

### Step 1 — Check that Dexcom Share is on

GlucoWake reads the same data the Dexcom **Follow** app uses, so Share must be working.

1. On the **sensor wearer's** phone, open the Dexcom app.
2. Go to **Connections → Share** (G7) or the **Share** icon (G6, ONE+) and make sure **Share is on**.
3. Make sure **at least one follower** is listed and has accepted the invite. If nobody follows yet, invite yourself.
4. Write down the **wearer's** Dexcom username (or email/phone) and password. You'll enter them in Step 5.

### Step 2 — Set up Pushover

Pushover uses **two different codes**. Mixing them up is the most common setup mistake:

| Code | What it's for | Where to find it | How many |
|---|---|---|---|
| **API Token** | Lets *your GlucoWake server* send alarms | You create it at [pushover.net/apps/build](https://pushover.net/apps/build) | **One** per server |
| **User Key** | Says *which person's phone* rings | Top of [pushover.net](https://pushover.net) after signing in | **One per person** who should be woken |

Both are 30 letters and numbers. They look alike but are not interchangeable.

**2a. Every person who should be woken up** does this on their own phone:
1. Install **Pushover Notifications** from the [App Store](https://apps.apple.com/app/id506088175) or [Google Play](https://play.google.com/store/apps/details?id=net.superblock.pushover).
2. Open it and **create an account** with your email. Allow notifications when asked.
3. **iPhone:** in Pushover, tap **Settings** and turn on **Critical Alerts** for emergency priority, then tap **Allow**. Without this, the alarm stays silent when the phone is on silent or in a Focus mode.
   **Android:** in the phone's **Settings → Notifications → Pushover**, allow it to **override Do Not Disturb**.
4. Sign in at [pushover.net](https://pushover.net). **Your User Key** is shown at the top right. Copy it and send it to whoever sets up the server.

**2b. The person setting up the server** also creates the API Token (once):
1. Sign in at [pushover.net](https://pushover.net) and open [Create an Application/API Token](https://pushover.net/apps/build).
2. **Name:** `GlucoWake`. **Type:** Application. Leave the other fields empty, tick the terms checkbox, and click **Create Application**.
3. Copy the **API Token/Key** shown at the top of the next page.

> Each Pushover account can send 10,000 messages a month for free, far more than GlucoWake uses.

### Step 3 — Deploy the server

1. Create an account at [railway.com](https://railway.com) (signing in with GitHub is quickest).
2. Click this button:

   [![Deploy on Railway](https://railway.com/button.svg)](https://railway.com/deploy/YBEo0K?referralCode=nnM95I&utm_medium=integration&utm_source=template&utm_campaign=generic)

3. Paste the **API Token** from Step 2b into `PUSHOVER_APP_TOKEN`.
4. Leave `TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN`, and `TWILIO_FROM_NUMBER` **empty** unless you're setting up phone calls. `ADMIN_PASSWORD` is generated for you.
5. Click **Deploy** and wait 2–3 minutes, until the service shows **Active** (green).

### Step 4 — Sign in

1. In your Railway project, click the **GlucoWake** service card. Its web address looks like `https://glucowake-production-xxxx.up.railway.app`. Open it.
2. To get the password, open the service's **Variables** tab, click the eye icon next to `ADMIN_PASSWORD`, and copy it.
3. Paste it on the GlucoWake sign-in page. Bookmark the page; it remembers you for 30 days.

### Step 5 — Add the person to watch

1. Tap **+ Add person**.
2. **Name:** the wearer's name. It appears in alarms, e.g. "Sara is low".
3. **Dexcom account:** the **wearer's** username and password from Step 1. Pick **US**, **Outside US**, or **Japan** to match where their Dexcom account was created.
4. **Pushover user keys:** paste every **User Key** from Step 2a, one per line.
5. **Alarms:** the defaults are low below 70 mg/dL, urgent low below 55, and no data after 30 minutes. Turn on the high alarm if you want it.
6. Tap **Save**. GlucoWake signs in to Dexcom first. If that fails, you'll see why (see [Troubleshooting](#troubleshooting)).

### Step 6 — Test it (don't skip this)

1. On the person's page, tap **🔔 Test alert**.
2. Within a few seconds, **every phone you added should ring**, even on silent if Critical Alerts is on.
3. Open the notification and tap **Acknowledge**. The alarms stop on every phone.
4. Back on the person's page, **Activity** should say **"Test confirmed by Pushover (…)"**.

If a phone didn't ring, check that phone's Step 2a settings, then test again.

### Step 7 — Keep it running
- **Railway:** add a payment method and choose the **Hobby** plan before the 30-day trial ends, or the server will stop.
- **Pushover:** buy the app (one time) on each phone before its 30-day trial ends.
- **Keep Dexcom's own alerts on.** GlucoWake is an extra layer.
- Optional: on the person's page, copy their **personal link**. Anyone with it can see that person's status and change their settings without the admin password, so share it only with them.

### Troubleshooting

| Problem | What to do |
|---|---|
| "Dexcom rejected this sign-in" | Use the **wearer's** account, not a follower's. Check the password by signing in to the Dexcom app, and check the region. Too many wrong attempts can lock the Dexcom account for a while. |
| "That's this server's Pushover API Token, not a User Key" | You pasted the API Token from Step 2b. Paste each person's **User Key** from Step 2a instead. |
| "Pushover rejected the user key" | The key has a typo, or the person hasn't finished creating their Pushover account. Copy it again from pushover.net. |
| "Pushover isn't set up on this server" | `PUSHOVER_APP_TOKEN` is missing. Add it in Railway → service → **Variables**; the server restarts by itself. |
| Test alert arrives but is quiet on iPhone | Turn on **Critical Alerts** in Pushover's settings (Step 2a). |
| Readings show "never" or are old | Check Dexcom Share is on (Step 1) and the wearer's phone has internet. |
| The site doesn't load | Check in Railway that the service is **Active** and your trial or plan hasn't run out. |

### Optional: phone calls with Twilio

Calls work on any phone, including landlines. They cost about $1.15/month for a number plus about 1.4¢ per minute.

1. Create an account at [twilio.com](https://www.twilio.com) and **upgrade it** (add a payment method). Trial accounts can only call verified numbers and play a trial message.
2. Buy a phone number with **Voice** capability (**Phone Numbers → Buy a number**).
3. From the Twilio Console home page, copy the **Account SID** and **Auth Token**.
4. In Railway → service → **Variables**, set `TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN`, and `TWILIO_FROM_NUMBER` (your Twilio number, like `+15025550123`).
5. In GlucoWake, edit the person and add phone numbers under **Phone calls**, one per line. Test again: answer and **press 1**.
6. **iPhone:** save the Twilio number as a contact, then turn on **Emergency Bypass** under that contact's Ringtone so calls ring through silent mode.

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

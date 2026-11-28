# GlucoWake Server

A small, self-hosted server that alerts you when someone's Dexcom glucose goes low or high, or when readings stop. It uses **Pushover** emergency alarms that repeat every minute until someone taps **Acknowledge** (and can ring through silent mode on iPhone), and/or **phone calls** through Twilio that repeat until someone presses **1**.

> Dosing decisions should not be made based on this device. The user should follow instructions on the continuous glucose monitoring system. This device is not intended to replace self-monitoring practices as advised by a physician. Read [../DISCLAIMER.md](../DISCLAIMER.md) before use.

## How it works
1. About every 5 minutes it reads the latest value from **Dexcom Share**, the service behind the Dexcom Follow app. It signs in with the Dexcom account of the person wearing the sensor.
2. When an alarm condition starts, it alerts **everyone on that person's list at the same time**: a Pushover emergency alarm (*"Sara is LOW: 62 mg/dL ↓"*) and/or a phone call (*"Glucose alert. Sara is low: 62, falling. Press 1 to confirm."*).
3. Pushover repeats every minute and calls repeat every 2 minutes until someone acknowledges. Then every other alert is stopped, and the alarm waits for its repeat time before alerting again.

| Alarm | Default | Repeat after someone presses 1 |
|---|---|---|
| Low | below 70 mg/dL | 15 min (below 55: calls right away) |
| High (off by default) | above 250 mg/dL | 60 min |
| No data | no reading for 30 min | 30 min |

- If the condition clears before anyone answers, calls stop.
- After 30 unanswered rounds (about an hour), it pauses for the repeat time, then starts again if the problem is still there.
- If Dexcom rejects the sign-in, it stops retrying so the account doesn't get locked, and shows an error until the login is fixed.

## Deploy on Railway (recommended)
Use the **Deploy on Railway** button in the [main README](../README.md). It sets up the volume and the variables for you.

### Manual Railway setup
1. **New Project → Deploy from GitHub repo**, pick your fork, and set **Root Directory** to `server`.
2. **Settings → Networking → Generate Domain** (target port 8080), and set **Healthcheck Path** to `/healthz`.
3. **Attach a Volume** mounted at `/data`. It holds the database and the encryption key. Without it, everything is lost on redeploy.
4. **Variables:** `ADMIN_PASSWORD`, plus `PUSHOVER_APP_TOKEN` and/or `TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN`, `TWILIO_FROM_NUMBER`.

`BASE_URL` is detected from Railway's domain automatically. Set it yourself if you use a custom domain.

### Other hosts
Any Docker host works if it:
- stays always on (no sleeping),
- keeps `/data` on a persistent disk,
- runs **exactly one** instance, and
- is reachable over **https**, so Pushover and Twilio can send the "acknowledged" callback.

Set `BASE_URL` to the public https address.

## Settings (environment variables)
| Variable | Required | Notes |
|---|---|---|
| `ADMIN_PASSWORD` | yes | Dashboard password |
| `PUSHOVER_APP_TOKEN` | one channel required | Pushover application token from pushover.net/apps/build |
| `TWILIO_ACCOUNT_SID` / `TWILIO_AUTH_TOKEN` | for calls | From the Twilio console |
| `TWILIO_FROM_NUMBER` | for calls | Your Twilio voice number, like `+15025550123` |
| `BASE_URL` | on non-Railway hosts | Public https URL, no trailing slash |
| `ENCRYPTION_KEY` | no | Fernet key for stored passwords. Generated into `/data` if unset. **Never change it later.** |
| `SESSION_SECRET` | no | Signs the admin cookie. Generated into `/data` if unset. |
| `DB_PATH` | no | Default `/data/glucowake.db` |
| `MAX_CALL_ROUNDS` | no | Default `30` |

## Pushover notes
- Pushover uses two codes. The **API Token** (one per server) goes in `PUSHOVER_APP_TOKEN`. Each person's **User Key** goes into GlucoWake when you add or edit a person. The main [README](../README.md#step-2--set-up-pushover) walks through both.
- On iPhone, open Pushover → Settings and turn on **Critical Alerts** for emergency priority. On Android, allow Pushover to override Do Not Disturb.
- Alarms use Pushover's emergency priority: they repeat every 60 seconds until someone taps **Acknowledge**, and when anyone acknowledges, the others stop too. Pushover stops repeating after 50 tries, so GlucoWake sends a fresh alarm every 45 minutes while nobody has acknowledged.
- Pricing: a 30-day free trial, then $4.99 once per platform. Each account can send 10,000 messages a month for free.

## Twilio notes
- **Trial accounts** can only call verified numbers and play a Twilio message first. Upgrade to call anyone.
- Cost: a local US number is about $1.15/month; US calls are about $0.014/minute; unanswered calls are generally not billed.
- To reduce "Spam Likely" labels, register your business profile and number in Twilio's **Trust Hub** (SHAKEN/STIR).

## Ring through silent mode (calls)
Save the Twilio number as a contact on each phone that gets calls.
- **iPhone:** Contacts → contact → Edit → Ringtone → **Emergency Bypass**.
- **Android:** allow calls from favorite contacts in Do Not Disturb, and mark it as a favorite.

Then do a **Test call** with the phone on silent.

## Development
```
pip install -r requirements.txt pytest
python -m pytest -q
cp .env.example .env    # fill in; set DB_PATH=./glucowake.db
uvicorn app.main:app --reload
```
To test "press 1" locally, expose the server over https with a tunnel (for example `cloudflared tunnel --url http://localhost:8000`) and set `BASE_URL` to it.

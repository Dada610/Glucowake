# GlucoWake Call (server)

A small, self-hosted server that **phones you** when someone's Dexcom glucose goes low or high, or when readings stop. It keeps calling until someone answers and presses **1**.

> Dosing decisions should not be made based on this device. The user should follow instructions on the continuous glucose monitoring system. This device is not intended to replace self-monitoring practices as advised by a physician. Read [../DISCLAIMER.md](../DISCLAIMER.md) before use.

## How it works
1. About every 5 minutes it reads the latest value from **Dexcom Share**, the service behind the Dexcom Follow app. It signs in with the Dexcom account of the person wearing the sensor.
2. When an alarm condition starts, it calls **every phone on that person's list at the same time**. The call says, for example: *"Glucose alert. Sara is low: 62, falling. Press 1 to confirm."*
3. If nobody presses 1, it calls again every 2 minutes. When someone presses 1, the other phones are hung up and the alarm waits for its repeat time before calling again.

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
2. **Settings → Networking → Generate Domain.**
3. **Attach a Volume** mounted at `/data`. It holds the database and the encryption key. Without it, everything is lost on redeploy.
4. **Variables:** `ADMIN_PASSWORD`, `TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN`, `TWILIO_FROM_NUMBER`.

`BASE_URL` is detected from Railway's domain automatically. Set it yourself if you use a custom domain.

### Other hosts
Any Docker host works if it:
- stays always on (no sleeping),
- keeps `/data` on a persistent disk,
- runs **exactly one** instance, and
- is reachable over **https**, so Twilio can send the "pressed 1" callback.

Set `BASE_URL` to the public https address.

## Settings (environment variables)
| Variable | Required | Notes |
|---|---|---|
| `ADMIN_PASSWORD` | yes | Dashboard password |
| `TWILIO_ACCOUNT_SID` / `TWILIO_AUTH_TOKEN` | yes | From the Twilio console |
| `TWILIO_FROM_NUMBER` | yes | Your Twilio voice number, like `+15025550123` |
| `BASE_URL` | on non-Railway hosts | Public https URL, no trailing slash |
| `ENCRYPTION_KEY` | no | Fernet key for stored passwords. Generated into `/data` if unset. **Never change it later.** |
| `SESSION_SECRET` | no | Signs the admin cookie. Generated into `/data` if unset. |
| `DB_PATH` | no | Default `/data/glucowake.db` |
| `MAX_CALL_ROUNDS` | no | Default `30` |

## Twilio notes
- **Trial accounts** can only call verified numbers and play a Twilio message first. Upgrade to call anyone.
- Cost: a local US number is about $1.15/month; US calls are about $0.014/minute; unanswered calls are generally not billed.
- To reduce "Spam Likely" labels, register your business profile and number in Twilio's **Trust Hub** (SHAKEN/STIR).

## Ring through silent mode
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

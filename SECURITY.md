# Security

GlucoWake handles Dexcom passwords and health data, so security reports are taken seriously.

## Reporting a vulnerability
Please **don't open a public issue**. Use GitHub's **private vulnerability reporting** instead: the **Security** tab of this repository → **Report a vulnerability**. Include steps to reproduce and the version or commit you tested.

You should get a reply within a few days. Once a fix is released, you'll be credited unless you prefer not to be.

## How GlucoWake protects data
- **Server:** Dexcom passwords are encrypted at rest (Fernet). The key is kept in the server's private volume or in `ENCRYPTION_KEY`. Twilio webhooks are verified with Twilio's request signature. The admin session is a signed, HTTP-only cookie. Personal links are random 32-character tokens and can be replaced at any time.
- **Android:** the Dexcom password is encrypted with a key held in the Android Keystore. App backups are disabled.
- If Dexcom rejects a sign-in, both stop retrying, to avoid locking the account.

## If you run a server
- Use a long, unique `ADMIN_PASSWORD`.
- Keep your Twilio Auth Token private. Rotate it in the Twilio console if it may have leaked, then update the variable.
- Don't change `ENCRYPTION_KEY` after adding people, or their stored passwords can't be read.
- Share each person's private link only with that person.

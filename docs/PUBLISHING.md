# Publishing checklist (maintainers)

One-time steps to publish GlucoWake as an open-source project.

## 1. GitHub
1. Create a **public** repository, for example `glucowake`, and push this folder to `main`.
2. **Settings → Code security:** turn on **Private vulnerability reporting**, **Dependabot alerts**, and **Secret scanning**.
3. **Settings → General:** add a description ("Loud phone-call and alarm-clock alerts for Dexcom CGM followers. Open source, self-hosted.") and topics: `diabetes`, `dexcom`, `cgm`, `type1diabetes`, `wearenotwaiting`.

## 2. Android release signing
Generate a release keystore **once** and keep a backup somewhere safe. Losing it means users can't update in place.
```
keytool -genkeypair -v -keystore glucowake-release.jks -alias glucowake -keyalg RSA -keysize 2048 -validity 10000
base64 -w0 glucowake-release.jks > keystore.b64
```
Add these repository secrets (**Settings → Secrets and variables → Actions**):
- `GLUCOWAKE_KEYSTORE_BASE64`: the contents of `keystore.b64`
- `GLUCOWAKE_KEYSTORE_PASSWORD`, `GLUCOWAKE_KEY_ALIAS` (`glucowake`), `GLUCOWAKE_KEY_PASSWORD`

Release by pushing a tag: `git tag v1.4 && git push origin v1.4`. The **Android** workflow builds the APK and attaches it to a GitHub Release.

## 3. Railway template (Deploy button)
1. Railway → **Workspace settings → Templates → New Template**.
2. Add a service from the **GitHub repo** URL, and set **Root Directory** to `server`.
3. Service settings:
   - **Volume:** mount path `/data`.
   - **Networking:** enable a public domain (HTTP).
   - **Variables:**
     - `ADMIN_PASSWORD` = `${{secret(20)}}` (generated per deploy)
     - `TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN`, `TWILIO_FROM_NUMBER`: leave empty, required, each with a short description
4. **Create**, then **Publish** with a description and the disclaimer link.
5. Copy the template code from its URL (`railway.com/new/template/XXXX`) and replace `REPLACE_WITH_TEMPLATE_CODE` in the main `README.md`.
6. Test it: deploy from the button with a fresh Railway account, then add a person and place a test call.

## 4. Before announcing
- Read through `DISCLAIMER.md` and the in-app safety text one more time.
- Ideally, ask a lawyer or regulatory consultant to review the disclaimer and how you describe the project in public.
- Announce in communities like **CGM in the Cloud** (Facebook) and r/diabetes_t1, and link to the README rather than hosting accounts for people.

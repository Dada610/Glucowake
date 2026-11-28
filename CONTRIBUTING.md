# Contributing

Thanks for helping. People rely on these alarms at night, so **reliability beats features**.

## Ground rules
- **Never weaken an alarm silently.** Changes that could delay, skip, or quiet an alarm need a clear explanation and tests.
- Keep the safety statements and disclaimers intact.
- Don't add analytics, tracking, or any service that receives user data.
- Never commit secrets, keystores, real Dexcom accounts, or real phone numbers.

## Server (`server/`)
```
cd server
pip install -r requirements.txt pytest
python -m pytest -q
```
The alert logic is in `app/engine.py` and is fully covered by `tests/test_all.py`. Add a test for any behavior change.

## Android (`android/`)
```
cd android
./gradlew assembleDebug
```
Test alarms with **Test Alarm** on a real phone, on silent, with the screen locked.

## Pull requests
- One topic per PR, with a short description of what changed and how you tested it.
- CI must pass: server tests and the Android build.

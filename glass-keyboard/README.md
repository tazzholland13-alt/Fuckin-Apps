# Glass Keyboard

An Android keyboard made of separate clear glass buttons with nothing behind them, built to cover as little of the screen as possible.

- Tapping a text box brings up four small buttons at the side: voice, full keyboard, one-handed, settings.
- Swipe typing with letters that light up around your finger, word suggestions and autocorrect.
- Resize from any outer edge or corner. Drag the row above the letters to move it. Nothing is marked on screen.
- Clips saves everything you copy, in a database on the phone, until you delete it. Passwords that Android marks as sensitive are skipped unless you turn that off.
- The app has no internet permission. Voice typing uses the phone's own speech service.

## Install

Open **Releases** on your phone, download the newest `.apk`, install it, then open Glass Keyboard and follow the three steps.

## How it's built

Plain Kotlin with no libraries. Every push to `main` builds the app, runs it on a virtual phone at both Fold screen sizes (`test/phone.py`), and publishes a release if every check passes. Screenshots from the last run are on the `glass-keyboard-previews` branch.

Releases are signed with a key kept in the `GLASS_KEYBOARD_KEY` secret. Font: Onest, under the SIL Open Font License. Word list: from wordfreq, CC BY-SA 4.0.

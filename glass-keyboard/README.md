# Glass Keyboard

An Android keyboard made of separate clear glass buttons with nothing behind them, built to cover as little of the screen as possible.

- Tapping a text box brings up four small buttons at the side: voice, full keyboard, one-handed, settings. They stay away when an app opens a text box by itself, and leave when you do. They stay away when an app opens a text box by itself, and leave when you do.
- Swipe typing with letters that light up around your finger, word suggestions and autocorrect.
- Resize from any outer edge or corner. Drag the row above the letters to move it. Nothing is marked on screen.
- Clips saves everything you copy, in a database on the phone, until you delete it. Passwords that Android marks as sensitive are skipped unless you turn that off.
- The app has no internet permission. Voice typing uses the phone's own speech service.

## Install

On your phone, open **[GlassKeyboard.apk](https://github.com/tazzholland13-alt/Fuckin-Apps/raw/glass-keyboard-download/GlassKeyboard.apk)**, install it, then open Glass Keyboard and follow the three steps. The same link always has the newest version, and installing it over the old one keeps your clips.

## How it's built

Plain Kotlin with no libraries. Every push to `main` builds the app and runs it on a virtual phone at both Fold screen sizes (`test/phone.py`). Screenshots from the last run are on the `glass-keyboard-previews` branch.

The download is signed separately, with a key that isn't in this repo. If the key is ever added as a `GLASS_KEYBOARD_KEY` secret, GitHub signs and publishes releases by itself. Font: Onest, under the SIL Open Font License. Word list: from wordfreq, CC BY-SA 4.0.

"""Drives the real keyboard on a virtual phone and saves screenshots. Run by GitHub on every change."""
import os, re, subprocess, sys, time

OUT = "shots"; os.makedirs(OUT, exist_ok=True); bad = []


def sh(c, **k):
    return subprocess.run(["adb", "shell", c], capture_output=True, text=True, timeout=90, **k).stdout


def shot(n):
    with open(f"{OUT}/{n}.png", "wb") as f:
        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout)


def geo():
    l = [x for x in sh("logcat -d -s GlassKeys:D").splitlines() if "GlassKeys:" in x]
    p = l[-1].split("GlassKeys:")[1].split() if l else ["NONE"] + ["0"] * 7
    return p[0], *[float(x) for x in p[1:]]


def tap(x, y):
    sh(f"input tap {int(x)} {int(y)}")


def text():
    for _ in range(3):
        sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml >/dev/null 2>&1"); x = sh("cat /sdcard/u.xml")
        if "EditText" in x: break
    m = re.search(r'<node[^>]*class="android.widget.EditText"[^>]*>', x)
    if not m: return None, None
    t = re.search(r' text="([^"]*)"', m[0])[1]; b = [int(v) for v in re.findall(r"\d+", re.search(r'bounds="([^"]*)"', m[0])[1])]
    return t, ((b[0] + b[2]) / 2, (b[1] + b[3]) / 2)


D = 2.625
ROWS = ["qwertyuiop", "asdfghjkl", "zxcvbnm"]


def key(c):
    _, x, y, w, h, *_ = geo(); cs = min(max(w * .115, 26 * D), 36 * D); top = cs + 8 * D; kw = w / 10; kh = (h - top) / 4
    sp = {" ": (5, 3.5), "back": (9.25, 2.5), "sym": (.75, 3.5), ".": (8, 3.5), "enter": (9.25, 3.5)}
    if c in sp: u, v = sp[c]
    else:
        j = next(i for i, r in enumerate(ROWS) if c in r); u, v = ROWS[j].index(c) + [.5, 1, 2][j], j + .5
    return x + u * kw, y + top + v * kh


def ctl(i):
    _, x, y, w, h, *_ = geo(); cs = min(max(w * .115, 26 * D), 36 * D)
    return x + w - cs / 2 - i * (cs + 6 * D) - 4, y + cs / 2


def small(i, n=4):
    _, x, y, w, h, *_ = geo(); return x + w / 2, y + h * (i + .5) / n


def swipe(word, name=None):
    p = [key(c) for c in word]; q = [p[0]]
    for a, b in zip(p, p[1:]): q += [(a[0] + (b[0] - a[0]) * k / 3, a[1] + (b[1] - a[1]) * k / 3) for k in (1, 2, 3)]
    c = [f"input motionevent DOWN {q[0][0]:.0f} {q[0][1]:.0f}"] + [f"input motionevent MOVE {x:.0f} {y:.0f}" for x, y in q[1:]]
    sh(";".join(c))
    if name: shot(name)
    sh(f"input motionevent UP {q[-1][0]:.0f} {q[-1][1]:.0f}"); time.sleep(.6)


def up():
    return "mInputShown=true" in sh("dumpsys input_method")


def check(name, ok, got=""):
    print(("PASS " if ok else "FAIL ") + name, got, flush=True)
    if not ok:
        bad.append(name); d = subprocess.run("adb devices; pgrep -af qemu | cut -c1-80", shell=True, capture_output=True, text=True).stdout
        if "\tdevice" not in d or "qemu" not in d: raise SystemError("the virtual phone itself died: " + d)


def fresh(name=None):
    """Opens the setup screen and taps its text box. A new phone can take a moment to let go of its first keyboard."""
    for n in range(5):
        # Never force-stop the app here: that kills the keyboard and Android goes back to its own.
        sh("input keyevent HOME; logcat -c"); time.sleep(1)
        sh("ime enable com.taz.glasskeys/.GlassService; ime set com.taz.glasskeys/.GlassService"); time.sleep(3)
        sh("am start -W --activity-clear-task -n com.taz.glasskeys/.SetupActivity"); time.sleep(4)
        if name: shot(name)
        _, at = text()
        if at: tap(*at); time.sleep(3)
        if geo()[0] != "NONE": return
        print("retry", n, sh("settings get secure default_input_method").strip(), re.findall(r"mCurMethodId=\S+|mCurId=\S+|mSelectedMethodId=\S+", sh("dumpsys input_method"))[:3], flush=True)


def run(tag, size):
    sh(f"wm size {size}; wm density 420"); time.sleep(5); fresh(f"{tag}-0-setup")
    print(tag, geo(), flush=True); check(tag + " small buttons on tap", geo()[0] == "PANEL", geo()[0]); shot(f"{tag}-1-buttons")
    tap(*small(1)); time.sleep(1.5); check(tag + " full keyboard", geo()[0] == "FULL"); shot(f"{tag}-2-full")
    for c in "teh": tap(*key(c)); time.sleep(.25)
    tap(*key(" ")); time.sleep(.5); check(tag + " typing and autocorrect", text()[0] == "The ", text()[0])
    swipe("keyboard", f"{tag}-3-swipe"); t = text()[0]; check(tag + " swipe a word", t == "The keyboard", t)
    tap(*ctl(1)); time.sleep(1.5); check(tag + " one-handed", geo()[0] == "ONE"); shot(f"{tag}-4-one")
    swipe("works"); t = text()[0]; check(tag + " one-handed swipe", t == "The keyboard works", t)
    tap(*ctl(1)); time.sleep(1.2); check(tag + " back to two hands", geo()[0] == "FULL")
    b = geo(); sh(f"input swipe {b[1] + 4:.0f} {b[2] - 6:.0f} {b[1] + 4:.0f} {b[2] - 6 - 160:.0f} 500") ; time.sleep(1.2); a = geo(); check(tag + " resize from an unmarked corner", a[4] > b[4] + 80, f"{b[4]} to {a[4]}"); shot(f"{tag}-5-taller")
    sh("input keycombination 113 29"); time.sleep(.4); sh("input keycombination 113 31"); time.sleep(.7); shot(f"{tag}-6-copied")
    tap(*ctl(3)); time.sleep(1.5); shot(f"{tag}-7-clips"); x = sh("uiautomator dump --windows /sdcard/w.xml >/dev/null 2>&1; cat /sdcard/w.xml"); check(tag + " copy saved to Clips", x.count("The keyboard works") >= 2, x.count("The keyboard works"))
    tap(*ctl(3)); time.sleep(.8); tap(*ctl(0)); time.sleep(1.2); check(tag + " back to small buttons", geo()[0] == "PANEL")
    tap(*small(3)); time.sleep(1.5); shot(f"{tag}-8-settings"); tap(*ctl(0)); time.sleep(1.2)
    b = geo(); sh(f"input swipe {b[1] + b[3] / 2:.0f} {b[2] + b[4] * .4:.0f} {b[1] + b[3] / 2 + 160:.0f} {b[2] + b[4] * .4:.0f} 400"); time.sleep(1.2); check(tag + " flick away", geo()[0] == "NUB", geo()[0]); shot(f"{tag}-9-tucked")


watch = subprocess.Popen(['adb', 'logcat', '-v', 'time', '*:I'], stdout=open(f'{OUT}/android.txt', 'w'), stderr=subprocess.STDOUT)
try:
    time.sleep(20)  # let the new phone finish setting itself up
    run("cover", "968x2376"); run("main", "1856x2160")
    sh("pm grant com.taz.glasskeys android.permission.RECORD_AUDIO"); fresh(); tap(*small(1)); time.sleep(1.5); swipe("folding")
    sh("wm size 968x2376"); time.sleep(5); g = geo(); shot("fold-1-folded"); check("keeps going when the phone folds", up() and g[0] == "FULL" and 850 < g[3] < 968, (up(), g))
    if g[0] == "FULL": swipe("works"); check("types after folding", (text()[0] or "").endswith("works"), text()[0])
    sh("wm size 1856x2160"); time.sleep(5); g = geo(); shot("fold-2-unfolded"); check("keeps going when it unfolds", up() and g[0] == "FULL" and 1700 < g[3] < 1856, (up(), g))
    if g[0] == "FULL":
        tap(*ctl(3)); time.sleep(1.5); m = re.search(r'text="Emoji"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', sh("uiautomator dump --windows /sdcard/w.xml >/dev/null 2>&1; cat /sdcard/w.xml"))
        if m: b = [int(v) for v in m.groups()]; tap((b[0] + b[2]) / 2, (b[1] + b[3]) / 2); time.sleep(1.2)
        shot("emoji"); sh("input keyevent BACK"); time.sleep(1); check("back closes the sheet, not the keyboard", up() and geo()[0] == "FULL", (up(), geo()[0]))
        tap(*ctl(2)); time.sleep(1.2); v = geo()[0]; shot("voice"); check("voice opens small", v == "VOICE", v); time.sleep(3); shot("voice-later")
    sh("cmd uimode night yes"); time.sleep(3); fresh(); shot("night-1-buttons"); tap(*small(1)); time.sleep(1.5); swipe("thanks", "night-2-swipe"); tap(*ctl(1)); time.sleep(1.5); swipe("glass", "night-3-one")
    # Only a tap on a text box brings the buttons up, and leaving the box sends them away.
    fresh(); check("tap shows the buttons", up() and geo()[0] == "PANEL", (up(), geo()[0])); at = text()[1]
    tap(300, 300); time.sleep(1.5); shot("away-1"); check("tap elsewhere sends them away", not up())
    tap(*at); time.sleep(2); check("tapping the box again brings them back", up() and geo()[0] == "PANEL", (up(), geo()[0]))
    tap(*at); time.sleep(1.5); check("tapping the box twice keeps them", up())
    tap(*small(1)); time.sleep(1.5); swipe("hello"); tap(300, 300); time.sleep(1.5); check("full keyboard survives a tap elsewhere", up() and geo()[0] == "FULL", (up(), geo()[0]))
    tap(at[0] - 200, at[1]); time.sleep(1.2); check("full keyboard survives a tap in the box", up() and geo()[0] == "FULL", (up(), geo()[0]))
    for _ in range(4):
        if up(): sh("input keyevent DPAD_DOWN"); time.sleep(1.2)
    shot("away-2"); check("keyboard leaves when focus leaves the text box", not up())
    for mode in ("yes", "no"):
        sh(f"input keyevent HOME; cmd uimode night {mode}"); time.sleep(2); sh("am force-stop com.android.settings.intelligence; logcat -c; am start -W -a android.settings.APP_SEARCH_SETTINGS"); time.sleep(5)
        shot(f"settings-search-{mode}-0"); check(f"stays away when an app opens its own text box, night {mode}", not up() and geo()[0] == "NONE", (up(), geo()[0]))
        _, at = text(); tap(*at); time.sleep(2.5); shot(f"settings-search-{mode}-1"); check(f"shows on a tap in another app, night {mode}", up() and geo()[0] == "PANEL" and geo()[3] > 50, (up(), geo()))
        tap(300, 900); time.sleep(1.5); check(f"leaves on a tap elsewhere in another app, night {mode}", not up()); tap(*at); time.sleep(2)
        if geo()[0] == "PANEL": tap(*small(1)); time.sleep(1.5); swipe("display", f"settings-search-{mode}-2")
except Exception as e:
    bad.append(f"stopped: {e!r}"); print("STOPPED", repr(e), flush=True)
watch.kill(); log = open(f"{OUT}/android.txt", errors="replace").read()
crash = [l for l in log.splitlines() if "E/AndroidRuntime" in l]
if crash: bad.append("crash"); print("\n".join(crash[:60]))
open(f"{OUT}/result.txt", "w").write("\n".join(["FAILED: " + ", ".join(bad) if bad else "All checks passed"] + crash[:80]))
sys.exit(1 if bad else 0)
